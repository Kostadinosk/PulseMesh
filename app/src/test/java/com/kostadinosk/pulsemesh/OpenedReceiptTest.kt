// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import android.util.Base64
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord
import com.kostadinosk.pulsemesh.model.MeshGroup
import com.kostadinosk.pulsemesh.model.MeshPacket
import com.kostadinosk.pulsemesh.service.PeerKeyPolicy
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import com.kostadinosk.pulsemesh.util.QrPairingAction
import com.kostadinosk.pulsemesh.util.QrPairingRouter
import com.kostadinosk.pulsemesh.viewmodel.MeshViewModel
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Collections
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

    /** A member's receipt, as 2.5.0 sends it. With no [key] it is one without proof. */
    private fun groupAck(vm: MeshViewModel, from: Phone, acked: String, key: String?) = ack(
        vm, from, acked,
        key?.let { mac(Base64.decode(it, Base64.DEFAULT), "PM_RCPT_V1|CHAT_ACK|$acked|${hexId(from)}") }
    )

    private fun confirm(vm: MeshViewModel, from: Phone, acked: String, gid: String) {
        vm.receive(groupAck(vm, from, acked, keyOf(vm, gid)))
    }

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

    @Test
    fun aMessageSentAgainAfterItsSenderEditedItIsTheSameEntryAlsoAfterARestart() {
        var vm = tapped()
        val b = contact(vm)
        vm.receive(dm(vm, b, "see you at five", id = "m1"))
        vm = tapped()
        wire.clear()

        vm.receive(dm(vm, b, "see you at six", id = "m1").copy(timestamp = System.currentTimeMillis() + 1_000))

        val thread = chatWith(vm, b)
        assertEquals(listOf("see you at six"), vm.incomingIn(thread))
        assertTrue(entry(vm, thread, "m1").editedAtMs > 0L)
        assertEquals(1, provenAcks("m1").size)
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
        vm.receive(groupAck(vm, b, id, newKeyText()))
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
        val secret = TacticalE2eeManager.computeEcdhSharedSecret(b.keys.privateKeyBase64, vm.prefs.ecPublicKey)
        vm.receive(ack(vm, b, dmId, mac(secret, "PM_RCPT_V1|CHAT_ACK|$dmId|${hexId(b)}")))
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
