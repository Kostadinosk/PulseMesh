// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.model.MeshPacket
import com.kostadinosk.pulsemesh.model.PacketType
import com.kostadinosk.pulsemesh.service.WebSubmittedPacket
import com.kostadinosk.pulsemesh.viewmodel.MeshViewModel
import com.kostadinosk.pulsemesh.viewmodel.buildAccountSnapshot
import com.kostadinosk.pulsemesh.viewmodel.encryptedAccountBackup
import com.kostadinosk.pulsemesh.viewmodel.moveChat
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Only the newest 200 messages of a chat are in memory. The older ones must survive every clean-up. */
@RunWith(RobolectricTestRunner::class)
class LongChatStorageTest : PeerIdentityTestBase() {
    private val chat = "dm_0xB111"
    private val start = System.currentTimeMillis() - 3_600_000L

    private fun entry(id: String, text: String, at: Long, incoming: Boolean = true) = MeshPacket(
        id = id, sourceId = if (incoming) "0xB111" else "0x1", destId = if (incoming) "0x1" else "0xB111",
        sourceCallsign = if (incoming) "Alpha" else "Me (Self)", type = PacketType.TEXT, content = text, hops = 0,
        rawHexBadge = if (incoming) "[$id | 0x2->0x1 | Hop 1]" else "[$id | DOUBLE RATCHET E2EE]",
        isIncoming = incoming, timestamp = at
    )

    private fun file(id: String, at: Long) =
        entry(id, "[[PM_FILE]]:a.txt (1B)", at).copy(rawHexBadge = "[$id | x | FILE 0a0b0c0d]")

    /** m1 is the oldest. Every second one is ours. */
    private fun MeshViewModel.fill(thread: String = chat, count: Int = 500, change: (Int, MeshPacket) -> MeshPacket = { _, p -> p }) {
        for (i in 1..count) persistentChatManager.savePacket(thread, change(i, entry("m$i", "text $i", start + i, i % 2 == 0)))
    }

    private fun MeshViewModel.stored(thread: String = chat) = persistentChatManager.getPacketsForThreadPaged(thread, 100_000, 0)
    private fun MeshViewModel.storedIds(thread: String = chat) = stored(thread).map { it.id }.toSet()
    private fun MeshViewModel.one(id: String, thread: String = chat) = stored(thread).single { it.id == id }
    private fun ids(range: IntRange) = range.map { "m$it" }.toSet()

    @Test
    fun `the clean-up at start removes only the blocked entry`() {
        val vm = newViewModel()
        vm.fill()
        vm.persistentChatManager.savePacket("channel_primary", entry("bot", "hi", start).copy(sourceCallsign = "Bravo Relay"))
        val next = newViewModel()
        assertEquals(ids(1..500), next.storedIds())
        assertTrue(next.stored("channel_primary").none { it.id == "bot" })
        assertEquals(ids(1..500), newViewModel().storedIds())
    }

    @Test
    fun `the clean-up on request keeps a chat whose newest entries are all blocked`() {
        val vm = newViewModel()
        vm.fill { i, p -> if (i > 300) p.copy(sourceCallsign = "Bravo Relay", isIncoming = true) else p }
        vm.purgePhantomAndCachedPeers()
        assertEquals(ids(1..300), vm.storedIds())
        assertEquals(200, vm.contents(chat).size)
        assertEquals(ids(1..300), newViewModel().storedIds())
    }

    @Test
    fun `own messages stay when the user has a blocked name`() {
        val vm = newViewModel()
        vm.persistentChatManager.savePacket(chat, entry("own", "hi", start, incoming = false).copy(sourceCallsign = "Phone 1 (Self)"))
        assertEquals(listOf("hi"), newViewModel().contents(chat))
    }

    @Test
    fun `deleting another account removes only its messages, old ones too`() {
        val vm = newViewModel()
        vm.fill { i, p -> if (i == 3 || i == 499) p.copy(content = "ask @bobby1 about it") else p }
        vm.fill("dm_0xC222", 250)
        assertEquals(2, vm.persistentChatManager.deleteAllDataMatchingAccount("bobby1", ""))
        assertEquals(ids(1..500) - "m3" - "m499", vm.storedIds())
        assertTrue(vm.persistentChatManager.deleteAllDataMatchingAccount("", "0xC222") > 0)
        val next = newViewModel()
        assertEquals(ids(1..500) - "m3" - "m499", next.storedIds())
        assertTrue(next.stored("dm_0xC222").isEmpty())
    }

    @Test
    fun `joining two chats after one message was deleted or expired keeps the rest`() {
        for (how in listOf("deleted", "expired")) {
            val from = if (how == "deleted") "dm_0xB1DE" else "dm_0xB1E0"
            val to = "dm_0x00C0FFEE1234" + from.takeLast(4)
            val vm = newViewModel()
            vm.fill(from) { i, p -> if (i == 499 && how == "expired") p.copy(expiresAtMs = System.currentTimeMillis() + 60_000) else p }
            if (how == "deleted") vm.deleteMessageForMe("m499") else vm.persistentChatManager.pruneExpiredPackets(System.currentTimeMillis() + 120_000)
            vm.moveChat(from, to)
            assertEquals(how, ids(1..500) - "m499", vm.storedIds(to))
            assertEquals(how, ids(1..500) - "m499", newViewModel().storedIds(to))
            vm.persistentChatManager.deleteThread(to)
        }
    }

    @Test
    fun `a chat without a key stays closed when a message is behind many files and one is deleted`() {
        val contact = browser("0xA8F4")
        val stranger = browser(contact.id)
        val thread = "dm_0xA8F4"
        val vm = newViewModel()
        vm.persistentChatManager.savePacket(thread, entry("m1", "history", start))
        for (i in 1..210) vm.persistentChatManager.savePacket(thread, file("f$i", start + i))
        for (i in 200..210) vm.deleteMessageForMe("f$i")
        vm.receive(announce(stranger))
        assertNotEquals(stranger.pk, vm.prefs.getPeerPublicKey(contact.id))
        val next = newViewModel()
        next.receive(announce(stranger))
        assertNotEquals(stranger.pk, next.prefs.getPeerPublicKey(contact.id))
    }

    @Test
    fun `an expired message goes, also an old one, and the older ones come into view`() {
        val vm = newViewModel()
        val soon = System.currentTimeMillis() + 60_000
        vm.fill { i, p -> if (i == 200 || i > 300) p.copy(expiresAtMs = soon) else p }
        vm.persistentChatManager.pruneExpiredPackets(soon + 1)
        val left = ids(1..300) - "m200"
        assertEquals(left, vm.storedIds())
        assertEquals("text 300", vm.persistentChatManager.getLastPacket(chat)?.content)
        assertEquals(200, vm.contents(chat).size)
        assertEquals(left, newViewModel().storedIds())
    }

    @Test
    fun `changes reach messages that are only in the database`() {
        val vm = newViewModel()
        vm.fill()
        val m = vm.persistentChatManager
        assertTrue(m.unsendPacket("m1"))
        assertTrue(m.editPacketContent(chat, "m2", "edited"))
        assertTrue(m.markPacketRead("m4"))
        assertTrue(m.markPacketDelivered("m7", "Alpha"))
        assertTrue(m.markPacketRelayed("m9"))
        assertTrue(m.markPacketNotSent("m10"))
        assertTrue(m.togglePin(chat, "m12"))
        assertTrue(m.toggleReaction("m14", "x", "Alpha"))
        for (v in listOf(vm, newViewModel())) {
            assertTrue(v.one("m1").isUnsent)
            assertEquals("[Message unsent]", v.one("m1").content)
            assertEquals("edited", v.one("m2").content)
            assertEquals("READ", v.one("m4").deliveryStatus)
            assertTrue(v.one("m7").isDelivered)
            assertEquals("RELAYED", v.one("m9").deliveryStatus)
            assertEquals("NOT_SENT", v.one("m10").deliveryStatus)
            assertTrue(v.one("m12").isPinned)
            assertEquals(mapOf("x" to listOf("Alpha")), v.one("m14").reactions)
            assertEquals(500, v.stored().size)
        }
    }

    @Test
    fun `a new message with the ID of an old one replaces nothing`() {
        val vm = newViewModel()
        vm.fill()
        vm.persistentChatManager.savePacket(chat, entry("m1", "something else", start + 900))
        vm.persistentChatManager.savePacket(chat, entry("m4", "text 4", start + 901)) // the same message, sent again
        assertEquals(501, vm.stored().size)
        assertTrue(vm.stored().map { it.content }.containsAll(listOf("text 1", "something else")))
        assertEquals("something else", vm.one("m1").content)
    }

    @Test
    fun `an edit from outside cannot make a message disappear`() {
        val sender = phone()
        val vm = newViewModel()
        vm.fill()
        for ((i, text) in listOf("[[PM_X", " __PM_SYS_CALL_X").withIndex()) {
            vm.receive(packet(sender, "MSG_EDIT", JSONObject().put("targetId", "m50$i").put("threadId", chat).put("content", text).toString()))
            vm.receive(packet(sender, "MSG_EDIT", JSONObject().put("targetId", "m49$i").put("threadId", chat).put("content", text).toString()))
        }
        assertEquals("text 490", vm.one("m490").content)
        assertEquals("text 491", vm.one("m491").content)
        assertEquals(ids(1..500), newViewModel().storedIds())
    }

    @Test
    fun `nobody can store a message under a name that the clean-up removes`() {
        val vm = newViewModel()
        vm.fill()
        for (id in listOf("0x00C0FFEE1234FAKE", "0xDUMMY0001234ABCD", "FAKE")) {
            val sender = browser(id)
            vm.receive(packet(sender, "CHAT", "hello from $id", callsign = ""))
        }
        val names = vm.stored("channel_primary").map { it.sourceCallsign }
        assertTrue("$names", names.none { vm.isBlockedFakeCallsign(it) })
        val before = vm.stored("channel_primary").map { it.id }
        val next = newViewModel()
        assertEquals(before, next.stored("channel_primary").map { it.id })
        assertEquals(ids(1..500), next.storedIds())
    }

    @Test
    fun `a guest of the web portal with a blocked name is heard under another one`() {
        val vm = newViewModel()
        for (type in listOf("CHAT", "SOS")) {
            vm.handleWebSubmittedPacket(
                WebSubmittedPacket(
                    packetId = "web_$type", clientNodeId = "0x00C0FFEE12345555", callsign = "Test", publicKeyBase64 = "",
                    threadId = "channel_primary", dstNodeId = "ALL", type = type, text = "help", payload = "", lat = null,
                    lng = null, waypointTitle = "", waypointType = "", waypointLat = null, waypointLng = null
                )
            )
            idle()
        }
        assertEquals(setOf("web_CHAT", "web_SOS"), newViewModel().storedIds("channel_primary"))
        assertEquals(2, newViewModel().contents("channel_primary").size)
    }

    @Test
    fun `a backup holds the whole chat`() {
        val vm = newViewModel()
        vm.fill()
        val backup = vm.buildEncryptedAccountSnapshotJson()
        assertEquals(500, JSONObject(backup).getJSONObject("threads").getJSONArray(chat).length())
        vm.restoreAccountSnapshotFromJson(backup)
        assertEquals("same phone", ids(1..500), vm.storedIds())
        vm.persistentChatManager.wipeAllHistoryForDuress()
        setUp()
        val clean = newViewModel()
        clean.restoreAccountSnapshotFromJson(backup)
        assertEquals("clean phone", ids(1..500), clean.storedIds())
        assertEquals("after a restart", ids(1..500), newViewModel().storedIds())
    }

    @Test
    fun `a backup that is too small for everything keeps the newest of every chat and says so`() {
        val vm = newViewModel()
        vm.fill()
        vm.fill("dm_0xC222", 20)
        vm.persistentChatManager.savePacket(chat, entry("photo", "[[PM_IMAGE]]:" + "A/".repeat(30_000), start + 501))
        vm.persistentChatManager.savePacket(chat, entry("huge", "x".repeat(90_000), start + 502))
        val snapshot = vm.buildAccountSnapshot(100_000)
        assertTrue("${snapshot.json.length}", snapshot.json.length in 90_000..100_000)
        val threads = JSONObject(snapshot.json).getJSONObject("threads")
        fun idsOf(t: String) = threads.getJSONArray(t).let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("id") } }
        assertEquals("a quiet chat is complete", (20 downTo 1).map { "m$it" }, idsOf("dm_0xC222"))
        val kept = idsOf(chat)
        assertFalse("one huge message does not push out the others", "huge" in kept)
        assertEquals(listOf("photo") + (0 until kept.size - 1).map { "m${500 - it}" }, kept)
        assertTrue(kept.size > 100)
        assertEquals(502 - kept.size, snapshot.leftOut)
    }

    @Test
    fun `a backup with room for everything leaves nothing out`() {
        val vm = newViewModel()
        vm.fill(count = 30)
        val photo = "[[PM_IMAGE]]:" + "A/".repeat(20_000)
        vm.persistentChatManager.savePacket(chat, entry("photo", photo, start + 501))
        val voice = "[[PM_VOICENOTE]]:" + "A".repeat(60_000)
        val long = "x".repeat(60_000)
        vm.persistentChatManager.savePacket(chat, entry("voice", voice, start + 502))
        vm.persistentChatManager.savePacket(chat, entry("long", long, start + 503))
        val snapshot = vm.buildAccountSnapshot(340_000)
        assertEquals(0, snapshot.leftOut)
        val saved = JSONObject(snapshot.json).getJSONObject("threads").getJSONArray(chat)
        val texts = (0 until saved.length()).map { saved.getJSONObject(it).getString("content") }
        assertEquals(33, texts.size)
        assertTrue(texts.containsAll(listOf(photo, voice, long)))
    }

    @Test
    fun `an encrypted backup stays below the limit of the relay`() {
        val vm = newViewModel()
        val random = java.util.Random(1)
        // Chinese text hardly gets smaller, and takes three bytes for each character.
        vm.fill(count = 300) { _, p -> p.copy(content = String(CharArray(2_000) { (0x4E00 + random.nextInt(20_000)).toChar() })) }
        val (blob, leftOut) = vm.encryptedAccountBackup(450_000)
        assertTrue("${blob.length}", blob.length in 100_000..524_288)
        assertTrue(leftOut > 0)
        val json = TacticalE2eeManager.decryptAccountBackup(blob, vm.prefs.ecPrivateKey, vm.prefs.accountSaltHex)
        assertTrue(json!!.length <= 450_000)
    }

    @Test
    fun `restoring a long chat without a key on the same phone does not split it`() {
        for (extra in listOf("nothing", "file", "call", "waiting")) for (newer in listOf(false, true)) {
            val row = "$extra newer=$newer"
            val vm = newViewModel()
            vm.persistentChatManager.wipeAllHistoryForDuress()
            // Without a message of ours, which alone would show that it is the same chat.
            vm.fill(count = 300) { i, _ -> entry("m$i", "text $i", start + i) }
            when (extra) {
                "file" -> vm.persistentChatManager.savePacket(chat, file("x", start + 400))
                "call" -> vm.persistentChatManager.savePacket(chat, entry("x", "Missed call", start + 400).copy(rawHexBadge = "[VOICE CALL]"))
                "waiting" -> vm.persistentChatManager.savePacket(chat, entry("x", "wait", start + 400, false).copy(rawHexBadge = "[x | ECDH KEY EXCHANGE PENDING]"))
            }
            val backup = vm.buildEncryptedAccountSnapshotJson()
            if (newer) vm.persistentChatManager.savePacket(chat, entry("newer", "newer", start + 500))
            val before = vm.storedIds()
            vm.restoreAccountSnapshotFromJson(backup)
            assertEquals(row, before, vm.storedIds())
            assertEquals(row, listOf(chat), vm.persistentChatManager.getAllThreadIds().filter { it.startsWith("dm_") })
        }
    }

    @Test
    fun `a chat that differs only in its old messages is not the one in the backup`() {
        val vm = newViewModel()
        vm.fill(count = 300) { i, _ -> entry("m$i", "text $i", start + i) }
        val backup = JSONObject(vm.buildEncryptedAccountSnapshotJson())
        val saved = backup.getJSONObject("threads").getJSONArray(chat)
        assertEquals("m1", saved.getJSONObject(299).getString("id"))
        saved.getJSONObject(299).put("content", "from someone else")
        vm.restoreAccountSnapshotFromJson(backup.toString())
        assertEquals(300, vm.stored().size)
        assertNull(vm.stored().firstOrNull { it.content == "from someone else" })
    }
}
