// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import android.app.Application
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.kostadinosk.pulsemesh.model.ChatConversation
import com.kostadinosk.pulsemesh.model.KeyNotice
import com.kostadinosk.pulsemesh.model.MeshPacket
import com.kostadinosk.pulsemesh.model.PacketType
import com.kostadinosk.pulsemesh.ui.components.PulseMeshTopBar
import com.kostadinosk.pulsemesh.ui.components.TopBarMode
import com.kostadinosk.pulsemesh.ui.screens.MeshChatScreen
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.util.DevicePreferences
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The chat screens in the approved look. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChatLookUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val everyone = ChatConversation(
        threadId = "channel_primary", title = "Public Mesh Broadcast (ALL)", isChannel = true,
        isEncrypted = false, isPinned = true
    )
    private val maria = ChatConversation(
        threadId = "dm_0x1111", title = "Maria (0x1111)", isChannel = false, isEncrypted = true,
        peerNodeId = "0x1111", peerCallsign = "Maria", lastMessageText = "See you at the north gate", unreadCount = 2
    )

    private fun show(state: MeshUiState) = compose.setContent {
        PulseMeshTheme { MeshChatScreen(state = state, onSendMessage = {}, onBroadcastGpsPin = {}, onOpenSos = {}) }
    }

    private fun thread(convo: ChatConversation, packets: List<MeshPacket> = emptyList(), lang: String = "en") =
        show(MeshUiState(appLanguage = lang, conversations = listOf(everyone, convo), selectedThreadId = convo.threadId, activeThreadPackets = packets))

    private fun verify() = DevicePreferences(ApplicationProvider.getApplicationContext<Application>())
        .run {
            trustAndUpdatePeerPublicKey("0x1111", com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.generateKeyPair().publicKeyBase64)
            markPeerExplicitlyVerified("0x1111")
        }

    private val note = "Only you and Maria can read this chat."

    @Test fun listHasEveryoneFirstSearchAndNewChat() {
        show(MeshUiState(conversations = listOf(maria, everyone)))
        compose.onNodeWithText("Everyone").assertIsDisplayed()
        compose.onNodeWithText("Anyone with PulseMesh can read this").assertIsDisplayed()
        compose.onNodeWithText("Maria").assertIsDisplayed()
        compose.onNodeWithText("Messages").assertDoesNotExist()
        compose.onNodeWithTag("chat_search_bar").assertIsDisplayed()
        compose.onNodeWithTag("chat_new_button").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val first = compose.onNodeWithTag("conversation_card_channel_primary").fetchSemanticsNode().boundsInRoot.top
        assertTrue(first < compose.onNodeWithTag("conversation_card_dm_0x1111").fetchSemanticsNode().boundsInRoot.top)
    }

    @Test fun newChatOffersUsernameGroupAndConnect() {
        show(MeshUiState(conversations = listOf(everyone)))
        compose.onNodeWithTag("chat_new_button").performClick()
        compose.onNodeWithTag("chat_connect_username_button").assertExists()
        compose.onNodeWithTag("create_new_group_button").assertExists()
    }

    @Test fun listInGreek() {
        show(MeshUiState(appLanguage = "el", conversations = listOf(everyone)))
        compose.onNodeWithText("Όλοι").assertIsDisplayed()
        compose.onNodeWithText("Νέα συνομιλία").assertIsDisplayed()
    }

    @Test fun verifiedContactShowsTheNoteAndKeepsControls() {
        verify()
        thread(maria)
        compose.onNodeWithText(note).assertIsDisplayed()
        compose.onNodeWithTag("top_bar_sos_btn").assertIsDisplayed()
        compose.onAllNodesWithTag("chat_direct_call_button").assertCountEquals(if (BuildConfig.IS_FULL_FLAVOR) 1 else 0)
        compose.onNodeWithTag("chat_thread_more_button").performClick()
        compose.onNodeWithTag("chat_safety_number_btn").assertExists()
    }

    @Test fun unverifiedContactHasNoNote() {
        thread(maria)
        compose.onNodeWithText(note).assertDoesNotExist()
        compose.onNodeWithText("Unknown contact", substring = true).assertIsDisplayed()
    }

    @Test fun changedKeyHasTheWarningAndNoNote() {
        verify()
        thread(maria.copy(keyNotice = KeyNotice.CHANGED, isKeyChangedWarning = true))
        compose.onNodeWithTag("key_change_notice").assertIsDisplayed()
        compose.onNodeWithText(note).assertDoesNotExist()
    }

    @Test fun everyoneChatSaysAnyoneCanReadIt() {
        show(MeshUiState(conversations = listOf(everyone), selectedThreadId = "channel_primary"))
        compose.onNodeWithText("Anyone with PulseMesh can read this").assertIsDisplayed()
    }

    @Test fun messageActionsAppearOnTap() {
        val mine = MeshPacket(
            id = "m1", sourceId = "0xAAAA", destId = "0x1111", sourceCallsign = "Me", type = PacketType.TEXT,
            content = "Hello", hops = 0, rawHexBadge = "[m1]", isIncoming = false
        )
        thread(maria, listOf(mine))
        compose.onNodeWithTag("bubble_reply_btn_m1").assertDoesNotExist()
        compose.onNodeWithTag("bubble_m1").performClick()
        compose.onNodeWithTag("bubble_reply_btn_m1").assertIsDisplayed()
        compose.onNodeWithTag("bubble_unsend_btn_m1").assertExists()
    }

    @Test fun chatListTopBarHasTitleStatusAndSos() {
        compose.setContent {
            PulseMeshTheme { PulseMeshTopBar(state = MeshUiState(activePeerCount = 2), mode = TopBarMode.CHAT_LIST) }
        }
        compose.onNodeWithText("Chats").assertIsDisplayed()
        compose.onNodeWithTag("top_bar_mesh_status_pill").assertIsDisplayed()
        compose.onNodeWithTag("top_bar_sos_btn").assertIsDisplayed()
        compose.onNodeWithTag("top_bar_connect_hub_btn").assertDoesNotExist()
    }

    @Test fun insideAChatTheTopBarKeepsOnlyWarnings() {
        compose.setContent {
            PulseMeshTheme { PulseMeshTopBar(state = MeshUiState(isSosActive = true), mode = TopBarMode.WARNINGS_ONLY) }
        }
        compose.onNodeWithTag("top_bar_sos_banner").assertIsDisplayed()
        compose.onNodeWithTag("top_bar_sos_btn").assertDoesNotExist()
    }
}
