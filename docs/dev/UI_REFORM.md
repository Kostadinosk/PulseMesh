# PulseMesh UI/UX Reform Audit & Architecture Plan (`docs/dev/UI_REFORM.md`)

> **Scope**: UI/UX reform only (no changes to cryptography, transports, or wire formats).
> **Target Release**: `v2.2.0` (`minSdk = 24`, `targetSdk = 36`, 100% FOSS `GPL-3.0-only`).

---

## 1. Codebase UI Inventory & Theme Coverage

Audited all **40 Kotlin files** under `app/src/main/java/com/kostadinosk/pulsemesh/ui/`:

- **Hard-coded `Color(0x...)` literals outside `ui/theme/`**: **65**
- **Direct `Color.kt` dark-constant bypasses (`DeepCarbon`, `TacticalBlack`, `EmeraldMesh`, `CyanGateway`, etc.) outside `ui/theme/`**: **382**
- **`MaterialTheme.colorScheme` references outside `ui/theme/`**: **0** (all screens rely on `LocalPulsePalette` / `LocalThemeTokens` or bypass them directly)
- **`stringResource()` calls in `ui/`**: **0** (vs. **174** hard-coded `Text("...")` calls; `values-el/strings.xml` exists but is bypassed by raw English literals)

| File | Lines | `Color(0x..)` | Raw `Color.kt` Bypasses | `Text("...")` | Theme Coverage |
| :--- | ---: | ---: | ---: | ---: | :--- |
| `screens/SettingsScreen.kt` | 4,791 | 1 | 209 | 81 | Partial (many cards hardcoded to dark HUD constants) |
| `screens/MeshChatScreen.kt` | 3,518 | 0 | 0 | 3 | Palette + Glass/Aero aware; oversized monolith |
| `screens/SimpleCallVoiceScreen.kt` | 2,108 | 3 | 0 | 2 | Mostly palette; 3 raw literals; oversized monolith |
| `components/TacticalMap.kt` | 1,353 | 2 | 99 | 0 | Heavily bypassed (99 dark HUD constants) |
| `screens/voice/VoiceHubScreen.kt` | 1,337 | 0 | 0 | 0 | Good palette coverage |
| `screens/settings/SettingsSubScreens.kt` | 1,011 | 0 | 0 | 35 | Palette aware; 35 hard-coded English strings |
| `onboarding/PulseOnboardingScreen.kt` | 829 | 0 | 0 | 1 | Palette aware; layout/copy/step defects |
| `components/ProMeshRssiChart.kt` | 676 | 10 | 0 | 0 | Bypassed (10 raw `Color(0x..)` chart literals) |
| `components/InteractiveMapAreaSelectorDialog.kt` | 660 | 3 | 47 | 2 | Heavily bypassed (47 dark HUD constants) |
| `components/LiveBleDiagnosticPanel.kt` | 624 | 10 | 0 | 1 | Partial (10 raw `Color(0x..)` literals) |
| `screens/TacticalDeviceWizardScreen.kt` | 606 | 15 | 0 | 8 | Heavily bypassed (15 raw `Color(0x..)` literals) |
| `components/ConnectShareSheet.kt` | 554 | 0 | 0 | 1 | Good palette coverage |
| `components/PulseMeshTopBar.kt` | 446 | 4 | 0 | 0 | Mostly palette; 4 raw literals; status chip unclear |
| `screens/map/TacticalMapBottomSheet.kt` | 442 | 0 | 0 | 7 | Palette aware; 7 hard-coded strings |
| `components/LockScreenCallCoverOverlay.kt` | 422 | 0 | 0 | 0 | Good palette coverage |
| `components/TelemetryStatusDrawer.kt` | 406 | 0 | 0 | 0 | Good palette coverage |
| `screens/RootBoosterScreen.kt` | 375 | 0 | 0 | 0 | Good palette coverage |
| `screens/settings/SettingsHomeScreen.kt` | 361 | 0 | 0 | 9 | Palette aware; duplicate `@name (@name)` + truncation |
| `components/AeroGlossIcons.kt` | 290 | 17 | 0 | 0 | Bypassed (17 raw `Color(0x..)` literals) |
| `components/TelemetryHudCard.kt` | 239 | 0 | 27 | 8 | Heavily bypassed (27 dark HUD constants) |
| Remaining 16 UI files + 4 `ui/theme/` files | ~3,900 | 0 outside theme | 0 | 19 | Palette aware; `ui/theme/` holds 347 palette definitions |

---

## 2. Top 15 UI/UX Defects (Ranked by Severity)

| # | Severity | Area | Defect |
| :---: | :---: | :--- | :--- |
| 1 | **Critical** | Global / SOS | Floating bottom-left SOS pill overlaps Settings rows, "Map & Peers" bar, and footer; reads `"SOS ⚠ SOS"`; SOS appears 3 times (header, floating pill, Settings) without a press-and-hold safeguard against accidental triggers. |
| 2 | **Critical** | Accessibility / Stress | Zero `Reduce transparency`, `Reduce motion`, or `fontScale` (up to 200%) support; secondary text and `"Skip"` fall below 4.5:1 contrast; several compact chips/buttons are below 48dp touch target. |
| 3 | **High** | Onboarding | Inconsistent step counters (`Step 2 of 3`, `Step 3 of 3`, `Step 3 of 5`, `Step 4 of 5`), content crammed in top half of screen, device card leaks region (`"China"`) and codename, `"Permissions Active"` looks like a tappable button, duplicate Sign Up controls & callsign/username inputs, and copy says `"Your Signal Double Ratchet keys"` (implies Signal affiliation). |
| 4 | **High** | Top Header | Status chip reads `"Hybrid • 0 peers • 12%"` with no explanation of `"Hybrid"` or what `"12%"` represents (battery), and an animated blue line under the header has no stated meaning or `contentDescription`. |
| 5 | **High** | Theme Bypass | 382 direct `Color.kt` dark-HUD constant references (`SettingsScreen.kt`, `TacticalMap.kt`, `InteractiveMapAreaSelectorDialog.kt`, `TelemetryHudCard.kt`) and 65 raw `Color(0x..)` literals break Light, Aero, and Glass themes. |
| 6 | **High** | Map | Self-marker multi-line label (name, hex ID, altitude, battery) overlaps map content; stray blue track/heading lines lack explanation; bright OSM raster tiles clash with dark themes. |
| 7 | **High** | Glass Realism | `AeroEffects.kt` simulates glass with `Brush` gradients only; no real backdrop blur (`RenderEffect` / `AGSL`), no concentric corner radius rule, no adaptive scrim for 4.5:1 contrast over varied backdrops. |
| 8 | **Medium** | Settings Identity | Settings identity card renders duplicate `"@kkourtis (@kkourtis)"`, Security subtitle truncates on one line, and search hint wraps awkwardly to two lines. |
| 9 | **Medium** | Chat Avatars | Chat list avatars derive initials from hex node ID (`"EC"` for `@nikos`) instead of display name / handle. |
| 10 | **Medium** | Localization | 0 `stringResource()` calls and 174 hard-coded English `Text("...")` strings across `ui/`, breaking Greek (`values-el/strings.xml`) parity. |
| 11 | **Medium** | IA / Cognitive Load | Radio Lab, diagnostics, DTN, acoustic, LoRa, and experimental transports are mixed into primary navigation instead of separated behind a Simple (default) vs. Advanced mode toggle. |
| 12 | **Medium** | Privacy Visibility | No single persistent tappable privacy indicator summarizing active location mode, internet relay state, and active transport link. |
| 13 | **Medium** | Contact Verification | Contact verification ("Unverified" badge, Safety Number compare + QR, verified state) is not surfaced clearly in DM headers. |
| 14 | **Medium** | Maintainability | Monolithic screen files (`SettingsScreen.kt` 4.8k, `MeshChatScreen.kt` 3.5k, `SimpleCallVoiceScreen.kt` 2.1k, `TacticalMap.kt` 1.35k) hinder theming, previews, and testing. |
| 15 | **Low** | Quick Status | "Quick Status" chips are small and unlabeled for gloved/stressed field use. |

---

## 3. Backdrop Blur Evaluation (Task 5 Decision)

Evaluated **Haze** (`dev.chrisbanes.haze:haze`, Apache-2.0) vs. an **in-house `Modifier.glass(...)` (`RenderEffect` API 31+ / `AGSL RuntimeShader` API 33+ / translucent gradient fallback API 24-30)**:

| Criterion | Haze (Apache-2.0) | In-House `Modifier.glass(...)` |
| :--- | :--- | :--- |
| **License vs. GPL-3.0-only** | Apache-2.0 (GPL-3.0 compatible) | Own code (`GPL-3.0-only`), zero third-party dependency |
| **API 24-30 Behavior** | Translucent scrim fallback (software blur optional, costly) | Deterministic translucent gradient + specular rim highlight (zero frame drops) |
| **API 31-32 Behavior** | `RenderEffect` backdrop capture via `GraphicsLayer` | Native `RenderEffect.createBlurEffect` on backdrop `GraphicsLayer` (NOT `Modifier.blur` on foreground content) |
| **API 33+ AGSL Lens** | Custom shader hooks possible | Direct `RuntimeShader` AGSL edge-refraction lens + saturation boost |
| **APK Size & R8 Risk** | Adds Compose Multiplatform transitive artifacts | 0 KB external deps, zero R8/ProGuard surprises, trivial F-Droid reproducible build |
| **FPS Watchdog & Layer Cap** | Requires manual wrapping | Built-in `GlassRuntimeBudget` (max 2 simultaneous blur layers, auto-degrade on frame > 16.6 ms, battery saver, or Reduce Transparency) |

**Decision**: Implement a lean, zero-dependency in-house `Modifier.glass(...)` + `GlassBackdropHost` using `GraphicsLayer` + `RenderEffect` (API 31-32), optional `AGSL RuntimeShader` edge refraction (API 33+), and opaque/translucent gradient fallback (API 24-30, Reduce Transparency, Battery Saver, low-power radio profile, or FPS watchdog trigger). Never use `Modifier.blur` on foreground content, never blur over live video or rapidly moving map markers, and keep emergency SOS/security banners 100% solid (>= 7:1 contrast).

---

## 4. Bundled Typography Candidates (Task 3 & 4, Zero Online Font Loading)

- **Frutiger Aero (Humanist Sans)**: **Nunito** or **Plus Jakarta Sans** (SIL Open Font License 1.1, 100% GPL-3.0 compatible, bundled in `app/src/main/res/font/`).
- **Glass / Liquid Glass (Neutral Sans)**: **Inter** (SIL Open Font License 1.1, 100% GPL-3.0 compatible, bundled in `app/src/main/res/font/`).
- All font licenses will be recorded in `docs/THIRD_PARTY.md`.

---

## 5. Approval Gate

- **Proceeding now**: **Task 1** (Quick fixes: SOS press-and-hold, duplicate text, header chip, map self-label, onboarding fixes, contrast/48dp targets) and **Task 2** (Theme architecture: `GlassTokens`, zero raw `Color(0x...)` lint test, Reduce Transparency / Reduce Motion / 200% fontScale, `stringResource()` migration).
- **Waiting for user approval before starting**: **Task 3** (Frutiger Aero Light & Aero Night) and **Task 4** (Glass / Liquid Glass Light & Dark).
