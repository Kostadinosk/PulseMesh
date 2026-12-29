// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.components

import com.kostadinosk.pulsemesh.util.AppStrings.tr
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.model.CallTexts
import com.kostadinosk.pulsemesh.service.CallSignalingState
import com.kostadinosk.pulsemesh.service.DuplexCallState
import com.kostadinosk.pulsemesh.ui.theme.*
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState

/** What a voice message is doing, from the real state of the microphone. */
internal fun voiceMessageStatus(lang: String, call: DuplexCallState): String = when {
    call.voicemailMicOn -> tr(lang, "Voice message, microphone on", "Φωνητικό μήνυμα, ανοιχτό μικρόφωνο")
    !call.voicemailCaptureEnded -> tr(lang, "Voice message, microphone off", "Φωνητικό μήνυμα, κλειστό μικρόφωνο")
    call.voiceFramesSent > 0 -> tr(lang, "Recording stopped, microphone off", "Η εγγραφή σταμάτησε, κλειστό μικρόφωνο")
    else -> tr(lang, "Nothing was recorded, microphone off", "Δεν καταγράφηκε τίποτα, κλειστό μικρόφωνο")
}

/** The label of the button that ends a voice message. It offers to send only when there is something. */
internal fun voiceMessageEndLabel(lang: String, call: DuplexCallState): String =
    if (call.voicemailCaptureEnded && call.voiceFramesSent == 0) tr(lang, "Close", "Κλείσιμο")
    else tr(lang, "Hang up and send", "Τερματισμός και αποστολή")

@Composable
fun PersistentMiniCallBar(
    state: MeshUiState,
    duplexCallState: DuplexCallState,
    onReturnToCallScreen: () -> Unit,
    onToggleMute: () -> Unit,
    onAcceptCall: () -> Unit,
    onDeclineCall: () -> Unit,
    onEndCall: () -> Unit,
    modifier: Modifier = Modifier
) {
    val p = LocalPulsePalette.current
    val effectiveSignaling = if (state.callState != CallSignalingState.IDLE) {
        state.callState
    } else {
        duplexCallState.signalingState
    }

    // A voice message records without any call signalling. An open microphone must show on every page.
    val isVoiceMessage = duplexCallState.isRecordingVoicemail && effectiveSignaling == CallSignalingState.IDLE
    val isVisible = (effectiveSignaling != CallSignalingState.IDLE || isVoiceMessage) && state.selectedTabIndex != 2

    AnimatedVisibility(
        visible = isVisible,
        enter = expandVertically(),
        exit = shrinkVertically(),
        modifier = modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
    ) {
        val peerName = duplexCallState.peerCallsign
            .ifBlank { state.remoteCallerName }
            .ifBlank { state.incomingPrivateCall?.callsign ?: state.activePrivateCallNode?.callsign ?: tr(state.appLanguage, "Peer", "Συνομιλητής") }

        val mins = duplexCallState.durationSeconds / 60
        val secs = duplexCallState.durationSeconds % 60
        val timerText = "%02d:%02d".format(mins, secs)

        val accentColor = if (isVoiceMessage) p.red else when (effectiveSignaling) {
            CallSignalingState.RINGING_INCOMING -> p.emerald
            CallSignalingState.RINGING_OUTGOING -> p.cyan
            CallSignalingState.IN_CALL_ACTIVE -> when {
                duplexCallState.isMuted -> p.red
                duplexCallState.isPushToOverrideActive -> p.amber
                duplexCallState.isVoiceTransmitting -> p.emerald
                !duplexCallState.isHighSpeedLink && duplexCallState.isPeerSpeaking -> p.amber
                duplexCallState.isPeerSpeaking -> p.cyan
                else -> p.emerald
            }
            CallSignalingState.IDLE -> p.emerald
        }

        val statusSummary = if (isVoiceMessage) "$timerText • $peerName" else when (effectiveSignaling) {
            CallSignalingState.RINGING_INCOMING -> tr(state.appLanguage, "INCOMING • $peerName", "ΕΙΣΕΡΧΟΜΕΝΗ • $peerName")
            CallSignalingState.RINGING_OUTGOING -> tr(state.appLanguage, "CALLING • $peerName...", "ΚΛΗΣΗ • $peerName...")
            CallSignalingState.IN_CALL_ACTIVE -> {
                val floorShort = when {
                    duplexCallState.isMuted -> tr(state.appLanguage, "MUTED", "ΣΕ ΣΙΓΑΣΗ")
                    duplexCallState.isPushToOverrideActive -> tr(state.appLanguage, "OVERRIDE TX", "TX ΜΕ ΠΑΡΑΚΑΜΨΗ")
                    duplexCallState.isVoiceTransmitting -> tr(state.appLanguage, "TX LIVE", "TX ΖΩΝΤΑΝΑ")
                    !duplexCallState.isHighSpeedLink && duplexCallState.isPeerSpeaking -> tr(state.appLanguage, "RX YIELD", "RX ΠΑΡΑΧΩΡΗΣΗ")
                    duplexCallState.isPeerSpeaking -> tr(state.appLanguage, "RX LIVE", "RX ΖΩΝΤΑΝΑ")
                    else -> tr(state.appLanguage, "READY", "ΕΤΟΙΜΟ")
                }
                "$timerText • $peerName • $floorShort"
            }
            CallSignalingState.IDLE -> ""
        }

        val actionForegroundOnAccent = if (p.isLight || p.isAero) Color.White else Color.Black

        Surface(
            color = if (p.isAero) Color.Transparent else p.card,
            modifier = Modifier
                .fillMaxWidth()
                .aeroGlassPanel(p, cornerRadius = 0.dp, borderColor = accentColor.copy(alpha = 0.75f))
                .border(1.dp, accentColor.copy(alpha = 0.7f))
                .clickable { onReturnToCallScreen() }
                .testTag("persistent_mini_call_bar")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(accentColor)
                )

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = statusSummary,
                        color = p.textPrimary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (isVoiceMessage) voiceMessageStatus(state.appLanguage, duplexCallState)
                        else CallTexts.of(state.unifiedCallState.privacy, state.appLanguage).ifBlank { tr(state.appLanguage, "Tap to open call view", "Πατήστε για την οθόνη κλήσης") },
                        color = accentColor,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (effectiveSignaling == CallSignalingState.RINGING_INCOMING) {
                    IconButton(
                        onClick = onDeclineCall,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(p.red)
                            .aeroGlossOverlay(p, p.red, CircleShape, cornerRadius = 24.dp)
                            .testTag("mini_call_decline_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.CallEnd,
                            contentDescription = tr(state.appLanguage, "Decline Call", "Απόρριψη κλήσης"),
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    IconButton(
                        onClick = onAcceptCall,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(p.emerald)
                            .aeroGlossOverlay(p, p.emerald, CircleShape, cornerRadius = 24.dp)
                            .testTag("mini_call_accept_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Call,
                            contentDescription = tr(state.appLanguage, "Accept Call", "Αποδοχή κλήσης"),
                            tint = actionForegroundOnAccent,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                } else {
                    if (effectiveSignaling == CallSignalingState.IN_CALL_ACTIVE) {
                        IconButton(
                            onClick = onToggleMute,
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(
                                    if (duplexCallState.isMuted) p.redDim else p.surfaceVariant
                                )
                                .border(
                                    1.dp,
                                    if (duplexCallState.isMuted) p.red else p.border,
                                    CircleShape
                                )
                                .testTag("mini_call_mute_button")
                        ) {
                            Icon(
                                imageVector = if (duplexCallState.isMuted) Icons.Default.MicOff else Icons.Default.Mic,
                                contentDescription = if (duplexCallState.isMuted) tr(state.appLanguage, "Unmute", "Άρση σίγασης") else tr(state.appLanguage, "Mute", "Σίγαση"),
                                tint = if (duplexCallState.isMuted) p.red else p.textPrimary,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    IconButton(
                        onClick = onEndCall,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(p.red)
                            .aeroGlossOverlay(p, p.red, CircleShape, cornerRadius = 24.dp)
                            .testTag("mini_call_end_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.CallEnd,
                            contentDescription = if (isVoiceMessage) voiceMessageEndLabel(state.appLanguage, duplexCallState)
                            else tr(state.appLanguage, "End Call", "Τερματισμός κλήσης"),
                            tint = Color.White,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PreviewRecordingBar(lang: String) = PulseMeshTheme {
    PersistentMiniCallBar(
        MeshUiState(appLanguage = lang, selectedTabIndex = 1),
        DuplexCallState(isRecordingVoicemail = true, voicemailMicOn = true, peerCallsign = "Maria", durationSeconds = 7),
        {}, {}, {}, {}, {}
    )
}

@Preview(name = "Voice message bar, English")
@Composable
private fun PreviewVoiceMessageBar() = PreviewRecordingBar("en")

@Preview(name = "Voice message bar, Greek")
@Composable
private fun PreviewVoiceMessageBarGreek() = PreviewRecordingBar("el")
