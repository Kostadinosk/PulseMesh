<div align="center">

<img src="docs/assets/pulsemesh-logo.png" alt="PulseMesh Icon" width="118" height="118" />

# PulseMesh

**Off-Grid Peer-to-Peer Android Mesh Messenger, Full-Duplex Voice Communicator & Tactical Offline Map**

[![Release](https://img.shields.io/github/v/release/Kostadinosk/PulseMesh?style=flat-square&logo=github&label=Release&color=19E68C)](https://github.com/Kostadinosk/PulseMesh/releases/tag/v2.5.0)
[![Platform](https://img.shields.io/badge/Android%20%2B%20iPhone%20PWA-API%2024--36%20%7C%20iOS%20Safari-38CFFF?style=flat-square&logo=android&logoColor=white)](https://github.com/Kostadinosk/PulseMesh/releases/tag/v2.5.0)
[![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](https://github.com/Kostadinosk/PulseMesh)
[![Encryption](https://img.shields.io/badge/Crypto-PMDR3%20Double%20Ratchet%20%2B%20AES--256--GCM-FFB02E?style=flat-square)](docs/PROTOCOL.md)
[![Audit Status](https://img.shields.io/badge/Audit-Not%20Independently%20Audited-E67E22?style=flat-square)](docs/THREAT_MODEL.md)
[![License: GPL-3.0-only](https://img.shields.io/badge/License-GPL--3.0--only-0088E6?style=flat-square)](LICENSE)

> **Not independently audited**: PulseMesh uses standard platform primitives (Android JCA/BoringSSL and W3C WebCrypto), but its protocol and implementation have not undergone an independent third-party security audit. Review [docs/THREAT_MODEL.md](docs/THREAT_MODEL.md) before relying on it in sensitive environments.

[**Live Website**](https://kostadinosk.github.io/PulseMesh/) &bull;
[**iPhone PWA & Web Node**](https://kostadinosk.github.io/PulseMesh/web/) &bull;
[**Download Full APK (v2.5.0)**](https://github.com/Kostadinosk/PulseMesh/releases/download/v2.5.0/app-full-release.apk) &bull;
[**Download Lite APK (v2.5.0)**](https://github.com/Kostadinosk/PulseMesh/releases/download/v2.5.0/app-lite-release.apk) &bull;
[**Protocol Spec**](docs/PROTOCOL.md) &bull;
[**Threat Model**](docs/THREAT_MODEL.md) &bull;
[**Security Policy**](SECURITY.md)

</div>

---

## Overview

**PulseMesh** (`com.KostadinosK.pulsemesh`) is a 100% FOSS peer-to-peer communication app for Android and iOS/Web devices built for environments where cellular and internet networks are unavailable or degraded. By combining local smartphone radios (**Bluetooth Low Energy `0xCAFE`/`0xCAFF` & L2CAP**, **Wi-Fi Direct & Auto-Hotspot subnets**, **USB/Ethernet tethering**, and **LoRa / Meshtastic / MeshCore USB-OTG & BLE companions**) with an optional internet bridge, PulseMesh discovers nearby nodes, routes multi-hop encrypted text and voice (`Full` edition), and shows positions and waypoints on an offline map.

## Two 100% FOSS Android Flavors

| Edition | APK Asset | Included FOSS Stack | Best For |
| :--- | :--- | :--- | :--- |
| **Full** | `app-full-release.apk` | Native FOSS WebRTC calls & PTT walkie-talkie (Opus + AEC3 + NetEQ), SQLCipher encrypted Room DB, MapLibre Native offline vector maps, CameraX + ZXing live QR scanner | Daily drivers & full voice + map deployments |
| **Lite** | `app-lite-release.apk` | Pure-AOSP lightweight build (Android Keystore field encryption, Canvas raster + radar map, ZXing gallery/URI pairing; excludes calls and walkie-talkie) | Low-end devices, minimal storage, fast offline APK beaming |

---

## What's new in 2.5.0

- **Calls with one contact are encrypted**, or they do not connect. Both sides need 2.5.0. Group calls and the walkie-talkie are open to whoever receives them.
- **Files and photos in private and group chats are encrypted.** They go only between phones that reach each other over Bluetooth or Wi-Fi.
- **Location stays out of the public relay room**, except what you send on purpose (SOS, waypoints, text you write).
- **Web push** for the web app. The push carries no content.
- **Group changes, edits, unsends and receipts are checked against keys.** See the [Threat Model](docs/THREAT_MODEL.md) for the limits that remain.

## What's new in 2.4.x

- **Calls connect again over Wi-Fi:** a phone's ID now always matches its key, so other phones no longer drop its call accept (2.4.0).
- **Hybrid phones find each other:** they join a shared live room on the relay, and every phone uses one app-wide channel key. That key is public, so it does not keep the shared channel private; direct chats, groups and calls with one contact have their own end-to-end keys; group calls and the walkie-talkie are not encrypted (2.4.1 and 2.4.2).
- **Hybrid says what is wrong:** the top bar shows "Hybrid: set @username" when no username is registered, and Connection Doctor shows the channel room status (2.4.6).
- **Hybrid keeps its connection and goes off-grid by itself** when there is no internet, and resumes when it returns (2.3.7, 2.3.8).

## What's new in 2.3.2

- **Group calls sound right:** people talking at the same time are mixed instead of played one after another.
- **Calls are safer:** a walkie-talkie press can no longer answer a call, and late call or voice packets are dropped.
- **Maps work with no setup:** satellite (Sentinel-2) everywhere, street and topo with hillshade in Full (OpenFreeMap). No account or key.
- **Simpler setup, a Bluetooth-off banner, change password, and a username picker** with live availability and suggestions.
- **Share your internet:** a guided screen walks you through the phone's hotspot.
- **Smarter relaying:** weak-signal phones repeat first and strong ones skip repeats already made; new messages start with 10 hops (max 15).
- **New icon** and a [privacy policy](https://kostadinosk.github.io/PulseMesh/privacy.html).

### Earlier: 2.3.1


- **Pause and resume app updates**, and the downloaded update is kept until it is installed. A broken download continues where it stopped.
- The Wi-Fi button in a private chat shows only for people who are close and not yet on Wi-Fi with you.
- Known problem (see the [changelog](CHANGELOG.md)): off-grid discovery, calls and the automatic Wi-Fi Direct invite need retesting with Bluetooth on.

### Earlier: 2.3.0

- **One relay.** Self-hosted relays are gone; the app talks only to the PulseMesh relay (still blind to message content, but it sees metadata, see the [Threat Model](docs/THREAT_MODEL.md)). Anyone with a saved custom relay is moved over once and told. The old Go relay is kept on the [`archive/go-relay`](https://github.com/Kostadinosk/PulseMesh/tree/archive/go-relay) branch.
- **Shared Kotlin module** (`:shared`) holds platform-neutral logic (packet model, relay rules, call quality, error correction) as groundwork for an iPhone app. See [docs/dev/SHARED_MODULE.md](docs/dev/SHARED_MODULE.md).
- Carries over 2.2.8: faster chat list, database indexes, QR camera scanning fix.

Full list: [CHANGELOG.md](CHANGELOG.md).

## Key Features (v2.5.0)

| Module | Highlights |
| :--- | :--- |
| **Offline Tactical Map 2.0** | MapLibre Native vector maps (`full`) and Canvas raster/radar map (`lite`), `.mbtiles`/`.pmtiles` offline pack import, custom region downloader, Topo/Satellite/Radar layers, compass rotation, bearing/distance ruler, live breadcrumbs, GPX 1.1 & KML 2.2 import/export, and ATAK Cursor-on-Target (CoT) UDP multicast bridge (`239.2.3.1:6969`). |
| **Camera QR, NFC & Offline APK Beaming** | CameraX + ZXing live QR scanner (`full`) and gallery/URI decoder (`lite`) for 1-scan contact add (with `PMDR3:` signed prekeys), safety-number verification, group invites, random `PMCK3:` channel key sharing, and Wi-Fi Hotspot join; NFC Tap-to-Pair HCE (`AID F050554C53454D455348`) & Reader Mode; Offline P2P APK Beaming via built-in Hotspot Portal (`/download/pulsemesh.apk` + `.sha256`). |
| **External LoRa Companion** | Pure-AOSP USB-OTG serial & BLE GATT companion bridge for **Meshtastic** and **MeshCore** radios for multi-kilometer off-grid hops. |
| **Voice Hub & Calling (`Full`)** | Encrypted calls with a contact (Opus + AEC3 over WebRTC, or AES-256-GCM sound over the mesh), Android Telecom `ConnectionService`, lock-screen call cover, audio route picker, open walkie-talkie channels and group calls (not encrypted), and hardware volume-button PTT. |
| **Modular Vite Web & iPhone PWA** | Single-file Vite pipeline (`web-pwa/`) auto-synced to the Android hotspot page (`app/src/main/assets/`) and GitHub Pages (`docs/web/`), `PMDR3:` Double Ratchet, `PM3:` stretched channel keys, relay WebSocket and TURN, Web Push (iOS 16.4+ Home Screen apps and desktop browsers), local HTTPS with a 30-day certificate whose fingerprint you compare (no Root CA is installed), and EN/EL localization. |
| **Hardened Crypto & Verified Updates** | Fail-closed Double Ratchet DMs (`PMDR3:` with ECDSA-signed `P-256` prekeys; no silent fallback to static ECDH or plaintext), `PV3:` 12+ character passphrase account vaults, `PM3:` stretched channel keys with domain-separated topics, Biometric/PIN local App Lock, and fail-closed **SHA-256 + signing-certificate verified in-app APK updater** (`PackageInstaller`). |

---

## Multi-Transport Architecture & Third-Party Relays

| Layer | Transport | Protocol / Interface | Primary Role |
| :---: | :--- | :--- | :--- |
| **1** | **BLE Advertising Beacons** | Rotating ID beacon, plus a `0xCAFE`/`0xCAFF` compatibility beacon | Discovery. The compatibility beacon (on by default) shows node ID, name, battery and, with sharing on, position. |
| **2** | **BLE GATT & L2CAP CoC** | Service `0x0000CAFF` + L2CAP CoC | Bi-directional multi-hop text, file chunks, key exchange, and pure-BLE frames. |
| **3** | **Wi-Fi Direct & Auto-Hotspot** | `UDP 45888` / `TCP 45889` / mDNS / Portal `:8080` & HTTPS `:8443` | Local subnet routing, voice, the browser page for iPhones, and offline APK sharing. |
| **4** | **IPv6 Link-Local & USB/Eth** | `ff02::1` / `usb0` / `rndis0` / `eth0` | Zero-DHCP ad-hoc wireless and zero-RF wired tethering. |
| **5** | **LoRa Hardware Companion** | Meshtastic (`0x94 0xC3` Protobuf / BLE) & MeshCore (`<`/`>` / NUS) | Multi-kilometer off-grid hops via external USB-OTG or BLE LoRa transceivers. |
| **6** | **Optional Internet Relay (Cloudflare Worker)** | Cloudflare Workers/D1/Durable Objects (`@username` claims, vaults, inbox, team channel broadcasts, WebRTC signaling/TURN) | Encrypted internet bridge. Hybrid Internet Mode is on by default for new installs, with a first-run notice and a one-tap switch to off-grid only; it is hard-blocked in Off-Grid Mode. |

**Third-Party Relay Disclosure**: New installs start in Hybrid Internet Mode with the PulseMesh community blind relay pre-configured, and the first-run notice says so; existing installs keep whatever they chose. There is one relay and no self-hosting (removed in 2.3.0). When Hybrid Internet Mode is enabled, channel messages (`PM3:`, readable by anyone who has the channel key, which is public unless you set a team key), optional `@username` accounts, private vault storage, async DM inboxes, and WebRTC signaling/TURN run through the PulseMesh **Cloudflare Worker** (`pulsemesh-username-relay.pulsemesh.workers.dev`). The relay can observe IP addresses, packet sizes, who sends to whom, and timing, even though private and group messages are end-to-end encrypted. Web Push, for the web app only, goes through the browser vendor's push server (Apple, Google, Mozilla or Microsoft) without any content. You can turn the relay off in Settings. See [docs/THREAT_MODEL.md](docs/THREAT_MODEL.md) for full details.

---

## Cryptography & `@username` Vaults

For exact wire formats, KDF parameters, and handshake proofs, see **[docs/PROTOCOL.md](docs/PROTOCOL.md)**.

- **1-to-1 Direct Messages (`PMDR3:`)**: Double Ratchet over NIST `P-256` (`secp256r1`) + RFC 5869 `HKDF-SHA256` + `AES-256-GCM` with ECDSA-signed rotating prekeys (`SPK`) and disposable initiator ephemerals (`EK`) so Message 0 has forward secrecy and long-term identity keys never double as ratchet keys. Outgoing DMs fail closed (`"secure session could not be established"`) rather than silently falling back to static ECDH or plaintext. Legacy `PMDR2:` (for pre-v2.1.5 peers without signed prekeys) and read-only legacy `E2EE_ECDH_V2:` DMs display explicit warnings in the UI.
- **Team Channels (`PM3:` & `PMCK3:`)**: No default shared passphrase. Users must set an 8+ character team passphrase or generate a random 256-bit `PMCK3:` key (sharable as a QR code). Channel AES-256-GCM keys and relay room names (`pm3_...`) are derived with `210,000` iterations of `PBKDF2-HMAC-SHA256` using separate domain-separated salts (or `HKDF-SHA256` for `PMCK3:` keys) so room names do not leak the encryption key input. Legacy `PM2:` decryption is retained only for non-default user passphrases.
- **Optional `@username` Accounts (`PV3:`)**: PulseMesh works anonymously offline without an account. Claiming an optional `@username` signs the claim with ECDSA `P-256` (`PM_CLAIM_V2`), encrypts identity key vaults (`PV3:`) with `600,000` iterations of `PBKDF2-HMAC-SHA256` requiring a `>= 12` character non-numeric passphrase or a 128-bit `PMRK-...` Recovery Key, and derives `deriveVaultUnlockProof` at `600,000` iterations (aligned from `100,000` in v2.1.6, with legacy 100k recovery compatibility under the Worker's 5-attempt lockout). Vaults are never sent in mesh broadcasts. Short numeric PINs are restricted strictly to local device App Lock (`100,000` iterations of `PBKDF2-HMAC-SHA256`).
- **API 24+ Portable KDF**: Android 8.0+ (API 26+) uses native JCA `PBKDF2WithHmacSHA256`; Android 7.0-7.1 (API 24-25) uses a bundled RFC 8018 `PBKDF2-HMAC-SHA256` implementation over platform `HmacSHA256` with no silent SHA-1 fallback.
- **Verified Software Updates**: Every release ships `.sha256` checksums; the in-app updater verifies both SHA-256 digest and Android signing certificate match before invoking `PackageInstaller`.

---

## Building from Source

- **Prerequisites**: Android Studio, JDK 25 for the Gradle daemon (see `gradle/gradle-daemon-jvm.properties`), Android SDK 36 (`minSdk = 24`), Node.js 22+ (for `web-pwa`).

```bash
git clone https://github.com/Kostadinosk/PulseMesh.git
cd PulseMesh

# Build & sync the modular Vite Web/iPhone PWA into Android assets + docs/web/
npm --prefix web-pwa ci
npm --prefix web-pwa run build:sync
npm --prefix web-pwa test

# Relay contract tests (local, never the live relay) and the docs check
node --no-warnings --test relay-contract-tests/*.test.mjs
node ci/check-docs.mjs

# Run Lite and Full Android unit test suites sequentially
./gradlew :app:testLiteDebugUnitTest --no-daemon
./gradlew :app:testFullDebugUnitTest --no-daemon

# Build Lite and Full release APKs
./gradlew :app:assembleLiteRelease :app:assembleFullRelease --no-daemon
```

See **[CONTRIBUTING.md](CONTRIBUTING.md)** for repository constraints, 16KB ELF alignment checks, and PR guidelines.

---

## Permissions

PulseMesh requests runtime permissions strictly per active capability and gates Foreground Service types on Android 14-16 (`targetSdk 36`):
- `BLUETOOTH_SCAN`, `BLUETOOTH_ADVERTISE`, `BLUETOOTH_CONNECT`: BLE mesh discovery, GATT/L2CAP transport, and BLE LoRa companions
- `ACCESS_FINE_LOCATION`, `ACCESS_COARSE_LOCATION`: BLE/Wi-Fi Direct discovery and optional tactical map GPS pins
- `NEARBY_WIFI_DEVICES`, `ACCESS_WIFI_STATE`, `CHANGE_WIFI_STATE`, `CHANGE_WIFI_MULTICAST_STATE`: Local hotspot, Web Portal, and ATAK CoT multicast
- `RECORD_AUDIO`, `MODIFY_AUDIO_SETTINGS`: Full-duplex voice calls and PTT walkie-talkie (`Full` edition)
- `CAMERA`, `NFC`, `REQUEST_INSTALL_PACKAGES`: Optional QR scanning, NFC Tap-to-Pair HCE, and verified in-app APK updates

---

## Install & verify

Download the APK from the [latest release](https://github.com/Kostadinosk/PulseMesh/releases/latest) (**Full** has camera QR, maps and calls; **Lite** is small). Releases from 2.5.0 on are signed with a new key, whose SHA-256 is:

```text
01c222644c9e243b42dcd3d2e2e3f8a5530a7ad9e7f5986fb40440bc295de8c6
```

**Coming from 2.4.9 or older?** Those versions were signed with another key (`d50c0a5f22027b7e44f79f53f7775f38887e4b531de58a078d174aae0845e0f6`), so Android cannot update them. Uninstall the old app, then install the new one. Uninstalling deletes your chats, and the `.pmbackup` file of the old app does **not** contain chats, contacts or groups. It keeps only your identity, emergency card and channel. An account with an @username also keeps an online backup of recent chats, which you get back by logging in.

Check it with `apksigner verify --print-certs app-full-release.apk`. For maintainers: build and distribution notes are in [docs/dev/DISTRIBUTION.md](docs/dev/DISTRIBUTION.md).

---

## Bug Reports, Security & Contact

- **Security Vulnerability Reporting**: See **[SECURITY.md](SECURITY.md)** (private GitHub Security Advisories)
- **Privacy Policy**: [kostadinosk.github.io/PulseMesh/privacy.html](https://kostadinosk.github.io/PulseMesh/privacy.html)
- **Website Contact & Report Builder**: [kostadinosk.github.io/PulseMesh/contact.html](https://kostadinosk.github.io/PulseMesh/contact.html)
- **GitHub Issues**: [github.com/Kostadinosk/PulseMesh/issues](https://github.com/Kostadinosk/PulseMesh/issues)
- **Instagram**: [@pulsemesh_app](https://www.instagram.com/pulsemesh_app/)
- **TikTok**: [@pulsemesh.app](https://www.tiktok.com/@pulsemesh.app)

---

## Disclaimer & Limitation of Liability

This software is provided strictly for educational, experimental, and research purposes. It is distributed **"AS IS"**, without warranty of any kind, express or implied, including but not limited to warranties of merchantability, fitness for a particular purpose, reliability, or security.

- **Not Independently Audited**: PulseMesh has not received an independent third-party cryptographic or security audit.
- **Not for Life-Safety Use**: Do not rely on PulseMesh as a primary means of communication in life-safety, search-and-rescue, medical, or critical emergency situations.
- **Root & Hardware Modifications**: Features that execute privileged (`su`) commands or alter radio power-management parameters are used entirely at the user's own risk.
- **Regulatory Compliance**: Users are solely responsible for ensuring that their use of this software, encryption, and radio transmissions complies with all applicable local laws and telecommunications regulations.
- **Non-Affiliation Notice**: PulseMesh (`com.KostadinosK.pulsemesh`) is an independent open-source off-grid mesh networking project by Konstantinos Kourtis (`@Kostadinosk`) and is not affiliated with, endorsed by, or connected to `pulsemesh.io` or any other commercial entity.

---

## License & Trademark Policy

Released under the **[GNU General Public License v3.0 (`GPL-3.0-only`)](LICENSE)**.

Pursuant to **GPL-3.0 Section 7(e)**, the **PulseMesh** name, custom app icon, and branding remain the exclusive property of Konstantinos Kourtis. See **[TRADEMARK.md](TRADEMARK.md)** for full brand reservation terms.
