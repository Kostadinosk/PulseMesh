// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.kostadinosk.pulsemesh.crypto.KeystoreMasterKeyManager
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord
import com.kostadinosk.pulsemesh.data.db.DatabaseFactory
import com.kostadinosk.pulsemesh.model.MeshGroup
import com.kostadinosk.pulsemesh.model.MeshPacket
import com.kostadinosk.pulsemesh.model.PacketType
import com.kostadinosk.pulsemesh.service.PeerKeyPolicy
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import com.kostadinosk.pulsemesh.util.QrPairingAction
import com.kostadinosk.pulsemesh.util.QrPairingRouter
import com.kostadinosk.pulsemesh.viewmodel.MessageChange
import com.kostadinosk.pulsemesh.viewmodel.MeshViewModel
import com.kostadinosk.pulsemesh.viewmodel.controllers.ChunkedFileTransferManager
import com.kostadinosk.pulsemesh.viewmodel.badgeNotes
import com.kostadinosk.pulsemesh.viewmodel.reactToMessage
import com.kostadinosk.pulsemesh.viewmodel.isHandedTo
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.CountDownLatch
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** A receipt means that the message was opened, and a group message waits for everyone who should have it. */
@RunWith(RobolectricTestRunner::class)
class OpenedReceiptTest : PeerIdentityTestBase() {

    private val wire = Collections.synchronizedList(mutableListOf<WireMeshPacket>())
    private var seq = 5000

    // --- Helpers --------------------------------------------------------------------------------

    private fun tapped(): MeshViewModel = newViewModel().also { vm -> vm.packetTapForTest = { wire += it } }

    private fun settle(ms: Long = 1_200) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            idle()
            Thread.sleep(20)
        }
        idle()
    }

    private fun myId(vm: MeshViewModel) = vm.uiState.value.localNodeId

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

    private fun hexId(p: Phone) = PeerKeyPolicy.idHex(p.id)

    private fun chatWith(vm: MeshViewModel, p: Phone) = "dm_" + vm.prefs.peerIds.uiIdOf(p.id)

    /** A contact the user has written to. */
    private fun contact(vm: MeshViewModel, p: Phone = phone()): Phone {
        vm.receive(announce(p))
        vm.write(chatWith(vm, p), "hello")
        return p
    }

    private fun group(vm: MeshViewModel, vararg members: Phone): String {
        val id = vm.createMeshGroup("Team", members.map { it.id }).groupId
        idle()
        return id
    }

    private fun keyOf(vm: MeshViewModel, gid: String) = vm.prefs.getGroupAesKey(gid)!!

    private fun entry(vm: MeshViewModel, thread: String, id: String): MeshPacket =
        vm.persistentChatManager.getPacketsForThread(thread).single { it.id == id }

    /** The user writes to the group. Returns the ID of the message. */
    private fun say(vm: MeshViewModel, gid: String, text: String): String {
        vm.sendMessageInThread("group_$gid", text)
        idle()
        return vm.persistentChatManager.getPacketsForThread("group_$gid").single { !it.isIncoming && it.content == text }.id
    }

    private fun queued(vm: MeshViewModel, id: String) = vm.getPendingDtnPacketsSnapshot().filter { it.packetId == id }

    private fun invites(vm: MeshViewModel, gid: String) =
        vm.getPendingDtnPacketsSnapshot().filter { it.type == "GROUP_INVITE" && it.groupId == gid }

    private fun mac(secret: ByteArray, text: String): String {
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(secret, "HmacSHA256")) }
        return hex(mac.doFinal(text.toByteArray()).copyOf(16))
    }

    private fun ack(vm: MeshViewModel, from: Phone, acked: String, proof: String?): WireMeshPacket =
        packet(from, "CHAT_ACK", acked, dst = myId(vm), pk = "", id = "r_${++seq}")
            .let { if (proof == null) it else it.copy(packetId = it.packetId + "_p$proof") }

    private fun sha(text: String) = hex(MessageDigest.getInstance("SHA-256").digest(text.toByteArray()))

    /** The queued copy of what this phone sent under [id]. */
    private fun sentCopy(vm: MeshViewModel, id: String) = vm.getPendingDtnPacketsSnapshot().firstOrNull { it.packetId == id }

    private fun pairwise(vm: MeshViewModel, from: Phone) =
        TacticalE2eeManager.computeEcdhSharedSecret(from.keys.privateKeyBase64, vm.prefs.ecPublicKey)

    /**
     * A member's receipt, as 2.5.0 sends it: with a proof of the group's [key] and, if [personal], one that only this
     * member can make. With no [key] it is one without proof.
     */
    private fun groupAck(
        vm: MeshViewModel, from: Phone, acked: String, key: String?, personal: Boolean = true
    ): WireMeshPacket {
        if (key == null) return ack(vm, from, acked, null)
        val sent = sentCopy(vm, acked)
        val text = "CHAT_ACK|${sent?.groupId}|$acked|${hexId(from)}|${sha(sent?.payload.orEmpty())}"
        val own = if (personal) "_m" + mac(pairwise(vm, from), "PM_RCPT_M1|$text") else ""
        val plain = ack(vm, from, acked, null)
        return plain.copy(packetId = plain.packetId + own + "_p" + mac(Base64.decode(key, Base64.DEFAULT), "PM_RCPT_G1|$text"))
    }

    private fun confirm(vm: MeshViewModel, from: Phone, acked: String, gid: String) {
        vm.receive(groupAck(vm, from, acked, keyOf(vm, gid)))
    }

    /** The proof that [b] opened [payload] under [id], in a direct chat. Either end makes the same one. */
    private fun dmProof(vm: MeshViewModel, b: Phone, id: String, payload: String, type: String = "CHAT_ACK", acker: String = myId(vm)) =
        mac(pairwise(vm, b), "PM_RCPT_V1|$type|$id|${PeerKeyPolicy.idHex(acker)}|${sha(payload)}")

    private fun receipts(id: String, type: String = "CHAT_ACK") = wire.toList().filter { it.type == type && it.payload == id }

    /** What is handed to [to] when it comes near. */
    private fun flushedTo(vm: MeshViewModel, to: Phone): List<WireMeshPacket> {
        vm.dtnFlushedPeers.clear()
        wire.clear()
        vm.flushPendingDtnPacketsToPeer(to.id)
        settle(3_000)
        return wire.toList().filter { it.type != "DTN_BLOOM_SYNC" }
    }

    /** What this phone answers when [from] asks for what it does not carry. */
    private fun syncReply(vm: MeshViewModel, from: Phone): List<WireMeshPacket> {
        wire.clear()
        vm.receive(packet(from, "DTN_BLOOM_SYNC", "", dst = myId(vm), id = "bloom_${++seq}"))
        settle(2_500)
        return wire.toList()
    }

    private fun provenAcks(id: String) =
        wire.toList().filter { it.type == "CHAT_ACK" && it.payload == id && "_p" in it.packetId }

    private fun chat(vm: MeshViewModel, from: Phone, gid: String, text: String, id: String) =
        packet(from, "GROUP_CHAT", TacticalE2eeManager.encryptWithGroupKey(text, keyOf(vm, gid))!!, dst = gid, id = id)
            .copy(groupId = gid, groupName = "Team")

    // --- A receipt means the message was opened -------------------------------------------------

    @Test
    fun garbageUnderARealDirectMessageIdHidesNothingAndProvesNothing() {
        val junks = listOf("junk", "PMDR3:junk:junk:junk", "ENC:00:00:00:00")
        for ((n, junk) in junks.withIndex()) {
            val vm = tapped()
            val b = contact(vm)
            val id = "m$n"
            wire.clear()

            vm.receive(packet(b, "E2EE_DM", junk, dst = myId(vm), id = id))
            vm.receive(packet(b, "CHAT", junk, dst = myId(vm), id = id))

            assertTrue("$junk is confirmed: $wire", wire.none { it.type == "CHAT_ACK" })

            vm.receive(dm(vm, b, "the real one $n", id = id))

            assertEquals("the real one $n", entry(vm, chatWith(vm, b), id).content)
            assertEquals(junk, 1, provenAcks(id).size)
        }
    }

    @Test
    fun aPublicPacketWithTheIdOfAPrivateMessageProvesNothing() {
        val vm = tapped()
        val b = contact(vm)
        wire.clear()

        vm.receive(packet(b, "CHAT", "to all", id = "m1"))

        assertEquals(emptyList<WireMeshPacket>(), provenAcks("m1"))

        vm.receive(dm(vm, b, "private", id = "m1"))

        assertEquals("private", entry(vm, chatWith(vm, b), "m1").content)
        assertEquals(1, provenAcks("m1").size)
    }

    @Test
    fun garbageUnderARealGroupMessageIdHidesNothingAndProvesNothing() {
        val vm = tapped()
        val a = contact(vm)
        val gid = group(vm, a)
        wire.clear()

        vm.receive(packet(a, "GROUP_CHAT", "junk", dst = gid, id = "g1m").copy(groupId = gid))

        assertTrue(wire.none { it.type == "CHAT_ACK" })

        vm.receive(chat(vm, a, gid, "the real one", "g1m"))

        assertEquals("the real one", entry(vm, "group_$gid", "g1m").content)
        assertEquals(1, provenAcks("g1m").size)
    }

    @Test
    fun aCopyThatArrivesAgainIsConfirmedAgain() {
        val vm = tapped()
        val b = contact(vm)
        val sent = dm(vm, b, "once", id = "m1")
        vm.receive(sent)
        wire.clear()

        vm.receive(sent)

        assertEquals(1, provenAcks("m1").size)
        assertEquals(1, vm.contents(chatWith(vm, b)).count { it == "once" })
    }

    @Test
    fun aChangeSentBeforeItsMessageIsNotSpentOnGarbage() {
        val vm = tapped()
        val b = contact(vm)
        vm.receive(packet(b, "E2EE_DM", "junk", dst = myId(vm), id = "m1"))
        val change = JSONObject().put("op", "edit").put("id", "m1").put("at", System.currentTimeMillis() + 5).put("text", "edited")
        vm.receive(dm(vm, b, "[[PM_CHANGE_V1]]:$change", id = "chg_1").copy(type = "MSG_CHANGE"))

        vm.receive(dm(vm, b, "original", id = "m1"))

        assertEquals("edited", entry(vm, chatWith(vm, b), "m1").content)
    }

    private fun edit(vm: MeshViewModel, b: Phone, target: String, text: String): WireMeshPacket {
        val change = JSONObject().put("op", "edit").put("id", target).put("at", System.currentTimeMillis() + 5).put("text", text)
        return dm(vm, b, "[[PM_CHANGE_V1]]:$change", id = "chg_${++seq}").copy(type = "MSG_CHANGE")
    }

    @Test
    fun aMessageSentAgainAfterItsSenderEditedItEndsAsOneEntryInEitherOrder() {
        for (editFirst in listOf(false, true)) {
            var vm = tapped()
            val b = contact(vm)
            vm.receive(dm(vm, b, "see you at five", id = "m1"))
            vm = tapped()
            val again = dm(vm, b, "see you at six", id = "m1").copy(timestamp = System.currentTimeMillis() + 1_000)
            val change = edit(vm, b, "m1", "see you at six")

            if (editFirst) vm.receive(change, again) else vm.receive(again, change)
            vm = tapped()

            val thread = chatWith(vm, b)
            assertEquals("edit first: $editFirst", listOf("see you at six"), vm.incomingIn(thread))
            assertTrue(entry(vm, thread, "m1").editedAtMs > 0L)
        }
    }

    // --- A genuine ciphertext under another ID or time --------------------------------------------

    @Test
    fun aCiphertextUnderAnotherIdProvesOnlyItselfAndHidesNothing() {
        val vm = tapped()
        val b = contact(vm)
        val first = dm(vm, b, "first", id = "m1")
        val second = dm(vm, b, "second", id = "m2")
        wire.clear()

        vm.receive(second.copy(packetId = "m1", timestamp = first.timestamp + 60_000))

        val proof = dmProof(vm, b, "m1", second.payload)
        assertTrue(receipts("m1").toString(), receipts("m1").all { it.packetId.endsWith("_p$proof") })

        vm.receive(first)

        assertTrue(vm.incomingIn(chatWith(vm, b)).toString(), "first" in vm.incomingIn(chatWith(vm, b)))
    }

    @Test
    fun anOlderCopyWithALaterTimeReplacesNoText() {
        val vm = tapped()
        val b = contact(vm)
        val original = dm(vm, b, "original", id = "m1")
        vm.receive(dm(vm, b, "newer", id = "m1"))

        vm.receive(original.copy(timestamp = System.currentTimeMillis() + 60_000))

        assertEquals("newer", entry(vm, chatWith(vm, b), "m1").content)
        assertEquals("original", entry(vm, chatWith(vm, b), "m1~1").content)
    }

    @Test
    fun theAuthorAcceptsOnlyAProofOfWhatItSent() {
        var vm = tapped()
        val b = contact(vm)
        val thread = chatWith(vm, b)
        vm.write(thread, "are you there")
        val id = vm.persistentChatManager.getPacketsForThread(thread).single { it.content == "are you there" }.id
        val sent = sentCopy(vm, id)!!.payload

        vm.receive(ack(vm, b, id, dmProof(vm, b, id, "another ciphertext", acker = b.id)))

        assertFalse(entry(vm, thread, id).isDelivered)

        vm.receive(ack(vm, b, id, dmProof(vm, b, id, sent, acker = b.id)))

        assertTrue(entry(vm, thread, id).isDelivered)
        assertEquals(emptyList<WireMeshPacket>(), queued(vm, id))

        // Read after a restart, when the queued copy is gone.
        vm = tapped()
        val read = ack(vm, b, id, dmProof(vm, b, id, sent, "CHAT_READ", b.id)).copy(type = "CHAT_READ")
        vm.receive(read.copy(packetId = "read_1" + read.packetId.substring(read.packetId.indexOf("_p"))))

        assertEquals("READ", entry(vm, thread, id).deliveryStatus)
    }

    @Test
    fun whatArrivesAgainAfterARestartIsConfirmedForWhatArrived() {
        var vm = tapped()
        val b = contact(vm)
        val first = dm(vm, b, "once", id = "m1")
        val resent = dm(vm, b, "once", id = "m1")
        vm.receive(first, resent)
        vm = tapped()
        for (copy in listOf(first, resent)) {
            wire.clear()

            vm.receive(copy)
            settle(900)

            val proof = dmProof(vm, b, "m1", copy.payload)
            assertTrue(receipts("m1").toString(), receipts("m1").any { it.packetId.endsWith("_p$proof") })
        }
        assertEquals(1, vm.contents(chatWith(vm, b)).count { it == "once" })
    }

    @Test
    fun aReadReceiptAfterARestartProvesWhatWasRead() {
        var vm = tapped()
        val b = contact(vm)
        val sent = dm(vm, b, "read me later", id = "m1")
        vm.receive(sent)
        vm = tapped()
        wire.clear()

        vm.sendReadReceiptsForDmThread(chatWith(vm, b))
        settle()

        val proof = dmProof(vm, b, "m1", sent.payload, "CHAT_READ")
        assertTrue(receipts("m1", "CHAT_READ").toString(), receipts("m1", "CHAT_READ").any { it.packetId.endsWith("_p$proof") })
    }

    // --- Public channels prove nothing --------------------------------------------------------------

    private fun noProof(id: String) =
        assertTrue(receipts(id).toString(), receipts(id).none { "_p" in it.packetId })

    @Test
    fun publicCopiesThatDifferInAnotherFieldProveNothing() {
        for (pk in listOf<String?>(null, "")) {
            val vm = tapped()
            val b = contact(vm)
            wire.clear()
            val public = packet(b, "CHAT", "to all", id = "m1").let { if (pk == null) it else it.copy(senderPubKey = pk) }

            vm.receive(public)
            vm.receive(public.copy(encryptedKeysJson = "x"))
            vm.receive(public.copy(groupId = "x"))

            noProof("m1")
        }
    }

    @Test
    fun aPublicPacketAgainAfterARestartProvesNothing() {
        var vm = tapped()
        val b = contact(vm)
        val public = packet(b, "CHAT", "to all", id = "m1")
        vm.receive(public)
        vm = tapped()
        wire.clear()

        vm.receive(public)

        noProof("m1")
    }

    @Test
    fun aPublicPlaceholderTextProvesNothing() {
        val vm = tapped()
        val b = contact(vm)
        wire.clear()

        vm.receive(packet(b, "CHAT", "to all", id = "m1"))
        vm.receive(packet(b, "CHAT", "[Key Exchange Pending / Decryption Failed]", id = "m1"))

        noProof("m1")
    }

    // --- Stored by 2.4.9 -----------------------------------------------------------------------------

    private fun storedBy249(vm: MeshViewModel, b: Phone, sent: WireMeshPacket, text: String) {
        vm.persistentChatManager.savePacket(
            chatWith(vm, b),
            MeshPacket(
                id = sent.packetId, sourceId = b.id, destId = myId(vm), sourceCallsign = "Alpha", type = PacketType.TEXT,
                content = text, hops = 0, rawHexBadge = "[${sent.packetId} | ${b.id}->${myId(vm)} | Hop 1]",
                isIncoming = true, timestamp = sent.timestamp
            )
        )
    }

    @Test
    fun aMessageStoredBy249IsConfirmedAgainWithProofOnlyIfItOpensNow() {
        val vm = tapped()
        val b = contact(vm)
        val opens = dm(vm, b, "old", id = "m1")
        val other = dm(vm, b, "older", id = "m2")
        // A packet that this phone cannot open any more.
        val spent = other.copy(payload = other.payload.dropLast(6) + "AAAAAA")
        storedBy249(vm, b, opens, "old")
        storedBy249(vm, b, spent, "older")
        wire.clear()

        vm.receive(opens, spent)

        assertEquals(1, receipts("m1").count { it.packetId.endsWith("_p" + dmProof(vm, b, "m1", opens.payload)) })
        assertEquals(receipts("m2").toString(), 1, receipts("m2").size)
        noProof("m2")
    }

    // --- A group message waits for everyone -----------------------------------------------------

    @Test
    fun aMemberWhoIsAwayGetsTheMessageAfterAnotherConfirmed() {
        val vm = tapped()
        val a = contact(vm)
        val b = contact(vm)
        val gid = group(vm, a, b)
        val id = say(vm, gid, "bring water")

        confirm(vm, a, id, gid)

        assertTrue(entry(vm, "group_$gid", id).isDelivered)
        assertTrue(flushedTo(vm, b).any { it.packetId == id })
        assertTrue(syncReply(vm, b).any { it.packetId == id })
        assertFalse(flushedTo(vm, a).any { it.packetId == id })
        assertFalse(syncReply(vm, a).any { it.packetId == id })

        confirm(vm, b, id, gid)

        assertEquals(emptyList<WireMeshPacket>(), queued(vm, id))
    }

    @Test
    fun whoConfirmedSurvivesARestart() {
        var vm = tapped()
        val a = contact(vm)
        val b = contact(vm)
        val gid = group(vm, a, b)
        val id = say(vm, gid, "bring water")
        confirm(vm, a, id, gid)
        vm = tapped()

        assertFalse(flushedTo(vm, a).any { it.packetId == id })
        assertTrue(flushedTo(vm, b).any { it.packetId == id })
        confirm(vm, b, id, gid)
        assertEquals(emptyList<WireMeshPacket>(), queued(vm, id))
    }

    @Test
    fun onlyAProvenReceiptOfAMemberCounts() {
        val vm = tapped()
        val a = contact(vm)
        val b = contact(vm)
        val gid = group(vm, a, b)
        val id = say(vm, gid, "bring water")

        confirm(vm, a, id, gid)
        vm.receive(groupAck(vm, b, id, newKeyText(), personal = false))
        vm.receive(groupAck(vm, phone(), id, keyOf(vm, gid)))

        assertTrue(flushedTo(vm, b).any { it.packetId == id })
    }

    private fun newKeyText() = TacticalE2eeManager.generateGroupAesKeyBase64()

    @Test
    fun aReceiptWithoutProofKeepsTheCopyForAnHourOnly() {
        val vm = tapped()
        val a = contact(vm)
        val b = phone()
        val gid = group(vm, a)
        vm.receive(announce(b))
        vm.write(chatWith(vm, b), "hi")
        vm.addGroupMember(gid, b.id)
        idle()
        val id = say(vm, gid, "bring water")
        confirm(vm, a, id, gid)

        vm.receive(groupAck(vm, b, id, null))

        assertTrue("it stays", queued(vm, id).isNotEmpty())
        val later = vm.dtnCourierEngine.getActiveBundles(System.currentTimeMillis() + 61 * 60_000L)
        assertFalse("for a short time", later.any { it.packetId == id })
    }

    @Test
    fun aMemberWhoProvesReceiptsIsNotBelievedWithoutOne() {
        val vm = tapped()
        val a = contact(vm)
        val b = contact(vm)
        val gid = group(vm, a, b)
        val dmId = vm.persistentChatManager.getPacketsForThread(chatWith(vm, b)).single { it.content == "hello" }.id
        vm.receive(ack(vm, b, dmId, dmProof(vm, b, dmId, sentCopy(vm, dmId)!!.payload, acker = b.id)))
        val id = say(vm, gid, "bring water")
        confirm(vm, a, id, gid)

        vm.receive(groupAck(vm, b, id, null))

        val later = vm.dtnCourierEngine.getActiveBundles(System.currentTimeMillis() + 61 * 60_000L)
        assertTrue(later.any { it.packetId == id })
    }

    @Test
    fun aRemovedMemberIsNotSentItAndTheOthersGetItUnderTheNewKey() {
        val vm = tapped()
        val a = contact(vm)
        val b = contact(vm)
        val gid = group(vm, a, b)
        val id = say(vm, gid, "bring water")
        val old = keyOf(vm, gid)

        vm.removeGroupMember(gid, b.id)
        idle()

        val copy = queued(vm, id).single()
        assertEquals("bring water", TacticalE2eeManager.decryptWithGroupKey(copy.payload, keyOf(vm, gid)))
        assertNotEquals("bring water", TacticalE2eeManager.decryptWithGroupKey(copy.payload, old))
        assertFalse(flushedTo(vm, b).any { it.packetId == id || it.type == "GROUP_INVITE" })
        assertFalse(syncReply(vm, b).any { it.packetId == id })
        assertTrue(flushedTo(vm, a).any { it.packetId == id })
        confirm(vm, a, id, gid)
        assertEquals(emptyList<WireMeshPacket>(), queued(vm, id))
    }

    @Test
    fun aMemberAddedLaterIsNotSentIt() {
        val vm = tapped()
        val a = contact(vm)
        val d = contact(vm)
        val gid = group(vm, a)
        val id = say(vm, gid, "bring water")

        vm.addGroupMember(gid, d.id)
        idle()

        assertFalse(flushedTo(vm, d).any { it.packetId == id })
        assertFalse(syncReply(vm, d).any { it.packetId == id })
        confirm(vm, a, id, gid)
        assertEquals(emptyList<WireMeshPacket>(), queued(vm, id))
    }

    @Test
    fun aKeyChangeSendsAWaitingMessageOnceMore() {
        val vm = tapped()
        val a = contact(vm)
        val b = contact(vm)
        val c = contact(vm)
        val gid = group(vm, a, b, c)
        val id = say(vm, gid, "bring water")
        confirm(vm, a, id, gid)
        settle(7_000)
        wire.clear()

        vm.removeGroupMember(gid, c.id)
        settle()

        assertEquals(1, queued(vm, id).size)
        assertEquals(wire.filter { it.type == "GROUP_CHAT" }.toString(), 1, wire.count { it.packetId == id })
    }

    @Test
    fun aMessageIsNeverHandedOverUnderADeadKey() {
        val vm = tapped()
        val a = contact(vm)
        val b = contact(vm)
        val gid = group(vm, a, b)
        val id = say(vm, gid, "bring water")
        val old = keyOf(vm, gid)

        // Somebody left and nobody has made the next key yet.
        vm.replaceGroupMemberForTest(b, phone())

        assertNull(vm.prefs.getGroupAesKey(gid))
        val handed = flushedTo(vm, a)
        assertFalse(handed.any { it.packetId == id && TacticalE2eeManager.decryptWithGroupKey(it.payload, old) == "bring water" })
        assertFalse(handed.any { it.type == "GROUP_INVITE" })
        assertTrue("it waits", queued(vm, id).isNotEmpty())
    }

    private fun MeshViewModel.replaceGroupMemberForTest(from: Phone, to: Phone) {
        receive(replaced(from, to))
        idle()
    }

    @Test
    fun aMemberWhoWasAwayGetsTheNewestStateOnly() {
        val vm = tapped()
        val a = contact(vm)
        val b = contact(vm)
        val gid = group(vm, a, b)
        vm.rotateGroupKeyById(gid)
        idle()
        vm.rotateGroupKeyById(gid)
        idle()

        assertEquals(1, invites(vm, gid).size)
        assertEquals(1, flushedTo(vm, b).count { it.type == "GROUP_INVITE" })
    }

    @Test
    fun anInvitationWaitsForEveryMember() {
        val vm = tapped()
        val a = contact(vm)
        val b = contact(vm)
        val gid = group(vm, a, b)
        val id = invites(vm, gid).single().packetId

        vm.receive(groupAck(vm, a, id, null))
        confirm(vm, a, id, gid)

        assertTrue(flushedTo(vm, b).any { it.packetId == id })
        assertFalse(flushedTo(vm, a).any { it.packetId == id })
        confirm(vm, b, id, gid)
        assertEquals(emptyList<WireMeshPacket>(), queued(vm, id))
    }

    @Test
    fun deletingTheGroupDropsWhatWaitsForIt() {
        val vm = tapped()
        val a = contact(vm)
        val gid = group(vm, a)
        say(vm, gid, "bring water")

        vm.leaveAndDeleteGroup(gid)
        idle()

        assertEquals(emptyList<WireMeshPacket>(), vm.getPendingDtnPacketsSnapshot().filter { it.groupId == gid })
    }

    @Test
    fun aMemberAddedLaterIsNotSentAMessageAfterAnotherWasRemoved() {
        val vm = tapped()
        val a = contact(vm)
        val d = contact(vm)
        val gid = group(vm, a)
        val id = say(vm, gid, "only for a")
        vm.addGroupMember(gid, d.id)
        idle()
        settle(7_000)
        wire.clear()

        vm.removeGroupMember(gid, a.id)
        settle(2_000)

        assertEquals(wire.toList().toString(), 0, wire.count { it.packetId == id })
        assertFalse(flushedTo(vm, d).any { it.packetId == id })
    }

    @Test
    fun aMessageThatWaitedForAKeyIsForThoseWhoWereInWhenItWasWritten() {
        var vm = tapped()
        val a = contact(vm)
        val d = contact(vm)
        vm.prefs.saveMeshGroups(listOf(MeshGroup("g1", "Team", listOf(a.short, myId(vm)), groupKeyBase64 = "")))
        vm = tapped()
        vm.sendMessageInThread("group_g1", "written without a key")
        idle()
        val id = vm.persistentChatManager.getPacketsForThread("group_g1").single { !it.isIncoming }.id
        assertEquals(emptyList<WireMeshPacket>(), queued(vm, id))

        vm.addGroupMember("g1", d.id)
        idle()

        assertTrue("it went out", queued(vm, id).isNotEmpty())
        assertTrue(flushedTo(vm, a).any { it.packetId == id })
        assertFalse(flushedTo(vm, d).any { it.packetId == id })
    }

    @Test
    fun confirmationsThatArriveTogetherAllCount() {
        val vm = tapped()
        val members = (1..8).map { contact(vm) }
        val gid = group(vm, *members.toTypedArray())
        var lost = 0
        repeat(5) { n ->
            val id = say(vm, gid, "round $n")
            val acks = members.map { groupAck(vm, it, id, keyOf(vm, gid)) }
            val gate = CountDownLatch(1)
            val threads = acks.map { a -> Thread { gate.await(); vm.handleIncomingPacket(a) }.also { it.start() } }
            gate.countDown()
            threads.forEach { it.join() }
            idle()
            if (queued(vm, id).isNotEmpty()) lost++
        }
        assertEquals("rounds in which a confirmation was lost", 0, lost)
    }

    // --- A member proves for itself -------------------------------------------------------------

    @Test
    fun aMemberCannotConfirmForAnother() {
        val vm = tapped()
        val a = contact(vm)
        val b = contact(vm)
        val gid = group(vm, a, b)
        val id = say(vm, gid, "bring water")
        confirm(vm, a, id, gid)
        val key = keyOf(vm, gid)
        // What A can make in B's name: the group's proof, its own pairwise proof, and the group's passed off as B's.
        vm.receive(groupAck(vm, b, id, key, personal = false))
        val sent = sentCopy(vm, id)!!
        val text = "CHAT_ACK|$gid|$id|${hexId(b)}|${sha(sent.payload)}"
        val group = Base64.decode(key, Base64.DEFAULT)
        for (own in listOf(mac(pairwise(vm, a), "PM_RCPT_M1|$text"), mac(group, "PM_RCPT_G1|$text"))) {
            val plain = ack(vm, b, id, null)
            vm.receive(plain.copy(packetId = plain.packetId + "_m${own}_p" + mac(group, "PM_RCPT_G1|$text")))
        }

        assertTrue(flushedTo(vm, b).any { it.packetId == id })

        confirm(vm, b, id, gid)

        assertEquals(emptyList<WireMeshPacket>(), queued(vm, id))
    }

    @Test
    fun aMemberWhoseKeyThisPhoneDoesNotHaveConfirmsWithTheGroupsProof() {
        var vm = tapped()
        val a = contact(vm)
        val unknown = phone()
        vm.prefs.saveMeshGroups(
            listOf(MeshGroup("g1", "Team", listOf(a.short, unknown.short, myId(vm)), groupKeyBase64 = newKeyText()))
        )
        vm = tapped()
        val id = say(vm, "g1", "bring water")
        confirm(vm, a, id, "g1")

        vm.receive(groupAck(vm, unknown, id, keyOf(vm, "g1")))

        assertEquals(emptyList<WireMeshPacket>(), queued(vm, id))
    }

    @Test
    fun aMemberAnswersWithItsOwnProofUnderTheKeyThatTheMessageBrings() {
        var vm = tapped()
        // The author is nobody this phone has written to or heard: the packet brings their key.
        val author = phone()
        val key = newKeyText()
        vm.prefs.saveMeshGroups(listOf(MeshGroup("g1", "Team", listOf(author.id, myId(vm)), groupKeyBase64 = key)))
        vm = tapped()
        wire.clear()
        val sent = chat(vm, author, "g1", "bring water", "g1m")

        vm.receive(sent)

        val text = "CHAT_ACK|g1|g1m|${PeerKeyPolicy.idHex(myId(vm))}|${sha(sent.payload)}"
        val expected = "_m${mac(pairwise(vm, author), "PM_RCPT_M1|$text")}" +
            "_p${mac(Base64.decode(key, Base64.DEFAULT), "PM_RCPT_G1|$text")}"
        assertTrue(receipts("g1m").toString(), receipts("g1m").single().packetId.endsWith(expected))
    }

    // --- Copies queued by 2.4.9, and copies that are gone ---------------------------------------

    @Test
    fun aGroupCopyQueuedBy249IsSentUnderTheNewKey() {
        var vm = tapped()
        val a = contact(vm)
        val b = contact(vm)
        val gid = group(vm, a, b)
        val id = say(vm, gid, "bring water")
        val copy = sentCopy(vm, id)!!
        vm.dtnController.onCustodyAckReceived(id)
        vm.dtnCourierEngine.enqueueBundle(copy)
        // The app is updated: 2.4.9 queued it.
        vm = tapped()

        vm.removeGroupMember(gid, b.id)
        idle()

        val handed = flushedTo(vm, a).single { it.packetId == id }
        assertEquals("bring water", TacticalE2eeManager.decryptWithGroupKey(handed.payload, keyOf(vm, gid)))
    }

    @Test
    fun aCopyThatWasJustRemovedIsNotHandedOver() {
        val vm = tapped()
        val a = contact(vm)
        val gid = group(vm, a)
        val id = say(vm, gid, "bring water")
        val copy = sentCopy(vm, id)!!

        vm.dtnController.onCustodyAckReceived(id)

        assertFalse(vm.isHandedTo(copy, a.id))
    }

    @Test
    fun aMessageThatCannotBeReadRightNowKeepsItsCopy() {
        var vm = tapped()
        val a = contact(vm)
        val gid = group(vm, a)
        val id = say(vm, gid, "bring water")
        // As when the keystore fails: the row is there and its text cannot be read.
        val dao = DatabaseFactory.getDatabase(ApplicationProvider.getApplicationContext()).messageDao()
        val row = dao.getOneInThread("group_$gid", id)!!
        val unreadable = KeystoreMasterKeyManager.wrapString(ApplicationProvider.getApplicationContext(), "x").dropLast(8) + "AAAAAAAA"
        dao.upsert(row.copy(content = unreadable))
        vm = tapped()
        assertNull(vm.persistentChatManager.getPacket("group_$gid", id))

        flushedTo(vm, a)

        assertEquals(1, queued(vm, id).size)
    }

    // --- A member proves for itself, however it is listed ----------------------------------------

    /** A group in which B is a member by the ID of their key, and also goes by the ID of their name. */
    private fun groupWithNamedMember(vm: MeshViewModel, a: Phone, b: Phone): Pair<String, String> {
        val nameId = TacticalE2eeManager.deriveNodeIdFromCallsign("nikos_p")
        vm.prefs.saveUsernameClaim(
            UsernameClaimRecord(
                username = "nikos_p", displayName = "Nikos", nodeId = nameId, publicKeyBase64 = b.pk, saltHex = "",
                claimedAt = 1L
            )
        )
        vm.write("dm_" + vm.prefs.peerIds.uiIdOf(nameId), "hello")
        val gid = vm.createMeshGroup("Team", listOf(a.id, nameId)).groupId
        idle()
        return gid to nameId
    }

    /** The group's proof in the name [srcId], as any member can make it. */
    private fun groupProofAs(vm: MeshViewModel, from: Phone, srcId: String, acked: String, gid: String): WireMeshPacket {
        val text = "PM_RCPT_G1|CHAT_ACK|$gid|$acked|${PeerKeyPolicy.idHex(srcId)}|${sha(sentCopy(vm, acked)!!.payload)}"
        val plain = packet(from, "CHAT_ACK", acked, dst = myId(vm), pk = "", srcId = srcId, id = "r_${++seq}")
        return plain.copy(packetId = plain.packetId + "_p" + mac(Base64.decode(keyOf(vm, gid), Base64.DEFAULT), text))
    }

    /** As [member] sends it under [srcId], with its own proof. */
    private fun memberAckAs(vm: MeshViewModel, member: Phone, srcId: String, acked: String, gid: String): WireMeshPacket {
        val sent = sha(sentCopy(vm, acked)!!.payload)
        val text = "PM_RCPT_M1|CHAT_ACK|$gid|$acked|${PeerKeyPolicy.idHex(srcId)}|$sent"
        val shared = groupProofAs(vm, member, srcId, acked, gid)
        val at = shared.packetId.lastIndexOf("_p")
        return shared.copy(
            packetId = shared.packetId.substring(0, at) + "_m" + mac(pairwise(vm, member), text) + shared.packetId.substring(at)
        )
    }

    @Test
    fun aGroupProofFromALinkedIdConfirmsNobodyWithAKnownKey() {
        val vm = tapped()
        val a = contact(vm)
        val b = phone()
        val (gid, nameId) = groupWithNamedMember(vm, a, b)
        val id = say(vm, gid, "bring water")
        confirm(vm, a, id, gid)

        // Made by A alone.
        vm.receive(groupProofAs(vm, a, b.id, id, gid))
        vm.receive(groupProofAs(vm, a, nameId, id, gid))

        assertEquals(1, queued(vm, id).size)

        // B, who still goes by the ID of the name.
        vm.receive(memberAckAs(vm, b, nameId, id, gid))

        assertEquals(emptyList<WireMeshPacket>(), queued(vm, id))
    }

    private fun groupOfShorts(a: Phone, b: Phone): MeshViewModel {
        var vm = tapped()
        contact(vm, a)
        vm.receive(announce(b))
        vm.prefs.saveMeshGroups(
            listOf(MeshGroup("g1", "Team", listOf(a.short, b.short, myId(vm)), groupKeyBase64 = newKeyText()))
        )
        vm = tapped()
        return vm
    }

    @Test
    fun aMemberListedByFourCharactersProvesWithTheirOwnKey() {
        val a = phone()
        val b = phone()
        val vm = groupOfShorts(a, b)
        val id = say(vm, "g1", "bring water")
        confirm(vm, a, id, "g1")

        vm.receive(groupProofAs(vm, a, b.id, id, "g1"))
        vm.receive(groupProofAs(vm, a, b.short, id, "g1"))

        assertEquals(1, queued(vm, id).size)

        vm.receive(memberAckAs(vm, b, b.id, id, "g1"))

        assertEquals(emptyList<WireMeshPacket>(), queued(vm, id))
    }

    @Test
    fun aReceiptWithoutProofUnderAnotherIdDoesNotShortenTheWaitForAProver() {
        val a = phone()
        val b = phone()
        val vm = groupOfShorts(a, b)
        vm.prefs.setProvesReceipts(b.pk)
        val id = say(vm, "g1", "bring water")
        confirm(vm, a, id, "g1")

        vm.receive(packet(a, "CHAT_ACK", id, dst = myId(vm), pk = "", srcId = b.short, id = "r_${++seq}"))

        assertEquals(emptySet<String>(), vm.dtnCourierEngine.queued(id)!!.second!!.unproven)
    }

    // --- Unsend and edit reach every copy --------------------------------------------------------

    private fun change(vm: MeshViewModel, b: Phone, target: String, op: String, at: Long, text: String = ""): WireMeshPacket {
        val o = JSONObject().put("op", op).put("id", target).put("at", at)
        if (text.isNotEmpty()) o.put("text", text)
        return dm(vm, b, "[[PM_CHANGE_V1]]:$o", id = "chg_${++seq}").copy(type = "MSG_CHANGE")
    }

    /** What the chat with [b] shows of what they wrote. */
    private fun shown(vm: MeshViewModel, b: Phone) =
        vm.persistentChatManager.getPacketsForThread(chatWith(vm, b)).filter { it.isIncoming && !it.isUnsent }
            .map { it.content }.sorted()

    @Test
    fun anUnsendReachesEveryCopyUnderTheId() {
        var vm = tapped()
        val b = contact(vm)
        val first = dm(vm, b, "first", id = "m1")
        val second = dm(vm, b, "second", id = "m2")
        vm.receive(second.copy(packetId = "m1"), first)
        vm = tapped()

        vm.receive(change(vm, b, "m1", "unsend", System.currentTimeMillis()))

        assertEquals(emptyList<String>(), shown(vm, b))
    }

    @Test
    fun anUnsendReachesTheResentTextInAnyOrder() {
        for (order in listOf("resend,edit,unsend", "resend,unsend,edit", "resend,unsend", "edit,unsend,resend", "unsend,resend")) {
            var vm = tapped()
            val b = contact(vm)
            val now = System.currentTimeMillis()
            vm.receive(dm(vm, b, "five", id = "m1"))
            for (step in order.split(",")) {
                vm.receive(
                    when (step) {
                        "resend" -> dm(vm, b, "six", id = "m1").copy(timestamp = now + 1_000)
                        "edit" -> change(vm, b, "m1", "edit", now + 500, "six")
                        else -> change(vm, b, "m1", "unsend", now + 900)
                    }
                )
                vm = tapped()
            }
            assertEquals(order, emptyList<String>(), shown(vm, b))
        }
    }

    @Test
    fun anUnsendReachesTheExtraEntryWhenTheFirstWasDeletedHere() {
        val vm = tapped()
        val b = contact(vm)
        vm.receive(dm(vm, b, "five", id = "m1"), dm(vm, b, "six", id = "m1"))
        vm.deleteMessageForMe("m1")

        vm.receive(change(vm, b, "m1", "unsend", System.currentTimeMillis()))

        assertEquals(emptyList<String>(), shown(vm, b))
    }

    @Test
    fun anUnsendReachesACopyThatWasNumberedTwice() {
        val vm = tapped()
        val b = contact(vm)
        vm.receive(dm(vm, b, "five", id = "m1"), dm(vm, b, "six", id = "m1"))
        // As when two chats with one person are merged.
        val extra = entry(vm, chatWith(vm, b), "m1~1")
        vm.persistentChatManager.savePacket(chatWith(vm, b), extra.copy(id = "m1~1~1", content = "seven"))

        vm.receive(change(vm, b, "m1", "unsend", System.currentTimeMillis()))

        assertEquals(emptyList<String>(), shown(vm, b))
    }

    @Test
    fun anOlderEditStillRemovesTheCopyWithItsText() {
        val vm = tapped()
        val b = contact(vm)
        val now = System.currentTimeMillis()
        vm.receive(dm(vm, b, "a", id = "m1"), dm(vm, b, "b", id = "m1"))

        vm.receive(change(vm, b, "m1", "edit", now + 900, "c"))
        vm.receive(change(vm, b, "m1", "edit", now + 500, "b"))

        assertEquals(listOf("c"), shown(vm, b))
    }

    @Test
    fun aMessageWhoseCiphertextWasPassedOffUnderAnotherIdIsStillShown() {
        for (unsentFirst in listOf(false, true)) {
            val vm = tapped()
            val b = contact(vm)
            val first = dm(vm, b, "first", id = "m1")
            val second = dm(vm, b, "second", id = "m2")
            vm.receive(second.copy(packetId = "m1"), first)
            if (unsentFirst) vm.receive(change(vm, b, "m1", "unsend", System.currentTimeMillis()))
            wire.clear()

            vm.receive(second)
            settle()

            val isShown = "second" in vm.persistentChatManager.getPacketsForThread(chatWith(vm, b))
                .filter { it.id == "m2" }.map { it.content }
            val isAskedFor = wire.any { it.type == "KEY_RESYNC" && it.payload == "m2" }
            assertTrue("unsent first: $unsentFirst, $wire", isShown || isAskedFor)
        }
    }

    @Test
    fun aReactionToTheExtraEntryNamesTheSendersId() {
        val vm = tapped()
        val b = contact(vm)
        vm.receive(dm(vm, b, "five", id = "m1"), dm(vm, b, "six", id = "m1"))
        wire.clear()

        vm.reactToMessage("m1~1", "+")
        settle(300)

        val sent = wire.first { it.type == "MSG_CHANGE" }
        assertEquals("m1", JSONObject(opens(vm, b, sent)!!.substringAfter(':')).getString("id"))
    }

    // --- What a sender chooses is no note ---------------------------------------------------------

    @Test
    fun aDestinationCannotPassForTheNoteOfAPacket() {
        val vm = tapped()
        val b = contact(vm)
        val real = dm(vm, b, "the real one", id = "m1")
        val dst = "x | PAY ${sha(real.payload)} " + myId(vm).takeLast(4)

        vm.receive(packet(b, "CHAT", "junk", dst = dst, id = "m1", pk = ""))
        vm.receive(real)

        assertTrue(shown(vm, b).toString(), "the real one" in shown(vm, b))
    }

    @Test
    fun whatASenderChoosesPutsNoSeparatorIntoTheBadge() {
        val vm = tapped()
        val b = contact(vm)
        val me = myId(vm)
        val forged = "x | FROM AB | E2EE FILE 0123456789abcdef]"

        vm.receive(packet(b, "CHAT", "junk", dst = "$forged ${me.takeLast(4)}", id = forged, pk = ""))
        vm.receive(packet(b, "CHAT", "report", dst = me, id = "SOS", pk = ""))

        val entries = vm.persistentChatManager.getPacketsForThread(chatWith(vm, b)).filter { it.isIncoming }
        for (e in entries) {
            assertFalse(e.rawHexBadge, "| FROM AB" in e.rawHexBadge || "| E2EE" in e.rawHexBadge)
            assertFalse(e.rawHexBadge, e.rawHexBadge.startsWith("[SOS |"))
        }
        assertEquals(2, entries.size)
    }

    @Test
    fun entriesStoredBy249HaveNoNotes() {
        val vm = tapped()
        val b = contact(vm)
        val sent = dm(vm, b, "old", id = "m1")
        storedBy249(vm, b, sent, "old")
        val old = entry(vm, chatWith(vm, b), "m1")
        val forged = old.copy(rawHexBadge = "[m1 | ${b.id}->x | FROM AB | PAY ${sha("a")} 1234 | Hop 1]")

        assertNull(badgeNotes(old))
        assertNull(badgeNotes(forged))
    }

    // --- A change that is early, under an ID that another message has -------------------------------

    /** A change of [b] in the group [to], or in the public channel if [to] is "ALL". */
    private fun signed(
        vm: MeshViewModel, b: Phone, to: String, op: String, target: String, text: String = "", emoji: String = ""
    ): WireMeshPacket {
        val change = MessageChange(
            op = op, target = target, at = System.currentTimeMillis(), text = text, emoji = emoji, on = op == "react", to = to,
            by = b.id, pk = b.pk
        )
        val body = change.copy(sig = TacticalE2eeManager.signMessageWithEcKey(b.keys.privateKeyBase64, change.signedText()))
            .encode()
        val payload = if (to == "ALL") body else TacticalE2eeManager.encryptWithGroupKey(body, keyOf(vm, to))!!
        return packet(b, "MSG_CHANGE", payload, dst = to, id = "chg_${++seq}")
            .let { if (to == "ALL") it else it.copy(groupId = to, groupName = "Team") }
    }

    @Test
    fun aChangeThatIsEarlyWaitsAlsoIfAnotherMessageHasItsId() {
        for (isGroup in listOf(true, false)) {
            for (op in listOf("unsend", "edit", "react")) {
                if (!isGroup && op == "react") continue
                // The public channel is one for all rounds.
                val id = "m_$isGroup$op"
                val vm = tapped()
                val a = contact(vm)
                val b = contact(vm)
                val gid = if (isGroup) group(vm, a, b) else "ALL"
                val thread = if (isGroup) "group_$gid" else "channel_primary"
                fun message(from: Phone, text: String) =
                    if (isGroup) chat(vm, from, gid, text, id) else packet(from, "CHAT", text, id = id)

                vm.receive(message(a, "of a"))
                vm.receive(
                    signed(vm, b, gid, op, id, text = if (op == "edit") "changed" else "", emoji = if (op == "react") "+" else "")
                )
                vm.receive(message(b, "of b"))

                val entries = vm.persistentChatManager.getPacketsForThread(thread).filter { it.isIncoming }
                val of = entries.associateBy { it.id }
                val what = "group $isGroup, $op: " + entries.map { it.id to it.content }
                assertEquals(what, "of a", of.getValue(id).content)
                when (op) {
                    "unsend" -> assertTrue(what, of.getValue("$id~1").isUnsent)
                    "edit" -> assertEquals(what, "changed", of.getValue("$id~1").content)
                    else -> assertTrue(what, of.getValue("$id~1").reactions.isNotEmpty())
                }
                assertFalse(what, of.getValue(id).isUnsent)
            }
        }
    }

    @Test
    fun anEditReachesTheAuthorsMessageThatIsKeptUnderANumber() {
        val vm = tapped()
        val a = contact(vm)
        val b = contact(vm)
        val gid = group(vm, a, b)
        vm.receive(chat(vm, a, gid, "of a", "m1"), chat(vm, b, gid, "of b", "m1"))

        vm.receive(signed(vm, b, gid, "edit", "m1", text = "changed"))

        assertEquals(
            listOf("changed", "of a"),
            vm.persistentChatManager.getPacketsForThread("group_$gid").filter { it.isIncoming }.map { it.content }.sorted()
        )
    }

    // --- Voice notes that arrive in chunks ------------------------------------------------------------

    private val voice = "[[PM_VOICENOTE]]:ADPCM8K:3000:10,20,30:" + Base64.encodeToString(ByteArray(600) { 7 }, Base64.NO_WRAP)

    private fun chunks(id: String, dst: String, body: String) =
        ChunkedFileTransferManager(ApplicationProvider.getApplicationContext()).startOutboundTransfer(
            transferId = id, threadId = "x", targetNodeId = dst, fileName = "v.pmvn",
            mimeType = "audio/pulsemesh-voicenote", rawBytes = body.toByteArray(), chunkSize = 1024
        )

    private fun unsent(vm: MeshViewModel, thread: String, id: String) = entry(vm, thread, id).isUnsent

    @Test
    fun aVoiceNoteThatArrivedInChunksCanBeUnsent() {
        var vm = tapped()
        val b = contact(vm)
        val gid = group(vm, b)
        val dmNote = dm(vm, b, voice, id = "v1")
        val groupBody = TacticalE2eeManager.encryptWithGroupKey(voice, keyOf(vm, gid))!!

        chunks("v1", myId(vm), dmNote.payload).forEach { vm.receive(it.copy(srcNodeId = b.id)) }
        chunks("v2", gid, groupBody).forEach { vm.receive(it.copy(srcNodeId = b.id)) }
        settle()

        // The packet itself, after a restart: it is the same one, and proven.
        vm = tapped()
        wire.clear()
        vm.receive(dmNote)
        settle()
        assertTrue(wire.toList().toString(), wire.none { it.type == "KEY_RESYNC" })
        assertTrue(receipts("v1").toString(), receipts("v1").any { "_p" in it.packetId })

        val change = JSONObject().put("op", "unsend").put("id", "v1").put("at", System.currentTimeMillis())
        vm.receive(dm(vm, b, "[[PM_CHANGE_V1]]:$change", id = "chg_${++seq}").copy(type = "MSG_CHANGE"))
        vm.receive(signed(vm, b, gid, "unsend", "v2"))

        assertTrue("direct", unsent(vm, chatWith(vm, b), "v1"))
        assertTrue("group", unsent(vm, "group_$gid", "v2"))
    }

    @Test
    fun aVoiceNoteStoredBeforeCanBeUnsentAndResetsNothing() {
        val forms = listOf<(String, Phone) -> String>(
            // 2.4.9
            { id, b -> "[$id | ${b.id} | VOICENOTE 0123abcd]" },
            // builds of this branch
            { id, b -> "[$id | ${b.id} | FROM ${PeerKeyPolicy.idHex(b.id)} | E2EE VOICENOTE]" }
        )
        for (form in forms) {
            var vm = tapped()
            val b = contact(vm)
            val gid = group(vm, b)
            fun old(thread: String, id: String) = vm.persistentChatManager.savePacket(
                thread,
                MeshPacket(
                    id = id, sourceId = b.id, destId = myId(vm), sourceCallsign = "Alpha", type = PacketType.TEXT,
                    content = voice, hops = 0, rawHexBadge = form(id, b), isIncoming = true
                )
            )
            old(chatWith(vm, b), "v1")
            old("group_$gid", "v2")
            vm = tapped()
            wire.clear()

            // A copy that does not open: the chunks used up its key.
            val spent = dm(vm, b, voice, id = "v1").let { it.copy(payload = it.payload.dropLast(6) + "AAAAAA") }
            vm.receive(spent)
            settle()
            assertTrue(form("v1", b) + wire.toList(), wire.none { it.type == "KEY_RESYNC" })
            noProof("v1")

            val change = JSONObject().put("op", "unsend").put("id", "v1").put("at", System.currentTimeMillis())
            vm.receive(dm(vm, b, "[[PM_CHANGE_V1]]:$change", id = "chg_${++seq}").copy(type = "MSG_CHANGE"))
            vm.receive(signed(vm, b, gid, "unsend", "v2"))

            assertTrue(form("v1", b), unsent(vm, chatWith(vm, b), "v1"))
            assertTrue(form("v2", b), unsent(vm, "group_$gid", "v2"))
        }
    }

    // --- Records of sent messages -----------------------------------------------------------------

    @Test
    fun aDeletedGroupLeavesNoRecords() {
        val vm = tapped()
        val a = contact(vm)
        val gid = group(vm, a)
        val id = say(vm, gid, "bring water")
        val invite = invites(vm, gid).firstOrNull()?.packetId
        assertNotNull(vm.dtnCourierEngine.sent.writtenFor(id))

        vm.leaveAndDeleteGroup(gid)
        idle()

        assertNull(vm.dtnCourierEngine.sent.writtenFor(id))
        assertEquals(emptyList<String>(), vm.dtnCourierEngine.sent.hashesOf(id))
        invite?.let { assertEquals(emptyList<String>(), vm.dtnCourierEngine.sent.hashesOf(it)) }
    }

    @Test
    fun aDeletedOrExpiredMessageLeavesNoRecords() {
        val vm = tapped()
        val b = contact(vm)
        val thread = chatWith(vm, b)
        vm.write(thread, "one")
        vm.write(thread, "two")
        val (one, two) = listOf("one", "two").map { text ->
            vm.persistentChatManager.getPacketsForThread(thread).single { it.content == text }
        }
        assertTrue(vm.dtnCourierEngine.sent.hashesOf(one.id).isNotEmpty())

        vm.deleteMessageForMe(one.id)
        vm.dtnCourierEngine.sent.addHash("expired", "x")
        vm.persistentChatManager.savePacket(thread, two.copy(id = "expired", expiresAtMs = System.currentTimeMillis() - 1))
        vm.persistentChatManager.pruneExpiredPackets()

        assertEquals(emptyList<String>(), vm.dtnCourierEngine.sent.hashesOf(one.id))
        assertEquals(emptyList<String>(), vm.dtnCourierEngine.sent.hashesOf("expired"))
        assertTrue("still here", vm.dtnCourierEngine.sent.hashesOf(two.id).isNotEmpty())
    }

    // --- Queued changes ---------------------------------------------------------------------------

    @Test
    fun anUnsendIsSentAlthoughManyEditsWaitForAnotherChat() {
        val vm = tapped()
        val a = contact(vm)
        val b = contact(vm)
        // More messages wait for B than one handover takes: without a place ahead, the unsend does not go.
        repeat(30) { vm.write(chatWith(vm, b), "earlier $it") }
        vm.write(chatWith(vm, b), "regret")
        val regret = vm.persistentChatManager.getPacketsForThread(chatWith(vm, b)).single { it.content == "regret" }.id
        vm.selectThread(chatWith(vm, b))
        vm.unsendMessage(regret)
        settle(100)
        repeat(12) { vm.write(chatWith(vm, a), "old $it") }
        vm.selectThread(chatWith(vm, a))
        vm.persistentChatManager.getPacketsForThread(chatWith(vm, a)).filter { it.content.startsWith("old ") }
            .forEach { vm.sendEditedMessage(chatWith(vm, a), it.id, "new " + it.content) }
        // Whatever is still being tried on the spot has gone.
        settle(12_000)

        val handed = flushedTo(vm, b)

        assertTrue(handed.map { it.type to it.dstNodeId }.toString(), handed.any { it.type == "MSG_CHANGE" })
    }

    // --- Lines and members --------------------------------------------------------------------------

    @Test
    fun onlyTheSenderOfAPacketIsSaidToHaveChangedTheGroup() {
        var vm = tapped()
        val a = contact(vm)
        val bob = phone()
        vm.prefs.saveMeshGroups(listOf(MeshGroup("g1", "Team", listOf(a.short, bob.short, myId(vm)), groupKeyBase64 = newKeyText())))
        vm = tapped()
        // A stranger copies Bob's ID and public key.
        val forged = packet(bob, "GROUP_JOIN", "state", dst = myId(vm), id = "s1").copy(
            groupId = "g1", groupName = "Team",
            encryptedKeysJson = JSONObject().put(
                "pm3", JSONObject().put("m", "${PeerKeyPolicy.idHex(myId(vm))}").put("n", 0).put("k", 0).put("w", "")
                    .put("t", org.json.JSONArray(listOf("AAAA")))
            ).toString()
        )

        vm.receive(forged)

        assertTrue(vm.contents("group_g1").toString(), vm.contents("group_g1").none { "changed this group" in it })
    }

    private fun claim(vm: MeshViewModel, name: String, p: Phone) = vm.prefs.saveUsernameClaim(
        UsernameClaimRecord(
            username = name, displayName = name, nodeId = p.id, publicKeyBase64 = p.pk, saltHex = "", pinHash = "",
            recoveryHash = "", claimedAt = 0L
        )
    )

    @Test
    fun aNameIsAddedOnlyIfItStandsForAContactTheUserChose() {
        val vm = tapped()
        val a = contact(vm)
        val gid = group(vm, a)
        val stranger = phone()
        claim(vm, "eve", stranger)
        fun members() = vm.prefs.loadMeshGroups().single { it.groupId == gid }.memberIds.size
        fun refusals() = vm.contents("group_$gid").count { "was not added" in it }

        vm.addGroupMember(gid, "@nobody")
        idle()
        assertEquals(2, members())
        assertEquals(1, refusals())

        vm.addGroupMember(gid, "@eve")
        idle()
        assertEquals(2, members())
        assertEquals(2, refusals())

        val bob = contact(vm)
        claim(vm, "bob", bob)
        vm.addGroupMember(gid, "@bob")
        idle()
        assertEquals(3, members())
    }

    @Test
    fun theGroupManagementCodeJoinsAnotherPhone() {
        var vm = tapped()
        val a = contact(vm)
        val gid = group(vm, a)
        val code = vm.buildGroupInviteQr(gid)
        val shower = myId(vm)
        val key = keyOf(vm, gid)
        vm.packetTapForTest = null
        vm.persistentChatManager.wipeAllHistoryForDuress()
        vm.dtnController.wipeAll()
        saved().edit().clear().commit()
        vm = tapped()

        assertTrue(vm.handleQrPairingAction(QrPairingRouter.parsePayload(code)!!).first)
        idle()

        assertTrue(QrPairingRouter.parsePayload(code) is QrPairingAction.JoinGroup)
        assertEquals(key, keyOf(vm, gid))
        assertEquals(shower, vm.getPendingDtnPacketsSnapshot().single { it.type == "GROUP_JOIN" }.dstNodeId)
    }
}
