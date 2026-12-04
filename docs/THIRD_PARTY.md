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

## 3. Relay server
The Go relay server was removed in 2.3.0 and is kept on the `archive/go-relay` branch with its own dependencies.

## Built-in online map sources (2.3.2)

No account or API key. Terms checked on 2026-12-04; re-check before changing them.

| Layer | Source | Notes |
|---|---|---|
| Street (Full) | [OpenFreeMap](https://openfreemap.org) Liberty style, vector tiles | Attribution shown on the map: "OpenFreeMap, OpenMapTiles, data from OpenStreetMap". |
| Topo (Full) | OpenFreeMap Liberty plus hillshade from [AWS Terrain Tiles](https://registry.opendata.aws/terrain-tiles/) (Terrarium) | Hillshade only, no contour lines. |
| Satellite (Lite and Full) | [EOX Sentinel-2 cloudless](https://cloudless.eox.at/) 2025, raster JPEG, zoom 0 to 14 | Free with attribution; EOX's own post says non-commercial use, which fits this free GPL app. |

Lite has no vector renderer, so Street and Topo there still need an offline pack or a custom tile source. A custom source, when configured, replaces all of the above. The public OpenStreetMap, OpenTopoMap and Esri servers remain unused.
