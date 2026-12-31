// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens.settings

import com.kostadinosk.pulsemesh.ui.components.LocalBarInset
import com.kostadinosk.pulsemesh.ui.theme.DepthButton as Button
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.kostadinosk.pulsemesh.ui.theme.pulseSurfaceCard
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
    modifier: Modifier = Modifier
) {
    val tokens = LocalPulseTokens.current
    val p = tokens.palette
    val lang = state.appLanguage

    var callsignDraft by remember(state.operatorCallsign) { mutableStateOf(state.operatorCallsign) }
    var usernameDraft by remember(state.claimedUsername) { mutableStateOf(state.claimedUsername) }
    var pinDraft by remember { mutableStateOf("") }
    var isRecoverMode by remember { mutableStateOf(false) }
    var statusFeedback by remember { mutableStateOf(state.usernameAuthStatus) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = LocalBarInset.current)
            .padding(16.dp)
            .testTag("profile_settings_screen"),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Callsign & Node Identity Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .pulseSurfaceCard()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.Badge, contentDescription = null, tint = tokens.accentPrimary)
                Text(AppStrings.tr(lang, "Operator Identity", "Ταυτότητα Χρήστη"), color = p.textPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            }
            OutlinedTextField(
                value = callsignDraft,
                onValueChange = { callsignDraft = it.take(24) },
                label = { Text(AppStrings.tr(lang, "Callsign / Display Name", "Όνομα / Callsign")) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                text = AppStrings.tr(lang, "64-bit Node ID: ${state.localNodeId}", "Node ID 64-bit: ${state.localNodeId}"),
                color = p.textSecondary,
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = { if (callsignDraft.isNotBlank()) onUpdateCallsign(callsignDraft.trim()) },
                    shape = tokens.buttonShape,
                    colors = ButtonDefaults.buttonColors(containerColor = tokens.accentPrimary, contentColor = if (tokens.isDark) Color.Black else Color.White),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(AppStrings.tr(lang, "Save Name", "Αποθήκευση"), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
                OutlinedButton(
                    onClick = onRegenerateNodeId,
                    shape = tokens.buttonShape,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(AppStrings.tr(lang, "New ID", "Νέο ID"), fontSize = 12.sp)
                }
            }
        }

        // Optional (Recommended) @username Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .pulseSurfaceCard()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = AppStrings.tr(lang, "Optional (Recommended): @username", "Προαιρετικό (Προτείνεται): @username"),
                color = p.textPrimary,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp
            )
            Text(
                text = if (state.claimedUsername.isNotBlank()) {
                    AppStrings.tr(lang, "Active handle: @${state.claimedUsername}", "Ενεργό όνομα: @${state.claimedUsername}")
                } else {
                    AppStrings.tr(lang, "Reserve a permanent @username for cross-device recovery and Internet Hybrid Relay.", "Κρατήστε ένα μόνιμο @username για ανάκτηση και υβριδικό δίκτυο.")
                },
                color = if (state.claimedUsername.isNotBlank()) tokens.statusOnline else p.textSecondary,
                fontSize = 12.sp
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    false to AppStrings.tr(lang, "Sign Up", "Εγγραφή"),
                    true to AppStrings.tr(lang, "Log In", "Σύνδεση")
                ).forEach { (rec, label) ->
                    val active = isRecoverMode == rec
                    Surface(
                        color = if (active) tokens.accentPrimary.copy(alpha = 0.2f) else p.surfaceVariant,
                        shape = tokens.pillShape,
                        border = BorderStroke(1.dp, if (active) tokens.accentPrimary else p.border),
                        modifier = Modifier
                            .weight(1f)
                            .clip(tokens.pillShape)
                            .clickable {
                                isRecoverMode = rec
                                statusFeedback = ""
                            }
                            .testTag(if (rec) "account_mode_login" else "account_mode_signup")
                    ) {
                        Text(
                            text = label,
                            color = if (active) tokens.accentPrimary else p.textSecondary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(vertical = 8.dp)
                        )
                    }
                }
            }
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
                color = p.textSecondary,
                fontSize = 11.sp
            )
            if (statusFeedback.isNotBlank()) {
                Text(statusFeedback, color = tokens.accentSecondary, fontSize = 11.sp)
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
                shape = tokens.buttonShape,
                colors = ButtonDefaults.buttonColors(containerColor = tokens.statusOnline, contentColor = Color.Black),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    if (isRecoverMode) AppStrings.tr(lang, "Log In", "Σύνδεση")
                    else AppStrings.tr(lang, "Sign Up", "Εγγραφή"),
                    fontWeight = FontWeight.Bold
                )
            }
        }

        // Quick Share & Re-run Onboarding
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onOpenConnectHub, shape = tokens.buttonShape, modifier = Modifier.weight(1f)) {
                Icon(Icons.Default.QrCode2, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(AppStrings.tr(lang, "My QR & NFC", "Το QR και NFC μου"), fontSize = 12.sp)
            }
            OutlinedButton(onClick = onOpenOnboarding, shape = tokens.buttonShape, modifier = Modifier.weight(1f)) {
                Text(AppStrings.tr(lang, "Run Setup Guide", "Εκτέλεση οδηγού ρύθμισης"), fontSize = 12.sp)
            }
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
    modifier: Modifier = Modifier
) {
    val tokens = LocalPulseTokens.current
    val p = tokens.palette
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

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = LocalBarInset.current)
            .padding(16.dp)
            .testTag("radios_settings_screen"),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Dedicated Hotspot Link Host Card (HTTP + HTTPS links, 1-tap Copy & QR Share)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .pulseSurfaceCard()
                .padding(16.dp)
                .testTag("settings_hotspot_host_card"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            val portal = state.webPortalStatus
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Link, contentDescription = null, tint = tokens.accentPrimary)
                    Column {
                        Text(
                            text = AppStrings.tr(lang, "Hotspot Link Host", "Σύνδεσμος Hotspot (Host)"),
                            color = p.textPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp
                        )
                        Text(
                            text = if (portal.isRunning) {
                                AppStrings.tr(lang, "Hosting Web PWA & APK · ${portal.activeClientCount} clients", "Ενεργός Host · ${portal.activeClientCount} συσκευές")
                            } else {
                                AppStrings.tr(lang, "Turn on to share a local browser link over Hotspot or Wi-Fi", "Ενεργοποιήστε για τοπικό σύνδεσμο browser μέσω Hotspot ή Wi-Fi")
                            },
                            color = if (portal.isRunning) tokens.statusOnline else p.textSecondary,
                            fontSize = 11.sp
                        )
                    }
                }
                Switch(
                    checked = portal.isRunning,
                    onCheckedChange = { onToggleWebPortal() },
                    modifier = Modifier.testTag("settings_hotspot_host_switch")
                )
            }

            if (portal.isRunning) {
                val primaryUrl = portal.portalUrl.ifBlank { "http://${portal.hostIp.ifBlank { "192.168.43.1" }}:${portal.port}" }
                Surface(
                    color = p.surfaceVariant,
                    shape = tokens.buttonShape,
                    border = BorderStroke(1.dp, tokens.accentPrimary.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = AppStrings.tr(lang, "Local Host Link (HTTP)", "Τοπικός Σύνδεσμος (HTTP)"),
                                color = p.textSecondary,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = primaryUrl,
                                color = tokens.accentPrimary,
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                modifier = Modifier.testTag("settings_hotspot_host_url")
                            )
                        }
                        OutlinedButton(
                            onClick = { copyHostUrl(primaryUrl) },
                            shape = tokens.pillShape,
                            modifier = Modifier.testTag("settings_hotspot_copy_btn")
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = AppStrings.tr(lang, "Copy Host Link", "Αντιγραφή συνδέσμου"), modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(AppStrings.tr(lang, "Copy", "Αντιγραφή"), fontSize = 11.sp)
                        }
                    }
                }

                if (portal.httpsPortalUrl.isNotBlank()) {
                    Surface(
                        color = p.surfaceVariant,
                        shape = tokens.buttonShape,
                        border = BorderStroke(1.dp, p.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = AppStrings.tr(lang, "iPhone HTTPS Link (Mic & PWA)", "Σύνδεσμος HTTPS (iPhone)"),
                                    color = p.textSecondary,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = portal.httpsPortalUrl,
                                    color = p.textPrimary,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp
                                )
                            }
                            OutlinedButton(
                                onClick = { copyHostUrl(portal.httpsPortalUrl) },
                                shape = tokens.pillShape
                            ) {
                                Text(AppStrings.tr(lang, "Copy", "Αντιγραφή"), fontSize = 11.sp)
                            }
                        }
                    }
                }

                if (portal.labeledReachableUrls.size > 1) {
                    portal.labeledReachableUrls.drop(1).take(3).forEach { (altUrl, iface) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { copyHostUrl(altUrl) }
                                .padding(horizontal = 4.dp, vertical = 2.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(altUrl, color = p.textSecondary, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                            Text(iface, color = p.textMuted, fontSize = 10.sp)
                        }
                    }
                }

                if (copiedHostNotice.isNotBlank()) {
                    Text(copiedHostNotice, color = tokens.statusOnline, fontSize = 11.sp)
                }

                OutlinedButton(
                    onClick = onOpenConnectHub,
                    shape = tokens.buttonShape,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.QrCode2, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(AppStrings.tr(lang, "Open QR Code & iPhone Share Guide", "Άνοιγμα QR & Οδηγού iPhone"), fontSize = 12.sp)
                }
            }
        }

        // Smart Battery & Mesh Power Profiles
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .pulseSurfaceCard()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.BatteryChargingFull, contentDescription = null, tint = tokens.statusOnline)
                Text(AppStrings.tr(lang, "Smart Battery & Mesh Profile", "Προφίλ Ενέργειας & Mesh"), color = p.textPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                BatteryPowerProfile.entries.forEach { profile ->
                    val active = state.batteryPowerProfile == profile
                    Surface(
                        color = if (active) tokens.accentPrimary else p.surfaceVariant,
                        shape = tokens.pillShape,
                        border = BorderStroke(1.dp, if (active) tokens.accentPrimary else p.border),
                        modifier = Modifier
                            .weight(1f)
                            .clip(tokens.pillShape)
                            .clickable { onSetBatteryPowerProfile(profile) }
                    ) {
                        Text(
                            text = AppStrings.option(lang, profile.label),
                            color = if (active) (if (tokens.isDark) Color.Black else Color.White) else p.textSecondary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(vertical = 8.dp)
                        )
                    }
                }
            }
            Text(AppStrings.option(lang, state.batteryPowerProfile.description), color = p.textSecondary, fontSize = 11.sp)
        }

        // Core Radio Toggles (everyday links first; the rest sits under "Advanced radios")
        var showAdvancedRadios by remember { mutableStateOf(false) }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .pulseSurfaceCard()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.WifiTethering, contentDescription = null, tint = tokens.accentSecondary)
                Text(AppStrings.tr(lang, "Transport & Radio Stack", "Στοίβα μεταφοράς και ραδιοφώνου"), color = p.textPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            }
            val wifiDirectActive = state.isWifiDirectOn
            SettingsToggleRow(AppStrings.tr(lang, "Wi-Fi Direct / P2P Group", "Wi-Fi Direct / ομάδα P2P"), if (wifiDirectActive) AppStrings.status(lang, state.hotspotButtonText.removePrefix("HOTSPOT: ")) else AppStrings.tr(lang, "High-speed local Wi-Fi Direct group", "Τοπική ομάδα Wi-Fi Direct υψηλής ταχύτητας"), wifiDirectActive, onToggleWifiDirect)
            SettingsToggleRow(AppStrings.tr(lang, "Background Mesh Relay Service", "Υπηρεσία αναμετάδοσης mesh στο παρασκήνιο"), AppStrings.tr(lang, "Keep store-and-forward DTN relay alive", "Διατηρεί ενεργή την αναμετάδοση DTN"), state.isBackgroundRelayServiceEnabled, onToggleBackgroundRelay)
            AdvancedRadiosHeader(lang = lang, expanded = showAdvancedRadios, onToggle = { showAdvancedRadios = !showAdvancedRadios })
            if (showAdvancedRadios) {
                SettingsToggleRow(AppStrings.tr(lang, "Hybrid Internet Relay (Cloudflare)", "Υβριδικός αναμεταδότης Internet (Cloudflare)"), if (state.hybridAutoOffGrid) AppStrings.tr(lang, "No internet: running off-grid, Hybrid resumes when it returns", "Χωρίς Internet: λειτουργία εκτός δικτύου, το υβριδικό συνεχίζει όταν επιστρέψει") else if (state.isInternetEnabled && state.usernameRelayUrl.isBlank()) AppStrings.tr(lang, "Internet relay: not configured (tap setup below)", "Αναμεταδότης Internet: μη ρυθμισμένος (πατήστε ρύθμιση παρακάτω)") else state.usernameRelayUrl.ifBlank { AppStrings.tr(lang, "Extends local mesh globally when configured", "Επεκτείνει το τοπικό mesh παγκοσμίως όταν ρυθμιστεί") }, state.isInternetEnabled || state.hybridAutoOffGrid, onToggleInternetMode)
                if (state.isInternetEnabled && state.usernameRelayUrl.isBlank()) {
                    val relayPrefs = remember(context) { com.kostadinosk.pulsemesh.util.DevicePreferences(context) }
                    var quickRelaySaved by remember { mutableStateOf("") }
                    Surface(
                        color = p.surfaceVariant,
                        shape = tokens.buttonShape,
                        border = BorderStroke(1.dp, tokens.statusWarning.copy(alpha = 0.7f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = AppStrings.tr(lang, "Internet relay: not configured", "Αναμεταδότης Internet: μη ρυθμισμένος"),
                                color = tokens.statusWarning,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp
                            )
                            Text(
                                text = AppStrings.tr(lang, "The relay is off. PulseMesh still works over Bluetooth and Wi-Fi. Turn it on to reach people over the internet; messages stay end-to-end encrypted.", "Ο αναμεταδότης είναι κλειστός. Το PulseMesh εξακολουθεί να λειτουργεί με Bluetooth και Wi-Fi. Ενεργοποιήστε τον για να φτάνετε σε ανθρώπους μέσω Internet· τα μηνύματα μένουν κρυπτογραφημένα από άκρο σε άκρο."),
                                color = p.textSecondary,
                                fontSize = 11.sp
                            )
                            Button(
                                onClick = {
                                    relayPrefs.usernameRelayUrl = com.kostadinosk.pulsemesh.util.DevicePreferences.LEGACY_CLOUDFLARE_RELAY_URL
                                    quickRelaySaved = AppStrings.tr(lang, "Relay turned on", "Ο αναμεταδότης ενεργοποιήθηκε")
                                },
                                shape = tokens.pillShape,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(AppStrings.tr(lang, "Turn on the PulseMesh relay", "Ενεργοποίηση αναμεταδότη PulseMesh"), fontSize = 11.sp)
                            }
                            if (quickRelaySaved.isNotBlank()) {
                                Text(quickRelaySaved, color = tokens.statusOnline, fontSize = 11.sp)
                            }
                        }
                    }
                }
                SettingsToggleRow(AppStrings.tr(lang, "Hotspot Web Portal & APK Beaming", "Διαδικτυακή πύλη Hotspot και μεταφορά APK"), state.webPortalStatus.portalUrl.ifBlank { AppStrings.tr(lang, "Serve iPhone PWA & Android APK over LAN", "Διανέμει το iPhone PWA και το Android APK μέσω LAN") }, state.webPortalStatus.isRunning, onToggleWebPortal)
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
        }

        if (showAdvancedRadios) {
            // LoRa Hardware Companion Card
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .pulseSurfaceCard()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Router, contentDescription = null, tint = tokens.accentSecondary)
                    Text(AppStrings.tr(lang, "LoRa Hardware Companion", "Συνοδευτικό υλικό LoRa"), color = p.textPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                }
                SettingsToggleRow(AppStrings.tr(lang, "LoRa USB-OTG / BLE Bridge", "Γέφυρα LoRa USB-OTG / BLE"), AppStrings.status(lang, state.loraBridgeState.statusText).ifBlank { AppStrings.tr(lang, "Meshtastic / MeshCore hardware companion", "Συνοδευτική συσκευή Meshtastic / MeshCore") }, state.loraBridgeState.isConnected, onToggleLoraBridge)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LoraProtocol.entries.forEach { proto ->
                        val selected = state.loraBridgeState.protocol == proto
                        Surface(
                            color = if (selected) tokens.accentSecondary.copy(alpha = 0.2f) else p.surfaceVariant,
                            shape = tokens.pillShape,
                            border = BorderStroke(1.dp, if (selected) tokens.accentSecondary else p.border),
                            modifier = Modifier
                                .weight(1f)
                                .clip(tokens.pillShape)
                                .clickable { onSelectLoraProtocol(proto) }
                        ) {
                            Text(proto.name, color = if (selected) tokens.accentSecondary else p.textSecondary, fontWeight = FontWeight.Bold, fontSize = 11.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(vertical = 8.dp))
                        }
                    }
                    OutlinedButton(onClick = onScanLoraDevices, shape = tokens.pillShape) {
                        Text(AppStrings.tr(lang, "Scan", "Σάρωση"), fontSize = 11.sp)
                    }
                }
            }
        }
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
    val tokens = LocalPulseTokens.current
    val p = tokens.palette
    var lockPinDraft by remember { mutableStateOf("") }
    var duressPinDraft by remember { mutableStateOf("") }
    var isPinRefused by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = LocalBarInset.current)
            .padding(16.dp)
            .testTag("security_settings_screen"),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Cryptography Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .pulseSurfaceCard(accentBorder = tokens.statusOnline.copy(alpha = 0.45f))
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.Key, contentDescription = null, tint = tokens.statusOnline)
                Text(AppStrings.tr(lang, "End-to-End Encryption Keys", "Κλειδιά κρυπτογράφησης από άκρο σε άκρο"), color = p.textPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            }
            Text("Double Ratchet (PMDR3 Signed Prekeys) + ECDH P-256 + AES-256-GCM", color = tokens.statusOnline, fontSize = 11.sp)
            Text(AppStrings.tr(lang, "Not independently audited (uses standard Android JCA / WebCrypto primitives)", "Χωρίς ανεξάρτητο έλεγχο ασφαλείας (χρησιμοποιεί τα τυπικά Android JCA / WebCrypto)"), color = p.amber, fontSize = 10.sp)
            Text(AppStrings.tr(lang, "Fingerprint: ${state.ecFingerprint}", "Αποτύπωμα: ${state.ecFingerprint}"), color = p.textSecondary, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onRotateKeys, shape = tokens.buttonShape, modifier = Modifier.weight(1f)) {
                    Text(AppStrings.tr(lang, "Rotate Keys", "Ανανέωση κλειδιών"), fontSize = 12.sp)
                }
                OutlinedButton(onClick = onCycleBurnTtl, shape = tokens.buttonShape, modifier = Modifier.weight(1f)) {
                    val burn = if (state.messageBurnTtlSeconds <= 0) AppStrings.tr(lang, "Off", "Κλειστό") else "${state.messageBurnTtlSeconds}s"
                    Text(AppStrings.tr(lang, "Burn TTL: $burn", "Αυτοκαταστροφή: $burn"), fontSize = 12.sp)
                }
            }
        }

        // Location Privacy Mode (Real working locationShareMode, zero dead fuzzing toggle)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .pulseSurfaceCard()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.LocationOn, contentDescription = null, tint = tokens.accentSecondary)
                Text(AppStrings.tr(lang, "Location Sharing Privacy", "Ιδιωτικότητα κοινοποίησης θέσης"), color = p.textPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LocationShareMode.entries.forEach { mode ->
                    val active = state.locationShareMode == mode
                    Surface(
                        color = if (active) tokens.accentSecondary else p.surfaceVariant,
                        shape = tokens.pillShape,
                        border = BorderStroke(1.dp, if (active) tokens.accentSecondary else p.border),
                        modifier = Modifier
                            .weight(1f)
                            .clip(tokens.pillShape)
                            .clickable { onSelectLocationShareMode(mode) }
                    ) {
                        Text(
                            text = AppStrings.option(lang, mode.name),
                            color = if (active) Color.White else p.textSecondary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(vertical = 8.dp)
                        )
                    }
                }
            }
        }

        // App Lock & Duress PIN Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .pulseSurfaceCard()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.Lock, contentDescription = null, tint = tokens.accentPrimary)
                Text(AppStrings.tr(lang, "App Lock & Duress Protection", "Κλείδωμα εφαρμογής και προστασία εξαναγκασμού"), color = p.textPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            }
            SettingsToggleRow(AppStrings.tr(lang, "Biometric Unlock", "Βιομετρικό ξεκλείδωμα"), AppStrings.tr(lang, "Use fingerprint / face unlock when App Lock is set", "Ξεκλείδωμα με δακτυλικό αποτύπωμα / πρόσωπο όταν υπάρχει κλείδωμα εφαρμογής"), state.isBiometricUnlockEnabled) {
                onSetBiometricUnlock(!state.isBiometricUnlockEnabled)
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = lockPinDraft,
                    onValueChange = { lockPinDraft = it.filter(Char::isDigit).take(8) },
                    label = { Text(AppStrings.tr(lang, "App Lock PIN (4-8 digits)", "PIN κλειδώματος (4-8 ψηφία)")) },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.weight(1f)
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
                    shape = tokens.buttonShape
                ) {
                    Text(AppStrings.tr(lang, "Set", "Ορισμός"))
                }
            }
            if (state.hasAppLockPin) {
                OutlinedButton(onClick = onClearAppLock, shape = tokens.buttonShape, modifier = Modifier.fillMaxWidth()) {
                    Text(AppStrings.tr(lang, "Disable App Lock", "Απενεργοποίηση κλειδώματος"))
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = duressPinDraft,
                    onValueChange = { duressPinDraft = it.filter(Char::isDigit).take(8) },
                    label = { Text(AppStrings.tr(lang, "Duress Wipe PIN (Optional)", "PIN διαγραφής εξαναγκασμού (προαιρετικό)")) },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedButton(
                    onClick = {
                        if (duressPinDraft.length >= 4) {
                            isPinRefused = !onSetDuressPin(duressPinDraft)
                            duressPinDraft = ""
                        }
                    },
                    enabled = duressPinDraft.length >= 4,
                    shape = tokens.buttonShape
                ) {
                    Text(AppStrings.tr(lang, "Save", "Αποθήκευση"))
                }
            }
            Text(
                text = AppStrings.tr(lang, "Entered on the App Lock screen, the duress PIN erases chats, contacts, keys and files at once. This cannot be undone. It needs an App Lock PIN.", "Αν πληκτρολογηθεί στην οθόνη κλειδώματος, το PIN εξαναγκασμού σβήνει αμέσως συνομιλίες, επαφές, κλειδιά και αρχεία. Δεν αναιρείται. Χρειάζεται PIN κλειδώματος."),
                color = p.textSecondary, fontSize = 12.sp
            )
            if (isPinRefused) {
                Text(
                    text = AppStrings.tr(lang, "Not saved. The App Lock PIN and the duress PIN must be different.", "Δεν αποθηκεύτηκε. Το PIN κλειδώματος και το PIN εξαναγκασμού πρέπει να διαφέρουν."),
                    color = p.red, fontSize = 12.sp
                )
            }
        }



        // Hygiene Action
        OutlinedButton(onClick = onPurgeStalePeers, shape = tokens.buttonShape, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Default.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(AppStrings.tr(lang, "Purge Stale / Offline Cached Peers", "Εκκαθάριση παλιών / εκτός σύνδεσης κόμβων"))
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
    val tokens = LocalPulseTokens.current
    val p = tokens.palette

    var blood by remember(state.iceBloodType) { mutableStateOf(state.iceBloodType) }
    var allergies by remember(state.iceAllergies) { mutableStateOf(state.iceAllergies) }
    var contact by remember(state.iceEmergencyContact) { mutableStateOf(state.iceEmergencyContact) }
    var notes by remember(state.iceNotes) { mutableStateOf(state.iceNotes) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = LocalBarInset.current)
            .padding(16.dp)
            .testTag("safety_settings_screen"),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Map trail: hide the line on the map without deleting or stopping the recording.
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .pulseSurfaceCard()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(AppStrings.tr(lang, "Map trail", "Διαδρομή στον χάρτη"), color = p.textPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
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

        // Emergency Kit Launcher
        Button(
            onClick = onOpenEmergencySosSheet,
            shape = tokens.buttonShape,
            colors = ButtonDefaults.buttonColors(containerColor = tokens.statusDanger, contentColor = Color.White),
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(Icons.Default.Warning, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(AppStrings.tr(lang, "Open Offline Emergency Kit (SOS / Morse / Siren)", "Άνοιγμα κιτ έκτακτης ανάγκης (SOS / Morse / Σειρήνα)"), fontWeight = FontWeight.Bold)
        }

        // ICE Medical Card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .pulseSurfaceCard()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.HealthAndSafety, contentDescription = null, tint = tokens.statusDanger)
                Text(AppStrings.tr(lang, "ICE Emergency Medical Card", "Κάρτα ιατρικών στοιχείων ICE"), color = p.textPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = blood, onValueChange = { blood = it.take(10) }, label = { Text(AppStrings.tr(lang, "Blood Type", "Ομάδα αίματος")) }, singleLine = true, modifier = Modifier.weight(1f))
                OutlinedTextField(value = contact, onValueChange = { contact = it.take(36) }, label = { Text(AppStrings.tr(lang, "ICE Contact", "Επαφή ICE")) }, singleLine = true, modifier = Modifier.weight(1.4f))
            }
            OutlinedTextField(value = allergies, onValueChange = { allergies = it.take(80) }, label = { Text(AppStrings.tr(lang, "Allergies / Conditions", "Αλλεργίες / Παθήσεις")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = notes, onValueChange = { notes = it.take(160) }, label = { Text(AppStrings.tr(lang, "Medical Notes", "Ιατρικές σημειώσεις")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Button(
                onClick = { onSaveIceCard(blood.trim(), allergies.trim(), notes.trim(), contact.trim()) },
                shape = tokens.buttonShape,
                colors = ButtonDefaults.buttonColors(containerColor = tokens.accentPrimary, contentColor = if (tokens.isDark) Color.Black else Color.White),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(AppStrings.tr(lang, "Save ICE Medical Card", "Αποθήκευση κάρτας ICE"), fontWeight = FontWeight.Bold)
            }
        }

        // Dead-Man Switch & Geofence
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .pulseSurfaceCard()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Default.Security, contentDescription = null, tint = tokens.statusWarning)
                Text(AppStrings.tr(lang, "Dead-Man Check-In Timer", "Χρονοδιακόπτης check-in Dead-Man"), color = p.textPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp)
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(0 to AppStrings.tr(lang, "Off", "Κλειστό"), 30 to "30m", 60 to "1h", 180 to "3h").forEach { (mins, label) ->
                    val active = state.deadManSwitchMinutes == mins
                    Surface(
                        color = if (active) tokens.statusWarning else p.surfaceVariant,
                        shape = tokens.pillShape,
                        border = BorderStroke(1.dp, if (active) tokens.statusWarning else p.border),
                        modifier = Modifier
                            .weight(1f)
                            .clip(tokens.pillShape)
                            .clickable { onSetDeadManMinutes(mins) }
                    ) {
                        Text(label, color = if (active) Color.Black else p.textSecondary, fontWeight = FontWeight.Bold, fontSize = 11.sp, textAlign = TextAlign.Center, modifier = Modifier.padding(vertical = 8.dp))
                    }
                }
            }
            if (state.deadManSwitchMinutes > 0) {
                OutlinedButton(onClick = onCheckInDeadMan, shape = tokens.buttonShape, modifier = Modifier.fillMaxWidth()) {
                    Text(AppStrings.tr(lang, "Check In Now (Reset Countdown)", "Check-in τώρα (μηδενισμός αντίστροφης)"))
                }
            }

            SettingsToggleRow(
                title = AppStrings.tr(lang, "Geofence Perimeter Alert", "Ειδοποίηση Περιμέτρου (Geofence)"),
                subtitle = if (state.geofenceEnabled) AppStrings.tr(lang, "Active (${state.geofenceRadiusMeters}m radius)", "Ενεργό (ακτίνα ${state.geofenceRadiusMeters}m)") else AppStrings.tr(lang, "Alert if you drift outside a set perimeter", "Ειδοποίηση αν βγείτε από την καθορισμένη περίμετρο"),
                checked = state.geofenceEnabled
            ) {
                onConfigureGeofence(!state.geofenceEnabled, state.geofenceRadiusMeters.coerceAtLeast(250))
            }

            if (state.hasBarometerSensor && state.barometricPressureHpa != null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Radar, contentDescription = null, tint = tokens.accentSecondary, modifier = Modifier.size(16.dp))
                    Text(
                        text = AppStrings.tr(lang, "Barometer: ${"%.1f".format(state.barometricPressureHpa)} hPa • ${state.weatherTrendLabel}", "Βαρόμετρο: ${"%.1f".format(state.barometricPressureHpa)} hPa • ${com.kostadinosk.pulsemesh.util.AppStrings.weatherTrendLabel(state.appLanguage, state.weatherTrendLabel)}"),
                        color = p.textSecondary,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp
                    )
                }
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
    val p = LocalPulseTokens.current.palette
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onToggle() }
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, color = p.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
            Text(subtitle, color = p.textSecondary, fontSize = 11.sp)
        }
        Switch(checked = checked, onCheckedChange = { onToggle() })
    }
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
    val tokens = LocalPulseTokens.current
    val p = tokens.palette
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(tokens.pillShape)
            .clickable(onClick = onToggle)
            .padding(vertical = 8.dp)
            .testTag("advanced_radios_header"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(AppStrings.tr(lang, "Advanced radios", "Προηγμένα ραδιόφωνα"), color = p.textPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            Text(
                AppStrings.tr(lang, "Internet relay, long range Bluetooth, Wi-Fi Aware, hotspot portal, ATAK, LoRa and compatibility modes", "Αναμεταδότης Internet, Bluetooth μεγάλης εμβέλειας, Wi-Fi Aware, πύλη hotspot, ATAK, LoRa και λειτουργίες συμβατότητας"),
                color = p.textSecondary,
                fontSize = 11.sp
            )
        }
        Text(if (expanded) AppStrings.tr(lang, "Hide", "Απόκρυψη") else AppStrings.tr(lang, "Show", "Εμφάνιση"), color = tokens.accentSecondary, fontWeight = FontWeight.Bold, fontSize = 12.sp)
    }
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
