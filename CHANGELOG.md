# Changelog

All notable changes to PulseMesh are documented in this file.

## [2.2.2] - 2026-12-02

### Added
- **Connection Doctor (Advanced Diagnostics)**: Added a privacy-safe diagnostics ledger and card in Settings > Radio Lab reporting BLE advertising/scanning state, last `onStartFailure` code, active `ScanFilter`s, 60-second scan counters (`total`, `v2Uuid`, `legacy`, `unresolvedV2`), GATT/L2CAP link counts, Wi-Fi Aware/Direct state and failure reasons, relay status, and safe log copy/export (no keys, no message bodies, truncated IDs).
- **2.1.x BLE Compatibility Mode & Privacy Notice**: Added time-multiplexed V2 (21 B / 27 B) + legacy `0xCAFE` (19 B / 16 B) advertising (default ON in `2.2.2`, planned default OFF in `2.3.0`) with a one-time privacy notice and toggle in Settings > Radios. Legacy `0xCAFE`/`0xCAFF` receive is enabled by default with `Legacy peer (unauthenticated)` labeling and strict blocks on unsigned SOS alarms and cleartext Wi-Fi auto-join.
- **Manual Wi-Fi Connect & Verified Auto-Join**: Added a 1-tap `Connect via Wi-Fi` button on 1-to-1 DM headers, background-compatible Wi-Fi Direct invite notifications (Android 10-15), Android `WifiP2pManager.connect` system fallback for legacy/unencrypted peers, and an opt-in `"Auto-join Wi-Fi (Verified contacts only)"` setting (default OFF).
- **v2.2.2 Regression Test Suite (`V222HotfixRegressionTest`)**: Added `FakeBleRadio` scan-filter tests, `BleHandshakeGuard` rate/blacklist tests, 2-node E2E discovery/DM/call/SOS/Wi-Fi simulation, 2.1.x upgrade migration tests, and Connection Doctor redaction tests.

### Fixed
- **BLE V2 Peer Discovery & GATT Links**: Added `OffGridBleMeshEngine.buildScanFilters(legacyEnabled)` so `MESH_SERVICE_PARCEL_UUID_V2` is always present in both extended and standard scan paths, added a 15-second screen-on unfiltered software fallback, routed unresolved V2 beacons into rate-limited authenticated handshakes (`BleHandshakeGuard`), and fixed all three GATT service/characteristic lookups to prefer `MESH_SERVICE_UUID_V2` / `MESH_CHAR_UUID_V2` with legacy fallback.
- **Wi-Fi Direct / Hotspot Credential Exchange**: Restored encrypted per-session `HOTSPOT_CRED_V2` sharing (30-minute expiration) to newly handshaken peers over Double Ratchet DMs, displaying peer callsign and trust state (`Verified contact` vs `Unverified contact`) in the Join / Not now dialog.
- **Wire Packet Signatures, Messaging & Calls**: Preserved `headerSig` (`sig`), `srcEphemeralId` (`ep`), and original `timestamp` (`ts`) across BLE GATT, `CompactMeshProtocol`, and relay JSON serialization; signed outgoing `CALL_RING` / `CALL_*` bursts; accepted signed critical packets from newly handshaken peers while strictly blocking unsigned `SOS` alarms; surfaced explicit DM/call queue and offline reasons (`Waiting for key exchange`, `Peer offline (queued)`, `No route (queued)`).
- **Hybrid Mode & 2.1.x Relay Migration**: Migrated upgrading 2.1.x users with a claimed `@username` or active Hybrid mode to the explicit Cloudflare blind relay with a one-time notice; kept fresh installs at zero silent default relay while clearly displaying `Internet relay: not configured` and a 1-step setup card instead of misleading `Hybrid` / `Set Channel Key` messages.

## [2.2.1] - 2026-12-01

### Fixed
- Removed foreground `RenderEffect` blur from `Modifier.glass` so cards and UI text remain crisp across Liquid Glass and Frutiger Aero themes.

## [2.2.0] - 2026-12-01

### Added
- Completed UI reform (`docs/UI_REFORM.md`), press-and-hold SOS control, plain-language top status bar, collapsible map self-chip with night tiles, unified onboarding, and Liquid Glass / Frutiger Aero themes with reduce-motion and accessibility contrast improvements.

## [2.1.8] - 2026-11-30

### Added
- Transport hardening release: authenticated local web portal tokens + short-lived Keystore TLS leaf certs, rotating 8-byte HMAC BLE V2 beacons, secure L2CAP/GATT links, signed mesh headers (`PM_HDR_V2`) with flood control, zero silent default relay, and hardened LoRa/acoustic codecs.
