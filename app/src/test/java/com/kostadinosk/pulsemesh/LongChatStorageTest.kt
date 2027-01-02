// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.viewmodel.acceptChangedPeerKey
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.model.MeshPacket
import com.kostadinosk.pulsemesh.model.PacketType
import com.kostadinosk.pulsemesh.service.WebSubmittedPacket
import com.kostadinosk.pulsemesh.viewmodel.MeshViewModel
import com.kostadinosk.pulsemesh.viewmodel.backupStatus
import com.kostadinosk.pulsemesh.viewmodel.buildAccountSnapshot
import com.kostadinosk.pulsemesh.viewmodel.deleteMessagesOfAccount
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
        vm.fill { i, p -> if (i == 3 || i == 499) p.copy(isIncoming = true, sourceCallsign = "Bob @bobby1") else p }
        vm.fill("dm_0xC222", 250)
        assertEquals(2, vm.deleteMessagesOfAccount("bobby1").removed)
        assertEquals(ids(1..500) - "m3" - "m499", vm.storedIds())
        assertTrue(vm.deleteMessagesOfAccount("", setOf("0xC222")).removed > 0)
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
        // m1 is ours: its receipts name it. m2 is not.
        assertEquals("text 1", vm.one("m1").content)
        assertTrue(vm.persistentChatManager.markPacketDelivered("m1", "Alpha"))
        assertTrue(vm.one("m1").isDelivered)
        vm.persistentChatManager.savePacket(chat, entry("m2", "mine", start + 902, incoming = false))
        assertEquals("mine", vm.one("m2").content)
        repeat(2) {
            vm.fill("dm_0xEEEE", 1)
            newViewModel().persistentChatManager.savePacket(chat, entry("m1", "something else", start + 903))
        }
        assertEquals("once only", 502, vm.stored().size)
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
        val (blob, snapshot) = vm.encryptedAccountBackup(450_000)
        assertTrue("${blob.length}", blob.length in 260_000..524_288)
        assertTrue(snapshot.leftOut > 0)
        val json = TacticalE2eeManager.decryptAccountBackup(blob, vm.prefs.ecPrivateKey, vm.prefs.accountSaltHex)
        assertEquals(snapshot.json, json)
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

    private fun waiting(id: String, text: String) = entry(id, text, start, incoming = false)
        .copy(transport = "ECDH KEY PENDING", rawHexBadge = "[$id | ECDH KEY EXCHANGE PENDING]")

    private fun call(id: String, at: Long) = entry(id, "Missed call", at).copy(rawHexBadge = "[VOICE CALL]")

    @Test
    fun `a backup without a message does not join the chat of someone else`() {
        val brought = mapOf("waiting" to waiting("w1", "secret for Anna"), "file" to file("w1", start), "call" to call("w1", start))
        val here = mapOf("message" to entry("h1", "Bob here", start + 5), "file" to file("h1", start + 5), "call" to call("h1", start + 5))
        for ((what, saved) in brought) for ((who, bob) in here) {
            val row = "$what, here $who"
            setUp()
            val old = newViewModel()
            old.persistentChatManager.wipeAllHistoryForDuress()
            old.persistentChatManager.savePacket(chat, saved)
            val backup = old.buildEncryptedAccountSnapshotJson()
            old.persistentChatManager.wipeAllHistoryForDuress()
            setUp()
            val vm = newViewModel()
            val stranger = browser("0xB111")
            vm.persistentChatManager.savePacket(chat, bob)
            vm.restoreAccountSnapshotFromJson(backup)
            idle()
            if (who == "message" || what == "waiting") assertEquals(row, setOf("h1"), vm.storedIds())
            val place = vm.persistentChatManager.getAllThreadIds().single { "w1" in vm.storedIds(it) }
            if (what != "waiting") continue
            assertNotEquals(row, chat, place)
            vm.receive(announce(stranger), dm(vm, stranger, "it is me"))
            vm.acceptChangedPeerKey("0xB111", stranger.pk)
            idle()
            val read = vm.getPendingDtnPacketsSnapshot().filter { it.type == "E2EE_DM" }.map { opens(vm, stranger, it) }
            assertFalse(row, "secret for Anna" in read)
        }
    }

    @Test
    fun `a waiting message does not follow the messages someone sent again`() {
        val old = newViewModel()
        old.persistentChatManager.savePacket(chat, entry("a1", "from Anna", start))
        old.persistentChatManager.savePacket(chat, waiting("w1", "secret for Anna"))
        val backup = old.buildEncryptedAccountSnapshotJson()
        old.persistentChatManager.wipeAllHistoryForDuress()
        setUp()
        val vm = newViewModel()
        vm.persistentChatManager.savePacket(chat, entry("a1", "from Anna", start))
        vm.restoreAccountSnapshotFromJson(backup)
        assertEquals(setOf("a1"), vm.storedIds())
    }

    @Test
    fun `a chat of only files, calls or waiting messages stays one on the same phone`() {
        for (saved in listOf(waiting("w1", "hi"), file("w1", start), call("w1", start))) for (newer in listOf(false, true)) {
            val vm = newViewModel()
            vm.persistentChatManager.wipeAllHistoryForDuress()
            vm.persistentChatManager.savePacket(chat, saved)
            val backup = vm.buildEncryptedAccountSnapshotJson()
            if (newer) vm.persistentChatManager.savePacket(chat, entry("n", "newer", start + 5))
            vm.restoreAccountSnapshotFromJson(backup)
            assertEquals(if (newer) setOf("w1", "n") else setOf("w1"), vm.storedIds())
            assertEquals(listOf(chat), vm.persistentChatManager.getAllThreadIds().filter { it.startsWith("dm_") })
        }
    }

    private fun MeshViewModel.savedIn(json: String, thread: String = chat): List<String> =
        JSONObject(json).getJSONObject("threads").optJSONArray(thread)?.let { a -> (0 until a.length()).map { a.getJSONObject(it).getString("id") } }.orEmpty()

    private fun random(length: Int, seed: Int) = java.util.Random(seed.toLong()).let { r -> String(CharArray(length) { 'a' + r.nextInt(26) }) }

    @Test
    fun `strangers in the public channel do not push chats out of a backup`() {
        for (size in listOf(49_000, 30_000, 3_000)) {
            val vm = newViewModel()
            vm.persistentChatManager.wipeAllHistoryForDuress()
            vm.fill()
            vm.fill("dm_0xC222")
            for (i in 1..45) vm.persistentChatManager.savePacket("channel_primary", entry("f$i", random(size, i), start + 1000 + i))
            val json = vm.buildAccountSnapshot(450_000).json
            assertEquals("$size", 500, vm.savedIn(json).size)
            assertEquals("$size", 500, vm.savedIn(json, "dm_0xC222").size)
        }
    }

    @Test
    fun `a chat with long messages gets no more room than one with short ones`() {
        val vm = newViewModel()
        vm.fill()
        for (i in 1..300) vm.persistentChatManager.savePacket("group_g", entry("g$i", random(2_500, i), start + 1000 + i))
        for (i in 1..300) vm.persistentChatManager.savePacket("channel_primary", entry("p$i", random(1_500, i), start + i, incoming = i % 30 != 0))
        val json = vm.buildAccountSnapshot(450_000).json
        assertEquals(500, vm.savedIn(json).size)
        assertTrue(vm.savedIn(json, "group_g").size > 50)
        assertEquals("ours, but no one else's", (1..10).map { "p${it * 30}" }.toSet(), vm.savedIn(json, "channel_primary").toSet())
    }

    @Test
    fun `a backup that gets small is filled up again`() {
        val vm = newViewModel()
        vm.fill(count = 2_500)
        assertTrue(vm.buildAccountSnapshot(450_000).leftOut > 0)
        val (blob, snapshot) = vm.encryptedAccountBackup(450_000)
        assertEquals(0, snapshot.leftOut)
        assertEquals(2_500, vm.savedIn(snapshot.json).size)
        assertTrue("the next one starts with that size", vm.lastBackupChars > 450_000)
        assertEquals(0, vm.encryptedAccountBackup(450_000).second.leftOut)
        assertTrue(blob.length < 524_288)
    }

    @Test
    fun `a backup keeps the timer and marks of a message`() {
        val vm = newViewModel()
        val soon = System.currentTimeMillis() + 60_000
        val m = vm.persistentChatManager
        m.savePacket(chat, entry("burn", "burn me", start, incoming = false).copy(expiresAtMs = soon))
        for (id in listOf("pin", "unsent", "edited", "liked")) m.savePacket(chat, entry(id, id, start + 1))
        m.togglePin(chat, "pin")
        m.unsendPacket("unsent")
        m.editPacketContent(chat, "edited", "new text", 1234L)
        m.toggleReaction("liked", "x", "Alpha")
        val backup = vm.buildEncryptedAccountSnapshotJson()
        val before = vm.stored().associateBy { it.id }
        m.wipeAllHistoryForDuress()
        vm.restoreAccountSnapshotFromJson(backup)
        for ((id, old) in before) {
            val now = vm.one(id)
            assertEquals(id, listOf(old.expiresAtMs, old.isPinned, old.isUnsent, old.editedAtMs, old.reactions, old.content),
                listOf(now.expiresAtMs, now.isPinned, now.isUnsent, now.editedAtMs, now.reactions, now.content))
        }
        m.pruneExpiredPackets(soon + 1)
        assertFalse("burn" in vm.storedIds())
    }

    @Test
    fun `an expired message does not come back and does not split the chat`() {
        val vm = newViewModel()
        vm.persistentChatManager.savePacket(chat, entry("m1", "hi", start))
        vm.persistentChatManager.savePacket(chat, entry("burn", "burn me", start).copy(expiresAtMs = System.currentTimeMillis() + 3_600_000))
        val root = JSONObject(vm.buildEncryptedAccountSnapshotJson())
        val saved = root.getJSONObject("threads").getJSONArray(chat)
        for (i in 0 until saved.length()) saved.getJSONObject(i).let { if (it.getString("id") == "burn") it.put("expiresAtMs", 5L) }
        vm.deleteMessageForMe("burn")
        vm.persistentChatManager.savePacket(chat, entry("n", "newer", start + 5))
        vm.restoreAccountSnapshotFromJson(root.toString())
        assertEquals(setOf("m1", "n"), vm.storedIds())
        assertEquals(listOf(chat), vm.persistentChatManager.getAllThreadIds().filter { it.startsWith("dm_") })
        for (i in 0 until saved.length()) saved.getJSONObject(i).remove("expiresAtMs")
        vm.persistentChatManager.wipeAllHistoryForDuress()
        vm.restoreAccountSnapshotFromJson(root.toString())
        assertEquals("a backup of 2.4.9 has no such field", setOf("m1", "burn"), vm.storedIds())
    }

    @Test
    fun `an unsent or edited message does not come back when it arrives again`() {
        val sender = browser()
        val vm = newViewModel()
        val packets = listOf("o1", "o2").map { packet(sender, "CHAT", "secret $it", callsign = "Zed", id = it) }
        vm.receive(*packets.toTypedArray())
        vm.persistentChatManager.unsendPacket("o1")
        vm.persistentChatManager.editPacketContent("channel_primary", "o2", "better")
        for (i in 1..210) vm.persistentChatManager.savePacket("channel_primary", entry("n$i", "n $i", System.currentTimeMillis() + i))
        val next = newViewModel()
        next.receive(*packets.toTypedArray())
        // A sender that tries again gives the packet a new time.
        newViewModel().receive(packets[0].copy(timestamp = packets[0].timestamp + 9_000))
        assertEquals(
            mapOf("o1" to "[Message unsent]", "o2" to "better"),
            newViewModel().stored("channel_primary").filter { it.id.startsWith("o") }.associate { it.id to it.content }
        )
    }

    @Test
    fun `deleting an account leaves everyone else alone`() {
        val (ann, lookAlike) = lookAlikes()
        val vm = newViewModel()
        vm.receive(announce(ann), announce(lookAlike))
        assertEquals("dm_" + ann.short, "dm_" + vm.prefs.peerIds.uiIdOf(ann.id))
        val m = vm.persistentChatManager
        fun from(id: String, src: String, name: String, text: String = "x") = entry(id, text, start).copy(sourceId = src, destId = "ALL", sourceCallsign = name)
        m.savePacket("dm_" + ann.short, from("1", ann.short, "Ann"))
        m.savePacket("dm_" + lookAlike.id, from("2", lookAlike.id, "Zed"))
        m.savePacket("channel_primary", from("3", ann.short, "Ann"))
        m.savePacket("channel_primary", from("4", ann.id, "Ann"))
        m.savePacket("channel_primary", from("5", "0x9999", "Ann @ann"))
        m.savePacket("channel_primary", from("6", "0x9998", "Bel @annabel", "hello"))
        m.savePacket("channel_primary", from("7", "0x9997", "@ann-marie"))
        m.savePacket("channel_primary", from("8", "0x9996", "Bob", "ask @ann"))
        m.savePacket("channel_primary", from("9", lookAlike.id, "Ann"))
        assertEquals(4, vm.deleteMessagesOfAccount("ann", setOf(ann.id)).removed)
        val left = newViewModel()
        assertEquals(setOf("6", "7", "8", "9"), left.storedIds("channel_primary"))
        assertEquals(setOf("2"), left.storedIds("dm_" + lookAlike.id))
        assertTrue(left.stored("dm_" + ann.short).isEmpty())
    }

    @Test
    fun `deleting the own account also finds messages from before an ID change`() {
        val vm = newViewModel()
        val me = vm.uiState.value.localNodeId
        val m = vm.persistentChatManager
        m.savePacket("channel_primary", entry("1", "x", start, incoming = false).copy(sourceId = "0x00000000AAAA0001", destId = "ALL"))
        m.savePacket("channel_primary", entry("2", "x", start, incoming = false).copy(sourceId = me, destId = "ALL"))
        m.savePacket("channel_primary", entry("3", "x", start).copy(destId = "ALL"))
        m.savePacket(chat, entry("4", "x", start).copy(destId = "0x00000000AAAA0001"))
        m.savePacket("group_g", entry("5", "x", start).copy(destId = "g"))
        assertEquals(4, vm.deleteMessagesOfAccount("", setOf(me), isOwn = true).removed)
        assertEquals(setOf("3"), newViewModel().storedIds("channel_primary"))
        assertTrue(newViewModel().stored().isEmpty())
    }

    @Test
    fun `photos that are left out are counted and shown in both languages`() {
        val vm = newViewModel()
        vm.fill(count = 5)
        for (i in 1..20) vm.persistentChatManager.savePacket(chat, entry("v$i", "[[PM_VOICENOTE]]:" + random(60_000, i), start + 100 + i))
        val (_, snapshot) = vm.encryptedAccountBackup(450_000)
        assertEquals(0, snapshot.leftOut)
        assertEquals(snapshot.mediaLeftOut, Regex("Media attachment omitted").findAll(snapshot.json).count())
        assertTrue("${snapshot.mediaLeftOut}", snapshot.mediaLeftOut in 1..19)
        for (lang in listOf("en", "el")) {
            assertTrue("7" in backupStatus(lang, 7, 0) && "8" in backupStatus(lang, 0, 8))
            assertEquals(4, setOf(backupStatus(lang, 0, 0), backupStatus(lang, 7, 0), backupStatus(lang, 0, 8), backupStatus(lang, 7, 8)).size)
        }
        assertNotEquals(backupStatus("en", 7, 8), backupStatus("el", 7, 8))
    }

    @Test
    fun `a name that is not shown is replaced in the language of the user`() {
        val vm = newViewModel()
        vm.setAppLanguage("el")
        vm.receive(packet(browser("FAKE"), "CHAT", "hi", callsign = "", id = "x1"))
        assertEquals("\u0386\u03b3\u03bd\u03c9\u03c3\u03c4\u03b7 \u03b5\u03c0\u03b1\u03c6\u03ae", vm.one("x1", "channel_primary").sourceCallsign)
    }

    @Test
    fun `after joining two chats memory holds the newest messages`() {
        val vm = newViewModel()
        val soon = System.currentTimeMillis() + 60_000
        val to = "dm_0x00C0FFEE1234B111"
        vm.fill()
        for (i in 1..500) vm.persistentChatManager.savePacket(to, entry("b$i", "b $i", start + 1000 + i).copy(expiresAtMs = if (i > 300) soon else 0L))
        vm.moveChat(chat, to)
        assertEquals(200, vm.contents(to).size)
        vm.persistentChatManager.pruneExpiredPackets(soon + 1)
        assertEquals("b300", vm.persistentChatManager.getLastPacket(to)?.id)
        assertEquals(800, vm.stored(to).size)
    }
}
