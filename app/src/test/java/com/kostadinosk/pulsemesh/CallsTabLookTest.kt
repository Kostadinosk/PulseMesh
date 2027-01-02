// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.kostadinosk.pulsemesh.model.ChatConversation
import com.kostadinosk.pulsemesh.model.MeshNode
import com.kostadinosk.pulsemesh.service.CallQualityMeter
import com.kostadinosk.pulsemesh.service.CallSignalingState
import com.kostadinosk.pulsemesh.service.DuplexCallState
import com.kostadinosk.pulsemesh.ui.components.LockScreenCallCoverOverlay
import com.kostadinosk.pulsemesh.ui.screens.voice.PulseVoiceHubScreen
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Calls tab in the chat look: the moved controls still do their job, and it says only what is true. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class CallsTabLookTest {
    @get:Rule val compose = createComposeRule()

    private val calls = mutableListOf<String>()
    private val events = mutableListOf<String>()

    private val maria = MeshNode(id = "0xA1", callsign = "Maria", hopCount = 1, transports = setOf("BLE 1M"))
    private val alex = MeshNode(id = "0xA2", callsign = "Alex", hopCount = 2, transports = setOf("BLE 1M"))
    private val eleni = ChatConversation(threadId = "dm_0xE1", title = "Eleni", isChannel = false, isEncrypted = true, peerNodeId = "0xE1")
    private val idle = MeshUiState(nodes = listOf(maria, alex), conversations = listOf(eleni))

    @After fun tearDown() = CallQualityMeter.reset()

    private fun show(state: MeshUiState = idle, call: DuplexCallState = DuplexCallState()) = compose.setContent {
        PulseMeshTheme {
            PulseVoiceHubScreen(
                state = state, duplexCallState = call,
                onStartCall = { calls += "${it.id} ${it.callsign}" }, onStartGroupCall = { events += "group" },
                onEndCall = { events += "end" }, onToggleMute = { events += "mute" }, onToggleSpeaker = {},
                onStartPtt = { events += "ptt on" }, onStopPtt = { events += "ptt off" }, onAcceptCall = { events += "accept" }, onDeclineCall = { events += "decline" },
                onReplayLastRx = { events += "replay" }, onSelectAudioRoute = {}, onJoinPttChannel = {},
                onToggleCourtesyBeep = {}, onToggleConferenceMute = {}, onKickConferencePeer = {},
                onStartSelectiveGroupCall = { chosen -> events += "selected " + chosen.joinToString { it.callsign } },
                onOpenSos = { events += "sos" }, onOpenConnectHub = { events += "hub" }, onBack = { events += "back" }
            )
        }
    }

    private fun tap(tag: String) {
        compose.onNodeWithTag(tag).performClick()
        compose.waitForIdle()
    }

    private fun fromMenu(tag: String) {
        tap("voice_menu_btn")
        tap(tag)
    }

    private fun shown(text: String) = compose.onNodeWithText(text).assertIsDisplayed()
    private fun count(tag: String) = compose.onAllNodesWithTag(tag).fetchSemanticsNodes().size

    @Test fun listSaysOnlyWhoIsReallyNear() {
        show()
        assertEquals("title and segment", 2, compose.onAllNodesWithText("Calls").fetchSemanticsNodes().size)
        compose.onNodeWithTag("top_bar_sos_btn").assertIsDisplayed()
        shown("Call everyone nearby")
        shown("In reach")
        shown("Not encrypted. Anyone nearby can listen.")
        shown("Over Bluetooth")
        shown("Through 1 phone")
        shown("Not in reach")
        tap("phone_group_call_btn")
        tap("voice_call_btn_0xE1")
        tap("voice_call_btn_0xA1")
        assertEquals(listOf("group"), events)
        assertEquals(listOf("0xE1 Eleni", "0xA1 Maria"), calls)
    }

    @Test fun menuKeepsCallByUsernameAndChosenPeople() {
        show()
        fromMenu("voice_menu_dial")
        compose.onNodeWithTag("phone_quick_dial_input").performTextInput("@nikos")
        tap("phone_quick_dial_btn")
        assertEquals(listOf("0xnikos @nikos"), calls)

        fromMenu("voice_selective_group_toggle")
        tap("voice_peer_row_0xA2")
        tap("phone_call_selected_group_btn")
        assertEquals(listOf("selected Alex"), events)
    }

    @Test fun menuKeepsAudioShareAndGroupRoom() {
        show()
        fromMenu("voice_menu_connect_hub")
        assertEquals(listOf("hub"), events)
        fromMenu("voice_quick_route_pill")
        compose.onNodeWithTag("voice_audio_picker_dialog").assertIsDisplayed()
        compose.onNodeWithText("Done").performClick()
        fromMenu("voice_segment_2")
        tap("voice_room_join_btn")
        assertEquals(listOf("hub", "group"), events)
    }

    @Test fun aLockedMicClosesWhenItsPageIsLeft() {
        show()
        tap("voice_segment_1")
        fromMenu("voice_ptt_lock_btn")
        tap("voice_segment_0")
        assertEquals(listOf("ptt on", "ptt off"), events)
        tap("voice_segment_1")
        assertEquals("no lock is left over", 0, count("voice_ptt_lock_btn"))
        assertEquals(listOf("ptt on", "ptt off"), events)
    }

    @Test fun walkieTalkieNamesWhoIsNearAndKeepsLockAndReplay() {
        show()
        tap("voice_segment_1")
        compose.onNodeWithTag("call_privacy_label").assertIsDisplayed()
        compose.onNodeWithTag("voice_ptt_hold_button").assertIsDisplayed()
        shown("2 people in reach")
        shown("Maria, Alex")
        fromMenu("voice_ptt_replay_btn")
        fromMenu("voice_ptt_lock_btn")
        tap("voice_ptt_lock_btn")
        assertEquals(listOf("replay", "ptt on", "ptt off"), events)
        fromMenu("walkie_audio_route_bar")
        compose.onNodeWithTag("voice_audio_picker_dialog").assertIsDisplayed()
    }

    @Test fun walkieTalkieWithNobodyNear() {
        show(MeshUiState())
        tap("voice_segment_1")
        shown("Nobody in reach yet")
    }

    private val inCall = DuplexCallState(
        signalingState = CallSignalingState.IN_CALL_ACTIVE, isInCall = true,
        peerNodeId = "0xA1", peerCallsign = "Maria", durationSeconds = 134
    )

    @Test fun callPageHasBackMenuAndThreeButtons() {
        show(call = inCall)
        shown("02:14")
        tap("phone_call_mute_btn")
        tap("phone_call_end_btn")
        tap("voice_call_back_btn")
        fromMenu("phone_call_sos_btn")
        assertEquals(listOf("mute", "end", "back", "sos"), events)
        fromMenu("phone_call_audio_picker_btn")
        compose.onNodeWithTag("voice_audio_picker_dialog").assertIsDisplayed()
    }

    @Test fun connectionQualityOnlyFromTheMeter() {
        CallQualityMeter.update(100, 0)
        show(call = inCall)
        shown("02:14")
        shown("Good connection.")
    }

    @Test fun silenceIsSaidInsteadOfGoodConnection() {
        CallQualityMeter.update(100, 0)
        show(call = inCall.copy(peerSilentSeconds = 12))
        shown("02:14")
        shown("No sound from the other phone for 12 s.")
    }

    @Test fun voiceMessageCanBeSeenAndSent() {
        show(call = DuplexCallState(isRecordingVoicemail = true, voicemailMicOn = true, peerNodeId = "0xA1", peerCallsign = "Maria", voicemailPromptText = "SPEAK YOUR MESSAGE"))
        shown("SPEAK YOUR MESSAGE")
        shown("Hang up and send")
        tap("phone_call_end_btn")
        assertEquals(listOf("end"), events)
        assertEquals("leaving would hide an open microphone", 0, count("voice_call_back_btn"))
    }

    @Test fun greek() {
        show(idle.copy(appLanguage = "el"))
        assertEquals(2, compose.onAllNodesWithText("Κλήσεις").fetchSemanticsNodes().size)
        shown("Κλήση όλων των κοντινών")
        shown("Μέσω 1 κινητού")
        shown("Εκτός εμβέλειας")
    }

    @Test fun stoppedVoiceMessageSaysSoAndStillSends() {
        show(call = DuplexCallState(
            isRecordingVoicemail = true, voicemailCaptureEnded = true, voiceFramesSent = 40,
            peerNodeId = "0xA1", peerCallsign = "Maria", voicemailPromptText = "SPEAK YOUR MESSAGE"
        ))
        shown("Recording stopped, microphone off")
        shown("Hang up to send what was recorded.")
        compose.onNodeWithText("Voice message, microphone on").assertDoesNotExist()
        compose.onNodeWithText("SPEAK YOUR MESSAGE").assertDoesNotExist()
        shown("Hang up and send")
        tap("phone_call_end_btn")
        assertEquals(listOf("end"), events)
    }

    @Test fun encryptedOnlyWithAKey() {
        show(MeshUiState(nodes = listOf(maria.copy(publicKeyBase64 = "k"), alex.copy(isKeyChangedWarning = true))))
        shown("Encrypted, over Bluetooth")
        shown("Security key changed")
    }

    @Test fun incomingCallCanBeAnsweredOrDeclined() {
        show(call = DuplexCallState(signalingState = CallSignalingState.RINGING_INCOMING, peerNodeId = "0xA1", peerCallsign = "Maria"))
        tap("phone_call_accept_btn")
        tap("phone_call_decline_btn")
        assertEquals(listOf("accept", "decline"), events)
    }

    @Test fun lockScreenCoverKeepsItsControls() {
        var call by mutableStateOf(DuplexCallState(signalingState = CallSignalingState.RINGING_INCOMING, peerCallsign = "Maria"))
        compose.setContent {
            PulseMeshTheme {
                LockScreenCallCoverOverlay(
                    state = MeshUiState(), duplexCallState = call, onAcceptCall = { events += "accept" },
                    onDeclineCall = { events += "decline" }, onEndCall = { events += "end" }, onToggleMute = { events += "mute" },
                    onToggleSpeaker = { events += "speaker" }, onDismissToApp = { events += "open" }, isDeviceLocked = true
                )
            }
        }
        shown("Maria")
        tap("lock_call_accept_btn")
        tap("lock_call_decline_btn")
        call = inCall
        compose.waitForIdle()
        shown("02:14")
        tap("lock_call_mute_btn")
        tap("lock_call_speaker_btn")
        tap("lock_call_end_btn")
        shown("Unlock to open the app")
        tap("lock_call_open_app_btn")
        assertEquals(listOf("accept", "decline", "mute", "speaker", "end", "open"), events)
    }
}
