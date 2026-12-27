// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.kostadinosk.pulsemesh.model.CallKind
import com.kostadinosk.pulsemesh.model.CallPrivacy
import com.kostadinosk.pulsemesh.model.CallTexts
import com.kostadinosk.pulsemesh.model.UnifiedCallState
import com.kostadinosk.pulsemesh.model.callPrivacyOf
import com.kostadinosk.pulsemesh.service.CallSignalingState
import com.kostadinosk.pulsemesh.service.DuplexCallState
import com.kostadinosk.pulsemesh.ui.screens.voice.PulseVoiceHubScreen
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The screens say who can listen, and never more than is true. */
@RunWith(RobolectricTestRunner::class)
class CallLabelsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun labelSaysOnlyWhatIsTrue() {
        for (keys in listOf(true, false)) for (web in listOf(true, false)) for (online in listOf(true, false)) {
            val open = if (online) CallPrivacy.OPEN_ONLINE else CallPrivacy.OPEN_NEARBY
            assertEquals(CallPrivacy.NONE, callPrivacyOf(null, keys, web, online))
            assertEquals(open, callPrivacyOf(CallKind.OPEN_GROUP, keys, web, online))
            assertEquals(if (keys) CallPrivacy.ENCRYPTED else CallPrivacy.SETTING_UP, callPrivacyOf(CallKind.CONTACT, keys, web, online))
            assertEquals(if (web) CallPrivacy.ENCRYPTED else CallPrivacy.SETTING_UP, callPrivacyOf(CallKind.WEB, keys, web, online))
        }
        for (p in CallPrivacy.values().filter { it != CallPrivacy.NONE }) {
            assertNotEquals(CallTexts.of(p, "en"), CallTexts.of(p, "el"))
            assertFalse("E2EE" in CallTexts.of(p, "en"))
        }
        assertEquals(CallPrivacy.NONE, UnifiedCallState().privacy)
        assertFalse("nothing is encrypted by default", UnifiedCallState().isE2eeVerified)
        assertEquals("", UnifiedCallState().codecLabel)
    }

    private fun show(state: MeshUiState, call: DuplexCallState = DuplexCallState()) = compose.setContent {
        PulseMeshTheme {
            PulseVoiceHubScreen(
                state = state, duplexCallState = call, onStartCall = {}, onStartGroupCall = {}, onEndCall = {}, onToggleMute = {},
                onToggleSpeaker = {}, onStartPtt = {}, onStopPtt = {}, onAcceptCall = {}, onDeclineCall = {}, onReplayLastRx = {},
                onSelectAudioRoute = {}, onJoinPttChannel = {}, onToggleCourtesyBeep = {}, onToggleConferenceMute = {}, onKickConferencePeer = {}
            )
        }
    }

    private fun assertShown(text: String) = compose.onNodeWithText(text).assertIsDisplayed()

    @Test fun callPageShowsTheLabelOfTheCall() {
        val call = DuplexCallState(signalingState = CallSignalingState.IN_CALL_ACTIVE, isInCall = true, peerCallsign = "Bravo")
        show(MeshUiState(unifiedCallState = UnifiedCallState(privacy = CallPrivacy.OPEN_NEARBY)), call)
        compose.onNodeWithTag("call_privacy_label").assertIsDisplayed()
        assertShown("Not encrypted. Anyone nearby can listen.")
        assertEquals(0, compose.onAllNodesWithText("ncrypted call", substring = true).fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodesWithText("End-to-end", substring = true).fetchSemanticsNodes().size)
    }

    @Test fun callPageInGreekWhileKeysAreMade() {
        val call = DuplexCallState(signalingState = CallSignalingState.RINGING_OUTGOING, isRinging = true, peerCallsign = "Bravo")
        show(MeshUiState(appLanguage = "el", unifiedCallState = UnifiedCallState(privacy = CallPrivacy.SETTING_UP)), call)
        assertShown("Ρύθμιση κρυπτογράφησης...")
    }

    @Test fun walkieTalkieSaysThatItIsOpen() {
        show(MeshUiState(isInternetEnabled = true))
        compose.onNodeWithTag("voice_segment_1").performClick()
        assertShown("Not encrypted. Anyone nearby, or online with this channel's key, can listen.")
    }

    @Test fun textAboutACallIsShownWhereCallsAreMade() {
        show(MeshUiState(callNotice = CallTexts.guest("en")))
        assertShown(CallTexts.guest("en"))
    }
}
