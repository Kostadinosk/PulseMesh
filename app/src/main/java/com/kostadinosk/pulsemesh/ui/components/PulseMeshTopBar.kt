// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.components

import com.kostadinosk.pulsemesh.util.AppStrings.tr
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.ui.theme.LocalGlassTokens
import com.kostadinosk.pulsemesh.ui.theme.LocalPulseTokens
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.ui.theme.ChatLook
import com.kostadinosk.pulsemesh.ui.theme.chatLook
import com.kostadinosk.pulsemesh.ui.theme.danger
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import com.kostadinosk.pulsemesh.util.AppStrings
import com.kostadinosk.pulsemesh.util.ThemeBrightness
import com.kostadinosk.pulsemesh.util.ThemePreset
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin

enum class TopBarMode {
    /** Status pill, connect hub and SOS, on the Map, Calls and Settings tabs. */
    STANDARD,
    /** The title of the chat list with search and SOS, and who is in reach. Connect & Share is under "New chat". */
    CHAT_LIST,
    /** Where the screen has its own header: only the SOS warning and missing permissions show here. */
    WARNINGS_ONLY
}

/**
 * PulseMesh v2.0 Compact 1-Row Practical Top Bar:
 * - Left: Interactive Mesh Status Pill (live transport dot, callsign/mode, peer count -> taps open Telemetry Drawer)
 * - Right: Permissions button (only when missing), 1-tap Connect & Share QR button, and SOS Emergency Kit trigger
 * - Bottom: Subtle 3dp signal-reactive mesh heartbeat ribbon
 */
@Composable
fun PulseMeshTopBar(
    state: MeshUiState,
    onToggleSimpleMode: () -> Unit = {},
    onToggleTransportMode: () -> Unit = {},
    onRequestPermissions: () -> Unit = {},
    onOpenSetupWizard: () -> Unit = {},
    onToggleSos: () -> Unit = {},
    onDismissIncomingSos: () -> Unit = {},
    onAutoConnectHotspot: () -> Unit = {},
    onOpenTelemetryDrawer: () -> Unit = onToggleTransportMode,
    onOpenConnectHub: () -> Unit = onAutoConnectHotspot,
    onOpenSosDrawer: () -> Unit = onToggleSos,
    modifier: Modifier = Modifier,
    mode: TopBarMode = TopBarMode.STANDARD,
    onSearch: (() -> Unit)? = null,
    isSearchOpen: Boolean = false,
    bluetoothOff: Boolean = false,
    onTurnOnBluetooth: () -> Unit = {}
) {
    val tokens = LocalPulseTokens.current
    val glass = LocalGlassTokens.current
    val p = tokens.palette

    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (mode != TopBarMode.STANDARD) {
                    Modifier
                } else if (p.isLiquidGlass && !glass.reduceTransparency) {
                    val topGloss = glass.specularHighlight
                    val baseGlass = p.topBarBg
                    val rimLine = glass.glassBorderLight
                    Modifier
                        .background(Brush.verticalGradient(listOf(topGloss, baseGlass)))
                        .drawBehind {
                            drawLine(
                                color = rimLine,
                                start = Offset(0f, size.height - 1f),
                                end = Offset(size.width, size.height - 1f),
                                strokeWidth = 1.dp.toPx()
                            )
                        }
                } else {
                    Modifier.background(p.topBarBg)
                }
            )
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
    ) {
        val showSosBanner = state.isSosActive || state.incomingSosAlert.isNotBlank()
        if (showSosBanner) {
            val sosTransition = rememberInfiniteTransition(label = "sos_strobe")
            val sosPulse by sosTransition.animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 480, easing = LinearEasing),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "sos_flash"
            )
            val strobeBg = Color(
                red = 0.78f + 0.22f * sosPulse,
                green = 0.04f + 0.10f * sosPulse,
                blue = 0.14f + 0.08f * sosPulse,
                alpha = 1f
            )
            val bannerText = when {
                state.isSosActive && state.incomingSosAlert.isNotBlank() ->
                    AppStrings.tr(state.appLanguage, "SOS ACTIVE • ${state.incomingSosAlert}", "ΕΝΕΡΓΟ SOS • ${state.incomingSosAlert}")
                state.incomingSosAlert.isNotBlank() ->
                    AppStrings.tr(state.appLanguage, "EMERGENCY ${state.incomingSosAlert}", "ΕΚΤΑΚΤΟ ${state.incomingSosAlert}")
                else ->
                    AppStrings.tr(state.appLanguage, "SOS DISTRESS BEACON BROADCASTING", "ΕΚΠΟΜΠΗ ΣΗΜΑΤΟΣ ΚΙΝΔΥΝΟΥ SOS")
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp)
                    .background(strobeBg)
                    .clickable {
                        if (state.isSosActive) onOpenSosDrawer() else onDismissIncomingSos()
                    }
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .testTag("top_bar_sos_banner"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = "SOS",
                        tint = Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = bannerText,
                        color = Color.White,
                        fontFamily = tokens.labelFontFamily,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = if (state.isSosActive) AppStrings.tr(state.appLanguage, "MANAGE", "ΕΛΕΓΧΟΣ") else AppStrings.tr(state.appLanguage, "DISMISS", "ΚΛΕΙΣΙΜΟ"),
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 10.sp
                )
            }
        }

        val relayConfigured = state.usernameRelayUrl.isNotBlank()
        val statusColor = when {
            state.isSosActive -> tokens.statusDanger
            state.isInternetEnabled && !relayConfigured -> tokens.statusWarning
            state.isInternetEnabled && state.claimedUsername.isBlank() -> tokens.statusWarning
            state.isInternetEnabled -> tokens.statusMesh
            state.activePeerCount > 0 -> tokens.statusOnline
            else -> tokens.statusWarning
        }
        val modeLabel = when {
            state.isInternetEnabled && !relayConfigured -> AppStrings.tr(state.appLanguage, "Relay: Not set", "Relay: Χωρίς ρυθμ.")
            state.isInternetEnabled && state.claimedUsername.isBlank() -> AppStrings.tr(state.appLanguage, "Hybrid: set @username", "Hybrid: ορίστε @username")
            state.isInternetEnabled -> AppStrings.tr(state.appLanguage, "Hybrid", "Υβριδικό")
            state.webPortalStatus.isRunning -> AppStrings.tr(state.appLanguage, "Hotspot", "Hotspot")
            else -> AppStrings.tr(state.appLanguage, "Off-Grid", "Εκτός Δικτ.")
        }

        // Interactive Mesh Status Pill -> Opens Tap-to-Expand Telemetry Drawer
        val peopleText = if (state.activePeerCount == 1) {
            AppStrings.tr(state.appLanguage, "Nearby: 1 person", "Κοντά: 1 άτομο")
        } else {
            AppStrings.tr(state.appLanguage, "Nearby: ${state.activePeerCount} people", "Κοντά: ${state.activePeerCount} άτομα")
        }
        val batterySegment = if (tokens.showHudTelemetryBadges) {
            " • ${AppStrings.tr(state.appLanguage, "Battery", "Μπατ.")} ${state.realBatteryPercent}%"
        } else ""
        // Who is nearby and how, opening the link details.
        val statusLine: @Composable (ChatLook) -> Unit = { look ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clickable { onOpenTelemetryDrawer() }
                    .semantics(mergeDescendants = true) {
                        contentDescription = tr(state.appLanguage, "$peopleText, $modeLabel$batterySegment. Tap for link details.", "$peopleText, $modeLabel$batterySegment. Πατήστε για στοιχεία σύνδεσης.")
                    }
                    .testTag("top_bar_mesh_status_pill")
            ) {
                Box(modifier = Modifier.size(9.dp).clip(CircleShape).background(statusColor))
                Text(
                    text = "$peopleText • $modeLabel$batterySegment",
                    color = look.muted,
                    fontFamily = look.metaFont,
                    fontSize = 12.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Icon(Icons.Default.ExpandMore, contentDescription = null, tint = look.muted, modifier = Modifier.size(16.dp))
            }
        }

        // The connection details stay one tap away in the reach row of the chat list; here they come with a warning.
        if (mode == TopBarMode.WARNINGS_ONLY) {
            if (!state.hasRequiredPermissions && state.showPermissionsBanner) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(modifier = Modifier.weight(1f)) { statusLine(chatLook()) }
                    GrantButton(state, onRequestPermissions)
                }
            }
            return@Column
        }

        if (mode == TopBarMode.CHAT_LIST) {
            ScreenHeader(tr(state.appLanguage, "Chats", "Συνομιλίες"), state, onOpenSosDrawer) {
                if (onSearch != null) {
                    RoundButton(
                        icon = if (isSearchOpen) Icons.Default.Close else Icons.Default.Search,
                        label = if (isSearchOpen) tr(state.appLanguage, "Close search", "Κλείσιμο αναζήτησης")
                        else tr(state.appLanguage, "Search chats and people", "Αναζήτηση συνομιλιών και ατόμων"),
                        onClick = onSearch,
                        modifier = Modifier.testTag("chat_open_search")
                    )
                }
            }
            ReachRow(
                state = state,
                onOpen = onOpenTelemetryDrawer,
                modifier = Modifier.padding(start = PanelMargin, end = PanelMargin, bottom = PanelGap),
                bluetoothOff = bluetoothOff,
                onTurnOnBluetooth = onTurnOnBluetooth,
                onRequestPermissions = onRequestPermissions
            )
            return@Column
        }

        // Compact 1-row main bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 54.dp)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Surface(
                color = p.surface,
                shape = tokens.pillShape,
                border = BorderStroke(tokens.borderWidth, statusColor.copy(alpha = 0.45f)),
                modifier = Modifier
                    .weight(1f, fill = false)
                    .heightIn(min = 48.dp)
                    .clip(tokens.pillShape)
                    .clickable { onOpenTelemetryDrawer() }
                    .semantics {
                        contentDescription = tr(state.appLanguage, "$peopleText, $modeLabel$batterySegment. Tap for link details.", "$peopleText, $modeLabel$batterySegment. Πατήστε για στοιχεία σύνδεσης.")
                    }
                    .testTag("top_bar_mesh_status_pill")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(statusColor)
                    )
                    Column(modifier = Modifier.weight(1f, fill = false)) {
                        Text(
                            text = state.operatorCallsign.ifBlank { "PulseMesh" },
                            color = p.textPrimary,
                            fontFamily = tokens.labelFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "$peopleText • $modeLabel$batterySegment",
                            color = p.textSecondary,
                            fontFamily = tokens.labelFontFamily,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(
                        imageVector = Icons.Default.ExpandMore,
                        contentDescription = tr(state.appLanguage, "Link & battery details", "Στοιχεία σύνδεσης & μπαταρίας"),
                        tint = p.textSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            // Right compact action cluster
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!state.hasRequiredPermissions && state.showPermissionsBanner) {
                    GrantButton(state, onRequestPermissions)
                }

                // 1-Tap Connect & Share Hub (QR / NFC / iPhone Bridge / APK / LoRa)
                Surface(
                    color = p.surfaceVariant,
                    shape = tokens.pillShape,
                    border = BorderStroke(tokens.borderWidth, p.border),
                    modifier = Modifier.size(48.dp)
                ) {
                    IconButton(
                        onClick = onOpenConnectHub,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("top_bar_connect_hub_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Default.QrCode2,
                            contentDescription = AppStrings.tr(state.appLanguage, "Connect & Share", "Σύνδεση & Κοινοποίηση"),
                            tint = tokens.accentPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                SosButton(state, onOpenSosDrawer)
            }
        }

        // Subtle live RF Mesh Heartbeat Ribbon
        val packetEnergy = remember { Animatable(0.2f) }
        val totalPackets = state.txFramesCount + state.rxFramesCount
        LaunchedEffect(totalPackets) {
            if (totalPackets > 0) {
                packetEnergy.snapTo(1f)
                packetEnergy.animateTo(0.18f, animationSpec = tween(durationMillis = 850))
            }
        }
        val sweepTransition = rememberInfiniteTransition(label = "mesh_ribbon")
        val sweepPhase by sweepTransition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 3600, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "ribbon_phase"
        )
        val ribbonColor = when {
            state.isSosActive -> tokens.statusDanger
            state.isInternetEnabled -> tokens.statusMesh
            else -> tokens.accentPrimary
        }

        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(3.dp)
                .semantics {
                    contentDescription = if (state.activePeerCount > 0) {
                        tr(state.appLanguage, "Mesh radio active: ${state.activePeerCount} nearby", "Ραδιοζεύξη mesh ενεργή: ${state.activePeerCount} κοντά")
                    } else {
                        tr(state.appLanguage, "Mesh radio scanning for nearby devices", "Η ραδιοζεύξη mesh αναζητά κοντινές συσκευές")
                    }
                }
                .background(p.border.copy(alpha = 0.35f))
        ) {
            val w = size.width
            val h = size.height
            val cy = h / 2f
            val path = Path()
            val steps = 48
            val amp = (h * 0.45f) * packetEnergy.value
            for (i in 0..steps) {
                val t = i.toFloat() / steps.toFloat()
                val dist = t - sweepPhase
                val env = exp((-dist * dist * 42f).toDouble()).toFloat()
                val y = cy + sin((t * 16.0 * PI)).toFloat() * amp * env
                val x = t * w
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(
                path = path,
                color = ribbonColor.copy(alpha = 0.85f),
                style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
            drawCircle(
                color = ribbonColor,
                radius = 1.8.dp.toPx(),
                center = Offset(sweepPhase * w, cy)
            )
        }
    }
}

/** The always-visible SOS trigger, in the red of the chosen style, with a 1.5 s hold guard: 44 dp to see, 48 dp to touch. */
@Composable
internal fun SosButton(
    state: MeshUiState,
    onOpenSosDrawer: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = chatLook().buttonShape,
    horizontalPadding: Dp = 16.dp
) {
    val holdProgress = remember { Animatable(0f) }
    val holdScope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .heightIn(min = 48.dp)
            .widthIn(min = 48.dp)
            .semantics {
                contentDescription = if (state.isSosActive) {
                    tr(state.appLanguage, "SOS active. Tap to manage or stop SOS.", "Το SOS είναι ενεργό. Πατήστε για διαχείριση ή διακοπή.")
                } else {
                    tr(state.appLanguage, "Emergency SOS. Press and hold for 1.5 seconds to open SOS.", "SOS έκτακτης ανάγκης. Κρατήστε πατημένο 1,5 δευτερόλεπτο για να ανοίξει.")
                }
            }
            .pointerInput(state.isSosActive) {
                detectTapGestures(
                    onTap = {
                        if (state.isSosActive) {
                            onOpenSosDrawer()
                        }
                    },
                    onPress = {
                        if (state.isSosActive) {
                            tryAwaitRelease()
                            return@detectTapGestures
                        }
                        val holdJob = holdScope.launch {
                            holdProgress.snapTo(0f)
                            try {
                                holdProgress.animateTo(
                                    targetValue = 1f,
                                    animationSpec = tween(durationMillis = 1500, easing = LinearEasing)
                                )
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                onOpenSosDrawer()
                            } catch (_: CancellationException) {
                                // Released before 1.5s hold completed
                            }
                        }
                        tryAwaitRelease()
                        holdJob.cancel()
                        holdScope.launch { holdProgress.snapTo(0f) }
                    }
                )
            }
            .testTag("top_bar_sos_btn")
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 44.dp)
                .danger(chatLook(), shape)
                .padding(horizontal = horizontalPadding, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (holdProgress.value > 0.02f) {
                CircularProgressIndicator(
                    progress = { holdProgress.value },
                    color = Color.White,
                    trackColor = Color.White.copy(alpha = 0.25f),
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(14.dp)
                )
            }
            Text(
                text = "SOS",
                color = Color.White,
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 15.sp,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun GrantButton(state: MeshUiState, onRequestPermissions: () -> Unit) {
    val tokens = LocalPulseTokens.current
    Button(
        onClick = onRequestPermissions,
        shape = tokens.pillShape,
        colors = ButtonDefaults.buttonColors(containerColor = tokens.statusWarning, contentColor = Color.Black),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        modifier = Modifier
            .heightIn(min = 48.dp)
            .testTag("top_bar_grant_perms_btn")
    ) {
        Text(text = AppStrings.tr(state.appLanguage, "Grant", "Άδειες"), fontWeight = FontWeight.Bold, fontSize = 11.sp)
    }
}

@Preview(name = "TopBar Practical Tactical Dark", showBackground = true)
@Composable
fun PreviewTopBarPracticalDark() {
    PulseMeshTheme(themePreset = ThemePreset.PRACTICAL_TACTICAL, themeBrightness = ThemeBrightness.DARK) {
        PulseMeshTopBar(
            state = MeshUiState(
                operatorCallsign = "Alpha-01",
                activePeerCount = 4,
                hasRequiredPermissions = true
            )
        )
    }
}

@Preview(name = "TopBar Field Ops HUD", showBackground = true)
@Composable
fun PreviewTopBarFieldOps() {
    PulseMeshTheme(themePreset = ThemePreset.FIELD_OPS_HUD, themeBrightness = ThemeBrightness.DARK) {
        PulseMeshTopBar(
            state = MeshUiState(
                operatorCallsign = "Ranger-7",
                activePeerCount = 7,
                isInternetEnabled = true,
                realBatteryPercent = 78,
                hasRequiredPermissions = false
            )
        )
    }
}

@Preview(name = "TopBar SOS Active", showBackground = true)
@Composable
fun PreviewTopBarSosActive() {
    PulseMeshTheme(themePreset = ThemePreset.CLEAN_MESSENGER, themeBrightness = ThemeBrightness.LIGHT) {
        PulseMeshTopBar(
            state = MeshUiState(
                operatorCallsign = "Maya",
                activePeerCount = 2,
                isSosActive = true,
                hasRequiredPermissions = true
            )
        )
    }
}

@Preview(name = "Chat list bar, English", showBackground = true)
@Composable
fun PreviewTopBarChatList() {
    PulseMeshTheme(themePreset = ThemePreset.PRACTICAL_TACTICAL, themeBrightness = ThemeBrightness.LIGHT) {
        PulseMeshTopBar(state = MeshUiState(activePeerCount = 2), mode = TopBarMode.CHAT_LIST)
    }
}

@Preview(name = "Chat list bar, Greek", showBackground = true)
@Composable
fun PreviewTopBarChatListGreek() {
    PulseMeshTheme(themePreset = ThemePreset.PRACTICAL_TACTICAL, themeBrightness = ThemeBrightness.DARK) {
        PulseMeshTopBar(state = MeshUiState(activePeerCount = 1, appLanguage = "el"), mode = TopBarMode.CHAT_LIST)
    }
}
