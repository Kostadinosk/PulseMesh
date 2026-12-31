// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens.settings

import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.filled.Replay
import com.kostadinosk.pulsemesh.ui.components.PanelGap
import com.kostadinosk.pulsemesh.ui.components.PanelMargin
import com.kostadinosk.pulsemesh.ui.theme.chatLook
import com.kostadinosk.pulsemesh.ui.theme.DepthButton as Button
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.crypto.AppLockTimeout
import com.kostadinosk.pulsemesh.model.BatteryPowerProfile
import com.kostadinosk.pulsemesh.model.LocationShareMode
import com.kostadinosk.pulsemesh.service.LoraProtocol
import com.kostadinosk.pulsemesh.ui.theme.LocalPulseTokens
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.util.AppStrings
import com.kostadinosk.pulsemesh.util.ThemeBrightness
import com.kostadinosk.pulsemesh.util.ThemePreset
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState

/**
 * Clean, remnant-free v2.0.1 Profile & @username Settings Sub-Screen.
 */
@Composable
fun ProfileSettingsScreen(
    state: MeshUiState,
    onUpdateCallsign: (String) -> Unit,
    onRegenerateNodeId: () -> Unit,
    onClaimOrRecoverUsername: (username: String, pin: String, recoveryKey: String, isRecovery: Boolean, onResult: (Boolean, String) -> Unit) -> Unit,
    onOpenConnectHub: () -> Unit,
    onOpenOnboarding: () -> Unit,
    onResetPassphrase: com.kostadinosk.pulsemesh.ui.components.ResetPassphrase = { _, _, _, _ -> },
    modifier: Modifier = Modifier
) {
    val look = chatLook()
    val lang = state.appLanguage

    var callsignDraft by remember(state.operatorCallsign) { mutableStateOf(state.operatorCallsign) }
    var usernameDraft by remember(state.claimedUsername) { mutableStateOf(state.claimedUsername) }
    var pinDraft by remember { mutableStateOf("") }
    var isRecoverMode by remember { mutableStateOf(false) }
    var statusFeedback by remember { mutableStateOf(state.usernameAuthStatus) }
    var isForgotOpen by remember { mutableStateOf(false) }

    SettingsPage("profile_settings_screen", modifier) {
        SettingsGroup(
            title = AppStrings.tr(lang, "Name", "Όνομα"),
            note = AppStrings.tr(lang, "64-bit Node ID: ${state.localNodeId}", "Node ID 64-bit: ${state.localNodeId}")
        ) {
            SettingsBlock {
                OutlinedTextField(
                    value = callsignDraft,
                    onValueChange = { callsignDraft = it.take(24) },
                    label = { Text(AppStrings.tr(lang, "Callsign or display name", "Callsign ή όνομα")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            SettingsAction(AppStrings.tr(lang, "Save name", "Αποθήκευση ονόματος"), { if (callsignDraft.isNotBlank()) onUpdateCallsign(callsignDraft.trim()) })
            SettingsAction(AppStrings.tr(lang, "New ID", "Νέο ID"), onRegenerateNodeId, icon = Icons.Default.Refresh)
        }

        SettingsGroup(
            title = AppStrings.tr(lang, "@username (optional, recommended)", "@username (προαιρετικό, προτείνεται)"),
            note = if (state.claimedUsername.isNotBlank()) {
                AppStrings.tr(lang, "Active handle: @${state.claimedUsername}", "Ενεργό όνομα: @${state.claimedUsername}")
            } else {
                AppStrings.tr(lang, "Reserve a permanent @username for cross-device recovery and Internet Hybrid Relay.", "Κρατήστε ένα μόνιμο @username για ανάκτηση και υβριδικό δίκτυο.")
            }
        ) {
            listOf(false to AppStrings.tr(lang, "Sign Up", "Εγγραφή"), true to AppStrings.tr(lang, "Log In", "Σύνδεση")).forEach { (rec, label) ->
                SettingsChoiceRow(
                    title = label,
                    selected = isRecoverMode == rec,
                    onSelect = { isRecoverMode = rec; statusFeedback = "" },
                    modifier = Modifier.testTag(if (rec) "account_mode_login" else "account_mode_signup")
                )
            }
            SettingsBlock {
                OutlinedTextField(
                    value = usernameDraft,
                    onValueChange = {
                        usernameDraft = it.filter { ch -> ch.isLetterOrDigit() || ch == '_' || ch == '-' }.take(24)
                        statusFeedback = ""
                    },
                    label = { Text(AppStrings.tr(lang, "@username", "@username")) },
                    prefix = { Text("@") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = pinDraft,
                    onValueChange = {
                        pinDraft = it.take(128)
                        statusFeedback = ""
                    },
                    label = { Text(if (isRecoverMode) AppStrings.tr(lang, "Passphrase, Legacy Secret, or PMRK-... Key", "Φράση πρόσβασης, παλιό μυστικό ή κλειδί PMRK-...") else AppStrings.tr(lang, "Strong Passphrase (12+ chars, non-numeric)", "Ισχυρή φράση πρόσβασης (12+ χαρακτήρες, όχι μόνο αριθμοί)")) },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("profile_username_secret_input")
                )
                Text(
                    text = AppStrings.tr(
                        lang,
                        "Vault keys require a 12+ character passphrase (short numeric PINs are used only for local App Lock).",
                        "Τα κλειδιά vault απαιτούν κωδικό 12+ χαρακτήρων (τα σύντομα PIN ισχύουν μόνο για τοπικό κλείδωμα)."
                    ),
                    color = look.muted,
                    fontSize = 13.sp
                )
                if (statusFeedback.isNotBlank()) {
                    Text(statusFeedback, color = look.accent, fontSize = 13.sp)
                }
                val secretReady = if (isRecoverMode) {
                    pinDraft.startsWith("PMRK-", ignoreCase = true) ||
                        com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.isValidLegacyAccountSecret(pinDraft)
                } else {
                    com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.isValidVaultPassphrase(pinDraft)
                }
                Button(
                    onClick = {
                        val isKey = isRecoverMode && pinDraft.startsWith("PMRK-", ignoreCase = true)
                        onClaimOrRecoverUsername(
                            usernameDraft.trim(),
                            if (isKey) "" else pinDraft.trim(),
                            if (isKey) pinDraft.trim() else "",
                            isRecoverMode
                        ) { _, msg -> statusFeedback = msg }
                    },
                    enabled = usernameDraft.length >= 3 && secretReady && !state.isReservingUsername,
                    shape = look.shape,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) {
                    Text(
                        if (isRecoverMode) AppStrings.tr(lang, "Log In", "Σύνδεση")
                        else AppStrings.tr(lang, "Sign Up", "Εγγραφή"),
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        SettingsGroup(title = AppStrings.tr(lang, "Passphrase", "Φράση πρόσβασης")) {
            com.kostadinosk.pulsemesh.ui.screens.ChangePasswordRow(lang, state.claimedUsername.isNotBlank())
            SettingsAction(AppStrings.tr(lang, "Forgot passphrase", "Ξέχασα τη φράση"), { isForgotOpen = true }, Modifier.testTag("settings_forgot_passphrase"))
        }
        if (isForgotOpen) com.kostadinosk.pulsemesh.ui.components.ForgotPassphraseSheet(
            lang, state.claimedUsername, isLoggedIn = state.claimedUsername.isNotBlank(), onResetPassphrase, { isForgotOpen = false }
        )

        SettingsGroup(lineStart = 52.dp) {
            SettingsAction(AppStrings.tr(lang, "My QR and NFC", "Το QR και NFC μου"), onOpenConnectHub, icon = Icons.Default.QrCode2)
            SettingsAction(AppStrings.tr(lang, "Run setup guide", "Εκτέλεση οδηγού ρύθμισης"), onOpenOnboarding, icon = Icons.Default.Replay)
        }
    }
}

/**
 * Clean, remnant-free v2.0.1 Radios & Power Profiles Settings Sub-Screen.
 */
@Composable
fun RadiosSettingsScreen(
    state: MeshUiState,
    onSetBatteryPowerProfile: (BatteryPowerProfile) -> Unit,
    onToggleInternetMode: () -> Unit,
    onToggleWebPortal: () -> Unit,
    onToggleWifiDirect: () -> Unit = {},
    onToggleBleCodedPhy: () -> Unit,
    onToggleWifiAware: () -> Unit,
    onToggleBackgroundRelay: () -> Unit,
    onUpdateChannelAndPassphrase: (channel: String, passphrase: String) -> Unit,
    onToggleLoraBridge: () -> Unit,
    onSelectLoraProtocol: (LoraProtocol) -> Unit,
    onScanLoraDevices: () -> Unit,
    onToggleAcousticModem: () -> Unit = {},
    onToggleCotBridge: (Boolean) -> Unit,
    onOpenConnectHub: () -> Unit = {},
    onServersAction: (com.kostadinosk.pulsemesh.viewmodel.ServersAction) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val look = chatLook()
    val lang = state.appLanguage
    val context = LocalContext.current

    var copiedHostNotice by remember { mutableStateOf("") }

    fun copyHostUrl(url: String) {
        if (url.isBlank()) return
        runCatching {
            val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
            cm?.setPrimaryClip(android.content.ClipData.newPlainText(AppStrings.tr(lang, "PulseMesh Host Link", "Σύνδεσμος host PulseMesh"), url))
            copiedHostNotice = AppStrings.tr(lang, "Copied: $url", "Αντιγράφηκε: $url")
        }
    }

    var showAdvancedRadios by remember { mutableStateOf(false) }
    SettingsPage("radios_settings_screen", modifier) {
        val portal = state.webPortalStatus
        // Hotspot link: HTTP and HTTPS addresses, copy and QR share
        SettingsGroup(title = AppStrings.tr(lang, "Hotspot link", "Σύνδεσμος Hotspot"), modifier = Modifier.testTag("settings_hotspot_host_card")) {
            SettingsSwitchRow(
                title = AppStrings.tr(lang, "Hotspot Link Host", "Σύνδεσμος Hotspot (Host)"),
                subtitle = if (portal.isRunning) {
                    AppStrings.tr(lang, "Hosting Web PWA and APK, ${portal.activeClientCount} clients", "Ενεργός Host, συσκευές: ${portal.activeClientCount}")
                } else {
                    AppStrings.tr(lang, "Turn on to share a local browser link over Hotspot or Wi-Fi", "Ενεργοποιήστε για τοπικό σύνδεσμο browser μέσω Hotspot ή Wi-Fi")
                },
                checked = portal.isRunning,
                onToggle = onToggleWebPortal,
                modifier = Modifier.testTag("settings_hotspot_host_switch")
            )
            if (portal.isRunning) {
                val primaryUrl = portal.portalUrl.ifBlank { "http://${portal.hostIp.ifBlank { "192.168.43.1" }}:${portal.port}" }
                SettingsBlock {
                    Text(AppStrings.tr(lang, "Local Host Link (HTTP)", "Τοπικός Σύνδεσμος (HTTP)"), color = look.muted, fontSize = 13.sp)
                    Text(primaryUrl, color = look.ink, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.testTag("settings_hotspot_host_url"))
                }
                SettingsAction(
                    AppStrings.tr(lang, "Copy Host Link", "Αντιγραφή συνδέσμου"), { copyHostUrl(primaryUrl) },
                    icon = Icons.Default.ContentCopy, modifier = Modifier.testTag("settings_hotspot_copy_btn")
                )
                if (portal.httpsPortalUrl.isNotBlank()) {
                    SettingsRow(
                        title = AppStrings.tr(lang, "iPhone HTTPS Link (Mic & PWA)", "Σύνδεσμος HTTPS (iPhone)"),
                        subtitle = portal.httpsPortalUrl,
                        value = AppStrings.tr(lang, "Copy", "Αντιγραφή"),
                        valueColor = look.accent,
                        onClick = { copyHostUrl(portal.httpsPortalUrl) }
                    )
                }
                if (portal.labeledReachableUrls.size > 1) {
                    portal.labeledReachableUrls.drop(1).take(3).forEach { (altUrl, iface) ->
                        SettingsRow(title = altUrl, subtitle = iface, onClick = { copyHostUrl(altUrl) })
                    }
                }
                if (copiedHostNotice.isNotBlank()) {
                    SettingsBlock { Text(copiedHostNotice, color = look.accent, fontSize = 13.sp) }
                }
                SettingsAction(
                    AppStrings.tr(lang, "Open QR Code & iPhone Share Guide", "Άνοιγμα QR & Οδηγού iPhone"), onOpenConnectHub,
                    icon = Icons.Default.QrCode2
                )
            }
        }

        SettingsGroup(
            title = AppStrings.tr(lang, "Battery", "Μπαταρία"),
            note = AppStrings.option(lang, state.batteryPowerProfile.description)
        ) {
            BatteryPowerProfile.entries.forEach { profile ->
                SettingsChoiceRow(
                    title = AppStrings.option(lang, profile.label),
                    selected = state.batteryPowerProfile == profile,
                    onSelect = { onSetBatteryPowerProfile(profile) }
                )
            }
        }

        // Everyday links first; the rest sits under "Advanced radios"
        SettingsGroup(title = AppStrings.tr(lang, "Connections", "Συνδέσεις")) {
            val wifiDirectActive = state.isWifiDirectOn
            SettingsToggleRow(AppStrings.tr(lang, "Wi-Fi Direct / P2P Group", "Wi-Fi Direct / ομάδα P2P"), if (wifiDirectActive) AppStrings.status(lang, state.hotspotButtonText.removePrefix("HOTSPOT: ")) else AppStrings.tr(lang, "High-speed local Wi-Fi Direct group", "Τοπική ομάδα Wi-Fi Direct υψηλής ταχύτητας"), wifiDirectActive, onToggleWifiDirect)
            SettingsToggleRow(AppStrings.tr(lang, "Background Mesh Relay Service", "Υπηρεσία αναμετάδοσης mesh στο παρασκήνιο"), AppStrings.tr(lang, "Keep store-and-forward DTN relay alive", "Διατηρεί ενεργή την αναμετάδοση DTN"), state.isBackgroundRelayServiceEnabled, onToggleBackgroundRelay)
            AdvancedRadiosHeader(lang = lang, expanded = showAdvancedRadios, onToggle = { showAdvancedRadios = !showAdvancedRadios })
        }

        if (showAdvancedRadios) {
            SettingsGroup(title = AppStrings.tr(lang, "Advanced radios", "Προηγμένα ραδιόφωνα")) {
                SettingsToggleRow(AppStrings.tr(lang, "Hybrid Internet Relay (Cloudflare)", "Υβριδικός αναμεταδότης Internet (Cloudflare)"), if (state.hybridAutoOffGrid) AppStrings.tr(lang, "No internet: running off-grid, Hybrid resumes when it returns", "Χωρίς Internet: λειτουργία εκτός δικτύου, το υβριδικό συνεχίζει όταν επιστρέψει") else if (state.servers.isPulseMeshServerOff) AppStrings.tr(lang, "PulseMesh server: not used, as chosen below", "Διακομιστής PulseMesh: δεν χρησιμοποιείται, όπως επιλέξατε παρακάτω") else if (state.isInternetEnabled && state.usernameRelayUrl.isBlank()) AppStrings.tr(lang, "Internet relay: not configured (tap setup below)", "Αναμεταδότης Internet: μη ρυθμισμένος (πατήστε ρύθμιση παρακάτω)") else state.usernameRelayUrl.ifBlank { AppStrings.tr(lang, "Extends local mesh globally when configured", "Επεκτείνει το τοπικό mesh παγκοσμίως όταν ρυθμιστεί") }, state.isInternetEnabled || state.hybridAutoOffGrid, onToggleInternetMode)
                if (state.isInternetEnabled && state.usernameRelayUrl.isBlank() && !state.servers.isPulseMeshServerOff) {
                    val relayPrefs = remember(context) { com.kostadinosk.pulsemesh.util.DevicePreferences(context) }
                    var quickRelaySaved by remember { mutableStateOf("") }
                    SettingsBlock {
                        Text(
                            text = AppStrings.tr(lang, "Internet relay: not configured", "Αναμεταδότης Internet: μη ρυθμισμένος"),
                            color = look.ink,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                            Text(
                                text = AppStrings.tr(lang, "The relay is off. PulseMesh still works over Bluetooth and Wi-Fi. Turn it on to reach people over the internet; messages stay end-to-end encrypted.", "Ο αναμεταδότης είναι κλειστός. Το PulseMesh εξακολουθεί να λειτουργεί με Bluetooth και Wi-Fi. Ενεργοποιήστε τον για να φτάνετε σε ανθρώπους μέσω Internet· τα μηνύματα μένουν κρυπτογραφημένα από άκρο σε άκρο."),
                                color = look.muted,
                                fontSize = 13.sp
                            )
                            Button(
                                onClick = {
                                    relayPrefs.usernameRelayUrl = com.kostadinosk.pulsemesh.util.DevicePreferences.LEGACY_CLOUDFLARE_RELAY_URL
                                    quickRelaySaved = AppStrings.tr(lang, "Relay turned on", "Ο αναμεταδότης ενεργοποιήθηκε")
                                },
                                shape = look.shape,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(AppStrings.tr(lang, "Turn on the PulseMesh relay", "Ενεργοποίηση αναμεταδότη PulseMesh"), fontSize = 13.sp)
                            }
                            if (quickRelaySaved.isNotBlank()) {
                                Text(quickRelaySaved, color = look.accent, fontSize = 13.sp)
                            }
                    }
                }
                val wifiPrefs = remember(context) { com.kostadinosk.pulsemesh.util.DevicePreferences(context) }
                var autoJoinVerifiedWifi by remember { mutableStateOf(wifiPrefs.autoJoinVerifiedWifiEnabled) }
                SettingsToggleRow(
                    AppStrings.tr(lang, "Auto-join Wi-Fi (Verified contacts only)", "Αυτόματη σύνδεση Wi-Fi (μόνο επαληθευμένες επαφές)"),
                    AppStrings.tr(lang, "Skip Join popup only when a Safety-Number or QR-verified contact shares encrypted Wi-Fi credentials", "Παραλείπει το αναδυόμενο σύνδεσης μόνο όταν επαφή επαληθευμένη με Αριθμό Ασφαλείας ή QR μοιράζεται κρυπτογραφημένα στοιχεία Wi-Fi"),
                    autoJoinVerifiedWifi
                ) {
                    autoJoinVerifiedWifi = !autoJoinVerifiedWifi
                    wifiPrefs.autoJoinVerifiedWifiEnabled = autoJoinVerifiedWifi
                }
                SettingsToggleRow(AppStrings.tr(lang, "BLE 5 Coded PHY (Long Range)", "BLE 5 Coded PHY (μεγάλη εμβέλεια)"), AppStrings.tr(lang, "Extended Bluetooth range on supported chipsets", "Μεγαλύτερη εμβέλεια Bluetooth σε υποστηριζόμενα chipset"), state.bleCodedPhyEnabled, onToggleBleCodedPhy)
                val prefs = remember(context) { com.kostadinosk.pulsemesh.util.DevicePreferences(context) }
                var compatModeTx by remember { mutableStateOf(prefs.compatibilityModeAdvertiseLegacy) }
                var legacyCafeRx by remember { mutableStateOf(prefs.legacyBleCafeBeaconEnabled) }
                SettingsToggleRow(
                    AppStrings.tr(lang, "2.1.x BLE Compatibility Mode", "Λειτουργία συμβατότητας BLE 2.1.x"),
                    AppStrings.tr(lang, "Alternates V2 + legacy 0xCAFE beacons so 2.1.x phones can discover you. Broadcasts a static 2.1.x ID until turned off (planned default OFF in 2.3.0).", "Εναλλάσσει φάρους V2 και παλαιού τύπου 0xCAFE ώστε τηλέφωνα 2.1.x να σας βρίσκουν. Εκπέμπει στατικό ID 2.1.x μέχρι να απενεργοποιηθεί (προγραμματισμένη προεπιλογή ΚΛΕΙΣΤΟ στην 2.3.0)."),
                    compatModeTx
                ) {
                    compatModeTx = !compatModeTx
                    prefs.compatibilityModeAdvertiseLegacy = compatModeTx
                    prefs.compatibilityModeNoticeAcked = true
                }
                SettingsToggleRow(
                    AppStrings.tr(lang, "Receive 2.1.x Legacy Beacons", "Λήψη παλαιών φάρων 2.1.x"),
                    AppStrings.tr(lang, "Shows 2.1.x phones as Legacy peer (unauthenticated). Never triggers SOS alarms or cleartext Wi-Fi auto-join.", "Εμφανίζει τηλέφωνα 2.1.x ως κόμβο παλαιού τύπου (χωρίς πιστοποίηση). Δεν ενεργοποιεί ποτέ συναγερμούς SOS ούτε αυτόματη σύνδεση σε μη κρυπτογραφημένο Wi-Fi."),
                    legacyCafeRx
                ) {
                    legacyCafeRx = !legacyCafeRx
                    prefs.legacyBleCafeBeaconEnabled = legacyCafeRx
                }
                val wifiAwareSupported = state.hardwareReport?.wifiAwareSupported
                    ?: (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q)
                SettingsToggleRow(
                    "Wi-Fi Aware (NAN) P2P",
                    if (!wifiAwareSupported) AppStrings.tr(lang, "Not Supported", "Δεν υποστηρίζεται") else AppStrings.tr(lang, "Zero-AP peer discovery on Android 10+", "Εύρεση κόμβων χωρίς σημείο πρόσβασης σε Android 10+"),
                    wifiAwareSupported && state.wifiAwareEnabled,
                    { if (wifiAwareSupported) onToggleWifiAware() }
                )
                SettingsToggleRow(AppStrings.tr(lang, "ATAK / WinTAK CoT UDP Bridge", "Γέφυρα ATAK / WinTAK CoT UDP"), AppStrings.tr(lang, "Multicast 239.2.3.1:6969 interoperability", "Διαλειτουργικότητα multicast 239.2.3.1:6969"), state.isCotBridgeEnabled) { onToggleCotBridge(!state.isCotBridgeEnabled) }
            }
            SettingsGroup(title = "LoRa") {
                SettingsToggleRow(AppStrings.tr(lang, "LoRa USB-OTG / BLE Bridge", "Γέφυρα LoRa USB-OTG / BLE"), AppStrings.status(lang, state.loraBridgeState.statusText).ifBlank { AppStrings.tr(lang, "Meshtastic / MeshCore hardware companion", "Συνοδευτική συσκευή Meshtastic / MeshCore") }, state.loraBridgeState.isConnected, onToggleLoraBridge)
                LoraProtocol.entries.forEach { proto ->
                    SettingsChoiceRow(title = proto.name, selected = state.loraBridgeState.protocol == proto, onSelect = { onSelectLoraProtocol(proto) })
                }
                SettingsAction(AppStrings.tr(lang, "Scan", "Σάρωση"), onScanLoraDevices, icon = Icons.Default.Router)
            }
        }
        IndependentServersBlock(
            lang, state.servers, onServersAction,
            Modifier.padding(horizontal = com.kostadinosk.pulsemesh.ui.components.PanelMargin).padding(bottom = 16.dp)
        )
    }
}

/**
 * Clean, remnant-free v2.0.1 Security & Privacy Settings Sub-Screen.
 */
@Composable
fun SecuritySettingsScreen(
    state: MeshUiState,
    onRotateKeys: () -> Unit,
    onSelectLocationShareMode: (LocationShareMode) -> Unit,
    onSetAppLockPin: (String) -> Boolean,
    onSetBiometricUnlock: (Boolean) -> Unit,
    onSetAppLockTimeout: (AppLockTimeout) -> Unit,
    onClearAppLock: () -> Unit,
    onSetDuressPin: (String) -> Boolean,
    onCycleBurnTtl: () -> Unit,
    onPurgeStalePeers: () -> Unit,
    modifier: Modifier = Modifier
) {
    val lang = state.appLanguage
    val look = chatLook()
    var lockPinDraft by remember { mutableStateOf("") }
    var duressPinDraft by remember { mutableStateOf("") }
    var isPinRefused by remember { mutableStateOf(false) }

    val red = LocalPulseTokens.current.palette.red
    SettingsPage("security_settings_screen", modifier) {
        SettingsGroup(
            title = AppStrings.tr(lang, "Encryption keys", "Κλειδιά κρυπτογράφησης"),
            note = AppStrings.tr(lang, "Not independently audited (uses standard Android JCA / WebCrypto primitives)", "Χωρίς ανεξάρτητο έλεγχο ασφαλείας (χρησιμοποιεί τα τυπικά Android JCA / WebCrypto)")
        ) {
            SettingsBlock {
                Text("Double Ratchet (PMDR3 Signed Prekeys) + ECDH P-256 + AES-256-GCM", color = look.ink, fontSize = 13.sp)
                Text(AppStrings.tr(lang, "Fingerprint: ${state.ecFingerprint}", "Αποτύπωμα: ${state.ecFingerprint}"), color = look.muted, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
            }
            SettingsAction(AppStrings.tr(lang, "Rotate keys", "Ανανέωση κλειδιών"), onRotateKeys, icon = Icons.Default.Key)
            val burn = if (state.messageBurnTtlSeconds <= 0) AppStrings.tr(lang, "Off", "Κλειστό") else "${state.messageBurnTtlSeconds}s"
            SettingsRow(title = AppStrings.tr(lang, "Burn timer", "Αυτοκαταστροφή"), value = burn, onClick = onCycleBurnTtl)
        }

        SettingsGroup(title = AppStrings.tr(lang, "Location sharing", "Κοινοποίηση θέσης")) {
            LocationShareMode.entries.forEach { mode ->
                SettingsChoiceRow(
                    title = when (mode) {
                        LocationShareMode.OFF -> AppStrings.tr(lang, "Off", "Κλειστή")
                        LocationShareMode.COARSE -> AppStrings.tr(lang, "Approximate", "Κατά προσέγγιση")
                        LocationShareMode.EXACT -> AppStrings.tr(lang, "Exact", "Ακριβής")
                    },
                    selected = state.locationShareMode == mode,
                    onSelect = { onSelectLocationShareMode(mode) }
                )
            }
        }

        SettingsGroup(
            title = AppStrings.tr(lang, "App lock and duress", "Κλείδωμα και εξαναγκασμός"),
            note = AppStrings.tr(lang, "Entered on the App Lock screen, the duress PIN erases chats, contacts, keys and files at once. This cannot be undone. It needs an App Lock PIN.", "Αν πληκτρολογηθεί στην οθόνη κλειδώματος, το PIN εξαναγκασμού σβήνει αμέσως συνομιλίες, επαφές, κλειδιά και αρχεία. Δεν αναιρείται. Χρειάζεται PIN κλειδώματος.")
        ) {
            SettingsToggleRow(AppStrings.tr(lang, "Biometric Unlock", "Βιομετρικό ξεκλείδωμα"), AppStrings.tr(lang, "Use fingerprint / face unlock when App Lock is set", "Ξεκλείδωμα με δακτυλικό αποτύπωμα / πρόσωπο όταν υπάρχει κλείδωμα εφαρμογής"), state.isBiometricUnlockEnabled) {
                onSetBiometricUnlock(!state.isBiometricUnlockEnabled)
            }
            SettingsBlock {
                OutlinedTextField(
                    value = lockPinDraft,
                    onValueChange = { lockPinDraft = it.filter(Char::isDigit).take(8) },
                    label = { Text(AppStrings.tr(lang, "App Lock PIN (4-8 digits)", "PIN κλειδώματος (4-8 ψηφία)")) },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        if (lockPinDraft.length >= 4) {
                            isPinRefused = !onSetAppLockPin(lockPinDraft)
                            if (!isPinRefused) onSetAppLockTimeout(AppLockTimeout.ONE_MIN)
                            lockPinDraft = ""
                        }
                    },
                    enabled = lockPinDraft.length >= 4,
                    shape = look.shape,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) {
                    Text(AppStrings.tr(lang, "Set", "Ορισμός"))
                }
            }
            if (state.hasAppLockPin) {
                SettingsAction(AppStrings.tr(lang, "Disable App Lock", "Απενεργοποίηση κλειδώματος"), onClearAppLock, color = red)
            }
            SettingsBlock {
                OutlinedTextField(
                    value = duressPinDraft,
                    onValueChange = { duressPinDraft = it.filter(Char::isDigit).take(8) },
                    label = { Text(AppStrings.tr(lang, "Duress Wipe PIN (Optional)", "PIN διαγραφής εξαναγκασμού (προαιρετικό)")) },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedButton(
                    onClick = {
                        if (duressPinDraft.length >= 4) {
                            isPinRefused = !onSetDuressPin(duressPinDraft)
                            duressPinDraft = ""
                        }
                    },
                    enabled = duressPinDraft.length >= 4,
                    shape = look.shape,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                ) {
                    Text(AppStrings.tr(lang, "Save", "Αποθήκευση"))
                }
                if (isPinRefused) {
                    Text(
                        text = AppStrings.tr(lang, "Not saved. The App Lock PIN and the duress PIN must be different.", "Δεν αποθηκεύτηκε. Το PIN κλειδώματος και το PIN εξαναγκασμού πρέπει να διαφέρουν."),
                        color = red, fontSize = 13.sp
                    )
                }
            }
        }

        SettingsGroup {
            SettingsAction(AppStrings.tr(lang, "Purge Stale / Offline Cached Peers", "Εκκαθάριση παλιών / εκτός σύνδεσης κόμβων"), onPurgeStalePeers, icon = Icons.Default.DeleteSweep)
        }
    }
}

/**
 * Clean, remnant-free v2.0.1 Field Safety, SOS & Weather Settings Sub-Screen.
 */
@Composable
fun SafetySettingsScreen(
    state: MeshUiState,
    onOpenEmergencySosSheet: () -> Unit,
    onSaveIceCard: (blood: String, allergies: String, notes: String, contact: String) -> Unit,
    onSetDeadManMinutes: (Int) -> Unit,
    onCheckInDeadMan: () -> Unit,
    onConfigureGeofence: (enabled: Boolean, radiusMeters: Int) -> Unit,
    onToggleMapTrailVisible: () -> Unit = {},
    onToggleBreadcrumbRecording: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val lang = state.appLanguage
    val look = chatLook()
    val tokens = LocalPulseTokens.current

    var blood by remember(state.iceBloodType) { mutableStateOf(state.iceBloodType) }
    var allergies by remember(state.iceAllergies) { mutableStateOf(state.iceAllergies) }
    var contact by remember(state.iceEmergencyContact) { mutableStateOf(state.iceEmergencyContact) }
    var notes by remember(state.iceNotes) { mutableStateOf(state.iceNotes) }

    SettingsPage("safety_settings_screen", modifier) {
        Button(
            onClick = onOpenEmergencySosSheet,
            shape = look.shape,
            colors = ButtonDefaults.buttonColors(containerColor = tokens.statusDanger, contentColor = Color.White),
            modifier = Modifier.fillMaxWidth().padding(start = PanelMargin, end = PanelMargin, bottom = PanelGap).heightIn(min = 52.dp)
        ) {
            Icon(Icons.Default.Warning, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(AppStrings.tr(lang, "Open Offline Emergency Kit (SOS / Morse / Siren)", "Άνοιγμα κιτ έκτακτης ανάγκης (SOS / Morse / Σειρήνα)"), fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        }

        // Map trail: hide the line on the map without deleting or stopping the recording.
        SettingsGroup(title = AppStrings.tr(lang, "Map trail", "Διαδρομή στον χάρτη")) {
            SettingsToggleRow(
                AppStrings.tr(lang, "Show my trail on the map", "Εμφάνιση της διαδρομής μου στον χάρτη"),
                AppStrings.tr(lang, "Turn off to hide the line. The trail is still recorded if recording is on.", "Κλείστε το για να κρυφτεί η γραμμή. Η διαδρομή συνεχίζει να καταγράφεται αν είναι ενεργή η καταγραφή."),
                state.showMapTrail,
                onToggleMapTrailVisible
            )
            SettingsToggleRow(
                AppStrings.tr(lang, "Record my trail", "Καταγραφή της διαδρομής μου"),
                AppStrings.tr(lang, "${state.breadcrumbs.size} points saved on this phone", "${state.breadcrumbs.size} σημεία αποθηκευμένα στο τηλέφωνο"),
                state.isBreadcrumbRecording,
                onToggleBreadcrumbRecording
            )
        }

        SettingsGroup(title = AppStrings.tr(lang, "ICE Emergency Medical Card", "Κάρτα ιατρικών στοιχείων ICE")) {
            SettingsBlock {
                OutlinedTextField(value = blood, onValueChange = { blood = it.take(10) }, label = { Text(AppStrings.tr(lang, "Blood Type", "Ομάδα αίματος")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = contact, onValueChange = { contact = it.take(36) }, label = { Text(AppStrings.tr(lang, "ICE Contact", "Επαφή ICE")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = allergies, onValueChange = { allergies = it.take(80) }, label = { Text(AppStrings.tr(lang, "Allergies / Conditions", "Αλλεργίες / Παθήσεις")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = notes, onValueChange = { notes = it.take(160) }, label = { Text(AppStrings.tr(lang, "Medical Notes", "Ιατρικές σημειώσεις")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
            SettingsAction(AppStrings.tr(lang, "Save ICE Medical Card", "Αποθήκευση κάρτας ICE"), { onSaveIceCard(blood.trim(), allergies.trim(), notes.trim(), contact.trim()) })
        }

        SettingsGroup(title = AppStrings.tr(lang, "Dead-Man Check-In Timer", "Χρονοδιακόπτης check-in Dead-Man")) {
            listOf(
                0 to AppStrings.tr(lang, "Off", "Κλειστό"), 30 to AppStrings.tr(lang, "30 minutes", "30 λεπτά"),
                60 to AppStrings.tr(lang, "1 hour", "1 ώρα"), 180 to AppStrings.tr(lang, "3 hours", "3 ώρες")
            ).forEach { (mins, label) ->
                SettingsChoiceRow(title = label, selected = state.deadManSwitchMinutes == mins, onSelect = { onSetDeadManMinutes(mins) })
            }
            if (state.deadManSwitchMinutes > 0) {
                SettingsAction(AppStrings.tr(lang, "Check In Now (Reset Countdown)", "Check-in τώρα (μηδενισμός αντίστροφης)"), onCheckInDeadMan)
            }
        }

        SettingsGroup(title = AppStrings.tr(lang, "Area and weather", "Περιοχή και καιρός")) {
            SettingsToggleRow(
                title = AppStrings.tr(lang, "Geofence Perimeter Alert", "Ειδοποίηση Περιμέτρου (Geofence)"),
                subtitle = if (state.geofenceEnabled) AppStrings.tr(lang, "Active (${state.geofenceRadiusMeters}m radius)", "Ενεργό (ακτίνα ${state.geofenceRadiusMeters}m)") else AppStrings.tr(lang, "Alert if you drift outside a set perimeter", "Ειδοποίηση αν βγείτε από την καθορισμένη περίμετρο"),
                checked = state.geofenceEnabled
            ) {
                onConfigureGeofence(!state.geofenceEnabled, state.geofenceRadiusMeters.coerceAtLeast(250))
            }
            if (state.hasBarometerSensor && state.barometricPressureHpa != null) {
                SettingsRow(
                    title = AppStrings.tr(lang, "Barometer: ${"%.1f".format(state.barometricPressureHpa)} hPa", "Βαρόμετρο: ${"%.1f".format(state.barometricPressureHpa)} hPa"),
                    subtitle = AppStrings.weatherTrendLabel(lang, state.weatherTrendLabel)
                )
            }
        }
    }
}

@Composable
private fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onToggle: () -> Unit
) {
    SettingsSwitchRow(title = title, subtitle = subtitle, checked = checked, onToggle = onToggle)
}

@Preview(name = "Profile Settings v2.0.1", showBackground = true)
@Composable
fun PreviewProfileSettings() {
    PulseMeshTheme(themePreset = ThemePreset.PRACTICAL_TACTICAL, themeBrightness = ThemeBrightness.DARK) {
        Surface(color = LocalPulseTokens.current.palette.background) {
            ProfileSettingsScreen(
                state = MeshUiState(operatorCallsign = "Alpha-01", claimedUsername = "alpha01"),
                onUpdateCallsign = {}, onRegenerateNodeId = {},
                onClaimOrRecoverUsername = { _, _, _, _, _ -> },
                onOpenConnectHub = {}, onOpenOnboarding = {}
            )
        }
    }
}

/** Collapsible header that hides the less common radio options by default. */
@Composable
internal fun AdvancedRadiosHeader(lang: String, expanded: Boolean, onToggle: () -> Unit) {
    SettingsRow(
        title = AppStrings.tr(lang, "Advanced radios", "Προηγμένα ραδιόφωνα"),
        subtitle = AppStrings.tr(lang, "Internet relay, long range Bluetooth, Wi-Fi Aware, hotspot portal, ATAK, LoRa and compatibility modes", "Αναμεταδότης Internet, Bluetooth μεγάλης εμβέλειας, Wi-Fi Aware, πύλη hotspot, ATAK, LoRa και λειτουργίες συμβατότητας"),
        value = if (expanded) AppStrings.tr(lang, "Hide", "Απόκρυψη") else AppStrings.tr(lang, "Show", "Εμφάνιση"),
        valueColor = chatLook().accent,
        onClick = onToggle,
        modifier = Modifier.testTag("advanced_radios_header")
    )
}

@androidx.compose.ui.tooling.preview.Preview(name = "Advanced radios collapsed", showBackground = true)
@Composable
private fun PreviewAdvancedRadiosCollapsed() {
    com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme(
        themePreset = com.kostadinosk.pulsemesh.util.ThemePreset.PRACTICAL_TACTICAL,
        themeBrightness = com.kostadinosk.pulsemesh.util.ThemeBrightness.DARK
    ) {
        androidx.compose.material3.Surface(color = LocalPulseTokens.current.palette.surface) {
            AdvancedRadiosHeader(lang = "en", expanded = false, onToggle = {})
        }
    }
}

@androidx.compose.ui.tooling.preview.Preview(name = "Advanced radios expanded", showBackground = true)
@Composable
private fun PreviewAdvancedRadiosExpanded() {
    com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme(
        themePreset = com.kostadinosk.pulsemesh.util.ThemePreset.PRACTICAL_TACTICAL,
        themeBrightness = com.kostadinosk.pulsemesh.util.ThemeBrightness.DARK
    ) {
        androidx.compose.material3.Surface(color = LocalPulseTokens.current.palette.surface) {
            AdvancedRadiosHeader(lang = "en", expanded = true, onToggle = {})
        }
    }
}
