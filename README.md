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

- Supernode: `host:port` (e.g. `1.2.3.4:7777` or `vpn.example.com:7777`).
- Community, encryption key and mode (`AES-CBC`, `ChaCha20`, `Twofish`, `Speck-CTR`, or none).
- Static device IPv4 address + netmask (e.g. `10.10.0.2` / `255.255.255.0`), unique per device.
- Device MAC address (button generates a random locally-administered one; must be unique).
- MTU (default 1290), header encryption checkbox (experimental; enable on all peers).

Settings are stored in SharedPreferences. The first connect asks Android for VPN
permission. Status: CONNECTING / CONNECTED / SUPERNODE_DISCONNECT / DISCONNECT / FAILED.
Logs: `/data/data/io.n2nlite/files/n2n.log` (view with `adb shell run-as io.n2nlite cat files/n2n.log`).

## Build (on the VPS, no Gradle)

Requirements: JDK 17 at `~/tools/jdk-17`, Android SDK at `~/android-sdk` with
platform android-34, build-tools 34.0.0, NDK 26.1.10909125, cmake 3.22.1, python3.

    ./build.sh                    # output: build/n2nlite.apk
    ABIS="arm64-v8a" ./build.sh   # single ABI

The build runs CMake directly with the NDK toolchain, then aapt2 + javac + d8 +
zipalign + apksigner. The APK is signed with the local test keystore
`n2nlite.jks` (alias/password `n2nlite`); replace it with your own release key
before distributing.

## Install

    scp ubuntu@YOUR_VPS_IP:~/n2nlite/n2nlite.apk .
    adb install -r n2nlite.apk

## VPS supernode setup

See [`docs/vps-supernode-kurulumu.md`](docs/vps-supernode-kurulumu.md) for a
step-by-step Turkish guide to building and running an n2n v3 supernode on a VPS
with systemd, community restrictions, firewall rules, and management commands.

## Source layout

- `app/src/main/java/io/n2nlite/`: MainActivity, N2nService (VpnService), EdgeCmd/EdgeStatus.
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

This project is not affiliated with the upstream authors. Because it is GPLv3,
any distributed APK must be accompanied by the corresponding source and license.
