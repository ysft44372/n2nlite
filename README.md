# N2n Lite (Android, n2n v3 L3 client)

Minimal Android VPN client that joins an n2n v3 community. The phone has a static
IP on the n2n network and traffic is sent peer-to-peer when n2n hole punching
succeeds, falling back to the supernode relay otherwise. Android only needs a
TUN/L3 interface, so the native code uses hin2n's tun2tap/uIP shim to convert IP
packets to n2n Ethernet frames.

## Requirements

- Android 9 (API 28) or newer; APK contains arm64-v8a, armeabi-v7a, x86_64, x86.
- An n2n **v3** supernode (ntop/n2n 3.0.x) reachable at `host:port` (default 7777/udp).
- Every node in the community must use the same supernode, community name, key,
  encryption mode and header-encryption setting. Each device needs a unique IP and MAC.

## UI fields

- **Hızlı Bağlantı**: enter a short network code (`N2N-XXXXXX`) or scan the
  `n2nlite://join?code=...` QR with the camera (Camera2 + ZXing). The app asks
  the control-plane API for the network profile and a free IP from the pool,
  fills all fields, and starts the VPN in one step. The same device ID always
  receives the same assigned IP.
- Supernode: `host:port` (e.g. `1.2.3.4:7777` or `vpn.example.com:7777`).
- Community, encryption key and mode (`AES-CBC`, `ChaCha20`, `Twofish`, `Speck-CTR`, or none).
- Static device IPv4 address + netmask (e.g. `10.10.0.2` / `255.255.255.0`), unique per device.
- Device MAC address (button generates a random locally-administered one; must be unique).
- MTU (default 1290), header encryption checkbox (experimental; enable on all peers).
- **Yönetim Paneli (Süper Kullanıcı)**: in-app login and tabs for network
  settings + QR generation, peer list with IP assignment/conflict control,
  connection history, errors, supernode restart and password change.

Settings are stored in SharedPreferences. The first connect asks Android for VPN
permission. Status: CONNECTING / CONNECTED / SUPERNODE_DISCONNECT / DISCONNECT / FAILED.
Connection attempts, connects, disconnects and errors are reported to the API so
they appear in the admin panel history/error views.
Logs: `/data/data/io.n2nlite/files/n2n.log` (view with `adb shell run-as io.n2nlite cat files/n2n.log`).

## Control plane API (quick join + admin panel)

`server/n2nlite_api.py` is a standard-library-only Python 3 service (SQLite)
that manages the single n2n network, the IP pool, peers, events and admin
sessions. It talks to the local supernode management UDP port (default 5645)
to sync online peers. The Android app uses `https://n2n.89.168.108.194.nip.io`
as `ApiClient.BASE_URL`; change that constant (or build a variant) to point at
your own deployment.

Public endpoints:

- `GET /api/join/<code>` – network profile for a join code.
- `POST /api/join/<code>/allocate` – reserves/returns the device's IP + MAC config.
- `POST /api/events` – edge/connection event reporting.
- `GET /api/health` – service and supernode management health.

Admin endpoints (Bearer token from `POST /api/admin/login`):

- `GET/PUT /api/admin/network`, `POST /api/admin/network/restart`
- `GET /api/admin/peers`, `PUT/DELETE /api/admin/peers/<id>`
- `GET /api/admin/history`, `GET /api/admin/errors`
- `POST /api/admin/change-password`, `POST /api/admin/logout`, `GET /api/admin/me`

See [`docs/panel-ve-api-kurulumu.md`](docs/panel-ve-api-kurulumu.md) for the VPS
installation (systemd + Caddy HTTPS) and an endpoint test walkthrough.

## Build (on the VPS, no Gradle)

Requirements: JDK 17+ (`~/tools/jdk-17` or system `javac`), Android SDK at
`~/android-sdk` with platform android-34, build-tools (34.0.0 or newer
auto-detected), NDK 26.1.10909125, cmake 3.22.1 (or system cmake), python3.

    ./build.sh                    # output: build/n2nlite.apk
    ABIS="arm64-v8a" ./build.sh   # single ABI

The build runs CMake directly with the NDK toolchain, then aapt2 + javac + d8 +
zipalign + apksigner. Java libraries in `app/libs/*.jar` are compiled and
dexed automatically (ZXing core is bundled this way). The APK is signed with the
local test keystore `n2nlite.jks` (alias/password `n2nlite`); replace it with
your own release key before distributing and keep the same key for upgrades.

## Install

    scp ubuntu@YOUR_VPS_IP:~/n2nlite/n2nlite.apk .
    adb install -r n2nlite.apk

## VPS supernode setup

See [`docs/vps-supernode-kurulumu.md`](docs/vps-supernode-kurulumu.md) for a
step-by-step Turkish guide to building and running an n2n v3 supernode on a VPS
with systemd, community restrictions, firewall rules, and management commands.

## Source layout

- `app/src/main/java/io/n2nlite/`: MainActivity, AdminActivity, QrScanActivity,
  ApiClient, QrUtil, N2nService (VpnService), EdgeCmd/EdgeStatus.
- `app/libs/zxing-core-3.5.3.jar`: ZXing core for QR encode/decode.
- `server/n2nlite_api.py`, `server/n2nlite-api.service`, `server/n2nlite-api.env.example`:
  control-plane API (quick join + admin panel) and its systemd unit.
- `app/src/main/cpp/edge_jni/`: hin2n JNI bridge, patched for package `io.n2nlite` and n2n v3 only.
- `app/src/main/cpp/n2n_v3/`: ntop/n2n 3.0-stable sources (commit 0177e140262911781d5d92371e40de94c504c8ac).
- `app/src/main/cpp/{uip,tun2tap,slog}/`: hin2n bundles.
- `app/src/main/jniLibs/<abi>/`: prebuilt OpenSSL libcrypto + headers from hin2n.
- `app/CMakeLists.txt`, `build.sh`, `app/src/main/AndroidManifest.xml`.

## License / attribution

GPLv3 (see LICENSE). Based on:
- ntop/n2n (https://github.com/ntop/n2n) 3.0-stable, GPLv3.
- switch-iot/hin2n (https://github.com/switch-iot/hin2n) Android JNI/tun2tap/uIP glue and OpenSSL prebuilts, GPLv3.
- OpenSSL (https://www.openssl.org), OpenSSL license for the bundled libcrypto.
- ZXing core 3.5.3 (https://github.com/zxing/zxing), Apache License 2.0, used for QR generation and decoding.

This project is not affiliated with the upstream authors. Because it is GPLv3,
any distributed APK must be accompanied by the corresponding source and license.
