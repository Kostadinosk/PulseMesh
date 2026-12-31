// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import com.kostadinosk.pulsemesh.model.ChatConversation
import com.kostadinosk.pulsemesh.model.MeshNode
import com.kostadinosk.pulsemesh.model.MeshPacket
import com.kostadinosk.pulsemesh.model.PacketType
import com.kostadinosk.pulsemesh.model.QuickStatusCode
import com.kostadinosk.pulsemesh.ui.screens.LastMessage
import com.kostadinosk.pulsemesh.ui.screens.MeshChatScreen
import com.kostadinosk.pulsemesh.ui.screens.lastMessage
import com.kostadinosk.pulsemesh.ui.screens.packetPreview
import com.kostadinosk.pulsemesh.ui.screens.chat.reachLine
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What the chat list says about the last message, messages in a row, and the controls that moved. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w390dp-h844dp")
class ChatRowsAndRunsTest {

    @get:Rule
    val compose = createComposeRule()

    private val now = System.currentTimeMillis()

    private fun packet(id: String, incoming: Boolean = false, state: String = "SENT", at: Long = now, text: String = "text $id") = MeshPacket(
        id = id, sourceId = if (incoming) "0x1111" else "0xAAAA", destId = "0x1111", sourceCallsign = if (incoming) "Maria" else "Me",
        type = PacketType.TEXT, content = text, hops = 0, rawHexBadge = "[$id]", isIncoming = incoming, timestamp = at, deliveryStatus = state
    )

    private fun maria(last: MeshPacket? = null, group: Boolean = false) = ChatConversation(
        threadId = "dm_0x1111", title = "Maria (0x1111)", isChannel = false, isEncrypted = true, isGroup = group,
        peerNodeId = "0x1111", peerCallsign = "Maria", lastPacket = last, isEmpty = last == null
    )

    private val everyone = ChatConversation(threadId = "channel_primary", title = "All", isChannel = true, isEncrypted = false, isEmpty = true)

    private fun node(seen: Long = now, hops: Int = 1, vararg transports: String = arrayOf("BLE")) =
        MeshNode(id = "0x1111", callsign = "Maria", transports = transports.toSet(), lastSeenMs = seen, hopCount = hops)

    private fun show(state: MeshUiState, bluetoothOff: Boolean = false, onStatus: (QuickStatusCode) -> Unit = {}, onAdd: (String) -> Unit = {}) =
        compose.setContent {
            PulseMeshTheme {
                MeshChatScreen(
                    state = state, onSendMessage = onAdd, onBroadcastGpsPin = {}, onOpenSos = {},
                    onSendQuickStatus = onStatus, bluetoothOff = bluetoothOff
                )
            }
        }

    private fun thread(vararg packets: MeshPacket, nodes: List<MeshNode> = emptyList(), bluetoothOff: Boolean = false) = show(
        MeshUiState(conversations = listOf(everyone, maria()), selectedThreadId = "dm_0x1111", activeThreadPackets = packets.toList(), nodes = nodes),
        bluetoothOff
    )

    private fun words(last: MeshPacket?, group: Boolean = false) = lastMessage(maria(last, group), "Maria", "en")

    @Test fun theListSaysWhatReallyHappenedToTheLastMessage() {
        assertEquals(LastMessage("text a"), words(packet("a", incoming = true)))
        assertEquals(LastMessage("Maria: text a"), words(packet("a", incoming = true), group = true))
        assertEquals(LastMessage("You: text a", "Read"), words(packet("a", state = "READ")))
        assertEquals(LastMessage("You: text a", "Received"), words(packet("a", state = "RECEIVED")))
        assertEquals(LastMessage("You: text a", "On its way"), words(packet("a", state = "RELAYED")))
        assertEquals(LastMessage("Not sent: text a"), words(packet("a", state = "NOT_SENT")))
        assertEquals(LastMessage("Waiting until Maria can be reached"), words(packet("a", state = "QUEUED")))
        assertEquals(LastMessage("Their encryption key has not arrived yet"), words(null))
    }

    @Test fun aPayloadIsNeverShownAsText() {
        assertEquals("Voice message, 0:12", packetPreview(packet("v", text = "[[PM_VOICENOTE]]:x").copy(voiceDurationMs = 12_000), "en"))
        assertEquals("Photo", packetPreview(packet("p", text = "[[PM_IMAGE]]:abcd"), "en"))
        assertEquals("Φωτογραφία: Θέα", packetPreview(packet("p", text = "[[PM_IMAGE]]:abcd||Θέα"), "el"))
    }

    @Test fun theStatusLineNamesTheLink() {
        assertEquals("Not in reach", reachLine(null, "en"))
        assertEquals("In reach, Bluetooth", reachLine(node(), "en"))
        assertEquals("In reach, through 2 phones", reachLine(node(hops = 3), "en"))
        assertEquals("Σε εμβέλεια, μέσω 1 κινητού", reachLine(node(hops = 2), "el"))
    }

    @Test fun onlySomeoneHeardLatelyIsInReach() {
        thread(nodes = listOf(node()))
        compose.onNodeWithTag("chat_status_line").assertTextContains("In reach, Bluetooth")
        compose.onNodeWithTag("in_reach_dot_dm_0x1111", useUnmergedTree = true).assertExists()
    }

    @Test fun someoneNotHeardForLongIsNotInReach() {
        thread(nodes = listOf(node(seen = now - 600_000)))
        compose.onNodeWithTag("chat_status_line").assertTextContains("Not in reach")
        compose.onNodeWithTag("in_reach_dot_dm_0x1111", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test fun withBluetoothOffABluetoothLinkDoesNotCount() {
        thread(nodes = listOf(node()), bluetoothOff = true)
        compose.onNodeWithTag("chat_status_line").assertTextContains("Not in reach")
    }

    @Test fun messagesInARowShareOneState() {
        thread(packet("c", state = "READ", at = now - 1000), packet("b", state = "READ", at = now - 2000), packet("a", state = "READ", at = now - 3000))
        compose.onNodeWithTag("message_delivery_status_c", useUnmergedTree = true).assertTextContains("read")
        compose.onNodeWithTag("message_delivery_status_b", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("message_delivery_status_a", useUnmergedTree = true).assertDoesNotExist()
        val gap = compose.onNodeWithTag("bubble_c").fetchSemanticsNode().boundsInRoot.top - compose.onNodeWithTag("bubble_b").fetchSemanticsNode().boundsInRoot.bottom
        assertEquals(3f, gap / compose.density.density, 1f)
    }

    @Test fun aFailedOrWaitingMessageInTheMiddleSaysSo() {
        thread(
            packet("d", state = "READ", at = now - 1000), packet("c", state = "NOT_SENT", at = now - 2000),
            packet("b", state = "QUEUED", at = now - 3000), packet("a", state = "READ", at = now - 4000)
        )
        compose.onNodeWithTag("message_delivery_status_c", useUnmergedTree = true).assertTextContains("not sent")
        compose.onNodeWithTag("message_delivery_status_b", useUnmergedTree = true).assertTextContains("waiting")
        compose.onNodeWithTag("message_delivery_status_a", useUnmergedTree = true).assertTextContains("read")
    }

    @Test fun quickStatusIsInTheNewChatMenuAndSaysWhoReadsIt() {
        val sent = mutableListOf<QuickStatusCode>()
        show(MeshUiState(conversations = listOf(everyone)), onStatus = { sent += it })
        compose.onNodeWithTag("chat_new_button").performClick()
        compose.onNodeWithTag("quick_status_expand_toggle").performClick()
        compose.onNodeWithText("Anyone with PulseMesh can read it.", substring = true).assertExists()
        compose.onNodeWithTag("quick_status_NEED_WATER").performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(listOf(QuickStatusCode.NEED_WATER), sent)
        compose.onNodeWithTag("quick_status_dialog").assertDoesNotExist()
    }

    @Test fun finishedStepsAreTicked() {
        show(MeshUiState(conversations = listOf(everyone, maria()), showFirstRunGuide = true, operatorCallsign = "Kostas"))
        val done = hasStateDescription("Done")
        compose.onNodeWithTag("conversation_list_lazy").performScrollToNode(hasText("Say hello"))
        compose.onNodeWithText("You are Kostas").assertExists()
        assertTrue(done.matches(compose.onNodeWithTag("first_run_step_1").fetchSemanticsNode()))
        assertTrue(done.matches(compose.onNodeWithTag("first_run_step_2").fetchSemanticsNode()))
        assertTrue(!done.matches(compose.onNodeWithTag("first_run_step_3").fetchSemanticsNode()))
        compose.onNodeWithTag("first_run_add_contact").assertDoesNotExist()
        compose.onNodeWithTag("first_run_dismiss").assertExists()
    }

    @Test fun theComposerSendsAndEmptiesTheField() {
        val sent = mutableListOf<String>()
        show(MeshUiState(conversations = listOf(everyone), selectedThreadId = "channel_primary"), onAdd = { sent += it })
        compose.onNodeWithTag("chat_input_field").performTextInput("hello")
        compose.onNodeWithContentDescription("Send message").assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(listOf("hello"), sent)
        compose.onNodeWithTag("chat_input_field").assert(!hasText("hello"))
    }

    @Test fun talkBackCanRecordWithoutHolding() {
        thread()
        val action = compose.onNodeWithTag("chat_voice_note_hold_btn").fetchSemanticsNode().config[SemanticsActions.OnClick]
        assertEquals("record hands free", action.label)
        compose.onNodeWithTag("chat_voice_note_hold_btn").performSemanticsAction(SemanticsActions.OnClick)
    }
}
