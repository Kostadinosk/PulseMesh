// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import android.app.Application
import android.content.Intent
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.kostadinosk.pulsemesh.crypto.DoubleRatchetEngine
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.model.MeshGroup
import com.kostadinosk.pulsemesh.service.CompactMeshProtocol
import com.kostadinosk.pulsemesh.service.SendProbe
import com.kostadinosk.pulsemesh.model.MeshPacket
import com.kostadinosk.pulsemesh.model.PacketType
import com.kostadinosk.pulsemesh.service.FileCrypto
import com.kostadinosk.pulsemesh.service.FileOffer
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import com.kostadinosk.pulsemesh.ui.components.SaveDocument
import com.kostadinosk.pulsemesh.ui.components.canSaveFile
import com.kostadinosk.pulsemesh.ui.components.readForSending
import com.kostadinosk.pulsemesh.ui.components.suggestedFileName
import com.kostadinosk.pulsemesh.ui.components.writeAttachment
import com.kostadinosk.pulsemesh.ui.screens.MessageBubble
import com.kostadinosk.pulsemesh.viewmodel.MeshViewModel
import com.kostadinosk.pulsemesh.viewmodel.controllers.ChunkedFileTransferManager
import com.kostadinosk.pulsemesh.viewmodel.controllers.FileTransferState
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.Collections
import java.util.Random
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Files arrive under the flood limit, can be saved, and the sender is told when one would not arrive. */
@RunWith(RobolectricTestRunner::class)
class FileDeliveryTest : PeerIdentityTestBase() {

    @get:Rule
    val compose = createComposeRule()

    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val wire = Collections.synchronizedList(mutableListOf<WireMeshPacket>())

    private fun tapped(): MeshViewModel = newViewModel().also { vm ->
        vm.packetTapForTest = { wire += it }
        vm.fileLink.pause = {}
    }

    private fun anotherPhone(vm: MeshViewModel): MeshViewModel {
        vm.packetTapForTest = null
        vm.persistentChatManager.wipeAllHistoryForDuress()
        app.getSharedPreferences("pulsemesh_production_v11", 0).edit().clear().commit()
        DoubleRatchetEngine.clearAllSessions()
        wire.clear()
        return tapped()
    }

    private fun settle(ms: Long = 30_000, done: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!done() && System.currentTimeMillis() < end) {
            idle()
            Thread.sleep(10)
        }
        idle()
    }

    private fun knownContact(vm: MeshViewModel, over: String = "BLE GATT"): Pair<Phone, String> {
        val b = phone()
        vm.receive(announce(b).copy(sourceTransport = over))
        return b to "dm_" + vm.prefs.peerIds.uiIdOf(b.id)
    }

    private fun bytes(count: Int) = ByteArray(count).also { Random(1).nextBytes(it) }

    private fun chunks() = wire.toList().filter { it.type == "FILE_CHUNK" }

    private fun entries(vm: MeshViewModel, thread: String) = vm.persistentChatManager.getPacketsForThread(thread)
        .filter { it.content.startsWith("[[PM_FILE]]:") }

    @Test
    fun aFileOf2MiBArrivesWholeUnderTheRealFloodLimit() {
        var vm = tapped()
        val (b, thread) = knownContact(vm)
        vm.toggleInternetEnabled(false)
        val content = bytes(2 * 1024 * 1024)
        wire.clear()

        vm.sendFileAttachment(thread, "big.bin", "application/octet-stream", content)
        settle { chunks().size >= 1024 }

        val sent = chunks()
        assertEquals(1024, sent.size)
        val offerText = opens(vm, b, wire.first { it.type == "E2EE_DM" })!!
        vm = anotherPhone(vm)
        vm.receive(announce(b))
        var now = 10_000_000L
        vm.fileLink.floodClock = { now }
        vm.receive(dm(vm, b, offerText))
        // As they come over Bluetooth: one each 75 ms, about 133 in the 10 seconds that allow 20 other packets.
        for (chunk in sent) {
            now += ChunkedFileTransferManager.BLUETOOTH_PAUSE_MS
            vm.receive(chunk.copy(srcNodeId = b.id, dstNodeId = vm.uiState.value.localNodeId, senderPubKey = ""))
            // The same chunk over a second radio counts for nothing.
            vm.receive(chunk.copy(srcNodeId = b.id, dstNodeId = vm.uiState.value.localNodeId, senderPubKey = ""))
        }
        val chat = "dm_" + vm.prefs.peerIds.uiIdOf(b.id)
        settle { entries(vm, chat).any { it.attachmentPath.isNotBlank() } }

        val entry = entries(vm, chat).single()
        val saved = ByteArrayOutputStream()
        assertTrue(writeAttachment(app, entry.attachmentPath) { saved })
        assertArrayEquals(content, saved.toByteArray())
    }

    @Test
    fun otherPacketsKeepTheFloodLimit() {
        val vm = tapped()
        val b = phone()
        vm.receive(announce(b))
        val now = 20_000_000L
        vm.fileLink.floodClock = { now }

        repeat(40) { vm.receive(packet(b, "CHAT", "n$it", pk = "")) }

        val got = vm.persistentChatManager.getPacketsForThread("channel_primary").count { it.content.startsWith("n") }
        assertTrue("$got", got in 1..20)
    }

    @Test
    fun aFileTooLargeForBluetoothIsRefusedBeforeAnythingIsSent() {
        for ((language, start) in listOf("en" to "File not sent", "el" to "Το αρχείο δεν στάλθηκε")) {
            val vm = tapped()
            val (_, thread) = knownContact(vm)
            vm.toggleInternetEnabled(false)
            vm.setAppLanguage(language)
            wire.clear()

            for (target in listOf(thread, "channel_primary")) {
                vm.sendFileAttachment(target, "big.bin", "application/octet-stream", ByteArray(2 * 1024 * 1024 + 1))
                idle()
                assertTrue(entries(vm, target).isEmpty())
                assertTrue(vm.uiState.value.dmSecurityErrorBanner.startsWith(start))
                assertTrue(vm.uiState.value.dmSecurityErrorBanner.contains("2 MB"))
            }
            assertTrue(wire.none { it.type.startsWith("FILE_") || it.type == "E2EE_DM" || it.type == "CHAT" })
        }
    }

    @Test
    fun aFileForSomeoneReachedOnlyOverTheInternetIsRefused() {
        val vm = tapped()
        val (_, thread) = knownContact(vm, over = "HYBRID CELL")
        vm.toggleInternetEnabled(true)
        wire.clear()

        vm.sendFileAttachment(thread, "a.txt", "text/plain", "hello".toByteArray())
        idle()

        assertTrue(entries(vm, thread).isEmpty())
        assertTrue(wire.none { it.type.startsWith("FILE_") || it.type == "E2EE_DM" })
        assertTrue(vm.uiState.value.dmSecurityErrorBanner, vm.uiState.value.dmSecurityErrorBanner.contains("nearby"))
    }

    @Test
    fun aFileForSomeoneHeardOverBluetoothGoesAlsoWithInternetOn() {
        val vm = tapped()
        val (_, thread) = knownContact(vm)
        vm.toggleInternetEnabled(true)
        wire.clear()

        vm.sendFileAttachment(thread, "a.txt", "text/plain", "hello".toByteArray())
        settle(3_000) { chunks().isNotEmpty() }

        assertEquals(1, chunks().size)
    }

    // --- The recipient's own radios -------------------------------------------------------------

    private val probed = Collections.synchronizedList(mutableListOf<SendProbe.Sent>())

    @After
    fun stopProbing() {
        SendProbe.listener = null
    }

    private fun radioChunks(link: SendProbe.Link) = probed.toList()
        .count { it.link == link && it.text.contains("\"FILE_CHUNK\"") }

    private fun probe() {
        probed.clear()
        SendProbe.listener = { probed += it }
    }

    @Test
    fun aWifiLinkToSomeoneElseDoesNotCarryAFileForAnInternetOnlyContact() {
        val vm = tapped()
        vm.fileLink.hasWifiLink = { true }
        knownContact(vm, over = "HOTSPOT WIFI")
        val (_, far) = knownContact(vm, over = "HYBRID CELL")
        vm.toggleInternetEnabled(true)
        wire.clear()

        vm.sendFileAttachment(far, "a.txt", "text/plain", "hello".toByteArray())
        idle()

        assertTrue(entries(vm, far).isEmpty())
        assertTrue(vm.uiState.value.dmSecurityErrorBanner.contains("nearby"))
    }

    @Test
    fun aBluetoothContactGetsTheBluetoothLimitAndRadioAlsoWhenWifiLinksSomeoneElse() {
        val vm = tapped()
        vm.fileLink.hasWifiLink = { true }
        knownContact(vm, over = "HOTSPOT WIFI")
        val (_, thread) = knownContact(vm)
        vm.toggleInternetEnabled(false)
        wire.clear()

        vm.sendFileAttachment(thread, "big.bin", "application/octet-stream", ByteArray(3 * 1024 * 1024))
        idle()
        assertTrue(entries(vm, thread).isEmpty())
        assertTrue(vm.uiState.value.dmSecurityErrorBanner.contains("2 MB"))

        probe()
        vm.sendFileAttachment(thread, "a.bin", "application/octet-stream", bytes(5_000))
        settle(5_000) { radioChunks(SendProbe.Link.BLUETOOTH) >= 3 }

        assertEquals("2 KB chunks", 3, chunks().size)
        assertEquals(3, radioChunks(SendProbe.Link.BLUETOOTH))
        assertEquals(0, radioChunks(SendProbe.Link.WIFI))
    }

    @Test
    fun aWifiContactGetsLargeChunksAndTheLargerLimit() {
        val vm = tapped()
        vm.fileLink.hasWifiLink = { true }
        val (_, thread) = knownContact(vm, over = "HOTSPOT WIFI")
        vm.toggleInternetEnabled(true)
        wire.clear()
        probe()

        vm.sendFileAttachment(thread, "big.bin", "application/octet-stream", bytes(3 * 1024 * 1024))
        settle { chunks().size >= 96 }

        assertEquals(96, chunks().size)
        assertEquals(0, radioChunks(SendProbe.Link.BLUETOOTH))
    }

    /** An authenticated L2CAP channel to the phone [peer]. */
    private fun l2capChannelTo(vm: MeshViewModel, peer: String) {
        @Suppress("DEPRECATION")
        val socket = android.bluetooth.BluetoothAdapter.getDefaultAdapter()
            .getRemoteDevice("AA:BB:CC:DD:EE:FF")
            .createRfcommSocketToServiceRecord(java.util.UUID.randomUUID())
        socket.connect()
        // The shadow's pipe is small, so it is drained as it fills.
        val written = org.robolectric.Shadows.shadowOf(socket).outputStreamSink
        kotlin.concurrent.thread(isDaemon = true) {
            val buffer = ByteArray(512)
            runCatching { while (written.read(buffer) >= 0) Unit }
        }
        val transport = vm.offGridBleEngine.l2capTransport
        val state = Class.forName(transport.javaClass.name + "\$ChannelState").declaredConstructors
            .first { it.parameterCount == 4 }.apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val channels = transport.javaClass.getDeclaredField("activeChannels").apply { isAccessible = true }
            .get(transport) as MutableMap<String, Any>
        channels["AA:BB"] = state.newInstance(socket, true, peer, 0)
    }

    /** The types of what was written to GATT for a file sent to a contact, with an L2CAP channel to [channelTo]. */
    private fun gattTypesWithAChannel(channelTo: (Phone) -> String): List<String> {
        val vm = tapped()
        val (b, thread) = knownContact(vm)
        vm.toggleInternetEnabled(false)
        l2capChannelTo(vm, channelTo(b))
        val gatt = Collections.synchronizedList(mutableListOf<String>())
        vm.offGridBleEngine.gattLineTapForTest = { gatt += it }
        fun types() = gatt.toList().mapNotNull { CompactMeshProtocol.decodeLineAuto(it, "BLE GATT")?.type }

        vm.sendFileAttachment(thread, "a.bin", "application/octet-stream", bytes(5_000))
        settle(8_000) { vm.offGridBleEngine.pendingFileFrames() == 0 && chunks().size == 3 && types().count { it == "FILE_CHUNK" } >= 3 }
        return types()
    }

    @Test
    fun anL2capChannelToAThirdPhoneDoesNotKeepAFileOffGatt() {
        val types = gattTypesWithAChannel { "0x1111222233334444" }

        assertEquals("$types", 3, types.count { it == "FILE_CHUNK" })
        assertTrue("the offer too: $types", "E2EE_DM" in types)
    }

    @Test
    fun aRecipientOnAnL2capChannelIsNotSentTheFileAgainOverGatt() {
        val types = gattTypesWithAChannel { it.id }

        assertEquals("$types", 0, types.count { it == "FILE_CHUNK" })
    }

    // --- A lost offer ---------------------------------------------------------------------------

    @Test
    fun aFileWhoseFirstOfferWasLostArrivesWithTheRetryAndTheSenderIsNotRateLimited() {
        var vm = tapped()
        val (b, thread) = knownContact(vm)
        vm.toggleInternetEnabled(false)
        val content = bytes(200_000)
        wire.clear()
        vm.sendFileAttachment(thread, "a.bin", "application/octet-stream", content)
        settle { chunks().size >= 98 }
        val sent = chunks()
        val offerText = opens(vm, b, wire.first { it.type == "E2EE_DM" })!!
        vm = anotherPhone(vm)
        vm.receive(announce(b))
        var now = 30_000_000L
        vm.fileLink.floodClock = { now }

        // The offer is lost: the chunks come first, then another message, then the offer again.
        for (chunk in sent) {
            now += ChunkedFileTransferManager.BLUETOOTH_PAUSE_MS
            vm.receive(chunk.copy(srcNodeId = b.id, dstNodeId = vm.uiState.value.localNodeId, senderPubKey = ""))
        }
        vm.receive(packet(b, "CHAT", "still heard", pk = ""))
        assertTrue(vm.persistentChatManager.getPacketsForThread("channel_primary").any { it.content == "still heard" })
        vm.receive(dm(vm, b, offerText))

        val chat = "dm_" + vm.prefs.peerIds.uiIdOf(b.id)
        settle(5_000) { entries(vm, chat).any { it.attachmentPath.isNotBlank() } }
        assertArrayEquals(content, vm.chunkedFileTransferManager.readEncryptedAttachment(entries(vm, chat).single().attachmentPath))
    }

    // --- Waiting, groups, photos ----------------------------------------------------------------

    @Test
    fun aWaitingFileRefusedWhenTheKeyArrivesGoesWhenTheContactIsNearby() {
        val vm = tapped()
        val b = phone()
        val thread = "dm_${b.id}"
        vm.sendFileAttachment(thread, "a.txt", "text/plain", "hello".toByteArray())
        idle()
        wire.clear()
        vm.toggleInternetEnabled(true)

        vm.receive(announce(b).copy(sourceTransport = "HYBRID CELL"))
        assertTrue(wire.none { it.type.startsWith("FILE_") || it.type == "E2EE_DM" })

        vm.receive(packet(b, "HEARTBEAT", "here").copy(sourceTransport = "BLE GATT"))
        settle(5_000) { chunks().isNotEmpty() }

        assertEquals(1, chunks().size)
        assertEquals(1, wire.count { it.type == "E2EE_DM" })
    }

    @Test
    fun aGroupFileIsDeliveredOnlyWhenEveryMemberHasIt() {
        val vm = tapped()
        val b = phone()
        val c = phone()
        val key = TacticalE2eeManager.generateGroupAesKeyBase64()
        val me = vm.uiState.value.localNodeId
        vm.prefs.saveGroupAesKey("g1", key)
        vm.prefs.saveMeshGroups(listOf(MeshGroup("g1", "Team", listOf(b.id, c.id, me), groupKeyBase64 = key)))
        vm.toggleInternetEnabled(false)
        wire.clear()
        vm.sendFileAttachment("group_g1", "a.txt", "text/plain", "hello".toByteArray())
        settle(3_000) { chunks().isNotEmpty() }
        val text = TacticalE2eeManager.decryptWithGroupKey(wire.first { it.type == "GROUP_CHAT" }.payload, key)!!
        val offer = FileCrypto.readOffer(text)!!
        val proof = FileCrypto.ackProof(offer.key, offer.transferId)
        val ack = JSONObject().put("tid", offer.transferId).put("p", proof).toString()
        fun confirm(p: Phone) = vm.receive(packet(p, "FILE_ACK", ack, dst = me, pk = "", id = "fack_${offer.transferId}"))

        confirm(b)
        confirm(b)
        assertFalse(entries(vm, "group_g1").single().isDelivered)
        confirm(c)

        assertTrue(entries(vm, "group_g1").single().isDelivered)
    }

    @Test
    fun aPhotoOverTheLimitIsRefusedAndOneRefusedAfterShrinkingLeavesNothingStored() {
        val vm = tapped()
        val (_, thread) = knownContact(vm)
        vm.toggleInternetEnabled(false)
        fun stored() = java.io.File(app.filesDir, "media_blobs").list()?.size ?: 0
        val before = stored()

        vm.sendFileAttachment(thread, "p.jpg", "image/jpeg", ByteArray(32 * 1024 * 1024 + 1))
        idle()

        assertTrue(vm.uiState.value.dmSecurityErrorBanner.startsWith("File not sent"))
        assertTrue(entries(vm, thread).isEmpty())
        assertEquals(before, stored())
    }

    @Test
    fun aFileThatCannotBeDecryptedDoesNotTouchTheChosenPlace() {
        var opened = false

        assertFalse(writeAttachment(app, "media_blobs/missing.enc") { opened = true; ByteArrayOutputStream() })

        assertFalse(opened)
    }

    // --- Saving ---------------------------------------------------------------------------------

    private fun entry(incoming: Boolean = true, path: String = "media_blobs/x.enc", unsent: Boolean = false) = MeshPacket(
        id = "f1", sourceId = "0x2", destId = "0x1", sourceCallsign = "A", type = PacketType.TEXT,
        content = "[[PM_FILE]]:a.txt (2B)", hops = 0, rawHexBadge = "[f1 | 0x2->0x1 | E2EE FILE 0123456789abcdef]",
        isIncoming = incoming, attachmentPath = path, attachmentName = "a.txt", attachmentSizeBytes = 2L, isUnsent = unsent
    )

    @Test
    fun aReceivedCompleteFileHasASaveButton() {
        assertTrue(canSaveFile(entry()))
        assertFalse(canSaveFile(entry(incoming = false)))
        assertFalse(canSaveFile(entry(path = "")))
        assertFalse(canSaveFile(entry(unsent = true)))
        var saves = 0
        compose.setContent { MessageBubble(packet = entry(), onSaveFile = { saves++ }) }

        compose.onNodeWithTag("bubble_save_file_f1").assertIsDisplayed().performClick()

        assertEquals(1, saves)
    }

    @Test
    fun theSendersNameIsOnlyASuggestionToThePicker() {
        assertEquals("passwd", suggestedFileName("../../etc/passwd"))
        assertEquals("gpj.exe", suggestedFileName("\u202Egpj.exe"))
        assertEquals("file", suggestedFileName("..\u0000"))
        assertTrue(suggestedFileName("x".repeat(500) + ".pdf").let { it.length <= 100 && it.endsWith(".pdf") })

        val intent = SaveDocument().createIntent(app, "/sdcard/a.pdf" to "not a type")

        assertEquals(Intent.ACTION_CREATE_DOCUMENT, intent.action)
        assertEquals("a.pdf", intent.getStringExtra(Intent.EXTRA_TITLE))
        assertEquals("application/octet-stream", intent.type)
        assertNull(SaveDocument().parseResult(0, null))
    }

    @Test
    fun aHugePickedFileIsReadOnlyAsFarAsNeededToRefuseIt() {
        val endless = object : java.io.InputStream() {
            override fun read() = 0
            override fun read(b: ByteArray) = b.size
        }

        assertEquals(64 * 1024, readForSending(endless, limit = 1_000L).size)
        assertArrayEquals(bytes(10), readForSending(bytes(10).inputStream()))
    }

    // --- What is taken --------------------------------------------------------------------------

    private var now = 1_000_000L
    private val receiver by lazy { ChunkedFileTransferManager(app).also { it.clock = { now } } }

    private fun plainPackets(tid: String, size: Int = 1024) = ChunkedFileTransferManager(app).startOutboundTransfer(
        tid, "dm_0xB2", "0xB2", "x", "text/plain", ByteArray(size) { 1 }, chunkSize = 512
    )

    private fun state(tid: String) = receiver.transfers.value[tid]?.state

    private fun offer(size: Long) = FileOffer("x.bin", "application/octet-stream", size, 32_768, FileCrypto.newKey())

    private fun chunk(o: FileOffer) = JSONObject().put("tid", o.transferId).put("idx", 0).put("total", o.chunks).put(
        "data", android.util.Base64.encodeToString(
            FileCrypto.seal(o.key, o.transferId, 0, o.chunks, ByteArray(o.chunkSize)), android.util.Base64.NO_WRAP
        )
    ).toString()

    @Test
    fun aForgedIdWithOneChunkAMinuteDoesNotKeepTheContactsPlainFilesOut() {
        val forged = (1..4).map { plainPackets("forged$it") }
        forged.forEach {
            receiver.handleIncomingOffer(it[0].payload, "dm_0xB2", "contact")
            receiver.handleIncomingChunk(it[1].payload, "contact")
        }
        now += 50_000L
        val real = plainPackets("real")

        receiver.handleIncomingOffer(real[0].payload, "dm_0xB2", "contact")
        real.drop(1).forEach { receiver.handleIncomingChunk(it.payload, "contact") }

        assertEquals(FileTransferState.COMPLETED, state("real"))
    }

    @Test
    fun whatOtherIdsOnlyDeclareBlocksNobody() {
        for (from in listOf("made-up-1", "made-up-2")) {
            val o = offer(ChunkedFileTransferManager.MAX_WIFI_BYTES)
            receiver.openEncryptedTransfer(o, "dm_0x1", from, "e-$from", false)
            receiver.handleIncomingChunk(chunk(o), from)
        }
        val o = offer(ChunkedFileTransferManager.MAX_WIFI_BYTES)

        receiver.openEncryptedTransfer(o, "dm_0x2", "third", "e-third", false)

        assertEquals(FileTransferState.ACTIVE, state(o.transferId))
        val huge = offer(ChunkedFileTransferManager.MAX_WIFI_BYTES + 1)
        receiver.openEncryptedTransfer(huge, "dm_0x3", "fourth", "e-huge", false)
        assertNull("a file over the limit is not taken", state(huge.transferId))
        assertTrue(receiver.maxBufferedBytes <= Runtime.getRuntime().maxMemory() / 4)
    }

    @Test
    fun aFileThatIsOfferedAgainAtOnceReplacesTheOlderTry() {
        // Four tries fill the sender's places, each with a chunk.
        val tries = (1..5).map { offer(65_536L) }

        tries.forEach {
            receiver.openEncryptedTransfer(it, "dm_0x1", "contact", "entry", true)
            receiver.handleIncomingChunk(chunk(it), "contact")
        }

        assertEquals(FileTransferState.ACTIVE, state(tries.last().transferId))
        assertEquals(1, receiver.transfers.value.size)
    }

    @Test
    fun theListOfTransfersIsShortAndNamesAreCut() {
        repeat(60) { i ->
            val packets = plainPackets("t$i", 512)
            receiver.handleIncomingOffer(packets[0].payload, "dm_0xB2", "s$i")
            receiver.handleIncomingChunk(packets[1].payload, "s$i")
        }
        assertTrue("${receiver.transfers.value.size}", receiver.transfers.value.size <= 16)
        val long = JSONObject(plainPackets("long")[0].payload).put("name", "n".repeat(5_000) + ".pdf")

        val taken = receiver.handleIncomingOffer(long.toString(), "dm_0xB2", "s")!!

        assertTrue(taken.fileName.length <= 120 && taken.fileName.endsWith(".pdf"))
    }

    @Test
    fun aLargeFileIsNotEncryptedOnTheCallingThread() {
        val vm = tapped()
        val (_, thread) = knownContact(vm)
        vm.toggleInternetEnabled(false)
        val content = bytes(1024 * 1024)

        vm.sendFileAttachment(thread, "big.bin", "application/octet-stream", content)

        assertTrue("nothing yet", entries(vm, thread).isEmpty())
        settle { entries(vm, thread).isNotEmpty() }
        val sha = MessageDigest.getInstance("SHA-256")
        val saved = vm.chunkedFileTransferManager.readEncryptedAttachment(entries(vm, thread).single().attachmentPath)!!
        assertArrayEquals(sha.digest(content), sha.digest(saved))
    }
}
