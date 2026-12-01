# Third-Party Libraries & Typography Licenses (`docs/THIRD_PARTY.md`)

All PulseMesh dependencies are 100% Free and Open-Source Software (FOSS) compatible with `GPL-3.0-only`. PulseMesh performs **zero online font loading** at runtime.

## 1. Typography
- **Default System Sans / Monospace**: Android AOSP Roboto & Noto Sans (`Apache-2.0` / `OFL-1.1`), bundled by the OS with zero network access and zero APK bloat.
- **Bundled Font Policy**: Any optional humanist sans (e.g., Nunito / Plus Jakarta Sans) or neutral sans (e.g., Inter) added to `app/src/main/res/font/` must be licensed under **SIL Open Font License 1.1 (`OFL-1.1`)** or **Apache-2.0** and recorded here.

## 2. Core FOSS Dependencies (Android Client)
- **AndroidX Jetpack Compose / Room / Biometric / CameraX**: `Apache-2.0`
- **Kotlin Coroutines**: `Apache-2.0`
- **ZXing Core**: `Apache-2.0`
- **SQLCipher for Android (`full` flavor)**: `BSD-3-Clause`
- **Stream WebRTC Android (`full` flavor)**: `BSD-3-Clause`
- **MapLibre Native Android (`full` flavor)**: `BSD-2-Clause`
- **Backdrop Glass Blur**: In-house `Modifier.glass(...)` (`GPL-3.0-only`, zero external dependency)

## 3. Self-Hostable Relay Server (`relay-server/`, `AGPL-3.0-only`)
- **modernc.org/sqlite**: `BSD-3-Clause`
- **github.com/lib/pq**: `MIT`
- **nhooyr.io/websocket**: `ISC`
