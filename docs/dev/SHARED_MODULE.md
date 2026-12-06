# Shared module (`:shared`)

A Kotlin Multiplatform module for logic that does not depend on Android. It builds for Android and the JVM today; iOS targets are added when an iOS app exists.

## Rules for `commonMain`
- No `android.*` and no `java.*` imports. Use `kotlin.*`, `kotlinx.coroutines` and `kotlin.collections`.
- Same package names as before (`com.kostadinosk.pulsemesh.service`, `.util`, `.model`), so moving a file needs no import changes in the app.
- Platform code goes behind `expect`/`actual`.
- Every moved file keeps (or gains) a test that runs in `:shared:jvmTest`.

## What is in it
| File | What it does |
|---|---|
| `service/CallQualityMeter.kt` | Classifies call quality from dropped and queued voice frames |
| `service/ReedSolomonFec.kt` | Reed-Solomon forward error correction (matches the web app) |
| `service/WireMeshPacket.kt` | The packet data model (JSON encoding stays in the app for now) |
| `mesh/NodeIds.kt` | Node id normalisation, decryption-placeholder check, static voice-relay rule |
| `mesh/ChatRelayEligibility.kt` | Static multi-hop relay filter and the chat-list preview text |
| `util/PlatformClock.kt` | `expect`/`actual` wall clock |
| `util/BatterySaverPolicy.kt`, `model/BatteryPowerProfile.kt` | Battery-level rules for power profiles |

## Next candidates (each needs a small change first)
- Packet JSON encoding: now done with `org.json` in the app; move it behind `kotlinx.serialization` when iOS needs it.
- Crypto (Double Ratchet, key announce): needs an `expect`/`actual` for AES-GCM, ECDH and HKDF (JCA on Android, CryptoKit on iOS).
- `BoundedPacketDedupCache`, `LanPeerProof`: need a common lock and clock.
- `ConnectionChecklist`: needs `ConnectionDoctorSnapshot` moved first.
- `MeshViewModel` (423 links): split by feature into plain classes that take their inputs, then move what has no Android types.

Run the tests: `./gradlew :shared:jvmTest` (shared) and `./gradlew :app:testLiteDebugUnitTest :app:testFullDebugUnitTest` (app).

- `service/BoundedPacketDedupCache` and `util/PlatformLock` (expect/actual: `synchronized` on Android and JVM, `NSRecursiveLock` on iOS), used for packet de-duplication.
- `service/ConnectionDoctorSnapshot` and `service/ConnectionChecklist` (plain-language connection checks), `crypto/SafetyNumberUtil` with `crypto/Sha512` (expect/actual: `MessageDigest` on Android and JVM, CommonCrypto on iOS).

The iOS `actual`s (`PlatformLock`, `Sha512`, `PlatformClock`) are written but not yet compiled in CI: build with `-Ppulsemesh.ios=true` on a Mac with Xcode before relying on them.

- `service/HybridAutoModePolicy` (when Hybrid runs off-grid and resumes), `service/RealtimeBackoffPolicy` (relay reconnect, keepalive and resume timing) and `service/RelayHeardTracker` (relay duplicate hop tracker). All three have tests in `:shared:jvmTest`.
