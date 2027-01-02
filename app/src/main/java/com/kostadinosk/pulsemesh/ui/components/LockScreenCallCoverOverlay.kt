// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Hearing
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.model.CallTexts
import com.kostadinosk.pulsemesh.service.CallSignalingState
import com.kostadinosk.pulsemesh.service.DuplexCallState
import com.kostadinosk.pulsemesh.ui.screens.ChatAvatar
import com.kostadinosk.pulsemesh.ui.screens.voice.CallControl
import com.kostadinosk.pulsemesh.ui.screens.voice.CallControlKind
import com.kostadinosk.pulsemesh.ui.screens.voice.CallControls
import com.kostadinosk.pulsemesh.ui.screens.voice.CallFactPill
import com.kostadinosk.pulsemesh.ui.theme.ChatTypography
import com.kostadinosk.pulsemesh.ui.theme.chatBackground
import com.kostadinosk.pulsemesh.ui.theme.chatLook
import com.kostadinosk.pulsemesh.util.AppStrings.tr
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState

/**
 * The call page shown over the lock screen while a call rings or runs: answer, decline, mute, speaker and end,
 * without unlocking the phone and with nothing else of the app on it.
 */
@Composable
fun LockScreenCallCoverOverlay(
    state: MeshUiState,
    duplexCallState: DuplexCallState,
    onAcceptCall: () -> Unit,
    onDeclineCall: () -> Unit,
    onEndCall: () -> Unit,
    onToggleMute: () -> Unit,
    onToggleSpeaker: () -> Unit,
    onDismissToApp: () -> Unit,
    modifier: Modifier = Modifier,
    isDeviceLocked: Boolean = false
) = ChatTypography {
    val lang = state.appLanguage
    val look = chatLook()
    val signalingState = if (state.callState != CallSignalingState.IDLE) state.callState else duplexCallState.signalingState
    val isIncoming = signalingState == CallSignalingState.RINGING_INCOMING
    val isRingingOut = signalingState == CallSignalingState.RINGING_OUTGOING

    val peerCallsign = duplexCallState.peerCallsign
        .ifBlank { state.remoteCallerName }
        .ifBlank { state.incomingPrivateCall?.callsign ?: state.activePrivateCallNode?.callsign ?: tr(lang, "Unknown caller", "Άγνωστος καλών") }
    val peerId = duplexCallState.peerNodeId
        .ifBlank { state.remoteCallerId }
        .ifBlank { state.incomingPrivateCall?.id ?: state.activePrivateCallNode?.id ?: "" }
    val timer = "%02d:%02d".format(duplexCallState.durationSeconds / 60, duplexCallState.durationSeconds % 60)
    val privacy = state.unifiedCallState.privacy

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .chatBackground(look)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .testTag("lock_screen_call_cover_overlay"),
        contentAlignment = Alignment.Center
    ) {
        val small = maxHeight < 560.dp
        val avatar = if (small) 80.dp else 148.dp
        Column(
            modifier = Modifier.widthIn(max = 640.dp).fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 24.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Box(Modifier.clearAndSetSemantics {}) { ChatAvatar(null, "dm_$peerId", peerCallsign, avatar, lang) }
                Spacer(Modifier.height(if (small) 10.dp else 26.dp))
                Text(peerCallsign, color = look.ink, fontWeight = FontWeight.Bold, fontSize = 31.sp, lineHeight = 37.sp, textAlign = TextAlign.Center)
                Text(
                    text = when {
                        isIncoming -> tr(lang, "Incoming voice call...", "Εισερχόμενη φωνητική κλήση...")
                        isRingingOut -> tr(lang, "Calling...", "Κλήση...")
                        else -> timer
                    },
                    color = look.muted, fontSize = 17.sp, fontFamily = look.metaFont, textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 6.dp)
                )
                if (CallTexts.of(privacy, lang).isNotBlank()) {
                    Spacer(Modifier.height(if (small) 10.dp else 22.dp))
                    CallFactPill(privacy, CallTexts.of(privacy, lang))
                }
            }

            CallControls {
                if (isIncoming) {
                    CallControl(Icons.Default.CallEnd, tr(lang, "Decline", "Απόρριψη"), CallControlKind.END, onDeclineCall, "lock_call_decline_btn")
                    CallControl(Icons.Default.Call, tr(lang, "Accept", "Αποδοχή"), CallControlKind.ACCEPT, onAcceptCall, "lock_call_accept_btn")
                } else {
                    CallControl(
                        if (duplexCallState.isMuted) Icons.Default.MicOff else Icons.Default.Mic,
                        if (duplexCallState.isMuted) tr(lang, "Unmute", "Άνοιγμα") else tr(lang, "Mute", "Σίγαση"),
                        if (duplexCallState.isMuted) CallControlKind.MUTED else CallControlKind.PLAIN, onToggleMute, "lock_call_mute_btn"
                    )
                    CallControl(
                        if (duplexCallState.isSpeakerphoneOn) Icons.AutoMirrored.Filled.VolumeUp else Icons.Default.Hearing,
                        if (duplexCallState.isSpeakerphoneOn) tr(lang, "Speaker", "Ηχείο") else tr(lang, "Earpiece", "Ακουστικό"),
                        if (duplexCallState.isSpeakerphoneOn) CallControlKind.ON else CallControlKind.PLAIN, onToggleSpeaker,
                        "lock_call_speaker_btn"
                    )
                    CallControl(Icons.Default.CallEnd, tr(lang, "End", "Τέλος"), CallControlKind.END, onEndCall, "lock_call_end_btn")
                }
            }

            TextButton(
                onClick = onDismissToApp,
                modifier = Modifier.padding(vertical = if (small) 4.dp else 16.dp).heightIn(min = 48.dp).testTag("lock_call_open_app_btn")
            ) {
                Text(
                    if (isDeviceLocked) tr(lang, "Unlock to open the app", "Ξεκλειδώστε για να ανοίξει η εφαρμογή")
                    else tr(lang, "Open the app", "Άνοιγμα εφαρμογής"),
                    color = look.accent, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Preview(name = "Lock screen call, English")
@Composable
private fun PreviewLockScreenCallCover() = PreviewCover("en")

@Preview(name = "Lock screen call, Greek")
@Composable
private fun PreviewLockScreenCallCoverGreek() = PreviewCover("el")

@Composable
private fun PreviewCover(lang: String) = com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme {
    LockScreenCallCoverOverlay(
        state = MeshUiState(appLanguage = lang, callState = CallSignalingState.RINGING_INCOMING),
        duplexCallState = DuplexCallState(),
        onAcceptCall = {}, onDeclineCall = {}, onEndCall = {}, onToggleMute = {}, onToggleSpeaker = {}, onDismissToApp = {}
    )
}
