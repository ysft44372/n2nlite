#!/usr/bin/env python3
# N2n Lite control plane API for the Android app (admin panel + quick-join).
# Pure Python standard library; licensed under GPLv3 (see ../LICENSE).

import hashlib
import hmac
import ipaddress
import json
import os
import secrets
import socket
import sqlite3
import subprocess
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, unquote, urlparse

DB_PATH = os.environ.get("N2NLITE_DB", "/var/lib/n2nlite/api.db")
HOST = os.environ.get("N2NLITE_HOST", "127.0.0.1")
PORT = int(os.environ.get("N2NLITE_PORT", "8787"))
MGMT_PORT = int(os.environ.get("N2NLITE_MGMT_PORT", "5645"))
MGMT_PASSWORD = os.environ.get("N2NLITE_MGMT_PASSWORD", "")
ADMIN_USER = os.environ.get("N2NLITE_ADMIN_USER", "admin")
ADMIN_PASSWORD = os.environ.get("N2NLITE_ADMIN_PASSWORD", "")
SERVICE_NAME = os.environ.get("N2NLITE_SERVICE", "n2n-supernode")
COMMUNITY_FILE = os.environ.get("N2NLITE_COMMUNITY_FILE", "/etc/n2n/community.list")
SEED_CODE = os.environ.get("N2NLITE_JOIN_CODE", "N2N-XXXXXX")
SEED_NAME = os.environ.get("N2NLITE_NETWORK_NAME", "N2n Lite Test Ağı")
SEED_COMMUNITY = os.environ.get("N2NLITE_SEED_COMMUNITY", "mynet")
SEED_KEY = os.environ.get("N2NLITE_SEED_KEY", "change-this-network-key")
SEED_SUPERNODE = os.environ.get("N2NLITE_SEED_SUPERNODE", "YOUR_VPS_IP:7777")
SEED_SUBNET = os.environ.get("N2NLITE_SEED_SUBNET", "10.99.0.0")
SEED_NETMASK = os.environ.get("N2NLITE_SEED_NETMASK", "255.255.255.0")
SEED_POOL_START = os.environ.get("N2NLITE_SEED_POOL_START", "10.99.0.10")
SEED_POOL_END = os.environ.get("N2NLITE_SEED_POOL_END", "10.99.0.250")
SESSION_TTL = 12 * 3600
DB_LOCK = threading.RLock()


# --------------------------------------------------------------------------
# Database
# --------------------------------------------------------------------------

def db():
    conn = sqlite3.connect(DB_PATH, timeout=15)
    conn.row_factory = sqlite3.Row
    return conn


def now_ts():
    return int(time.time())


def init_db():
    os.makedirs(os.path.dirname(DB_PATH), exist_ok=True)
    with DB_LOCK:
        conn = db()
        conn.executescript(
            """
            CREATE TABLE IF NOT EXISTS networks (
                id INTEGER PRIMARY KEY,
                name TEXT NOT NULL,
                code TEXT NOT NULL UNIQUE,
                community TEXT NOT NULL,
                key TEXT NOT NULL,
                supernode TEXT NOT NULL,
                encryption_mode TEXT NOT NULL DEFAULT 'AES-CBC',
                header_enc INTEGER NOT NULL DEFAULT 0,
                subnet TEXT NOT NULL,
                netmask TEXT NOT NULL,
                mtu INTEGER NOT NULL DEFAULT 1290,
                pool_start TEXT NOT NULL,
                pool_end TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            );
            CREATE TABLE IF NOT EXISTS peers (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                network_id INTEGER NOT NULL,
                device_id TEXT NOT NULL DEFAULT '',
                name TEXT NOT NULL DEFAULT '',
                mac TEXT NOT NULL DEFAULT '',
                assigned_ip TEXT NOT NULL DEFAULT '',
                last_ip TEXT NOT NULL DEFAULT '',
                last_sockaddr TEXT NOT NULL DEFAULT '',
                last_mac TEXT NOT NULL DEFAULT '',
                platform TEXT NOT NULL DEFAULT '',
                online INTEGER NOT NULL DEFAULT 0,
                first_seen INTEGER NOT NULL,
                last_seen INTEGER NOT NULL,
                note TEXT NOT NULL DEFAULT ''
            );
            CREATE TABLE IF NOT EXISTS events (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                network_id INTEGER,
                peer_id INTEGER,
                kind TEXT NOT NULL,
                message TEXT NOT NULL DEFAULT '',
                detail TEXT NOT NULL DEFAULT '',
                created_at INTEGER NOT NULL
            );
            CREATE TABLE IF NOT EXISTS admin_users (
                username TEXT PRIMARY KEY,
                password_hash TEXT NOT NULL,
                role TEXT NOT NULL DEFAULT 'superuser',
                created_at INTEGER NOT NULL
            );
            CREATE TABLE IF NOT EXISTS sessions (
                token TEXT PRIMARY KEY,
                username TEXT NOT NULL,
                expires_at INTEGER NOT NULL,
                created_at INTEGER NOT NULL
            );
            """
        )
        row = conn.execute("SELECT id FROM networks WHERE id=1").fetchone()
        if row is None:
            ts = now_ts()
            conn.execute(
                """INSERT INTO networks
                (id, name, code, community, key, supernode, encryption_mode,
                 header_enc, subnet, netmask, mtu, pool_start, pool_end,
                 created_at, updated_at)
                VALUES (1,?,?,?,?,?,?,?,?,?,?,?,?,?,?)""",
                (
                    SEED_NAME, SEED_CODE, SEED_COMMUNITY, SEED_KEY, SEED_SUPERNODE,
                    "AES-CBC", 0, SEED_SUBNET, SEED_NETMASK, 1290,
                    SEED_POOL_START, SEED_POOL_END, ts, ts,
                ),
            )
        if ADMIN_PASSWORD:
            u = conn.execute(
                "SELECT username FROM admin_users WHERE username=?", (ADMIN_USER,)
            ).fetchone()
            if u is None:
                conn.execute(
                    "INSERT INTO admin_users(username,password_hash,role,created_at) VALUES(?,?,?,?)",
                    (ADMIN_USER, hash_password(ADMIN_PASSWORD), "superuser", now_ts()),
                )
        conn.commit()
        conn.close()


def hash_password(password, salt_hex=None):
    salt = bytes.fromhex(salt_hex) if salt_hex else secrets.token_bytes(16)
    iterations = 200000
    dk = hashlib.pbkdf2_hmac("sha256", password.encode("utf-8"), salt, iterations)
    return f"pbkdf2_sha256${iterations}${salt.hex()}${dk.hex()}"


def verify_password(password, encoded):
    try:
        algo, iterations, salt_hex, expected = encoded.split("$", 3)
        if algo != "pbkdf2_sha256":
            return False
        dk = hashlib.pbkdf2_hmac(
            "sha256", password.encode("utf-8"), bytes.fromhex(salt_hex), int(iterations)
        )
        return hmac.compare_digest(dk.hex(), expected)
    except Exception:
        return False


def log_event(conn, kind, message="", peer_id=None, network_id=1, detail=""):
    conn.execute(
        "INSERT INTO events(network_id,peer_id,kind,message,detail,created_at) VALUES(?,?,?,?,?,?)",
        (network_id, peer_id, kind, message[:1000], str(detail)[:4000], now_ts()),
    )


# --------------------------------------------------------------------------
# n2n supernode management API (JSON over UDP)
# --------------------------------------------------------------------------

class MgmtError(Exception):
    pass


def mgmt_read(cmd, timeout=1.5):
    if not MGMT_PASSWORD:
        raise MgmtError("Yönetim parolası yapılandırılmamış")
    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    sock.settimeout(timeout)
    tag = str(secrets.randbelow(1000000))
    msg = f"r {tag}:1:{MGMT_PASSWORD} {cmd}"
    try:
        sock.sendto(msg.encode("utf-8"), ("127.0.0.1", MGMT_PORT))
        rows = []
        deadline = time.time() + timeout
        while time.time() < deadline:
            raw, _ = sock.recvfrom(65535)
            data = json.loads(raw.decode("utf-8"))
            if str(data.get("_tag")) != tag:
                continue
            typ = data.get("_type")
            if typ == "error":
                raise MgmtError(str(data.get("error", "management error")))
            if typ == "end":
                return rows
            if typ == "row":
                data.pop("_tag", None)
                data.pop("_type", None)
                rows.append(data)
        raise MgmtError("Supernode yönetim portu zaman aşımı")
    except socket.timeout:
        raise MgmtError("Supernode yönetim portu yanıt vermiyor")
    except MgmtError:
        raise
    except Exception as exc:
        raise MgmtError(str(exc))
    finally:
        sock.close()


def normalize_netmask(netmask):
    net = ipaddress.IPv4Network(f"0.0.0.0/{netmask}", strict=False)
    return str(net.netmask)


def parse_network(subnet, netmask):
    mask = normalize_netmask(netmask)
    prefix = ipaddress.IPv4Network(f"0.0.0.0/{mask}").prefixlen
    net = ipaddress.IPv4Network(f"{subnet}/{prefix}", strict=False)
    return net, str(net.netmask)


def valid_ipv4(value):
    try:
        ipaddress.IPv4Address(str(value))
        return True
    except Exception:
        return False


def network_to_dict(row):
    return {
        "id": row["id"],
        "name": row["name"],
        "code": row["code"],
        "community": row["community"],
        "key": row["key"],
        "supernode": row["supernode"],
        "encryption_mode": row["encryption_mode"],
        "header_enc": bool(row["header_enc"]),
        "subnet": row["subnet"],
        "netmask": row["netmask"],
        "mtu": row["mtu"],
        "pool_start": row["pool_start"],
        "pool_end": row["pool_end"],
        "join_uri": f"n2nlite://join?code={row['code']}",
        "created_at": row["created_at"],
        "updated_at": row["updated_at"],
    }


def peer_to_dict(row):
    return {
        "id": row["id"],
        "network_id": row["network_id"],
        "device_id": row["device_id"],
        "name": row["name"],
        "mac": row["mac"],
        "assigned_ip": row["assigned_ip"],
        "last_ip": row["last_ip"],
        "last_sockaddr": row["last_sockaddr"],
        "platform": row["platform"],
        "online": bool(row["online"]),
        "status": "online" if row["online"] else "offline",
        "first_seen": row["first_seen"],
        "last_seen": row["last_seen"],
        "note": row["note"],
    }


def service_active():
    try:
        r = subprocess.run(
            ["systemctl", "is-active", SERVICE_NAME],
            capture_output=True, text=True, timeout=3,
        )
        return r.stdout.strip() == "active"
    except Exception:
        return False


def restart_supernode():
    subprocess.run(
        ["systemctl", "restart", SERVICE_NAME],
        capture_output=True, text=True, timeout=15, check=False,
    )
    time.sleep(1.0)
    return service_active()


def write_community(community):
    try:
        os.makedirs(os.path.dirname(COMMUNITY_FILE), exist_ok=True)
        with open(COMMUNITY_FILE, "w", encoding="utf-8") as f:
            f.write(community.strip() + "\n")
        return True
    except Exception:
        return False


def make_default_mac(device_id):
    digest = hashlib.sha256(("n2nlite:" + device_id).encode("utf-8")).digest()
    raw = bytearray(digest[:6])
    raw[0] = (raw[0] & 0xFE) | 0x02
    return ":".join(f"{b:02x}" for b in raw)


def sync_supernode_edges():
    """Fetch edges from supernode and reconcile with local peer table.

    Returns (rows, error_string_or_None).
    """
    try:
        rows = mgmt_read("edges")
    except MgmtError as exc:
        return None, str(exc)

    now = now_ts()
    seen = set()
    with DB_LOCK:
        conn = db()
        try:
            for row in rows:
                ip_full = str(row.get("ip4addr", "")).strip()
                ip = ip_full.split("/")[0] if ip_full else ""
                mac = str(row.get("macaddr", "")).strip().lower()
                sock = str(row.get("sockaddr", "")).strip()
                desc = str(row.get("desc", "")).strip() or "edge"
                if not mac and not ip:
                    continue
                key = mac or ("ip:" + ip)
                seen.add(key)
                p = None
                if mac:
                    p = conn.execute(
                        "SELECT * FROM peers WHERE lower(mac)=? OR lower(last_mac)=? ORDER BY id LIMIT 1",
                        (mac, mac),
                    ).fetchone()
                if p is None and ip:
                    p = conn.execute(
                        "SELECT * FROM peers WHERE assigned_ip=? OR last_ip=? ORDER BY id LIMIT 1",
                        (ip, ip),
                    ).fetchone()
                if p is None:
                    cur = conn.execute(
                        """INSERT INTO peers
                        (network_id,device_id,name,mac,assigned_ip,last_ip,last_sockaddr,last_mac,platform,online,first_seen,last_seen)
                        VALUES(1,'',?,?,?,?,?,?,?,1,?,?)""",
                        (desc, mac, ip, ip, sock, mac, "n2n", now, now),
                    )
                    pid = cur.lastrowid
                    log_event(conn, "connect", f"{desc} ağa bağlandı ({ip})", pid)
                else:
                    pid = p["id"]
                    was_online = bool(p["online"])
                    new_name = p["name"] or desc
                    new_assigned = p["assigned_ip"] or ip
                    conn.execute(
                        """UPDATE peers SET name=?, mac=?, assigned_ip=?,
                        last_ip=?, last_sockaddr=?, last_mac=?, online=1, last_seen=?,
                        platform=CASE WHEN platform='' THEN 'n2n' ELSE platform END
                        WHERE id=?""",
                        (new_name, mac or p["mac"], new_assigned, ip, sock, mac, now, pid),
                    )
                    if not was_online:
                        log_event(conn, "connect", f"{new_name} ağa bağlandı ({ip})", pid)
            # Any peer no longer present is marked offline, with a disconnect event.
            for p in conn.execute("SELECT * FROM peers WHERE network_id=1 AND online=1").fetchall():
                pkey = (p["last_mac"] or p["mac"] or "").lower() or ("ip:" + p["last_ip"])
                if pkey not in seen:
                    conn.execute("UPDATE peers SET online=0 WHERE id=?", (p["id"],))
                    log_event(
                        conn, "disconnect",
                        f"{p['name'] or 'edge'} bağlantısı kesildi (son IP {p['last_ip'] or p['assigned_ip']})",
                        p["id"],
                    )
            conn.commit()
        finally:
            conn.close()
    return rows, None


# --------------------------------------------------------------------------
# HTTP helpers
# --------------------------------------------------------------------------

class ApiError(Exception):
    def __init__(self, status, message):
        super().__init__(message)
        self.status = status
        self.message = message


def get_bearer(handler):
    auth = handler.headers.get("Authorization", "")
    if not auth.startswith("Bearer "):
        return None
    return auth[7:].strip()


def require_admin(conn, handler):
    token = get_bearer(handler)
    if not token:
        raise ApiError(401, "Oturum gerekli")
    row = conn.execute(
        "SELECT * FROM sessions WHERE token=?", (token,)
    ).fetchone()
    if row is None or row["expires_at"] < now_ts():
        raise ApiError(401, "Oturum geçersiz veya süresi dolmuş")
    user = conn.execute(
        "SELECT username,role FROM admin_users WHERE username=?", (row["username"],)
    ).fetchone()
    if user is None:
        raise ApiError(401, "Kullanıcı bulunamadı")
    return {"username": user["username"], "role": user["role"], "token": token}


def get_network(conn):
    row = conn.execute("SELECT * FROM networks WHERE id=1").fetchone()
    if row is None:
        raise ApiError(500, "Ağ tanımlı değil")
    return row


def allocate_ip(conn, net, pool_start, pool_end, exclude_ids=()):
    start = int(ipaddress.IPv4Address(pool_start))
    end = int(ipaddress.IPv4Address(pool_end))
    used = set()
    for row in conn.execute("SELECT id,assigned_ip,last_ip FROM peers").fetchall():
        if row["id"] in exclude_ids:
            continue
        for ip in (row["assigned_ip"], row["last_ip"]):
            if ip:
                try:
                    used.add(int(ipaddress.IPv4Address(ip)))
                except Exception:
                    pass
    for value in range(start, end + 1):
        ip = ipaddress.IPv4Address(value)
        if ip == net.network_address or ip == net.broadcast_address:
            continue
        if value not in used:
            return str(ip)
    raise ApiError(409, "IP havuzunda boş adres kalmadı")


def validate_pool(net, pool_start, pool_end):
    try:
        a = ipaddress.IPv4Address(pool_start)
        b = ipaddress.IPv4Address(pool_end)
    except Exception:
        raise ApiError(400, "Geçersiz IP havuzu")
    if a not in net or b not in net:
        raise ApiError(400, "IP havuzu subnet dışında")
    if int(a) > int(b):
        raise ApiError(400, "Havuz başlangıcı bitişten büyük olamaz")
    if a == net.network_address or b == net.broadcast_address:
        raise ApiError(400, "Ağ veya yayın adresi havuz olamaz")


# --------------------------------------------------------------------------
# HTTP server
# --------------------------------------------------------------------------

class Handler(BaseHTTPRequestHandler):
    server_version = "N2nLiteAPI/1.0"

    def log_message(self, fmt, *args):
        # Keep logs concise and avoid leaking tokens/keys.
        print("%s - - [%s] %s" % (self.address_string(), self.log_date_time_string(), fmt % args), flush=True)

    def send_json(self, status, obj):
        data = json.dumps(obj, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(data)

    def read_json(self):
        try:
            length = int(self.headers.get("Content-Length", "0"))
        except ValueError:
            raise ApiError(400, "Geçersiz Content-Length")
        if length > 1_000_000:
            raise ApiError(413, "İstek çok büyük")
        if length == 0:
            return {}
        raw = self.rfile.read(length)
        try:
            data = json.loads(raw.decode("utf-8"))
        except Exception:
            raise ApiError(400, "Geçersiz JSON")
        if not isinstance(data, dict):
            raise ApiError(400, "JSON nesnesi gerekli")
        return data

    def do_GET(self):
        self.dispatch("GET")

    def do_POST(self):
        self.dispatch("POST")

    def do_PUT(self):
        self.dispatch("PUT")

    def do_DELETE(self):
        self.dispatch("DELETE")

    def dispatch(self, method):
        try:
            parsed = urlparse(self.path)
            path = parsed.path.rstrip("/") or "/"
            qs = parse_qs(parsed.query)
            self.route(method, path, qs)
        except ApiError as exc:
            self.send_json(exc.status, {"error": exc.message})
        except Exception as exc:
            print("API error:", repr(exc), flush=True)
            self.send_json(500, {"error": "Sunucu hatası"})

    def route(self, method, path, qs):
        # Public endpoints
        if method == "GET" and path == "/api/health":
            active = service_active()
            try:
                mgmt_read("communities")
                mgmt_ok = True
            except Exception:
                mgmt_ok = False
            return self.send_json(200, {
                "ok": True,
                "name": "N2n Lite API",
                "supernode_service": active,
                "management_ok": mgmt_ok,
            })

        if method == "POST" and path == "/api/admin/login":
            body = self.read_json()
            username = str(body.get("username", "")).strip()
            password = str(body.get("password", ""))
            with DB_LOCK:
                conn = db()
                try:
                    row = conn.execute(
                        "SELECT * FROM admin_users WHERE username=?", (username,)
                    ).fetchone()
                    if row is None or not verify_password(password, row["password_hash"]):
                        time.sleep(0.3)
                        raise ApiError(401, "Kullanıcı adı veya parola hatalı")
                    token = secrets.token_urlsafe(32)
                    exp = now_ts() + SESSION_TTL
                    conn.execute(
                        "INSERT INTO sessions(token,username,expires_at,created_at) VALUES(?,?,?,?)",
                        (token, username, exp, now_ts()),
                    )
                    log_event(conn, "admin_login", f"Süper kullanıcı girişi: {username}")
                    conn.commit()
                    return self.send_json(200, {
                        "token": token,
                        "username": username,
                        "role": row["role"],
                        "expires_at": exp,
                    })
                finally:
                    conn.close()

        if path.startswith("/api/join/"):
            code = unquote(path[len("/api/join/"):]).strip()
            if method == "GET" and "/" not in code:
                return self.quick_join_info(code)
            if method == "POST" and code.endswith("/allocate"):
                code = code[:-len("/allocate")].strip("/")
                return self.quick_join_allocate(code)

        if method == "POST" and path == "/api/events":
            return self.public_event()

        # Admin endpoints
        if path.startswith("/api/admin/"):
            conn = db()
            try:
                auth = require_admin(conn, self)
                if method == "GET" and path == "/api/admin/me":
                    return self.send_json(200, {
                        "username": auth["username"], "role": auth["role"]
                    })
                if method == "POST" and path == "/api/admin/logout":
                    with DB_LOCK:
                        conn.execute("DELETE FROM sessions WHERE token=?", (auth["token"],))
                        conn.commit()
                    return self.send_json(200, {"ok": True})
                if method == "POST" and path == "/api/admin/change-password":
                    return self.change_password(conn, auth)
                if method == "GET" and path == "/api/admin/network":
                    return self.admin_get_network(conn)
                if method == "PUT" and path == "/api/admin/network":
                    return self.admin_update_network(conn, auth)
                if method == "POST" and path == "/api/admin/network/restart":
                    return self.admin_restart_network(conn, auth)
                if method == "GET" and path == "/api/admin/peers":
                    return self.admin_peers(conn)
                m = None
                if path.startswith("/api/admin/peers/"):
                    tail = path[len("/api/admin/peers/"):]
                    if tail.isdigit():
                        m = int(tail)
                if m is not None and method == "PUT":
                    return self.admin_update_peer(conn, auth, m)
                if m is not None and method == "DELETE":
                    return self.admin_delete_peer(conn, auth, m)
                if method == "GET" and path == "/api/admin/history":
                    return self.admin_history(conn, qs)
                if method == "GET" and path == "/api/admin/errors":
                    return self.admin_errors(conn, qs)
            finally:
                conn.close()

        raise ApiError(404, "Bulunamadı")

    # ---- public / quick join ------------------------------------------------
    def quick_join_info(self, code):
        with DB_LOCK:
            conn = db()
            try:
                netrow = conn.execute("SELECT * FROM networks WHERE code=?", (code,)).fetchone()
                if netrow is None:
                    raise ApiError(404, "Ağ kodu bulunamadı")
                n = network_to_dict(netrow)
                # The network code itself is the join credential.
                return self.send_json(200, {"network": {
                    "name": n["name"], "code": n["code"], "supernode": n["supernode"],
                    "community": n["community"], "key": n["key"],
                    "encryption_mode": n["encryption_mode"],
                    "header_enc": n["header_enc"], "subnet": n["subnet"],
                    "netmask": n["netmask"], "mtu": n["mtu"],
                    "pool_start": n["pool_start"], "pool_end": n["pool_end"],
                }})
            finally:
                conn.close()

    def quick_join_allocate(self, code):
        body = self.read_json()
        device_id = str(body.get("device_id", "")).strip()
        if not device_id:
            raise ApiError(400, "device_id gerekli")
        name = str(body.get("name", "")).strip()[:80] or "Android"
        platform = str(body.get("platform", "android")).strip()[:40] or "android"
        req_mac = str(body.get("mac", "")).strip().lower()
        with DB_LOCK:
            conn = db()
            try:
                netrow = conn.execute("SELECT * FROM networks WHERE code=?", (code,)).fetchone()
                if netrow is None:
                    raise ApiError(404, "Ağ kodu bulunamadı")
                net, netmask = parse_network(netrow["subnet"], netrow["netmask"])
                validate_pool(net, netrow["pool_start"], netrow["pool_end"])
                p = conn.execute(
                    "SELECT * FROM peers WHERE network_id=? AND device_id=? ORDER BY id LIMIT 1",
                    (netrow["id"], device_id),
                ).fetchone()
                if p is not None:
                    pid = p["id"]
                    assigned = p["assigned_ip"]
                    mac = req_mac or p["mac"] or make_default_mac(device_id)
                    if not assigned or not valid_ipv4(assigned) or ipaddress.IPv4Address(assigned) not in net:
                        assigned = allocate_ip(conn, net, netrow["pool_start"], netrow["pool_end"], exclude_ids=(pid,))
                    conn.execute(
                        """UPDATE peers SET name=?, mac=?, assigned_ip=?, platform=? WHERE id=?""",
                        (name or p["name"], mac, assigned, platform, pid),
                    )
                else:
                    mac = req_mac or make_default_mac(device_id)
                    assigned = allocate_ip(conn, net, netrow["pool_start"], netrow["pool_end"])
                    cur = conn.execute(
                        """INSERT INTO peers
                        (network_id,device_id,name,mac,assigned_ip,last_ip,last_sockaddr,last_mac,platform,online,first_seen,last_seen)
                        VALUES(?,?,?,?,?,'','','',?,0,?,?)""",
                        (netrow["id"], device_id, name, mac, assigned, platform, now_ts(), now_ts()),
                    )
                    pid = cur.lastrowid
                log_event(conn, "join", f"Hızlı bağlantı: {name} → {assigned}", pid, netrow["id"])
                conn.commit()
                return self.send_json(200, {
                    "network_name": netrow["name"],
                    "name": netrow["name"],
                    "code": netrow["code"],
                    "supernode": netrow["supernode"],
                    "community": netrow["community"],
                    "key": netrow["key"],
                    "encryption_mode": netrow["encryption_mode"],
                    "header_enc": bool(netrow["header_enc"]),
                    "subnet": netrow["subnet"],
                    "netmask": netmask,
                    "mtu": netrow["mtu"],
                    "ip": assigned,
                    "mac": mac,
                    "peer_id": pid,
                })
            finally:
                conn.close()

    def public_event(self):
        body = self.read_json()
        kind = str(body.get("kind", "info")).strip()[:40] or "info"
        if kind not in ("connect_attempt", "connected", "disconnected", "disconnect",
                        "error", "fail", "connected", "warning", "info", "join"):
            kind = "info"
        message = str(body.get("message", ""))[:1000]
        detail = str(body.get("detail", ""))[:4000]
        code = str(body.get("code", "")).strip()
        device_id = str(body.get("device_id", "")).strip()
        with DB_LOCK:
            conn = db()
            try:
                if code:
                    netrow = conn.execute("SELECT * FROM networks WHERE code=?", (code,)).fetchone()
                else:
                    netrow = conn.execute("SELECT * FROM networks WHERE id=1").fetchone()
                if netrow is None:
                    raise ApiError(404, "Ağ bulunamadı")
                pid = None
                if device_id:
                    p = conn.execute(
                        "SELECT id FROM peers WHERE network_id=? AND device_id=? ORDER BY id LIMIT 1",
                        (netrow["id"], device_id),
                    ).fetchone()
                    if p:
                        pid = p["id"]
                log_event(conn, kind, message, pid, netrow["id"], detail)
                conn.commit()
                return self.send_json(200, {"ok": True})
            finally:
                conn.close()

    # ---- admin: account -----------------------------------------------------
    def change_password(self, conn, auth):
        body = self.read_json()
        old = str(body.get("old_password", ""))
        new = str(body.get("new_password", ""))
        if len(new) < 8:
            raise ApiError(400, "Yeni parola en az 8 karakter olmalı")
        row = conn.execute(
            "SELECT * FROM admin_users WHERE username=?", (auth["username"],)
        ).fetchone()
        if row is None or not verify_password(old, row["password_hash"]):
            raise ApiError(400, "Eski parola hatalı")
        with DB_LOCK:
            conn.execute(
                "UPDATE admin_users SET password_hash=? WHERE username=?",
                (hash_password(new), auth["username"]),
            )
            conn.execute(
                "DELETE FROM sessions WHERE username=? AND token<>?",
                (auth["username"], auth["token"]),
            )
            log_event(conn, "admin_action", "Süper kullanıcı parolası değiştirildi")
            conn.commit()
        return self.send_json(200, {"ok": True})

    # ---- admin: network -----------------------------------------------------
    def admin_get_network(self, conn):
        row = get_network(conn)
        active = service_active()
        try:
            mgmt_read("edges")
            mgmt_ok = True
        except Exception:
            mgmt_ok = False
        return self.send_json(200, {
            "network": network_to_dict(row),
            "service_active": active,
            "management_ok": mgmt_ok,
        })

    def admin_update_network(self, conn, auth):
        body = self.read_json()
        old = get_network(conn)
        allowed_modes = ("AES-CBC", "ChaCha20", "Twofish", "Speck-CTR", "NONE")
        name = str(body.get("name", old["name"])).strip()[:120] or old["name"]
        code = str(body.get("code", old["code"])).strip()[:64]
        community = str(body.get("community", old["community"])).strip()[:64]
        key = str(body.get("key", old["key"]))[:256]
        supernode = str(body.get("supernode", old["supernode"])).strip()[:255]
        mode = str(body.get("encryption_mode", old["encryption_mode"])).strip()
        header_enc = 1 if body.get("header_enc", bool(old["header_enc"])) else 0
        subnet = str(body.get("subnet", old["subnet"])).strip()
        netmask = str(body.get("netmask", old["netmask"])).strip()
        pool_start = str(body.get("pool_start", old["pool_start"])).strip()
        pool_end = str(body.get("pool_end", old["pool_end"])).strip()
        try:
            mtu = int(body.get("mtu", old["mtu"]))
        except Exception:
            raise ApiError(400, "Geçersiz MTU")
        if not code or any(c.isspace() for c in code):
            raise ApiError(400, "Geçersiz ağ kodu")
        if not community or not key or not supernode:
            raise ApiError(400, "Community, anahtar ve supernode zorunlu")
        if len(community) > 20:
            raise ApiError(400, "Community en fazla 20 karakter olabilir")
        if mode not in allowed_modes:
            raise ApiError(400, "Geçersiz şifreleme modu")
        if mtu < 576 or mtu > 1500:
            raise ApiError(400, "MTU 576-1500 arasında olmalı")
        try:
            net, netmask = parse_network(subnet, netmask)
        except Exception:
            raise ApiError(400, "Geçersiz subnet/netmask")
        subnet = str(net.network_address)
        validate_pool(net, pool_start, pool_end)
        # Assigned peer IPs must remain inside the subnet.
        for p in conn.execute("SELECT assigned_ip FROM peers WHERE assigned_ip<>''").fetchall():
            try:
                if ipaddress.IPv4Address(p["assigned_ip"]) not in net and \
                        p["assigned_ip"] not in (pool_start, pool_end):
                    # Allow admin to keep old peers outside new subnet; they are reallocated on next join.
                    pass
            except Exception:
                pass
        with DB_LOCK:
            try:
                conn.execute(
                    """UPDATE networks SET name=?,code=?,community=?,key=?,supernode=?,
                    encryption_mode=?,header_enc=?,subnet=?,netmask=?,mtu=?,pool_start=?,
                    pool_end=?,updated_at=? WHERE id=1""",
                    (name, code, community, key, supernode, mode, header_enc,
                     subnet, netmask, mtu, pool_start, pool_end, now_ts()),
                )
            except sqlite3.IntegrityError:
                raise ApiError(400, "Bu ağ kodu zaten kullanımda")
            log_event(conn, "admin_action", "Ağ ayarları güncellendi")
            if community != old["community"]:
                if write_community(community):
                    restart_supernode()
                    log_event(conn, "admin_action", "Community değişti; supernode yeniden başlatıldı")
                else:
                    log_event(conn, "error", "Community dosyası yazılamadı")
            conn.commit()
        row = get_network(conn)
        return self.send_json(200, {"network": network_to_dict(row), "service_active": service_active()})

    def admin_restart_network(self, conn, auth):
        active = restart_supernode()
        with DB_LOCK:
            log_event(conn, "admin_action", "Ağ (supernode) yeniden başlatıldı" + ("" if active else " - BAŞARISIZ"))
            conn.commit()
        return self.send_json(200, {
            "ok": active,
            "active": active,
            "message": "Süpernode yeniden başlatıldı" if active else "Süpernode başlatılamadı",
        })

    # ---- admin: peers -------------------------------------------------------
    def admin_peers(self, conn):
        rows, err = sync_supernode_edges()
        peers = [
            peer_to_dict(r) for r in conn.execute(
                "SELECT * FROM peers WHERE network_id=1 ORDER BY online DESC, name COLLATE NOCASE, id"
            ).fetchall()
        ]
        return self.send_json(200, {
            "peers": peers,
            "sync_ok": err is None,
            "sync_error": err or "",
            "service_active": service_active(),
        })

    def admin_update_peer(self, conn, auth, peer_id):
        body = self.read_json()
        p = conn.execute("SELECT * FROM peers WHERE id=?", (peer_id,)).fetchone()
        if p is None:
            raise ApiError(404, "Eş bulunamadı")
        netrow = get_network(conn)
        net, _ = parse_network(netrow["subnet"], netrow["netmask"])
        name = str(body.get("name", p["name"])).strip()[:80] or p["name"]
        assigned = str(body.get("assigned_ip", p["assigned_ip"])).strip()
        note = str(body.get("note", p["note"]))[:300]
        if assigned:
            if not valid_ipv4(assigned):
                raise ApiError(400, "Geçersiz IP adresi")
            ip = ipaddress.IPv4Address(assigned)
            if ip not in net or ip in (net.network_address, net.broadcast_address):
                raise ApiError(400, "IP subnet içinde geçerli bir host adresi olmalı")
            dup = conn.execute(
                "SELECT id,name FROM peers WHERE id<>? AND (assigned_ip=? OR last_ip=?)",
                (peer_id, assigned, assigned),
            ).fetchone()
            if dup is not None:
                raise ApiError(409, f"IP başka bir eş tarafından kullanılıyor: {dup['name'] or dup['id']}")
        else:
            assigned = ""
        with DB_LOCK:
            conn.execute(
                "UPDATE peers SET name=?, assigned_ip=?, note=? WHERE id=?",
                (name, assigned, note, peer_id),
            )
            log_event(conn, "admin_action", f"Eş güncellendi: {name} → {assigned or 'IP yok'}", peer_id)
            conn.commit()
        p = conn.execute("SELECT * FROM peers WHERE id=?", (peer_id,)).fetchone()
        return self.send_json(200, {"peer": peer_to_dict(p)})

    def admin_delete_peer(self, conn, auth, peer_id):
        p = conn.execute("SELECT * FROM peers WHERE id=?", (peer_id,)).fetchone()
        if p is None:
            raise ApiError(404, "Eş bulunamadı")
        with DB_LOCK:
            conn.execute("DELETE FROM peers WHERE id=?", (peer_id,))
            log_event(conn, "admin_action", f"Eş silindi: {p['name'] or p['id']}", None)
            conn.commit()
        return self.send_json(200, {"ok": True})

    # ---- admin: history / errors -------------------------------------------
    def admin_history(self, conn, qs):
        try:
            limit = max(1, min(500, int((qs.get("limit") or ["100"])[0])))
        except Exception:
            limit = 100
        rows = conn.execute(
            """SELECT e.*, p.name AS peer_name FROM events e
            LEFT JOIN peers p ON p.id=e.peer_id
            WHERE e.network_id=1 ORDER BY e.id DESC LIMIT ?""",
            (limit,),
        ).fetchall()
        return self.send_json(200, {"events": [
            {
                "id": r["id"], "network_id": r["network_id"], "peer_id": r["peer_id"],
                "peer_name": r["peer_name"] or "", "kind": r["kind"],
                "message": r["message"], "detail": r["detail"],
                "created_at": r["created_at"],
            } for r in rows
        ]})

    def admin_errors(self, conn, qs):
        try:
            limit = max(1, min(300, int((qs.get("limit") or ["100"])[0])))
        except Exception:
            limit = 100
        errors = []
        # App/edge reported errors.
        rows = conn.execute(
            """SELECT e.*, p.name AS peer_name FROM events e
            LEFT JOIN peers p ON p.id=e.peer_id
            WHERE e.network_id=1 AND e.kind IN ('error','fail','warning','auth_fail')
            ORDER BY e.id DESC LIMIT ?""",
            (limit,),
        ).fetchall()
        for r in rows:
            errors.append({
                "source": "edge",
                "level": "error" if r["kind"] in ("error", "fail", "auth_fail") else "warning",
                "message": r["message"] or r["kind"],
                "detail": r["detail"],
                "peer_name": r["peer_name"] or "",
                "created_at": r["created_at"],
            })
        # Supernode service / journal errors.
        if not service_active():
            errors.append({
                "source": "supernode", "level": "error",
                "message": f"{SERVICE_NAME} servisi çalışmıyor",
                "detail": "", "peer_name": "", "created_at": now_ts(),
            })
        try:
            jr = subprocess.run(
                ["journalctl", "-u", SERVICE_NAME, "-n", "150", "--no-pager", "--output=short-iso"],
                capture_output=True, text=True, timeout=5,
            )
            for line in reversed(jr.stdout.splitlines()):
                low = line.lower()
                if "using default federation name" in low:
                    continue
                if any(w in low for w in ("error", "warning", "failed", "nak")):
                    errors.append({
                        "source": "supernode",
                        "level": "error" if ("error" in low or "failed" in low) else "warning",
                        "message": line[:500], "detail": "", "peer_name": "",
                        "created_at": now_ts(),
                    })
                if len(errors) >= limit:
                    break
        except Exception:
            pass
        errors = errors[:limit]
        return self.send_json(200, {"errors": errors})


def main():
    init_db()
    server = ThreadingHTTPServer((HOST, PORT), Handler)
    server.daemon_threads = True
    print(f"N2n Lite API listening on http://{HOST}:{PORT}", flush=True)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()


if __name__ == "__main__":
    main()
