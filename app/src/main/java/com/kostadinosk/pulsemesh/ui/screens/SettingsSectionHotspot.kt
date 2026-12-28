// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens

import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.ui.components.AeroGlossBadgeIcon
import com.kostadinosk.pulsemesh.R
import com.kostadinosk.pulsemesh.ui.theme.*
import com.kostadinosk.pulsemesh.util.AppStrings
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun ColumnScope.SettingsHotspot(
    state: MeshUiState,
    onPingMeshNow: () -> Unit,
    onToggleInternetEnabled: () -> Unit,
    onHostHotspot: () -> Unit,
    onJoinHotspot: () -> Unit,
    onStopHotspot: () -> Unit,
    onForceGattReDiscovery: () -> Unit,
    onToggleHotspotAutoPopup: (Boolean) -> Unit,
    onToggleWebPortal: () -> Unit,
    onToggleLoraBridge: () -> Unit,
    onSelectLoraProtocol: (com.kostadinosk.pulsemesh.service.LoraProtocol) -> Unit,
    onScanLoraDevices: () -> Unit,
    modifier: Modifier,
    selectedLaneState: MutableState<String>,
) {
    val lang = state.appLanguage
    val p = LocalPulsePalette.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val cardShape = tacticalCardShape(state.isSimpleMode, p.isOriginal, p.isAero)
    val isGreek = state.appLanguage == "el"
    var selectedLane by selectedLaneState
        // -------------------------------------------------------------
        // LANE: HOTSPOT & SSL (TRANSPORT POSTURE, HOTSPOT & HTTP/HTTPS PORTAL)
        // -------------------------------------------------------------
        if (selectedLane == "RADIOS" || selectedLane == "HOTSPOT") {
        ElevatedCard(
            shape = cardShape,
            colors = CardDefaults.elevatedCardColors(containerColor = p.card),
            elevation = CardDefaults.elevatedCardElevation(defaultElevation = 4.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, if (state.isPureOffGridTransport) p.emerald else p.cyan, cardShape)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                InternetShareGuideRow(lang = state.appLanguage, modifier = Modifier.padding(bottom = 8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (p.isAero) {
                            AeroGlossBadgeIcon(
                                imageVector = Icons.Default.Sensors,
                                accentColor = if (state.isPureOffGridTransport) p.emerald else p.cyan,
                                contentDescription = AppStrings.tr(lang, "Transport", "Μεταφορά"),
                                badgeSize = 30.dp,
                                iconSize = 16.dp,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Sensors,
                                contentDescription = AppStrings.tr(lang, "Transport", "Μεταφορά"),
                                tint = if (state.isPureOffGridTransport) p.emerald else p.cyan,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = AppStrings.tr(lang, "Transport Network Posture", "Διαμόρφωση δικτύου μεταφοράς"),
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.Bold,
                                color = p.textPrimary
                            )
                        )
                    }

                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (state.isPureOffGridTransport) p.emeraldDim else p.cyanDim)
                            .border(1.dp, if (state.isPureOffGridTransport) p.emerald else p.cyan, RoundedCornerShape(6.dp))
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = if (state.isPureOffGridTransport) AppStrings.tr(lang, "100% PURE BLUETOOTH", "100% ΚΑΘΑΡΟ BLUETOOTH") else AppStrings.tr(lang, "HYBRID RELAY", "ΥΒΡΙΔΙΚΟΣ ΑΝΑΜΕΤΑΔΟΤΗΣ"),
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = if (state.isPureOffGridTransport) p.emerald else p.cyan,
                                fontWeight = FontWeight.Bold,
                                fontSize = 10.sp
                            )
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = if (state.isPureOffGridTransport)
                        AppStrings.tr(lang, "Operating in 100% Pure Bluetooth & Wi-Fi Off-Grid Mode (Zero Internet touched). Communicates via 0xCAFE 12B BLE Beacons, Bidirectional BLE GATT (0xCAFF), and Wi-Fi Direct / Swarm Hotspot.", "Λειτουργία 100% εκτός δικτύου με Bluetooth και Wi-Fi (καμία χρήση Internet). Επικοινωνεί με φάρους BLE 0xCAFE 12B, αμφίδρομο BLE GATT (0xCAFF) και Wi-Fi Direct / Hotspot σμήνους.")
                    else
                        AppStrings.tr(lang, "Operating in Hybrid Mode: Combines BLE 1M/Coded/2M + GATT + Wi-Fi Direct/Hotspot with the internet relay. Channel messages are encrypted with the channel key, which is public unless you set a team passphrase or scan a team key.", "Υβριδική λειτουργία: συνδυάζει BLE 1M/Coded/2M + GATT + Wi-Fi Direct/Hotspot με τον αναμεταδότη διαδικτύου. Τα μηνύματα του καναλιού κρυπτογραφούνται με το κλειδί του καναλιού, που είναι δημόσιο εκτός αν ορίσετε φράση ομάδας ή σαρώσετε κλειδί ομάδας."),
                    style = MaterialTheme.typography.bodySmall.copy(color = p.textSecondary)
                )

                Spacer(modifier = Modifier.height(12.dp))

                // Transport Switcher Buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (!state.isInternetEnabled) p.emerald else p.surfaceVariant)
                            .clickable { if (state.isInternetEnabled) onToggleInternetEnabled() }
                            .padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = AppStrings.tr(lang, "AIR-GAPPED OFF-GRID", "ΕΚΤΟΣ ΔΙΚΤΥΟΥ (ΑΠΟΜΟΝΩΜΕΝΟ)"),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Bold,
                                color = if (!state.isInternetEnabled) Color.Black else p.textSecondary
                            )
                        )
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (state.isInternetEnabled) p.amber else p.surfaceVariant)
                            .clickable { if (!state.isInternetEnabled) onToggleInternetEnabled() }
                            .padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = AppStrings.tr(lang, "HYBRID (+INTERNET)", "ΥΒΡΙΔΙΚΟ (+INTERNET)"),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontWeight = FontWeight.Bold,
                                color = if (state.isInternetEnabled) Color.Black else p.textSecondary
                            )
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Internet Capabilities Toggle Switch
                Surface(
                    color = p.surfaceVariant,
                    shape = RoundedCornerShape(10.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, p.border),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = AppStrings.tr(lang, "Enable Internet Capabilities", "Ενεργοποίηση λειτουργιών Internet"),
                                style = MaterialTheme.typography.titleSmall.copy(
                                    fontWeight = FontWeight.Bold,
                                    color = if (state.isInternetEnabled) p.amber else p.textPrimary
                                )
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = AppStrings.tr(lang, "Allows HTTP/HTTPS hybrid relay and online OpenStreetMap tile downloads. OFF by default for 100% air-gapped radio privacy.", "Επιτρέπει υβριδική αναμετάδοση HTTP/HTTPS και λήψη πλακιδίων OpenStreetMap. ΚΛΕΙΣΤΟ από προεπιλογή για 100% απομονωμένη ραδιο-ιδιωτικότητα."),
                                style = MaterialTheme.typography.bodySmall.copy(color = p.textSecondary)
                            )
                        }
                        Switch(
                            checked = state.isInternetEnabled || state.hybridAutoOffGrid,
                            onCheckedChange = { onToggleInternetEnabled() },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.Black,
                                checkedTrackColor = p.amber,
                                uncheckedThumbColor = p.textMuted,
                                uncheckedTrackColor = p.card
                            )
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Hotspot Auto-Join Popup Toggle (Allows disabling Hotspot popups permanently)
                Surface(
                    color = p.surfaceVariant,
                    shape = RoundedCornerShape(10.dp),
                    border = androidx.compose.foundation.BorderStroke(
                        1.dp,
                        if (state.isHotspotAutoPopupEnabled) p.cyan.copy(alpha = 0.6f) else p.border
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onToggleHotspotAutoPopup(!state.isHotspotAutoPopupEnabled) }
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = AppStrings.tr(lang, "Auto-Hotspot Connection Popup", "Αναδυόμενο αυτόματης σύνδεσης Hotspot"),
                                style = MaterialTheme.typography.titleSmall.copy(
                                    fontWeight = FontWeight.Bold,
                                    color = if (state.isHotspotAutoPopupEnabled) p.cyan else p.textPrimary
                                )
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = if (state.isHotspotAutoPopupEnabled) {
                                    AppStrings.tr(lang, "Prompts to auto-join nearby peer Wi-Fi Direct / Swarm Hotspots. Turn OFF to disable hotspot popups and stay on silent BLE.", "Προτείνει αυτόματη σύνδεση σε κοντινά Wi-Fi Direct / Hotspot σμήνους. Κλείστε το για να απενεργοποιηθούν τα αναδυόμενα και να μείνετε σε αθόρυβο BLE.")
                                } else {
                                    AppStrings.tr(lang, "Hotspot popups DISABLED. Operating silently on BLE until you manually tap Host or Join Hotspot.", "Τα αναδυόμενα Hotspot είναι ΑΠΕΝΕΡΓΟΠΟΙΗΜΕΝΑ. Λειτουργία αθόρυβα με BLE μέχρι να πατήσετε χειροκίνητα Δημιουργία ή Σύνδεση Hotspot.")
                                },
                                style = MaterialTheme.typography.bodySmall.copy(color = p.textSecondary)
                            )
                        }
                        Switch(
                            checked = state.isHotspotAutoPopupEnabled,
                            onCheckedChange = { onToggleHotspotAutoPopup(it) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.Black,
                                checkedTrackColor = p.cyan,
                                uncheckedThumbColor = p.textMuted,
                                uncheckedTrackColor = p.card
                            ),
                            modifier = Modifier.testTag("toggle_hotspot_popup_switch")
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Wi-Fi Direct Embedded Web Portal & Official iPhone QR Join Card (Visible in both Simple & Pro modes)
                var showIphoneQrDialog by remember { mutableStateOf(false) }
                Surface(
                    color = p.surfaceVariant,
                    shape = RoundedCornerShape(10.dp),
                    border = androidx.compose.foundation.BorderStroke(
                        1.dp,
                        if (state.webPortalStatus.isRunning) p.emerald else p.cyan.copy(alpha = 0.55f)
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = AppStrings.tr(lang, "HOTSPOT WEB PORTAL (HTTP + HTTPS SSL) & QR", "HOTSPOT ΠΥΛΗ WEB (HTTP + HTTPS SSL) & QR"),
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        color = if (state.webPortalStatus.isRunning) p.emerald else p.cyan,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace
                                    )
                                )
                                Text(
                                    text = if (state.webPortalStatus.isRunning) {
                                        val verifiedStr = when {
                                            state.webPortalStatus.lanSelfTestPassed -> AppStrings.tr(lang, "LAN + LOCAL HTTP 200 OK", "LAN + ΤΟΠΙΚΟ HTTP 200 OK")
                                            state.webPortalStatus.selfTestPassed -> AppStrings.tr(lang, "LOCAL HTTP 200 OK", "ΤΟΠΙΚΟ HTTP 200 OK")
                                            else -> AppStrings.tr(lang, "STARTING", "ΕΚΚΙΝΗΣΗ")
                                        }
                                        val sslStr = if (state.webPortalStatus.sslEnabled) {
                                            val verified = if (state.webPortalStatus.httpsSelfTestPassed) " ✓" else ""
                                            val err = if (state.webPortalStatus.sslError.isNotBlank()) " [${state.webPortalStatus.sslError}]" else ""
                                            AppStrings.tr(lang, " • SSL :${state.webPortalStatus.httpsPort}$verified$err", " • SSL :${state.webPortalStatus.httpsPort}$verified$err")
                                        } else ""
                                        AppStrings.tr(lang, "$verifiedStr$sslStr • ${state.webPortalStatus.activeClientCount} linked • ${state.webPortalStatus.requestsServed} hits", "$verifiedStr$sslStr • ${state.webPortalStatus.activeClientCount} συνδεδεμένοι • ${state.webPortalStatus.requestsServed} αιτήματα")
                                    } else if (state.webPortalStatus.bindError.isNotBlank()) {
                                        AppStrings.tr(lang, "Bind error: ${state.webPortalStatus.bindError}", "Σφάλμα θύρας: ${state.webPortalStatus.bindError}")
                                    } else {
                                        AppStrings.tr(lang, "Auto-hosts the PulseMesh Web/iPhone PWA when Local or System Hotspot is active", "Φιλοξενεί αυτόματα το PulseMesh Web/iPhone PWA όταν είναι ενεργό το τοπικό ή το συστημικό Hotspot")
                                    },
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        color = p.textSecondary,
                                        fontSize = 10.sp
                                    )
                                )
                            }
                            Switch(
                                checked = state.webPortalStatus.isRunning,
                                onCheckedChange = { onToggleWebPortal() },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.Black,
                                    checkedTrackColor = p.emerald,
                                    uncheckedThumbColor = p.textMuted,
                                    uncheckedTrackColor = p.card
                                ),
                                modifier = Modifier.testTag("toggle_web_portal_switch")
                            )
                        }

                        if (state.webPortalStatus.isRunning && state.webPortalStatus.portalUrl.isNotBlank()) {
                            Surface(
                                color = p.background,
                                shape = RoundedCornerShape(8.dp),
                                border = androidx.compose.foundation.BorderStroke(1.dp, p.emeraldDim),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            val primaryLabel = state.webPortalStatus.labeledReachableUrls
                                                .firstOrNull { it.first == state.webPortalStatus.portalUrl }?.second
                                            Text(
                                                text = if (!primaryLabel.isNullOrBlank()) {
                                                    "${state.webPortalStatus.portalUrl}  [$primaryLabel]"
                                                } else {
                                                    state.webPortalStatus.portalUrl
                                                },
                                                style = MaterialTheme.typography.labelMedium.copy(
                                                    color = p.emerald,
                                                    fontWeight = FontWeight.Bold,
                                                    fontFamily = FontFamily.Monospace
                                                )
                                            )
                                            if (state.webPortalStatus.sslEnabled && state.webPortalStatus.httpsPortalUrl.isNotBlank()) {
                                                Text(
                                                    text = if (state.webPortalStatus.httpsSelfTestPassed) {
                                                        "🔒 HTTPS SSL ✓: ${state.webPortalStatus.httpsPortalUrl}"
                                                    } else {
                                                        "🔒 HTTPS SSL: ${state.webPortalStatus.httpsPortalUrl}"
                                                    },
                                                    style = MaterialTheme.typography.labelSmall.copy(
                                                        color = if (state.webPortalStatus.httpsSelfTestPassed) p.emerald else p.amber,
                                                        fontWeight = FontWeight.Bold,
                                                        fontFamily = FontFamily.Monospace,
                                                        fontSize = 10.sp
                                                    ),
                                                    modifier = Modifier.testTag("hotspot_https_url_text")
                                                )
                                            }
                                            if (state.webPortalStatus.sslError.isNotBlank()) {
                                                Text(
                                                    text = "⚠ SSL: ${state.webPortalStatus.sslError}",
                                                    style = MaterialTheme.typography.bodySmall.copy(
                                                        color = p.red,
                                                        fontFamily = FontFamily.Monospace,
                                                        fontSize = 10.sp
                                                    )
                                                )
                                            }
                                            val altLabeled = state.webPortalStatus.labeledReachableUrls.filter { it.first != state.webPortalStatus.portalUrl }
                                            if (altLabeled.isNotEmpty()) {
                                                Text(
                                                    text = "${AppStrings.tr(lang, "Alt", "Εναλλ.")}: ${altLabeled.joinToString(" • ") { "${it.first} (${it.second})" }}",
                                                    style = MaterialTheme.typography.bodySmall.copy(
                                                        color = p.cyan,
                                                        fontFamily = FontFamily.Monospace,
                                                        fontSize = 10.sp
                                                    )
                                                )
                                            }
                                            Text(
                                                text = AppStrings.tr(lang, "Connect the other phone to this Hotspot Wi-Fi, open HTTPS :${state.webPortalStatus.httpsPort} for mic calling (or HTTP :${state.webPortalStatus.port} / 2-step QR). Pause mobile data on the other phone if it stays on 4G/5G.", "Συνδέστε το άλλο τηλέφωνο στο Hotspot Wi-Fi, ανοίξτε το HTTPS :${state.webPortalStatus.httpsPort} για κλήσεις μικροφώνου (ή HTTP :${state.webPortalStatus.port} / QR 2 βημάτων). Απενεργοποιήστε προσωρινά τα δεδομένα 4G/5G στο άλλο κινητό."),
                                                style = MaterialTheme.typography.bodySmall.copy(
                                                    color = p.textSecondary,
                                                    fontSize = 10.sp
                                                )
                                            )
                                        }
                                        Column(horizontalAlignment = Alignment.End) {
                                            val hasHttpsUrl = state.webPortalStatus.sslEnabled && state.webPortalStatus.httpsPortalUrl.isNotBlank()
                                            if (hasHttpsUrl) {
                                                TextButton(
                                                    onClick = {
                                                        val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                                                        cm?.setPrimaryClip(
                                                            android.content.ClipData.newPlainText(
                                                                AppStrings.tr(lang, "PulseMesh HTTPS Portal URL", "Διεύθυνση πύλης HTTPS PulseMesh"),
                                                                state.webPortalStatus.httpsPortalUrl
                                                            )
                                                        )
                                                    }
                                                ) {
                                                    Text(AppStrings.tr(lang, "COPY HTTPS", "ΑΝΤΙΓΡ. HTTPS"), color = p.amber, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, fontSize = 10.sp)
                                                }
                                                TextButton(
                                                    onClick = {
                                                        runCatching {
                                                            val intent = android.content.Intent(
                                                                android.content.Intent.ACTION_VIEW,
                                                                android.net.Uri.parse(state.webPortalStatus.httpsPortalUrl)
                                                            )
                                                            context.startActivity(intent)
                                                        }
                                                    }
                                                ) {
                                                    Text(AppStrings.tr(lang, "OPEN HTTPS", "ΑΝΟΙΓΜΑ HTTPS"), color = p.emerald, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, fontSize = 10.sp)
                                                }
                                            }
                                            TextButton(
                                                onClick = {
                                                    val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                                                    cm?.setPrimaryClip(
                                                        android.content.ClipData.newPlainText(
                                                            AppStrings.tr(lang, "PulseMesh Web Portal URL", "Διεύθυνση διαδικτυακής πύλης PulseMesh"),
                                                            state.webPortalStatus.portalUrl
                                                        )
                                                    )
                                                }
                                            ) {
                                                Text(AppStrings.tr(lang, "COPY", "ΑΝΤΙΓΡ. HTTP"), color = p.cyan, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                                            }
                                            TextButton(
                                                onClick = {
                                                    runCatching {
                                                        val intent = android.content.Intent(
                                                            android.content.Intent.ACTION_VIEW,
                                                            android.net.Uri.parse(state.webPortalStatus.portalUrl)
                                                        )
                                                        context.startActivity(intent)
                                                    }
                                                }
                                            ) {
                                                Text(AppStrings.tr(lang, "TEST", "ΔΟΚΙΜΗ"), color = p.emerald, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
                                            }
                                        }
                                    }

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Button(
                                            onClick = { showIphoneQrDialog = true },
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = p.emerald,
                                                contentColor = Color.Black
                                            ),
                                            shape = RoundedCornerShape(8.dp),
                                            modifier = Modifier
                                                .weight(1.4f)
                                                .testTag("show_iphone_qr_button")
                                        ) {
                                            Icon(Icons.Default.QrCode2, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                AppStrings.tr(lang, "2-STEP QR CODES", "QR ΣΕ 2 ΒΗΜΑΤΑ"),
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = FontFamily.Monospace,
                                                fontSize = 10.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        OutlinedButton(
                                            onClick = {
                                                runCatching {
                                                    val tetherIntent = android.content.Intent(android.content.Intent.ACTION_MAIN).apply {
                                                        setClassName("com.android.settings", "com.android.settings.TetherSettings")
                                                    }
                                                    context.startActivity(tetherIntent)
                                                }.onFailure {
                                                    runCatching {
                                                        context.startActivity(android.content.Intent(android.provider.Settings.ACTION_WIRELESS_SETTINGS))
                                                    }
                                                }
                                            },
                                            border = androidx.compose.foundation.BorderStroke(1.dp, p.cyan.copy(alpha = 0.7f)),
                                            shape = RoundedCornerShape(8.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text(
                                                AppStrings.tr(lang, "HOTSPOT SETTINGS", "ΡΥΘΜΙΣΕΙΣ HOTSPOT"),
                                                color = p.cyan,
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = FontFamily.Monospace,
                                                fontSize = 10.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }

                                    val apkBeamUrl = "${state.webPortalStatus.portalUrl.trimEnd('/')}/download/pulsemesh.apk"
                                    Surface(
                                        color = p.surfaceVariant,
                                        shape = RoundedCornerShape(8.dp),
                                        border = androidx.compose.foundation.BorderStroke(1.dp, p.cyan.copy(alpha = 0.4f)),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = AppStrings.resolve(context, state.appLanguage, R.string.apk_beaming_title),
                                                    color = p.cyan,
                                                    fontFamily = FontFamily.Monospace,
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 10.sp
                                                )
                                                Text(
                                                    text = apkBeamUrl,
                                                    color = p.textSecondary,
                                                    fontFamily = FontFamily.Monospace,
                                                    fontSize = 10.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            OutlinedButton(
                                                onClick = {
                                                    val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                                                    cm?.setPrimaryClip(android.content.ClipData.newPlainText(AppStrings.tr(lang, "PulseMesh APK Beam URL", "Διεύθυνση μεταφοράς APK PulseMesh"), apkBeamUrl))
                                                },
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                                modifier = Modifier.testTag("apk_beam_copy_btn")
                                            ) {
                                                Text(
                                                    text = AppStrings.resolve(context, state.appLanguage, R.string.apk_beaming_copy),
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (showIphoneQrDialog && state.webPortalStatus.portalUrl.isNotBlank()) {
                    val hasWifiCreds = state.hotspotState.ssid.isNotBlank()
                    val wifiPayload = remember(state.hotspotState.ssid, state.hotspotState.passphrase) {
                        if (hasWifiCreds) {
                            com.kostadinosk.pulsemesh.util.QrCodeGenerator.buildWifiJoinPayload(
                                state.hotspotState.ssid,
                                state.hotspotState.passphrase
                            )
                        } else ""
                    }
                    val wifiQrBmp = remember(wifiPayload) {
                        if (wifiPayload.isNotBlank()) {
                            com.kostadinosk.pulsemesh.util.QrCodeGenerator.generateBitmap(wifiPayload, 360)?.asImageBitmap()
                        } else null
                    }
                    val defaultQrUrl = remember(
                        state.webPortalStatus.portalUrl
                    ) {
                        state.webPortalStatus.portalUrl
                    }
                    var useHttpsForQr by remember(defaultQrUrl) {
                        mutableStateOf(false)
                    }
                    val activeQrUrl = if (useHttpsForQr && state.webPortalStatus.httpsPortalUrl.isNotBlank()) {
                        state.webPortalStatus.httpsPortalUrl
                    } else {
                        state.webPortalStatus.portalUrl
                    }
                    val urlQrBmp = remember(activeQrUrl) {
                        com.kostadinosk.pulsemesh.util.QrCodeGenerator.generateBitmap(activeQrUrl, 360)?.asImageBitmap()
                    }
                    var qrStep by remember { mutableStateOf(if (wifiQrBmp != null) 1 else 2) }

                    AlertDialog(
                        onDismissRequest = { showIphoneQrDialog = false },
                        containerColor = p.card,
                        title = {
                            Text(
                                text = AppStrings.tr(lang, "iPHONE & BROWSER QR JOIN", "ΣΥΝΔΕΣΗ iPHONE & BROWSER ΜΕ QR"),
                                style = MaterialTheme.typography.titleSmall.copy(
                                    color = p.emerald,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace
                                )
                            )
                        },
                        text = {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    if (wifiQrBmp != null) {
                                        OutlinedButton(
                                            onClick = { qrStep = 1 },
                                            border = androidx.compose.foundation.BorderStroke(
                                                1.dp,
                                                if (qrStep == 1) p.emerald else p.border
                                            ),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text(AppStrings.tr(lang, "1. JOIN WI-FI", "1. ΣΥΝΔΕΣΗ WI-FI"), fontSize = 10.sp, fontWeight = FontWeight.Bold, color = if (qrStep == 1) p.emerald else p.textSecondary)
                                        }
                                    }
                                    OutlinedButton(
                                        onClick = { qrStep = 2 },
                                        border = androidx.compose.foundation.BorderStroke(
                                            1.dp,
                                            if (qrStep == 2) p.cyan else p.border
                                        ),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text(AppStrings.tr(lang, "2. OPEN APP", "2. ΑΝΟΙΓΜΑ ΕΦΑΡΜΟΓΗΣ"), fontSize = 10.sp, fontWeight = FontWeight.Bold, color = if (qrStep == 2) p.cyan else p.textSecondary)
                                    }
                                }

                                val activeBmp = if (qrStep == 1 && wifiQrBmp != null) wifiQrBmp else urlQrBmp
                                if (activeBmp != null) {
                                    Surface(
                                        color = Color.White,
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.size(220.dp)
                                    ) {
                                        androidx.compose.foundation.Image(
                                            bitmap = activeBmp,
                                            contentDescription = AppStrings.tr(lang, "PulseMesh QR Code", "Κωδικός QR PulseMesh"),
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .padding(8.dp)
                                        )
                                    }
                                }

                                Text(
                                    text = if (qrStep == 1 && wifiQrBmp != null) {
                                        AppStrings.tr(lang, "Step 1: Point iPhone Camera here to join Wi-Fi \"${state.hotspotState.ssid}\" (Pass: ${state.hotspotState.passphrase.ifBlank { "Open" }}), then tap Step 2.", "Βήμα 1: Στρέψτε την κάμερα για σύνδεση στο Wi-Fi \"${state.hotspotState.ssid}\" (Κωδικός: ${state.hotspotState.passphrase.ifBlank { "Open" }}) και πατήστε Επόμενο.")
                                    } else {
                                        AppStrings.tr(lang, "Step 2: Point iPhone Camera here to open $activeQrUrl with zero SSL warning (inside the portal, use Native Voice Call or tap 1-Tap Root CA for trusted HTTPS :${state.webPortalStatus.httpsPort}).", "Βήμα 2: Στρέψτε την κάμερα για να ανοίξετε το $activeQrUrl χωρίς καμία προειδοποίηση SSL (μέσα στην πύλη, χρησιμοποιήστε το Native Voice Call ή πατήστε 1-Tap Root CA για αξιόπιστο HTTPS :${state.webPortalStatus.httpsPort}).")
                                    },
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        color = p.textSecondary,
                                        fontSize = 11.sp
                                    )
                                )
                                if (qrStep != 1 && state.webPortalStatus.sslEnabled && state.webPortalStatus.httpsPortalUrl.isNotBlank()) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        OutlinedButton(
                                            onClick = { useHttpsForQr = false },
                                            border = androidx.compose.foundation.BorderStroke(1.dp, if (!useHttpsForQr) p.emerald else p.border),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text(
                                                text = AppStrings.tr(lang, "HTTP :${state.webPortalStatus.port} (No Warning)", "HTTP :${state.webPortalStatus.port} (χωρίς προειδοποίηση)"),
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = if (!useHttpsForQr) p.emerald else p.textSecondary
                                            )
                                        }
                                        OutlinedButton(
                                            onClick = { useHttpsForQr = true },
                                            border = androidx.compose.foundation.BorderStroke(1.dp, if (useHttpsForQr) p.cyan else p.border),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text(
                                                text = "HTTPS :${state.webPortalStatus.httpsPort} (SSL)",
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = if (useHttpsForQr) p.cyan else p.textSecondary
                                            )
                                        }
                                    }
                                }
                            }
                        },
                        confirmButton = {
                            if (qrStep == 1 && wifiQrBmp != null) {
                                Button(
                                    onClick = { qrStep = 2 },
                                    colors = ButtonDefaults.buttonColors(containerColor = p.cyan, contentColor = Color.Black)
                                ) {
                                    Text(AppStrings.tr(lang, "Next: Portal QR", "Επόμενο: QR Πύλης"), fontWeight = FontWeight.Bold)
                                }
                            } else {
                                Button(
                                    onClick = { showIphoneQrDialog = false },
                                    colors = ButtonDefaults.buttonColors(containerColor = p.emerald, contentColor = Color.Black)
                                ) {
                                    Text(AppStrings.tr(lang, "Done", "Τέλος"), fontWeight = FontWeight.Bold)
                                }
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showIphoneQrDialog = false }) {
                                Text(AppStrings.tr(lang, "Close", "Κλείσιμο"), color = p.textSecondary)
                            }
                        }
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                if (state.isSimpleMode) {
                    // Streamlined Easy Mode Auto-Connection Status Summary
                    Surface(
                        color = p.surfaceVariant,
                        shape = RoundedCornerShape(10.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, p.emerald.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = AppStrings.tr(lang, "AUTOMATIC MULTI-RADIO MESH", "ΑΥΤΟΜΑΤΟ MESH ΠΟΛΛΩΝ ΡΑΔΙΟΦΩΝΩΝ"),
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        color = p.emerald,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace
                                    )
                                )
                                Text(
                                    text = AppStrings.tr(lang, "ACTIVE PEERS: ${state.activePeerCount}", "ΕΝΕΡΓΟΙ ΚΟΜΒΟΙ: ${state.activePeerCount}"),
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        color = p.cyan,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace
                                    )
                                )
                            }
                            Text(
                                text = AppStrings.tr(lang, "BLE 1M/Coded/2M, Wi-Fi Direct DNS-SD, Swarm Hotspot, and LAN UDP/mDNS are managing connections automatically in the background.", "Τα BLE 1M/Coded/2M, Wi-Fi Direct DNS-SD, Hotspot σμήνους και LAN UDP/mDNS διαχειρίζονται αυτόματα τις συνδέσεις στο παρασκήνιο."),
                                style = MaterialTheme.typography.bodySmall.copy(
                                    color = p.textSecondary,
                                    fontSize = 11.sp
                                )
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = com.kostadinosk.pulsemesh.util.AppStrings.status(state.appLanguage, state.hotspotButtonText),
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        color = p.emerald,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold
                                    )
                                )
                                TextButton(onClick = { onPingMeshNow() }) {
                                    Icon(Icons.Default.Sensors, contentDescription = null, tint = p.emerald, modifier = Modifier.size(14.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(AppStrings.tr(lang, "Ping Peers Now", "Ping κόμβων τώρα"), color = p.emerald, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                } else {
                    // Pro Mode Sub-Menu: Separate Host Hotspot / Join Hotspot Controls + Full RF Diagnostics
                    Surface(
                        color = p.surfaceVariant,
                        shape = RoundedCornerShape(10.dp),
                        border = androidx.compose.foundation.BorderStroke(
                            1.dp,
                            if (state.hotspotState.isActive) p.emerald else p.cyan.copy(alpha = 0.6f)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Default.WifiTethering,
                                        contentDescription = "Hotspot",
                                        tint = if (state.hotspotState.isActive) p.emerald else p.cyan,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Column {
                                        Text(
                                            text = AppStrings.tr(lang, "PRO HOTSPOT & WI-FI DIRECT CONTROL", "ΕΛΕΓΧΟΣ PRO HOTSPOT ΚΑΙ WI-FI DIRECT"),
                                            style = MaterialTheme.typography.labelMedium.copy(
                                                color = if (state.hotspotState.isActive) p.emerald else p.cyan,
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = FontFamily.Monospace
                                            )
                                        )
                                        Text(
                                            text = "${com.kostadinosk.pulsemesh.util.AppStrings.status(state.appLanguage, state.hotspotButtonText)} • UDP: 45888 • TCP: 45889",
                                            style = MaterialTheme.typography.bodySmall.copy(
                                                color = p.textSecondary,
                                                fontSize = 10.sp,
                                                fontFamily = FontFamily.Monospace
                                            )
                                        )
                                    }
                                }
                            }

                            // Separate HOST HOTSPOT, JOIN HOTSPOT, and STOP buttons (Never conflict!)
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = { onHostHotspot() },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = p.emerald,
                                        contentColor = Color.Black
                                    ),
                                    shape = RoundedCornerShape(6.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                    modifier = Modifier
                                        .weight(1f, fill = true)
                                        .widthIn(min = 110.dp)
                                        .heightIn(min = 44.dp)
                                        .testTag("pro_host_hotspot_button")
                                ) {
                                    Icon(Icons.Default.WifiTethering, contentDescription = null, modifier = Modifier.size(14.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(AppStrings.tr(lang, "HOST HOTSPOT", "ΔΗΜΙΟΥΡΓΙΑ HOTSPOT"), fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                                }

                                Button(
                                    onClick = { onJoinHotspot() },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = p.cyan,
                                        contentColor = Color.Black
                                    ),
                                    shape = RoundedCornerShape(6.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                    modifier = Modifier
                                        .weight(1f, fill = true)
                                        .widthIn(min = 110.dp)
                                        .heightIn(min = 44.dp)
                                        .testTag("pro_join_hotspot_button")
                                ) {
                                    Icon(Icons.Default.WifiFind, contentDescription = null, modifier = Modifier.size(14.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(AppStrings.tr(lang, "JOIN HOTSPOT", "ΣΥΝΔΕΣΗ ΣΕ HOTSPOT"), fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                                }

                                if (state.hotspotState.isActive || state.hotspotButtonText != "HOTSPOT: OFF") {
                                    OutlinedButton(
                                        onClick = { onStopHotspot() },
                                        border = androidx.compose.foundation.BorderStroke(1.dp, p.red),
                                        shape = RoundedCornerShape(6.dp),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                        modifier = Modifier
                                            .heightIn(min = 44.dp)
                                            .testTag("pro_stop_hotspot_button")
                                    ) {
                                        Text(AppStrings.tr(lang, "STOP", "ΔΙΑΚΟΠΗ"), color = p.red, fontSize = 10.sp, maxLines = 1, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                                    }
                                }
                            }

                            if (state.hotspotState.ssid.isNotBlank() || state.hotspotState.isActive) {
                                Surface(
                                    color = p.background,
                                    shape = RoundedCornerShape(6.dp),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, p.emeraldDim),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(modifier = Modifier.padding(8.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = AppStrings.tr(lang, "SSID: ${state.hotspotState.ssid.ifBlank { "Auto" }}", "SSID: ${state.hotspotState.ssid.ifBlank { "Αυτόματο" }}"),
                                                style = MaterialTheme.typography.labelSmall.copy(
                                                    color = p.emerald,
                                                    fontWeight = FontWeight.Bold,
                                                    fontFamily = FontFamily.Monospace
                                                )
                                            )
                                            Text(
                                                text = AppStrings.tr(lang, "PASS: ${state.hotspotState.passphrase.ifBlank { "Auto" }}", "ΚΩΔ: ${state.hotspotState.passphrase.ifBlank { "Αυτόματο" }}"),
                                                style = MaterialTheme.typography.labelSmall.copy(
                                                    color = p.cyan,
                                                    fontWeight = FontWeight.Bold,
                                                    fontFamily = FontFamily.Monospace
                                                )
                                            )
                                        }
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text(
                                            text = com.kostadinosk.pulsemesh.util.AppStrings.status(state.appLanguage, state.hotspotState.statusMessage),
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                color = p.textSecondary,
                                                fontSize = 10.sp
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    com.kostadinosk.pulsemesh.ui.components.GattTwoWayLinkDiagnosticCard(
                        lang = lang,
                        connectedServerDevices = state.connectedServerDeviceAddresses,
                        connectedGattClients = state.connectedGattClientAddresses,
                        isTwoWaySymmetric = state.isTwoWayGattSymmetric,
                        onForceReDiscovery = onForceGattReDiscovery
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    // Live Frame Telemetry Counters & Multi-Layer Omni Summary
                    Surface(
                        color = p.surfaceVariant,
                        shape = RoundedCornerShape(8.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, p.border),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = AppStrings.tr(lang, "TX FRAMES: ${state.txFramesCount}", "ΠΛΑΙΣΙΑ TX: ${state.txFramesCount}"),
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        color = p.emerald,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold
                                    )
                                )
                                Text(
                                    text = AppStrings.tr(lang, "RX FRAMES: ${state.rxFramesCount}", "ΠΛΑΙΣΙΑ RX: ${state.rxFramesCount}"),
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        color = p.cyan,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold
                                    )
                                )
                                Text(
                                    text = "DTN: ${state.pendingDtnCount}/50",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        color = p.amber,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold
                                    )
                                )
                            }
                            Text(
                                text = "L1 BLE 1M • L2 BLE Coded LR • L3 BLE 2M • L4 Wi-Fi P2P DNS-SD • L5 NAN • L6 IPv6/mDNS • L7 USB/Eth • L8 eSIM Hybrid",
                                style = MaterialTheme.typography.bodySmall.copy(
                                    color = p.textSecondary,
                                    fontSize = 10.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            )
                        }
                    }
                }
            }
        }
        ElevatedCard(
            shape = cardShape,
            colors = CardDefaults.elevatedCardColors(containerColor = p.card),
            elevation = CardDefaults.elevatedCardElevation(defaultElevation = 4.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, if (state.loraBridgeState.isConnected) p.emerald else p.border, cardShape)
                .testTag("lora_bridge_card")
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = AppStrings.resolve(context, state.appLanguage, R.string.lora_bridge_title),
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold,
                        color = if (state.loraBridgeState.isConnected) p.emerald else p.cyan
                    )
                )
                Text(
                    text = AppStrings.resolve(context, state.appLanguage, R.string.lora_bridge_subtitle),
                    style = MaterialTheme.typography.bodySmall.copy(color = p.textSecondary)
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    com.kostadinosk.pulsemesh.service.LoraProtocol.entries.forEach { proto ->
                        val selected = state.loraBridgeState.protocol == proto
                        FilterChip(
                            selected = selected,
                            onClick = { onSelectLoraProtocol(proto) },
                            label = { Text(proto.name, fontSize = 9.5.sp, fontWeight = FontWeight.Bold) },
                            modifier = Modifier.testTag("lora_proto_${proto.name.lowercase()}")
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = onToggleLoraBridge,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (state.loraBridgeState.isConnected || state.loraBridgeState.isEnabled) p.red else p.emerald,
                            contentColor = if (state.loraBridgeState.isConnected || state.loraBridgeState.isEnabled) Color.White else Color.Black
                        ),
                        modifier = Modifier.weight(1f).testTag("lora_connect_btn")
                    ) {
                        Text(
                            text = AppStrings.resolve(
                                context,
                                state.appLanguage,
                                if (state.loraBridgeState.isConnected || state.loraBridgeState.isEnabled) R.string.lora_disconnect else R.string.lora_connect_usb_ble
                            ),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    OutlinedButton(
                        onClick = onScanLoraDevices,
                        modifier = Modifier.testTag("lora_rescan_btn")
                    ) {
                        Text(
                            text = AppStrings.resolve(context, state.appLanguage, R.string.lora_rescan),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                val lState = state.loraBridgeState
                Text(
                    text = "${com.kostadinosk.pulsemesh.util.AppStrings.status(state.appLanguage, lState.statusText)} • TX:${lState.txFrames} RX:${lState.rxFrames}" +
                        (lState.lastRssiDbm?.let { " • RSSI:${it}dBm" } ?: "") +
                        (lState.lastSnrDb?.let { " • SNR:${it}dB" } ?: ""),
                    color = p.textSecondary,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp
                )
            }
        }
        } // end selectedLane == "HOTSPOT"

}
