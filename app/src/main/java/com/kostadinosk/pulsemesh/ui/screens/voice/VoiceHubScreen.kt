// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens.voice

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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import com.kostadinosk.pulsemesh.mesh.PeerProximity
import com.kostadinosk.pulsemesh.service.CallQualityMeter
import com.kostadinosk.pulsemesh.ui.components.SosButton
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
import androidx.compose.material.icons.filled.CheckCircle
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
import androidx.compose.material3.Checkbox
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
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

    val people = callPeople(state, System.currentTimeMillis())
    val nearby = people.filter { it.isNearby }
    val look = chatLook()

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("voice_hub_screen"),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 4.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = AppStrings.tr(lang, "Calls", "Κλήσεις"),
                color = look.ink,
                fontWeight = FontWeight.Bold,
                fontSize = 26.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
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
                val output = state.activeAudioDeviceName.ifBlank { state.activeAudioRoute.label }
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
            if (onOpenSos != null) {
                SosButton(state, onOpenSos, shape = look.shape)
            }
        }

        SegmentedChoice(
            labels = listOf(AppStrings.tr(lang, "Calls", "Κλήσεις"), AppStrings.tr(lang, "Walkie-talkie", "Ασύρματος")),
            selected = selectedSegment,
            onSelect = { selectedSegment = it }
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
                nearbyCount = nearby.size,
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
                    isPttLocked = false
                    onStopPtt()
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
                CallPrivacyLabel(openVoicePrivacy(state.isInternetEnabled), lang)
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

private val LocalCallsLanguage = staticCompositionLocalOf { "en" }

private const val SEGMENT_CALLS = 0
private const val SEGMENT_WALKIE = 1
private const val SEGMENT_ROOM = 2

/** One row of the call list. */
private data class CallPerson(val node: MeshNode, val name: String, val threadId: String, val isNearby: Boolean, val status: String)

private fun sameIdKey(id: String) = id.trim().uppercase().removePrefix("0X")

/** Who is around, then the people of the private chats who are not. "Nearby" is only for a radio heard lately. */
private fun callPeople(state: MeshUiState, nowMs: Long): List<CallPerson> {
    val lang = state.appLanguage
    val chats = state.conversations.filter { !it.isChannel && !it.isGroup && !it.peerNodeId.isNullOrBlank() }
        .associateBy { sameIdKey(it.peerNodeId.orEmpty()) }
    val away = AppStrings.tr(lang, "Not nearby", "Όχι κοντά")
    val around = state.nodes.filter { !it.isSelf && it.id.isNotBlank() }.distinctBy { sameIdKey(it.id) }.map { node ->
        val isNearby = PeerProximity.isNearby(node.transports, node.lastSeenMs, nowMs)
        val others = node.hopCount - 1
        val status = when {
            !isNearby && "WEB PORTAL" in node.transports -> AppStrings.tr(lang, "On your hotspot page", "Στη σελίδα του hotspot σας")
            !isNearby -> away
            others <= 0 -> AppStrings.tr(lang, "Nearby", "Κοντά")
            others == 1 -> AppStrings.tr(lang, "Through 1 other phone", "Μέσω 1 άλλου κινητού")
            else -> AppStrings.tr(lang, "Through $others other phones", "Μέσω $others άλλων κινητών")
        }
        CallPerson(node, node.callsign, chats[sameIdKey(node.id)]?.threadId ?: "dm_${node.id}", isNearby, status)
    }
    val listed = around.map { sameIdKey(it.node.id) }.toSet()
    val others = chats.filterKeys { it !in listed }.values.map { chat ->
        val name = chatName(chat, state.conversations, lang)
        CallPerson(MeshNode(id = chat.peerNodeId.orEmpty(), callsign = name), name, chat.threadId, false, away)
    }
    return around.sortedBy { !it.isNearby } + others.sortedBy { it.name.lowercase() }
}

/** The round "more" button and its menu. */
@Composable
private fun CallsMenu(lang: String, items: @Composable ColumnScope.(close: () -> Unit) -> Unit) {
    val look = chatLook()
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.testTag("voice_menu_btn")) {
            Icon(Icons.Default.MoreVert, contentDescription = AppStrings.tr(lang, "More", "Περισσότερα"), tint = look.ink)
        }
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
private fun SegmentedChoice(labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    val look = chatLook()
    Row(
        modifier = Modifier
            .widthIn(max = 640.dp)
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(look.shape)
            .background(look.field)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        labels.forEachIndexed { index, label ->
            val active = index == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 40.dp)
                    .clip(look.shape)
                    .then(if (active) Modifier.background(look.fill) else Modifier)
                    .then(look.outLine?.takeIf { active }?.let { Modifier.border(1.dp, it, look.shape) } ?: Modifier)
                    .selectable(selected = active, role = Role.Tab) { onSelect(index) }
                    .padding(horizontal = 8.dp)
                    .testTag("voice_segment_$index"),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    color = if (active) look.onFill else look.muted,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                    fontSize = 14.sp,
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
private fun FilledAction(text: String, icon: ImageVector, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val look = chatLook()
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = look.shape,
        border = look.outLine?.let { BorderStroke(1.dp, it) },
        colors = ButtonDefaults.buttonColors(containerColor = Color.Transparent, contentColor = look.onFill),
        contentPadding = PaddingValues(0.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (enabled) Modifier.background(look.fill) else Modifier.background(look.field))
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
    nearbyCount: Int,
    isChoosing: Boolean,
    chosen: Set<String>,
    onChoose: (String) -> Unit,
    onStartCall: (MeshNode) -> Unit,
    onStartGroupCall: () -> Unit,
    onCallChosen: (List<MeshNode>) -> Unit,
    onCancelChoice: () -> Unit,
    modifier: Modifier = Modifier
) = CompositionLocalProvider(LocalCallsLanguage provides state.appLanguage) {
    val lang = state.appLanguage
    val look = chatLook()
    Column(
        modifier = modifier
            .widthIn(max = 640.dp)
            .fillMaxWidth()
            .padding(top = 10.dp)
            .clip(look.sheetShape)
            .background(look.panel)
            .testTag("phone_dialer_page")
    ) {
        LazyColumn(modifier = Modifier.weight(1f), contentPadding = PaddingValues(vertical = 8.dp)) {
            item {
                if (isChoosing) {
                    Text(
                        text = AppStrings.tr(lang, "Select people to call (${chosen.size})", "Επιλέξτε άτομα (${chosen.size})"),
                        color = look.muted,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                } else {
                    PersonRow(
                        avatar = { ChatAvatar(null, EVERYONE_THREAD, "", 44.dp, lang) },
                        name = AppStrings.tr(lang, "Call everyone nearby", "Κλήση όλων των κοντινών"),
                        status = when (nearbyCount) {
                            0 -> AppStrings.tr(lang, "Group call, nobody nearby right now", "Ομαδική κλήση, κανείς κοντά τώρα")
                            1 -> AppStrings.tr(lang, "Group call with 1 person", "Ομαδική κλήση με 1 άτομο")
                            else -> AppStrings.tr(lang, "Group call with $nearbyCount people", "Ομαδική κλήση με $nearbyCount άτομα")
                        },
                        onClick = onStartGroupCall,
                        modifier = Modifier.testTag("phone_group_call_btn"),
                        trailing = { CallButton(null, onStartGroupCall) }
                    )
                    CallPrivacyLabel(
                        openVoicePrivacy(state.isInternetEnabled), lang,
                        Modifier.padding(start = 72.dp, end = 16.dp, bottom = 4.dp)
                    )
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
                            text = AppStrings.tr(lang, "No nearby contacts yet", "Δεν βρέθηκαν κοντινές επαφές"),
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
                            fontSize = 13.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
            items(people, key = { "person_${it.node.id}" }) { person ->
                val isChecked = person.node.id in chosen
                val call = { onStartCall(person.node) }
                PersonRow(
                    avatar = {
                        Box {
                            ChatAvatar(null, person.threadId, person.name, 44.dp, lang)
                            if (person.isNearby) {
                                Box(
                                    Modifier.align(Alignment.BottomEnd).size(13.dp).clip(CircleShape)
                                        .background(look.base.last()).padding(2.dp).clip(CircleShape).background(look.online)
                                )
                            }
                        }
                    },
                    name = person.name,
                    status = person.status,
                    onClick = { if (isChoosing) onChoose(person.node.id) else call() },
                    modifier = Modifier.testTag("voice_peer_row_${person.node.id}"),
                    trailing = {
                        if (isChoosing) {
                            Icon(
                                imageVector = if (isChecked) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                                contentDescription = if (isChecked) AppStrings.tr(lang, "Selected", "Επιλεγμένο")
                                else AppStrings.tr(lang, "Not selected", "Μη επιλεγμένο"),
                                tint = if (isChecked) look.accent else look.muted,
                                modifier = Modifier.size(24.dp)
                            )
                        } else {
                            CallButton(person, call)
                        }
                    }
                )
            }
        }
        if (isChoosing) {
            val chosenPeers = people.map { it.node }.filter { it.id in chosen }
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                FilledAction(
                    text = AppStrings.tr(lang, "Call Selected (${chosenPeers.size})", "Κλήση Επιλεγμένων (${chosenPeers.size})"),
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
    trailing: @Composable () -> Unit
) {
    val look = chatLook()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        avatar()
        Column(modifier = Modifier.weight(1f)) {
            Text(name, color = look.ink, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(status, color = look.muted, fontFamily = look.metaFont, fontSize = 13.sp)
        }
        trailing()
    }
}

/** The call button at the end of a row; [person] is null for the call to everyone. */
@Composable
private fun CallButton(person: CallPerson?, onClick: () -> Unit) {
    val look = chatLook()
    val lang = LocalCallsLanguage.current
    IconButton(
        onClick = onClick,
        modifier = Modifier
            .size(48.dp)
            .clip(look.shape)
            .background(look.field)
            .testTag(if (person == null) "voice_call_everyone_btn" else "voice_call_btn_${person.node.id}")
    ) {
        Icon(
            Icons.Outlined.Call,
            contentDescription = if (person == null) AppStrings.tr(lang, "Call everyone nearby", "Κλήση όλων των κοντινών")
            else AppStrings.tr(lang, "Call ${person.name}", "Κλήση: ${person.name}"),
            tint = look.accent,
            modifier = Modifier.size(22.dp)
        )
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
            .clip(look.shape)
            .background(look.note)
            .padding(horizontal = 14.dp, vertical = 8.dp)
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
    BoxWithConstraints(modifier = modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        val circle = (maxHeight * 0.45f).coerceIn(132.dp, 232.dp)
        Column(
            modifier = Modifier
                .widthIn(max = 640.dp)
                .fillMaxWidth()
                .heightIn(min = maxHeight)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically)
        ) {
            NotePill { CallPrivacyLabel(openVoicePrivacy(state.isInternetEnabled), lang) }
            Box(
                modifier = Modifier
                    .size(circle)
                    .clip(CircleShape)
                    .then(if (pressed) Modifier.background(danger) else Modifier.background(look.fill))
                    .then(look.outLine?.let { Modifier.border(2.dp, it, CircleShape) } ?: Modifier)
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
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val tint = if (pressed) Color.White else look.onFill
                    Icon(
                        Icons.Default.Mic,
                        contentDescription = AppStrings.tr(lang, "Hold to talk", "Κρατήστε για να μιλήσετε"),
                        tint = tint,
                        modifier = Modifier.size(56.dp)
                    )
                    Text(
                        text = if (pressed) AppStrings.tr(lang, "Talking...", "Εκπομπή...") else AppStrings.tr(lang, "Hold to talk", "Κρατήστε"),
                        color = tint,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                }
            }
            if (isLocked) {
                FilledAction(
                    text = AppStrings.tr(lang, "Unlock mic", "Ξεκλείδωμα μικροφώνου"),
                    icon = Icons.Default.LockOpen,
                    onClick = onUnlock,
                    modifier = Modifier.widthIn(max = 320.dp).testTag("voice_ptt_lock_btn")
                )
            }
            if (state.activeSpeakingBanner.isNotBlank()) {
                Text(
                    state.activeSpeakingBanner, color = look.accent, fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                )
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = when (nearbyNames.size) {
                        0 -> AppStrings.tr(lang, "Nobody nearby right now", "Κανείς κοντά τώρα")
                        1 -> AppStrings.tr(lang, "1 person nearby", "1 άτομο κοντά")
                        else -> AppStrings.tr(lang, "${nearbyNames.size} people nearby", "${nearbyNames.size} άτομα κοντά")
                    },
                    color = look.ink,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                if (nearbyNames.isNotEmpty()) {
                    Text(
                        nearbyNames.joinToString(", "), color = look.muted, fontSize = 13.sp,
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
        isInActiveCall -> when (quality.takeUnless { isSilent }) {
            CallQualityMeter.Level.GOOD -> AppStrings.tr(lang, "$timer, good connection", "$timer, καλή σύνδεση")
            CallQualityMeter.Level.WEAK -> AppStrings.tr(lang, "$timer, weak connection", "$timer, αδύναμη σύνδεση")
            CallQualityMeter.Level.POOR -> AppStrings.tr(lang, "$timer, poor connection, move closer", "$timer, κακή σύνδεση, πλησιάστε")
            else -> timer
        }
        call.callPhase == WhatsAppCallPhase.RINGING -> AppStrings.tr(lang, "Ringing...", "Κουδουνίζει...")
        else -> AppStrings.tr(lang, "Calling...", "Κλήση...")
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("phone_active_call_page"),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            // While a voice message records, leaving this page would hide an open microphone.
            if (onBack != null && !isVoiceMessage) {
                IconButton(onClick = onBack, modifier = Modifier.testTag("voice_call_back_btn")) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = AppStrings.tr(lang, "Back to Chats", "Πίσω στις συνομιλίες"), tint = look.ink)
                }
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
            verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically)
        ) {
            ChatAvatar(null, threadId, callerName, 120.dp, lang)
            Text(callerName, color = look.ink, fontWeight = FontWeight.Bold, fontSize = 26.sp, textAlign = TextAlign.Center)
            if (call.selectedParticipants.size > 1) {
                Text(call.selectedParticipants.joinToString(", "), color = look.muted, fontSize = 13.sp, textAlign = TextAlign.Center)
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
                fontSize = 15.sp,
                fontFamily = look.metaFont,
                textAlign = TextAlign.Center,
                modifier = Modifier.testTag("whatsapp_call_phase_label")
            )
            if (isSilent) {
                Text(
                    AppStrings.tr(
                        lang, "No sound from the other phone for ${call.peerSilentSeconds} s.",
                        "Δεν ακούγεται το άλλο κινητό εδώ και ${call.peerSilentSeconds} δλ."
                    ),
                    color = look.ink, fontSize = 13.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center
                )
            }
            if (isVoiceMessage) {
                // The request to speak is only true while the recording can still take it.
                val note = when {
                    !call.voicemailCaptureEnded -> call.voicemailPromptText
                    call.voiceFramesSent > 0 -> AppStrings.tr(lang, "Hang up to send what was recorded.", "Τερματίστε για να σταλεί ό,τι καταγράφηκε.")
                    else -> ""
                }
                if (note.isNotBlank()) NotePill { Text(note, color = look.ink, fontSize = 13.sp, textAlign = TextAlign.Center) }
            } else if (state.unifiedCallState.privacy != CallPrivacy.NONE) {
                NotePill { CallPrivacyLabel(state.unifiedCallState.privacy, lang) }
            }
        }

        Row(
            modifier = Modifier
                .widthIn(max = 640.dp)
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 16.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.Top
        ) {
            when {
                isVoiceMessage -> PhoneCircleActionButton(
                    icon = Icons.Default.CallEnd,
                    label = voiceMessageEndLabel(lang, call),
                    containerColor = tokens.statusDanger,
                    contentColor = Color.White,
                    sizeDp = 72,
                    onClick = onEndCall,
                    tag = "phone_call_end_btn"
                )
                isIncomingRinging -> {
                    PhoneCircleActionButton(
                        icon = Icons.Default.CallEnd,
                        label = AppStrings.tr(lang, "Decline", "Απόρριψη"),
                        containerColor = tokens.statusDanger,
                        contentColor = Color.White,
                        sizeDp = 72,
                        onClick = onDeclineCall,
                        tag = "phone_call_decline_btn"
                    )
                    PhoneCircleActionButton(
                        icon = Icons.Default.Call,
                        label = AppStrings.tr(lang, "Accept", "Αποδοχή"),
                        containerColor = tokens.statusOnline,
                        contentColor = Color.Black,
                        sizeDp = 72,
                        onClick = onAcceptCall,
                        tag = "phone_call_accept_btn"
                    )
                }
                else -> {
                    PhoneCircleActionButton(
                        icon = if (call.isMuted) Icons.Default.MicOff else Icons.Default.Mic,
                        label = if (call.isMuted) AppStrings.tr(lang, "Unmute", "Ήχος") else AppStrings.tr(lang, "Mute", "Σίγαση"),
                        containerColor = if (call.isMuted) tokens.statusWarning else look.field,
                        contentColor = if (call.isMuted) Color.Black else look.ink,
                        sizeDp = 64,
                        onClick = onToggleMute,
                        tag = "phone_call_mute_btn"
                    )
                    PhoneCircleActionButton(
                        icon = Icons.Default.CallEnd,
                        label = AppStrings.tr(lang, "End call", "Τερματισμός"),
                        containerColor = tokens.statusDanger,
                        contentColor = Color.White,
                        sizeDp = 72,
                        onClick = onEndCall,
                        tag = "phone_call_end_btn"
                    )
                    AudioRouteButton(
                        state = state,
                        onSelectAudioRoute = onSelectAudioRoute,
                        onSelectBluetoothDevice = onSelectBluetoothDevice,
                        onSearchBluetoothAudio = onSearchBluetoothAudio,
                        onShowAudioPicker = onShowAudioPicker
                    )
                }
            }
        }
    }
}

/** The speaker button: shows where the sound goes and opens the list of outputs. */
@Composable
private fun AudioRouteButton(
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
    Box {
        PhoneCircleActionButton(
            icon = iconForRoute(state.activeAudioRoute),
            label = when (state.activeAudioRoute) {
                AudioRoute.SPEAKER -> AppStrings.tr(lang, "Speaker", "Ηχείο")
                AudioRoute.EARPIECE -> AppStrings.tr(lang, "Earpiece", "Ακουστικό")
                AudioRoute.WIRED_HEADSET -> AppStrings.tr(lang, "Headset", "Ακουστικά")
                AudioRoute.BLUETOOTH_SCO, AudioRoute.BLE_AUDIO -> state.activeAudioDeviceName.take(10)
            },
            containerColor = if (isLoud) look.accent else look.field,
            contentColor = if (isLoud) look.base.last() else look.ink,
            sizeDp = 64,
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
    val tokens = LocalPulseTokens.current
    val p = tokens.palette
    val coreRoutes = listOf(AudioRoute.SPEAKER, AudioRoute.EARPIECE, AudioRoute.WIRED_HEADSET)
        .filter { it == AudioRoute.SPEAKER || it == AudioRoute.EARPIECE || it in state.availableAudioRoutes }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = p.card,
        shape = tokens.cardShape,
        modifier = Modifier.testTag("voice_audio_picker_dialog"),
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = AppStrings.tr(lang, "Audio & Bluetooth", "Ήχος & Bluetooth"),
                    color = p.textPrimary,
                    fontWeight = FontWeight.Bold,
                    fontSize = 17.sp
                )
                TextButton(
                    onClick = onSearchBluetooth,
                    modifier = Modifier.testTag("voice_bt_search_btn")
                ) {
                    Icon(Icons.Default.BluetoothSearching, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(AppStrings.tr(lang, "Scan BT", "Αναζήτηση BT"), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                coreRoutes.forEach { route ->
                    val active = state.activeAudioRoute == route
                    Surface(
                        color = if (active) tokens.accentPrimary.copy(alpha = 0.18f) else p.surfaceVariant,
                        shape = tokens.buttonShape,
                        border = BorderStroke(1.dp, if (active) tokens.accentPrimary else p.border),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(tokens.buttonShape)
                            .clickable { onSelectRoute(route, null) }
                            .testTag("audio_picker_route_${route.name.lowercase()}")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(iconForRoute(route), contentDescription = null, tint = if (active) tokens.accentPrimary else p.textSecondary, modifier = Modifier.size(18.dp))
                                Text(route.label, color = p.textPrimary, fontWeight = if (active) FontWeight.Bold else FontWeight.Medium, fontSize = 13.sp)
                            }
                            if (active) {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, tint = tokens.accentPrimary, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }

                Text(
                    text = AppStrings.tr(lang, "Bluetooth Audio Devices", "Συσκευές Ήχου Bluetooth"),
                    color = p.textSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(top = 8.dp)
                )

                if (state.bluetoothAudioDevices.isEmpty()) {
                    Text(
                        text = AppStrings.tr(
                            lang,
                            "No Bluetooth headset detected yet. Turn on your headset and tap Scan BT.",
                            "Δεν βρέθηκε ακουστικό Bluetooth. Ενεργοποιήστε το και πατήστε Αναζήτηση BT."
                        ),
                        color = p.textMuted,
                        fontSize = 11.sp
                    )
                } else {
                    state.bluetoothAudioDevices.forEach { bt ->
                        Surface(
                            color = if (bt.isActive) tokens.accentPrimary.copy(alpha = 0.18f) else p.surfaceVariant,
                            shape = tokens.buttonShape,
                            border = BorderStroke(1.dp, if (bt.isActive) tokens.accentPrimary else p.border),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(tokens.buttonShape)
                                .clickable {
                                    onSelectRoute(bt.route, bt.deviceId.takeIf { it > 0 })
                                }
                                .testTag("voice_bt_device_${bt.deviceId}")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(iconForRoute(bt.route), contentDescription = null, tint = if (bt.isConnected) tokens.statusOnline else p.textMuted, modifier = Modifier.size(18.dp))
                                    Column {
                                        Text(bt.name, color = p.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                        Text(
                                            text = if (bt.isConnected) {
                                                AppStrings.tr(lang, "Connected • Tap to route audio", "Συνδεδεμένο • Πατήστε για ήχο")
                                            } else {
                                                AppStrings.tr(lang, "Paired • Connect in Bluetooth", "Ζευγοποιημένο")
                                            },
                                            color = if (bt.isConnected) tokens.statusOnline else p.textSecondary,
                                            fontSize = 10.sp
                                        )
                                    }
                                }
                                if (bt.isActive) {
                                    Icon(Icons.Default.CheckCircle, contentDescription = null, tint = tokens.accentPrimary, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(AppStrings.tr(lang, "Done", "Τέλος"))
            }
        }
    )
}

@Composable
private fun PhoneCircleActionButton(
    icon: ImageVector,
    label: String,
    containerColor: Color,
    contentColor: Color,
    sizeDp: Int,
    onClick: () -> Unit,
    tag: String
) {
    val look = chatLook()
    Column(
        modifier = Modifier.widthIn(max = 120.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Surface(
            color = containerColor,
            shape = CircleShape,
            modifier = Modifier
                .size(sizeDp.dp)
                .clip(CircleShape)
                .clickable { onClick() }
                .testTag(tag)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = label, tint = contentColor, modifier = Modifier.size((sizeDp * 0.42f).dp))
            }
        }
        Text(label, color = look.muted, fontSize = 12.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
    }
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
