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
