// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import android.app.Application
import java.util.Locale
import java.util.Date
import java.text.SimpleDateFormat
import org.robolectric.annotation.GraphicsMode
import org.junit.Assert.assertEquals
import com.kostadinosk.pulsemesh.ui.screens.chatName
import com.kostadinosk.pulsemesh.model.EVERYONE_EMPTY_PREVIEW
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.unit.Density
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.CompositionLocalProvider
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
import com.kostadinosk.pulsemesh.model.MeshNode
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

    private val note = "Only you and Maria can read this chat"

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

    private fun shareLocation(state: MeshUiState, sent: MutableList<String>) {
        compose.setContent { PulseMeshTheme { MeshChatScreen(state = state, onSendMessage = { sent += it }, onBroadcastGpsPin = { sent += "broadcast" }) } }
        compose.onNodeWithTag("chat_thread_more_button").performClick()
        compose.onNodeWithTag("chat_share_position_btn").performClick()
        compose.waitForIdle()
    }

    @Test fun myLocationGoesOnlyIntoThisChatAndAsksFirst() {
        val sent = mutableListOf<String>()
        shareLocation(MeshUiState(conversations = listOf(everyone, maria), selectedThreadId = maria.threadId, userLatitude = 37.983812, userLongitude = 23.727538), sent)
        assertEquals(emptyList<String>(), sent)
        compose.onNodeWithTag("share_position_send").performClick()
        compose.waitForIdle()
        assertEquals(listOf("My location: 37.98381, 23.72754"), sent)
    }

    @Test fun anUnknownLocationCannotBeSent() {
        val sent = mutableListOf<String>()
        shareLocation(MeshUiState(conversations = listOf(everyone, maria), selectedThreadId = maria.threadId, userLatitude = 0.0, userLongitude = 0.0), sent)
        compose.onNodeWithText("Your location is not known yet").assertIsDisplayed()
        compose.onNodeWithTag("share_position_send").assertDoesNotExist()
        assertEquals(emptyList<String>(), sent)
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

    /** A 320 dp phone with large text. */
    private fun narrow(state: MeshUiState) = compose.setContent {
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, 1.5f)) {
            PulseMeshTheme { MeshChatScreen(state = state, onSendMessage = {}, onBroadcastGpsPin = {}, onOpenSos = {}) }
        }
    }

    private fun assertWhole(text: String) {
        val node = compose.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
        val results = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        val layout = results.first()
        assertTrue("'$text' is cut off", (0 until layout.lineCount).none { layout.isLineEllipsized(it) })
        assertTrue("'$text' is clipped", !layout.didOverflowHeight)
    }

    private val crew = ChatConversation(
        threadId = "group_1", title = "Maria (2 nodes)", isChannel = false, isEncrypted = true,
        isGroup = true, groupId = "g1", memberIds = listOf("0x1111", "0x2222")
    )

    @Test fun groupsHaveTheirOwnAvatar() {
        show(MeshUiState(conversations = listOf(everyone, maria, crew)))
        compose.onNode(hasTestTag("conversation_card_group_1") and hasContentDescription("Group")).assertExists()
        compose.onNode(hasTestTag("conversation_card_dm_0x1111") and hasContentDescription("Group")).assertDoesNotExist()
    }

    @Test fun groupAvatarIsNamedInGreek() {
        show(MeshUiState(appLanguage = "el", conversations = listOf(everyone, crew)))
        compose.onNode(hasTestTag("conversation_card_group_1") and hasContentDescription("Ομάδα")).assertExists()
    }

    @Test fun everyoneRowShowsItsLastMessageAndTime() {
        val at = System.currentTimeMillis()
        show(MeshUiState(conversations = listOf(everyone.copy(lastMessageText = "Bring water", lastTimestamp = at))))
        compose.onNodeWithText("Bring water").assertIsDisplayed()
        compose.onNodeWithText(SimpleDateFormat("HH:mm", Locale.US).format(Date(at))).assertIsDisplayed()
        compose.onNodeWithText("Anyone with PulseMesh can read this").assertDoesNotExist()
    }

    @Test fun emptyEveryoneRowKeepsTheWarning() {
        val empty = everyone.copy(lastMessageText = EVERYONE_EMPTY_PREVIEW, lastTimestamp = System.currentTimeMillis())
        show(MeshUiState(conversations = listOf(empty)))
        compose.onNodeWithText("Anyone with PulseMesh can read this").assertIsDisplayed()
        compose.onNodeWithText(EVERYONE_EMPTY_PREVIEW).assertDoesNotExist()
    }

    @Test fun aContactCannotPassAsEveryone() {
        for (fake in listOf("Everyone", "everyone", "Όλοι", "ΟΛΟΙ")) {
            val contact = maria.copy(title = "$fake (0x1111)")
            assertEquals("$fake (0x1111)", chatName(contact, listOf(everyone, contact), "en"))
            assertEquals("$fake (0x1111)", chatName(maria.copy(title = fake), listOf(everyone), "el"))
        }
    }

    @Test fun webPortalMessagesMeanNoNote() {
        verify()
        val fromBrowser = MeshPacket(
            id = "w1", sourceId = "0x1111", destId = "0xAAAA", sourceCallsign = "Maria", type = PacketType.TEXT,
            content = "Hi", hops = 1, transport = "WEB PORTAL", rawHexBadge = "[w1]", isIncoming = true
        )
        thread(maria, listOf(fromBrowser))
        compose.onNodeWithText(note).assertDoesNotExist()
    }

    @Test fun aContactOnTheBrowserPortalMeansNoNoteInGreek() {
        verify()
        show(MeshUiState(
            appLanguage = "el", conversations = listOf(everyone, maria), selectedThreadId = maria.threadId,
            nodes = listOf(MeshNode(id = "0x1111", callsign = "Maria", transports = setOf("WEB PORTAL")))
        ))
        compose.onNodeWithText("Μόνο εσείς και Maria", substring = true).assertDoesNotExist()
    }

    @Test fun verifiedContactShowsTheNoteInGreek() {
        verify()
        thread(maria, lang = "el")
        compose.onNodeWithText("Μόνο εσείς και Maria", substring = true).assertIsDisplayed()
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    @Test fun headerWarningAndNameAreWholeOnANarrowPhone() {
        val contact = maria.copy(title = "Αλεξάνδρα (0x1111)")
        narrow(MeshUiState(appLanguage = "el", conversations = listOf(everyone, contact), selectedThreadId = contact.threadId))
        assertWhole("Άγνωστη επαφή. Κρυπτογραφημένη συνομιλία.")
        assertWhole("Αλεξάνδρα")
        compose.onNodeWithTag("top_bar_sos_btn").assertIsDisplayed()
        compose.onNodeWithTag("chat_thread_more_button").assertIsDisplayed()
        compose.onAllNodesWithTag("chat_direct_call_button").assertCountEquals(if (BuildConfig.IS_FULL_FLAVOR) 1 else 0)
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    @Test fun retryAndReactionsStayUsableOnANarrowPhone() {
        val stuck = MeshPacket(
            id = "m2", sourceId = "0xAAAA", destId = "0x1111", sourceCallsign = "Me", type = PacketType.TEXT,
            content = "Πού είσαι;", hops = 0, rawHexBadge = "[m2]", isIncoming = false, isPinned = true,
            timestamp = System.currentTimeMillis() - 60_000, reactions = mapOf("👍" to listOf("0x1111"))
        )
        narrow(MeshUiState(appLanguage = "el", conversations = listOf(everyone, maria), selectedThreadId = maria.threadId, activeThreadPackets = listOf(stuck)))
        compose.onNodeWithTag("retry_send_message_prompt_m2").assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        assertWhole("Επανάληψη")
        compose.onNodeWithTag("reaction_m2_👍").assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
    }

    @Test fun insideAChatPermissionsAndLinkStatusStayReachable() {
        var opened = false
        compose.setContent {
            PulseMeshTheme {
                PulseMeshTopBar(
                    state = MeshUiState(hasRequiredPermissions = false, showPermissionsBanner = true),
                    mode = TopBarMode.WARNINGS_ONLY,
                    onOpenTelemetryDrawer = { opened = true }
                )
            }
        }
        compose.onNodeWithTag("top_bar_grant_perms_btn").assertIsDisplayed()
        compose.onNodeWithTag("top_bar_mesh_status_pill").assertIsDisplayed().performClick()
        assertTrue(opened)
    }

    @Test fun insideAChatTheTopBarKeepsOnlyWarnings() {
        compose.setContent {
            PulseMeshTheme { PulseMeshTopBar(state = MeshUiState(isSosActive = true), mode = TopBarMode.WARNINGS_ONLY) }
        }
        compose.onNodeWithTag("top_bar_sos_banner").assertIsDisplayed()
        compose.onNodeWithTag("top_bar_sos_btn").assertDoesNotExist()
    }
}
