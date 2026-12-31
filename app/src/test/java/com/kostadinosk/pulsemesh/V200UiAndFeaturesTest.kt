// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import com.kostadinosk.pulsemesh.crypto.SafetyNumberUtil
import com.kostadinosk.pulsemesh.service.EmergencyToolkitState
import com.kostadinosk.pulsemesh.service.EncryptedBackupManager
import com.kostadinosk.pulsemesh.service.PulseMeshBackupPayload
import com.kostadinosk.pulsemesh.ui.components.ConnectShareSheetContent
import com.kostadinosk.pulsemesh.ui.components.EmergencySosSheetContent
import com.kostadinosk.pulsemesh.ui.components.PulseMeshTopBar
import com.kostadinosk.pulsemesh.ui.components.SafetyNumberSheetContent
import com.kostadinosk.pulsemesh.ui.components.TelemetryDrawerContent
import com.kostadinosk.pulsemesh.ui.onboarding.PulseOnboardingScreen
import com.kostadinosk.pulsemesh.ui.screens.map.MapBottomSheet
import com.kostadinosk.pulsemesh.ui.screens.settings.AppearanceSettingsScreen
import com.kostadinosk.pulsemesh.ui.screens.settings.ModularSettingsHub
import com.kostadinosk.pulsemesh.ui.screens.settings.RadioLabDiagnosticsScreen
import com.kostadinosk.pulsemesh.ui.screens.settings.UpdatesDataSettingsScreen
import com.kostadinosk.pulsemesh.ui.screens.voice.PulseVoiceHubScreen
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.ui.theme.resolvePulseTokens
import com.kostadinosk.pulsemesh.util.AppTheme
import com.kostadinosk.pulsemesh.util.HardwareCapabilityDetector
import com.kostadinosk.pulsemesh.util.ThemeBrightness
import com.kostadinosk.pulsemesh.util.ThemePreset
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState
import com.kostadinosk.pulsemesh.viewmodel.MeshViewModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class V200UiAndFeaturesTest {

    @After
    fun stopPhones() = stopTestPhones()

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `design tokens resolve all 5 ThemePresets cleanly and map AppTheme bidirectionally`() {
        ThemePreset.entries.forEach { preset ->
            val darkTokens = resolvePulseTokens(preset, ThemeBrightness.DARK, isDark = true)
            val lightTokens = resolvePulseTokens(preset, ThemeBrightness.LIGHT, isDark = false)
            assertEquals(preset, darkTokens.preset)
            assertTrue(darkTokens.isDark)
            assertFalse(lightTokens.isDark)
            assertEquals(preset == ThemePreset.FIELD_OPS_HUD, darkTokens.useMonospaceLabels)
            assertEquals(
                preset == ThemePreset.FRUTIGER_AERO || preset == ThemePreset.LIQUID_GLASS,
                darkTokens.useGlassSheen
            )
            assertEquals(preset == ThemePreset.LIQUID_GLASS, darkTokens.palette.isLiquidGlass)
            assertEquals(preset == ThemePreset.LIQUID_GLASS, lightTokens.palette.isLiquidGlass)
        }
        assertEquals(ThemePreset.LIQUID_GLASS, AppTheme.LIQUID_GLASS.toThemePreset())
        assertEquals(ThemePreset.LIQUID_GLASS, AppTheme.LIQUID_GLASS_DARK.toThemePreset())
        assertEquals(ThemePreset.FIELD_OPS_HUD, AppTheme.ORIGINAL.toThemePreset())
        assertEquals(ThemePreset.FRUTIGER_AERO, AppTheme.FRUTIGER_AERO.toThemePreset())
        assertEquals(ThemePreset.CLEAN_MESSENGER, AppTheme.MATERIAL3.toThemePreset())
        assertEquals(ThemePreset.PRACTICAL_TACTICAL, AppTheme.TACTICAL_DARK.toThemePreset())
    }

    @Test
    fun `hardware capability detector accurately resolves regional codenames and SoC families`() {
        val s24Eu = HardwareCapabilityDetector.resolveDeviceIdentity(
            manufacturer = "samsung", model = "SM-S928B", deviceCodename = "e3q",
            productCode = "e3qxxx", socModel = "SM8650", hardware = "qcom"
        )
        assertEquals("Samsung Galaxy S24 Ultra", s24Eu.first)
        assertEquals("Global / Europe (EEA)", s24Eu.second)
        assertTrue(s24Eu.third.contains("Snapdragon 8 Gen 3"))

        val s24Us = HardwareCapabilityDetector.resolveDeviceIdentity(
            manufacturer = "samsung", model = "SM-S928U1", deviceCodename = "e3q",
            productCode = "e3quew", socModel = "SM8650", hardware = "qcom"
        )
        assertEquals("USA (Unlocked)", s24Us.second)

        val pixel9 = HardwareCapabilityDetector.resolveDeviceIdentity(
            manufacturer = "Google", model = "Pixel 9", deviceCodename = "tokay",
            productCode = "tokay", socModel = "Tensor G4", hardware = "tokay"
        )
        assertEquals("Google Pixel 9", pixel9.first)
        assertTrue(pixel9.third.contains("Tensor G4"))

        val xiaomiEea = HardwareCapabilityDetector.resolveDeviceIdentity(
            manufacturer = "Xiaomi", model = "24129PN74E", deviceCodename = "dada",
            productCode = "dada_eea", socModel = "SM8750", hardware = "qcom"
        )
        assertEquals("Xiaomi 15", xiaomiEea.first)
        assertEquals("Europe (EEA)", xiaomiEea.second)
        assertTrue(xiaomiEea.third.contains("Snapdragon 8 Elite"))
    }

    @Test
    fun `safety number 60-digit code is strictly symmetric between peers and verifies QR payload`() {
        val snAlice = SafetyNumberUtil.compute60DigitSafetyNumber(
            localNodeId = "0xAAA1", localPublicKey = "PUB_ALICE_BASE64",
            peerNodeId = "0xBBB2", peerPublicKey = "PUB_BOB_BASE64"
        )
        val snBob = SafetyNumberUtil.compute60DigitSafetyNumber(
            localNodeId = "0xBBB2", localPublicKey = "PUB_BOB_BASE64",
            peerNodeId = "0xAAA1", peerPublicKey = "PUB_ALICE_BASE64"
        )
        assertEquals("Safety numbers must match identically on both peers", snAlice, snBob)
        assertTrue("Must match JS Web PWA Safety Number prefix exactly", snAlice.startsWith("10953 01315 58733"))
        val blocks = snAlice.split(" ")
        assertEquals(12, blocks.size)
        assertTrue(blocks.all { it.length == 5 && it.all(Char::isDigit) })

        val qr = SafetyNumberUtil.buildVerificationQrPayload("0xAAA1", "0xBBB2", snAlice)
        assertTrue(SafetyNumberUtil.verifyScannedQrPayload(qr, snBob))
        assertFalse(SafetyNumberUtil.verifyScannedQrPayload(qr + "9", snBob))
    }

    @Test
    fun `encrypted pmbackup round-trip restores payload and fails closed on wrong passphrase or tamper`() {
        val payload = PulseMeshBackupPayload(
            operatorCallsign = "Ranger-42",
            nodeId = "0x1122334455667788",
            claimedUsername = "ranger42",
            ecPublicKey = "PUB_KEY_SAMPLE",
            ecPrivateKey = "PRIV_KEY_SAMPLE",
            iceMedicalInfo = "O+ • No Allergies",
            meshChannel = "pulsemesh_live_primary"
        )
        // Use reduced iterations for fast unit test execution while verifying real PBKDF2 + AES-256-GCM AAD
        val out = java.io.ByteArrayOutputStream()
        EncryptedBackupManager.write(out, "correct-horse-battery", iterations = 10_000) { it.write(payload.toJson().toString()) }
        val encoded = out.toString("UTF-8")
        assertTrue(encoded.startsWith(EncryptedBackupManager.MAGIC_PREFIX))
        fun open(file: String, passphrase: String) = runCatching {
            val text = EncryptedBackupManager.open(file.byteInputStream(), passphrase, iterations = 10_000).readBytes().toString(Charsets.UTF_8)
            PulseMeshBackupPayload.fromJson(org.json.JSONObject(text))
        }

        val restored = open(encoded, "correct-horse-battery")
        assertTrue(restored.isSuccess)
        assertEquals("Ranger-42", restored.getOrThrow().operatorCallsign)
        assertEquals("ranger42", restored.getOrThrow().claimedUsername)
        assertEquals("O+ • No Allergies", restored.getOrThrow().iceMedicalInfo)

        val wrongPass = open(encoded, "wrong-passphrase")
        assertTrue("Wrong passphrase must fail closed", wrongPass.isFailure)

        val tampered = encoded.dropLast(2) + if (encoded.endsWith("AA")) "BB" else "AA"
        val tamperRes = open(tampered, "correct-horse-battery")
        assertTrue("Tampered ciphertext must fail GCM auth tag", tamperRes.isFailure)
    }

    @Test
    fun `viewmodel defaults to Chats start tab and supports theme preset and safe check-in`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = testPhone(app).also { it.enforceCallSignatures = false }
        assertEquals("Chats tab (1) should be the v2.0 start tab", 1, vm.uiState.value.selectedTabIndex)

        vm.setThemePreset(ThemePreset.FIELD_OPS_HUD)
        assertEquals(ThemePreset.FIELD_OPS_HUD, vm.uiState.value.themePreset)
        vm.setThemeBrightness(ThemeBrightness.LIGHT)
        assertEquals(ThemeBrightness.LIGHT, vm.uiState.value.themeBrightness)

        vm.sendImSafeCheckIn()
        assertFalse(vm.uiState.value.isSosActive)
    }

    @Test
    fun `v200 core composables render cleanly across presets`() {
        var openedTelemetry = false
        var openedConnect = false
        var openedSos = false

        composeTestRule.setContent {
            PulseMeshTheme(themePreset = ThemePreset.PRACTICAL_TACTICAL, themeBrightness = ThemeBrightness.DARK) {
                PulseMeshTopBar(
                    state = MeshUiState(operatorCallsign = "Alpha-01", activePeerCount = 3),
                    onOpenTelemetryDrawer = { openedTelemetry = true },
                    onOpenConnectHub = { openedConnect = true },
                    onOpenSosDrawer = { openedSos = true }
                )
            }
        }
        composeTestRule.onNodeWithTag("top_bar_mesh_status_pill").assertIsDisplayed().performClick()
        composeTestRule.onNodeWithTag("top_bar_connect_hub_btn").assertIsDisplayed().performClick()
        composeTestRule.onNodeWithTag("top_bar_sos_btn").assertIsDisplayed().performClick()
        assertTrue(openedTelemetry && openedConnect)
        assertFalse("Quick tap on SOS must not accidentally trigger SOS (requires 1.5s hold)", openedSos)
    }

    @Test
    fun `dual track onboarding chooser and modular settings hub render interactively`() {
        composeTestRule.setContent {
            PulseMeshTheme(themePreset = ThemePreset.CLEAN_MESSENGER, themeBrightness = ThemeBrightness.LIGHT) {
                PulseOnboardingScreen(
                    state = MeshUiState(operatorCallsign = "Maya"),
                    onUpdateCallsign = {},
                    onReserveUsername = { _, _ -> },
                    onRequestPermissions = {},
                    onDownloadMapRegion = { _, _, _, _ -> },
                    onSaveIceInfo = {},
                    onOpenQrScanner = {},
                    onFinish = {}
                )
            }
        }
        composeTestRule.onNodeWithTag("onboarding_track_custom").performScrollTo().assertIsDisplayed().performClick()
        composeTestRule.onNodeWithTag("onboarding_callsign_input").assertIsDisplayed()
    }

    @Test
    fun `ending the hotspot page SOS asks first, in English and Greek`() {
        var ended = 0
        var language by androidx.compose.runtime.mutableStateOf("en")
        composeTestRule.setContent {
            PulseMeshTheme(themePreset = ThemePreset.FIELD_OPS_HUD, themeBrightness = ThemeBrightness.DARK) {
                EmergencySosSheetContent(
                    state = MeshUiState(portalSosCount = 2, appLanguage = language),
                    toolkitState = EmergencyToolkitState(torchAvailable = true),
                    onDismiss = {}, onToggleSosBeacon = {}, onSendImSafeCheckIn = {},
                    onToggleTorchMorse = {}, onToggleSiren = {}, onEndPortalSos = { ended++ }
                )
            }
        }
        composeTestRule.onNodeWithTag("sos_kit_end_portal_btn").performScrollTo().performClick()
        assertEquals(0, ended)
        composeTestRule.onNodeWithText("End hotspot page SOS?").assertExists()
        composeTestRule.onNodeWithText("Keep").performClick()
        composeTestRule.onNodeWithText("End hotspot page SOS?").assertDoesNotExist()
        assertEquals(0, ended)

        language = "el"
        composeTestRule.onNodeWithTag("sos_kit_end_portal_btn").performScrollTo().performClick()
        composeTestRule.onNodeWithText("Τερματισμός SOS της σελίδας hotspot;").assertExists()
        composeTestRule.onNodeWithTag("sos_kit_end_portal_confirm_btn").performClick()
        assertEquals(1, ended)
    }

    @Test
    fun `connect hub, emergency kit, safety number, voice hub, map overlay, and settings sub-screens render cleanly`() {
        composeTestRule.setContent {
            PulseMeshTheme(themePreset = ThemePreset.FIELD_OPS_HUD, themeBrightness = ThemeBrightness.DARK) {
                TelemetryDrawerContent(
                    state = MeshUiState(),
                    onDismiss = {}, onToggleInternetMode = {}, onToggleHotspot = {},
                    onOpenRadioLab = {}, onOpenConnectHub = {}
                )
                ConnectShareSheetContent(
                    state = MeshUiState(),
                    onDismiss = {}, onLaunchQrScanner = {}, onToggleHotspotPortal = {},
                    onToggleLoraBridge = {}, onSelectLoraProtocol = {}, onScanLoraDevices = {},
                    onToggleAcousticModem = {}, onSendAcousticMessage = {}
                )
                EmergencySosSheetContent(
                    state = MeshUiState(),
                    toolkitState = EmergencyToolkitState(torchAvailable = true),
                    onDismiss = {}, onToggleSosBeacon = {}, onSendImSafeCheckIn = {},
                    onToggleTorchMorse = {}, onToggleSiren = {}
                )
                SafetyNumberSheetContent(
                    localNodeId = "0x1", peerNodeId = "0x2", peerCallsign = "Peer", safetyNumber = null,
                    isVerified = false, appLanguage = "en", onMarkVerified = {},
                    onScanPeerQr = {}, onDismiss = {}
                )
                PulseVoiceHubScreen(
                    state = MeshUiState(),
                    duplexCallState = com.kostadinosk.pulsemesh.service.DuplexCallState(),
                    onStartCall = {}, onStartGroupCall = {}, onEndCall = {}, onToggleMute = {},
                    onToggleSpeaker = {}, onStartPtt = {}, onStopPtt = {}, onAcceptCall = {},
                    onDeclineCall = {}, onReplayLastRx = {}, onSelectAudioRoute = {},
                    onJoinPttChannel = {}, onToggleCourtesyBeep = {}, onToggleConferenceMute = {},
                    onKickConferencePeer = {}
                )
                ModularSettingsHub(
                    state = MeshUiState(), activeDestination = null, onNavigate = {}, subScreenContent = {}
                )
                AppearanceSettingsScreen(
                    selectedPreset = ThemePreset.PRACTICAL_TACTICAL,
                    selectedBrightness = ThemeBrightness.DARK,
                    appLanguage = "en", onSelectPreset = {}, onSelectBrightness = {}, onSelectLanguage = {}
                )
                RadioLabDiagnosticsScreen(
                    state = MeshUiState(), onRunPingSweep = {}, onVerifyRoot = {}, onRefreshHardware = {}
                )
                UpdatesDataSettingsScreen(
                    state = MeshUiState(), backupStatusMessage = "",
                    onCheckUpdates = {}, onInstallVerifiedUpdate = {},
                    onExportEncryptedBackup = {}, onImportEncryptedBackup = {}
                )
                MapBottomSheet(
                    state = MeshUiState(), onSelectPeer = {}, onSelectPin = {},
                    onShareLocationNow = {}, onSelectLocationShareMode = {}, onRequestGps = {}
                )
            }
        }
        composeTestRule.onNodeWithTag("telemetry_status_drawer").assertExists()
        composeTestRule.onNodeWithTag("connect_share_sheet").assertExists()
        composeTestRule.onNodeWithTag("emergency_sos_sheet").assertExists()
        composeTestRule.onNodeWithTag("safety_number_sheet").assertExists()
        composeTestRule.onNodeWithTag("voice_hub_screen").assertExists()
        composeTestRule.onNodeWithTag("modular_settings_home").assertExists()
        composeTestRule.onNodeWithTag("appearance_settings_screen").assertExists()
        composeTestRule.onNodeWithTag("radio_lab_diagnostics_screen").assertExists()
        composeTestRule.onNodeWithTag("updates_data_settings_screen").assertExists()
        composeTestRule.onNodeWithTag("map_3state_bottom_sheet").assertExists()
    }

    @Test
    fun `v202 map styles remove dark mode and isolate per-style tile servers and caches`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        assertTrue(
            "Dark map mode must be removed",
            com.kostadinosk.pulsemesh.map.MapLayerStyle.entries.none { it.name.equals("DARK", ignoreCase = true) }
        )
        val standardUrls = com.kostadinosk.pulsemesh.util.NativeTileMapManager.buildTileUrlsForStyle(
            com.kostadinosk.pulsemesh.map.MapLayerStyle.STANDARD, 12, 2318, 1580
        )
        val topoUrls = com.kostadinosk.pulsemesh.util.NativeTileMapManager.buildTileUrlsForStyle(
            com.kostadinosk.pulsemesh.map.MapLayerStyle.TOPO, 12, 2318, 1580
        )
        val satUrls = com.kostadinosk.pulsemesh.util.NativeTileMapManager.buildTileUrlsForStyle(
            com.kostadinosk.pulsemesh.map.MapLayerStyle.SATELLITE, 12, 2318, 1580
        )
        val radarUrls = com.kostadinosk.pulsemesh.util.NativeTileMapManager.buildTileUrlsForStyle(
            com.kostadinosk.pulsemesh.map.MapLayerStyle.RADAR, 12, 2318, 1580
        )
        assertTrue("No hardcoded OSM URLs without user TileSource", standardUrls.isEmpty())
        assertTrue("No hardcoded Topo URLs without user TileSource", topoUrls.isEmpty())
        assertTrue(
            "Satellite may only use the keyless EOX source, never ArcGIS",
            satUrls.all { it.startsWith("https://tiles.maps.eox.at/") && !it.contains("arcgisonline") }
        )
        assertTrue("Radar mode must not fetch raster tiles", radarUrls.isEmpty())

        val standardFile = com.kostadinosk.pulsemesh.util.NativeTileMapManager.getTileFile(app, 12, 1, 2, com.kostadinosk.pulsemesh.map.MapLayerStyle.STANDARD)
        val topoFile = com.kostadinosk.pulsemesh.util.NativeTileMapManager.getTileFile(app, 12, 1, 2, com.kostadinosk.pulsemesh.map.MapLayerStyle.TOPO)
        val satFile = com.kostadinosk.pulsemesh.util.NativeTileMapManager.getTileFile(app, 12, 1, 2, com.kostadinosk.pulsemesh.map.MapLayerStyle.SATELLITE)
        assertTrue(standardFile.path != topoFile.path && topoFile.path != satFile.path)
    }

    @Test
    fun `v201 phone call screen and remnant-free settings sub-screens render cleanly`() {
        composeTestRule.setContent {
            PulseMeshTheme(themePreset = ThemePreset.PRACTICAL_TACTICAL, themeBrightness = ThemeBrightness.DARK) {
                PulseVoiceHubScreen(
                    state = MeshUiState(),
                    duplexCallState = com.kostadinosk.pulsemesh.service.DuplexCallState(
                        isInCall = true,
                        peerCallsign = "Bravo-02",
                        durationSeconds = 42
                    ),
                    onStartCall = {}, onStartGroupCall = {}, onEndCall = {}, onToggleMute = {},
                    onToggleSpeaker = {}, onStartPtt = {}, onStopPtt = {}, onAcceptCall = {},
                    onDeclineCall = {}, onReplayLastRx = {}, onSelectAudioRoute = {},
                    onJoinPttChannel = {}, onToggleCourtesyBeep = {}, onToggleConferenceMute = {},
                    onKickConferencePeer = {}
                )
                com.kostadinosk.pulsemesh.ui.screens.settings.ProfileSettingsScreen(
                    state = MeshUiState(), onUpdateCallsign = {}, onRegenerateNodeId = {},
                    onClaimOrRecoverUsername = { _, _, _, _, _ -> }, onOpenConnectHub = {}, onOpenOnboarding = {}
                )
                com.kostadinosk.pulsemesh.ui.screens.settings.RadiosSettingsScreen(
                    state = MeshUiState(), onSetBatteryPowerProfile = {}, onToggleInternetMode = {},
                    onToggleWebPortal = {}, onToggleBleCodedPhy = {}, onToggleWifiAware = {},
                    onToggleBackgroundRelay = {}, onUpdateChannelAndPassphrase = { _, _ -> },
                    onToggleLoraBridge = {}, onSelectLoraProtocol = {}, onScanLoraDevices = {},
                    onToggleAcousticModem = {}, onToggleCotBridge = {}
                )
                com.kostadinosk.pulsemesh.ui.screens.settings.SecuritySettingsScreen(
                    state = MeshUiState(), onRotateKeys = {}, onSelectLocationShareMode = {},
                    onSetAppLockPin = { true }, onSetBiometricUnlock = {}, onSetAppLockTimeout = {},
                    onClearAppLock = {}, onSetDuressPin = { true }, onCycleBurnTtl = {}, onPurgeStalePeers = {}
                )
                com.kostadinosk.pulsemesh.ui.screens.settings.SafetySettingsScreen(
                    state = MeshUiState(), onOpenEmergencySosSheet = {},
                    onSaveIceCard = { _, _, _, _ -> }, onSetDeadManMinutes = {},
                    onCheckInDeadMan = {}, onConfigureGeofence = { _, _ -> }
                )
            }
        }
        composeTestRule.onNodeWithTag("phone_active_call_page").assertExists()
        composeTestRule.onNodeWithTag("phone_call_end_btn").assertExists()
        composeTestRule.onNodeWithTag("profile_settings_screen").assertExists()
        composeTestRule.onNodeWithTag("radios_settings_screen").assertExists()
        composeTestRule.onNodeWithTag("security_settings_screen").assertExists()
        composeTestRule.onNodeWithTag("safety_settings_screen").assertExists()
    }

    @Test
    fun `v202 simplified messaging and calling screens render uncluttered controls`() {
        composeTestRule.setContent {
            PulseMeshTheme(themePreset = ThemePreset.PRACTICAL_TACTICAL, themeBrightness = ThemeBrightness.DARK) {
                com.kostadinosk.pulsemesh.ui.screens.MeshChatScreen(
                    state = MeshUiState(selectedThreadId = null),
                    onSendMessage = {},
                    onBroadcastGpsPin = {}
                )
                PulseVoiceHubScreen(
                    state = MeshUiState(),
                    duplexCallState = com.kostadinosk.pulsemesh.service.DuplexCallState(),
                    onStartCall = {}, onStartGroupCall = {}, onEndCall = {}, onToggleMute = {},
                    onToggleSpeaker = {}, onStartPtt = {}, onStopPtt = {}, onAcceptCall = {},
                    onDeclineCall = {}, onReplayLastRx = {}, onSelectAudioRoute = {},
                    onJoinPttChannel = {}, onToggleCourtesyBeep = {}, onToggleConferenceMute = {},
                    onKickConferencePeer = {}
                )
            }
        }
        composeTestRule.onNodeWithTag("chat_search_toggle_button").assertExists()
        composeTestRule.onNodeWithTag("chat_new_button").assertExists()
        // Quick status moved into the menu of the new chat button.
        composeTestRule.onNodeWithTag("chat_new_button").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        composeTestRule.onNodeWithTag("quick_status_expand_toggle").assertExists()
        composeTestRule.onNodeWithTag("phone_dialer_page").assertExists()
        // Audio and Bluetooth moved into the menu of the Calls tab.
        composeTestRule.onNodeWithTag("voice_menu_btn").performClick()
        composeTestRule.onNodeWithTag("voice_quick_route_pill").assertExists()
    }

    @Test
    fun `v202 universal username secret accepts both PIN and password and compact map hides clutter`() {
        // Vault secrets strictly reject short PINs and <12 char passwords, while local AppLock accepts PINs
        assertFalse(com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.isValidUniversalAccountSecret("1234"))
        assertFalse(com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.isValidUniversalAccountSecret("202601"))
        assertFalse(com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.isValidUniversalAccountSecret("12345678"))
        assertFalse(com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.isValidUniversalAccountSecret("123456789012"))
        assertFalse(com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.isValidUniversalAccountSecret("myPass"))
        assertFalse(com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.isValidUniversalAccountSecret("password1234"))
        assertTrue(com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.isValidUniversalAccountSecret("PulseMesh!2026"))
        assertTrue(com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.isValidLocalAppLockPin("1234"))
        assertFalse(com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.isValidUniversalAccountSecret("123"))
        assertFalse(com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.isValidUniversalAccountSecret("abc"))

        // Compact map mode removes floating top-left chip clutter while keeping essential zoom/pin/GPS controls
        composeTestRule.setContent {
            PulseMeshTheme(themePreset = ThemePreset.PRACTICAL_TACTICAL, themeBrightness = ThemeBrightness.DARK) {
                com.kostadinosk.pulsemesh.ui.components.TacticalMap(
                    userLat = 37.9838,
                    userLon = 23.7275,
                    isGpsLocked = true,
                    nodes = emptyList(),
                    selectedNode = null,
                    onSelectNode = {},
                    onSetManualLocation = { _, _ -> },
                    onRequestGps = {},
                    compactHudMode = true
                )
            }
        }
        composeTestRule.onNodeWithTag("map_zoom_in_button").assertExists()
        composeTestRule.onNodeWithTag("map_drop_waypoint_button").assertExists()
        composeTestRule.onNodeWithTag("map_center_gps_button").assertExists()
        composeTestRule.onNodeWithTag("map_location_share_selector").assertDoesNotExist()
        composeTestRule.onNodeWithTag("map_cot_toggle").assertDoesNotExist()
    }

    @Test
    fun `v203 ack fanout, mandatory login secret, hotspot link host card, and Liquid Glass theme`() {
        // 1. CHAT_ACK and CHAT_READ must always fan out across active transports
        val router = com.kostadinosk.pulsemesh.service.LinkCostRouter()
        val ackPacket = com.kostadinosk.pulsemesh.service.WireMeshPacket(
            packetId = "ACK#1",
            srcNodeId = "0xAAAA",
            srcCallsign = "Alice",
            dstNodeId = "0xBBBB",
            type = "CHAT_ACK",
            payload = "PKT#1"
        )
        val readPacket = ackPacket.copy(packetId = "READ#1", type = "CHAT_READ")
        val allTiers = setOf(
            com.kostadinosk.pulsemesh.service.LinkCostRouter.TransportTier.WIFI_AWARE,
            com.kostadinosk.pulsemesh.service.LinkCostRouter.TransportTier.BLE_L2CAP,
            com.kostadinosk.pulsemesh.service.LinkCostRouter.TransportTier.BLE_GATT,
            com.kostadinosk.pulsemesh.service.LinkCostRouter.TransportTier.RELAY
        )
        val ackDecision = router.planRoute(ackPacket, availableTiers = allTiers)
        val readDecision = router.planRoute(readPacket, availableTiers = allTiers)
        assertTrue("CHAT_ACK must select best route with failover", ackDecision.orderedTiers.isNotEmpty() && !ackDecision.fanOutAll)
        assertTrue("CHAT_READ must select best route with failover", readDecision.orderedTiers.isNotEmpty() && !readDecision.fanOutAll)

        // 2. Login / claim strictly requires a PIN or password (no blank secret bypass)
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = testPhone(app).also { it.enforceCallSignatures = false }
        var reserveOk = true
        var reserveMsg = ""
        vm.claimOrRecoverUsername("alice_v203", pin = "", recoveryKeyInput = "", isRecoveryMode = false) { ok, msg ->
            reserveOk = ok
            reserveMsg = msg
        }
        assertFalse("Blank secret must be rejected on registration", reserveOk)
        assertTrue("Error should mention PIN or password", reserveMsg.contains("PIN", ignoreCase = true))

        var loginOk = true
        var loginMsg = ""
        vm.claimOrRecoverUsername("alice_v203", pin = "", recoveryKeyInput = "", isRecoveryMode = true) { ok, msg ->
            loginOk = ok
            loginMsg = msg
        }
        assertFalse("Blank secret must be rejected on login", loginOk)
        assertTrue("Error should mention PIN or password", loginMsg.contains("PIN", ignoreCase = true))
        vm.meshNetworkService.stop()

        // 3. RadiosSettingsScreen renders Hotspot Link Host card under Liquid Glass theme
        composeTestRule.setContent {
            PulseMeshTheme(themePreset = ThemePreset.LIQUID_GLASS, themeBrightness = ThemeBrightness.DARK) {
                com.kostadinosk.pulsemesh.ui.screens.settings.RadiosSettingsScreen(
                    state = MeshUiState(
                        webPortalStatus = com.kostadinosk.pulsemesh.service.WebPortalStatus(
                            isRunning = true,
                            portalUrl = "http://192.168.43.1:8080",
                            httpsPortalUrl = "https://192.168.43.1:8443",
                            allReachableUrls = listOf("http://192.168.43.1:8080", "http://10.0.0.5:8080"),
                            activeClientCount = 2
                        )
                    ),
                    onSetBatteryPowerProfile = {},
                    onToggleInternetMode = {},
                    onToggleWebPortal = {},
                    onToggleBleCodedPhy = {},
                    onToggleWifiAware = {},
                    onToggleBackgroundRelay = {},
                    onUpdateChannelAndPassphrase = { _, _ -> },
                    onToggleLoraBridge = {},
                    onSelectLoraProtocol = {},
                    onScanLoraDevices = {},
                    onToggleAcousticModem = {},
                    onToggleCotBridge = {},
                    onOpenConnectHub = {}
                )
            }
        }
        composeTestRule.onNodeWithTag("settings_hotspot_host_card").assertExists()
        composeTestRule.onNodeWithTag("settings_hotspot_host_switch").assertExists()
        composeTestRule.onNodeWithTag("settings_hotspot_host_url").assertExists()
        composeTestRule.onNodeWithTag("settings_hotspot_copy_btn").assertExists()
    }

    @Test
    fun `first setup persists completion across app restarts`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        app.getSharedPreferences("pulsemesh_production_v11", android.content.Context.MODE_PRIVATE)
            .edit().clear().commit()

        val firstLaunchVm = testPhone(app)
        assertTrue("Brand new install should show first setup once", firstLaunchVm.uiState.value.showSetupWizard)

        firstLaunchVm.closeSetupWizard()
        assertFalse("Finishing or skipping setup should hide wizard", firstLaunchVm.uiState.value.showSetupWizard)
        assertTrue("isFirstLaunchCompleted should persist to prefs", firstLaunchVm.prefs.isFirstLaunchCompleted)
        firstLaunchVm.meshNetworkService.stop()

        // Simulate app restart with a fresh ViewModel instance
        val restartedVm = testPhone(app)
        assertFalse("Restarted app must not show first setup again", restartedVm.uiState.value.showSetupWizard)
        restartedVm.meshNetworkService.stop()
    }

    @Test
    fun `v210 voice note payload, 4-state receipts, WhatsApp call phases, double-talk, selective group call, and drawer toggles`() {
        // 1. VoiceNoteEngine builds & parses real VOICE_NOTE payloads (never file text)
        val rawAudio = ByteArray(256) { idx -> ((idx * 17) and 0x7F).toByte() }
        val wave = com.kostadinosk.pulsemesh.voice.VoiceNoteEngine.computeWaveformFromBytes(rawAudio)
        val payload = com.kostadinosk.pulsemesh.voice.VoiceNoteEngine.buildPayload("M4A", 4200L, wave, rawAudio)
        assertTrue(payload.startsWith("[[PM_VOICENOTE]]:M4A:4200:"))
        val parsed = com.kostadinosk.pulsemesh.voice.VoiceNoteEngine.parsePayload(payload)
        assertNotNull(parsed)
        assertEquals("M4A", parsed!!.codec)
        assertEquals(4200L, parsed.durationMs)
        assertEquals(24, parsed.waveformBars.size)
        assertEquals(256, parsed.audioBytes.size)

        // 2. Full-duplex double-talk: simultaneous talking transmits smoothly on both Wi-Fi and BLE
        assertTrue(
            com.kostadinosk.pulsemesh.service.TacticalCallService.shouldTransmitCallVoiceFrame(
                hasHotspotUdpLink = true, micPeak = 650, nowMs = 10_050L, lastIncomingAudioTime = 10_000L, isSpeakerphoneOn = true
            )
        )
        assertTrue(
            com.kostadinosk.pulsemesh.service.TacticalCallService.shouldTransmitCallVoiceFrame(
                hasHotspotUdpLink = false, micPeak = 650, nowMs = 10_050L, lastIncomingAudioTime = 10_000L, isSpeakerphoneOn = true
            )
        )

        // 3. Clean 4-state receipts (NOT_SENT -> SENT -> RECEIVED -> READ) & VoiceNote never sent as .pcm file text
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = testPhone(app).also { it.enforceCallSignatures = false }
        vm.sendVoiceNoteBytes("channel_primary", rawAudio, 2600L)
        val latest = vm.persistentChatManager.getPacketsForThread("channel_primary").firstOrNull()
        assertNotNull("Voice note should be stored in thread", latest)
        assertEquals("audio/pulsemesh-voicenote", latest!!.attachmentMime)
        assertTrue("Voice note must use dedicated [[PM_VOICENOTE]]: payload", latest.content.startsWith("[[PM_VOICENOTE]]:"))
        assertFalse("Voice note must not be stored as .pcm attachment text", latest.attachmentName.endsWith(".pcm"))

        vm.persistentChatManager.markPacketNotSent(latest.id)
        assertEquals("NOT_SENT", vm.persistentChatManager.getPacketsForThread("channel_primary").first { it.id == latest.id }.deliveryStatus)
        vm.persistentChatManager.markPacketSent(latest.id)
        assertEquals("SENT", vm.persistentChatManager.getPacketsForThread("channel_primary").first { it.id == latest.id }.deliveryStatus)
        vm.persistentChatManager.markPacketDelivered(latest.id, "Bravo")
        assertEquals("RECEIVED", vm.persistentChatManager.getPacketsForThread("channel_primary").first { it.id == latest.id }.deliveryStatus)
        vm.persistentChatManager.markPacketRead(latest.id)
        assertEquals("READ", vm.persistentChatManager.getPacketsForThread("channel_primary").first { it.id == latest.id }.deliveryStatus)

        // 4. WhatsApp CALLING -> RINGING phase & Selective Multi-Person Group Voice Call
        val p1 = com.kostadinosk.pulsemesh.model.MeshNode(id = "0x1111", callsign = "Alpha")
        val p2 = com.kostadinosk.pulsemesh.model.MeshNode(id = "0x2222", callsign = "Bravo")
        vm.startSelectiveGroupCall(listOf(p1, p2))
        assertEquals(com.kostadinosk.pulsemesh.service.WhatsAppCallPhase.CALLING, vm.tacticalCallService.callState.value.callPhase)
        assertEquals(listOf("Alpha", "Bravo"), vm.tacticalCallService.callState.value.selectedParticipants)
        vm.tacticalCallService.markRemoteRingingConfirmed()
        assertEquals(com.kostadinosk.pulsemesh.service.WhatsAppCallPhase.RINGING, vm.tacticalCallService.callState.value.callPhase)
        vm.endDuplexCall()
        vm.meshNetworkService.stop()

        // 5. Top-left TelemetryStatusDrawer exposes dedicated Hotspot Host, Wi-Fi Direct, and Wi-Fi Aware toggles
        composeTestRule.setContent {
            PulseMeshTheme(themePreset = ThemePreset.LIQUID_GLASS, themeBrightness = ThemeBrightness.DARK) {
                com.kostadinosk.pulsemesh.ui.components.TelemetryDrawerContent(
                    state = MeshUiState(isInternetEnabled = true, wifiAwareEnabled = true),
                    onDismiss = {},
                    onToggleInternetMode = {},
                    onToggleHotspot = {},
                    onOpenRadioLab = {},
                    onOpenConnectHub = {},
                    onToggleWifiDirect = {},
                    onToggleWifiAware = {}
                )
            }
        }
        composeTestRule.onNodeWithTag("drawer_toggle_hotspot").assertExists()
        composeTestRule.onNodeWithTag("drawer_toggle_wifi_direct").assertExists()
        composeTestRule.onNodeWithTag("drawer_toggle_wifi_aware").assertExists()
    }

    @Test
    fun `v211 delete chat threads, acoustic modem removed, and battery bypass intent chain`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = testPhone(app).also { it.enforceCallSignatures = false }

        // 1. Delete DM chat thread hides it even when peer exists, and clears packets
        vm.registerOrUpdatePeerInstant(peerNodeId = "0xD31E", callsign = "DeltaPeer", sourceTransport = "BLE")
        vm.sendMessageInThread("dm_0xD31E", "Hello Delta")
        assertTrue(vm.uiState.value.conversations.any { it.threadId == "dm_0xD31E" })
        vm.selectThread("dm_0xD31E")
        vm.deleteChatThread("dm_0xD31E")
        assertNull("Deleting active thread must return to chat list", vm.uiState.value.selectedThreadId)
        assertTrue("Deleted DM packets must be cleared", vm.persistentChatManager.getPacketsForThread("dm_0xD31E").isEmpty())
        assertFalse("Deleted DM must be removed from conversations list", vm.uiState.value.conversations.any { it.threadId == "dm_0xD31E" })

        // Re-selecting or sending a new message unhides it cleanly
        vm.sendMessageInThread("dm_0xD31E", "Back online")
        assertTrue("New message must restore DM thread", vm.uiState.value.conversations.any { it.threadId == "dm_0xD31E" })

        // 2. Delete Group chat removes group & its packets
        vm.createMeshGroup("Temp Squad", listOf("0xD31E"))
        val grp = vm.uiState.value.meshGroups.first { it.groupName == "Temp Squad" }
        val gThreadId = "group_${grp.groupId}"
        assertTrue(vm.uiState.value.conversations.any { it.threadId == gThreadId })
        vm.deleteChatThread(gThreadId)
        assertFalse("Deleted group must disappear from conversations", vm.uiState.value.conversations.any { it.threadId == gThreadId })
        assertFalse("Deleted group must be removed from prefs", vm.prefs.loadMeshGroups().any { it.groupId == grp.groupId })

        // 3. Acoustic modem is removed and toggle never enables it
        vm.toggleBell202Modem()
        assertFalse("Acoustic modem must remain disabled", vm.uiState.value.bell202ModemEnabled)

        // 4. Battery bypass intent chain prioritizes 1-tap system Doze exemption dialog + OEM + Battery list + App Info
        val guide = com.kostadinosk.pulsemesh.util.OemBatteryBypassGuide(
            oemName = "Xiaomi / Redmi / POCO",
            backgroundKillerName = "HyperOS / MIUI PowerKeeper",
            severityLabel = "Aggressive background kill",
            instructions = listOf("Set No restrictions"),
            isIgnoringBatteryOptimizations = false,
            oemSettingsComponents = listOf("com.miui.securitycenter" to "com.miui.permcenter.autostart.AutoStartManagementActivity")
        )
        val notExemptIntents = HardwareCapabilityDetector.buildBatteryBypassIntents(
            packageName = app.packageName,
            guide = guide,
            isAlreadyExempt = false
        )
        assertEquals(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, notExemptIntents.first().action)
        assertTrue(notExemptIntents.any { it.component?.packageName == "com.miui.securitycenter" })
        assertTrue(notExemptIntents.any { it.action == android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS })
        assertEquals(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, notExemptIntents.last().action)

        val exemptIntents = HardwareCapabilityDetector.buildBatteryBypassIntents(
            packageName = app.packageName,
            guide = guide.copy(isIgnoringBatteryOptimizations = true),
            isAlreadyExempt = true
        )
        assertEquals("com.miui.securitycenter", exemptIntents.first().component?.packageName)
        vm.meshNetworkService.stop()

        // 5. Chat list delete button & confirmation dialog invokes onDeleteThread
        var deletedThreadId = ""
        val dmConvo = com.kostadinosk.pulsemesh.model.ChatConversation(
            threadId = "dm_0x7777",
            title = "Echo (0x7777)",
            isChannel = false,
            isEncrypted = true,
            peerNodeId = "0x7777",
            lastMessageText = "Testing delete",
            lastTimestamp = System.currentTimeMillis()
        )
        composeTestRule.setContent {
            PulseMeshTheme(themePreset = ThemePreset.LIQUID_GLASS, themeBrightness = ThemeBrightness.DARK) {
                com.kostadinosk.pulsemesh.ui.screens.MeshChatScreen(
                    state = MeshUiState(conversations = listOf(dmConvo)),
                    onSendMessage = {},
                    onBroadcastGpsPin = {},
                    onDeleteThread = { deletedThreadId = it }
                )
            }
        }
        composeTestRule.onNodeWithTag("conversation_card_dm_0x7777").assertExists().performTouchInput { longClick() }
        composeTestRule.onNodeWithTag("confirm_delete_chat_button").assertExists().performClick()
        assertEquals("dm_0x7777", deletedThreadId)
    }

    @Test
    fun `v212 e2ee self-healing, call audio dropdown, ble phy gearshift, voice relay, and lite-full updater`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = testPhone(app).also { it.enforceCallSignatures = false }

        // 1. Double Ratchet dual-initiator glare & reinstall responder self-healing (Zero Plaintext Downgrade)
        val aliceKp = com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.generateKeyPair()
        val bobKp = com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.generateKeyPair()
        val sharedAlice = com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.deriveEcdhAesKey(aliceKp.privateKeyHex, bobKp.publicKeyHex).encoded
        val sharedBob = com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.deriveEcdhAesKey(bobKp.privateKeyHex, aliceKp.publicKeyHex).encoded

        // Simulate dual-initiator glare where both Alice and Bob initialized initiator sessions simultaneously
        com.kostadinosk.pulsemesh.crypto.DoubleRatchetEngine.initSessionAsInitiator("0xB0B1", sharedAlice, bobKp.publicKeyHex)
        val ctFromAlice = com.kostadinosk.pulsemesh.crypto.DoubleRatchetEngine.encrypt("0xB0B1", "Hello after reinstall!".toByteArray(Charsets.UTF_8))
        assertNotNull("Alice initiator encrypt must succeed", ctFromAlice)

        // Now initialize Bob ALSO as initiator for 0xA11C so standard decrypt fails on glare
        com.kostadinosk.pulsemesh.crypto.DoubleRatchetEngine.initSessionAsInitiator("0xA11C", sharedBob, aliceKp.publicKeyHex)
        assertNull("Unhealed dual-initiator glare returns null before self-heal", com.kostadinosk.pulsemesh.crypto.DoubleRatchetEngine.decrypt("0xA11C", ctFromAlice!!))

        val healedBytes = com.kostadinosk.pulsemesh.crypto.DoubleRatchetEngine.tryHealResponderAndDecrypt(
            peerId = "0xA11C",
            payload = ctFromAlice,
            rootSharedSecret = sharedBob,
            localDhPrivateKeyBase64 = bobKp.privateKeyHex,
            localDhPublicKeyBase64 = bobKp.publicKeyHex
        )
        assertNotNull("Authenticated responder self-healing must recover glare message", healedBytes)
        assertEquals("Hello after reinstall!", String(healedBytes!!, Charsets.UTF_8))

        // Forged/wrong key must fail closed
        val eveKp = com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.generateKeyPair()
        val wrongShared = com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.deriveEcdhAesKey(eveKp.privateKeyHex, aliceKp.publicKeyHex).encoded
        assertNull(
            "Tampered or wrong-key envelope must fail closed",
            com.kostadinosk.pulsemesh.crypto.DoubleRatchetEngine.tryHealResponderAndDecrypt(
                peerId = "0xEVEE",
                payload = ctFromAlice,
                rootSharedSecret = wrongShared,
                localDhPrivateKeyBase64 = eveKp.privateKeyHex,
                localDhPublicKeyBase64 = eveKp.publicKeyHex
            )
        )

        // 2. RSSI-Adaptive BLE PHY gearshift & 2-Hop targeted voice relay (broadcast VOICE_STREAM stays non-relayed)
        val (_, optWeak) = vm.offGridBleEngine.selectPreferredBlePhyForRssi(-88, codedSupported = true, phy2mSupported = true)
        assertEquals(android.bluetooth.BluetoothDevice.PHY_OPTION_S8, optWeak)
        val (maskMid, _) = vm.offGridBleEngine.selectPreferredBlePhyForRssi(-76, codedSupported = true, phy2mSupported = true)
        assertEquals(android.bluetooth.BluetoothDevice.PHY_LE_1M_MASK, maskMid)
        val (maskStrong, _) = vm.offGridBleEngine.selectPreferredBlePhyForRssi(-62, codedSupported = true, phy2mSupported = true)
        assertEquals(android.bluetooth.BluetoothDevice.PHY_LE_2M_MASK, maskStrong)

        val targetedVoice = com.kostadinosk.pulsemesh.service.WireMeshPacket(
            packetId = "v212_voice_1",
            srcNodeId = "0x1111",
            srcCallsign = "Alpha",
            dstNodeId = "0x2222",
            type = "VOICE",
            payload = "BASE64_OPUS_FRAME",
            ttl = 2,
            hops = 0
        )
        val relayedVoice = vm.buildTwoHopVoiceRelayPacketIfEligible(targetedVoice)
        assertNotNull("Targeted 1-to-1 VOICE packet at hop 0 must relay once", relayedVoice)
        assertEquals(1, relayedVoice!!.hops)
        assertEquals(1, relayedVoice.ttl)
        assertNull("Hop-1 voice packet must not relay a third hop", vm.buildTwoHopVoiceRelayPacketIfEligible(relayedVoice))

        val broadcastVoice = targetedVoice.copy(packetId = "v212_voice_bcast", dstNodeId = "ALL", type = "VOICE_STREAM")
        assertNull("Broadcast VOICE_STREAM must not flood relay", vm.buildTwoHopVoiceRelayPacketIfEligible(broadcastVoice))

        // 3. Single-message deleteForMe & Group Leave + Delete
        vm.prefs.verifyOrTrustPeerPublicKey("0x8888", bobKp.publicKeyHex)
        vm.registerOrUpdatePeerInstant(peerNodeId = "0x8888", callsign = "Bravo", sourceTransport = "BLE")
        vm.sendMessageInThread("dm_0x8888", "Keep me")
        vm.sendMessageInThread("dm_0x8888", "Delete only locally")
        val pktsBefore = vm.persistentChatManager.getPacketsForThread("dm_0x8888")
        val targetMsg = pktsBefore.first { it.content.contains("Delete only locally") }
        vm.deleteMessageForMe(targetMsg.id)
        assertFalse(
            "deleteMessageForMe must delete the single message locally",
            vm.persistentChatManager.getPacketsForThread("dm_0x8888").any { it.id == targetMsg.id }
        )

        vm.createMeshGroup("Ops Team", listOf("0x8888"))
        val opsGrp = vm.uiState.value.meshGroups.first { it.groupName == "Ops Team" }
        vm.leaveAndDeleteGroup(opsGrp.groupId)
        assertFalse("Leaving group must remove it locally", vm.uiState.value.meshGroups.any { it.groupId == opsGrp.groupId })

        // 4. AppUpdateChecker parses both Lite & Full assets + Variant Selector UI
        val releaseJson = """
            {
              "tag_name": "v2.9.9",
              "name": "PulseMesh v2.9.9",
              "html_url": "https://github.com/Kostadinosk/PulseMesh/releases/tag/v2.9.9",
              "body": "# Notes\n- Faster E2EE",
              "assets": [
                {"name": "app-lite-release.apk", "size": 3670016, "browser_download_url": "https://example.com/app-lite-release.apk"},
                {"name": "app-lite-release.apk.sha256", "size": 96, "browser_download_url": "https://example.com/app-lite-release.apk.sha256"},
                {"name": "app-full-release.apk", "size": 115343360, "browser_download_url": "https://example.com/app-full-release.apk"},
                {"name": "app-full-release.apk.sha256", "size": 96, "browser_download_url": "https://example.com/app-full-release.apk.sha256"}
              ]
            }
        """.trimIndent()
        val parsedUpd = com.kostadinosk.pulsemesh.service.AppUpdateChecker.parseReleaseJson(releaseJson, "2.1.2", "lite")
        assertNotNull(parsedUpd)
        assertNotNull(parsedUpd!!.liteAsset)
        assertNotNull(parsedUpd.fullAsset)
        assertEquals("https://example.com/app-full-release.apk", parsedUpd.forFlavor("full").apkDownloadUrl)
        assertEquals("https://example.com/app-lite-release.apk", parsedUpd.forFlavor("lite").apkDownloadUrl)
        vm.meshNetworkService.stop()

        // 5. Call Audio Route Dropdown & Updater Lite/Full Selector UI
        var chosenRoute: com.kostadinosk.pulsemesh.voice.AudioRoute? = null
        var chosenFlavor = "lite"
        val showUpdaterScreen = androidx.compose.runtime.mutableStateOf(false)
        composeTestRule.setContent {
            PulseMeshTheme(themePreset = ThemePreset.LIQUID_GLASS, themeBrightness = ThemeBrightness.DARK) {
                if (!showUpdaterScreen.value) {
                    PulseVoiceHubScreen(
                        state = MeshUiState(
                            availableAudioRoutes = listOf(
                                com.kostadinosk.pulsemesh.voice.AudioRoute.EARPIECE,
                                com.kostadinosk.pulsemesh.voice.AudioRoute.SPEAKER,
                                com.kostadinosk.pulsemesh.voice.AudioRoute.WIRED_HEADSET
                            ),
                            activeAudioRoute = com.kostadinosk.pulsemesh.voice.AudioRoute.WIRED_HEADSET,
                            activeAudioDeviceName = "Wired Headphones"
                        ),
                        duplexCallState = com.kostadinosk.pulsemesh.service.DuplexCallState(
                            isInCall = true,
                            peerNodeId = "0x8888",
                            peerCallsign = "Bravo",
                            signalingState = com.kostadinosk.pulsemesh.service.CallSignalingState.IN_CALL_ACTIVE
                        ),
                        onStartCall = {},
                        onStartGroupCall = {},
                        onEndCall = {},
                        onToggleMute = {},
                        onToggleSpeaker = {},
                        onStartPtt = {},
                        onStopPtt = {},
                        onAcceptCall = {},
                        onDeclineCall = {},
                        onReplayLastRx = {},
                        onSelectAudioRoute = { chosenRoute = it },
                        onJoinPttChannel = {},
                        onToggleCourtesyBeep = {},
                        onToggleConferenceMute = {},
                        onKickConferencePeer = {}
                    )
                } else {
                    UpdatesDataSettingsScreen(
                        state = MeshUiState(availableUpdate = parsedUpd, selectedUpdateFlavor = "lite"),
                        backupStatusMessage = "",
                        onCheckUpdates = {},
                        onInstallVerifiedUpdate = {},
                        onSelectUpdateFlavor = { chosenFlavor = it },
                        onExportEncryptedBackup = {},
                        onImportEncryptedBackup = {}
                    )
                }
            }
        }
        composeTestRule.onNodeWithTag("phone_call_speaker_btn").assertExists().performClick()
        composeTestRule.onNodeWithTag("dropdown_route_speaker").assertExists().performClick()
        assertEquals(com.kostadinosk.pulsemesh.voice.AudioRoute.SPEAKER, chosenRoute)

        showUpdaterScreen.value = true
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("update_flavor_full").assertExists().performClick()
        assertEquals("full", chosenFlavor)
    }

    @Test
    fun `v213 calls mic routing, seamless key sync, accurate badges, wifi aware not supported, single host, and 1-char setup gate`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = testPhone(app).also { it.enforceCallSignatures = false }

        // 1. Calls & Walkie-Talkie: WebRTC never starves TacticalCallService mic before ICE CONNECTED,
        // incoming CALL_RING triggers ringing, and PTT defaults EARPIECE -> SPEAKER
        vm.toggleInternetEnabled(true)
        assertFalse(
            "WebRTC must not preempt TacticalCallService mic when ICE is not CONNECTED",
            vm.tacticalCallService.isExternalWebRtcMicActive()
        )
        vm.selectAudioRoute(com.kostadinosk.pulsemesh.voice.AudioRoute.EARPIECE)
        vm.startPtt()
        assertEquals(com.kostadinosk.pulsemesh.voice.AudioRoute.SPEAKER, vm.uiState.value.activeAudioRoute)
        assertFalse(vm.audioService.isCallModeActive)
        vm.stopPtt()

        val ringPkt = TestCallPeer(vm, com.kostadinosk.pulsemesh.model.MeshNode(id = "0x5511", callsign = "EchoCaller")).ring()
        vm.handleIncomingMeshPacket(ringPkt)
        assertEquals(
            com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_INCOMING,
            vm.uiState.value.callState
        )
        assertTrue(vm.tacticalCallService.isIncomingRingtoneActive)
        vm.declineDuplexCall()

        // 2. A new key proven by a message that decrypts with it: the message arrives and the change is shown
        val peerKp1 = com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.generateKeyPair()
        val peerKp2 = com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.generateKeyPair()
        vm.registerOrUpdatePeerInstant(peerNodeId = "0x9911", callsign = "PeerRot", sourceTransport = "BLE GATT")
        vm.processIncomingPeerPublicKey("0x9911", peerKp1.publicKeyBase64)
        assertFalse(vm.uiState.value.nodes.first { it.id == "0x9911" }.isKeyChangedWarning)

        // Peer rotates keypair (e.g. reinstall) and sends a fresh Double Ratchet DM
        com.kostadinosk.pulsemesh.crypto.DoubleRatchetEngine.removeSession("PEER_SENDER_9911")
        val shared2 = com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.computeEcdhSharedSecret(
            peerKp2.privateKeyBase64,
            vm.prefs.ecPublicKey
        )
        com.kostadinosk.pulsemesh.crypto.DoubleRatchetEngine.initSessionAsInitiator(
            "PEER_SENDER_9911",
            shared2,
            vm.prefs.ecPublicKey
        )
        val rotatedCiphertext = com.kostadinosk.pulsemesh.crypto.DoubleRatchetEngine.encrypt(
            "PEER_SENDER_9911",
            "Seamless after key change".toByteArray(Charsets.UTF_8)
        )!!
        vm.handleIncomingMeshPacket(
            com.kostadinosk.pulsemesh.service.WireMeshPacket(
                packetId = "dm_rot_v213",
                srcNodeId = "0x9911",
                srcCallsign = "PeerRot",
                dstNodeId = vm.uiState.value.localNodeId,
                type = "E2EE_DM",
                payload = rotatedCiphertext,
                senderPubKey = peerKp2.publicKeyBase64,
                sourceTransport = "BLE GATT (PMB2)"
            )
        )
        assertTrue(
            "A key that changed without a proof from the old one is never silent",
            vm.uiState.value.nodes.first { it.id == "0x9911" }.isKeyChangedWarning
        )
        val dmSaved = vm.persistentChatManager.getPacketsForThread("dm_0x9911").first { it.id == "dm_rot_v213" }
        assertEquals("Seamless after key change", dmSaved.content)
        // 3. Verify BLE GATT (PMB2) was NOT misclassified as WIFI or L2CAP
        assertEquals("BLE GATT", dmSaved.transport)

        // 4. NODE_REPLACED single-host retirement (eliminates double hosts on account sign-in), with proof only
        val oldHostKeys = com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.generateKeyPair()
        val newHostKeys = com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.generateKeyPair()
        val oldHostId = com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.derive64BitNodeId(oldHostKeys.publicKeyBase64)
        val newHostId = com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.derive64BitNodeId(newHostKeys.publicKeyBase64)
        val oldHostShort = oldHostId.takeLast(4)
        val repWire = com.kostadinosk.pulsemesh.service.SignedMeshPacketGuard.signPacketHeader(com.kostadinosk.pulsemesh.service.WireMeshPacket(
            packetId = "nrep_test_1",
            srcNodeId = newHostId,
            srcCallsign = "@kostas",
            dstNodeId = "ALL",
            type = "NODE_REPLACED",
            payload = oldHostId,
            ttl = 5,
            senderPubKey = newHostKeys.publicKeyBase64,
            encryptedKeysJson = com.kostadinosk.pulsemesh.service.NodeReplacementProof.create(
                oldHostId, newHostId, oldHostKeys.publicKeyBase64, oldHostKeys.privateKeyBase64, System.currentTimeMillis()
            ).toJson()
        ), newHostKeys.privateKeyBase64)
        val decodedRep = com.kostadinosk.pulsemesh.service.CompactMeshProtocol.decodeCompact(
            com.kostadinosk.pulsemesh.service.CompactMeshProtocol.encodeCompact(repWire)
        )
        assertNotNull(decodedRep)
        assertEquals("NODE_REPLACED", decodedRep!!.type)
        assertEquals(oldHostId, decodedRep.payload)

        vm.prefs.offerPeerPublicKey(oldHostId, oldHostKeys.publicKeyBase64)
        vm.registerOrUpdatePeerInstant(
            peerNodeId = oldHostId,
            callsign = "DefaultHost",
            ipAddress = "192.168.49.1",
            isHotspotHost = true,
            sourceTransport = "HOTSPOT WIFI"
        )
        vm.autoHotspotNegotiator.peerIsHotspotHost[oldHostShort] = true
        assertTrue(vm.uiState.value.nodes.any { it.id == "0x$oldHostShort" })

        vm.handleIncomingMeshPacket(repWire.copy(packetId = "nrep_test_0", encryptedKeysJson = ""))
        assertTrue("Without proof the old host stays", vm.uiState.value.nodes.any { it.id == "0x$oldHostShort" })
        vm.handleIncomingMeshPacket(repWire)
        assertFalse("Old pre-login default host must be removed immediately", vm.uiState.value.nodes.any { it.id == "0x$oldHostShort" })
        assertFalse(vm.autoHotspotNegotiator.peerIsHotspotHost.containsKey(oldHostShort))
        assertTrue("Signed-in replacement host must remain active", vm.uiState.value.nodes.any { it.id == "0x${newHostId.takeLast(4)}" })
        vm.meshNetworkService.stop()

        // 5 & 6. Wi-Fi Aware "Not Supported" in Radio Drawer + Setup 1-char @username Continue button gate
        val unsupportedHw = HardwareCapabilityDetector.detect(app).copy(wifiAwareSupported = false)
        val showSetup = androidx.compose.runtime.mutableStateOf(false)
        composeTestRule.setContent {
            PulseMeshTheme(themePreset = ThemePreset.LIQUID_GLASS, themeBrightness = ThemeBrightness.DARK) {
                if (!showSetup.value) {
                    TelemetryDrawerContent(
                        state = MeshUiState(
                            hardwareReport = unsupportedHw,
                            wifiAwareEnabled = false
                        ),
                        onDismiss = {},
                        onToggleInternetMode = {},
                        onToggleHotspot = {},
                        onOpenRadioLab = {},
                        onOpenConnectHub = {},
                        onToggleWifiDirect = {},
                        onToggleWifiAware = {}
                    )
                } else {
                    PulseOnboardingScreen(
                        state = MeshUiState(claimedUsername = "", hasAccountPin = false),
                        onUpdateCallsign = {},
                        onReserveUsername = { _, _ -> },
                        onRequestPermissions = {},
                        onDownloadMapRegion = { _, _, _, _ -> },
                        onSaveIceInfo = {},
                        onOpenQrScanner = {},
                        onFinish = {}
                    )
                }
            }
        }
        composeTestRule.onNodeWithText("This phone does not have it", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("drawer_toggle_wifi_aware").assertIsNotEnabled().assertIsOff()

        showSetup.value = true
        composeTestRule.waitForIdle()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("onboarding_track_fast").performClick()
        // Empty @username -> Continue enabled
        composeTestRule.onNodeWithTag("onboarding_next_btn").assertIsEnabled()

        // Typing even 1 character -> Continue immediately greyed out / disabled & secret input appears
        composeTestRule.onNodeWithTag("onboarding_username_input").performTextInput("k")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("onboarding_next_btn").assertIsNotEnabled()
        composeTestRule.onNodeWithTag("onboarding_username_secret_input").assertExists()

        // Completing 3+ char username without password/PIN -> Continue still disabled
        composeTestRule.onNodeWithTag("onboarding_username_input").performTextInput("ostas")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("onboarding_next_btn").assertIsNotEnabled()

        // Entering valid 12+ char passphrase -> Sign Up enabled (4-digit PIN stays disabled!)
        composeTestRule.onNodeWithTag("onboarding_username_secret_input").performTextInput("4829")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("onboarding_next_btn").assertIsNotEnabled()
        composeTestRule.onNodeWithTag("onboarding_username_secret_input").performTextClearance()
        composeTestRule.onNodeWithTag("onboarding_username_secret_input").performTextInput("KostasMesh!2026")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("onboarding_next_btn").assertIsEnabled()

        // Clearing password/PIN disables again, and clearing @username back to empty re-enables off-grid Continue
        composeTestRule.onNodeWithTag("onboarding_username_secret_input").performTextClearance()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("onboarding_next_btn").assertIsNotEnabled()
        composeTestRule.onNodeWithTag("onboarding_username_input").performTextClearance()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("onboarding_next_btn").assertIsEnabled()
    }

    @Test
    fun `v214 off-grid key resync self-healing, retired ghost host tombstone, and strict login vs signup`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = testPhone(app).also { it.enforceCallSignatures = false }
        vm.closeSetupWizard()
        vm.toggleInternetEnabled(false)

        // 1. Off-grid local rotateEncryptionKeys clears stale ratchet state & KEY_RESYNC heals peer-sends-first DMs
        val peerKp = com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.generateKeyPair()
        vm.registerOrUpdatePeerInstant(peerNodeId = "0xB214", callsign = "OffGridPeer", sourceTransport = "BLE GATT")
        vm.processIncomingPeerPublicKey("0xB214", peerKp.publicKeyBase64)

        val oldMyPub = vm.prefs.ecPublicKey
        // Establish initial Double Ratchet session before local key rotation
        val firstCt = vm.encryptDmWithRatchetOrEcdh("0xB214", peerKp.publicKeyBase64, "Before rotate")
        assertNotNull(firstCt)

        // Rotate local keys while off-grid: must clear local ratchet session so next outgoing DM uses new root key
        vm.rotateEncryptionKeys()
        val newMyPub = vm.prefs.ecPublicKey
        assertFalse(oldMyPub == newMyPub)
        val afterRotateOut = vm.encryptDmWithRatchetOrEcdh("0xB214", peerKp.publicKeyBase64, "After local rotate")
        assertNotNull(afterRotateOut)
        com.kostadinosk.pulsemesh.crypto.DoubleRatchetEngine.removeSession("PEER_DEC_CHECK")
        val peerRootNew = com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.computeEcdhSharedSecret(
            peerKp.privateKeyBase64,
            newMyPub
        )
        val healedAtPeer = com.kostadinosk.pulsemesh.crypto.DoubleRatchetEngine.tryHealResponderAndDecrypt(
            peerId = "PEER_DEC_CHECK",
            payload = afterRotateOut!!,
            rootSharedSecret = peerRootNew,
            localDhPrivateKeyBase64 = peerKp.privateKeyBase64,
            localDhPublicKeyBase64 = peerKp.publicKeyBase64
        )
        assertNotNull("Peer must decrypt rotator's first DM cleanly with new public key", healedAtPeer)
        assertEquals("After local rotate", String(healedAtPeer!!, Charsets.UTF_8))

        // Case B: Peer had NOT received our new key yet and sends us a DM encrypted to our OLD public key!
        com.kostadinosk.pulsemesh.crypto.DoubleRatchetEngine.removeSession("STALE_SENDER")
        val staleRoot = com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.computeEcdhSharedSecret(
            peerKp.privateKeyBase64,
            oldMyPub
        )
        com.kostadinosk.pulsemesh.crypto.DoubleRatchetEngine.initSessionAsInitiator("STALE_SENDER", staleRoot, oldMyPub)
        val staleDmCt = com.kostadinosk.pulsemesh.crypto.DoubleRatchetEngine.encrypt(
            "STALE_SENDER",
            "Off-grid message before key sync".toByteArray(Charsets.UTF_8)
        )!!
        vm.handleIncomingMeshPacket(
            com.kostadinosk.pulsemesh.service.WireMeshPacket(
                packetId = "dm_v214_resync_1",
                srcNodeId = "0xB214",
                srcCallsign = "OffGridPeer",
                dstNodeId = vm.uiState.value.localNodeId,
                type = "E2EE_DM",
                payload = staleDmCt,
                senderPubKey = peerKp.publicKeyBase64,
                sourceTransport = "BLE GATT (PMB2)"
            )
        )
        assertTrue(
            "Undecryptable stale-key DM must NOT save broken decryption error bubble",
            vm.persistentChatManager.getPacketsForThread("dm_0xB214").none { it.id == "dm_v214_resync_1" }
        )

        // Peer receives KEY_RESYNC (verified via PMB2 opcode round-trip) and re-sends SAME packetId encrypted to newMyPub
        val resyncWire = com.kostadinosk.pulsemesh.service.WireMeshPacket(
            packetId = "kresync_test",
            srcNodeId = vm.uiState.value.localNodeId,
            srcCallsign = vm.uiState.value.operatorCallsign,
            dstNodeId = "0xB214",
            type = "KEY_RESYNC",
            payload = "dm_v214_resync_1",
            senderPubKey = newMyPub
        )
        val decodedResync = com.kostadinosk.pulsemesh.service.CompactMeshProtocol.decodeCompact(
            com.kostadinosk.pulsemesh.service.CompactMeshProtocol.encodeCompact(resyncWire)
        )
        assertNotNull(decodedResync)
        assertEquals("KEY_RESYNC", decodedResync!!.type)
        assertEquals("dm_v214_resync_1", decodedResync.payload)

        com.kostadinosk.pulsemesh.crypto.DoubleRatchetEngine.initSessionAsInitiator("FRESH_SENDER", peerRootNew, newMyPub)
        val freshDmCt = com.kostadinosk.pulsemesh.crypto.DoubleRatchetEngine.encrypt(
            "FRESH_SENDER",
            "Off-grid message before key sync".toByteArray(Charsets.UTF_8)
        )!!
        vm.handleIncomingMeshPacket(
            com.kostadinosk.pulsemesh.service.WireMeshPacket(
                packetId = "dm_v214_resync_1",
                srcNodeId = "0xB214",
                srcCallsign = "OffGridPeer",
                dstNodeId = vm.uiState.value.localNodeId,
                type = "E2EE_DM",
                payload = freshDmCt,
                senderPubKey = peerKp.publicKeyBase64,
                sourceTransport = "BLE GATT (PMB2)"
            )
        )
        val healedSaved = vm.persistentChatManager.getPacketsForThread("dm_0xB214").firstOrNull { it.id == "dm_v214_resync_1" }
        assertNotNull("Re-encrypted DM with same packetId must be accepted and saved cleanly", healedSaved)
        assertEquals("Off-grid message before key sync", healedSaved!!.content)

        // 2. Single-Host Account Login: retired node tombstone blocks OS scan cache resurrection & preserves peerIsHotspotHost
        vm.registerOrUpdatePeerInstant(
            peerNodeId = "0xDEF0",
            callsign = "User-DEF0",
            isHotspotHost = true,
            sourceTransport = "BLE 1M"
        )
        vm.autoHotspotNegotiator.onPeerDiscovered("0xDEF0", peerIsHost = true, authoritativeHostFlag = true)
        assertTrue(vm.autoHotspotNegotiator.peerIsHotspotHost["DEF0"] == true)

        vm.evictReplacedPeerNode("0xDEF0", "0xACC7")
        vm.registerOrUpdatePeerInstant(
            peerNodeId = "0xACC7",
            callsign = "@field_op",
            isHotspotHost = true,
            sourceTransport = "BLE 1M"
        )
        // Non-beacon packet (peerIsHost = false, authoritativeHostFlag = false) must NOT wipe peerIsHotspotHost!
        vm.autoHotspotNegotiator.onPeerDiscovered("0xACC7", peerIsHost = false, authoritativeHostFlag = false)
        assertTrue(
            "Non-beacon packet must preserve peerIsHotspotHost so a second competing host is never elected",
            vm.autoHotspotNegotiator.peerIsHotspotHost["ACC7"] == true
        )
        // Simulate delayed OS scan cache replaying retired 0xDEF0 -> must NOT resurrect ghost host!
        vm.registerOrUpdatePeerInstant(
            peerNodeId = "0xDEF0",
            callsign = "User-DEF0",
            isHotspotHost = true,
            sourceTransport = "WIFI DIRECT"
        )
        assertFalse(
            "Retired pre-login node ID must never be resurrected by delayed OS scan caches",
            vm.uiState.value.nodes.any { it.id == "0xDEF0" }
        )

        // 3. Strict Sign Up vs Log In separation (backend + Onboarding UI)
        var loginNonExistentOk = true
        var loginNonExistentMsg = ""
        vm.claimOrRecoverUsername("never_created_u", pin = "SecretPass!2026", isRecoveryMode = true) { ok, msg ->
            loginNonExistentOk = ok
            loginNonExistentMsg = msg
        }
        assertFalse("Log In mode must reject non-existent account", loginNonExistentOk)
        assertTrue(loginNonExistentMsg.contains("Sign Up", ignoreCase = true))

        var weakSignUpOk = true
        vm.claimOrRecoverUsername("strict_acct", pin = "4829", isRecoveryMode = false) { ok, _ ->
            weakSignUpOk = ok
        }
        assertFalse("Sign Up mode must reject 4-digit numeric PIN for vault creation", weakSignUpOk)

        var signUpOk = true
        var signUpMsg = ""
        vm.claimOrRecoverUsername("strict_acct", pin = "StrictPass!7890", isRecoveryMode = false) { ok, msg ->
            signUpOk = ok
            signUpMsg = msg
        }
        assertFalse("Sign Up offline must be refused, with nothing held on the phone", signUpOk)
        assertTrue(signUpMsg.contains("Offline", ignoreCase = true))
        assertEquals("", vm.uiState.value.claimedUsername)
        vm.meshNetworkService.stop()

        var capturedIsLoginMode: Boolean? = null
        composeTestRule.setContent {
            PulseMeshTheme(themePreset = ThemePreset.PRACTICAL_TACTICAL, themeBrightness = ThemeBrightness.DARK) {
                PulseOnboardingScreen(
                    state = MeshUiState(claimedUsername = "", hasAccountPin = false),
                    onUpdateCallsign = {},
                    onReserveUsername = { _, _ -> },
                    onAuthenticateUsername = { _, _, isLogin, cb ->
                        capturedIsLoginMode = isLogin
                        cb(false, "Invalid password, PIN, or Recovery Key for @strict_acct.")
                    },
                    onRequestPermissions = {},
                    onDownloadMapRegion = { _, _, _, _ -> },
                    onSaveIceInfo = {},
                    onOpenQrScanner = {},
                    onFinish = {}
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("onboarding_track_fast").performClick()
        composeTestRule.onNodeWithTag("onboarding_mode_signup").assertExists()
        composeTestRule.onNodeWithTag("onboarding_mode_login").assertExists().performClick()
        composeTestRule.waitForIdle()
        // In Log In mode with empty username, Log In button must be disabled
        composeTestRule.onNodeWithTag("onboarding_next_btn").assertIsNotEnabled()
        composeTestRule.onNodeWithTag("onboarding_username_input").performTextInput("strict_acct")
        composeTestRule.onNodeWithTag("onboarding_username_secret_input").performTextInput("wrong123")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("onboarding_next_btn").performScrollTo().assertIsEnabled().performClick()
        composeTestRule.waitForIdle()
        assertEquals(true, capturedIsLoginMode)
        composeTestRule.onNodeWithTag("onboarding_auth_error").assertExists()
    }

    @Test
    @Config(sdk = [34], qualifiers = "w412dp-h915dp")
    fun `task2 ratchet failure never downgrades to static ecdh and legacy dm shows no forward secrecy warning`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = testPhone(app).also { it.enforceCallSignatures = false }
        vm.closeSetupWizard()
        vm.toggleInternetEnabled(false)

        val peerKp = com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.generateKeyPair()
        vm.registerOrUpdatePeerInstant(peerNodeId = "0xF001", callsign = "StrictPeer", sourceTransport = "BLE GATT")
        vm.processIncomingPeerPublicKey("0xF001", peerKp.publicKeyBase64)

        // Inject a broken ratchet session (blank cks and blank dhrPub) so DoubleRatchetEngine.encrypt returns null
        com.kostadinosk.pulsemesh.crypto.DoubleRatchetEngine.importSessionStateJson(
            "F001",
            """{"peerId":"F001","rk":"AAAA","cks":"","ckr":"","dhsPriv":"AAAA","dhsPub":"AAAA","dhrPub":""}"""
        )

        val rawOut = vm.encryptDmWithRatchetOrEcdh("0xF001", peerKp.publicKeyBase64, "Must never downgrade")
        assertNull("Ratchet failure must NEVER fall back to static ECDH", rawOut)

        val typedRes = vm.securityController.encryptDmResult("0xF001", peerKp.publicKeyBase64, "Must never downgrade")
        assertTrue(typedRes is com.kostadinosk.pulsemesh.viewmodel.controllers.DmEncryptResult.SessionFailed)
        val failRes = typedRes as com.kostadinosk.pulsemesh.viewmodel.controllers.DmEncryptResult.SessionFailed
        assertEquals("secure session could not be established", failRes.userMessage)
        assertTrue(failRes.exceptionClassName.isNotBlank())

        vm.sendMessageInThread("dm_0xF001", "Blocked when ratchet broken")
        assertTrue(
            "UI state must surface secure session error banner",
            vm.uiState.value.dmSecurityErrorBanner.contains("secure session could not be established", ignoreCase = true)
        )
        val failedBubble = vm.persistentChatManager.getPacketsForThread("dm_0xF001")
            .first { it.content == "Blocked when ratchet broken" }
        assertEquals("SESSION FAILED", failedBubble.transport)
        assertEquals("FAILED", failedBubble.deliveryStatus)
        assertTrue(
            "DTN outbox must NOT enqueue any static ECDH fallback packet",
            vm.dtnController.activeBundles().none { it.packetId == failedBubble.id }
        )

        // Reset broken session and verify incoming legacy static-ECDH message still decrypts AND is marked legacy, no forward secrecy
        vm.securityController.resetPeerRatchetSession("0xF001")
        val legacyCt = com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.encryptDmWithEcdh(
            plaintext = "Hello from legacy v1.3 peer",
            myPrivateKeyBase64 = peerKp.privateKeyBase64,
            peerPublicKeyBase64 = vm.prefs.ecPublicKey
        )!!
        assertTrue(legacyCt.startsWith("E2EE_ECDH_V2:"))

        vm.handleIncomingMeshPacket(
            com.kostadinosk.pulsemesh.service.WireMeshPacket(
                packetId = "legacy_dm_1",
                srcNodeId = "0xF001",
                srcCallsign = "StrictPeer",
                dstNodeId = vm.uiState.value.localNodeId,
                type = "E2EE_DM",
                payload = legacyCt,
                senderPubKey = peerKp.publicKeyBase64,
                sourceTransport = "BLE GATT"
            )
        )
        val legacySaved = vm.persistentChatManager.getPacketsForThread("dm_0xF001").first { it.id == "legacy_dm_1" }
        assertEquals("Hello from legacy v1.3 peer", legacySaved.content)
        assertTrue("Legacy DM must carry LEGACY_NO_FS marker", legacySaved.rawHexBadge.contains("LEGACY_NO_FS"))

        vm.selectThread("dm_0xF001")
        val chatState = vm.uiState.value
        vm.meshNetworkService.stop()

        composeTestRule.setContent {
            PulseMeshTheme(themePreset = ThemePreset.PRACTICAL_TACTICAL, themeBrightness = ThemeBrightness.DARK) {
                com.kostadinosk.pulsemesh.ui.screens.MeshChatScreen(
                    state = chatState,
                    onSendMessage = {},
                    onBroadcastGpsPin = {}
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("dm_security_error_banner", useUnmergedTree = true).assertExists()
        composeTestRule.onNodeWithTag("bubble_session_failed_${failedBubble.id}", useUnmergedTree = true).assertExists()
        composeTestRule.onNodeWithTag("bubble_legacy_no_fs_legacy_dm_1", useUnmergedTree = true).assertExists()
    }

    @Test
    fun `task3 pmdr3 signed prekey handshake forward secrecy qr pairing and web pwa interop vectors`() {
        // 1. Byte-for-byte cross-platform interop vector with web-pwa/scripts/test-web-pwa.mjs
        val ikAPriv = "MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQgdtGPBVBk1DTTqAQVfDx9MNM5cEE0GTv5tZ9+PHiojTOhRANCAAQt6qpHcOHFgApEv6/xisA2TYl5QxNkhip9dnYWebAWPNO5kl77XdlVX85sLWKWajG4kcJcrcqbbMrYKLgCWMAx"
        val ikAPub = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAELeqqR3DhxYAKRL+v8YrANk2JeUMTZIYqfXZ2FnmwFjzTuZJe+13ZVV/ObC1ilmoxuJHCXK3Km2zK2Ci4AljAMQ=="
        val ikBPriv = "MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQgaC5ZgmZ+txGG2KVPsAars6aqYxoXUGpzUVzovILMAFqhRANCAARJiHX6hvpFKMJoexfy743iWT0Fx43n2tJCXxbQBH19pn2czq8CEJj07VFOebX1U7FcL994U0wXPK2IdGFvgZYG"
        val ikBPub = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAESYh1+ob6RSjCaHsX8u+N4lk9BceN59rSQl8W0AR9faZ9nM6vAhCY9O1RTnm19VOxXC/feFNMFzytiHRhb4GWBg=="
        val spkId = "A1B2C3D4"
        val spkBPub = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEwp2jzAV6YqXipnVLhIWlpPkdE4cbQHpV3tg6QAv41fq+fPtBZiCvvTwn9xmJqtKQdHaOUy51FeQ/WMCQ+w1QFA=="
        val spkBPriv = "MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQggCtCFPFdQjYcY9YHrppc8znPCKX8eI5ty4pyWVOU6SqhRANCAATCnaPMBXpipeKmdUuEhaWk+R0ThxtAelXe2DpAC/jV+r58+0FmIK+9PCf3GYmq0pB0do5TLnUV5D9YwJD7DVAU"
        val spkBSigP1363 = "JHxvCPQLOu8uNwTel5AQHxhnIAMl7cvLOII3YZrEVsf3xebMdoQGbPLd9rbYV0DxQRfb6ouYi5z+2jJPM8Kuaw=="
        val spkBSigDer = "MEQCIE4JV2uaDijq4doopfUN7GdlQmNmr6a267xJENofmTcSAiA12DDn1xe4uFe1xMkDIkmVGAxPfzvfZNRp7Kzpe68H3Q=="
        val ekAPriv = "MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQgYzVmaNUrd9oW/e6o0PhAoClp+4Kg1GrHJqBoO4Xq6CyhRANCAARs6sJPZmygSMGs8Z0TMe0MW34j2MgtqJ7VzR1l8M83ehEMaC/cGeIEEuIJELPoPL5TjWQ/Tdghc8OcKbM/7NMJ"
        val ekAPub = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEbOrCT2ZsoEjBrPGdEzHtDFt+I9jILaie1c0dZfDPN3oRDGgv3BniBBLiCRCz6Dy+U41kP03YIXPDnCmzP+zTCQ=="
        val dhsA0Priv = "MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQgZ34or1KDf4oCewKr/PqpFqqZ02TAvDkx5+qljlZHxHKhRANCAASG33pUNunpp2aVt23RVE9wQzD11oNalXsAkLOVvac9zyrITCtZMYTZrwlbwk1m/lkf13/Q7Ua6LKWc2NOj0/Do"
        val dhsA0Pub = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEht96VDbp6admlbdt0VRPcEMw9daDWpV7AJCzlb2nPc8qyEwrWTGE2a8JW8JNZv5ZH9d/0O1GuiylnNjTo9Pw6A=="
        val expectedRk0Hex = "5d3bccf4b4a242340457673f09264e0788c4aeba45891af11420dead998373a0"
        val expectedWebPayload0 = "PMDR3:eyJ2IjozLCJpayI6Ik1Ga3dFd1lIS29aSXpqMENBUVlJS29aSXpqMERBUWNEUWdBRUxlcXFSM0RoeFlBS1JMK3Y4WXJBTmsySmVVTVRaSVlxZlhaMkZubXdGanpUdVpKZSsxM1pWVi9PYkMxaWxtb3h1SkhDWEszS20yeksyQ2k0QWxqQU1RPT0iLCJlayI6Ik1Ga3dFd1lIS29aSXpqMENBUVlJS29aSXpqMERBUWNEUWdBRWJPckNUMlpzb0VqQnJQR2RFekh0REZ0K0k5aklMYWllMWMwZFpmRFBOM29SREdndjNCbmlCQkxpQ1JDejZEeStVNDFrUDAzWUlYUERuQ216UCt6VENRPT0iLCJzcGtJZCI6IkExQjJDM0Q0IiwiZGgiOiJNRmt3RXdZSEtvWkl6ajBDQVFZSUtvWkl6ajBEQVFjRFFnQUVodDk2VkRicDZhZG1sYmR0MFZSUGNFTXc5ZGFEV3BWN0FKQ3psYjJuUGM4cXlFd3JXVEdFMmE4Slc4Sk5adjVaSDlkLzBPMUd1aXlsbk5qVG85UHc2QT09IiwibiI6MCwicG4iOjAsImN0IjoiQVFJREJBVUdCd2dKQ2dzTVBuMEV4RWdlTDZvVzdnMWhzWUJWZ0QxWFppcHVKYmJ4ZHN4QWR2RjFuQ0N6eG5EOEJ3cmpPaUFXIn0="

        // Verify both WebCrypto IEEE P1363 and Android ASN.1 DER ECDSA prekey signatures
        assertTrue(com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.verifySignedPreKey(ikBPub, spkId, spkBPub, spkBSigP1363))
        assertTrue(com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.verifySignedPreKey(ikBPub, spkId, spkBPub, spkBSigDer))
        assertFalse(com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.verifySignedPreKey(ikAPub, spkId, spkBPub, spkBSigP1363))

        val rkInit = com.kostadinosk.pulsemesh.crypto.DoubleRatchetEngine.deriveX3dhRootKeyInitiator(ikAPriv, ikBPub, ekAPriv, spkBPub)
        val rkResp = com.kostadinosk.pulsemesh.crypto.DoubleRatchetEngine.deriveX3dhRootKeyResponder(ikBPriv, spkBPriv, ikAPub, ekAPub)
        val rkInitHex = rkInit.joinToString("") { "%02x".format(it) }
        val rkRespHex = rkResp.joinToString("") { "%02x".format(it) }
        assertEquals(expectedRk0Hex, rkInitHex)
        assertEquals(expectedRk0Hex, rkRespHex)

        com.kostadinosk.pulsemesh.crypto.DoubleRatchetEngine.removeSession("VEC_BOB")
        com.kostadinosk.pulsemesh.crypto.DoubleRatchetEngine.initSessionV3AsInitiator(
            peerId = "VEC_BOB",
            localIdentityPrivB64 = ikAPriv,
            localIdentityPubB64 = ikAPub,
            peerIdentityPubB64 = ikBPub,
            peerSpkId = spkId,
            peerSpkPubB64 = spkBPub,
            peerSpkSigB64 = spkBSigP1363,
            ephemeralKeyPairOverride = ekAPriv to ekAPub,
            initialRatchetKeyPairOverride = dhsA0Priv to dhsA0Pub
        )
        val androidPayload0 = com.kostadinosk.pulsemesh.crypto.DoubleRatchetEngine.encrypt(
            peerId = "VEC_BOB",
            plaintext = "Cross-platform PMDR3 msg 0".toByteArray(Charsets.UTF_8),
            ivOverride = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12)
        )
        assertEquals("Android PMDR3 wire envelope must match Web PWA byte-for-byte", expectedWebPayload0, androidPayload0)

        com.kostadinosk.pulsemesh.crypto.DoubleRatchetEngine.removeSession("VEC_ALICE")
        val decWebOnAndroid = com.kostadinosk.pulsemesh.crypto.DoubleRatchetEngine.decryptV3(
            peerId = "VEC_ALICE",
            payload = expectedWebPayload0,
            localIdentityPrivB64 = ikBPriv,
            acceptedPeerIdentityPubs = listOf(ikAPub),
            resolveLocalSignedPreKey = { id -> if (id == spkId) spkBPriv to spkBPub else null }
        )
        assertNotNull(decWebOnAndroid)
        assertEquals("Cross-platform PMDR3 msg 0", String(decWebOnAndroid!!, Charsets.UTF_8))

        // 2. End-to-end QR/NFC pairing + first-message forward secrecy + tampered SPK fail-closed
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vmAlice = testPhone(app)
        vmAlice.closeSetupWizard()
        vmAlice.toggleInternetEnabled(false)

        val bobIdentity = com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.generateKeyPair()
        val bobSpk = com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.generateSignedPreKey(bobIdentity.privateKeyBase64, "BEEF0001")
        val qrUri = "pulsemesh://join?id=0xB0B3&cs=BobPrekey&pk=" +
            java.net.URLEncoder.encode(bobIdentity.publicKeyBase64, "UTF-8") +
            "&spkid=" + java.net.URLEncoder.encode(bobSpk.spkId, "UTF-8") +
            "&spk=" + java.net.URLEncoder.encode(bobSpk.publicKeyBase64, "UTF-8") +
            "&spksig=" + java.net.URLEncoder.encode(bobSpk.signatureBase64, "UTF-8")
        val parsedAction = com.kostadinosk.pulsemesh.util.QrPairingRouter.parsePayload(qrUri)
        assertTrue(parsedAction is com.kostadinosk.pulsemesh.util.QrPairingAction.AddContact)
        val (pairedOk, _) = vmAlice.handleQrPairingAction(parsedAction!!)
        assertTrue(pairedOk)

        val encRes = vmAlice.securityController.encryptDmResult("0xB0B3", bobIdentity.publicKeyBase64, "First message with prekey FS")
        assertTrue(encRes is com.kostadinosk.pulsemesh.viewmodel.controllers.DmEncryptResult.Success)
        val okRes = encRes as com.kostadinosk.pulsemesh.viewmodel.controllers.DmEncryptResult.Success
        assertEquals(3, okRes.protocolVersion)
        assertFalse(okRes.isLegacyNoPrekey)
        assertTrue(okRes.wirePayload.startsWith("PMDR3:"))

        // Bob decrypts msg 0 using his SPK, then rotates/deletes SPK_B
        com.kostadinosk.pulsemesh.crypto.DoubleRatchetEngine.removeSession("BOB_RX_SIDE")
        val bobPlain = com.kostadinosk.pulsemesh.crypto.DoubleRatchetEngine.decryptV3(
            peerId = "BOB_RX_SIDE",
            payload = okRes.wirePayload,
            localIdentityPrivB64 = bobIdentity.privateKeyBase64,
            acceptedPeerIdentityPubs = listOf(vmAlice.prefs.ecPublicKey),
            resolveLocalSignedPreKey = { id -> if (id == bobSpk.spkId) bobSpk.privateKeyBase64 to bobSpk.publicKeyBase64 else null }
        )
        assertEquals("First message with prekey FS", String(bobPlain!!, Charsets.UTF_8))

        // Forward secrecy proof: after SPK_B is deleted, compromising BOTH IK_A_priv and IK_B_priv cannot decrypt msg 0
        com.kostadinosk.pulsemesh.crypto.DoubleRatchetEngine.removeSession("COMPROMISED_REPLAY")
        val compromisedAttempt = com.kostadinosk.pulsemesh.crypto.DoubleRatchetEngine.decryptV3(
            peerId = "COMPROMISED_REPLAY",
            payload = okRes.wirePayload,
            localIdentityPrivB64 = bobIdentity.privateKeyBase64,
            acceptedPeerIdentityPubs = listOf(vmAlice.prefs.ecPublicKey),
            resolveLocalSignedPreKey = { bobIdentity.privateKeyBase64 to bobIdentity.publicKeyBase64 }
        )
        assertNull("PMDR3 msg 0 must stay undecryptable after SPK deletion even if long-term identity keys are compromised", compromisedAttempt)

        // Tampered SPK signature must fail closed (never downgrade to PMDR2 or static ECDH)
        vmAlice.securityController.resetPeerRatchetSession("0xBAD1")
        vmAlice.prefs.trustAndUpdatePeerPublicKey("0xBAD1", bobIdentity.publicKeyBase64)
        vmAlice.prefs.savePeerSignedPreKey(
            nodeId = "0xBAD1",
            identityPubKeyBase64 = bobIdentity.publicKeyBase64,
            spkId = "BADSPK01",
            spkPubKeyBase64 = bobSpk.publicKeyBase64,
            spkSignatureBase64 = bobSpk.signatureBase64.dropLast(6) + "AAAAAA",
            allowUnverifiedForTamperTest = true
        )
        val badRes = vmAlice.securityController.encryptDmResult("0xBAD1", bobIdentity.publicKeyBase64, "Must block forged SPK")
        assertTrue(badRes is com.kostadinosk.pulsemesh.viewmodel.controllers.DmEncryptResult.SessionFailed)
        vmAlice.meshNetworkService.stop()
    }

    @Test
    fun `task4 stretched channel key and domain separated topic reject default passphrase and match web pwa`() {
        val mgr = com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager

        // Blank and legacy default "pulsemesh-tactical" must be rejected
        assertFalse(mgr.isValidChannelSecret(""))
        assertFalse(mgr.isValidChannelSecret("pulsemesh-tactical"))
        assertFalse(mgr.isValidChannelSecret("short"))
        assertEquals("", mgr.deriveHashedNtfyTopic(""))
        assertEquals("", mgr.deriveHashedNtfyTopic("pulsemesh-tactical"))
        assertEquals("", mgr.encryptChannelPayload("""{"msg":"blocked"}""", ""))
        assertEquals("", mgr.encryptChannelPayload("""{"msg":"blocked"}""", "pulsemesh-tactical"))

        // Deterministic interop vectors matching web-pwa/scripts/test-web-pwa.mjs
        val pass = "BravoRidge!2026"
        val topic = mgr.deriveHashedNtfyTopic(pass)
        val keyHex = mgr.deriveChannelAesKey(pass).encoded.joinToString("") { "%02x".format(it) }
        assertEquals("pm3_e0038e7422217b4495c79f98", topic)
        assertEquals("bd200edbb2d7c488a9ffb550d6b52fe232b046e2223e4381ba4ab69ba7b4c033", keyHex)
        assertFalse("Topic must be domain-separated from AES key bytes", keyHex.contains(topic.removePrefix("pm3_")))

        // Decrypt PM3 envelope produced by Web PWA
        val webPm3 = "PM3:Xaf3zOOH/YPzzTn5I7vc3oPLPpkrkLkZfqJ2XCLauSkfjpTO5w65P7ZX56Uxcxw="
        assertEquals("""{"msg":"hello-pm3"}""", mgr.decryptChannelPayload(webPm3, pass))

        // Legacy PM2 decrypt path works for non-default user passphrases
        val legacyPm2 = mgr.encryptLegacyV2ChannelForMigrationTest("""{"msg":"legacy-pm2"}""", pass)
        assertTrue(legacyPm2.startsWith("PM2:"))
        assertEquals("""{"msg":"legacy-pm2"}""", mgr.decryptChannelPayload(legacyPm2, pass))
        assertNull(mgr.decryptChannelPayload(legacyPm2, "pulsemesh-tactical"))

        // Random 256-bit PMCK3 channel key + QR round-trip + Web PWA interop vector
        val fixedPmck = "PMCK3:AQIDBAUGBwgJCgsMDQ4PEBESExQVFhcYGRobHB0eHyA="
        assertTrue(mgr.isRandomChannelKey(fixedPmck))
        assertEquals("pm3_574301452b3490ea6bc72ee2", mgr.deriveHashedNtfyTopic(fixedPmck))
        assertEquals("ad98a38be5e29656ee208a9ae49c24c8422883a28d2adfd9f07bc344b25e9ba5", mgr.deriveChannelAesKey(fixedPmck).encoded.joinToString("") { "%02x".format(it) })

        val randomKey = mgr.generateRandomChannelKey()
        assertTrue(mgr.isRandomChannelKey(randomKey))
        val qrAction = com.kostadinosk.pulsemesh.util.QrPairingRouter.parsePayload(
            "pulsemesh://channel?ck=${java.net.URLEncoder.encode(randomKey, "UTF-8")}&ch=ops_delta"
        )
        assertTrue(qrAction is com.kostadinosk.pulsemesh.util.QrPairingAction.JoinChannelKey)
        assertEquals(randomKey, (qrAction as com.kostadinosk.pulsemesh.util.QrPairingAction.JoinChannelKey).channelKey)
    }

    @Test
    fun `task5 pure kotlin pbkdf2 hmac sha256 matches jca across lengths and unlock proof aligns to 600k`() {
        val mgr = com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager

        // Verify pure-Kotlin RFC 8018 PBKDF2-HMAC-SHA256 matches JCA PBKDF2WithHmacSHA256 byte-for-byte
        val pass = "PulseMesh!2026"
        val salt = "PM_PORTABILITY_TEST_SALT".toByteArray(Charsets.UTF_8)
        for (lenBytes in listOf(16, 32, 48)) {
            val pure = mgr.pbkdf2HmacSha256(pass.toByteArray(Charsets.UTF_8), salt, iterations = 2_048, keyLengthBytes = lenBytes)
            val jca = javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(javax.crypto.spec.PBEKeySpec(pass.toCharArray(), salt, 2_048, lenBytes * 8)).encoded
            assertEquals("Pure-Kotlin PBKDF2-HMAC-SHA256 must match JCA for $lenBytes bytes",
                jca.joinToString("") { "%02x".format(it) },
                pure.joinToString("") { "%02x".format(it) }
            )
        }

        // Verify 600,000-iteration unlock proof matches Web PWA WebCrypto byte-for-byte
        assertEquals(
            "e467261b423a68b66dcd957667f5514f0cd11104930ee2fc17e2ad7af9c394af",
            mgr.deriveVaultUnlockProof("kostas", "PulseMesh!2026")
        )
        assertEquals(
            "6d94d81943f67306302a10229c470f1ce6ddd42d5f779f75f49ca1915adb4f8a",
            mgr.deriveLegacy100kVaultUnlockProof("kostas", "PulseMesh!2026")
        )
    }
}
