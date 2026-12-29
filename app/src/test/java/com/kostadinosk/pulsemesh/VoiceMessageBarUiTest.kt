// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.kostadinosk.pulsemesh.service.DuplexCallState
import com.kostadinosk.pulsemesh.ui.components.PersistentMiniCallBar
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A voice message records with no call signalling, so the bar must still show it on every other page. */
@RunWith(RobolectricTestRunner::class)
class VoiceMessageBarUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val events = mutableListOf<String>()
    private val recording = DuplexCallState(isRecordingVoicemail = true, voicemailMicOn = true, peerCallsign = "Maria", durationSeconds = 7)

    private fun show(state: MeshUiState, call: DuplexCallState = recording) = compose.setContent {
        PulseMeshTheme {
            PersistentMiniCallBar(
                state = state, duplexCallState = call,
                onReturnToCallScreen = { events += "return" }, onToggleMute = { events += "mute" },
                onAcceptCall = {}, onDeclineCall = {}, onEndCall = { events += "end" }
            )
        }
    }

    @Test
    fun `while recording, other tabs show the bar with a way back and a way to send`() {
        show(MeshUiState(selectedTabIndex = 1))
        compose.onNodeWithTag("persistent_mini_call_bar").assertIsDisplayed()
        compose.onNodeWithText("00:07 • Maria").assertIsDisplayed()
        compose.onNodeWithText("Voice message, microphone on").assertIsDisplayed()
        compose.onNodeWithTag("mini_call_mute_button").assertDoesNotExist()
        compose.onNodeWithContentDescription("Hang up and send").performClick()
        compose.onNodeWithTag("persistent_mini_call_bar").performClick()
        assertEquals(listOf("end", "return"), events)
    }

    @Test
    fun `the bar is in Greek`() {
        show(MeshUiState(selectedTabIndex = 3, appLanguage = "el"))
        compose.onNodeWithText("Φωνητικό μήνυμα, ανοιχτό μικρόφωνο").assertIsDisplayed()
        compose.onNodeWithContentDescription("Τερματισμός και αποστολή").assertIsDisplayed()
    }

    @Test
    fun `after the capture stops the bar says so and still sends`() {
        show(MeshUiState(selectedTabIndex = 1), recording.copy(voicemailMicOn = false, voicemailCaptureEnded = true, voiceFramesSent = 50))
        compose.onNodeWithText("Recording stopped, microphone off").assertIsDisplayed()
        compose.onNodeWithText("Voice message, microphone on").assertDoesNotExist()
        compose.onNodeWithContentDescription("Hang up and send").performClick()
        assertEquals(listOf("end"), events)
    }

    @Test
    fun `when nothing was recorded the bar offers only to close`() {
        show(MeshUiState(selectedTabIndex = 1), recording.copy(voicemailMicOn = false, voicemailCaptureEnded = true))
        compose.onNodeWithText("Nothing was recorded, microphone off").assertIsDisplayed()
        compose.onNodeWithContentDescription("Hang up and send").assertDoesNotExist()
        compose.onNodeWithContentDescription("Close").performClick()
        assertEquals(listOf("end"), events)
    }

    @Test
    fun `before the microphone opens the bar does not say it is on`() {
        show(MeshUiState(selectedTabIndex = 1), recording.copy(voicemailMicOn = false, durationSeconds = 0))
        compose.onNodeWithText("Voice message, microphone off").assertIsDisplayed()
    }

    @Test
    fun `the call page itself needs no bar`() {
        show(MeshUiState(selectedTabIndex = 2))
        compose.onNodeWithTag("persistent_mini_call_bar").assertDoesNotExist()
    }
}
