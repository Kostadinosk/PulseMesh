# iPhone app (groundwork)

Today iPhones use the installable web app (`web-pwa/`), because Apple does not let apps run the Bluetooth mesh
and Wi-Fi Direct links Android uses in the background. A native app would share logic with Android through
the `:shared` Kotlin module.

## State
- `:shared` can build an iOS framework (`PulseMeshShared`) when you pass `-Ppulsemesh.ios=true`. It is off by
  default so normal builds do not need Xcode. The clock has an iOS implementation; nothing else platform-specific
  is needed yet by the code already in `:shared`.
- Not started: the SwiftUI app, CoreBluetooth transport, the crypto `expect`/`actual` (CryptoKit), storage.

## Next steps
1. On a Mac with Xcode: `./gradlew :shared:linkDebugFrameworkIosSimulatorArm64 -Ppulsemesh.ios=true`.
2. Create an Xcode project that links `PulseMeshShared.framework`.
3. Port crypto to `expect`/`actual` (AES-GCM, ECDH, HKDF) and move the Double Ratchet into `:shared`.
4. Add a CoreBluetooth transport that speaks the same BLE frames as Android.

Honest limits: no background mesh on iOS (foreground only), no Wi-Fi Direct, no Wi-Fi Aware. The web app stays.

## Launch checklist (native app)
Nothing below is built yet. It lists what must exist before a native iPhone release, in order.

**Build and CI**
- [ ] `shared-ios-framework` job in `ci/github-actions-ci-release.yml` is copied into `.github/workflows/` by the maintainer. It links the framework and runs the shared tests on the iOS simulator, which is the first compile of the iOS `actual`s.
- [ ] Xcode project (SwiftUI) in `ios/` that links `PulseMeshShared.framework`, minimum iOS 16.4 (matches the web app's push support).
- [ ] Bundle id `com.KostadinosK.pulsemesh`, a distribution certificate and provisioning profile, kept out of the repository.

**Parity with the web app first**
- [ ] Port crypto to `expect`/`actual` (CryptoKit): AES-GCM, ECDH, HKDF, then move the Double Ratchet (`PMDR3:`) into `:shared`. Interop vectors come from `web-pwa/scripts/test-web-pwa.mjs`.
- [ ] Packet JSON through `kotlinx.serialization` so Android, iOS and the web app share one wire format.
- [ ] Relay client: use `RealtimeBackoffPolicy` and `HybridAutoModePolicy` from `:shared` (already shared with Android). The WebSocket keepalive (PING every 20 to 25 s) and the resume check from `web-pwa/src/net/cloudflareRealtime.js`. iOS freezes sockets in the background, so reconnect on foreground.
- [ ] Storage: Keychain for keys, an encrypted database for messages.

**Transports (foreground only)**
- [ ] CoreBluetooth central and peripheral speaking the same `0xCAFE` frames. Info.plist: `NSBluetoothAlwaysUsageDescription`. Background mode `bluetooth-central`/`bluetooth-peripheral` only keeps already-open links alive, it does not scan like Android.
- [ ] Local network client for the Android hotspot portal: `NSLocalNetworkUsageDescription` and `NSBonjourServices`.
- [ ] Voice over the relay (WebRTC) and over BLE is not planned for the first release.

**App Store**
- [ ] Privacy nutrition label: no tracking, no analytics. Push wakeups go through APNs and carry no message text.
- [ ] Usage strings for microphone, camera (QR), location and Bluetooth.
- [ ] Export compliance: the app uses encryption (standard algorithms), so declare it.
- [ ] GPL-3.0 and the App Store: Apple's terms conflict with the GPL for the app binary. Decide before submitting (TestFlight, a separately licensed iOS build, or AltStore/sideloading). This needs the maintainer's decision, not a code change.
- [ ] Store listing, screenshots and a privacy policy URL (`docs/privacy.html` exists).
