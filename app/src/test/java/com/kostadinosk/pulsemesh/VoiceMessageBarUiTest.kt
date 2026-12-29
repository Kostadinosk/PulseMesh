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
    private val recording = DuplexCallState(isRecordingVoicemail = true, peerCallsign = "Maria", durationSeconds = 7)

    private fun show(state: MeshUiState) = compose.setContent {
        PulseMeshTheme {
            PersistentMiniCallBar(
                state = state, duplexCallState = recording,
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
    fun `the call page itself needs no bar`() {
        show(MeshUiState(selectedTabIndex = 2))
        compose.onNodeWithTag("persistent_mini_call_bar").assertDoesNotExist()
    }
}
