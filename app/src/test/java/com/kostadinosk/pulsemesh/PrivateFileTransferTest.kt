// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import android.util.Base64
import com.kostadinosk.pulsemesh.crypto.DoubleRatchetEngine
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.model.MeshGroup
import com.kostadinosk.pulsemesh.model.MeshPacket
import com.kostadinosk.pulsemesh.model.PacketType
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import com.kostadinosk.pulsemesh.ui.screens.fileNotice
import com.kostadinosk.pulsemesh.viewmodel.MeshViewModel
import com.kostadinosk.pulsemesh.viewmodel.showsChatIsWithSomeone
import java.security.MessageDigest
import java.util.Collections
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Files in private and group chats are encrypted. A third phone that hears every packet learns nothing. */
@RunWith(RobolectricTestRunner::class)
class PrivateFileTransferTest : PeerIdentityTestBase() {

    private val name = "secret-plans-Δ.pdf"
    private val mime = "application/x-secret-mime"

    /** Three chunks on Bluetooth, and every piece of it is recognizable. */
    private val content = (0 until 500).joinToString("") { "PLAN-%05d|".format(it) }.toByteArray(Charsets.UTF_8)

    private val wire = Collections.synchronizedList(mutableListOf<WireMeshPacket>())
    private val crashes = Collections.synchronizedList(mutableListOf<Throwable>())
    private var handlerBefore: Thread.UncaughtExceptionHandler? = null

    @Before
    fun watchForCrashes() {
        handlerBefore = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> crashes += e }
    }

    @After
    fun stopWatching() {
        Thread.setDefaultUncaughtExceptionHandler(handlerBefore)
    }

    private fun tapped(): MeshViewModel = newViewModel().also { vm -> vm.packetTapForTest = { wire += it } }

    /** Forgets everything and starts as a phone with another identity. */
    private fun anotherPhone(vm: MeshViewModel): MeshViewModel {
        vm.packetTapForTest = null
        vm.persistentChatManager.wipeAllHistoryForDuress()
        saved().edit().clear().commit()
        DoubleRatchetEngine.clearAllSessions()
        wire.clear()
        return tapped()
    }

    private fun settle(done: () -> Boolean = { false }, ms: Long = 1_500) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            idle()
            if (done()) break
            Thread.sleep(20)
        }
        idle()
    }

    private fun chunksOnWire() = wire.toList().filter { it.type == "FILE_CHUNK" }

    private fun chunkCount(bytes: ByteArray) = (bytes.size + 2047) / 2048

    /** Sends a file as the user does and returns everything that went on air for it. */
    private fun sendFile(
        vm: MeshViewModel,
        thread: String,
        bytes: ByteArray = content,
        fileName: String = name,
        type: String = mime
    ): List<WireMeshPacket> {
        wire.clear()
        // No internet and no Wi-Fi: Bluetooth only, so the chunks are small.
        vm.toggleInternetEnabled(false)
        vm.sendFileAttachment(thread, fileName, type, bytes)
        settle({ chunksOnWire().size >= chunkCount(bytes) })
        return wire.toList()
    }

    private fun knownContact(vm: MeshViewModel): Pair<Phone, String> {
        val b = phone()
        vm.receive(announce(b))
        return b to "dm_" + vm.prefs.peerIds.uiIdOf(b.id)
    }

    private fun sha256(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /** Everything a listener can read in [p], the decoded data of a chunk included. */
    private fun readable(p: WireMeshPacket): String {
        val data = runCatching { Base64.decode(JSONObject(p.payload).getString("data"), Base64.DEFAULT) }.getOrNull()
        return p.toString() + String(p.toString().toByteArray(Charsets.UTF_8), Charsets.ISO_8859_1) +
            (data?.let { String(it, Charsets.ISO_8859_1) } ?: "")
    }

    private fun assertNothingPrivate(packets: List<WireMeshPacket>, bytes: ByteArray = content) {
        val heard = packets.joinToString("\n") { readable(it) }
        for (secret in listOf(name, "secret-plans", mime, sha256(bytes))) {
            assertFalse("'$secret' is on the air", heard.contains(secret, ignoreCase = true))
        }
        val text = String(bytes, Charsets.ISO_8859_1)
        val pieces = (0..text.length - 16).mapTo(HashSet()) { text.substring(it, it + 16) }
        for (i in 0..heard.length - 16) {
            assertFalse("content is on the air at $i", heard.substring(i, i + 16) in pieces)
        }
    }

    private fun files(vm: MeshViewModel) = vm.persistentChatManager.getAllThreadIds()
        .flatMap { t -> vm.persistentChatManager.getPacketsForThread(t).map { t to it } }
        .filter { it.second.content.startsWith("[[PM_FILE]]:") }

    private fun bytesOf(vm: MeshViewModel, p: MeshPacket) =
        vm.chunkedFileTransferManager.readEncryptedAttachment(p.attachmentPath)

    /** A chunk of this phone's file, sent on by [from] to [to]. */
    private fun WireMeshPacket.from(from: Phone, to: MeshViewModel) =
        copy(srcNodeId = from.id, dstNodeId = to.uiState.value.localNodeId, senderPubKey = "", headerSig = "", srcEphemeralId = "")

    /** What [b] would have sent to get this file to [r]: its own encrypted message and the chunks. */
    private class Sent(val offerText: String, val chunks: List<WireMeshPacket>)

    private fun capture(vm: MeshViewModel, b: Phone, thread: String, bytes: ByteArray = content): Sent {
        val packets = sendFile(vm, thread, bytes)
        val offer = packets.first { it.type == "E2EE_DM" }
        return Sent(opens(vm, b, offer)!!, packets.filter { it.type == "FILE_CHUNK" })
    }

    /** A fresh phone that knows [b], and the message with the offer in it. */
    private fun recipientOf(vm: MeshViewModel, b: Phone): MeshViewModel = anotherPhone(vm).also { it.receive(announce(b)) }

    private fun countsAsMessage(vm: MeshViewModel, thread: String) = vm.persistentChatManager.getPacketsForThread(thread)
        .any { it.showsChatIsWithSomeone(thread.removePrefix("dm_")) }

    private fun chatWith(vm: MeshViewModel, p: Phone) = "dm_" + vm.prefs.peerIds.uiIdOf(p.id)

    @Test
    fun noPacketOfAPrivateFileShowsWhatItIs() {
        val vm = tapped()
        val (b, thread) = knownContact(vm)

        val packets = sendFile(vm, thread)

        assertEquals(chunkCount(content), packets.count { it.type == "FILE_CHUNK" })
        assertTrue("the offer is inside the encrypted message", packets.none { it.type == "FILE_OFFER" })
        assertNothingPrivate(packets)
        val offer = packets.first { it.type == "E2EE_DM" }
        assertTrue("the contact can open the message", opens(vm, b, offer)!!.contains("2.5.0"))
        assertEquals(emptyList<Throwable>(), crashes.toList())
    }

    @Test
    fun theRecipientGetsTheFileAndAThirdPhoneSavesNothing() {
        var vm = tapped()
        val (b, thread) = knownContact(vm)
        val heard = sendFile(vm, thread)
        val sent = Sent(opens(vm, b, heard.first { it.type == "E2EE_DM" })!!, heard.filter { it.type == "FILE_CHUNK" })

        vm = recipientOf(vm, b)
        vm.receive(dm(vm, b, sent.offerText))
        sent.chunks.forEach { vm.receive(it.from(b, vm)) }

        val (chat, entry) = files(vm).single()
        assertEquals(chatWith(vm, b), chat)
        assertEquals("[[PM_FILE]]:$name (${content.size}B)", entry.content)
        assertArrayEquals(content, bytesOf(vm, entry))
        assertEquals(mime, entry.attachmentMime)
        assertTrue("an encrypted file counts as a message of the contact", countsAsMessage(vm, chat))

        vm = anotherPhone(vm)
        vm.receive(announce(b))
        heard.forEach { vm.receive(it) }
        settle(ms = 300)

        assertEquals(emptyList<Pair<String, MeshPacket>>(), files(vm))
        assertTrue(vm.chunkedFileTransferManager.transfers.value.isEmpty())
        assertTrue(vm.persistentChatManager.getAllThreadIds().flatMap { vm.contents(it) }.none { name in it })
    }

    @Test
    fun aChangedSwappedOrMissingChunkIsNeverAccepted() {
        var vm = tapped()
        val (b, thread) = knownContact(vm)
        val sent = capture(vm, b, thread)
        vm = recipientOf(vm, b)
        vm.receive(dm(vm, b, sent.offerText))
        val chunks = sent.chunks.map { it.from(b, vm) }
        fun WireMeshPacket.with(change: JSONObject.() -> Unit) = copy(payload = JSONObject(payload).apply(change).toString())
        fun data(p: WireMeshPacket) = JSONObject(p.payload).getString("data")
        fun isComplete() = files(vm).single().second.attachmentPath.isNotBlank()

        val flipped = Base64.decode(data(chunks[0]), Base64.DEFAULT).also { it[20] = (it[20].toInt() xor 1).toByte() }
        vm.receive(chunks[1], chunks[2])
        vm.receive(chunks[0].with { put("data", Base64.encodeToString(flipped, Base64.NO_WRAP)) })
        assertFalse("changed", isComplete())
        vm.receive(chunks[0].with { put("data", data(chunks[1])) })
        assertFalse("swapped", isComplete())
        vm.receive(chunks[0].with { put("total", 2) })
        assertFalse("other count", isComplete())
        vm.receive(chunks[0].with { put("data", Base64.encodeToString(content.copyOf(2048), Base64.NO_WRAP)) })
        assertFalse("plaintext", isComplete())

        // The missing chunk is still welcome, under the packet ID that the bad ones used.
        vm.receive(chunks[0])
        assertTrue(isComplete())
        assertArrayEquals(content, bytesOf(vm, files(vm).single().second))
    }

    @Test
    fun aStrangerCannotPlaceAFileInAContactsChat() {
        val vm = tapped()
        val (b, thread) = knownContact(vm)
        val stranger = browser("0x1111222233334444")
        val me = vm.uiState.value.localNodeId

        plantPlain(vm, stranger, "t1", me, thread)
        plantPlain(vm, stranger, "t2", "ALL", thread)
        plantPlain(vm, stranger, "t3", "0x9999888877776666", thread)

        assertEquals(emptyList<String>(), vm.contents(thread))
        assertFalse(countsAsMessage(vm, thread))
        val saved = files(vm).map { it.first }.toSet()
        assertEquals("to us: the stranger's chat; to all: the public channel; to others: nowhere",
            setOf(chatWith(vm, stranger), "channel_primary"), saved)
        assertEquals(2, files(vm).size)
    }

    /** A file as 2.4.9 sends it: offer and chunks in the clear. */
    private fun plantPlain(
        vm: MeshViewModel,
        from: Phone,
        tid: String,
        dst: String,
        thread: String,
        bytes: ByteArray = "hi".toByteArray(),
        type: String = "text/plain",
        chunkSize: Int = 1024
    ) {
        val chunks = bytes.toList().chunked(chunkSize).map { it.toByteArray() }
        val offer = JSONObject().put("tid", tid).put("threadId", thread).put("name", "$tid.txt").put("mime", type)
            .put("size", bytes.size).put("chunks", chunks.size).put("chunkSize", chunkSize).put("sha256", sha256(bytes))
        vm.receive(packet(from, "FILE_OFFER", offer.toString(), dst = dst, pk = "", id = "foff_$tid"))
        chunks.forEachIndexed { i, c ->
            val body = JSONObject().put("tid", tid).put("idx", i).put("total", chunks.size)
                .put("data", Base64.encodeToString(c, Base64.NO_WRAP))
            vm.receive(packet(from, "FILE_CHUNK", body.toString(), dst = dst, pk = "", id = "fchk_${tid}_$i"))
        }
    }

    @Test
    fun aPlaintextFileOfAnOldPhoneIsShownAsNotEncryptedAndProvesNothing() {
        val vm = tapped()
        val (b, thread) = knownContact(vm)

        plantPlain(vm, b, "old1", vm.uiState.value.localNodeId, "dm_" + vm.uiState.value.localNodeId)
        plantPlain(vm, b, "old2", "0x" + vm.uiState.value.localNodeId.takeLast(4), thread)

        val (chat, entry) = files(vm).single()
        assertEquals("the sender's chat, not the one the offer names", thread, chat)
        assertTrue(entry.rawHexBadge, entry.rawHexBadge.contains("NOT ENCRYPTED"))
        assertArrayEquals("hi".toByteArray(), bytesOf(vm, entry))
        assertFalse(countsAsMessage(vm, thread))
    }

    @Test
    fun withoutAKeyAFileWaitsAndNothingGoesOut() {
        val vm = tapped()
        val b = phone()
        val thread = "dm_${b.id}"

        wire.clear()
        vm.sendFileAttachment(thread, name, mime, content)
        settle(ms = 600)

        assertTrue(wire.none { it.type.startsWith("FILE_") || it.type == "E2EE_DM" })
        assertNothingPrivate(wire.toList())
        val waiting = files(vm).single().second
        assertEquals("Waiting for key exchange", waiting.transport)
        assertTrue(waiting.rawHexBadge.contains("KEY EXCHANGE PENDING"))

        wire.clear()
        vm.toggleInternetEnabled(false)
        vm.receive(announce(b))
        settle({ chunksOnWire().size >= chunkCount(content) })

        val packets = wire.toList()
        assertEquals(chunkCount(content), packets.count { it.type == "FILE_CHUNK" })
        assertTrue(packets.none { it.type == "FILE_OFFER" })
        assertNothingPrivate(packets)
        val offer = packets.first { it.type == "E2EE_DM" }
        assertEquals(waiting.id, offer.packetId)
        assertTrue(opens(vm, b, offer)!!.contains("2.5.0"))
        assertFalse(files(vm).single().second.rawHexBadge.contains("KEY EXCHANGE PENDING"))
    }

    @Test
    fun aWaitingFileIsSentAlsoWhenTheChatHasGrownPast200Entries() {
        val vm = tapped()
        val b = phone()
        val thread = "dm_${b.id}"
        vm.sendFileAttachment(thread, name, mime, content)
        idle()
        val now = System.currentTimeMillis()
        repeat(210) { i ->
            vm.persistentChatManager.savePacket(
                thread,
                MeshPacket(
                    id = "junk$i", sourceId = b.id, destId = vm.uiState.value.localNodeId, sourceCallsign = "Alpha",
                    type = PacketType.TEXT, content = "junk $i", hops = 0, isIncoming = true, timestamp = now + 1 + i,
                    rawHexBadge = "[junk$i | NOT ENCRYPTED | FILE 00]"
                )
            )
        }

        wire.clear()
        vm.toggleInternetEnabled(false)
        vm.receive(announce(b))
        settle({ chunksOnWire().size >= chunkCount(content) })

        assertEquals(chunkCount(content), chunksOnWire().size)
        assertNothingPrivate(wire.toList())
    }

    @Test
    fun pauseAndResumeStayEncrypted() {
        var vm = tapped()
        val (b, thread) = knownContact(vm)
        val sent = capture(vm, b, thread)
        vm = recipientOf(vm, b)
        vm.receive(dm(vm, b, sent.offerText))
        val chunks = sent.chunks.map { it.from(b, vm) }
        vm.receive(chunks[0])
        val tid = vm.chunkedFileTransferManager.transfers.value.keys.single()

        vm.pauseFileTransfer(tid)
        wire.clear()
        vm.resumeFileTransfer(tid)
        settle({ wire.any { it.type == "FILE_RESUME" } })

        val request = wire.single { it.type == "FILE_RESUME" }
        assertEquals("1,2", JSONObject(request.payload).getString("missingCsv"))
        assertEquals(setOf("tid", "missingCsv"), JSONObject(request.payload).keys().asSequence().toSet())
        assertEquals("only to the sender", vm.fullIdForTest(b.id), vm.fullIdForTest(request.dstNodeId))

        vm.receive(chunks[1], chunks[2])
        assertArrayEquals(content, bytesOf(vm, files(vm).single().second))
    }

    private fun MeshViewModel.fullIdForTest(id: String) = prefs.peerIds.resolve(id)

    @Test
    fun aPhoneOfTheOldVersionReadsASentence() {
        val vm = tapped()
        val (b, thread) = knownContact(vm)

        val offer = sendFile(vm, thread).first { it.type == "E2EE_DM" }

        val text = opens(vm, b, offer)!!
        // What a screen shows: the invisible tag characters of the offer are not drawn.
        val visible = text.codePoints().toArray().filter { it !in 0xE0000..0xE007F }
            .joinToString("") { String(Character.toChars(it)) }
        assertEquals("I sent you a file. You need PulseMesh 2.5.0 or newer to open it.", visible)
        assertFalse(text.startsWith("[[PM_"))
        assertTrue("shown first", text.startsWith(visible))
        assertNotEquals(visible, text)
    }

    @Test
    fun aGreekPhoneSendsTheSentenceInGreek() {
        val vm = tapped()
        vm.setAppLanguage("el")
        val (b, thread) = knownContact(vm)

        val text = opens(vm, b, sendFile(vm, thread).first { it.type == "E2EE_DM" })!!

        assertTrue(text, text.startsWith("Σου έστειλα ένα αρχείο. Χρειάζεσαι το PulseMesh 2.5.0 ή νεότερο"))
    }

    private fun group(vm: MeshViewModel, id: String, key: String, vararg members: Phone) {
        vm.prefs.saveGroupAesKey(id, key)
        vm.prefs.saveMeshGroups(
            listOf(MeshGroup(id, "Team", members.map { it.id } + vm.uiState.value.localNodeId, groupKeyBase64 = key))
        )
    }

    @Test
    fun aGroupFileOpensWithTheGroupKeyOnly() {
        var vm = tapped()
        val b = phone()
        val key = TacticalE2eeManager.generateGroupAesKeyBase64()
        group(vm, "g1", key, b)

        val heard = sendFile(vm, "group_g1")

        assertEquals(chunkCount(content), heard.count { it.type == "FILE_CHUNK" })
        assertTrue(heard.none { it.type == "FILE_OFFER" })
        assertNothingPrivate(heard)
        val offer = heard.first { it.type == "GROUP_CHAT" }
        val offerText = TacticalE2eeManager.decryptWithGroupKey(offer.payload, key)
        val chunks = heard.filter { it.type == "FILE_CHUNK" }

        fun deliver(to: MeshViewModel) {
            val me = to.uiState.value.localNodeId
            to.receive(
                packet(b, "GROUP_CHAT", TacticalE2eeManager.encryptWithGroupKey(offerText, key)!!, dst = "g1", id = "g_offer")
                    .copy(groupId = "g1", groupName = "Team", memberIdsCsv = "${b.id},$me")
            )
            chunks.forEach { to.receive(it.copy(srcNodeId = b.id)) }
        }

        vm = anotherPhone(vm)
        group(vm, "g1", key, b)
        deliver(vm)
        val (chat, entry) = files(vm).single()
        assertEquals("group_g1", chat)
        assertArrayEquals(content, bytesOf(vm, entry))

        vm = anotherPhone(vm)
        group(vm, "g1", TacticalE2eeManager.generateGroupAesKeyBase64(), b)
        deliver(vm)
        assertEquals(emptyList<Pair<String, MeshPacket>>(), files(vm))
        assertTrue(vm.chunkedFileTransferManager.transfers.value.isEmpty())
    }

    /** A long voice note over Bluetooth, as 2.4.9 and this version send it: the encrypted message cut into chunks. */
    private fun chunkedVoiceNote(vm: MeshViewModel, from: Phone, tid: String, body: String, dst: String) =
        plantPlain(vm, from, tid, dst, "dm_$dst", body.toByteArray(), "audio/pulsemesh-voicenote", 1024)

    @Test
    fun aVoiceNoteInChunksIsStoredOnlyIfItOpensWithTheSendersKey() {
        val vm = tapped()
        val (b, thread) = knownContact(vm)
        val me = vm.uiState.value.localNodeId
        val voice = "[[PM_VOICENOTE]]:2|3000|AAAA|" + Base64.encodeToString(ByteArray(600) { 7 }, Base64.NO_WRAP)

        chunkedVoiceNote(vm, b, "fake1", voice, me)
        assertEquals("plaintext is not a voice note of the contact", emptyList<String>(), vm.contents(thread))

        val original = dm(vm, b, voice, id = "PKT#VOICE1")
        chunkedVoiceNote(vm, b, "PKT#VOICE1", original.payload, me)
        assertEquals(listOf(voice), vm.contents(thread))
        assertTrue(countsAsMessage(vm, thread))

        // The message itself arrives after its chunks, then the chunks once more.
        vm.receive(original)
        chunkedVoiceNote(vm, b, "PKT#VOICE1", original.payload, me)
        assertEquals(listOf(voice), vm.contents(thread))

        // The message arrives first: the chunks of the same message add nothing.
        val second = dm(vm, b, voice + "x", id = "PKT#VOICE2")
        vm.receive(second)
        chunkedVoiceNote(vm, b, "PKT#VOICE2", second.payload, me)
        assertEquals(listOf(voice + "x", voice), vm.contents(thread))
    }

    @Test
    fun onBluetoothOnlyLongMessagesAndFilesAreSentWithoutACrash() {
        val vm = tapped()
        val (_, thread) = knownContact(vm)

        vm.sendMessageInThread(thread, "long ".repeat(800))
        idle()
        sendFile(vm, thread)
        settle(ms = 400)

        assertEquals(emptyList<Throwable>(), crashes.toList())
        assertEquals(chunkCount(content), chunksOnWire().size)
    }

    @Test
    fun filesInThePublicChannelStayPublic() {
        val vm = tapped()

        val packets = sendFile(vm, "channel_primary")

        assertEquals(1, packets.count { it.type == "FILE_OFFER" })
        assertTrue(packets.all { it.dstNodeId == "ALL" })
        val other = anotherPhone(vm)
        packets.forEach { other.receive(it.copy(srcNodeId = "0xAAAABBBBCCCCDDDD")) }
        val (chat, entry) = files(other).single()
        assertEquals("channel_primary", chat)
        assertArrayEquals(content, bytesOf(other, entry))
    }

    @Test
    fun aReceivedFileNeverTakesTheIdOfAnotherEntry() {
        var vm = tapped()
        val (b, thread) = knownContact(vm)
        val sent = capture(vm, b, thread)
        vm = recipientOf(vm, b)
        val chat = chatWith(vm, b)
        vm.oldMessage(chat, "mine")
        val mine = vm.persistentChatManager.getPacketsForThread(chat).single()

        val offer = dm(vm, b, sent.offerText, id = mine.id)
        vm.receive(offer)
        sent.chunks.forEach { vm.receive(it.from(b, vm)) }

        val entries = vm.persistentChatManager.getPacketsForThread(chat)
        assertEquals(2, entries.size)
        assertEquals("mine", entries.single { it.id == mine.id }.content)
        assertArrayEquals(content, bytesOf(vm, entries.single { it.id != mine.id }))
    }

    @Test
    fun aRepeatedOfferAddsOneEntryAndDoesNotBreakTheChat() {
        var vm = tapped()
        val (b, thread) = knownContact(vm)
        val sent = capture(vm, b, thread)
        vm = recipientOf(vm, b)
        val lost = dm(vm, b, "lost")
        val offer = dm(vm, b, sent.offerText)

        vm.receive(offer)
        vm.receive(offer)
        sent.chunks.forEach { vm.receive(it.from(b, vm)) }
        vm.receive(dm(vm, b, "after"))
        vm.receive(lost)

        assertEquals(1, files(vm).size)
        assertTrue(vm.contents(chatWith(vm, b)).containsAll(listOf("after", "lost")))
    }

    @Test
    fun onlySoManyUnfinishedTransfersOfOneSenderAreOpen() {
        var vm = tapped()
        val (b, thread) = knownContact(vm)
        val one = "0123456789".repeat(10).toByteArray()
        val sent = (1..5).map { capture(vm, b, thread, one) }
        vm = recipientOf(vm, b)

        sent.forEach { vm.receive(dm(vm, b, it.offerText)) }
        sent.forEach { s -> s.chunks.forEach { vm.receive(it.from(b, vm)) } }

        assertEquals(5, files(vm).size)
        assertEquals(4, files(vm).count { it.second.attachmentPath.isNotBlank() })
    }

    @Test
    fun anUnfinishedTransferExpires() {
        var vm = tapped()
        val (b, thread) = knownContact(vm)
        val sent = capture(vm, b, thread)
        vm = recipientOf(vm, b)
        var now = System.currentTimeMillis()
        vm.chunkedFileTransferManager.clock = { now }
        vm.receive(dm(vm, b, sent.offerText))
        val chunks = sent.chunks.map { it.from(b, vm) }
        vm.receive(chunks[0])

        now += 31 * 60_000L
        vm.receive(chunks[1], chunks[2])

        assertEquals("", files(vm).single().second.attachmentPath)
    }

    @Test
    fun theChatSaysWhoCanReadAFile() {
        fun file(incoming: Boolean, badge: String, dst: String = "0x1", path: String = "p") = MeshPacket(
            id = "f", sourceId = "0x2", destId = dst, sourceCallsign = "A", type = PacketType.TEXT,
            content = "[[PM_FILE]]:a.txt (2B)", hops = 0, rawHexBadge = badge, isIncoming = incoming,
            attachmentPath = path, attachmentName = "a.txt", attachmentSizeBytes = 2L
        )
        fun notice(p: MeshPacket) = fileNotice(p, "en")

        assertEquals("Anyone can read this file", notice(file(false, "[f | FILE 2B]", dst = "ALL")))
        assertEquals("Not encrypted", notice(file(true, "[f | 0x1 | NOT ENCRYPTED | FILE ab]")))
        // A node ID can contain the letters of a mark.
        assertEquals("Not encrypted", notice(file(true, "[f | 0xAAE2EE | NOT ENCRYPTED | FILE ab]")))
        assertEquals("Not encrypted", notice(file(false, "[ft_1 | FILE 2B]")))
        assertEquals("Encrypted", notice(file(true, "[f | 0x2->0x1 | E2EE FILE ab]")))
        assertEquals("Encrypted. Not received completely yet.", notice(file(true, "[f | 0x2->0x1 | E2EE FILE ab]", path = "")))
        val sent = "Encrypted. Opening it needs PulseMesh 2.5.0 or newer."
        assertEquals(sent, notice(file(false, "[f | 0x2->0x1 | DOUBLE RATCHET PMDR3 FS + AES-256-GCM]")))
        assertEquals(sent, notice(file(false, "[f | 0x2->g1 | GROUP AES-256-GCM]")))
        assertEquals(null, notice(file(false, "[f | ECDH KEY EXCHANGE PENDING]")))
        assertEquals(null, notice(file(true, "[f]").copy(content = "hello")))
        assertEquals("a typed text", null, notice(file(true, "[f | 0x2->0x1 | Hop 1]").copy(attachmentName = "")))
    }
}
