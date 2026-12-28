// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.viewmodel.acceptChangedPeerKey
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord
import com.kostadinosk.pulsemesh.model.MeshNode
import com.kostadinosk.pulsemesh.model.MeshPacket
import com.kostadinosk.pulsemesh.model.PacketType
import com.kostadinosk.pulsemesh.service.CallSignalingState
import com.kostadinosk.pulsemesh.service.PeerKeyPolicy
import com.kostadinosk.pulsemesh.service.WebClientRegistration
import com.kostadinosk.pulsemesh.service.WebSubmittedPacket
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

    private fun claimOf(p: Phone, nodeId: String, name: String = "alpha") = TacticalE2eeManager.signUsernameClaim(
        UsernameClaimRecord(
            username = name, displayName = "Alpha", nodeId = nodeId, publicKeyBase64 = p.pk, saltHex = "",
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
        vm.acceptChangedPeerKey(short, contact.pk)
        idle()
        val sent = vm.getPendingDtnPacketsSnapshot().filter { it.type == "E2EE_DM" && it.packetId !in before }
        assertTrue("the waiting message goes out", sent.any { opens(vm, contact, it) == "who are you?" })
        vm.receive(dm(vm, contact, "now it works"))
        assertTrue("now it works" in vm.contents("dm_$short"))
        val reply = vm.write("dm_$short", "good")
        assertTrue(reply.any { opens(vm, contact, it) == "good" })
        reply.forEach { assertNull(opens(vm, attacker, it)) }
        // The contact is verified now, so a key that someone else offers pauses the chat.
        vm.receive(announce(attacker))
        assertEquals("nothing is sent", 0, vm.write("dm_$short", "secret").size)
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

    // --- What makes a chat without a key someone's ---

    /** What the user can do in a chat before the key of the contact is known. Nothing of it is encrypted for anyone. */
    private val firstActions: Map<String, (MeshViewModel, String) -> Unit> = linkedMapOf(
        "text" to { vm, thread -> vm.sendMessageInThread(thread, "first text"); idle() },
        "cancelled call" to { vm, thread ->
            val id = thread.removePrefix("dm_")
            // Without a key there is no call and no entry any more, but chats of 2.4.9 have such entries.
            vm.startPrivateCall(vm.uiState.value.nodes.firstOrNull { it.id == id } ?: MeshNode(id = id, callsign = "Alpha"))
            idle()
            assertEquals(CallSignalingState.IDLE, vm.uiState.value.callState)
            vm.recordCallEventInChat(id, "Alpha", "Cancelled voice call", isOutgoing = true)
            idle()
        },
        "photo" to { vm, thread -> vm.sendFileAttachment(thread, "a.txt", "text/plain", "pic".toByteArray()); idle() },
        "text and photo" to { vm, thread ->
            vm.sendMessageInThread(thread, "first text")
            idle()
            vm.sendFileAttachment(thread, "a.txt", "text/plain", "pic".toByteArray())
            idle()
        }
    )

    private fun MeshViewModel.usedChats() =
        persistentChatManager.getAllThreadIds().filter { it.startsWith("dm_") && contents(it).isNotEmpty() }

    /** The contact's key and message arrive: one chat, nothing waits, and both can read each other. */
    private fun assertContactGetsTheChat(row: String, vm: MeshViewModel, contact: Phone, before: List<String>) {
        vm.receive(announce(contact), dm(vm, contact, "hi from the contact"))
        vm.refreshConversationsList()
        idle()
        val thread = vm.usedChats().singleOrNull()
        assertEquals("$row: one chat, not ${vm.usedChats().associateWith { vm.contents(it) }}", 1, vm.usedChats().size)
        assertEquals("$row: messages", (before + "hi from the contact").sorted(), vm.contents(thread!!).sorted())
        assertTrue("$row: no warning", vm.uiState.value.conversations.none { it.isKeyChangedWarning })
        if ("first text" in before) {
            val sent = vm.getPendingDtnPacketsSnapshot().filter { it.type == "E2EE_DM" }
            assertTrue("$row: the waiting text", sent.any { opens(vm, contact, it) == "first text" })
        }
        assertTrue("$row: reply", vm.write(thread, "my reply").any { opens(vm, contact, it) == "my reply" })
        assertTrue("$row: plaintext", vm.getPendingDtnPacketsSnapshot().none { "my reply" in it.payload || "first text" in it.payload })
    }

    @Test
    fun `a call or a photo does not claim a chat`() {
        val contacts: Map<String, () -> Phone> = linkedMapOf(
            "phone seen by beacon" to { phone() }, "short ID" to { browser(nextShort()) },
            "random ID" to { browser("0x00C0FFEE1234" + nextShort().removePrefix("0x")) }
        )
        for ((who, make) in contacts) for ((what, act) in firstActions) for (isRestarted in listOf(false, true)) {
            clean()
            val contact = make()
            var vm = newViewModel()
            // The Bluetooth beacon of a phone shows only its short ID.
            val seenAs = if (who == "phone seen by beacon") contact.short else contact.id
            vm.receive(packet(contact, "HEARTBEAT", srcId = seenAs, pk = ""))
            vm.selectThread("dm_$seenAs")
            act(vm, "dm_$seenAs")
            val before = vm.contents("dm_$seenAs")
            assertEquals("$who, $what", if (what == "text and photo") 2 else 1, before.size)
            if (isRestarted) vm = newViewModel().also { idle(); it.selectThread("dm_$seenAs") }
            val row = "$who, $what, restarted=$isRestarted"
            assertContactGetsTheChat(row, vm, contact, before)
            assertEquals("$row: the open chat", vm.usedChats().single(), vm.uiState.value.selectedThreadId)
        }
    }

    @Test
    fun `a call or a photo in a chat with a typed name does not claim it`() {
        // 2.4.9 used the ID made from the name, later versions use the one of the key.
        for (isIdOfName in listOf(false, true)) for ((what, act) in firstActions) for (isRestarted in listOf(false, true)) {
            clean()
            val name = "zoe${ending++}"
            val made = TacticalE2eeManager.deriveNodeIdFromCallsign(name)
            val contact = phone().let { if (isIdOfName) Phone(it.keys, made) else it }
            var vm = newViewModel()
            if (vm.uiState.value.isInternetEnabled) vm.toggleInternetEnabled(false)
            vm.connectByUsername(name)
            for (i in 1..200) if (vm.uiState.value.selectedThreadId == null) { Thread.sleep(50); idle() }
            assertEquals("dm_$made", vm.uiState.value.selectedThreadId)
            act(vm, "dm_$made")
            val before = vm.contents("dm_$made")
            if (isRestarted) vm = newViewModel().also { idle() }
            vm.receive(packet(contact, "USERNAME_CLAIM", claimOf(contact, contact.id, name).toPublicWireJson().toString()))
            assertContactGetsTheChat("ID of name=$isIdOfName, $what, restarted=$isRestarted", vm, contact, before)
        }
    }

    private fun note(id: String, transport: String, badge: String, content: String) = MeshPacket(
        id = "note_$id", sourceId = id, destId = "0x1", sourceCallsign = "Alpha", type = PacketType.TEXT, content = content,
        hops = 0, transport = transport, rawHexBadge = badge, isIncoming = true
    )

    /** Entries that are shown as incoming, but that the person whose chat it is did not write. */
    private val notes: Map<String, (MeshViewModel, Phone) -> Unit> = linkedMapOf(
        "declined call" to { vm, p -> vm.recordCallEventInChat(p.id, "Alpha", "Declined voice call", isOutgoing = false) },
        // A plain file goes to the chat of its sender's ID, which anyone can put in a packet.
        "file from anyone" to { vm, p ->
            val data = "a file".toByteArray()
            val sha = java.security.MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
            val sender = browser(p.id)
            val offer = JSONObject().put("tid", "t${p.short}").put("threadId", "dm_${p.id}").put("name", "a.txt").put("mime", "text/plain")
                .put("size", data.size).put("chunks", 1).put("chunkSize", 512).put("sha256", sha)
            val chunk = JSONObject().put("tid", "t${p.short}").put("idx", 0).put("total", 1)
                .put("data", android.util.Base64.encodeToString(data, android.util.Base64.NO_WRAP))
            vm.receive(
                packet(sender, "FILE_OFFER", offer.toString(), dst = vm.uiState.value.localNodeId, pk = ""),
                packet(sender, "FILE_CHUNK", chunk.toString(), dst = vm.uiState.value.localNodeId, pk = "")
            )
        },
        "system line" to { vm, p ->
            vm.persistentChatManager.savePacket("dm_${p.id}", note(p.id, "SYSTEM", "[KEY MOVED | PROVEN]", "a new ID"))
        },
        "guest of the portal" to { vm, p ->
            vm.handleWebSubmittedPacket(
                WebSubmittedPacket(
                    packetId = "web_${p.short}", clientNodeId = nextShort(), callsign = "Guest", publicKeyBase64 = "",
                    threadId = "dm_${p.id}", dstNodeId = p.id, type = "CHAT", text = "from a guest", payload = "", lat = null, lng = null,
                    waypointTitle = "", waypointType = "", waypointLat = null, waypointLng = null
                )
            )
            idle()
        }
    )

    @Test
    fun `an entry that the contact did not write does not lock the contact out`() {
        for ((what, add) in notes) for (isShort in listOf(true, false)) for (then in listOf("goes on", "restart", "restore")) {
            clean()
            val contact = if (isShort) browser(nextShort()) else browser("0x00C0FFEE1234" + nextShort().removePrefix("0x"))
            var vm = newViewModel()
            add(vm, contact)
            val before = vm.contents("dm_${contact.id}")
            assertEquals("$what is in the chat", 1, before.size)
            if (then == "restart") vm = newViewModel().also { idle() }
            if (then == "restore") {
                val backup = vm.buildEncryptedAccountSnapshotJson()
                clean()
                vm = newViewModel().also { it.restoreAccountSnapshotFromJson(backup); it.refreshConversationsList(); idle() }
            }
            assertContactGetsTheChat("$what, short=$isShort, $then", vm, contact, before)
        }
    }

    @Test
    fun `a message cannot pass for such an entry`() {
        for (id in listOf("x | FILE 0a0b0c0d]", "x | VOICENOTE 0a0b0c0d]", "[VOICE CALL]", "[KEY MOVED | PROVEN]")) {
            clean()
            val contact = browser(nextShort())
            val attacker = browser(contact.id)
            val vm = newViewModel()
            vm.receive(packet(contact, "CHAT", "private history", dst = vm.uiState.value.localNodeId, pk = "", id = id))
            vm.receive(announce(attacker))
            assertReplyIsSafe(id, vm, "dm_${contact.id}", attacker)
        }
    }

    /** The phone lost the key, for example because only the chats were restored. */
    private fun forgetKeys() = saved().edit().apply { saved().all.keys.filter { it.startsWith("peer_") }.forEach { remove(it) } }.commit()

    @Test
    fun `a message that was encrypted once keeps strangers out`() {
        for (how in listOf("sent", "sent after waiting", "sent with a photo")) for (isShort in listOf(true, false)) {
            clean()
            val contact = if (isShort) browser(nextShort()) else phone()
            val vm = newViewModel()
            if (how == "sent after waiting") {
                vm.sendMessageInThread("dm_${contact.short}", "private history")
                idle()
                vm.receive(announce(contact))
            } else {
                vm.receive(announce(contact))
                vm.write("dm_${contact.short}", "private history")
                if (how == "sent with a photo") firstActions.getValue("photo")(vm, "dm_${contact.short}")
            }
            forgetKeys()
            val later = newViewModel().also { idle() }
            assertNull(later.prefs.getPeerPublicKey(contact.short))
            val attacker = browser(contact.short)
            later.receive(announce(attacker))
            assertReplyIsSafe("$how, short=$isShort", later, "dm_${contact.short}", attacker)
        }
        // The badges of 2.4.9 and earlier, and a backup that says nothing about it.
        val badges = listOf(
            "[a | 0x1->0x2 | DOUBLE RATCHET PMDR2 | PMDR2_NO_PREKEY]", "[a | 0x1->0x2 | DOUBLE RATCHET PMDR3 FS + AES-256-GCM]",
            "[a | 0x1->0x2 | DOUBLE RATCHET E2EE]", "[a | 0x1->0x2 | E2EE: AES-256-GCM | TAG: 00]", null
        )
        for (badge in badges) {
            clean()
            val attacker = browser(nextShort())
            val message = JSONObject().put("id", "a").put("content", "private history").put("isIncoming", false).put("rawHexBadge", badge)
            val vm = newViewModel()
            vm.restoreAccountSnapshotFromJson(
                JSONObject().put("v", 1).put("threads", JSONObject().put("dm_${attacker.id}", JSONArray().put(message))).toString()
            )
            vm.receive(announce(attacker))
            assertReplyIsSafe("badge $badge", vm, "dm_${attacker.id}", attacker)
        }
    }

    @Test
    fun `a chat with a typed name in which something was sent does not go to who signs for the name`() {
        for (isAnswered in listOf(false, true)) for (isRestarted in listOf(false, true)) {
            clean()
            val name = "zoe${ending++}"
            val made = TacticalE2eeManager.deriveNodeIdFromCallsign(name)
            val contact = Phone(phone().keys, made)
            var vm = newViewModel()
            vm.receive(announce(contact))
            if (isAnswered) vm.receive(dm(vm, contact, "an answer"))
            vm.write("dm_" + vm.prefs.peerIds.uiIdOf(made), "private history")
            // Without the key and its short ID the chat is under the ID made from the name.
            vm.persistentChatManager.mergeThread("dm_${contact.short}", "dm_$made") { true }
            forgetKeys()
            if (isRestarted) vm = newViewModel().also { idle() }
            val attacker = phone()
            vm.receive(packet(attacker, "USERNAME_CLAIM", claimOf(attacker, attacker.id, name).toPublicWireJson().toString()), announce(attacker))
            assertReplyIsSafe("answered=$isAnswered, restarted=$isRestarted", vm, "dm_$made", attacker)
        }
    }
}
