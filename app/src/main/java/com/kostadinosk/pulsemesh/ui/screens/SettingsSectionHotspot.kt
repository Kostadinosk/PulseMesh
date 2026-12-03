// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens

import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import com.kostadinosk.pulsemesh.model.ChipsetProfile
import com.kostadinosk.pulsemesh.model.DeviceCatalog
import com.kostadinosk.pulsemesh.model.LocationShareMode
import com.kostadinosk.pulsemesh.model.PhoneModelProfile
import com.kostadinosk.pulsemesh.ui.components.AeroGlossBadgeIcon
import com.kostadinosk.pulsemesh.ui.components.ProMeshRssiChartCard
import com.kostadinosk.pulsemesh.R
import com.kostadinosk.pulsemesh.ui.theme.*
import com.kostadinosk.pulsemesh.util.AppStrings
import com.kostadinosk.pulsemesh.util.AppTheme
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
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (p.isAero) {
                            AeroGlossBadgeIcon(
                                imageVector = Icons.Default.Sensors,
                                accentColor = if (state.isPureOffGridTransport) EmeraldMesh else CyanGateway,
                                contentDescription = "Transport",
                                badgeSize = 30.dp,
                                iconSize = 16.dp,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Sensors,
                                contentDescription = "Transport",
                                tint = if (state.isPureOffGridTransport) EmeraldMesh else CyanGateway,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Transport Network Posture",
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.Bold,
                                color = p.textPrimary
                            )
                        )
                    }

                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(if (state.isPureOffGridTransport) EmeraldMeshDim else CyanGatewayDim)
                            .border(1.dp, if (state.isPureOffGridTransport) EmeraldMesh else CyanGateway, RoundedCornerShape(6.dp))
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = if (state.isPureOffGridTransport) "100% PURE BLUETOOTH" else "HYBRID RELAY",
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = if (state.isPureOffGridTransport) EmeraldMesh else CyanGateway,
                                fontWeight = FontWeight.Bold,
                                fontSize = 9.sp
                            )
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = if (state.isPureOffGridTransport)
                        "Operating in 100% Pure Bluetooth & Wi-Fi Off-Grid Mode (Zero Internet touched). Communicates via 0xCAFE 12B BLE Beacons, Bidirectional BLE GATT (0xCAFF), and Wi-Fi Direct / Swarm Hotspot."
                    else
                        "Operating in Hybrid Mode: Combines BLE 1M/Coded/2M + GATT + Wi-Fi Direct/Hotspot alongside the AES-256-GCM encrypted ntfy.sh HTTPS cloud relay stream.",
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
                            .background(if (!state.isInternetEnabled) EmeraldMesh else p.surfaceVariant)
                            .clickable { if (state.isInternetEnabled) onToggleInternetEnabled() }
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "AIR-GAPPED OFF-GRID",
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
                            .background(if (state.isInternetEnabled) AmberRootBoost else p.surfaceVariant)
                            .clickable { if (!state.isInternetEnabled) onToggleInternetEnabled() }
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "HYBRID (+INTERNET)",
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
                                text = "Enable Internet Capabilities",
                                style = MaterialTheme.typography.titleSmall.copy(
                                    fontWeight = FontWeight.Bold,
                                    color = if (state.isInternetEnabled) AmberRootBoost else p.textPrimary
                                )
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "Allows HTTP/HTTPS hybrid relay and online OpenStreetMap tile downloads. OFF by default for 100% air-gapped radio privacy.",
                                style = MaterialTheme.typography.bodySmall.copy(color = p.textSecondary)
                            )
                        }
                        Switch(
                            checked = state.isInternetEnabled,
                            onCheckedChange = { onToggleInternetEnabled() },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.Black,
                                checkedTrackColor = AmberRootBoost,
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
                        if (state.isHotspotAutoPopupEnabled) CyanGateway.copy(alpha = 0.6f) else p.border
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
                                text = "Auto-Hotspot Connection Popup",
                                style = MaterialTheme.typography.titleSmall.copy(
                                    fontWeight = FontWeight.Bold,
                                    color = if (state.isHotspotAutoPopupEnabled) CyanGateway else p.textPrimary
                                )
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = if (state.isHotspotAutoPopupEnabled) {
                                    "Prompts to auto-join nearby peer Wi-Fi Direct / Swarm Hotspots. Turn OFF to disable hotspot popups and stay on silent BLE."
                                } else {
                                    "Hotspot popups DISABLED. Operating silently on BLE until you manually tap Host or Join Hotspot."
                                },
                                style = MaterialTheme.typography.bodySmall.copy(color = p.textSecondary)
                            )
                        }
                        Switch(
                            checked = state.isHotspotAutoPopupEnabled,
                            onCheckedChange = { onToggleHotspotAutoPopup(it) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.Black,
                                checkedTrackColor = CyanGateway,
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
                        if (state.webPortalStatus.isRunning) EmeraldMesh else CyanGateway.copy(alpha = 0.55f)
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
                                    text = if (isGreek) "HOTSPOT ΠΥΛΗ WEB (HTTP + HTTPS SSL) & QR" else "HOTSPOT WEB PORTAL (HTTP + HTTPS SSL) & QR",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        color = if (state.webPortalStatus.isRunning) EmeraldMesh else CyanGateway,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace
                                    )
                                )
                                Text(
                                    text = if (state.webPortalStatus.isRunning) {
                                        val verifiedStr = when {
                                            state.webPortalStatus.lanSelfTestPassed -> "LAN + LOCAL HTTP 200 OK"
                                            state.webPortalStatus.selfTestPassed -> "LOCAL HTTP 200 OK"
                                            else -> "STARTING"
                                        }
                                        val sslStr = if (state.webPortalStatus.sslEnabled) {
                                            val verified = if (state.webPortalStatus.httpsSelfTestPassed) " ✓" else ""
                                            val err = if (state.webPortalStatus.sslError.isNotBlank()) " [${state.webPortalStatus.sslError}]" else ""
                                            " • SSL :${state.webPortalStatus.httpsPort}$verified$err"
                                        } else ""
                                        "$verifiedStr$sslStr • ${state.webPortalStatus.activeClientCount} linked • ${state.webPortalStatus.requestsServed} hits"
                                    } else if (state.webPortalStatus.bindError.isNotBlank()) {
                                        "Bind error: ${state.webPortalStatus.bindError}"
                                    } else {
                                        "Auto-hosts the PulseMesh Web/iPhone PWA when Local or System Hotspot is active"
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
                                    checkedTrackColor = EmeraldMesh,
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
                                border = androidx.compose.foundation.BorderStroke(1.dp, EmeraldMeshDim),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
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
                                                    color = EmeraldMesh,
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
                                                        color = if (state.webPortalStatus.httpsSelfTestPassed) EmeraldMesh else AmberRootBoost,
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
                                                        color = RedSosAlert,
                                                        fontFamily = FontFamily.Monospace,
                                                        fontSize = 9.sp
                                                    )
                                                )
                                            }
                                            val altLabeled = state.webPortalStatus.labeledReachableUrls.filter { it.first != state.webPortalStatus.portalUrl }
                                            if (altLabeled.isNotEmpty()) {
                                                Text(
                                                    text = "${if (isGreek) "Εναλλ." else "Alt"}: ${altLabeled.joinToString(" • ") { "${it.first} (${it.second})" }}",
                                                    style = MaterialTheme.typography.bodySmall.copy(
                                                        color = CyanGateway,
                                                        fontFamily = FontFamily.Monospace,
                                                        fontSize = 9.sp
                                                    )
                                                )
                                            }
                                            Text(
                                                text = if (isGreek) {
                                                    "Συνδέστε το άλλο τηλέφωνο στο Hotspot Wi-Fi, ανοίξτε το HTTPS :8443 για κλήσεις μικροφώνου (ή HTTP :8080 / QR 2 βημάτων). Απενεργοποιήστε προσωρινά τα δεδομένα 4G/5G στο άλλο κινητό."
                                                } else {
                                                    "Connect the other phone to this Hotspot Wi-Fi, open HTTPS :${state.webPortalStatus.httpsPort} for mic calling (or HTTP :${state.webPortalStatus.port} / 2-step QR). Pause mobile data on the other phone if it stays on 4G/5G."
                                                },
                                                style = MaterialTheme.typography.bodySmall.copy(
                                                    color = p.textSecondary,
                                                    fontSize = 9.sp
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
                                                                "PulseMesh HTTPS Portal URL",
                                                                state.webPortalStatus.httpsPortalUrl
                                                            )
                                                        )
                                                    }
                                                ) {
                                                    Text(if (isGreek) "ΑΝΤΙΓΡ. HTTPS" else "COPY HTTPS", color = AmberRootBoost, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, fontSize = 10.sp)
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
                                                    Text(if (isGreek) "ΑΝΟΙΓΜΑ HTTPS" else "OPEN HTTPS", color = EmeraldMesh, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, fontSize = 10.sp)
                                                }
                                            }
                                            TextButton(
                                                onClick = {
                                                    val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                                                    cm?.setPrimaryClip(
                                                        android.content.ClipData.newPlainText(
                                                            "PulseMesh Web Portal URL",
                                                            state.webPortalStatus.portalUrl
                                                        )
                                                    )
                                                }
                                            ) {
                                                Text(if (isGreek) "ΑΝΤΙΓΡ. HTTP" else "COPY", color = CyanGateway, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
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
                                                Text(if (isGreek) "ΔΟΚΙΜΗ" else "TEST", color = EmeraldMesh, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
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
                                                containerColor = EmeraldMesh,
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
                                                "2-STEP QR CODES",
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
                                            border = androidx.compose.foundation.BorderStroke(1.dp, CyanGateway.copy(alpha = 0.7f)),
                                            shape = RoundedCornerShape(8.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text(
                                                "HOTSPOT SETTINGS",
                                                color = CyanGateway,
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = FontFamily.Monospace,
                                                fontSize = 9.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }

                                    val apkBeamUrl = "${state.webPortalStatus.portalUrl.trimEnd('/')}/download/pulsemesh.apk"
                                    Surface(
                                        color = p.surfaceVariant,
                                        shape = RoundedCornerShape(8.dp),
                                        border = androidx.compose.foundation.BorderStroke(1.dp, CyanGateway.copy(alpha = 0.4f)),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = AppStrings.resolve(context, state.appLanguage, R.string.apk_beaming_title),
                                                    color = CyanGateway,
                                                    fontFamily = FontFamily.Monospace,
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 10.sp
                                                )
                                                Text(
                                                    text = apkBeamUrl,
                                                    color = p.textSecondary,
                                                    fontFamily = FontFamily.Monospace,
                                                    fontSize = 9.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            OutlinedButton(
                                                onClick = {
                                                    val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                                                    cm?.setPrimaryClip(android.content.ClipData.newPlainText("PulseMesh APK Beam URL", apkBeamUrl))
                                                },
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                                modifier = Modifier.testTag("apk_beam_copy_btn")
                                            ) {
                                                Text(
                                                    text = AppStrings.resolve(context, state.appLanguage, R.string.apk_beaming_copy),
                                                    fontSize = 9.sp,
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
                                text = "iPHONE & BROWSER QR JOIN",
                                style = MaterialTheme.typography.titleSmall.copy(
                                    color = EmeraldMesh,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace
                                )
                            )
                        },
                        text = {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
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
                                                if (qrStep == 1) EmeraldMesh else p.border
                                            ),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text("1. JOIN WI-FI", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = if (qrStep == 1) EmeraldMesh else p.textSecondary)
                                        }
                                    }
                                    OutlinedButton(
                                        onClick = { qrStep = 2 },
                                        border = androidx.compose.foundation.BorderStroke(
                                            1.dp,
                                            if (qrStep == 2) CyanGateway else p.border
                                        ),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text("2. OPEN APP", fontSize = 10.sp, fontWeight = FontWeight.Bold, color = if (qrStep == 2) CyanGateway else p.textSecondary)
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
                                            contentDescription = "PulseMesh QR Code",
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .padding(8.dp)
                                        )
                                    }
                                }

                                Text(
                                    text = if (qrStep == 1 && wifiQrBmp != null) {
                                        if (isGreek) {
                                            "Βήμα 1: Στρέψτε την κάμερα για σύνδεση στο Wi-Fi \"${state.hotspotState.ssid}\" (Κωδικός: ${state.hotspotState.passphrase.ifBlank { "Open" }}) και πατήστε Επόμενο."
                                        } else {
                                            "Step 1: Point iPhone Camera here to join Wi-Fi \"${state.hotspotState.ssid}\" (Pass: ${state.hotspotState.passphrase.ifBlank { "Open" }}), then tap Step 2."
                                        }
                                    } else {
                                        if (isGreek) {
                                            "Βήμα 2: Στρέψτε την κάμερα για να ανοίξετε το $activeQrUrl χωρίς προειδοποίηση SSL (ή εγκαταστήστε με 1 πάτημα το Root CA για HTTPS :${state.webPortalStatus.httpsPort})."
                                        } else {
                                            "Step 2: Point iPhone Camera here to open $activeQrUrl with zero SSL warning (inside the portal, use Native Voice Call or tap 1-Tap Root CA for trusted HTTPS :${state.webPortalStatus.httpsPort})."
                                        }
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
                                            border = androidx.compose.foundation.BorderStroke(1.dp, if (!useHttpsForQr) EmeraldMesh else p.border),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text(
                                                text = "HTTP :${state.webPortalStatus.port} (No Warning)",
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = if (!useHttpsForQr) EmeraldMesh else p.textSecondary
                                            )
                                        }
                                        OutlinedButton(
                                            onClick = { useHttpsForQr = true },
                                            border = androidx.compose.foundation.BorderStroke(1.dp, if (useHttpsForQr) CyanGateway else p.border),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text(
                                                text = "HTTPS :${state.webPortalStatus.httpsPort} (SSL)",
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = if (useHttpsForQr) CyanGateway else p.textSecondary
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
                                    colors = ButtonDefaults.buttonColors(containerColor = CyanGateway, contentColor = Color.Black)
                                ) {
                                    Text(if (isGreek) "Επόμενο: QR Πύλης" else "Next: Portal QR", fontWeight = FontWeight.Bold)
                                }
                            } else {
                                Button(
                                    onClick = { showIphoneQrDialog = false },
                                    colors = ButtonDefaults.buttonColors(containerColor = EmeraldMesh, contentColor = Color.Black)
                                ) {
                                    Text(if (isGreek) "Τέλος" else "Done", fontWeight = FontWeight.Bold)
                                }
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showIphoneQrDialog = false }) {
                                Text(if (isGreek) "Κλείσιμο" else "Close", color = p.textSecondary)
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
                        border = androidx.compose.foundation.BorderStroke(1.dp, EmeraldMesh.copy(alpha = 0.5f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "AUTOMATIC MULTI-RADIO MESH",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        color = EmeraldMesh,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace
                                    )
                                )
                                Text(
                                    text = "ACTIVE PEERS: ${state.activePeerCount}",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        color = CyanGateway,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace
                                    )
                                )
                            }
                            Text(
                                text = "BLE 1M/Coded/2M, Wi-Fi Direct DNS-SD, Swarm Hotspot, and LAN UDP/mDNS are managing connections automatically in the background.",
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
                                    text = state.hotspotButtonText,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        color = EmeraldMesh,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold
                                    )
                                )
                                TextButton(onClick = { onPingMeshNow() }) {
                                    Icon(Icons.Default.Sensors, contentDescription = null, tint = EmeraldMesh, modifier = Modifier.size(14.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Ping Peers Now", color = EmeraldMesh, fontSize = 11.sp, fontWeight = FontWeight.Bold)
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
                            if (state.hotspotState.isActive) EmeraldMesh else CyanGateway.copy(alpha = 0.6f)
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
                                        tint = if (state.hotspotState.isActive) EmeraldMesh else CyanGateway,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Column {
                                        Text(
                                            text = "PRO HOTSPOT & WI-FI DIRECT CONTROL",
                                            style = MaterialTheme.typography.labelMedium.copy(
                                                color = if (state.hotspotState.isActive) EmeraldMesh else CyanGateway,
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = FontFamily.Monospace
                                            )
                                        )
                                        Text(
                                            text = "${state.hotspotButtonText} • UDP: 45888 • TCP: 45889",
                                            style = MaterialTheme.typography.bodySmall.copy(
                                                color = p.textSecondary,
                                                fontSize = 9.sp,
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
                                        containerColor = EmeraldMesh,
                                        contentColor = Color.Black
                                    ),
                                    shape = RoundedCornerShape(6.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                    modifier = Modifier
                                        .weight(1f, fill = true)
                                        .widthIn(min = 110.dp)
                                        .heightIn(min = 44.dp)
                                        .testTag("pro_host_hotspot_button")
                                ) {
                                    Icon(Icons.Default.WifiTethering, contentDescription = null, modifier = Modifier.size(14.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("HOST HOTSPOT", fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                                }

                                Button(
                                    onClick = { onJoinHotspot() },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = CyanGateway,
                                        contentColor = Color.Black
                                    ),
                                    shape = RoundedCornerShape(6.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                    modifier = Modifier
                                        .weight(1f, fill = true)
                                        .widthIn(min = 110.dp)
                                        .heightIn(min = 44.dp)
                                        .testTag("pro_join_hotspot_button")
                                ) {
                                    Icon(Icons.Default.WifiFind, contentDescription = null, modifier = Modifier.size(14.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("JOIN HOTSPOT", fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                                }

                                if (state.hotspotState.isActive || state.hotspotButtonText != "HOTSPOT: OFF") {
                                    OutlinedButton(
                                        onClick = { onStopHotspot() },
                                        border = androidx.compose.foundation.BorderStroke(1.dp, RedSosAlert),
                                        shape = RoundedCornerShape(6.dp),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                        modifier = Modifier
                                            .heightIn(min = 44.dp)
                                            .testTag("pro_stop_hotspot_button")
                                    ) {
                                        Text("STOP", color = RedSosAlert, fontSize = 9.sp, maxLines = 1, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace)
                                    }
                                }
                            }

                            if (state.hotspotState.ssid.isNotBlank() || state.hotspotState.isActive) {
                                Surface(
                                    color = p.background,
                                    shape = RoundedCornerShape(6.dp),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, EmeraldMeshDim),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(modifier = Modifier.padding(8.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "SSID: ${state.hotspotState.ssid.ifBlank { "Auto" }}",
                                                style = MaterialTheme.typography.labelSmall.copy(
                                                    color = EmeraldMesh,
                                                    fontWeight = FontWeight.Bold,
                                                    fontFamily = FontFamily.Monospace
                                                )
                                            )
                                            Text(
                                                text = "PASS: ${state.hotspotState.passphrase.ifBlank { "Auto" }}",
                                                style = MaterialTheme.typography.labelSmall.copy(
                                                    color = CyanGateway,
                                                    fontWeight = FontWeight.Bold,
                                                    fontFamily = FontFamily.Monospace
                                                )
                                            )
                                        }
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text(
                                            text = state.hotspotState.statusMessage,
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                color = p.textSecondary,
                                                fontSize = 9.sp
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    com.kostadinosk.pulsemesh.ui.components.GattTwoWayLinkDiagnosticCard(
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
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "TX FRAMES: ${state.txFramesCount}",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        color = EmeraldMesh,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold
                                    )
                                )
                                Text(
                                    text = "RX FRAMES: ${state.rxFramesCount}",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        color = CyanGateway,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold
                                    )
                                )
                                Text(
                                    text = "DTN: ${state.pendingDtnCount}/50",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        color = AmberRootBoost,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold
                                    )
                                )
                            }
                            Text(
                                text = "L1 BLE 1M • L2 BLE Coded LR • L3 BLE 2M • L4 Wi-Fi P2P DNS-SD • L5 NAN • L6 IPv6/mDNS • L7 USB/Eth • L8 eSIM Hybrid",
                                style = MaterialTheme.typography.bodySmall.copy(
                                    color = p.textSecondary,
                                    fontSize = 9.sp,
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
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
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
                    text = "${lState.statusText} • TX:${lState.txFrames} RX:${lState.rxFrames}" +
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
