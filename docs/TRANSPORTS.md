# PulseMesh Transport Architecture and Fallback Specification (`docs/TRANSPORTS.md`)

> **Status**: Architecture design specification for the `v2.1.8` transport hardening and graceful fallback release. All cryptographic primitives and link-security integrations align with [PROTOCOL.md](file:///Users/konstantinoskourtis/antigravity/Untitled/docs/PROTOCOL.md) and [THREAT_MODEL.md](file:///Users/konstantinoskourtis/antigravity/Untitled/docs/THREAT_MODEL.md).

---

## 1. Design Goals

1. **Secure-by-default local transports**: Zero cleartext credential broadcasts, zero hardcoded or beacon-derived Wi-Fi passphrases, authenticated local web portal sessions, and authenticated/encrypted BLE and Wi-Fi links integrated with the `PMDR3:` / Noise session layer.
2. **Wi-Fi Aware is preferred, never mandatory**: Many Android phones (and all iPhones and Android 7-8 devices without NAN hardware) lack Wi-Fi Aware. Its absence is treated as a normal operating state with deterministic fallback, explicit UI status reporting, and graceful feature degradation.
3. **Zero mandatory third-party operators**: Everything works without Cloudflare, GitHub or proprietary map tiles; the single internet relay (Cloudflare) is optional and can be turned off.
4. **Simple, testable routing**: Capability-based routing in `LinkCostRouter`, bounded deduplication caches, signed mesh headers with flood control, and deterministic multi-node simulation tests.

---

## 2. Transport Matrix

| Transport | Typical Range | Effective Throughput | Typical Latency | Battery Impact | Min API / Platform | Security (Current -> Target) | Fallback Position | Status |
| :--- | :--- | :--- | :--- | :--- | :--- | :--- | :---: | :--- |
| **Wi-Fi Aware (NAN Data-Path)** | 30 to 100 m (LOS) | 20 to 150 Mbps | 15 to 40 ms | Medium (duty-cycled NAN cluster) | Android 8.0+ (API 26) discovery; Android 10+ (API 29) data-path; `NEARBY_WIFI_DEVICES` on API 33+ | Current: hardcoded `"pulsemesh-nan-v14"` PSK, unauthenticated discovery.<br>Target: per-pair CSPRNG secret expanded via HKDF-SHA256 (`setPskPassphrase` / `setPmk`) + `PMDR3:` / Noise link session. | **1** (Preferred P2P high-speed) | **Production** (optional hardware) |
| **Wi-Fi Direct (P2P Group)** | 30 to 100 m | 15 to 80 Mbps | 20 to 50 ms | Medium-High (GO active beacon) | Android 7.0+ (API 24); custom SSID/PSK on Android 10+ (API 29) | Current: guessable `DIRECT-PM-$nodeShort` / `pulsemesh$nodeShort` + cleartext BLE/DNS-SD leak.<br>Target: CSPRNG / HKDF-derived group name & passphrase delivered only via QR/NFC or `PMDR3:` E2EE DM; zero cleartext broadcasts. | **2a** (Primary Wi-Fi fallback when Aware unavailable) | **Production** |
| **LocalOnlyHotspot + Web Portal** | 20 to 60 m | 15 to 60 Mbps | 20 to 60 ms | High (SoftAP radio active) | Android 8.0+ (API 26) host (system approval dialog on API 29+); any iOS/Android/Desktop browser client | Current: open `/api/*` & `/ws`, CORS `*`, spoofable `clientNodeId`, 10-year root CA over plain HTTP.<br>Target: per-session 256-bit portal token, strict same-origin CORS, server-bound `clientNodeId`, <= 30-day Keystore-backed leaf TLS cert pinned by SHA-256 fingerprint in QR, zero plain-HTTP `.mobileconfig`. | **2b** (Primary iPhone / browser bridge & Wi-Fi fallback) | **Production** |
| **USB / Ethernet LAN (IPv4 / IPv6 Link-Local)** | Cable / local switch | 100 to 1000 Mbps | 1 to 10 ms | Low (wired / tethered) | Android 7.0+ (API 24) | Current: unauthenticated UDP/TCP LAN discovery.<br>Target: gated behind off-by-default `"Experimental transports"` setting; requires authenticated session handshake before accepting data. | **3** (Opt-in wired/LAN link) | **Experimental** (off by default) |
| **BLE L2CAP CoC (Credit-Based)** | 15 to 60 m (up to 150 m Coded PHY) | 80 to 400 kbps | 30 to 120 ms | Low-Medium | Android 10+ (API 29) | Current: `listenUsingInsecureL2capChannel`, newline JSON framing (`readLine`), `0xCAFE`/`0xCAFF` 16-bit UUID.<br>Target: secure L2CAP sockets + application-layer `PMDR3:` / Noise handshake, length-prefixed binary `PMB2` framing with version byte, custom 128-bit service UUID, rotating 8-byte `HMAC(key, epoch)` beacon IDs. | **4** (Primary BLE data link on API 29+) | **Production** |
| **BLE GATT (Chunked Characteristics)** | 10 to 40 m | 4 to 20 kbps | 150 to 600 ms | Low | Android 7.0 to 9.0 (API 24 to 28) fallback | Current: plain `PERMISSION_READ`/`PERMISSION_WRITE`, fixed `delay()` pacing, 12-byte cleartext beacon with GPS/battery/callsign.<br>Target: API 24-28 fallback only; encrypted/bonded access + application handshake, MTU-based fragmentation, short text and verified SOS only. | **5** (Legacy BLE fallback) | **Fallback** (API 24-28 only) |
| **LoRa (Meshtastic / MeshCore Companion)** | 2 to 15+ km (LOS) | 0.3 to 5 kbps (SF/BW dependent) | 1 to 10 s | Very Low (offloaded to external radio) | Android 7.0+ (API 24) via BLE or USB-OTG serial | Current: hand-written `MeshtasticWireCodec` without fuzz tests or strict payload budgeting.<br>Target: private portnum (`PRIVATE_APP = 256`), E2EE payloads fragmented to ~200 bytes, text/SOS/location only (no files or voice), fuzz-tested with golden vectors. | **6** (Long-range off-grid narrowband) | **Production** (hardware accessory) |
| **Acoustic 50-baud FSK** | 0.3 to 5 m (air-gap) | ~6 bytes/s (50 baud, 20 ms symbols) | ~40 s per 72-byte frame | Low (speaker/mic burst) | Android 7.0+ (API 24), iOS/Desktop Web Audio API | Current: mislabeled "Bell 202" (Bell 202 is 1200 baud); `SHA-256` single-pass key derivation with default `"pulsemesh-tactical"`.<br>Target: renamed to reflect 50-baud FSK reality, stretched KDF with per-message salt, scoped to experimental near-field pairing and key verification. | **7** (Air-gap pairing & key verification) | **Experimental** |
| **Internet Relay (`/v1` HTTP + WS)** | Global (internet) | 1 to 50+ Mbps | 50 to 300 ms | Low (WebSocket / UnifiedPush) | Any Android / iOS / Desktop with IP connectivity | One relay: the PulseMesh Cloudflare Worker (`workers.dev`). `ntfy.sh` was removed in 2.1.8; self-hosted relays were removed in 2.3.0 (Go server archived on `archive/go-relay`). | **8** (Internet bridge when Hybrid Mode enabled) | **Production** (opt-in) |

---

## 3. Device-Capability Matrix

PulseMesh supports `minSdk = 24` (Android 7.0) through `targetSdk = 35` (Android 15/16) plus iOS/iPadOS and Desktop browsers via the single-file offline PWA.

| Platform / Device Class | Wi-Fi Aware (NAN) | Wi-Fi Direct (P2P) | LocalOnlyHotspot | BLE L2CAP CoC | BLE GATT | LoRa Companion | Acoustic 50-baud FSK | Open Relay (`/v1`) | Required Runtime Permissions (Wi-Fi / BLE) |
| :--- | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :---: | :--- |
| **Android 7.0-7.1 (API 24-25)** | No | Yes (system flow) | No | No | **Yes (Primary BLE)** | Yes (BLE / USB-OTG) | Yes | Yes | `ACCESS_FINE_LOCATION` (BLE/Wi-Fi P2P), `BLUETOOTH` |
| **Android 8.0-8.1 (API 26-27)** | Discovery only (no data-path) | Yes (system flow) | Yes | No | **Yes (Primary BLE)** | Yes | Yes | Yes | `ACCESS_FINE_LOCATION` |
| **Android 9 (API 28)** | Discovery only | Yes (system flow) | Yes | No | **Yes (Primary BLE)** | Yes | Yes | Yes | `ACCESS_FINE_LOCATION` |
| **Android 10-12 (API 29-32), no Aware HW** | No (normal state) | **Yes (custom SSID/PSK)** | Yes (system dialog) | **Yes (Primary BLE)** | Fallback | Yes | Yes | Yes | API 29-30: `ACCESS_FINE_LOCATION`; API 31-32: `BLUETOOTH_SCAN` + `BLUETOOTH_CONNECT` + `BLUETOOTH_ADVERTISE` + `ACCESS_FINE_LOCATION` |
| **Android 10-12 (API 29-32), with Aware HW** | **Yes (Preferred)** | Yes (fallback) | Yes (system dialog) | **Yes** | Fallback | Yes | Yes | Yes | Same as above |
| **Android 13-16 (API 33-36), no Aware HW** | No (normal state) | **Yes (custom SSID/PSK)** | Yes (system dialog) | **Yes (Primary BLE)** | Fallback | Yes | Yes | Yes | `NEARBY_WIFI_DEVICES` (`neverForLocation`) + `BLUETOOTH_SCAN`/`CONNECT`/`ADVERTISE` |
| **Android 13-16 (API 33-36), with Aware HW** | **Yes (Preferred)** | Yes (fallback) | Yes (system dialog) | **Yes** | Fallback | Yes | Yes | Yes | `NEARBY_WIFI_DEVICES` (`neverForLocation`) + `BLUETOOTH_SCAN`/`CONNECT`/`ADVERTISE` |
| **iOS / iPadOS Safari PWA (16.4+)** | No | No | Client via Android Host Portal (`https://<ip>:8443`) | No (Web Bluetooth unavailable in Safari) | No | No | Yes (Web Audio) | Yes (WS + VAPID Push) | Camera (QR scan), Microphone (voice/acoustic) |
| **Desktop Browser PWA** | No | No | Client via Android Host Portal | No | No | No | Yes (Web Audio) | Yes (WS + VAPID Push) | Camera / Microphone (optional) |

---

## 4. Graceful Fallback Architecture (When Wi-Fi Aware Is Unavailable)

### 4.1 Deterministic Fallback Order and `LinkCostRouter` Tiers

`LinkCostRouter.TransportTier` is split into 8 explicit routable tiers (replacing the legacy 4-tier boolean router):

| Priority | `TransportTier` | Base Cost | Max Single Payload | Supported Features |
| :---: | :--- | :---: | :---: | :--- |
| 1 | `WIFI_AWARE` | 10 | 5 MB (stream) | Text, SOS, Location, Voice (full), Files, Map Packs, APK Beam, DTN Bulk |
| 2 | `WIFI_DIRECT_OR_HOTSPOT` | 15 | 5 MB (stream) | Text, SOS, Location, Voice (full), Files, Map Packs, APK Beam, DTN Bulk, iPhone Web Portal |
| 3 | `USB_ETH` (experimental) | 12 | 5 MB (stream) | Same as Wi-Fi when user opts into Experimental Transports |
| 4 | `BLE_L2CAP` | 25 | 64 KB (length-prefixed `PMB2`) | Text, SOS, Location, Voice (low-bitrate codec), Small DTN |
| 5 | `BLE_GATT` | 55 | 2 KB (MTU fragmented) | Short Text, SOS, Location (API 24-28 fallback). File chunks and longer packets go here in parts when no other link takes them |
| 6 | `LORA` | 70 | 200 B (fragmented private portnum) | Text, SOS, Location only (no files, no voice) |
| 7 | `RELAY` | 80 | 64 KB (envelope cap) | Text, SOS, Location, Voice (WebRTC/TURN), file offers but not file chunks (only when Hybrid Mode enabled) |
| 8 | `ACOUSTIC` (experimental) | 95 | 72 B (~40 s/frame) | Near-field Pairing, Key Verification, Emergency Short SOS only |

`planRoute(capabilities: Set<TransportTier>, payloadBytes: Int, packetType: PacketClass)` selects the lowest-cost available tier that supports both the packet class and payload size. If no local link is available and Hybrid Mode is off, it returns `RouteDecision.QueuedDtn` rather than falsely claiming `BLE_GATT`.

### 4.2 Dynamic Wi-Fi Aware Lifecycle (`ACTION_WIFI_AWARE_STATE_CHANGED`)

1. Static hardware support is detected via `HardwareDetector.supportsWifiAware` (`API 26+` + `PackageManager.FEATURE_WIFI_AWARE`).
2. Runtime availability is checked via `WifiAwareManager.isAvailable()` AND tracked continuously via a registered `BroadcastReceiver` for `WifiAwareManager.ACTION_WIFI_AWARE_STATE_CHANGED`.
3. Whenever Wi-Fi is disabled, a SoftAP/LocalOnlyHotspot starts (which preempts NAN on most SoCs), or Android location/nearby permissions change, `ACTION_WIFI_AWARE_STATE_CHANGED` fires:
   - Active NAN sessions and data-path `NetworkCallback`s are cleanly torn down.
   - `WIFI_AWARE` is removed from the active capability set.
   - `LinkCostRouter` automatically re-plans active peer routes to the next best common link (`WIFI_DIRECT_OR_HOTSPOT` -> `BLE_L2CAP` -> `BLE_GATT` -> `LORA`).
   - When Aware becomes available again, sessions re-attach automatically and peers upgrade back to `WIFI_AWARE` on the next link negotiation.

### 4.3 Mixed-Mesh Per-Pair Link Negotiation & Feature Degradation

- **Encrypted Capability Advertisement**: Inside the authenticated `PMDR3:` / Noise handshake, each peer advertises its live capability bitmask (e.g. `WIFI_AWARE`, `WIFI_DIRECT`, `HOTSPOT`, `BLE_L2CAP`, `BLE_GATT`, `LORA`). Two peers pick the highest-priority common transport in their intersection, so an Android 15 Pixel with Wi-Fi Aware talking to a budget Android 11 phone without Aware automatically negotiates Wi-Fi Direct or BLE L2CAP without stalling.
- **Feature Degradation**:
  - Large files, offline `.mbtiles`/`.pmtiles` map packs, and APK beaming are queued in DTN / pending transfer storage until a Wi-Fi tier (`WIFI_AWARE`, `WIFI_DIRECT_OR_HOTSPOT`, or `USB_ETH`) becomes active.
  - Voice calls automatically select a low-bitrate codec over `BLE_L2CAP` (see future `docs/VOICE_TRANSPORT.md`) and are blocked on `BLE_GATT`, `LORA`, and `ACOUSTIC`.
  - Text, verified SOS, and opt-in location work across every active tier.
- **Explicit UI Status (Zero Silent Fallback)**: The radio status bar and Connect sheet always display both the active link and the reason when degraded, for example:
  - `"Wi-Fi Aware active"`
  - `"Wi-Fi Direct mode: Wi-Fi Aware unavailable on this device"`
  - `"BLE L2CAP mode: Wi-Fi off"`
  - `"BLE GATT legacy mode: Android 9 (API 28)"`

---

## 5. Link-Security Integration with `PMDR3:` Crypto

Transport security never replaces end-to-end encryption (`PMDR3:` / `PM3:`), and link secrets never reuse public beacon identifiers:

1. **Per-Pair Link Secret (`ws`, 256-bit CSPRNG)**: Generated at pairing time and carried inside `pulsemesh://peer` / `pulsemesh://join` QR or NFC payloads (and stored Keystore-wrapped per peer).
2. **Domain-Separated HKDF-SHA256 Expansion**:
   - **Wi-Fi Aware PSK**: `HKDF-SHA256(ikm = pairSecret, salt = sessionSalt, info = "PULSEMESH_WIFI_AWARE_PSK_V1", len = 24)` encoded as URL-safe Base64 (32 ASCII chars, valid WPA2/WPA3 PSK). Never uses hardcoded `"pulsemesh-nan-v14"`.
   - **Wi-Fi Direct Group Name & Passphrase**: `HKDF-SHA256(ikm = groupSecret, salt = sessionNonce, info = "PULSEMESH_WIFI_DIRECT_SSID_V1")` -> `"DIRECT-PM-<8hex>"` and `info = "PULSEMESH_WIFI_DIRECT_PASS_V1"` -> 24-char high-entropy passphrase. Never derived from `nodeId` or `nodeShort`.
   - **BLE Ephemeral Beacon ID (Task 2)**: `Truncate_8(HMAC-SHA256(beaconKey, uint64_be(epoch_10min)))` rotating every 10 to 15 minutes under a custom 128-bit service UUID, removing GPS, battery, SOS, callsign, and 16-bit node ID from unauthenticated advertisements.
3. **Authenticated Local Web Portal (Task 1)**:
   - Each `PulseMeshWebServer` start generates a 256-bit CSPRNG `sessionToken` embedded in the portal QR URL (`#token=<tok>`). Every `/api/*` data endpoint and `/ws` requires the token in constant time; CORS is strictly restricted to the portal's own origin; `clientNodeId` is bound server-side to the authenticated session.
   - HTTPS (`:8443`) uses a short-lived `<= 30-day` `CA:FALSE` self-signed leaf certificate whose private key is wrapped by `KeystoreMasterKeyManager` and whose SHA-256 fingerprint is carried in the pairing QR. Legacy 10-year root CA material is purged, and `.mobileconfig` is never served over plain HTTP.
4. **Application-Layer Link Handshake & Signed Flood Headers (Tasks 3 & 4)**:
   - BLE L2CAP CoC sockets (API 29+) and the GATT fallback (API 24-28) use no system pairing (no Bluetooth bonding prompts) and run an application-layer `PMDR3:` / Noise handshake before accepting payload frames, framed in length-prefixed binary `PMB2` with an explicit version byte.
   - Broadcast/flood packets carry an ECDSA `P-256` signature over immutable header fields (`ephemeralSrcId | packetId | type | timestamp | payloadHash`), keeping mutable `hopCount` and `ttl` outside the signature. Unverified SOS, location, and call-signaling frames are dropped before UI rendering or rebroadcast, with per-source rate limits and probabilistic backoff.

---

## 6. DTN Scalability Analysis (Task 6)

`DtnCourierEngine` currently summarizes held bundles using a fixed 256-byte (2,048-bit) Bloom filter with `k = 3` hash functions while allowing up to `5,000` bundles:

- At `n = 1,000` bundles, `m = 2,048` bits, `k = 3`:
  `p_fp = (1 - e^(-k*n/m))^k = (1 - e^(-3000/2048))^3 ≈ 45.4%`.
- At `n = 3,000` bundles: `p_fp ≈ 96.3%`, causing peers to falsely assume nearly all bundles are already present and preventing store-and-forward convergence.

**Target Design**: Replace the fixed 256-byte Bloom filter with **windowed time-bucket summaries** (partitioning bundles into fixed time buckets, exchanging per-bucket SHA-256 XOR/Merkle digests first, and syncing exact bundle ID lists only for mismatched buckets). This keeps sync messages compact on BLE while guaranteeing 100% convergence when two nodes hold 3,000 and 4,000 overlapping or disjoint bundles.

---

## 7. LoRa Evaluation: Hand-Written Protobuf vs Official Meshtastic Android Service API (Task 7)

`LoraCompanionBridge.kt` currently implements a compact hand-written `MeshtasticWireCodec` protobuf encoder/decoder directly over BLE GATT (`6BA1B218-...`) and USB-OTG serial.

| Criterion | Option A: Hand-Written `MeshtasticWireCodec` (Hardened) | Option B: Official Meshtastic Android `IMeshService` AIDL API |
| :--- | :--- | :--- |
| **Standalone off-grid install** | **Yes**: works with only PulseMesh installed; no second companion app required in disaster scenarios. | **No**: requires the user to separately install, pair, and keep running the official Meshtastic Android app. |
| **Radio sharing with Meshtastic app** | **Limited**: BLE/USB link is owned by one app at a time. | **Yes**: Meshtastic app owns the radio and multiplexes packets across bound client apps via `IMeshService`. |
| **Firmware protobuf drift risk** | **Medium**: manual updates needed if Meshtastic changes `ToRadio`/`FromRadio`/`MeshPacket` field numbers (mitigated by fuzz tests & golden vectors). | **Low**: upstream Meshtastic Android app tracks firmware protobuf changes. |
| **APK size & GPL-3.0 compliance** | **Minimal** (~200 lines pure Kotlin, zero external deps, GPL-3.0). | **Clean** (Meshtastic Android AIDL is GPL-3.0), small AIDL stub footprint. |
| **E2EE control** | **Full**: PulseMesh sends opaque E2EE payloads on `PRIVATE_APP` (`portnum = 256`), fragmented to ~200 bytes. | **Full**: `DataPacket` supports custom `PortNum.PRIVATE_APP` raw byte payloads. |

### Recommendation

1. **Keep `MeshtasticWireCodec` as the primary zero-dependency transport**, hardened with property/fuzz tests, golden wire vectors, private portnum (`256`), and strict ~200-byte payload fragmentation (text, SOS, and location only; no files or voice).
2. **Abstract `LoraTransportBackend`** so an optional `IMeshService` AIDL adapter can be added cleanly for users who already run the official Meshtastic Android app and want concurrent radio sharing, without ever making the Meshtastic app a hard requirement.

---

## 8. Acoustic and Experimental Transports Scope (Task 8)

- **Acoustic 50-baud FSK**: Currently runs at 50 baud (`20 ms` symbols, 1200/2200 Hz tones, ~6 bytes/s raw, 72-byte max plaintext with Reed-Solomon ECC and AES-256-GCM, ~40 seconds per frame). It is **not** 1200-baud Bell 202. In `v2.1.8` it is renamed honestly across code, UI, and docs, marked **Experimental**, scoped to near-field air-gap pairing and key verification, and upgraded so `deriveAcousticV2Key` uses a stretched KDF with a per-message salt (no default `"pulsemesh-tactical"` passphrase).
- **IPv6 Link-Local & USB/Ethernet**: Moved behind an explicit off-by-default `"Experimental transports"` toggle in Settings so standard mobile deployments keep a minimal local network attack surface.

---

## 9. v2.2.2 Hotfix: Restored BLE V2 Discovery, 2.1.x Compatibility Mode, E2EE Wi-Fi Invites & Connection Doctor

1. **BLE V2 Scan Filters & Unfiltered Software Fallback**:
   - `OffGridBleMeshEngine.buildScanFilters(legacyEnabled)` always includes `MESH_SERVICE_PARCEL_UUID_V2` (`a7e3f100-5b2c-4d91-9a4e-6c8f2b1d4e90`) in both extended (API 26+) and standard scan paths, adding `0xCAFE` / `0xCAFF` manufacturer filters only when legacy receive is enabled.
   - If zero matching frames arrive within 15 s while the screen is on, the scanner restarts without hardware filters and filters in software to bypass OEM filter quirks.
   - All GATT client service lookups, writes, and server notifications prefer `MESH_SERVICE_UUID_V2` / `MESH_CHAR_UUID_V2` with legacy fallback, and handle `GATT_INSUFFICIENT_AUTHENTICATION` / `GATT_INSUFFICIENT_ENCRYPTION` by initiating bonding cleanly.
2. **Unpaired Nearby-Device Discovery & Rate-Limited Handshake**:
   - Paired peers resolve immediately via rotating 9-byte HMAC ephemeral beacons.
   - Unresolved V2 beacons are treated as unknown nearby PulseMesh devices rather than dropped. `BleHandshakeGuard` bounds connection attempts (max 3 concurrent, exponential per-MAC backoff from 5 s to 5 min, 20/min global cap, 10-minute blacklist on failed auth) before completing authenticated `KEY_ANNOUNCE` + signed prekey exchange.
3. **2.1.x Mixed-Version Compatibility Mode**:
   - Legacy `0xCAFE` / `0xCAFF` receive is ON by default in `2.2.2`; legacy peers are labeled `Legacy peer (unauthenticated)` and never trigger SOS alarms or cleartext Wi-Fi auto-join.
   - `2.1.x BLE Compatibility Mode` (default ON in `2.2.2`, planned default OFF in `2.3.0`) time-multiplexes Slot A (V2: 21 B adv + 27 B scan response) and Slot B (legacy `0xCAFE`: 19 B adv + 16 B scan response), keeping every frame within the 31-byte BLE 4.2 legacy packet limit. A one-time privacy notice explains the static-ID tradeoff and lets users switch to V2-only immediately.
4. **E2EE Wi-Fi Direct Invites, Background Notifications & System Fallback**:
   - Hosting a Wi-Fi Direct group sends per-session 30-minute expiring `HOTSPOT_CRED_V2` credentials over the peer's Double Ratchet (`PMDR3:` / `PMDR2:`) session (for any handshaken peer, not only QR-paired peers).
   - Receivers validate expiration and display an in-app **Join / Not now** dialog showing peer callsign and trust state (`Verified contact` vs `Unverified contact`), paired with a high-priority notification for background delivery on Android 10-15 (API 29-35). Silent auto-join runs only for explicitly verified contacts when the user enables `"Auto-join Wi-Fi (Verified contacts only)"` (default OFF).
   - Every 1-to-1 DM thread includes a manual `"Connect via Wi-Fi"` button, falling back to Android's native `WifiP2pManager.connect` system confirmation dialog for legacy peers or peers without an encrypted session.
5. **Connection Doctor Diagnostics**:
   - Available under Settings > Radio Lab (Advanced). Reports per-transport state, active `ScanFilter`s, `onStartFailure` codes, 60-second sliding-window scan counts (`total`, `v2Uuid`, `legacy`, `unresolvedV2`), link counts, Wi-Fi Aware/Direct state, relay configuration, and a privacy-safe text log exporter (no keys, no message bodies, truncated IDs).
