# VPS Üzerinde n2n v3 Supernode Kurulumu

Bu doküman, **N2n Lite** Android istemcisinin bağlanacağı bir **n2n v3 (ntop/n2n 3.0-stable)**
supernode'unu Ubuntu tabanlı bir VPS üzerinde kurmayı anlatır. Supernode, edge'lerin
birbirini bulmasını sağlar; trafik mümkünse uçlar arasında doğrudan (P2P), mümkün
değilse supernode üzerinden aktarılır.

> Aşağıdaki komutlarda `VPS_IP`, `MGMT_PASSWORD`, `COMMUNITY_NAME` ve `N2N_KEY`
> değerlerini kendi değerlerinizle değiştirin. Yönetim portu `5645` yalnızca
> localhost'a bağlanmalı, dışarıya açılmamalıdır.

## 1. Gereksinimler

- Ubuntu 22.04 / 24.04 / 26.04 (x86_64 veya arm64), root/sudo yetkisi
- Genel (public) IPv4 adresi
- Bulut güvenlik duvarında (Security List / NSG / Security Group) **UDP 7777**
  gelen trafiğine izin verilmesi
  - TCP 7777 isteğe bağlıdır (n2n aux TCP taşıması)
  - **UDP 5645 yönetim portunu dışarı açmayın**
- N2n Lite ayarlarında kullanılacak ortak değerler:
  - Supernode: `VPS_IP:7777`
  - Community, şifreleme anahtarı ve mod (ör. AES-CBC)
  - Her cihaz için benzersiz statik IP ve MAC

## 2. n2n v3 kaynağını derleme

Paket deposundaki n2n sürümü eski olabileceği için 3.0-stable kaynağından derlemek
en güvenilir yoldur. OpenSSL zorunlu değildir; n2n'nin yerleşik AES desteği yeterlidir.

```bash
sudo apt update
sudo apt install -y git cmake build-essential ca-certificates

git clone https://github.com/ntop/n2n.git
cd n2n
git checkout 3.0-stable

# Bu projede test edilen commit:
# 0177e140262911781d5d92371e40de94c504c8ac
```

> Not: Ubuntu 26.04'te gelen CMake 4.x, n2n 3.0-stable'ın eski
> `cmake_minimum_required` satırını reddeder. Yukarıdaki
> `-DCMAKE_POLICY_VERSION_MINIMUM=3.5` bayrağı bu uyumluluk sorununu çözer.

CMake ile derleyin:

```bash
cmake -S . -B build \
  -DCMAKE_BUILD_TYPE=Release \
  -DCMAKE_POLICY_VERSION_MINIMUM=3.5 \
  -DN2N_OPTION_USE_OPENSSL=OFF \
  -DN2N_OPTION_USE_PCAPLIB=OFF \
  -DN2N_OPTION_USE_ZSTD=OFF

cmake --build build -j"$(nproc)" --target supernode edge
```

Derlenen ikilileri sisteme kurun:

```bash
sudo install -m 0755 build/supernode /usr/local/sbin/supernode
sudo install -m 0755 build/edge /usr/local/bin/edge
```

İsteğe bağlı olarak yönetim istemcisi scriptini de kullanabilirsiniz:

```bash
# Kaynak dizinindeki ./scripts/n2n-ctl Python ile çalışır
python3 scripts/n2n-ctl --help
```

## 3. Community listesi

Supernode'a yalnızca izin verilen community'leri kabul ettirmek için sabit isimli
bir community listesi oluşturun:

```bash
sudo mkdir -p /etc/n2n
sudo tee /etc/n2n/community.list >/dev/null <<'EOF'
# Her satirda bir community adi (sabit isim)
mynet
EOF
sudo chmod 0644 /etc/n2n/community.list
```

Aynı isimli birden fazla community satırı ekleyebilirsiniz; Android istemcisindeki
**Community** alanı buradaki adla birebir aynı olmalıdır.

## 4. Systemd servisi

`/etc/systemd/system/n2n-supernode.service` dosyasını oluşturun. Aşağıdaki örnek
çalışan kurulumla aynıdır; parola kısmını değiştirin:

```ini
[Unit]
Description=n2n v3 supernode
After=network-online.target
Wants=network-online.target

[Service]
Type=simple
ExecStart=/usr/local/sbin/supernode -f -p 7777 -c /etc/n2n/community.list -t 5645 --management-password MGMT_PASSWORD
Restart=on-failure
RestartSec=2
User=nobody
Group=nogroup
NoNewPrivileges=true
PrivateTmp=true
ProtectSystem=strict
ProtectHome=true
ProtectKernelTunables=true
ProtectKernelModules=true
ProtectControlGroups=true
RestrictAddressFamilies=AF_INET AF_INET6

[Install]
WantedBy=multi-user.target
```

Ardından servisi etkinleştirip başlatın:

```bash
sudo systemctl daemon-reload
sudo systemctl enable --now n2n-supernode
sudo systemctl status n2n-supernode --no-pager
```

Logları takip edin:

```bash
journalctl -u n2n-supernode -f
```

Başarılı başlangıçta şuna benzer satırlar görürsünüz:

```text
supernode is listening on UDP 7777 (main)
supernode opened TCP 7777 (aux)
supernode is listening on UDP 5645 (management)
supernode started
```

## 5. Port ve güvenlik duvarı kontrolü

Supernode'un dinlediğini doğrulayın:

```bash
sudo ss -lunpt | grep -E '7777|5645'
```

Beklenen durum:

- `0.0.0.0:7777` UDP ve TCP: dışarıdan erişilebilir olmalı
- `127.0.0.1:5645` UDP: yalnızca yerel yönetim için

Bulut sağlayıcınızın güvenlik duvarında **UDP 7777** için gelen (ingress) kuralı
ekleyin. VPS üzerinde `ufw` kullanıyorsanız:

```bash
sudo ufw allow 7777/udp
sudo ufw allow 7777/tcp   # isteğe bağlı
```

Yönetim portu `5645` için dışarıdan erişim kuralı **açmayın**.

## 6. Yerel Linux edge ile test

Aynı VPS üzerinde veya başka bir Linux makinede n2n edge ile bağlanıp supernode'u
doğrulayabilirsiniz. Örnek (Android istemcisiyle aynı community/anahtar/mod):

```bash
sudo N2N_KEY='N2N_KEY' /usr/local/bin/edge \
  -f -c mynet -A3 \
  -a static:10.99.0.2/24 \
  -m 02:11:22:33:44:02 \
  -d tap0 -M 1290 \
  -l VPS_IP:7777 -v
```

- `-A3`: AES-CBC dönüşümü (Android'de **AES-CBC** seçin)
- `-M 1290`: MTU
- Anahtarı komut satırına yazmamak için `N2N_KEY` ortam değişkeni kullanılır
- Her cihazda IP ve MAC farklı olmalıdır

Edge logunda `REGISTER_SUPER_ACK` görürseniz kayıt başarılıdır.

Android uygulamasında aynı değerleri girin:

| Alan | Örnek |
|---|---|
| Supernode | `VPS_IP:7777` |
| Community | `mynet` |
| Key | `N2N_KEY` |
| Encryption mode | `AES-CBC` |
| Header encryption | Kapalı (tüm taraflarda aynı olmalı) |
| IP / Netmask | `10.99.0.3` / `255.255.255.0` |
| MAC | Benzersiz, ör. `02:11:22:33:44:03` |
| MTU | `1290` |

## 7. Kayıtlı edge'leri ve istatistikleri görme

Yönetim portu üzerinden kayıtlı edge'leri listeleyin:

```bash
python3 scripts/n2n-ctl -t 5645 -k 'MGMT_PASSWORD' communities
python3 scripts/n2n-ctl -t 5645 -k 'MGMT_PASSWORD' edges
python3 scripts/n2n-ctl -t 5645 -k 'MGMT_PASSWORD' packetstats
```

`edges` çıktısında her cihaz için şuna benzer satırlar görünür:

```text
m ip4addr      macaddr           sockaddr            desc
  10.99.0.2/24 02:11:22:33:44:02 203.0.113.10:56189  linux-edge
  10.99.0.3/24 02:11:22:33:44:03 203.0.113.10:57430  n2nlite
```

Not: Supernode normal log dosyasına her edge kaydını ayrı ayrı yazmaz. Kayıtlı
cihazları görmek için yönetim API'sindeki `edges` komutunu kullanın.

Community listesini değiştirdikten sonra servisi yeniden başlatabilir veya
yönetim API'siyle yeniden yükleyebilirsiniz:

```bash
python3 scripts/n2n-ctl -t 5645 -k 'MGMT_PASSWORD' reload_communities
```

## 8. Sorun giderme

- **Edge kayıt olamıyor:** Bulut güvenlik duvarında UDP 7777 açık mı, supernode
  servisi çalışıyor mu, `-l VPS_IP:7777` doğru mu kontrol edin.
- **Community reddediliyor:** `/etc/n2n/community.list` içindeki isimle edge'in
  `-c` / Android'deki Community alanı birebir aynı olmalı; değişiklikten sonra
  servisi yeniden başlatın veya `reload_communities` çalıştırın.
- **Bağlantı var ama trafik akmıyor:** Tüm taraflarda community, anahtar,
  şifreleme modu ve header encryption ayarı aynı olmalı. IP/MAC çakışması olmamalı.
- **Aynı NAT arkasındaki cihazlar:** Doğrudan P2P mümkün olmayabilir; trafik
  supernode relay üzerinden akar. Supernode'un UDP 7777 erişimi bu durumda kritiktir.
- **Servis hemen kapanıyor:** `journalctl -u n2n-supernode -n 50 --no-pager`
  çıktısını kontrol edin. Genellikle port kullanımda veya ikili/izin hatası olur.

## 9. Güvenlik notları

- `community`, `key` ve `MAC` alanlarını tahmin edilebilir varsayılanlardan seçmeyin.
- Yönetim parolasını güçlü tutun ve `5645` portunu dışarıya açmayın.
- Üretimde kendi release imzalama anahtarınızı kullanın; `n2nlite.jks` gibi test
  anahtarlarını depoya eklemeyin.
- Bu proje GPLv3 lisanslıdır. Dağıtılan APK'larla birlikte ilgili kaynak kodun
  ve lisans metninin sunulması gerekir.

## 10. Yönetim paneli ve hızlı bağlantı API'si

Android uygulamasındaki QR/kısa ağ kodu ile hızlı bağlantı ve uygulama içi
yönetim paneli için `server/n2nlite_api.py` servisini Caddy HTTPS arkasında
yayınlayın. Kurulum adımları ve API uçları:
[`panel-ve-api-kurulumu.md`](panel-ve-api-kurulumu.md).
