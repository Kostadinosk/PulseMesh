# projectmem - Untitled

_Last updated: 2026-12-04_

## Project purpose
**Off-Grid Peer-to-Peer Android Mesh Messenger, Full-Duplex Voice Communicator & Tactical Offline Map**

## Recent issues
- [DONE] #legacy_e4ce Legacy issue: v2.0.3: fix map lag & chat delivery/ACKs, require login secret, hotspot host card, Liquid Glass theme (fixed)
- [DONE] #legacy_cbe8 Legacy issue: v2.1.1: chat thread deletion, remove acoustic modem, fix Radio Lab battery bypass (fixed)
- [DONE] #legacy_3fe9 Legacy issue: Release v2.1.3: fix Full call/PTT audio & ringing, auto E2EE key sync, badges, Wi-Fi Aware status, single-host login, and setup gate (fixed)

## Decisions
- Refactor: refactor(settings): extract SettingsQuickAccessCard for accessibility and visual quick controls [app/src/main/java/com/kostadinosk/pulsemesh/ui/screens/settings/SettingsQuickAccessCard.kt]
- Refactor: refactor(chat): extract ChatAvatarHelper from MeshChatScreen [app/src/main/java/com/kostadinosk/pulsemesh/ui/screens/MeshChatScreen.kt]
- Refactor: refactor(voice): extract VoiceCallUiState holder from SimpleCallVoiceScreen [app/src/main/java/com/kostadinosk/pulsemesh/ui/screens/voice/VoiceCallStateHolder.kt]
- Refactor: refactor(viewmodel): split handleIncomingPacket into per-type handlers [app/src/main/java/com/kostadinosk/pulsemesh/viewmodel/IncomingPacketContext.kt]
- Refactor: refactor(viewmodel): move 28 largest functions into extension files [app/src/main/java/com/kostadinosk/pulsemesh/viewmodel/MeshViewModel.kt]
- Refactor: refactor(ui): split SettingsScreen and MeshChatScreen into section files [app/src/main/java/com/kostadinosk/pulsemesh/ui/screens/ConversationItemCard.kt]
- Refactor: refactor: drop 818 unused imports from split files, simplify BLE guard [app/src/main/java/com/kostadinosk/pulsemesh/service/BleDiscoveryPolicy.kt]

## Notes
- New feature: feat(calls): live Good/Weak/Poor call quality meter [app/src/main/java/com/kostadinosk/pulsemesh/service/CallQualityMeter.kt]
- New feature: feat(calls): notice when the other phone has been silent for 8 s [app/src/main/java/com/kostadinosk/pulsemesh/service/TacticalCallService.kt]
- New feature: feat(sos): 5-second countdown with Cancel after confirming [app/src/main/java/com/kostadinosk/pulsemesh/MainActivity.kt]
- New feature: feat(chats): Verified/Unverified label on every person chat row [app/src/main/java/com/kostadinosk/pulsemesh/ui/screens/ConversationItemCard.kt]
- New feature: feat(pwa): Calm Glass redesign preview (CSS layer, class names unchanged) [app/src/main/assets/pulsemesh_web.html]
- Merge: docs(site): plainer homepage copy and corrected facts (acoustic modem, offline map packs)
- Merge: 2.2.8: faster chat list, database indexes, QR camera scanning fix
- New feature: Add :shared Kotlin Multiplatform module; move call quality, Reed-Solomon FEC and battery rules into it [shared/src/commonMain/kotlin/com/kostadinosk/pulsemesh/model/BatteryPowerProfile.kt]
- New feature: Add :shared Kotlin Multiplatform module; move call quality, Reed-Solomon FEC and battery rules into it [shared/src/commonMain/kotlin/com/kostadinosk/pulsemesh/model/BatteryPowerProfile.kt]
- Merge: Release 2.3.0 (versionCode 43): version bump, README, website, changelog

## Key files
- `app/src/main/java/com/kostadinosk/pulsemesh/viewmodel/MeshViewModel.kt`
- `docs/web/index.html`
- `app/src/main/assets/pulsemesh_web.html`
- `app/src/test/java/com/kostadinosk/pulsemesh/V200UiAndFeaturesTest.kt`
- `app/build.gradle.kts`
- `app/src/main/java/com/kostadinosk/pulsemesh/ui/screens/MeshChatScreen.kt`
- `app/src/main/java/com/kostadinosk/pulsemesh/MainActivity.kt`
- `app/src/main/java/com/kostadinosk/pulsemesh/ui/screens/settings/SettingsSubScreens.kt`
- `web-pwa/index.html`
- `web-pwa/src/main.js`
- `app/src/main/java/com/kostadinosk/pulsemesh/service/OffGridBleMeshEngine.kt`
- `CHANGELOG.md`
- `app/src/main/java/com/kostadinosk/pulsemesh/ui/onboarding/PulseOnboardingScreen.kt`
- `docs/web/sw.js`
- `app/src/main/java/com/kostadinosk/pulsemesh/util/DevicePreferences.kt`
- `web-pwa/public/sw.js`
- `web-pwa/scripts/test-web-pwa.mjs`
- `web-pwa/src/styles/app.css`
- `web-pwa/package.json`
- `app/src/main/java/com/kostadinosk/pulsemesh/ui/components/TacticalMap.kt`

## Open questions
- None logged yet.
