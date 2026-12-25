// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord
import com.kostadinosk.pulsemesh.service.PeerKeyPolicy
import com.kostadinosk.pulsemesh.service.WebClientRegistration
import com.kostadinosk.pulsemesh.viewmodel.MeshViewModel
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A chat with messages but without a key belongs to someone, and nothing says who. Whoever offers a key for it can
 * be anyone, so only the user can say that the key is the contact's.
 */
@RunWith(RobolectricTestRunner::class)
class ChatWithoutKeyTest : PeerIdentityTestBase() {

    private var ending = 0xD100

    private fun nextShort() = "0x" + (ending++).toString(16).uppercase()

    private fun clean() {
        newViewModel().run {
            persistentChatManager.getAllThreadIds().filter { it.startsWith("dm_") }.forEach { persistentChatManager.deleteThread(it) }
        }
        setUp()
    }

    /** A phone with "private history" in the chat with [id], but no key for it. */
    private fun phoneWithChat(id: String, isRestored: Boolean): MeshViewModel {
        clean()
        if (!isRestored) {
            newViewModel().run { oldMessage("dm_$id", "private history", incoming = true); idle() }
            return newViewModel().also { idle() }
        }
        val message = JSONObject().put("id", "m1").put("content", "private history").put("isIncoming", true)
            .put("sourceCallsign", "Alpha").put("timestamp", System.currentTimeMillis() - 3_600_000L)
        val json = JSONObject().put("v", 1).put("threads", JSONObject().put("dm_$id", JSONArray().put(message)))
        return newViewModel().also { it.restoreAccountSnapshotFromJson(json.toString()); it.refreshConversationsList(); idle() }
    }

    private fun claimOf(p: Phone, nodeId: String) = TacticalE2eeManager.signUsernameClaim(
        UsernameClaimRecord(
            username = "alpha", displayName = "Alpha", nodeId = nodeId, publicKeyBase64 = p.pk, saltHex = "",
            claimedAt = System.currentTimeMillis()
        ),
        p.keys.privateKeyBase64
    )

    /** Everything that can bring a key without the user. */
    private val offers: Map<String, (MeshViewModel, Phone, String) -> Unit> = linkedMapOf(
        "announcement" to { vm, p, id -> vm.receive(announce(p, srcId = id)) },
        "presence" to { vm, p, id -> vm.receive(packet(p, "HEARTBEAT", srcId = id)) },
        "plaintext" to { vm, p, id -> vm.receive(packet(p, "CHAT", "hello", srcId = id, dst = vm.uiState.value.localNodeId)) },
        "message" to { vm, p, id -> vm.receive(dm(vm, p, "hello", srcId = id)) },
        "signed position" to { vm, p, id -> vm.receive(packet(p, "GPS_BEACON", srcId = id).signedBy(p)) },
        "call" to { vm, p, id -> vm.receive(packet(p, "CALL_RING", "x", srcId = id, dst = vm.uiState.value.localNodeId).signedBy(p)) },
        "SOS" to { vm, p, id -> vm.receive(sos(p, srcId = id)) },
        "name" to { vm, p, id -> vm.receive(packet(p, "USERNAME_CLAIM", claimOf(p, id).toPublicWireJson().toString(), srcId = id)) },
        "portal" to { vm, p, id -> vm.handleWebClientRegistration(WebClientRegistration(id, "Alpha", p.pk)); idle() }
    )

    private fun assertReplyIsSafe(row: String, vm: MeshViewModel, thread: String, attacker: Phone) {
        vm.refreshConversationsList()
        assertTrue("$row: history", "private history" in vm.contents(thread))
        vm.write(thread, "my reply").forEach { assertNull("$row: reads the reply", opens(vm, attacker, it)) }
        assertTrue("$row: plaintext", vm.getPendingDtnPacketsSnapshot().none { "my reply" in it.payload })
    }

    @Test
    fun `a key offered from the short ID does not get a chat that has no key`() {
        for (isRestored in listOf(false, true)) for ((how, offer) in offers) {
            val short = nextShort()
            val attacker = browser(short)
            val vm = phoneWithChat(short, isRestored)
            offer(vm, attacker, short)
            assertReplyIsSafe("short, restored=$isRestored, $how", vm, "dm_$short", attacker)
            val restarted = newViewModel().also { idle() }
            offer(restarted, attacker, short)
            assertReplyIsSafe("short, restored=$isRestored, $how, restarted", restarted, "dm_$short", attacker)
        }
    }

    @Test
    fun `a key offered from a full ID does not get a chat that has no key`() {
        for (isRestored in listOf(false, true)) for ((how, offer) in offers) {
            // The chat is under the same full ID, which no key certifies.
            val same = browser("0x0BAD0BAD0BAD" + nextShort().removePrefix("0x"))
            val vm = phoneWithChat(same.id, isRestored)
            offer(vm, same, same.id)
            assertReplyIsSafe("same full, restored=$isRestored, $how", vm, "dm_${same.id}", same)
            assertReplyIsSafe("same full, restored=$isRestored, $how, restarted", newViewModel().also { idle() }, "dm_${same.id}", same)
            // The chat is under the short ID.
            val other = phone()
            val vm2 = phoneWithChat(other.short, isRestored)
            offer(vm2, other, other.id)
            assertReplyIsSafe("look-alike, restored=$isRestored, $how", vm2, "dm_${other.short}", other)
            assertReplyIsSafe("look-alike, restored=$isRestored, $how, restarted", newViewModel().also { idle() }, "dm_${other.short}", other)
        }
    }

    @Test
    fun `the contact gets its old chat back when the user accepts its key`() {
        val short = nextShort()
        val contact = browser(short)
        val attacker = browser(short)
        val vm = phoneWithChat(short, isRestored = false)
        vm.receive(announce(attacker), dm(vm, attacker, "it is me"))
        assertReplyIsSafe("attacker first", vm, "dm_$short", attacker)
        vm.receive(announce(contact), dm(vm, contact, "it is me"))
        assertTrue("the user is told", vm.uiState.value.conversations.single { it.threadId == "dm_$short" }.isKeyChangedWarning)
        assertEquals("nothing leaves before that", 0, vm.write("dm_$short", "who are you?").size)
        val before = vm.getPendingDtnPacketsSnapshot().map { it.packetId }.toSet()
        vm.acceptChangedPeerKey(short)
        idle()
        val sent = vm.getPendingDtnPacketsSnapshot().filter { it.type == "E2EE_DM" && it.packetId !in before }
        assertTrue("the waiting message goes out", sent.any { opens(vm, contact, it) == "who are you?" })
        vm.receive(dm(vm, contact, "now it works"), announce(attacker))
        assertTrue("now it works" in vm.contents("dm_$short"))
        val reply = vm.write("dm_$short", "good")
        assertTrue(reply.any { opens(vm, contact, it) == "good" })
        reply.forEach { assertNull(opens(vm, attacker, it)) }
    }

    @Test
    fun `a first contact from a short ID works as before`() {
        for ((how, offer) in offers - "SOS") {
            clean()
            val web = browser(nextShort())
            val vm = newViewModel()
            offer(vm, web, web.id)
            assertTrue(how, vm.write("dm_${web.short}", "hello").any { opens(vm, web, it) == "hello" })
            vm.receive(dm(vm, web, "answer"))
            assertTrue(how, "answer" in vm.contents("dm_${web.short}"))
        }
    }

    @Test
    fun `a message that waits for a first key goes to the phone it was written to`() {
        clean()
        val peer = phone()
        val vm = newViewModel()
        vm.receive(packet(peer, "HEARTBEAT", srcId = peer.short, pk = ""))
        assertEquals(0, vm.write("dm_${peer.short}", "hello").size)
        vm.receive(announce(peer))
        assertTrue(vm.getPendingDtnPacketsSnapshot().filter { it.type == "E2EE_DM" }.any { opens(vm, peer, it) == "hello" })
        val web = browser(nextShort())
        assertEquals(0, vm.write("dm_${web.short}", "hello").size)
        vm.receive(announce(web))
        assertTrue(vm.getPendingDtnPacketsSnapshot().filter { it.type == "E2EE_DM" }.any { opens(vm, web, it) == "hello" })
        // Once something was sent there, the chat is with someone, also if the key is lost.
        val (real, attacker) = lookAlikes()
        clean()
        newViewModel().run { oldMessage("dm_${real.short}", "private history"); idle() }
        val later = newViewModel().also { idle() }
        later.receive(announce(attacker))
        assertReplyIsSafe("only own messages", later, "dm_${real.short}", attacker)
    }

    @Test
    fun `the policy asks the user before a chat without a key gets one`() {
        val p = phone()
        fun decide(id: String) = PeerKeyPolicy.decide(id, null, p.pk, verified = false, proven = true, isSomeonesChat = true)
        assertEquals(PeerKeyPolicy.Decision.HOLD_PENDING, decide(p.short))
        assertEquals(PeerKeyPolicy.Decision.HOLD_PENDING, decide("0x00C0FFEE1234BEEF"))
        assertEquals("only one key can match this ID", PeerKeyPolicy.Decision.ACCEPT, decide(p.id))
    }
}
