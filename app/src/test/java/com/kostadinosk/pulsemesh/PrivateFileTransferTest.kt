// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.viewmodel.controllers.ChunkedFileTransferManager
import com.kostadinosk.pulsemesh.viewmodel.controllers.FileTransferState
import androidx.test.core.app.ApplicationProvider
import android.app.Application
import android.util.Base64
import com.kostadinosk.pulsemesh.crypto.DoubleRatchetEngine
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.model.MeshGroup
import com.kostadinosk.pulsemesh.model.MeshPacket
import com.kostadinosk.pulsemesh.model.PacketType
import com.kostadinosk.pulsemesh.service.PeerKeyPolicy
import com.kostadinosk.pulsemesh.service.FileCrypto
import com.kostadinosk.pulsemesh.service.FileOffer
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import com.kostadinosk.pulsemesh.ui.screens.fileNotice
import com.kostadinosk.pulsemesh.ui.screens.isLegacyWithoutForwardSecrecy
import com.kostadinosk.pulsemesh.ui.screens.isLegacyWithoutPrekey
import com.kostadinosk.pulsemesh.ui.screens.isSessionFailed
import com.kostadinosk.pulsemesh.ui.screens.isWaitingForKey
import com.kostadinosk.pulsemesh.viewmodel.MeshViewModel
import com.kostadinosk.pulsemesh.viewmodel.acceptGroupRequest
import com.kostadinosk.pulsemesh.viewmodel.showsChatIsWithSomeone
import java.security.MessageDigest
import java.util.Collections
import kotlinx.coroutines.flow.update
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertNull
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
        chunkSize: Int = 1024,
        fileName: String = "$tid.txt"
    ) {
        val chunks = bytes.toList().chunked(chunkSize).map { it.toByteArray() }
        val offer = JSONObject().put("tid", tid).put("threadId", thread).put("name", fileName).put("mime", type)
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
        // 2.4.9 addresses a private chat by the last four characters.
        plantPlain(vm, b, "old2", "0x" + vm.uiState.value.localNodeId.takeLast(4), thread)

        assertEquals(2, files(vm).size)
        assertEquals("the sender's chat, not the one the offer names", listOf(thread, thread), files(vm).map { it.first })
        val entry = files(vm).first { it.second.attachmentName == "old2.txt" }.second
        assertTrue(entry.rawHexBadge, entry.rawHexBadge.contains("NOT ENCRYPTED"))
        assertArrayEquals("hi".toByteArray(), bytesOf(vm, entry))
        assertFalse(countsAsMessage(vm, thread))
    }

    @Test
    fun anAddressOfAnotherPhoneTakesNoFile() {
        val vm = tapped()
        val (b, thread) = knownContact(vm)
        val me = vm.uiState.value.localNodeId
        val tail = me.takeLast(4)

        plantPlain(vm, b, "other", "0x" + (if (tail == "0000") "1111" else "0000"), thread)
        plantPlain(vm, b, "lookalike", "0x00C0FFEE1234$tail", thread)
        assertEquals(emptyList<Any>(), files(vm))

        plantPlain(vm, b, "mine", me, thread)
        assertEquals(1, files(vm).size)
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
        // What a screen shows: the variation selectors of the offer are not drawn.
        val visible = text.codePoints().toArray().filter { it !in 0xE0100..0xE01EF && it !in 0xFE00..0xFE0F }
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

        assertTrue(text, text.startsWith("Σου έστειλα αρχείο. Ανοίγει με PulseMesh 2.5.0 ή νεότερο."))
    }

    private fun group(vm: MeshViewModel, id: String, key: String, vararg members: Phone) {
        vm.prefs.saveGroupAesKey(id, key)
        vm.prefs.saveMeshGroups(
            listOf(MeshGroup(id, "Team", members.map { it.id } + vm.uiState.value.localNodeId, groupKeyBase64 = key))
        )
    }

    @Test
    fun anUnsendReachesAFileWhoseIdAnotherMessageTook() {
        var vm = tapped()
        val (b, thread) = knownContact(vm)
        val heard = sendFile(vm, thread)
        val offerText = opens(vm, b, heard.first { it.type == "E2EE_DM" })!!
        vm = recipientOf(vm, b)

        // A genuine message of the sender, passed off under the ID of the file.
        vm.receive(dm(vm, b, "another", id = "f1"))
        vm.receive(dm(vm, b, offerText, id = "f1"))
        assertEquals(1, files(vm).size)
        val unsend = JSONObject().put("op", "unsend").put("id", "f1").put("at", System.currentTimeMillis())
        vm.receive(dm(vm, b, "[[PM_CHANGE_V1]]:$unsend", id = "chg_1").copy(type = "MSG_CHANGE"))

        val left = vm.persistentChatManager.getPacketsForThread(chatWith(vm, b)).filter { it.isIncoming && !it.isUnsent }
        assertEquals(emptyList<String>(), left.map { it.content })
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

    private fun voiceNote(ms: Int) =
        "[[PM_VOICENOTE]]:ADPCM8K:$ms:10,20,30:" + Base64.encodeToString(ByteArray(600) { 7 }, Base64.NO_WRAP)

    @Test
    fun aVoiceNoteInChunksIsStoredOnlyIfItOpensWithTheSendersKey() {
        val vm = tapped()
        val (b, thread) = knownContact(vm)
        val me = vm.uiState.value.localNodeId
        val voice = voiceNote(3000)
        val later = voiceNote(3100)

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
        val second = dm(vm, b, later, id = "PKT#VOICE2")
        vm.receive(second)
        chunkedVoiceNote(vm, b, "PKT#VOICE2", second.payload, me)
        assertEquals(listOf(later, voice), vm.contents(thread))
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
        assertEquals("Encrypted", notice(file(true, "[f | 0x2->0x1 | E2EE FILE 0123456789abcdef]")))
        assertEquals("Encrypted. Not received completely yet.", notice(file(true, "[f | 0x2->0x1 | E2EE FILE 0123456789abcdef]", path = "")))
        val sent = "Encrypted. Opening it needs PulseMesh 2.5.0 or newer."
        assertEquals(sent, notice(file(false, "[f | 0x2->0x1 | DOUBLE RATCHET PMDR3 FS + AES-256-GCM]")))
        assertEquals(sent, notice(file(false, "[f | 0x2->g1 | GROUP AES-256-GCM]")))
        assertEquals(null, notice(file(false, "[f | ECDH KEY EXCHANGE PENDING]")))
        assertEquals(null, notice(file(true, "[f]").copy(content = "hello")))
        val typed = file(true, "[f | 0x2->0x1 | Hop 1]", path = "").copy(attachmentName = "", attachmentSizeBytes = 0L)
        assertEquals("a typed text", null, notice(typed))
    }

    /**
     * A phone with 2.4.9 that only has Bluetooth crashes when it passes on a packet of more than 2048 bytes. The
     * offer must stay under that, the whole packet and not only its text.
     */
    @Test
    fun everyOfferStaysSmallEnoughForAPhoneOfTheOldVersionToPassOn() {
        val vm = tapped()
        vm.updateCallsign("Alexandros-Papadopoulos")
        vm._uiState.update { it.copy(claimedUsername = "alexandros_papadop") }
        val (b, thread) = knownContact(vm)
        val friends = (1..6).map { phone() }
        group(vm, "grp_0123456789abcdef", TacticalE2eeManager.generateGroupAesKeyBase64(), b, *friends.toTypedArray())
        val names = listOf(
            "a.pdf",
            "Φωτογραφία της συνάντησης στο βόρειο καταφύγιο 2026.pdf",
            "x".repeat(250) + ".docx"
        )
        val types = listOf(
            "application/pdf",
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "application/x-" + "y".repeat(100)
        )
        val largest = mutableMapOf<String, Int>()
        // 2.4.9 measures the payload. The whole packet is held to the same limit, so that there is room to spare.
        fun check(offer: WireMeshPacket, what: String) {
            val bytes = vm.offGridBleEngine.packetToJson(offer).toByteArray(Charsets.UTF_8).size
            largest.merge(offer.type, bytes, ::maxOf)
            largest.merge("${offer.type} payload", offer.payload.toByteArray(Charsets.UTF_8).size, ::maxOf)
            assertTrue("$what: $bytes bytes", bytes < 2048)
        }
        for (language in listOf("en", "el")) {
            vm.setAppLanguage(language)
            for (fileName in names) for (type in types) {
                val dmOffer = sendFile(vm, thread, ByteArray(100) { 1 }, fileName, type).first { it.type == "E2EE_DM" }
                check(dmOffer, "contact $language $fileName $type")
                val groupOffer = sendFile(vm, "group_grp_0123456789abcdef", ByteArray(100) { 1 }, fileName, type)
                    .first { it.type == "GROUP_CHAT" }
                check(groupOffer, "group $language $fileName $type")
            }
            // Offered again, the message carries a little more.
            val entry = vm.persistentChatManager.getPacketsForThread(thread).first { it.attachmentName == names[2] }
            wire.clear()
            vm.retrySendChatPacket(entry)
            settle({ wire.any { it.type == "E2EE_DM" } })
            check(wire.first { it.type == "E2EE_DM" }, "offered again $language")
        }
        println("largest offer packets: $largest")
    }

    @Test
    fun nothingASenderChoosesSetsOrHidesTheLabelOfAFile() {
        val vm = tapped()
        val (b, thread) = knownContact(vm)
        val me = vm.uiState.value.localNodeId
        val spoof = browser(b.id)
        val ids = listOf("RATCHET", "GROUP AES", "KEY EXCHANGE PENDING", "| E2EE FILE 0123456789abcdef]")

        ids.forEachIndexed { i, tid -> plantPlain(vm, spoof, tid, me, thread, "x$i".toByteArray()) }
        plantPlain(vm, spoof, "noname", me, thread, "no name".toByteArray(), fileName = "")

        val planted = files(vm)
        assertEquals(5, planted.size)
        planted.forEach { assertEquals(it.second.rawHexBadge, "Not encrypted", fileNotice(it.second, "en")) }
    }

    @Test
    fun nothingASenderChoosesStartsTheOtherNotesUnderAMessage() {
        val vm = tapped()
        val (b, thread) = knownContact(vm)
        val ids = listOf(
            "KEY EXCHANGE PENDING", "SECURE SESSION COULD NOT BE ESTABLISHED", "LEGACY_NO_FS", "PMDR2_NO_PREKEY"
        )

        ids.forEach { vm.receive(dm(vm, b, "hello $it", id = it)) }

        val entries = vm.persistentChatManager.getPacketsForThread(thread)
        assertEquals(ids.size, entries.size)
        entries.forEach {
            assertFalse(it.rawHexBadge, isWaitingForKey(it))
            assertFalse(it.rawHexBadge, isSessionFailed(it))
            assertFalse(it.rawHexBadge, isLegacyWithoutForwardSecrecy(it))
            assertFalse(it.rawHexBadge, isLegacyWithoutPrekey(it))
        }
    }

    private fun hugeOffer() = FileOffer("x.bin", "application/octet-stream", FileCrypto.MAX_FILE_BYTES, 32_768, FileCrypto.newKey())

    private fun isStored(vm: MeshViewModel) = files(vm).any { it.second.attachmentPath.isNotBlank() }

    /** A contact is someone this user has written to. */
    private fun recipientWhoWroteTo(vm: MeshViewModel, b: Phone): MeshViewModel =
        recipientOf(vm, b).also { it.oldMessage(chatWith(it, b), "hello") }

    @Test
    fun aStrangersHugeOfferDoesNotKeepAContactsFileOut() {
        var vm = tapped()
        val (b, thread) = knownContact(vm)
        val sent = capture(vm, b, thread)
        vm = recipientWhoWroteTo(vm, b)

        repeat(3) {
            val stranger = phone()
            vm.receive(announce(stranger))
            vm.receive(dm(vm, stranger, FileCrypto.offerText("hi", hugeOffer())))
        }
        vm.receive(dm(vm, b, sent.offerText))
        sent.chunks.forEach { vm.receive(it.from(b, vm)) }

        assertTrue(isStored(vm))
    }

    @Test
    fun strangersCannotPushARunningFileOfAContactOut() {
        var vm = tapped()
        val (b, thread) = knownContact(vm)
        val sent = capture(vm, b, thread)
        vm = recipientWhoWroteTo(vm, b)
        vm.receive(dm(vm, b, sent.offerText))
        val chunks = sent.chunks.map { it.from(b, vm) }
        vm.receive(chunks[0])

        repeat(20) {
            val stranger = phone()
            vm.receive(announce(stranger))
            vm.receive(dm(vm, stranger, FileCrypto.offerText("hi", hugeOffer())))
            plantPlain(vm, browser("0x11112222333344$it"), "p$it", vm.uiState.value.localNodeId, thread)
        }
        vm.receive(chunks[1], chunks[2])

        assertArrayEquals(content, bytesOf(vm, files(vm).single { it.second.attachmentName == name }.second))
    }

    @Test
    fun aHugePlainOfferDoesNotKeepOtherPlainFilesOut() {
        val vm = tapped()
        val (b, thread) = knownContact(vm)
        val me = vm.uiState.value.localNodeId
        val huge = JSONObject().put("tid", "huge").put("name", "x").put("size", FileCrypto.MAX_FILE_BYTES)
            .put("chunks", 4096).put("chunkSize", 32_768)
        vm.receive(packet(browser("0x1111222233334444"), "FILE_OFFER", huge.toString(), dst = me, pk = ""))

        plantPlain(vm, b, "old1", me, thread)

        assertArrayEquals("hi".toByteArray(), bytesOf(vm, files(vm).single().second))
    }

    @Test
    fun lostFilesOfAContactMakeRoomForTheNextOne() {
        var vm = tapped()
        val (b, thread) = knownContact(vm)
        val sent = (1..5).map { capture(vm, b, thread) }
        vm = recipientWhoWroteTo(vm, b)

        sent.take(4).forEach { vm.receive(dm(vm, b, it.offerText)) }
        // The first one got something, so it is not the one that goes.
        vm.receive(sent[0].chunks[0].from(b, vm))
        vm.receive(dm(vm, b, sent[4].offerText))
        sent[4].chunks.forEach { vm.receive(it.from(b, vm)) }
        sent[0].chunks.drop(1).forEach { vm.receive(it.from(b, vm)) }

        assertEquals(2, files(vm).count { it.second.attachmentPath.isNotBlank() })
    }

    private fun ack(from: Phone, vm: MeshViewModel, type: String, payload: String) =
        packet(from, type, payload, dst = vm.uiState.value.localNodeId, pk = "")

    private fun own(vm: MeshViewModel, thread: String) =
        vm.persistentChatManager.getPacketsForThread(thread).single { !it.isIncoming }

    private fun offerOf(vm: MeshViewModel, b: Phone, sent: WireMeshPacket) = FileCrypto.readOffer(opens(vm, b, sent)!!)!!

    @Test
    fun aFileIsDeliveredOnlyWhenTheRecipientSaysItIsComplete() {
        val vm = tapped()
        val (b, thread) = knownContact(vm)
        val message = sendFile(vm, thread).first { it.type == "E2EE_DM" }
        val offer = offerOf(vm, b, message)

        vm.receive(ack(b, vm, "CHAT_ACK", message.packetId))
        vm.receive(ack(b, vm, "CHAT_READ", message.packetId))
        vm.receive(ack(b, vm, "MSG_READ", JSONObject().put("targetId", message.packetId).toString()))
        vm.receive(ack(b, vm, "DTN_CUSTODY_ACK", message.packetId))
        assertFalse(own(vm, thread).isDelivered)
        assertFalse(own(vm, thread).deliveryStatus in listOf("RECEIVED", "READ", "RELAYED"))

        val done = JSONObject().put("tid", offer.transferId)
        vm.receive(ack(b, vm, "FILE_ACK", done.toString()))
        vm.receive(ack(b, vm, "FILE_ACK", done.put("p", "0123").toString()))
        assertFalse("anyone who hears the chunks knows the transfer ID", own(vm, thread).isDelivered)

        vm.receive(ack(b, vm, "FILE_ACK", done.put("p", FileCrypto.ackProof(offer.key, offer.transferId)).toString()))
        assertTrue(own(vm, thread).isDelivered)
        // Only a receipt that proves its sender shows a message as read.
        val read = ack(b, vm, "CHAT_READ", own(vm, thread).id)
        val secret = TacticalE2eeManager.computeEcdhSharedSecret(b.keys.privateKeyBase64, vm.prefs.ecPublicKey)
        val mac = javax.crypto.Mac.getInstance("HmacSHA256")
            .apply { init(javax.crypto.spec.SecretKeySpec(secret, "HmacSHA256")) }
        val text = "PM_RCPT_V1|CHAT_READ|${read.payload}|${PeerKeyPolicy.idHex(b.id)}|${vm.hashSent(read.payload)}"
        val proof = mac.doFinal(text.toByteArray()).copyOf(16).joinToString("") { "%02x".format(it) }
        vm.receive(read.copy(packetId = read.packetId + "_p$proof"))
        assertEquals("READ", own(vm, thread).deliveryStatus)
    }

    /** What the user's second try puts on the air. */
    private fun sendAgain(vm: MeshViewModel, thread: String): List<WireMeshPacket> {
        wire.clear()
        vm.retrySendChatPacket(own(vm, thread))
        settle({ chunksOnWire().size >= chunkCount(content) })
        return wire.toList()
    }

    @Test
    fun aSecondTryReachesAPhoneThatHasTheFirstOfferAndAddsNoSecondEntry() {
        var vm = tapped()
        val (b, thread) = knownContact(vm)
        val first = sendFile(vm, thread)
        val firstOffer = first.first { it.type == "E2EE_DM" }
        val firstText = opens(vm, b, firstOffer)!!
        vm.receive(ack(b, vm, "CHAT_ACK", firstOffer.packetId))
        val second = sendAgain(vm, thread)
        val secondOffer = second.first { it.type == "E2EE_DM" }
        val secondText = opens(vm, b, secondOffer)!!
        assertNotEquals("a new message, or it is taken for a repeat", firstOffer.packetId, secondOffer.packetId)
        assertEquals(1, vm.persistentChatManager.getPacketsForThread(thread).size)

        vm = recipientOf(vm, b)
        vm.receive(dm(vm, b, firstText, id = firstOffer.packetId))
        vm.receive(first.first { it.type == "FILE_CHUNK" }.from(b, vm))
        vm.receive(dm(vm, b, secondText, id = secondOffer.packetId))
        wire.clear()
        second.filter { it.type == "FILE_CHUNK" }.forEach { vm.receive(it.from(b, vm)) }

        val entry = files(vm).single().second
        assertEquals(firstOffer.packetId, entry.id)
        assertArrayEquals(content, bytesOf(vm, entry))
        val offer = FileCrypto.readOffer(secondText)!!
        assertEquals(
            FileCrypto.ackProof(offer.key, offer.transferId),
            JSONObject(wire.single { it.type == "FILE_ACK" }.payload).getString("p")
        )
    }

    @Test
    fun aSecondTryForAFileThatIsCompleteIsOnlyConfirmed() {
        var vm = tapped()
        val (b, thread) = knownContact(vm)
        val first = sendFile(vm, thread)
        val firstOffer = first.first { it.type == "E2EE_DM" }
        val firstText = opens(vm, b, firstOffer)!!
        val secondOffer = sendAgain(vm, thread).first { it.type == "E2EE_DM" }
        val secondText = opens(vm, b, secondOffer)!!

        vm = recipientOf(vm, b)
        vm.receive(dm(vm, b, firstText, id = firstOffer.packetId))
        first.filter { it.type == "FILE_CHUNK" }.forEach { vm.receive(it.from(b, vm)) }
        wire.clear()
        vm.receive(dm(vm, b, secondText, id = secondOffer.packetId))

        assertEquals(1, files(vm).size)
        assertEquals(1, wire.count { it.type == "FILE_ACK" })
    }

    @Test
    fun aPhoneThatCannotOpenASecondTryGetsTheFileAgain() {
        val vm = tapped()
        val (b, thread) = knownContact(vm)
        sendFile(vm, thread)
        val secondOffer = sendAgain(vm, thread).first { it.type == "E2EE_DM" }

        wire.clear()
        vm.receive(packet(b, "KEY_RESYNC", secondOffer.packetId, dst = vm.uiState.value.localNodeId))
        settle({ chunksOnWire().size >= chunkCount(content) })

        assertEquals(chunkCount(content), chunksOnWire().size)
    }

    @Test
    fun chunksThatArriveBeforeTheirOfferAreNotLost() {
        var vm = tapped()
        val (b, thread) = knownContact(vm)
        val sent = capture(vm, b, thread)
        vm = recipientOf(vm, b)

        sent.chunks.forEach { vm.receive(it.from(b, vm)) }
        vm.receive(dm(vm, b, sent.offerText))

        assertArrayEquals(content, bytesOf(vm, files(vm).single().second))
    }

    @Test
    fun aVoiceNoteInChunksIsNotDroppedBecauseAnotherSenderUsedItsId() {
        val vm = tapped()
        val (a, _) = knownContact(vm)
        val b = phone()
        vm.receive(announce(b))
        val note = voiceNote(3100)

        vm.receive(packet(a, "CHAT", "hello", id = "N1"))
        plantPlain(vm, b, "N1", "ALL", "channel_primary", note.toByteArray(), "audio/pulsemesh-voicenote")

        assertEquals(listOf("hello", note).sorted(), vm.contents("channel_primary").sorted())
    }

    @Test
    fun aCapturedOfferSentAsAVoiceNoteIsNotStored() {
        var vm = tapped()
        val (b, thread) = knownContact(vm)
        val sent = capture(vm, b, thread)
        vm = recipientOf(vm, b)
        val original = dm(vm, b, sent.offerText, id = "PKT#ORIG")

        chunkedVoiceNote(vm, browser(b.id), "PKT#ORIG", original.payload, vm.uiState.value.localNodeId)

        assertEquals(emptyList<String>(), vm.contents(chatWith(vm, b)))
    }

    @Test
    fun aVoiceNoteNeverTakesAwayTheFileOfAnotherEntry() {
        val vm = tapped()
        val (b, thread) = knownContact(vm)
        val me = vm.uiState.value.localNodeId
        val message = dm(vm, b, voiceNote(3000), id = "PKT#VOICE9")
        val same = message.payload.toByteArray()

        plantPlain(vm, b, "keep", me, thread, same, "application/octet-stream", same.size)
        chunkedVoiceNote(vm, b, "PKT#VOICE9", message.payload, me)

        val kept = vm.persistentChatManager.getPacketsForThread(thread).single { it.attachmentName == "keep.txt" }
        assertArrayEquals(same, bytesOf(vm, kept))
        assertEquals(2, vm.persistentChatManager.getPacketsForThread(thread).size)
    }

    @Test
    fun onlyAFewChunksWaitForTheirOfferAndNotForLong() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sender = ChunkedFileTransferManager(app)
        fun transfer(tid: String, count: Int) = sender.startOutboundTransfer(
            tid, "dm_0xB2", "0xB2", "x", "text/plain", ByteArray(count * 512) { 1 }, chunkSize = 512
        )
        fun completeAfterHolding(packets: List<WireMeshPacket>, waitMs: Long): Boolean {
            val receiver = ChunkedFileTransferManager(app)
            var now = 0L
            receiver.clock = { now }
            packets.drop(1).forEach { receiver.handleIncomingChunk(it.payload, "s", mayHold = true) }
            now = waitMs
            val state = receiver.handleIncomingOffer(packets.first().payload, "dm_0xB2", "s")?.state
            return state == FileTransferState.COMPLETED
        }
        val few = transfer("few", ChunkedFileTransferManager.MAX_HELD_PER_SENDER)

        assertTrue(completeAfterHolding(few, 1_000L))
        assertFalse(completeAfterHolding(few, ChunkedFileTransferManager.HELD_MS + 1))
        assertFalse(completeAfterHolding(transfer("many", ChunkedFileTransferManager.MAX_HELD_PER_SENDER + 1), 1_000L))
    }

    @Test
    fun anOfferThatNamesAnEarlierFileCannotPutAnotherFileInItsPlace() {
        var vm = tapped()
        val (b, thread) = knownContact(vm)
        val sent = capture(vm, b, thread)
        vm = recipientOf(vm, b)
        vm.receive(dm(vm, b, sent.offerText, id = "PKT#F1"))
        val other = FileOffer("other.bin", "text/plain", 600, 2048, FileCrypto.newKey(), FileCrypto.refOf("PKT#F1"))
        val chunks = ChunkedFileTransferManager(ApplicationProvider.getApplicationContext()).startOutboundTransfer(
            other.transferId, thread, vm.uiState.value.localNodeId, other.name, other.mime, ByteArray(600) { 9 },
            chunkSize = 2048, key = other.key
        )

        vm.receive(dm(vm, b, FileCrypto.offerText("hi", other), id = "PKT#F1~r0001"))
        chunks.forEach { vm.receive(it.from(b, vm)) }

        assertEquals("", files(vm).single().second.attachmentPath)
        sent.chunks.forEach { vm.receive(it.from(b, vm)) }
        assertArrayEquals(content, bytesOf(vm, files(vm).single().second))
    }

    @Test
    fun whatUnfinishedFilesHoldInMemoryIsBoundedAndStrangersGoFirst() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sender = ChunkedFileTransferManager(app)
        val receiver = ChunkedFileTransferManager(app)
        receiver.maxBufferedBytes = 4 * 512L
        fun transfer(tid: String) = sender.startOutboundTransfer(
            tid, "dm_0xB2", "0xB2", "x", "text/plain", ByteArray(4 * 512) { 1 }, chunkSize = 512
        )
        fun feed(packet: WireMeshPacket, from: String) = receiver.handleIncomingChunk(packet.payload, from)?.state
        val known = transfer("known")
        val strangers = transfer("strangers")
        receiver.handleIncomingOffer(known[0].payload, "dm_0xB2", "friend", isKnown = true)
        receiver.handleIncomingOffer(strangers[0].payload, "dm_0xC3", "stranger")

        feed(known[1], "friend")
        feed(known[2], "friend")
        // More than there is room for: the stranger's own file goes, not the contact's.
        strangers.drop(1).forEach { feed(it, "stranger") }
        feed(known[3], "friend")

        assertEquals(FileTransferState.COMPLETED, feed(known[4], "friend"))
        assertEquals(FileTransferState.FAILED, receiver.transfers.value["strangers"]?.state)
    }

    @Test
    fun aPlainOfferWithoutARealHashIsNotTaken() {
        val vm = tapped()
        val (b, thread) = knownContact(vm)
        val me = vm.uiState.value.localNodeId
        val spoof = browser(b.id)

        listOf(" ", "\n", "", "zz", "0".repeat(64)).forEachIndexed { i, hash ->
            val offer = JSONObject().put("tid", "w$i").put("name", "invoice.pdf").put("mime", "application/pdf")
                .put("size", 4).put("chunks", 1).put("chunkSize", 1024).put("sha256", hash)
            val body = JSONObject().put("tid", "w$i").put("idx", 0).put("total", 1)
                .put("data", Base64.encodeToString("evil".toByteArray(), Base64.NO_WRAP))
            vm.receive(
                packet(spoof, "FILE_OFFER", offer.toString(), dst = me, pk = "", id = "foff_w$i"),
                packet(spoof, "FILE_CHUNK", body.toString(), dst = me, pk = "", id = "fchk_w${i}_0")
            )
        }

        assertEquals(emptyList<Pair<String, MeshPacket>>(), files(vm))
        assertFalse(countsAsMessage(vm, thread))
    }

    @Test
    fun aPlainFileWithAnyEndToItsBadgeSaysNotEncrypted() {
        fun file(badge: String) = MeshPacket(
            id = "f", sourceId = "0x2", destId = "0x1", sourceCallsign = "A", type = PacketType.TEXT,
            content = "[[PM_FILE]]:a.txt (2B)", hops = 0, rawHexBadge = badge, isIncoming = true,
            attachmentPath = "p", attachmentName = "a.txt", attachmentSizeBytes = 2L
        )
        // What a phone can have stored with an older version, which took the hash as the sender wrote it.
        for (badge in listOf("[f | 0x2 | FILE  ]", "[f | 0x2 | FILE \n]", "[f | 0x2 | NOT ENCRYPTED | FILE -]")) {
            assertEquals(badge, "Not encrypted", fileNotice(file(badge), "en"))
            assertFalse(badge, file(badge).showsChatIsWithSomeone("0x2"))
        }
        assertEquals("Not encrypted", fileNotice(file("[f | something else]"), "en"))
    }

    /** A recipient that has the offer of [b]'s file and the first of its chunks. */
    private fun runningTransfer(wrote: Boolean): Triple<MeshViewModel, Phone, List<WireMeshPacket>> {
        var vm = tapped()
        val (b, thread) = knownContact(vm)
        val sent = capture(vm, b, thread)
        vm = if (wrote) recipientWhoWroteTo(vm, b) else recipientOf(vm, b)
        vm.receive(dm(vm, b, sent.offerText))
        val chunks = sent.chunks.map { it.from(b, vm) }
        vm.receive(chunks[0])
        return Triple(vm, b, chunks)
    }

    private fun smallOffer() = FileOffer("x.bin", "application/octet-stream", 4096, 2048, FileCrypto.newKey())

    private fun firstChunkOf(offer: FileOffer) = JSONObject().put("tid", offer.transferId).put("idx", 0).put("total", 2)
        .put(
            "data", Base64.encodeToString(
                FileCrypto.seal(offer.key, offer.transferId, 0, 2, ByteArray(2048)), Base64.NO_WRAP
            )
        ).toString()

    private fun assertContactsFileCompletes(vm: MeshViewModel, chunks: List<WireMeshPacket>) {
        chunks.drop(1).forEach { vm.receive(it) }
        assertArrayEquals(content, bytesOf(vm, files(vm).single { it.second.attachmentName == name }.second))
    }

    /** Four made-up senders, four files each, and one chunk of every file, so that they look further along. */
    private fun strangersSendFiles(vm: MeshViewModel, chunksToo: Boolean = true) {
        repeat(4) {
            val stranger = phone()
            vm.receive(announce(stranger))
            repeat(4) {
                val offer = smallOffer()
                vm.receive(dm(vm, stranger, FileCrypto.offerText("hi", offer)))
                if (chunksToo) vm.receive(
                    packet(
                        stranger, "FILE_CHUNK", firstChunkOf(offer), dst = vm.uiState.value.localNodeId, pk = "",
                        id = "fchk_${offer.transferId}_0"
                    )
                )
            }
        }
    }

    @Test
    fun strangersCannotPushOutTheRunningFileOfAContactWhoGotNoAnswerYet() {
        val (vm, _, chunks) = runningTransfer(wrote = false)

        strangersSendFiles(vm)

        assertContactsFileCompletes(vm, chunks)
    }

    @Test
    fun aStrangersGroupCannotPushOutTheRunningFileOfAContact() {
        val (vm, _, chunks) = runningTransfer(wrote = true)
        val stranger = phone()
        vm.receive(announce(stranger))
        val me = vm.uiState.value.localNodeId
        val key = TacticalE2eeManager.generateGroupAesKeyBase64()
        val wrapped = TacticalE2eeManager.wrapGroupKeyForMember(key, stranger.keys.privateKeyBase64, vm.prefs.ecPublicKey)!!
        val members = "${stranger.id},$me"
        vm.receive(
            packet(stranger, "GROUP_INVITE", TacticalE2eeManager.encryptWithGroupKey("join", key)!!, dst = "gs").copy(
                groupId = "gs", groupName = "Free", memberIdsCsv = members,
                encryptedKeysJson = JSONObject().put(vm.normalizeId(me), wrapped).toString()
            )
        )
        assertNull("a stranger's invitation waits", vm.prefs.getGroupAesKey("gs"))
        // Also a group the user accepted is not known before they write in it.
        vm.acceptGroupRequest(vm.uiState.value.groupRequests.single())
        assertEquals("this phone joined the group", key, vm.prefs.getGroupAesKey("gs"))

        repeat(16) { i ->
            val source = browser("0x22223333444455${10 + i / 4}")
            val offer = smallOffer()
            val text = TacticalE2eeManager.encryptWithGroupKey(FileCrypto.offerText("hi", offer), key)!!
            vm.receive(packet(source, "GROUP_CHAT", text, dst = "gs", pk = "").copy(groupId = "gs", memberIdsCsv = members))
            vm.receive(
                packet(source, "FILE_CHUNK", firstChunkOf(offer), dst = "gs", pk = "", id = "fchk_${offer.transferId}_0")
            )
        }

        assertContactsFileCompletes(vm, chunks)
    }

    @Test
    fun aGroupTheUserHasWrittenInCountsAsKnown() {
        var vm = tapped()
        val b = phone()
        val key = TacticalE2eeManager.generateGroupAesKeyBase64()
        group(vm, "g1", key, b)
        val packets = sendFile(vm, "group_g1")
        val text = TacticalE2eeManager.decryptWithGroupKey(packets.first { it.type == "GROUP_CHAT" }.payload, key)!!

        vm = recipientOf(vm, b)
        group(vm, "g1", key, b)
        vm.oldMessage("group_g1", "hello")
        vm.receive(packet(b, "GROUP_CHAT", TacticalE2eeManager.encryptWithGroupKey(text, key)!!, dst = "g1"))
        // Nothing of the file has arrived yet, and strangers who are trusted less cannot use that.
        strangersSendFiles(vm)
        packets.filter { it.type == "FILE_CHUNK" }.forEach { vm.receive(it.from(b, vm).copy(dstNodeId = "g1")) }

        assertArrayEquals(content, bytesOf(vm, files(vm).single { it.second.attachmentName == name }.second))
    }

    @Test
    fun offersWithoutChunksBlockNobody() {
        var vm = tapped()
        val (b, thread) = knownContact(vm)
        val sent = capture(vm, b, thread)
        vm = recipientOf(vm, b)

        strangersSendFiles(vm, chunksToo = false)
        vm.receive(dm(vm, b, sent.offerText))
        sent.chunks.forEach { vm.receive(it.from(b, vm)) }

        assertArrayEquals(content, bytesOf(vm, files(vm).single { it.second.attachmentName == name }.second))
    }

    @Test
    fun onlyAStalledTransferMakesRoomForAnEqualOne() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sender = ChunkedFileTransferManager(app)
        val receiver = ChunkedFileTransferManager(app)
        var now = 1_000_000L
        receiver.clock = { now }
        fun open(tid: String, from: String): List<WireMeshPacket> {
            val packets = sender.startOutboundTransfer(
                tid, "dm_0xB2", "0xB2", "x", "text/plain", ByteArray(1024) { 1 }, chunkSize = 512
            )
            receiver.handleIncomingOffer(packets[0].payload, "dm_0xB2", from)
            return packets
        }
        fun isOpen(tid: String) = receiver.transfers.value[tid]?.state == FileTransferState.ACTIVE
        fun start(tid: String, from: String) {
            receiver.handleIncomingChunk(open(tid, from)[1].payload, from)
        }

        // One sender has four that receive chunks: a fifth is refused, and none of the four goes.
        (1..4).forEach { start("s0-$it", "s0") }
        open("s0-5", "s0")
        assertFalse(isOpen("s0-5"))
        assertTrue((1..4).all { isOpen("s0-$it") })

        // The same for all of them together.
        (1..3).forEach { s -> (1..4).forEach { start("s$s-$it", "s$s") } }
        open("s4-1", "s4")
        assertFalse(isOpen("s4-1"))
        assertEquals(16, receiver.transfers.value.values.count { it.state == FileTransferState.ACTIVE })

        // When no chunk has come for a while, the next one gets in.
        now += ChunkedFileTransferManager.STALL_MS + 1
        open("s4-2", "s4")
        assertTrue(isOpen("s4-2"))
        assertEquals(16, receiver.transfers.value.values.count { it.state == FileTransferState.ACTIVE })
    }

    @Test
    fun aTransferThatIsTrustedMoreTakesTheMemoryOfOneThatIsTrustedLess() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sender = ChunkedFileTransferManager(app)
        val receiver = ChunkedFileTransferManager(app)
        receiver.maxBufferedBytes = 4 * 512L
        fun transfer(tid: String) = sender.startOutboundTransfer(
            tid, "dm_0xB2", "0xB2", "x", "text/plain", ByteArray(4 * 512) { 1 }, chunkSize = 512
        )
        fun feed(packet: WireMeshPacket, from: String) = receiver.handleIncomingChunk(packet.payload, from)?.state
        val strangers = transfer("strangers")
        val known = transfer("known")
        receiver.handleIncomingOffer(strangers[0].payload, "dm_0xC3", "stranger")
        receiver.handleIncomingOffer(known[0].payload, "dm_0xB2", "friend", isKnown = true)

        strangers.subList(1, 4).forEach { feed(it, "stranger") }
        known.subList(1, 4).forEach { feed(it, "friend") }

        assertEquals(FileTransferState.COMPLETED, feed(known[4], "friend"))
        assertEquals(FileTransferState.FAILED, receiver.transfers.value["strangers"]?.state)
    }

    @Test
    fun nobodyCanUseUpTheDeliveryConfirmationBeforeItComes() {
        val vm = tapped()
        val (b, thread) = knownContact(vm)
        val offer = offerOf(vm, b, sendFile(vm, thread).first { it.type == "E2EE_DM" })
        val tid = offer.transferId
        val me = vm.uiState.value.localNodeId
        // Anyone who hears a chunk knows the transfer ID.
        vm.receive(
            packet(
                browser("0x9999000011112222"), "FILE_ACK", JSONObject().put("tid", tid).toString(), dst = me, pk = "",
                id = "fack_$tid"
            )
        )

        // What the recipient really sends.
        val proof = FileCrypto.ackProof(offer.key, tid)
        val answer = JSONObject().put("tid", tid).put("p", proof).toString()
        vm.receive(packet(b, "FILE_ACK", answer, dst = me, pk = "", id = "fack_$tid"))

        assertTrue(own(vm, thread).isDelivered)
    }

    @Test
    fun theConfirmationHasAnIdThatOnlyTheRecipientCanMake() {
        var vm = tapped()
        val (b, thread) = knownContact(vm)
        val sent = capture(vm, b, thread)
        val offer = FileCrypto.readOffer(sent.offerText)!!
        vm = recipientOf(vm, b)

        vm.receive(dm(vm, b, sent.offerText))
        sent.chunks.forEach { vm.receive(it.from(b, vm)) }

        val ack = wire.single { it.type == "FILE_ACK" }
        assertEquals(ackId(offer.transferId, FileCrypto.ackProof(offer.key, offer.transferId)), ack.packetId)
    }

    private fun ackId(tid: String, proof: String) = "fack_${tid}_${proof.take(8)}"
}
