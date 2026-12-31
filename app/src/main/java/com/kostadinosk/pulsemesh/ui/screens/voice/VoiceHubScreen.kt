// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens.voice

import com.kostadinosk.pulsemesh.ui.components.LocalBarInset
import com.kostadinosk.pulsemesh.ui.theme.raised
import com.kostadinosk.pulsemesh.ui.theme.glossy
import com.kostadinosk.pulsemesh.util.AppStrings.tr
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.Call
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import com.kostadinosk.pulsemesh.mesh.PeerProximity
import com.kostadinosk.pulsemesh.service.CallQualityMeter
import com.kostadinosk.pulsemesh.ui.components.voiceMessageEndLabel
import com.kostadinosk.pulsemesh.ui.components.voiceMessageStatus
import com.kostadinosk.pulsemesh.ui.screens.ChatAvatar
import com.kostadinosk.pulsemesh.ui.screens.EVERYONE_THREAD
import com.kostadinosk.pulsemesh.ui.screens.chatName
import com.kostadinosk.pulsemesh.ui.theme.ChatTypography
import com.kostadinosk.pulsemesh.ui.theme.chatLook
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.BluetoothAudio
import androidx.compose.material.icons.filled.BluetoothConnected
import androidx.compose.material.icons.filled.BluetoothSearching
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.HeadsetMic
import androidx.compose.material.icons.filled.Hearing
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import java.util.Calendar
import com.kostadinosk.pulsemesh.ui.theme.panelRow
import com.kostadinosk.pulsemesh.ui.theme.hollow
import com.kostadinosk.pulsemesh.ui.components.rememberReachClock
import com.kostadinosk.pulsemesh.ui.components.reachText
import com.kostadinosk.pulsemesh.ui.components.SegmentedControl
import com.kostadinosk.pulsemesh.ui.components.SectionLabel
import com.kostadinosk.pulsemesh.ui.components.ScreenHeader
import com.kostadinosk.pulsemesh.ui.components.RoundButton
import com.kostadinosk.pulsemesh.ui.components.PanelMargin
import com.kostadinosk.pulsemesh.ui.components.PanelGap
import com.kostadinosk.pulsemesh.ui.components.Panel
import com.kostadinosk.pulsemesh.ui.components.Hairline
import androidx.compose.foundation.layout.RowScope
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.model.CallPrivacy
import com.kostadinosk.pulsemesh.model.CallTexts
import com.kostadinosk.pulsemesh.model.MeshNode
import com.kostadinosk.pulsemesh.model.UnifiedCallState
import com.kostadinosk.pulsemesh.model.openVoicePrivacy
import com.kostadinosk.pulsemesh.service.CallSignalingState
import com.kostadinosk.pulsemesh.service.DuplexCallState
import com.kostadinosk.pulsemesh.service.WhatsAppCallPhase
import com.kostadinosk.pulsemesh.ui.components.CallPrivacyLabel
import com.kostadinosk.pulsemesh.ui.theme.LocalPulseTokens
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.ui.theme.pulseSurfaceCard
import com.kostadinosk.pulsemesh.util.AppStrings
import com.kostadinosk.pulsemesh.util.ThemeBrightness
import com.kostadinosk.pulsemesh.util.ThemePreset
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState
import com.kostadinosk.pulsemesh.voice.AudioRoute
import com.kostadinosk.pulsemesh.voice.BluetoothAudioDeviceInfo

/**
 * Compact Voice Hub telemetry & audio-route bar (shared with tests & Phone screen).
 */
@Composable
fun VoiceHubHeaderCard(
    state: MeshUiState,
    onSelectAudioRoute: (AudioRoute) -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalPulseTokens.current
    val p = tokens.palette
    val routes = state.availableAudioRoutes.ifEmpty { listOf(AudioRoute.SPEAKER, AudioRoute.EARPIECE) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                color = tokens.statusOnline.copy(alpha = 0.14f),
                shape = tokens.pillShape,
                border = BorderStroke(1.dp, tokens.statusOnline.copy(alpha = 0.45f)),
                modifier = Modifier.testTag("voice_e2ee_badge")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    val isEncrypted = state.unifiedCallState.isE2eeVerified
                    Icon(
                        if (isEncrypted) Icons.Default.Lock else Icons.Default.LockOpen,
                        contentDescription = null, tint = tokens.statusOnline, modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = if (isEncrypted) CallTexts.of(CallPrivacy.ENCRYPTED, state.appLanguage) else AppStrings.tr(state.appLanguage, "Voice", "Φωνή"),
                        color = tokens.statusOnline,
                        fontFamily = tokens.labelFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 10.sp
                    )
                }
            }

            Surface(
                color = p.surfaceVariant,
                shape = tokens.pillShape,
                border = BorderStroke(1.dp, p.border)
            ) {
                Text(
                    text = "${state.voiceCodecStats.codecName.ifBlank { "Opus" }} • ${state.activeAudioRoute.label}",
                    color = tokens.accentSecondary,
                    fontFamily = tokens.labelFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 10.sp,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            routes.forEach { route ->
                val selected = route == state.activeAudioRoute
                Surface(
                    color = if (selected) tokens.accentSecondary.copy(alpha = 0.2f) else p.surfaceVariant,
                    shape = tokens.pillShape,
                    border = BorderStroke(1.dp, if (selected) tokens.accentSecondary else p.border),
                    modifier = Modifier
                        .clip(tokens.pillShape)
                        .clickable { onSelectAudioRoute(route) }
                        .testTag("voice_route_${route.name.lowercase()}")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = iconForRoute(route),
                            contentDescription = route.label,
                            tint = if (selected) tokens.accentSecondary else p.textSecondary,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = route.label,
                            color = if (selected) p.textPrimary else p.textSecondary,
                            fontSize = 11.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                        )
                    }
                }
            }
        }

        if (state.showTacticalHud || tokens.showHudTelemetryBadges) {
            Surface(
                color = p.surfaceVariant,
                shape = tokens.buttonShape,
                border = BorderStroke(tokens.borderWidth, p.border),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("voice_codec_hud_strip")
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(state.voiceCodecStats.codecName, color = tokens.accentSecondary, fontFamily = FontFamily.Monospace, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    Text(
                        text = tr(state.appLanguage, "RTT ${state.voiceCodecStats.rttMs}ms • JIT ${state.voiceCodecStats.jitterMs}ms • LOSS ${"%.1f".format(state.voiceCodecStats.packetLossPct)}%", "RTT ${state.voiceCodecStats.rttMs}ms • JIT ${state.voiceCodecStats.jitterMs}ms • ΑΠΩΛΕΙΕΣ ${"%.1f".format(state.voiceCodecStats.packetLossPct)}%"),
                        color = p.textSecondary,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 10.sp
                    )
                }
            }
        }
    }
}

/**
 * The Calls tab, in the look of the chat screens:
 * - Calls: everyone nearby and one row per person, each with a call button.
 * - Walkie-talkie: one big hold-to-talk button.
 * - While ringing, in a call or recording a voice message: the call page.
 * Controls that have no place on the page are in the menu at the top.
 */
@Composable
fun PulseVoiceHubScreen(
    state: MeshUiState,
    duplexCallState: DuplexCallState,
    onStartCall: (MeshNode) -> Unit,
    onStartGroupCall: () -> Unit,
    onEndCall: () -> Unit,
    onToggleMute: () -> Unit,
    onToggleSpeaker: () -> Unit,
    onStartPtt: () -> Unit,
    onStopPtt: () -> Unit,
    onAcceptCall: () -> Unit,
    onDeclineCall: () -> Unit,
    onReplayLastRx: () -> Unit,
    onSelectAudioRoute: (AudioRoute) -> Unit,
    onJoinPttChannel: (String) -> Unit,
    onToggleCourtesyBeep: (Boolean) -> Unit,
    onToggleConferenceMute: (String) -> Unit,
    onKickConferencePeer: (String) -> Unit,
    onStartSelectiveGroupCall: (List<MeshNode>) -> Unit = { onStartGroupCall() },
    onSelectBluetoothDevice: (AudioRoute, Int?) -> Unit = { route, _ -> onSelectAudioRoute(route) },
    onSearchBluetoothAudio: () -> Unit = {},
    modifier: Modifier = Modifier,
    onOpenSos: (() -> Unit)? = null,
    onOpenConnectHub: (() -> Unit)? = null,
    onBack: (() -> Unit)? = null
) = ChatTypography {
    val lang = state.appLanguage

    var selectedSegment by remember { mutableIntStateOf(SEGMENT_CALLS) }
    var isPttLocked by remember { mutableStateOf(false) }
    var showAudioDevicePicker by remember { mutableStateOf(false) }
    var showDialRow by remember { mutableStateOf(false) }
    var isMultiSelectGroupMode by remember { mutableStateOf(false) }
    var selectedGroupPeerIds by remember { mutableStateOf(setOf<String>()) }

    val openAudioPicker = {
        onSearchBluetoothAudio()
        showAudioDevicePicker = true
    }

    if (showAudioDevicePicker) {
        AudioOutputPickerDialog(
            state = state,
            lang = lang,
            onSelectRoute = { route, devId ->
                onSelectBluetoothDevice(route, devId)
                showAudioDevicePicker = false
            },
            onSearchBluetooth = onSearchBluetoothAudio,
            onDismiss = { showAudioDevicePicker = false }
        )
    }

    val isIncomingRinging = duplexCallState.signalingState == CallSignalingState.RINGING_INCOMING
    val isOutgoingRinging = duplexCallState.signalingState == CallSignalingState.RINGING_OUTGOING || duplexCallState.isRinging

    if (isCallPage(duplexCallState)) {
        CallPage(
            state = state, call = duplexCallState, isIncomingRinging = isIncomingRinging, isOutgoingRinging = isOutgoingRinging,
            onEndCall = onEndCall, onToggleMute = onToggleMute, onAcceptCall = onAcceptCall, onDeclineCall = onDeclineCall,
            onSelectAudioRoute = onSelectAudioRoute, onSelectBluetoothDevice = onSelectBluetoothDevice,
            onSearchBluetoothAudio = onSearchBluetoothAudio, onOpenAudioPicker = openAudioPicker,
            onShowAudioPicker = { showAudioDevicePicker = true },
            onOpenSos = onOpenSos, onBack = onBack, modifier = modifier
        )
        return@ChatTypography
    }

    val clock = rememberReachClock()
    val people = callPeople(state, maxOf(clock, System.currentTimeMillis()))
    val nearby = people.filter { it.isNearby }
    val look = chatLook()

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(bottom = LocalBarInset.current)
            .testTag("voice_hub_screen"),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        ScreenHeader(
            title = AppStrings.tr(lang, "Calls", "Κλήσεις"), state = state, onOpenSos = onOpenSos,
            modifier = Modifier.widthIn(max = 640.dp)
        ) {
            CallsMenu(lang) { close ->
                fun item(tag: String, text: String, icon: ImageVector, action: () -> Unit): @Composable () -> Unit = {
                    MenuRow(tag, text, icon) {
                        close()
                        action()
                    }
                }
                if (selectedSegment == SEGMENT_CALLS) {
                    item("voice_menu_dial", AppStrings.tr(lang, "Call by @username", "Κλήση με @username"), Icons.Default.Person) {
                        showDialRow = !showDialRow
                    }()
                    item(
                        "voice_selective_group_toggle",
                        if (isMultiSelectGroupMode) AppStrings.tr(lang, "Cancel group choice", "Άκυρο επιλογής ομάδας")
                        else AppStrings.tr(lang, "Choose people for a group call", "Επιλογή ατόμων για ομαδική κλήση"),
                        Icons.Default.Groups
                    ) {
                        isMultiSelectGroupMode = !isMultiSelectGroupMode
                        selectedGroupPeerIds = emptySet()
                    }()
                }
                if (selectedSegment == SEGMENT_WALKIE) {
                    if (!isPttLocked) {
                        item("voice_ptt_lock_btn", AppStrings.tr(lang, "Lock mic on", "Κλείδωμα μικροφώνου"), Icons.Default.Lock) {
                            isPttLocked = true
                            onStartPtt()
                        }()
                    }
                    item("voice_ptt_replay_btn", AppStrings.tr(lang, "Replay last message", "Επανάληψη τελευταίου μηνύματος"), Icons.Default.Replay) {
                        onReplayLastRx()
                    }()
                }
                val output = state.activeAudioDeviceName.ifBlank { routeName(state.activeAudioRoute, lang) }
                item(
                    if (selectedSegment == SEGMENT_WALKIE) "walkie_audio_route_bar" else "voice_quick_route_pill",
                    AppStrings.tr(lang, "Audio and Bluetooth: $output", "Ήχος και Bluetooth: $output"),
                    iconForRoute(state.activeAudioRoute)
                ) { openAudioPicker() }()
                item("voice_segment_2", AppStrings.tr(lang, "Group room", "Ομαδικό δωμάτιο"), Icons.Default.HeadsetMic) {
                    selectedSegment = SEGMENT_ROOM
                    isMultiSelectGroupMode = false
                }()
                if (onOpenConnectHub != null) {
                    item("voice_menu_connect_hub", AppStrings.tr(lang, "Connect & Share", "Σύνδεση & Κοινοποίηση"), Icons.Default.QrCode2) {
                        onOpenConnectHub()
                    }()
                }
            }
        }

        SegmentedControl(
            labels = listOf(AppStrings.tr(lang, "Calls", "Κλήσεις"), AppStrings.tr(lang, "Walkie-talkie", "Ασύρματος")),
            selected = selectedSegment,
            onSelect = { selectedSegment = it },
            modifier = Modifier.widthIn(max = 640.dp).padding(horizontal = PanelMargin),
            segmentTag = { "voice_segment_$it" }
        )

        if (state.callNotice.isNotBlank()) {
            Text(
                text = state.callNotice,
                color = look.ink,
                fontSize = 13.sp,
                modifier = Modifier
                    .widthIn(max = 640.dp)
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 8.dp)
                    .clip(look.shape)
                    .background(look.note)
                    .border(1.5.dp, LocalPulseTokens.current.statusDanger, look.shape)
                    .padding(12.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .testTag("call_notice")
            )
        }

        if (showDialRow && selectedSegment == SEGMENT_CALLS) {
            DialRow(
                lang = lang,
                peers = people.map { it.node },
                onCall = {
                    showDialRow = false
                    onStartCall(it)
                },
                onClose = { showDialRow = false }
            )
        }

        when (selectedSegment) {
            SEGMENT_CALLS -> CallList(
                state = state,
                people = people,
                isChoosing = isMultiSelectGroupMode,
                chosen = selectedGroupPeerIds,
                onChoose = { id ->
                    selectedGroupPeerIds = if (id in selectedGroupPeerIds) selectedGroupPeerIds - id else selectedGroupPeerIds + id
                },
                onStartCall = onStartCall,
                onStartGroupCall = onStartGroupCall,
                onCallChosen = { chosenPeers ->
                    onStartSelectiveGroupCall(chosenPeers)
                    isMultiSelectGroupMode = false
                    selectedGroupPeerIds = emptySet()
                },
                onCancelChoice = {
                    isMultiSelectGroupMode = false
                    selectedGroupPeerIds = emptySet()
                },
                modifier = Modifier.weight(1f)
            )

            SEGMENT_WALKIE -> WalkieTalkiePage(
                state = state,
                nearbyNames = nearby.map { it.name },
                isLocked = isPttLocked,
                onStartPtt = onStartPtt,
                onStopPtt = onStopPtt,
                onUnlock = {
                    if (isPttLocked) onStopPtt()
                    isPttLocked = false
                },
                modifier = Modifier.weight(1f)
            )

            else -> Column(
                modifier = Modifier
                    .weight(1f)
                    .widthIn(max = 640.dp)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                FilledAction(
                    text = AppStrings.tr(lang, "Join group call", "Συμμετοχή σε ομαδική κλήση"),
                    icon = Icons.Default.Groups,
                    onClick = onStartGroupCall,
                    modifier = Modifier.testTag("voice_room_join_btn")
                )
                CallFactPill(openVoicePrivacy(state.isInternetEnabled), CallTexts.of(openVoicePrivacy(state.isInternetEnabled), lang))
                ConferenceGridPanel(
                    peers = state.conferencePeers,
                    onToggleMutePeer = onToggleConferenceMute,
                    onKickPeer = onKickConferencePeer,
                    lang = state.appLanguage
                )
            }
        }
    }
}

/** True while the call page is up: ringing, in a call, or recording a voice message for someone who did not answer. */
fun isCallPage(call: DuplexCallState): Boolean =
    call.isInCall || call.isRinging || call.isRecordingVoicemail ||
        call.signalingState == CallSignalingState.RINGING_INCOMING || call.signalingState == CallSignalingState.RINGING_OUTGOING

private const val SEGMENT_CALLS = 0
private const val SEGMENT_WALKIE = 1
private const val SEGMENT_ROOM = 2

/** One row of the call list. [isGuest]: someone on this phone's hotspot page. */
private data class CallPerson(
    val node: MeshNode, val name: String, val threadId: String, val isNearby: Boolean, val status: String, val isGuest: Boolean = false
)

private fun sameIdKey(id: String) = id.trim().uppercase().removePrefix("0X")

/** How the phone hears someone in reach, or null when the app cannot tell. */
private fun routeText(node: MeshNode, lang: String): String? {
    val others = node.hopCount - 1
    if (others == 1) return AppStrings.tr(lang, "through 1 phone", "μέσω 1 κινητού")
    if (others > 1) return AppStrings.tr(lang, "through $others phones", "μέσω $others κινητών")
    val wifi = PeerProximity.hasWifiLink(node.transports)
    val bluetooth = node.transports.any { "BLE" in it.uppercase() }
    return when {
        wifi && !bluetooth -> AppStrings.tr(lang, "over Wi-Fi", "μέσω Wi-Fi")
        bluetooth && !wifi -> AppStrings.tr(lang, "over Bluetooth", "μέσω Bluetooth")
        else -> null
    }
}

private fun lastSeenText(lastSeenMs: Long, nowMs: Long, lang: String): String {
    if (lastSeenMs <= 0L) return ""
    val minutes = ((nowMs - lastSeenMs) / 60_000L).coerceAtLeast(0L)
    val days = run {
        fun day(ms: Long) = Calendar.getInstance().apply {
            timeInMillis = ms
            set(Calendar.HOUR_OF_DAY, 12); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        Math.round((day(nowMs) - day(lastSeenMs)) / 86_400_000.0)
    }
    return when {
        minutes < 2 -> AppStrings.tr(lang, "Last seen just now", "Τελευταία φορά μόλις τώρα")
        minutes < 60 -> AppStrings.tr(lang, "Last seen $minutes minutes ago", "Τελευταία φορά πριν $minutes λεπτά")
        days <= 0L -> AppStrings.tr(lang, "Last seen today", "Τελευταία φορά σήμερα")
        days == 1L -> AppStrings.tr(lang, "Last seen yesterday", "Τελευταία φορά χθες")
        else -> AppStrings.tr(lang, "Last seen $days days ago", "Τελευταία φορά πριν $days ημέρες")
    }
}

/**
 * Who is around, then the people of the private chats who are not. "In reach" is only for a radio heard lately,
 * and "Encrypted" only when this phone holds the person's key: a call to a contact is never sent without it.
 */
private fun callPeople(state: MeshUiState, nowMs: Long): List<CallPerson> {
    val lang = state.appLanguage
    val chats = state.conversations.filter { !it.isChannel && !it.isGroup && !it.peerNodeId.isNullOrBlank() }
        .associateBy { sameIdKey(it.peerNodeId.orEmpty()) }
    val changed = AppStrings.tr(lang, "Security key changed", "Το κλειδί ασφαλείας άλλαξε")
    val around = state.nodes.filter { !it.isSelf && it.id.isNotBlank() }.distinctBy { sameIdKey(it.id) }.map { node ->
        val isNearby = PeerProximity.isNearby(node.transports, node.lastSeenMs, nowMs)
        val isGuest = !isNearby && "WEB PORTAL" in node.transports
        val status = when {
            isGuest -> AppStrings.tr(lang, "On your hotspot page", "Στη σελίδα του hotspot σας")
            node.isKeyChangedWarning -> changed
            !isNearby -> lastSeenText(node.lastSeenMs, nowMs, lang)
            else -> {
                val route = routeText(node, lang)
                when {
                    node.publicKeyBase64.isBlank() -> route?.replaceFirstChar { it.uppercase() }.orEmpty()
                    route == null -> AppStrings.tr(lang, "Encrypted", "Κρυπτογραφημένη")
                    else -> AppStrings.tr(lang, "Encrypted, $route", "Κρυπτογραφημένη, $route")
                }
            }
        }
        CallPerson(node, node.callsign, chats[sameIdKey(node.id)]?.threadId ?: "dm_${node.id}", isNearby, status, isGuest)
    }
    val listed = around.map { sameIdKey(it.node.id) }.toSet()
    val others = chats.filterKeys { it !in listed }.values.map { chat ->
        val name = chatName(chat, state.conversations, lang)
        CallPerson(MeshNode(id = chat.peerNodeId.orEmpty(), callsign = name), name, chat.threadId, false, "")
    }
    return around.sortedBy { !it.isNearby } + others.sortedBy { it.name.lowercase() }
}

/** The round "more" button and its menu. */
@Composable
private fun CallsMenu(lang: String, items: @Composable ColumnScope.(close: () -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        RoundButton(Icons.Default.MoreVert, AppStrings.tr(lang, "More", "Περισσότερα"), { open = true }, Modifier.testTag("voice_menu_btn"))
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            items { open = false }
        }
    }
}

@Composable
private fun MenuRow(tag: String, text: String, icon: ImageVector, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(text) },
        leadingIcon = { Icon(icon, contentDescription = null) },
        modifier = Modifier.testTag(tag),
        onClick = onClick
    )
}

@Composable
private fun FilledAction(text: String, icon: ImageVector, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val look = chatLook()
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = look.shape,
        colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent, contentColor = look.onFill),
        contentPadding = PaddingValues(0.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (enabled) Modifier.glossy(look) else Modifier.clip(look.shape).background(look.field))
                .heightIn(min = 48.dp)
                .padding(vertical = 12.dp, horizontal = 16.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, contentDescription = null, tint = if (enabled) look.onFill else look.muted, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(text, color = if (enabled) look.onFill else look.muted, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun CallList(
    state: MeshUiState,
    people: List<CallPerson>,
    isChoosing: Boolean,
    chosen: Set<String>,
    onChoose: (String) -> Unit,
    onStartCall: (MeshNode) -> Unit,
    onStartGroupCall: () -> Unit,
    onCallChosen: (List<MeshNode>) -> Unit,
    onCancelChoice: () -> Unit,
    modifier: Modifier = Modifier
) {
    val lang = state.appLanguage
    val look = chatLook()
    val inReach = people.filter { it.isNearby }
    val guests = people.filter { it.isGuest }
    val away = people.filter { !it.isNearby && !it.isGuest }

    fun LazyListScope.group(label: String?, rows: List<CallPerson>) {
        if (rows.isEmpty()) return
        if (label != null) item(key = "label_$label") { SectionLabel(label) }
        itemsIndexed(rows, key = { _, person -> "person_${person.node.id}" }) { index, person ->
            val isChecked = person.node.id in chosen
            val call = { onStartCall(person.node) }
            Column(
                Modifier
                    .padding(start = PanelMargin, end = PanelMargin, bottom = if (index == rows.lastIndex) PanelGap else 0.dp)
                    .panelRow(look, first = index == 0, last = index == rows.lastIndex)
            ) {
                if (index > 0) Hairline(startInset = 77.dp)
                PersonRow(
                    avatar = { ChatAvatar(null, person.threadId, person.name, 48.dp, lang) },
                    name = person.name,
                    status = person.status,
                    onClick = { if (isChoosing) onChoose(person.node.id) else call() },
                    modifier = Modifier
                        .testTag("voice_peer_row_${person.node.id}")
                        .then(if (isChoosing) Modifier.semantics { selected = isChecked } else Modifier),
                    trailing = {
                        if (isChoosing) {
                            Icon(
                                imageVector = if (isChecked) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                                contentDescription = if (isChecked) AppStrings.tr(lang, "Selected", "Επιλεγμένο")
                                else AppStrings.tr(lang, "Not selected", "Μη επιλεγμένο"),
                                tint = if (isChecked) look.accent else look.muted,
                                modifier = Modifier.padding(10.dp).size(24.dp)
                            )
                        } else {
                            RoundButton(
                                Icons.Outlined.Call, AppStrings.tr(lang, "Call ${person.name}", "Κλήση: ${person.name}"), call,
                                Modifier.testTag("voice_call_btn_${person.node.id}"), tint = look.accent
                            )
                        }
                    }
                )
            }
        }
    }

    Column(
        modifier = modifier
            .widthIn(max = 640.dp)
            .fillMaxWidth()
            .testTag("phone_dialer_page")
    ) {
        LazyColumn(modifier = Modifier.weight(1f), contentPadding = PaddingValues(top = 12.dp, bottom = 8.dp)) {
            if (isChoosing) {
                item {
                    SectionLabel(AppStrings.tr(lang, "Select people to call (${chosen.size})", "Επιλέξτε άτομα (${chosen.size})"))
                }
            }
            group(AppStrings.tr(lang, "In reach", "Σε εμβέλεια"), inReach)
            if (!isChoosing) {
                item(key = "open_call") {
                    Panel(Modifier.padding(start = PanelMargin, end = PanelMargin, bottom = PanelGap)) {
                        val privacy = openVoicePrivacy(state.isInternetEnabled)
                        val label = AppStrings.tr(lang, "Call everyone nearby", "Κλήση όλων των κοντινών")
                        PersonRow(
                            avatar = { ChatAvatar(null, EVERYONE_THREAD, "", 48.dp, lang) },
                            name = label,
                            status = CallTexts.of(privacy, lang),
                            statusTag = "call_privacy_label",
                            onClick = onStartGroupCall,
                            modifier = Modifier.testTag("phone_group_call_btn"),
                            trailing = {
                                RoundButton(Icons.Outlined.Call, label, onStartGroupCall, Modifier.testTag("voice_call_everyone_btn"), tint = look.accent)
                            }
                        )
                    }
                }
            }
            if (people.isEmpty()) {
                item {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = AppStrings.tr(lang, "Nobody in reach yet", "Κανείς σε εμβέλεια ακόμα"),
                            color = look.ink,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = AppStrings.tr(
                                lang, "Use Call by @username in the menu, or wait for nearby devices.",
                                "Χρησιμοποιήστε την Κλήση με @username στο μενού ή περιμένετε κοντινές συσκευές."
                            ),
                            color = look.muted,
                            fontSize = 14.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
            group(AppStrings.tr(lang, "On your hotspot page", "Στη σελίδα του hotspot σας"), guests)
            group(AppStrings.tr(lang, "Not in reach", "Εκτός εμβέλειας"), away)
        }
        if (isChoosing) {
            val chosenPeers = people.map { it.node }.filter { it.id in chosen }
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                FilledAction(
                    text = AppStrings.tr(lang, "Call selected (${chosenPeers.size})", "Κλήση επιλεγμένων (${chosenPeers.size})"),
                    icon = Icons.Default.Call,
                    enabled = chosenPeers.isNotEmpty(),
                    onClick = { onCallChosen(chosenPeers) },
                    modifier = Modifier.testTag("phone_call_selected_group_btn")
                )
                TextButton(onClick = onCancelChoice, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                    Text(AppStrings.tr(lang, "Cancel", "Άκυρο"), color = look.accent)
                }
            }
        }
    }
}

@Composable
private fun PersonRow(
    avatar: @Composable () -> Unit,
    name: String,
    status: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    statusTag: String = "",
    trailing: @Composable () -> Unit
) {
    val look = chatLook()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 73.dp)
            .padding(start = 15.dp, end = 13.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(13.dp)
    ) {
        Box(Modifier.clearAndSetSemantics {}) { avatar() }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(name, color = look.ink, fontWeight = FontWeight.SemiBold, fontSize = 16.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (status.isNotBlank()) {
                Text(status, color = look.muted, fontFamily = look.metaFont, fontSize = 14.5.sp, lineHeight = 19.sp, modifier = Modifier.testTag(statusTag))
            }
        }
        trailing()
    }
}

/** "Call by @username", opened from the menu. */
@Composable
private fun DialRow(lang: String, peers: List<MeshNode>, onCall: (MeshNode) -> Unit, onClose: () -> Unit) {
    val look = chatLook()
    var target by remember { mutableStateOf("") }
    Row(
        modifier = Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        OutlinedTextField(
            value = target,
            onValueChange = { target = it.take(32) },
            placeholder = { Text(AppStrings.tr(lang, "Call @username or peer...", "Κλήση @username..."), fontSize = 13.sp) },
            singleLine = true,
            shape = look.shape,
            modifier = Modifier.weight(1f).testTag("phone_quick_dial_input")
        )
        IconButton(
            onClick = {
                val clean = target.trim()
                if (clean.isNotBlank()) {
                    val existing = peers.firstOrNull {
                        it.id.equals(clean, ignoreCase = true) || it.callsign.equals(clean.removePrefix("@"), ignoreCase = true)
                    }
                    onCall(
                        existing ?: MeshNode(
                            id = if (clean.startsWith("0x", ignoreCase = true)) clean else "0x${clean.removePrefix("@")}",
                            callsign = clean
                        )
                    )
                }
            },
            modifier = Modifier.size(48.dp).clip(look.shape).background(look.field).testTag("phone_quick_dial_btn")
        ) {
            Icon(Icons.Outlined.Call, contentDescription = AppStrings.tr(lang, "Call", "Κλήση"), tint = look.accent)
        }
        IconButton(onClick = onClose) {
            Icon(Icons.Default.Close, contentDescription = AppStrings.tr(lang, "Close", "Κλείσιμο"), tint = look.muted)
        }
    }
}

@Composable
private fun NotePill(content: @Composable () -> Unit) {
    val look = chatLook()
    Box(
        modifier = Modifier
            .raised(look, look.barShape)
            .padding(horizontal = 15.dp, vertical = 9.dp)
    ) { content() }
}

@Composable
private fun WalkieTalkiePage(
    state: MeshUiState,
    nearbyNames: List<String>,
    isLocked: Boolean,
    onStartPtt: () -> Unit,
    onStopPtt: () -> Unit,
    onUnlock: () -> Unit,
    modifier: Modifier = Modifier
) {
    val lang = state.appLanguage
    val look = chatLook()
    val danger = LocalPulseTokens.current.statusDanger
    val pressed = state.isPttPressed
    // Nothing outside this page says that the microphone is open, so a locked one closes with the page.
    val closeMic by rememberUpdatedState(onUnlock)
    if (isLocked) DisposableEffect(Unit) { onDispose { closeMic() } }
    BoxWithConstraints(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        val room = maxHeight
        val well = (room * 0.5f).coerceIn(172.dp, 264.dp)
        Column(
            modifier = Modifier
                .widthIn(max = 640.dp)
                .fillMaxWidth()
                .heightIn(min = room)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            val privacy = openVoicePrivacy(state.isInternetEnabled)
            CallFactPill(privacy, CallTexts.of(privacy, lang))
            Spacer(Modifier.height(16.dp))
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(min = (room - 110.dp).coerceAtLeast(0.dp)),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Box(Modifier.size(well).hollow(look, CircleShape), contentAlignment = Alignment.Center) {
                    Box(
                        modifier = Modifier
                            .size(well * 0.82f)
                            .glossy(look, CircleShape, color = if (pressed) danger else null)
                            .pointerInput(isLocked) {
                                detectTapGestures(
                                    onPress = {
                                        if (!isLocked) {
                                            onStartPtt()
                                            try {
                                                tryAwaitRelease()
                                            } finally {
                                                onStopPtt()
                                            }
                                        }
                                    }
                                )
                            }
                            .testTag("voice_ptt_hold_button"),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 16.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val tint = if (pressed) Color.White else look.onFill
                            // With very large text the words need the room of the icon.
                            val large = LocalDensity.current.fontScale > 1.5f
                            Icon(
                                Icons.Default.Mic,
                                contentDescription = AppStrings.tr(lang, "Hold to talk", "Κρατήστε για να μιλήσετε"),
                                tint = tint,
                                modifier = Modifier.size(if (large) 32.dp else 62.dp)
                            )
                            Text(
                                text = if (pressed) AppStrings.tr(lang, "Talking...", "Εκπομπή...")
                                else AppStrings.tr(lang, "Hold to talk", "Κρατήστε για ομιλία"),
                                color = tint,
                                fontWeight = FontWeight.Bold,
                                fontSize = 18.sp,
                                lineHeight = 22.sp,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
                Spacer(Modifier.height(22.dp))
                if (isLocked) {
                    FilledAction(
                        text = AppStrings.tr(lang, "Unlock mic", "Ξεκλείδωμα μικροφώνου"),
                        icon = Icons.Default.LockOpen,
                        onClick = onUnlock,
                        modifier = Modifier.widthIn(max = 320.dp).testTag("voice_ptt_lock_btn")
                    )
                    Spacer(Modifier.height(12.dp))
                }
                if (state.activeSpeakingBanner.isNotBlank()) {
                    Text(
                        state.activeSpeakingBanner, color = look.accent, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                        modifier = Modifier.padding(bottom = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }
                    )
                }
                Text(
                    text = reachText(nearbyNames.size, lang),
                    color = look.ink,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 19.sp,
                    textAlign = TextAlign.Center
                )
                if (nearbyNames.isNotEmpty()) {
                    Text(
                        nearbyNames.joinToString(", "), color = look.muted, fontSize = 15.sp, modifier = Modifier.padding(top = 5.dp),
                        textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun CallPage(
    state: MeshUiState,
    call: DuplexCallState,
    isIncomingRinging: Boolean,
    isOutgoingRinging: Boolean,
    onEndCall: () -> Unit,
    onToggleMute: () -> Unit,
    onAcceptCall: () -> Unit,
    onDeclineCall: () -> Unit,
    onSelectAudioRoute: (AudioRoute) -> Unit,
    onSelectBluetoothDevice: (AudioRoute, Int?) -> Unit,
    onSearchBluetoothAudio: () -> Unit,
    onOpenAudioPicker: () -> Unit,
    onShowAudioPicker: () -> Unit,
    onOpenSos: (() -> Unit)?,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier
) {
    val tokens = LocalPulseTokens.current
    val look = chatLook()
    val lang = state.appLanguage
    val isVoiceMessage = call.isRecordingVoicemail
    val isInActiveCall = call.isInCall
    val rawName = call.peerCallsign.ifBlank { state.remoteCallerName.ifBlank { AppStrings.tr(lang, "Mesh Peer", "Κόμβος Mesh") } }
    val callerName = if (rawName == "Group Mesh Call (All Peers)") AppStrings.tr(lang, "Everyone nearby", "Όλοι οι κοντινοί") else rawName
    val peerId = call.peerNodeId
    val threadId = if (peerId == "ALL") EVERYONE_THREAD
    else state.conversations.firstOrNull { !it.isGroup && it.peerNodeId == peerId }?.threadId ?: "dm_$peerId"
    val timer = "%02d:%02d".format(call.durationSeconds / 60, call.durationSeconds % 60)
    val quality by CallQualityMeter.level.collectAsState()
    val isSilent = isInActiveCall && call.peerSilentSeconds >= 8
    val statusText = when {
        isVoiceMessage -> timer
        isIncomingRinging -> AppStrings.tr(lang, "Incoming voice call...", "Εισερχόμενη φωνητική κλήση...")
        isInActiveCall && call.callPhase == WhatsAppCallPhase.CONNECTING && call.durationSeconds == 0 ->
            AppStrings.tr(lang, "Connecting...", "Σύνδεση...")
        isInActiveCall -> timer
        call.callPhase == WhatsAppCallPhase.RINGING -> AppStrings.tr(lang, "Ringing...", "Κουδουνίζει...")
        else -> AppStrings.tr(lang, "Calling...", "Κλήση...")
    }
    val qualityText = if (!isInActiveCall || isSilent) "" else when (quality) {
        CallQualityMeter.Level.GOOD -> AppStrings.tr(lang, "Good connection.", "Καλή σύνδεση.")
        CallQualityMeter.Level.WEAK -> AppStrings.tr(lang, "Weak connection.", "Αδύναμη σύνδεση.")
        CallQualityMeter.Level.POOR -> AppStrings.tr(lang, "Poor connection, move closer.", "Κακή σύνδεση, πλησιάστε.")
        else -> ""
    }
    val privacy = state.unifiedCallState.privacy
    val privacyText = CallTexts.of(privacy, lang)
    val fact = when {
        qualityText.isBlank() -> privacyText
        privacyText.isBlank() -> qualityText
        else -> privacyText.removeSuffix(".") + ". " + qualityText
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize().testTag("phone_active_call_page")) {
        // A phone on its side has no room for the large picture.
        val avatar = if (maxHeight < 560.dp) 88.dp else 148.dp
        Column(modifier = Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                // While a voice message records, leaving this page would hide an open microphone.
                if (onBack != null && !isVoiceMessage) {
                    RoundButton(
                        Icons.AutoMirrored.Filled.ArrowBack, AppStrings.tr(lang, "Back to Chats", "Πίσω στις συνομιλίες"), onBack,
                        Modifier.testTag("voice_call_back_btn")
                    )
                } else {
                    Spacer(Modifier.size(48.dp))
                }
                CallsMenu(lang) { close ->
                    MenuRow("phone_call_audio_picker_btn", AppStrings.tr(lang, "Audio and Bluetooth", "Ήχος και Bluetooth"), Icons.Default.BluetoothAudio) {
                        close()
                        onOpenAudioPicker()
                    }
                    if (onOpenSos != null) {
                        MenuRow("phone_call_sos_btn", AppStrings.tr(lang, "Emergency SOS", "SOS έκτακτης ανάγκης"), Icons.Default.Warning) {
                            close()
                            onOpenSos()
                        }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .widthIn(max = 640.dp)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Box(Modifier.clearAndSetSemantics {}) { ChatAvatar(null, threadId, callerName, avatar, lang) }
                Spacer(Modifier.height(if (avatar < 148.dp) 10.dp else 26.dp))
                Text(callerName, color = look.ink, fontWeight = FontWeight.Bold, fontSize = 31.sp, lineHeight = 37.sp, textAlign = TextAlign.Center)
                if (call.selectedParticipants.size > 1) {
                    Text(call.selectedParticipants.joinToString(", "), color = look.muted, fontSize = 14.sp, textAlign = TextAlign.Center)
                }
                if (isVoiceMessage) {
                    Text(
                        voiceMessageStatus(lang, call),
                        color = if (call.voicemailMicOn) tokens.statusDanger else look.ink, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center
                    )
                }
                Text(
                    text = statusText,
                    color = look.muted,
                    fontSize = 17.sp,
                    fontFamily = look.metaFont,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 6.dp).testTag("whatsapp_call_phase_label")
                )
                if (isSilent) {
                    Text(
                        AppStrings.tr(
                            lang, "No sound from the other phone for ${call.peerSilentSeconds} s.",
                            "Δεν ακούγεται το άλλο κινητό εδώ και ${call.peerSilentSeconds} δλ."
                        ),
                        color = look.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }
                if (isVoiceMessage) {
                    // The request to speak is only true while the recording can still take it.
                    val note = when {
                        !call.voicemailCaptureEnded -> call.voicemailPromptText
                        call.voiceFramesSent > 0 -> AppStrings.tr(lang, "Hang up to send what was recorded.", "Τερματίστε για να σταλεί ό,τι καταγράφηκε.")
                        else -> ""
                    }
                    if (note.isNotBlank()) {
                        Spacer(Modifier.height(18.dp))
                        NotePill { Text(note, color = look.ink, fontSize = 14.sp, textAlign = TextAlign.Center) }
                    }
                } else if (fact.isNotBlank()) {
                    Spacer(Modifier.height(if (avatar < 148.dp) 12.dp else 22.dp))
                    CallFactPill(privacy, fact)
                }
            }

            CallControls(Modifier.padding(top = 8.dp, bottom = if (avatar < 148.dp) 12.dp else 36.dp)) {
                when {
                    isVoiceMessage -> CallControl(
                        Icons.Default.CallEnd, voiceMessageEndLabel(lang, call), CallControlKind.END, onEndCall, "phone_call_end_btn"
                    )
                    isIncomingRinging -> {
                        CallControl(
                            Icons.Default.CallEnd, AppStrings.tr(lang, "Decline", "Απόρριψη"), CallControlKind.END, onDeclineCall,
                            "phone_call_decline_btn"
                        )
                        CallControl(
                            Icons.Default.Call, AppStrings.tr(lang, "Accept", "Αποδοχή"), CallControlKind.ACCEPT, onAcceptCall,
                            "phone_call_accept_btn"
                        )
                    }
                    else -> {
                        CallControl(
                            if (call.isMuted) Icons.Default.MicOff else Icons.Default.Mic,
                            if (call.isMuted) AppStrings.tr(lang, "Unmute", "Άνοιγμα") else AppStrings.tr(lang, "Mute", "Σίγαση"),
                            if (call.isMuted) CallControlKind.MUTED else CallControlKind.PLAIN, onToggleMute, "phone_call_mute_btn"
                        )
                        AudioRouteButton(
                            state = state,
                            onSelectAudioRoute = onSelectAudioRoute,
                            onSelectBluetoothDevice = onSelectBluetoothDevice,
                            onSearchBluetoothAudio = onSearchBluetoothAudio,
                            onShowAudioPicker = onShowAudioPicker
                        )
                        CallControl(
                            Icons.Default.CallEnd, AppStrings.tr(lang, "End", "Τέλος"), CallControlKind.END, onEndCall, "phone_call_end_btn"
                        )
                    }
                }
            }
        }
    }
}

/** The speaker button: shows where the sound goes and opens the list of outputs. */
@Composable
private fun RowScope.AudioRouteButton(
    state: MeshUiState,
    onSelectAudioRoute: (AudioRoute) -> Unit,
    onSelectBluetoothDevice: (AudioRoute, Int?) -> Unit,
    onSearchBluetoothAudio: () -> Unit,
    onShowAudioPicker: () -> Unit
) {
    val tokens = LocalPulseTokens.current
    val look = chatLook()
    val lang = state.appLanguage
    var showCallRouteMenu by remember { mutableStateOf(false) }
    val isLoud = state.activeAudioRoute != AudioRoute.EARPIECE && state.activeAudioRoute != AudioRoute.WIRED_HEADSET
    Row(Modifier.weight(1f)) {
        CallControl(
            icon = iconForRoute(state.activeAudioRoute),
            label = when (state.activeAudioRoute) {
                AudioRoute.BLUETOOTH_SCO, AudioRoute.BLE_AUDIO -> state.activeAudioDeviceName.ifBlank { "Bluetooth" }
                else -> routeName(state.activeAudioRoute, lang)
            },
            kind = if (isLoud) CallControlKind.ON else CallControlKind.PLAIN,
            onClick = {
                onSearchBluetoothAudio()
                showCallRouteMenu = true
            },
            tag = "phone_call_speaker_btn"
        )
        DropdownMenu(
            expanded = showCallRouteMenu,
            onDismissRequest = { showCallRouteMenu = false },
            modifier = Modifier.testTag("call_audio_route_dropdown")
        ) {
            DropdownMenuItem(
                text = { Text(AppStrings.tr(lang, "Earpiece", "Ακουστικό τηλεφώνου")) },
                leadingIcon = { Icon(Icons.Default.Hearing, contentDescription = null) },
                trailingIcon = {
                    if (state.activeAudioRoute == AudioRoute.EARPIECE) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = tokens.statusOnline, modifier = Modifier.size(16.dp))
                    }
                },
                modifier = Modifier.testTag("dropdown_route_earpiece"),
                onClick = {
                    showCallRouteMenu = false
                    onSelectAudioRoute(AudioRoute.EARPIECE)
                }
            )
            DropdownMenuItem(
                text = { Text(AppStrings.tr(lang, "Speaker", "Ανοιχτή ακρόαση")) },
                leadingIcon = { Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = null) },
                trailingIcon = {
                    if (state.activeAudioRoute == AudioRoute.SPEAKER) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = tokens.statusOnline, modifier = Modifier.size(16.dp))
                    }
                },
                modifier = Modifier.testTag("dropdown_route_speaker"),
                onClick = {
                    showCallRouteMenu = false
                    onSelectAudioRoute(AudioRoute.SPEAKER)
                }
            )
            if (AudioRoute.WIRED_HEADSET in state.availableAudioRoutes) {
                DropdownMenuItem(
                    text = { Text(AppStrings.tr(lang, "Wired Headphones", "Ενσύρματα Ακουστικά")) },
                    leadingIcon = { Icon(Icons.Default.HeadsetMic, contentDescription = null) },
                    trailingIcon = {
                        if (state.activeAudioRoute == AudioRoute.WIRED_HEADSET) {
                            Icon(Icons.Default.CheckCircle, contentDescription = null, tint = tokens.statusOnline, modifier = Modifier.size(16.dp))
                        }
                    },
                    modifier = Modifier.testTag("dropdown_route_wired"),
                    onClick = {
                        showCallRouteMenu = false
                        onSelectAudioRoute(AudioRoute.WIRED_HEADSET)
                    }
                )
            }
            val btDevs = state.bluetoothAudioDevices
            if (btDevs.isNotEmpty()) {
                HorizontalDivider()
                btDevs.forEach { bt ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = bt.name + if (bt.isConnected) "" else " (${AppStrings.tr(lang, "Paired", "Συζευγμένο")})"
                            )
                        },
                        leadingIcon = { Icon(Icons.Default.BluetoothConnected, contentDescription = null) },
                        trailingIcon = {
                            if (bt.isActive) {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, tint = tokens.statusOnline, modifier = Modifier.size(16.dp))
                            }
                        },
                        modifier = Modifier.testTag("dropdown_route_bt_${bt.deviceId}"),
                        onClick = {
                            showCallRouteMenu = false
                            onSelectBluetoothDevice(bt.route, bt.deviceId)
                        }
                    )
                }
            } else if (AudioRoute.BLUETOOTH_SCO in state.availableAudioRoutes || AudioRoute.BLE_AUDIO in state.availableAudioRoutes) {
                val btRoute = if (AudioRoute.BLE_AUDIO in state.availableAudioRoutes) AudioRoute.BLE_AUDIO else AudioRoute.BLUETOOTH_SCO
                DropdownMenuItem(
                    text = { Text(AppStrings.tr(lang, "Bluetooth Headset", "Ακουστικό Bluetooth")) },
                    leadingIcon = { Icon(Icons.Default.BluetoothAudio, contentDescription = null) },
                    trailingIcon = {
                        if (state.activeAudioRoute == btRoute) {
                            Icon(Icons.Default.CheckCircle, contentDescription = null, tint = tokens.statusOnline, modifier = Modifier.size(16.dp))
                        }
                    },
                    modifier = Modifier.testTag("dropdown_route_bluetooth"),
                    onClick = {
                        showCallRouteMenu = false
                        onSelectAudioRoute(btRoute)
                    }
                )
            }
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text(AppStrings.tr(lang, "Scan Bluetooth Devices...", "Σάρωση συσκευών Bluetooth...")) },
                leadingIcon = { Icon(Icons.Default.BluetoothSearching, contentDescription = null) },
                modifier = Modifier.testTag("dropdown_scan_bluetooth"),
                onClick = {
                    showCallRouteMenu = false
                    onSearchBluetoothAudio()
                    onShowAudioPicker()
                }
            )
        }
    }
}

@Composable
private fun AudioOutputPickerDialog(
    state: MeshUiState,
    lang: String,
    onSelectRoute: (AudioRoute, Int?) -> Unit,
    onSearchBluetooth: () -> Unit,
    onDismiss: () -> Unit
) {
    val look = chatLook()
    val coreRoutes = listOf(AudioRoute.SPEAKER, AudioRoute.EARPIECE, AudioRoute.WIRED_HEADSET)
        .filter { it == AudioRoute.SPEAKER || it == AudioRoute.EARPIECE || it in state.availableAudioRoutes }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = look.bar.at(0.5f).compositeOver(look.base.last()),
        shape = look.panelShape,
        modifier = Modifier.testTag("voice_audio_picker_dialog"),
        title = {
            Text(AppStrings.tr(lang, "Audio and Bluetooth", "Ήχος και Bluetooth"), color = look.ink, fontWeight = FontWeight.Bold, fontSize = 19.sp)
        },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                coreRoutes.forEachIndexed { index, route ->
                    if (index > 0) Hairline(startInset = 38.dp)
                    OutputRow(
                        iconForRoute(route), routeName(route, lang), "", state.activeAudioRoute == route,
                        "audio_picker_route_${route.name.lowercase()}"
                    ) { onSelectRoute(route, null) }
                }
                Text(
                    AppStrings.tr(lang, "Bluetooth devices", "Συσκευές Bluetooth"), color = look.muted, fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp).semantics { heading() }
                )
                if (state.bluetoothAudioDevices.isEmpty()) {
                    Text(
                        AppStrings.tr(
                            lang, "No Bluetooth headset found yet. Turn it on and tap Scan.",
                            "Δεν βρέθηκε ακουστικό Bluetooth. Ενεργοποιήστε το και πατήστε Αναζήτηση."
                        ),
                        color = look.muted, fontSize = 14.sp
                    )
                }
                state.bluetoothAudioDevices.forEachIndexed { index, bt ->
                    if (index > 0) Hairline(startInset = 38.dp)
                    OutputRow(
                        iconForRoute(bt.route), bt.name,
                        if (bt.isConnected) AppStrings.tr(lang, "Connected", "Συνδεδεμένο")
                        else AppStrings.tr(lang, "Paired, connect it in Bluetooth settings", "Σε ζεύξη, συνδέστε το από το Bluetooth"),
                        bt.isActive, "voice_bt_device_${bt.deviceId}"
                    ) { onSelectRoute(bt.route, bt.deviceId.takeIf { it > 0 }) }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(AppStrings.tr(lang, "Done", "Τέλος"), color = look.accent)
            }
        },
        dismissButton = {
            TextButton(onClick = onSearchBluetooth, modifier = Modifier.testTag("voice_bt_search_btn")) {
                Text(AppStrings.tr(lang, "Scan", "Αναζήτηση"), color = look.accent)
            }
        }
    )
}

@Composable
private fun OutputRow(icon: ImageVector, name: String, detail: String, active: Boolean, tag: String, onClick: () -> Unit) {
    val look = chatLook()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(tag)
            .selectable(selected = active, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 52.dp)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Icon(icon, contentDescription = null, tint = look.accent, modifier = Modifier.size(24.dp))
        Column(Modifier.weight(1f)) {
            Text(name, color = look.ink, fontSize = 16.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Medium)
            if (detail.isNotBlank()) Text(detail, color = look.muted, fontSize = 13.sp)
        }
        if (active) Icon(Icons.Default.Check, contentDescription = null, tint = look.accent, modifier = Modifier.size(22.dp))
    }
}

private fun routeName(route: AudioRoute, lang: String): String = when (route) {
    AudioRoute.EARPIECE -> AppStrings.tr(lang, "Earpiece", "Ακουστικό")
    AudioRoute.SPEAKER -> AppStrings.tr(lang, "Speaker", "Ηχείο")
    AudioRoute.WIRED_HEADSET -> AppStrings.tr(lang, "Headphones", "Ακουστικά")
    AudioRoute.BLUETOOTH_SCO -> "Bluetooth"
    AudioRoute.BLE_AUDIO -> route.label
}

// Legacy wrapper retained for backward test compatibility
@Composable
fun VoiceHubScreen(
    state: MeshUiState,
    onSelectAudioRoute: (AudioRoute) -> Unit,
    onJoinPttChannel: (String) -> Unit,
    onToggleCourtesyBeep: (Boolean) -> Unit,
    onToggleConferenceMute: (String) -> Unit,
    onKickConferencePeer: (String) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit = {}
) {
    Column(
        modifier = modifier.fillMaxSize().testTag("voice_hub_screen"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        VoiceHubHeaderCard(state = state, onSelectAudioRoute = onSelectAudioRoute)
        ConferenceGridPanel(peers = state.conferencePeers, onToggleMutePeer = onToggleConferenceMute, onKickPeer = onKickConferencePeer, lang = state.appLanguage)
        WalkieTalkieDeckPanel(
            channels = state.pttChannels,
            activeChannelId = state.activePttChannelId,
            courtesyBeepEnabled = state.pttCourtesyBeepEnabled,
            onJoinChannel = onJoinPttChannel,
            onToggleCourtesyBeep = onToggleCourtesyBeep,
            lang = state.appLanguage
        )
        content()
    }
}

private fun iconForRoute(route: AudioRoute): ImageVector = when (route) {
    AudioRoute.EARPIECE -> Icons.Default.Hearing
    AudioRoute.SPEAKER -> Icons.AutoMirrored.Filled.VolumeUp
    AudioRoute.WIRED_HEADSET -> Icons.Default.HeadsetMic
    AudioRoute.BLUETOOTH_SCO -> Icons.Default.BluetoothAudio
    AudioRoute.BLE_AUDIO -> Icons.Default.BluetoothConnected
}

@Preview(name = "Phone Call Page (Idle)", showBackground = true)
@Composable
fun PreviewPhoneDialerPage() {
    PulseMeshTheme(themePreset = ThemePreset.PRACTICAL_TACTICAL, themeBrightness = ThemeBrightness.DARK) {
        Surface(color = LocalPulseTokens.current.palette.background) {
            PulseVoiceHubScreen(
                state = MeshUiState(
                    nodes = listOf(
                        MeshNode(id = "0xA1B2", callsign = "Bravo-02", hopCount = 1, transports = setOf("BLE 1M")),
                        MeshNode(id = "0xC3D4", callsign = "Sierra-04", hopCount = 2, transports = setOf("BLE 1M"))
                    )
                ),
                duplexCallState = DuplexCallState(),
                onStartCall = {}, onStartGroupCall = {}, onEndCall = {}, onToggleMute = {},
                onToggleSpeaker = {}, onStartPtt = {}, onStopPtt = {}, onAcceptCall = {},
                onDeclineCall = {}, onReplayLastRx = {}, onSelectAudioRoute = {},
                onJoinPttChannel = {}, onToggleCourtesyBeep = {}, onToggleConferenceMute = {},
                onKickConferencePeer = {}
            )
        }
    }
}

@Preview(name = "Phone Call Page (Active Call)", showBackground = true)
@Composable
fun PreviewPhoneActiveCallPage() {
    PulseMeshTheme(themePreset = ThemePreset.PRACTICAL_TACTICAL, themeBrightness = ThemeBrightness.DARK) {
        Surface(color = LocalPulseTokens.current.palette.background) {
            PulseVoiceHubScreen(
                state = MeshUiState(unifiedCallState = UnifiedCallState(privacy = CallPrivacy.ENCRYPTED)),
                duplexCallState = DuplexCallState(isInCall = true, peerCallsign = "Bravo-02", durationSeconds = 95, isSpeakerphoneOn = true),
                onStartCall = {}, onStartGroupCall = {}, onEndCall = {}, onToggleMute = {},
                onToggleSpeaker = {}, onStartPtt = {}, onStopPtt = {}, onAcceptCall = {},
                onDeclineCall = {}, onReplayLastRx = {}, onSelectAudioRoute = {},
                onJoinPttChannel = {}, onToggleCourtesyBeep = {}, onToggleConferenceMute = {},
                onKickConferencePeer = {}
            )
        }
    }
}

@Preview(name = "Phone Call Page (Open Group Call, Greek)", showBackground = true)
@Composable
fun PreviewPhoneOpenGroupCallPage() {
    PulseMeshTheme(themePreset = ThemePreset.PRACTICAL_TACTICAL, themeBrightness = ThemeBrightness.DARK) {
        Surface(color = LocalPulseTokens.current.palette.background) {
            PulseVoiceHubScreen(
                state = MeshUiState(appLanguage = "el", unifiedCallState = UnifiedCallState(privacy = CallPrivacy.OPEN_ONLINE)),
                duplexCallState = DuplexCallState(isInCall = true, peerCallsign = "Group Call (Alpha, Bravo)", durationSeconds = 12),
                onStartCall = {}, onStartGroupCall = {}, onEndCall = {}, onToggleMute = {},
                onToggleSpeaker = {}, onStartPtt = {}, onStopPtt = {}, onAcceptCall = {},
                onDeclineCall = {}, onReplayLastRx = {}, onSelectAudioRoute = {},
                onJoinPttChannel = {}, onToggleCourtesyBeep = {}, onToggleConferenceMute = {},
                onKickConferencePeer = {}
            )
        }
    }
}

@Preview(name = "Phone Call Page (Idle, Greek)", showBackground = true)
@Composable
fun PreviewPhoneDialerPageGreek() {
    PulseMeshTheme(themePreset = ThemePreset.CLEAN_MESSENGER, themeBrightness = ThemeBrightness.LIGHT) {
        Surface(color = LocalPulseTokens.current.palette.background) {
            PulseVoiceHubScreen(
                state = MeshUiState(
                    appLanguage = "el",
                    nodes = listOf(MeshNode(id = "0xA1B2", callsign = "Bravo-02", transports = setOf("BLE 1M")))
                ),
                duplexCallState = DuplexCallState(),
                onStartCall = {}, onStartGroupCall = {}, onEndCall = {}, onToggleMute = {},
                onToggleSpeaker = {}, onStartPtt = {}, onStopPtt = {}, onAcceptCall = {},
                onDeclineCall = {}, onReplayLastRx = {}, onSelectAudioRoute = {},
                onJoinPttChannel = {}, onToggleCourtesyBeep = {}, onToggleConferenceMute = {},
                onKickConferencePeer = {}, onOpenSos = {}
            )
        }
    }
}
