# N2n Lite Kontrol API'si ve Yönetim Paneli Kurulumu

Bu belge, Android uygulamasındaki **Hızlı Bağlantı (QR + kısa ağ kodu)** ve
**Yönetim Paneli** özelliklerini çalıştıran kontrol düzlemi API'sinin VPS
üzerinde kurulumunu anlatır. API, Python standart kütüphanesi + SQLite ile
yazılmıştır (`server/n2nlite_api.py`), systemd servisi olarak çalışır ve
Caddy üzerinden HTTPS ile yayınlanır.

## Mimari

```
Android (kod/QR) ──HTTPS──> Caddy ──> n2nlite-api (127.0.0.1:8787)
                                           │
                                           ├─ SQLite (/var/lib/n2nlite/api.db)
                                           ├─ systemctl n2n-supernode
                                           └─ UDP 127.0.0.1:5645 (management "edges")
```

- Tek ağ tanımı (ağ kodu, community, anahtar, supernode, subnet/netmask, IP
  havuzu, MTU) SQLite'ta tutulur.
- Hızlı bağlantıda istemci `device_id` gönderir; API havuzdan boş bir IP
  ayırır veya aynı cihaza daha önce atanmış IP'yi döndürür. Aynı ağ kodu ve
  QR (`n2nlite://join?code=...`) aynı ağı işaret eder.
- `GET /api/admin/peers` çağrısı supernode management portundan (`edges`)
  çevrimiçi eşleri çeker, yerel eş tablosuyla eşleştirir ve bağlantı/kesilme
  olaylarını geçmişe yazar.
- Süper kullanıcı oturumları Bearer token ile korunur; parolalar PBKDF2-SHA256
  ile saklanır.

## 1. Ön koşullar

- Ubuntu VPS, `n2n-supernode` servisi çalışıyor olmalı (bkz.
  [`vps-supernode-kurulumu.md`](vps-supernode-kurulumu.md)).
- Supernode management portu (varsayılan `127.0.0.1:5645`) ve management
  parolası bilinmeli. `/etc/systemd/system/n2n-supernode.service` içindeki
  `--management-password` değeri kullanılır.
- Caddy kurulu ve alan adı için 80/443 portları açık olmalı.

## 2. Dosyaları kopyala ve ortam dosyasını hazırla

```bash
sudo mkdir -p /opt/n2nlite-api /var/lib/n2nlite /etc/n2nlite
sudo install -m 0755 server/n2nlite_api.py /opt/n2nlite-api/n2nlite_api.py
```

`server/n2nlite-api.env.example` dosyasını `/etc/n2nlite/api.env` olarak
kopyalayıp düzenleyin. En az şu değerleri değiştirin:

- `N2NLITE_MGMT_PASSWORD`: supernode management parolası.
- `N2NLITE_ADMIN_USER` / `N2NLITE_ADMIN_PASSWORD`: ilk süper kullanıcı.
  İlk açılışta veritabanına yazılır; sonra panelden değiştirilebilir.
- `N2NLITE_JOIN_CODE`: kısa ağ kodu (örn. `N2N-XXXXXX`).
- `N2NLITE_SEED_SUPERNODE`: `VPS_IP:7777`.
- `N2NLITE_SEED_COMMUNITY`, `N2NLITE_SEED_KEY`, `N2NLITE_SEED_SUBNET`,
  `N2NLITE_SEED_NETMASK`, `N2NLITE_SEED_POOL_START`, `N2NLITE_SEED_POOL_END`.

```bash
sudo install -m 0600 server/n2nlite-api.env.example /etc/n2nlite/api.env
sudo nano /etc/n2nlite/api.env
```

## 3. systemd servisi

```bash
sudo install -m 0644 server/n2nlite-api.service /etc/systemd/system/n2nlite-api.service
sudo systemctl daemon-reload
sudo systemctl enable --now n2nlite-api
systemctl status n2nlite-api --no-pager
curl -s http://127.0.0.1:8787/api/health
```

Servis `root` olarak çalışır; çünkü supernode'u yeniden başlatmak
(`systemctl restart n2n-supernode`) ve `/etc/n2n/community.list` dosyasını
güncellemek için yetki gerekir. API yalnızca `127.0.0.1:8787` dinler.

## 4. Caddy ile HTTPS

`/etc/caddy/Caddyfile` dosyasına aşağıdaki bloğu ekleyin
(`ALANADI` yerine kendi alan adınızı, örn. `n2n.89.168.108.194.nip.io`):

```
n2n.89.168.108.194.nip.io {
    encode zstd gzip
    reverse_proxy 127.0.0.1:8787
}
```

```bash
sudo systemctl reload caddy
journalctl -u caddy -n 30 --no-pager   # sertifika alımını doğrula
curl -s https://n2n.89.168.108.194.nip.io/api/health
```

> Caddy sertifikayı ilk istekte almaya başlar; birkaç saniye sonra tekrar
> deneyin. `tlsv1 alert internal error` görürseniz sertifika henüz hazır
> değildir, günlükleri kontrol edin.

## 5. Android uygulaması bağlantısı

`ApiClient.BASE_URL` sabiti varsayılan olarak
`https://n2n.89.168.108.194.nip.io` adresini kullanır. Farklı bir alan adı
kullanacaksanız bu sabiti değiştirip `./build.sh` ile yeniden derleyin.

Panelden **Ağ** sekmesinde ağ kodu ve supernode ayarları güncellenebilir,
**QR Göster** ile `n2nlite://join?code=...` QR'ı üretilir. **Eşler**
sekmesinde eş listesi görünür; eş adı ve atanan IP düzenlenebilir, IP
çakışması API tarafından reddedilir. **Geçmiş** ve **Hatalar** sekmeleri
bağlantı olaylarını ve edge/supernode hatalarını gösterir. **Ağ** sekmesindeki
düğme supernode servisini yeniden başlatır. **Hesap** sekmesinden süper
kullanıcı parolası değiştirilir.

## 6. API uçları

Genel (token istemez):

| Metot | Yol | Açıklama |
| --- | --- | --- |
| GET | `/api/health` | Servis + supernode + management durumu |
| GET | `/api/join/<kod>` | Ağ profili |
| POST | `/api/join/<kod>/allocate` | Cihaza IP/MAC ata (`device_id`, `name`, `mac`, `platform`) |
| POST | `/api/events` | Bağlantı hatası/olayı bildir (`code`, `device_id`, `kind`, `message`, `detail`) |

Yönetim (Bearer token):

| Metot | Yol | Açıklama |
| --- | --- | --- |
| POST | `/api/admin/login` | `username`, `password` → token |
| GET | `/api/admin/me` | Oturum bilgisi |
| POST | `/api/admin/logout` | Oturumu kapat |
| POST | `/api/admin/change-password` | `old_password`, `new_password` |
| GET/PUT | `/api/admin/network` | Ağ ayarlarını oku/güncelle |
| POST | `/api/admin/network/restart` | Supernode'u yeniden başlat |
| GET | `/api/admin/peers` | Supernode ile senkronize eş listesi |
| PUT/DELETE | `/api/admin/peers/<id>` | Eş güncelle / sil |
| GET | `/api/admin/history?limit=N` | Bağlantı geçmişi |
| GET | `/api/admin/errors?limit=N` | Edge + supernode hataları |

## 7. Hızlı test

```bash
BASE=https://n2n.89.168.108.194.nip.io
CODE=N2N-XXXXXX

curl -s $BASE/api/health
curl -s $BASE/api/join/$CODE

TOKEN=$(curl -s -X POST -H 'Content-Type: application/json' \
  -d '{"username":"admin","password":"PAROLA"}' \
  $BASE/api/admin/login | python3 -c 'import sys,json;print(json.load(sys.stdin)["token"])')

curl -s -H "Authorization: Bearer $TOKEN" $BASE/api/admin/network
curl -s -X POST -H 'Content-Type: application/json' \
  -d '{"device_id":"test-1","name":"Test","mac":"","platform":"android"}' \
  $BASE/api/join/$CODE/allocate
curl -s -H "Authorization: Bearer $TOKEN" $BASE/api/admin/peers
curl -s -H "Authorization: Bearer $TOKEN" $BASE/api/admin/history?limit=10
curl -s -H "Authorization: Bearer $TOKEN" $BASE/api/admin/errors?limit=10
```

## 8. Güvenlik notları

- `ağ kodu` aynı zamanda katılım anahtarıdır; kodu/QR'ı yalnızca güvendiğiniz
  kişilerle paylaşın ve sızdıysa panelden değiştirin.
- API'yi doğrudan internete açmayın; yalnızca Caddy reverse proxy üzerinden
  yayınlayın ve `/etc/n2nlite/api.env` dosyasını `0600` yapın.
- Supernode management portu (`5645/udp`) dışarıya açık olmamalıdır.
- HTTPS sertifikası Caddy tarafından otomatik alınır; alan adı VPS IP'sine
  çözümlenmelidir.
