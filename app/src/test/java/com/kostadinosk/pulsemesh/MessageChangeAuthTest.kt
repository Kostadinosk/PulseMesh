// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import android.app.Application
import android.app.NotificationManager
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.kostadinosk.pulsemesh.service.FileCrypto
import com.kostadinosk.pulsemesh.service.FileOffer
import com.kostadinosk.pulsemesh.viewmodel.controllers.ChunkedFileTransferManager
import kotlinx.coroutines.flow.update
import org.robolectric.Shadows.shadowOf
import java.io.File
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.kostadinosk.pulsemesh.ui.screens.MessageBubble
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.crypto.DoubleRatchetEngine
import com.kostadinosk.pulsemesh.crypto.E2eeKeyPair
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.model.MeshGroup
import com.kostadinosk.pulsemesh.model.MeshPacket
import com.kostadinosk.pulsemesh.model.PacketType
import com.kostadinosk.pulsemesh.service.PeerKeyPolicy
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import com.kostadinosk.pulsemesh.viewmodel.MeshViewModel
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Collections
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Only the author can change a message. A change of a private or group message travels inside the same encryption
 * as the message, and a third phone that hears every packet can neither read nor make one.
 */
@RunWith(RobolectricTestRunner::class)
class MessageChangeAuthTest : PeerIdentityTestBase() {

    private val marker = "[[PM_CHANGE_V1]]:"
    private val wire = Collections.synchronizedList(mutableListOf<WireMeshPacket>())
    private var seq = 1000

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

    private fun settle(done: () -> Boolean = { false }, ms: Long = 1_200) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            idle()
            if (done()) break
            Thread.sleep(20)
        }
        idle()
    }

    private fun knownContact(vm: MeshViewModel): Pair<Phone, String> {
        val b = phone()
        vm.receive(announce(b))
        return b to "dm_" + vm.prefs.peerIds.uiIdOf(b.id)
    }

    private fun chatWith(vm: MeshViewModel, p: Phone) = "dm_" + vm.prefs.peerIds.uiIdOf(p.id)

    private fun group(vm: MeshViewModel, id: String, key: String, vararg members: Phone) {
        vm.prefs.saveGroupAesKey(id, key)
        vm.prefs.saveMeshGroups(
            listOf(MeshGroup(id, "Team", members.map { it.id } + vm.uiState.value.localNodeId, groupKeyBase64 = key))
        )
    }

    private fun entry(vm: MeshViewModel, thread: String, id: String): MeshPacket =
        vm.persistentChatManager.getPacketsForThread(thread).single { it.id == id }

    private fun own(vm: MeshViewModel, thread: String, text: String): MeshPacket =
        vm.persistentChatManager.getPacketsForThread(thread).single { !it.isIncoming && it.content == text }

    @Test
    fun anEditReachesTheNumberedMessageAfterTheOtherOneWithItsIdWasDeleted() {
        val vm = tapped()
        val b = phone()
        vm.receive(announce(b))
        val key = TacticalE2eeManager.generateGroupAesKeyBase64()
        group(vm, "g1", key, b)
        vm.receive(toGroup(key, b, "go north", type = "GROUP_CHAT", id = "m1"))
        // As after another member used the ID first and that message was deleted here.
        val stored = entry(vm, "group_g1", "m1")
        vm.persistentChatManager.savePacket("group_g1", stored.copy(id = "m1~1"))
        vm.persistentChatManager.deleteOne("group_g1", "m1")

        vm.receive(toGroup(key, b, marker + edit("m1", "go south").signed(b, "g1")))

        assertEquals("go south", entry(vm, "group_g1", "m1~1").content)
    }

    /** Everything a listener can read. */
    private fun heard(vm: MeshViewModel) =
        (wire.toList() + vm.getPendingDtnPacketsSnapshot()).joinToString("\n") { it.toString() }

    private fun now() = System.currentTimeMillis()

    // --- What a phone of this release sends -----------------------------------------------------

    private fun change(op: String, target: String, at: Long = now()) =
        JSONObject().put("op", op).put("id", target).put("at", at)

    private fun edit(target: String, text: String, at: Long = now()) = change("edit", target, at).put("text", text)

    private fun unsend(target: String, at: Long = now()) = change("unsend", target, at)

    private fun react(target: String, emoji: String, on: Boolean = true, at: Long = now()) =
        change("react", target, at).put("emoji", emoji).put("on", on)

    /** A change of a group or public message is signed by who makes it. */
    private fun JSONObject.signed(p: Phone, to: String, by: String = p.id): JSONObject {
        put("to", to).put("by", by).put("pk", p.pk)
        val text = JSONArray(
            listOf("PM_CHANGE_V1", to, by, optString("op"), optString("id"), optLong("at"), optString("text"),
                optString("emoji"), optBoolean("on"))
        ).toString()
        return put("sig", TacticalE2eeManager.signMessageWithEcKey(p.keys.privateKeyBase64, text))
    }

    /** A direct change, in the sender's ratchet session with this phone. */
    private fun privately(vm: MeshViewModel, from: Phone, json: JSONObject, srcId: String = from.id) =
        dm(vm, from, marker + json, srcId, "chg_${++seq}").copy(type = "MSG_CHANGE")

    private fun toGroup(key: String, from: Phone, text: String, groupId: String = "g1", type: String = "MSG_CHANGE",
                        srcId: String = from.id, id: String = "g_${++seq}") =
        packet(from, type, TacticalE2eeManager.encryptWithGroupKey(text, key)!!, dst = groupId, srcId = srcId, id = id)
            .copy(groupId = groupId)

    private fun inPublic(from: Phone, json: JSONObject, srcId: String = from.id) =
        packet(from, "MSG_CHANGE", marker + json, srcId = srcId, id = "pub_${++seq}")

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

    /** A receipt as this release sends it: its ID ends in a proof that only the two ends can make. */
    private fun receipt(vm: MeshViewModel, from: Phone, type: String, acked: String, srcId: String = from.id,
                        proofBy: Phone? = from): WireMeshPacket {
        val plain = packet(from, type, acked, dst = vm.uiState.value.localNodeId, pk = "", srcId = srcId, id = "r_${++seq}")
        if (proofBy == null) return plain
        val key = TacticalE2eeManager.computeEcdhSharedSecret(proofBy.keys.privateKeyBase64, vm.prefs.ecPublicKey)
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }
        val text = "PM_RCPT_V1|$type|$acked|${PeerKeyPolicy.idHex(srcId)}|${vm.hashSent(acked)}"
        return plain.copy(packetId = plain.packetId + "_p" + hex(mac.doFinal(text.toByteArray()).copyOf(16)))
    }

    // --- Nothing is on the air in clear ---------------------------------------------------------

    @Test
    fun noPacketOfAPrivateChangeShowsIt() {
        val vm = tapped()
        val (b, thread) = knownContact(vm)
        val c = phone()
        vm.receive(announce(c))
        vm.write(thread, "meet at the FIRSTPLACE")
        val id = own(vm, thread, "meet at the FIRSTPLACE").id
        vm.selectThread(thread)
        wire.clear()

        vm.sendEditedMessage(thread, id, "meet at the SECONDPLACE")
        vm.sendReaction(id, "👍")
        vm.unsendMessage(id)
        settle()

        val sent = wire.toList()
        assertTrue(sent.map { it.type }.toString(), sent.none { it.type in listOf("MSG_EDIT", "MSG_UNSEND", "REACTION") })
        assertFalse(heard(vm).contains("SECONDPLACE"))
        assertFalse(heard(vm).contains("👍"))
        val changes = sent.filter { it.type == "MSG_CHANGE" }.distinctBy { it.packetId }
        assertEquals(3, changes.size)
        assertTrue(changes.all { it.dstNodeId == thread.removePrefix("dm_") })
        assertTrue("the message ID is inside the encryption", changes.none { it.toString().contains(id) })
        val plain = changes.map { opens(vm, b, it)!! }
        assertTrue(plain.toString(), plain.all { it.startsWith(marker) })
        val ops = plain.map { JSONObject(it.removePrefix(marker)) }
        assertEquals(listOf("edit", "react", "unsend"), ops.map { it.getString("op") })
        assertEquals("meet at the SECONDPLACE", ops[0].getString("text"))
        assertTrue(ops.all { it.getString("id") == id })
        changes.forEach { assertNull("the third phone cannot open it", opens(vm, c, it)) }
    }

    @Test
    fun noPacketOfAGroupChangeShowsIt() {
        val vm = tapped()
        val b = phone()
        val key = TacticalE2eeManager.generateGroupAesKeyBase64()
        group(vm, "g1", key, b)
        vm.sendMessageInThread("group_g1", "meet at the FIRSTPLACE")
        idle()
        val id = own(vm, "group_g1", "meet at the FIRSTPLACE").id
        vm.selectThread("group_g1")
        wire.clear()

        vm.sendEditedMessage("group_g1", id, "meet at the SECONDPLACE")
        vm.sendReaction(id, "👍")
        vm.unsendMessage(id)
        settle()

        val sent = wire.toList()
        assertTrue(sent.map { it.type }.toString(), sent.none { it.type in listOf("MSG_EDIT", "MSG_UNSEND", "REACTION") })
        assertFalse(heard(vm).contains("SECONDPLACE"))
        assertFalse(heard(vm).contains("👍"))
        val changes = sent.filter { it.type == "MSG_CHANGE" }.distinctBy { it.packetId }
        assertEquals(3, changes.size)
        val ops = changes.map { TacticalE2eeManager.decryptWithGroupKey(it.payload, key) }
        assertTrue(ops.toString(), ops.all { it.startsWith(marker) })
        assertTrue(ops.all { JSONObject(it.removePrefix(marker)).getString("to") == "g1" })
    }

    // --- Private chats --------------------------------------------------------------------------

    @Test
    fun theAuthorCanEditAndUnsendAPrivateMessage() {
        val vm = tapped()
        val (b, thread) = knownContact(vm)
        vm.receive(dm(vm, b, "first", id = "m1"))
        val unread = vm.uiState.value.conversations.single { it.threadId == thread }.unreadCount

        vm.receive(privately(vm, b, edit("m1", "second")))

        assertEquals("second", entry(vm, thread, "m1").content)
        assertTrue(entry(vm, thread, "m1").editedAtMs > 0L)
        assertEquals(listOf("second"), vm.contents(thread))
        assertEquals(unread, vm.uiState.value.conversations.single { it.threadId == thread }.unreadCount)

        vm.receive(privately(vm, b, unsend("m1")))

        assertTrue(entry(vm, thread, "m1").isUnsent)
        assertEquals(1, vm.contents(thread).size)
    }

    @Test
    fun aStrangerCannotEditBlankReactOrMarkAsRead() {
        val vm = tapped()
        val (b, thread) = knownContact(vm)
        val c = phone()
        vm.receive(announce(c))
        vm.receive(dm(vm, b, "theirs", id = "m1"))
        vm.write(thread, "mine")
        val mine = own(vm, thread, "mine").id
        val me = vm.uiState.value.localNodeId

        for (target in listOf("m1", mine)) {
            for (src in listOf(c.id, b.id)) {
                val old = JSONObject().put("targetId", target).put("threadId", thread).put("content", "forged")
                vm.receive(packet(c, "MSG_EDIT", old.toString(), dst = me, srcId = src))
                vm.receive(packet(c, "MSG_UNSEND", target, dst = me, srcId = src))
                vm.receive(packet(c, "REACTION", JSONObject().put("targetId", target).put("emoji", "👎").toString(), srcId = src))
                vm.receive(packet(c, "MSG_READ", JSONObject().put("targetId", target).toString(), dst = me, srcId = src))
                vm.receive(packet(c, "DTN_CUSTODY_ACK", target, dst = me, srcId = src))
                vm.receive(privately(vm, c, edit(target, "forged"), srcId = src))
                vm.receive(privately(vm, c, unsend(target), srcId = src))
                vm.receive(privately(vm, c, react(target, "👎"), srcId = src))
                vm.receive(inPublic(c, edit(target, "forged").signed(c, "ALL", src), srcId = src))
                vm.receive(inPublic(c, unsend(target).signed(c, "ALL", src), srcId = src))
            }
            vm.receive(receipt(vm, c, "CHAT_ACK", target))
            vm.receive(receipt(vm, c, "CHAT_READ", target))
        }

        assertEquals("theirs", entry(vm, thread, "m1").content)
        assertFalse(entry(vm, thread, "m1").isUnsent)
        assertEquals("mine", entry(vm, thread, mine).content)
        assertFalse(entry(vm, thread, mine).isUnsent)
        assertTrue(vm.persistentChatManager.getPacketsForThread(thread).all { it.reactions.isEmpty() })
        assertFalse(entry(vm, thread, mine).isDelivered)
        assertFalse(entry(vm, thread, mine).deliveryStatus in listOf("READ", "RECEIVED", "RELAYED"))
        assertTrue("the message still waits to be carried", vm.getPendingDtnPacketsSnapshot().any { it.packetId == mine })
    }

    @Test
    fun theRecipientCannotChangeWhatThisPhoneWrote() {
        val vm = tapped()
        val (b, thread) = knownContact(vm)
        vm.write(thread, "mine")
        val mine = own(vm, thread, "mine").id

        vm.receive(privately(vm, b, edit(mine, "forged")), privately(vm, b, unsend(mine)))

        assertEquals("mine", entry(vm, thread, mine).content)
        assertFalse(entry(vm, thread, mine).isUnsent)
    }

    @Test
    fun aReactionStaysInItsChatAndRepeatsAddNothing() {
        val vm = tapped()
        val (b, thread) = knownContact(vm)
        vm.receive(dm(vm, b, "theirs", id = "m1"))
        vm.write(thread, "mine")
        val mine = own(vm, thread, "mine").id
        vm.receive(packet(b, "CHAT", "public", id = "p1"))
        val at = now()

        vm.receive(privately(vm, b, react(mine, "👍", at = at)), privately(vm, b, react("m1", "✅", at = at)))
        vm.receive(privately(vm, b, react(mine, "👍", at = at)))
        vm.receive(privately(vm, b, react("p1", "👎")))

        assertEquals(1, entry(vm, thread, mine).reactions.getValue("👍").size)
        assertEquals(1, entry(vm, thread, "m1").reactions.getValue("✅").size)
        assertTrue(entry(vm, "channel_primary", "p1").reactions.isEmpty())

        vm.receive(privately(vm, b, react(mine, "👍", on = false, at = at + 2)))
        vm.receive(privately(vm, b, react(mine, "👍", at = at + 1)))

        assertNull("an older reaction that arrives late changes nothing", entry(vm, thread, mine).reactions["👍"])
    }

    @Test
    fun anOlderEditOrOneAfterAnUnsendChangesNothing() {
        val vm = tapped()
        val (b, thread) = knownContact(vm)
        vm.receive(dm(vm, b, "first", id = "m1"))
        val at = now()

        vm.receive(privately(vm, b, edit("m1", "third", at + 2)), privately(vm, b, edit("m1", "second", at + 1)))
        assertEquals("third", entry(vm, thread, "m1").content)

        vm.receive(privately(vm, b, unsend("m1", at + 3)), privately(vm, b, edit("m1", "fourth", at + 4)))
        assertTrue(entry(vm, thread, "m1").isUnsent)
        assertEquals("[Message unsent]", entry(vm, thread, "m1").content)
    }

    @Test
    fun plaintextChangesOf249AreIgnoredInPrivateChats() {
        val vm = tapped()
        val (b, thread) = knownContact(vm)
        vm.receive(dm(vm, b, "theirs", id = "m1"))
        val me = vm.uiState.value.localNodeId

        // Exactly what 2.4.9 sends, by the author.
        val old = JSONObject().put("targetId", "m1").put("threadId", thread).put("content", "new").put("editedAt", now())
        vm.receive(packet(b, "MSG_EDIT", old.toString(), dst = me))
        vm.receive(packet(b, "MSG_UNSEND", "m1", dst = me))
        vm.receive(packet(b, "REACTION", JSONObject().put("targetId", "m1").put("emoji", "👍").toString()))

        assertEquals("theirs", entry(vm, thread, "m1").content)
        assertFalse(entry(vm, thread, "m1").isUnsent)
        assertTrue(entry(vm, thread, "m1").reactions.isEmpty())
    }

    @Test
    fun anOldMessageIdInAnotherChatDoesNothing() {
        val vm = tapped()
        val (b, thread) = knownContact(vm)
        val (c, otherThread) = knownContact(vm)
        vm.receive(dm(vm, b, "of b", id = "m1"))
        vm.receive(dm(vm, c, "of c", id = "m2"))
        vm.receive(packet(b, "CHAT", "public", id = "p1"))

        // Both are authentic changes of c, who wrote neither.
        vm.receive(privately(vm, c, edit("m1", "forged")), privately(vm, c, unsend("p1")))

        assertEquals("of b", entry(vm, thread, "m1").content)
        assertFalse(entry(vm, "channel_primary", "p1").isUnsent)
        assertEquals(listOf("of c"), vm.contents(otherThread))
    }

    @Test
    fun aChangeThatComesAsAnOrdinaryMessageIsNoMessage() {
        val vm = tapped()
        val (b, thread) = knownContact(vm)
        vm.receive(dm(vm, b, "first", id = "m1"))
        val unread = vm.uiState.value.conversations.single { it.threadId == thread }.unreadCount
        wire.clear()

        vm.receive(dm(vm, b, marker + edit("m1", "second"), id = "x1"))

        assertEquals(listOf("second"), vm.contents(thread))
        assertEquals(unread, vm.uiState.value.conversations.single { it.threadId == thread }.unreadCount)
        assertTrue("and nothing confirms it as one", wire.none { it.type == "CHAT_ACK" })
    }

    // --- A change that overtakes its message ----------------------------------------------------

    private fun notifications(): String =
        shadowOf(app().getSystemService(NotificationManager::class.java)).allNotifications
            .joinToString("\n") { "${it.extras.getCharSequence("android.title")} ${it.extras.getCharSequence("android.text")}" }

    private fun app() = ApplicationProvider.getApplicationContext<Application>()

    private fun unread(vm: MeshViewModel, thread: String) =
        vm.uiState.value.conversations.firstOrNull { it.threadId == thread }?.unreadCount ?: 0

    @Test
    fun anUnsendThatArrivesFirstHidesTheMessage() {
        var vm = tapped()
        val (b, thread) = knownContact(vm)
        vm.receive(privately(vm, b, unsend("m1")))
        // It waits for its message across a restart.
        vm = tapped()

        vm.receive(dm(vm, b, "regret", id = "m1"))

        assertEquals(listOf("[Message unsent]"), vm.contents(thread))
        assertEquals(0, unread(vm, thread))
        assertFalse(notifications(), notifications().contains("regret"))
    }

    @Test
    fun anEditAndAReactionThatArriveFirstAreApplied() {
        val vm = tapped()
        val (b, thread) = knownContact(vm)
        val at = now()
        vm.receive(privately(vm, b, edit("m1", "older", at)), privately(vm, b, edit("m1", "newer", at + 1)))
        vm.receive(privately(vm, b, react("m1", "👍")))

        vm.receive(dm(vm, b, "first", id = "m1"))

        assertEquals(listOf("newer"), vm.contents(thread))
        assertEquals(1, entry(vm, thread, "m1").reactions.getValue("👍").size)
    }

    @Test
    fun groupAndPublicUnsendsThatArriveFirstHideTheMessage() {
        val vm = tapped()
        val b = phone()
        val key = TacticalE2eeManager.generateGroupAesKeyBase64()
        group(vm, "g1", key, b)
        vm.receive(toGroup(key, b, marker + unsend("m1").signed(b, "g1")))
        vm.receive(inPublic(b, unsend("p1").signed(b, "ALL")))

        vm.receive(toGroup(key, b, "of the group", type = "GROUP_CHAT", id = "m1"))
        vm.receive(packet(b, "CHAT", "public words", id = "p1"))

        assertEquals(listOf("[Message unsent]"), vm.contents("group_g1"))
        assertEquals(listOf("[Message unsent]"), vm.contents("channel_primary"))
        assertEquals(0, unread(vm, "group_g1"))
        assertFalse(notifications(), notifications().contains("of the group") || notifications().contains("public words"))
    }

    @Test
    fun aStrangersHeldChangeDoesNotTouchAnothersMessage() {
        val vm = tapped()
        val (b, thread) = knownContact(vm)
        val (c, _) = knownContact(vm)
        vm.receive(privately(vm, c, unsend("m1")), inPublic(c, unsend("p1").signed(c, "ALL")))

        vm.receive(dm(vm, b, "stays", id = "m1"), packet(b, "CHAT", "public stays", id = "p1"))

        assertEquals(listOf("stays"), vm.contents(thread))
        assertEquals(listOf("public stays"), vm.contents("channel_primary"))
    }

    @Test
    fun strangersCannotPushOutWhatAContactSent() {
        val vm = tapped()
        val (b, thread) = knownContact(vm)
        vm.write(thread, "hello")
        vm.receive(privately(vm, b, unsend("m1")))

        repeat(12) { n ->
            val stranger = phone()
            vm.receive(announce(stranger))
            repeat(25) { vm.receive(privately(vm, stranger, unsend("x${n}_$it"))) }
            vm.receive(inPublic(stranger, unsend("y$n").signed(stranger, "ALL")))
        }
        vm.receive(dm(vm, b, "regret", id = "m1"))

        assertFalse(vm.contents(thread).toString(), "regret" in vm.contents(thread))
    }

    @Test
    fun aFileThatWasUnsentBeforeItArrivedIsNotOpened() {
        val vm = tapped()
        val (b, thread) = knownContact(vm)
        val (offerText, chunks) = fileFrom(vm, b, ByteArray(3_000) { 7 })
        vm.receive(privately(vm, b, unsend("f1")))

        vm.receive(dm(vm, b, offerText, id = "f1"))
        chunks.forEach { vm.receive(it) }

        val entry = entry(vm, thread, "f1")
        assertTrue(entry.isUnsent)
        assertEquals("", entry.attachmentPath)
        assertEquals(0, unread(vm, thread))
        assertFalse(notifications(), notifications().contains("plan.pdf"))
    }

    @Test
    fun aHeldChangeExpires() {
        val vm = tapped()
        val (b, thread) = knownContact(vm)
        vm.receive(privately(vm, b, unsend("m1")))
        vm.heldClock = { System.currentTimeMillis() + 73L * 60 * 60 * 1000 }

        vm.receive(dm(vm, b, "late", id = "m1"))

        assertEquals(listOf("late"), vm.contents(thread))
    }

    @Test
    fun aHeldEditIsNotSavedInClear() {
        val vm = tapped()
        val (b, _) = knownContact(vm)
        vm.receive(privately(vm, b, edit("m1", "SECRETWORDS")))

        assertTrue(saved().getString("held_message_changes", "")!!.isNotBlank())
        assertFalse(saved().all.values.joinToString().contains("SECRETWORDS"))
    }

    // --- Public edits need the author's own key -------------------------------------------------

    private fun publicContent(vm: MeshViewModel, id: String) = entry(vm, "channel_primary", id).content

    @Test
    fun aStrangersKeyNeverSpeaksForAnUnknownAuthor() {
        val vm = tapped()
        val x = phone()
        val evil = phone()
        vm.receive(packet(x, "CHAT", "north gate", pk = "", id = "p1"), packet(x, "CHAT", "second", pk = "", id = "p2"))

        // Sent twice: the first copy leaves the key behind.
        repeat(2) {
            vm.receive(inPublic(evil, edit("p1", "forged").signed(evil, "ALL", x.id), srcId = x.id))
            vm.receive(inPublic(evil, unsend("p2").signed(evil, "ALL", x.id), srcId = x.id))
        }

        assertEquals("north gate", publicContent(vm, "p1"))
        assertFalse(entry(vm, "channel_primary", "p2").isUnsent)

        vm.receive(inPublic(x, edit("p1", "south gate").signed(x, "ALL")))
        assertEquals("south gate", publicContent(vm, "p1"))
    }

    @Test
    fun aForgedKeyThatIsAnnouncedLaterDoesNotCount() {
        val vm = tapped()
        val x = phone()
        val evil = phone()
        vm.receive(packet(x, "CHAT", "north gate", pk = "", id = "p1"))
        vm.receive(announce(evil, srcId = x.id))

        vm.receive(inPublic(evil, edit("p1", "forged").signed(evil, "ALL", x.id), srcId = x.id))
        vm.receive(inPublic(evil, unsend("p1").signed(evil, "ALL", x.id), srcId = x.id))

        assertEquals("north gate", publicContent(vm, "p1"))
        assertFalse(entry(vm, "channel_primary", "p1").isUnsent)
    }

    @Test
    fun anIdThatIsNotMadeFromAKeyCannotBeChangedByAnyone() {
        val vm = tapped()
        val x = browser()
        vm.receive(packet(x, "CHAT", "north gate", id = "p1"))

        vm.receive(inPublic(x, edit("p1", "forged").signed(x, "ALL")))
        vm.receive(inPublic(x, unsend("p1").signed(x, "ALL")))

        assertEquals("north gate", publicContent(vm, "p1"))
        assertFalse(entry(vm, "channel_primary", "p1").isUnsent)
    }

    @Test
    fun aKeyPlantedBeforeTheMessageChangesNothing() {
        val vm = tapped()
        val x = phone()
        val evil = phone()
        val key = TacticalE2eeManager.generateGroupAesKeyBase64()
        group(vm, "g1", key, x, evil)
        vm.receive(announce(evil, srcId = x.id))
        vm.receive(packet(x, "CHAT", "north gate", pk = "", id = "p1"))
        vm.receive(toGroup(key, x, "in the group", type = "GROUP_CHAT", id = "g1m").copy(senderPubKey = ""))
        val browser = browser()
        vm.receive(announce(evil, srcId = browser.id))
        vm.receive(packet(browser, "CHAT", "from a browser", pk = "", id = "p2"))

        vm.receive(inPublic(evil, edit("p1", "forged").signed(evil, "ALL", x.id), srcId = x.id))
        vm.receive(inPublic(evil, unsend("p1").signed(evil, "ALL", x.id), srcId = x.id))
        vm.receive(toGroup(key, evil, marker + unsend("g1m").signed(evil, "g1", x.id), srcId = x.id))
        vm.receive(inPublic(evil, unsend("p2").signed(evil, "ALL", browser.id), srcId = browser.id))

        assertEquals("north gate", publicContent(vm, "p1"))
        assertFalse(entry(vm, "channel_primary", "p1").isUnsent)
        assertFalse(entry(vm, "group_g1", "g1m").isUnsent)
        assertFalse(entry(vm, "channel_primary", "p2").isUnsent)

        vm.receive(inPublic(x, edit("p1", "south gate").signed(x, "ALL")))
        vm.receive(toGroup(key, x, marker + unsend("g1m").signed(x, "g1")))
        assertEquals("south gate", publicContent(vm, "p1"))
        assertTrue(entry(vm, "group_g1", "g1m").isUnsent)
    }

    @Test
    fun aMessageUnderAShortBeaconIdIsNobodysToChange() {
        val vm = tapped()
        val (author, stranger) = lookAlikes()
        val short = PeerKeyPolicy.idHex(author.id).takeLast(4)
        vm.receive(packet(author, "CHAT", "go north", pk = "", srcId = short, id = "caff_chat_${short}_1"))
        // The short ID now resolves to the stranger.
        vm.receive(announce(stranger))

        vm.receive(inPublic(stranger, edit("caff_chat_${short}_1", "go south").signed(stranger, "ALL")))
        vm.receive(inPublic(stranger, unsend("caff_chat_${short}_1").signed(stranger, "ALL")))
        vm.receive(packet(author, "CHAT", "go north", id = "full1"))
        vm.receive(inPublic(author, edit("caff_chat_${short}_1", "go west").signed(author, "ALL")))

        assertEquals("go north", publicContent(vm, "caff_chat_${short}_1"))
        assertFalse(entry(vm, "channel_primary", "caff_chat_${short}_1").isUnsent)

        vm.receive(inPublic(author, unsend("full1").signed(author, "ALL")))
        assertTrue(entry(vm, "channel_primary", "full1").isUnsent)
    }

    @Test
    fun theAuthorCanUnsendAGroupFile() {
        val vm = tapped()
        val b = phone()
        val key = TacticalE2eeManager.generateGroupAesKeyBase64()
        group(vm, "g1", key, b)
        val (offerText, _) = fileFrom(vm, b, ByteArray(3_000) { 4 })
        vm.receive(toGroup(key, b, offerText, type = "GROUP_CHAT", id = "gf"))

        vm.receive(toGroup(key, b, marker + unsend("gf").signed(b, "g1")))

        assertTrue(entry(vm, "group_g1", "gf").isUnsent)
    }

    // --- Old messages that arrive again after a restart -----------------------------------------

    private fun clearNotifications() = app().getSystemService(NotificationManager::class.java).cancelAll()

    private fun acked(): Set<String> = wire.toList().filter { it.type == "CHAT_ACK" }.map { it.payload }.toSet()

    @Test
    fun aMessageThatArrivesAgainAfterARestartIsNotNew() {
        var vm = tapped()
        val (b, thread) = knownContact(vm)
        val key = TacticalE2eeManager.generateGroupAesKeyBase64()
        group(vm, "g1", key, b)
        val sent = listOf(
            dm(vm, b, "hello 1", id = "m1"),
            dm(vm, b, "hello 2", id = "m2"),
            packet(b, "CHAT", "to all", id = "p1"),
            toGroup(key, b, "to the group", type = "GROUP_CHAT", id = "g1m")
        )
        sent.forEach { vm.receive(it) }
        vm.receive(privately(vm, b, edit("m2", "hello two")))
        vm = tapped()
        wire.clear()
        clearNotifications()

        sent.forEach { vm.receive(it) }
        settle()

        for (t in listOf(thread, "channel_primary", "group_g1")) assertEquals(t, 0, unread(vm, t))
        assertEquals("", notifications())
        assertEquals(setOf("m1", "m2", "p1", "g1m"), acked())
        assertEquals(emptyList<String>(), wire.toList().map { it.type }.filter { it == "KEY_RESYNC" })
        assertEquals(listOf("hello 1", "hello two"), vm.contents(thread).sorted())
        assertEquals(1, vm.contents("group_g1").size)

        vm.receive(dm(vm, b, "news", id = "m3"))
        assertEquals(1, unread(vm, thread))
    }

    @Test
    fun aStrangersCopyOfAnIdDoesNotHideTheRealMessage() {
        var vm = tapped()
        val (b, thread) = knownContact(vm)
        val evil = phone()
        val me = vm.uiState.value.localNodeId
        vm.receive(packet(evil, "CHAT", "forged", pk = "", srcId = b.id, id = "p1"))
        vm.receive(packet(evil, "E2EE_DM", "forged", dst = me, pk = "", srcId = b.id, id = "m1"))
        vm = tapped()

        vm.receive(packet(b, "CHAT", "real public", id = "p1"))
        vm.receive(dm(vm, b, "real private", id = "m1"))

        assertTrue(vm.contents("channel_primary").toString(), "real public" in vm.contents("channel_primary"))
        assertTrue(vm.contents(thread).toString(), "real private" in vm.contents(thread))
    }

    // --- The queue: what a reconnecting phone gets ----------------------------------------------

    /** What goes to [to] when it connects. */
    private fun flushedTo(vm: MeshViewModel, to: Phone): List<WireMeshPacket> {
        vm.dtnFlushedPeers.clear()
        wire.clear()
        vm.flushPendingDtnPacketsToPeer(to.id)
        settle(ms = 4_500)
        // On a busy machine the handover takes longer, and its end would be heard with what comes after it.
        var heard = -1
        while (heard != wire.size) {
            heard = wire.size
            settle(ms = 1_500)
        }
        return wire.toList().filter { it.type != "DTN_BLOOM_SYNC" }
    }

    /** What this phone answers when [from] says which copies it carries: none. */
    private fun syncReply(vm: MeshViewModel, from: Phone): List<WireMeshPacket> {
        wire.clear()
        vm.receive(packet(from, "DTN_BLOOM_SYNC", "", dst = vm.uiState.value.localNodeId, id = "bloom_${++seq}"))
        settle(ms = 3_500)
        return wire.toList()
    }

    /** A phone takes only so many packets a sender in ten seconds. The tests below send more. */
    private fun MeshViewModel.receiveMany(packet: WireMeshPacket) {
        val field = floodController.javaClass.getDeclaredField("sourceTimestamps").apply { isAccessible = true }
        (field.get(floodController) as MutableMap<*, *>).clear()
        receive(packet)
    }

    @Test
    fun deliveredCopiesWithoutProofDoNotHoldBackANewMessage() {
        val vm = tapped()
        val (old, thread) = knownContact(vm)
        repeat(26) {
            vm.write(thread, "old $it")
            vm.receiveMany(receipt(vm, old, "CHAT_ACK", own(vm, thread, "old $it").id, proofBy = null))
        }
        vm.write(thread, "new one")
        val new = own(vm, thread, "new one").id

        val queued = vm.getPendingDtnPacketsSnapshot().map { it.packetId }
        assertEquals("a few unproven copies stay", 4, queued.size)
        assertEquals(new, queued.first())
        assertEquals(new, flushedTo(vm, old).first().packetId)
        assertEquals(new, syncReply(vm, old).first().packetId)
        val later = vm.dtnCourierEngine.getActiveBundles(now() + 61 * 60_000L)
        assertEquals("and only for an hour", listOf(new), later.map { it.packetId })
    }

    @Test
    fun publicCopiesLeaveOnAReceiptAndAnUnsendGoesOut() {
        val vm = tapped()
        val (b, thread) = knownContact(vm)
        repeat(24) { vm.sendMessageInThread("channel_primary", "pub $it"); idle() }
        vm.persistentChatManager.getPacketsForThread("channel_primary").toList().filter { !it.isIncoming }
            .forEach { vm.receiveMany(receipt(vm, b, "CHAT_ACK", it.id, proofBy = null)) }
        assertEquals(emptyList<String>(), vm.getPendingDtnPacketsSnapshot().map { it.type })

        vm.write(thread, "regret")
        val id = own(vm, thread, "regret").id
        vm.receive(receipt(vm, b, "CHAT_ACK", id, proofBy = null))
        vm.selectThread(thread)
        vm.unsendMessage(id)
        settle()

        assertTrue(flushedTo(vm, b).any { it.type == "MSG_CHANGE" })
    }

    @Test
    fun aForgedReceiptDoesNotTakeACallForHelp() {
        val vm = tapped()
        val me = vm.uiState.value.localNodeId
        vm.enqueueDtnPacket(packet(phone(), "SOS", sosPayload(), srcId = me, id = "sos_mine"))

        vm.receive(receipt(vm, phone(), "CHAT_ACK", "sos_mine", proofBy = null))

        assertTrue(queued(vm, "sos_mine"))
    }

    @Test
    fun aChangeGoesBeforeOldMessagesButNotBeforeItsOwn() {
        val vm = tapped()
        val (b, thread) = knownContact(vm)
        repeat(26) { vm.write(thread, "old $it") }
        vm.write(thread, "typo")
        vm.write(thread, "gone")
        val typo = own(vm, thread, "typo").id
        val gone = own(vm, thread, "gone").id
        vm.selectThread(thread)
        vm.sendEditedMessage(thread, typo, "fixed")
        vm.unsendMessage(gone)
        settle()

        for (sent in listOf(flushedTo(vm, b), syncReply(vm, b))) {
            val types = sent.map { it.type }
            assertEquals(types.toString(), listOf("E2EE_DM", "MSG_CHANGE", "MSG_CHANGE"), types.take(3))
            assertEquals(typo, sent.first().packetId)
        }
    }

    // --- A file transfer is its author's --------------------------------------------------------

    @Test
    fun aStrangerCannotCancelAnothersTransfer() {
        val vm = tapped()
        val (b, thread) = knownContact(vm)
        val (evil, _) = knownContact(vm)
        val (offerText, chunks) = fileFrom(vm, b, ByteArray(3_000) { 7 })
        // Offered again: the entry is "f1", a name that no packet has used yet.
        vm.receive(dm(vm, b, offerText, id = "f1~r1"))
        vm.receive(chunks.first())

        vm.receive(dm(vm, evil, "mine", id = "f1"))
        vm.receive(privately(vm, evil, unsend("f1")))
        chunks.drop(1).forEach { vm.receive(it) }

        assertNotEquals("", entry(vm, thread, "f1").attachmentPath)
    }

    // --- Receipts without proof -----------------------------------------------------------------

    private fun queued(vm: MeshViewModel, id: String) = vm.getPendingDtnPacketsSnapshot().any { it.packetId == id }

    @Test
    fun aReceiptWithoutProofOnlyShowsDelivery() {
        val vm = tapped()
        val (b, thread) = knownContact(vm)
        vm.write(thread, "one")
        val one = own(vm, thread, "one").id

        vm.receive(receipt(vm, b, "CHAT_READ", one, proofBy = null))

        assertTrue(entry(vm, thread, one).isDelivered)
        assertNotEquals("READ", entry(vm, thread, one).deliveryStatus)
        assertTrue("the queued copy stays", queued(vm, one))

        vm.receive(receipt(vm, b, "CHAT_ACK", one))
        assertFalse(queued(vm, one))
    }

    @Test
    fun aReceiptWithoutProofDoesNotEndRetriesForGood() {
        val vm = tapped()
        val (b, thread) = knownContact(vm)
        vm.write(thread, "one")
        vm.write(thread, "two")
        val one = own(vm, thread, "one").id
        val two = own(vm, thread, "two").id
        vm.receive(receipt(vm, b, "CHAT_ACK", two))
        vm.receive(receipt(vm, phone(), "CHAT_ACK", one, srcId = b.id, proofBy = null))
        // A contact that never sent a proof, as on 2.4.9.
        val (old, oldThread) = knownContact(vm)
        vm.write(oldThread, "three")
        val three = own(vm, oldThread, "three").id
        vm.receive(receipt(vm, old, "CHAT_ACK", three, proofBy = null))
        wire.clear()

        vm.resyncUndeliveredOutgoingDmsForPeer(old.id)
        vm.resyncUndeliveredOutgoingDmsForPeer(b.id)
        settle()

        assertEquals(setOf(one, three), wire.toList().filter { it.type == "E2EE_DM" }.map { it.packetId }.toSet())
    }

    @Test
    fun aPortalGuestCannotAcknowledgeAnothersMessage() {
        val vm = tapped()
        val (b, thread) = knownContact(vm)
        vm.write(thread, "one")
        val one = own(vm, thread, "one").id
        val guest = browser()

        vm.receive(receipt(vm, guest, "CHAT_ACK", one, proofBy = null).copy(sourceTransport = "WEB PORTAL"))
        vm.receive(receipt(vm, guest, "CHAT_READ", one, proofBy = null).copy(sourceTransport = "WEB PORTAL"))

        assertFalse(entry(vm, thread, one).isDelivered)
        assertTrue(queued(vm, one))

        // The guest's own chat still works.
        vm.receive(announce(guest))
        val own = chatWith(vm, guest)
        vm.write(own, "to the guest")
        val id = own(vm, own, "to the guest").id
        vm.receive(receipt(vm, guest, "CHAT_ACK", id, proofBy = null).copy(sourceTransport = "WEB PORTAL"))
        assertTrue(entry(vm, own, id).isDelivered)
    }

    @Test
    fun nobodysReceiptDropsAQueuedChange() {
        val vm = tapped()
        val (b, thread) = knownContact(vm)
        vm.write(thread, "one")
        vm.selectThread(thread)
        vm.unsendMessage(own(vm, thread, "one").id)
        settle()
        val change = vm.getPendingDtnPacketsSnapshot().single { it.type == "MSG_CHANGE" }.packetId

        vm.receive(receipt(vm, phone(), "CHAT_ACK", change, proofBy = null))
        vm.receive(receipt(vm, b, "CHAT_ACK", change))

        assertTrue(queued(vm, change))
    }

    @Test
    fun aGroupProofDoesNotStopAnotherMembersPlainReceipts() {
        val vm = tapped()
        val b = phone()
        val c = phone()
        val key = TacticalE2eeManager.generateGroupAesKeyBase64()
        group(vm, "g1", key, b, c)
        vm.sendMessageInThread("group_g1", "one")
        vm.sendMessageInThread("group_g1", "two")
        idle()
        val one = own(vm, "group_g1", "one").id
        val two = own(vm, "group_g1", "two").id
        val mac = Mac.getInstance("HmacSHA256").apply {
            init(SecretKeySpec(android.util.Base64.decode(key, android.util.Base64.DEFAULT), "HmacSHA256"))
        }
        // The group's proof: this phone has no key of B, so it takes that one for them.
        val text = "PM_RCPT_G1|CHAT_ACK|g1|$one|${PeerKeyPolicy.idHex(b.id)}|${vm.hashSent(one)}"
        val proof = hex(mac.doFinal(text.toByteArray()).copyOf(16))
        val made = receipt(vm, b, "CHAT_ACK", one, proofBy = null)

        vm.receive(made.copy(packetId = made.packetId + "_p$proof"))
        vm.receive(receipt(vm, b, "CHAT_ACK", two, proofBy = null))

        assertTrue(entry(vm, "group_g1", one).isDelivered)
        assertTrue(entry(vm, "group_g1", two).isDelivered)
    }

    @Test
    fun whatAContactProvedIsForgottenWithTheChatAndByTheDuressWipe() {
        val vm = tapped()
        val (b, thread) = knownContact(vm)
        val (c, otherThread) = knownContact(vm)
        vm.receive(privately(vm, b, unsend("x")), privately(vm, c, unsend("y")))
        fun flags() = saved().all.keys.filter { it.startsWith("receipt_proof_") }
        assertEquals(2, flags().size)

        vm.deleteChatThread(thread)
        assertEquals(1, flags().size)

        vm.prefs.wipeSensitiveVaultForDuress()
        assertEquals(emptyList<String>(), flags())
    }

    // --- Unsending a file -----------------------------------------------------------------------

    /** A file that [from] sends to this phone: the text of its offer, and its chunks. */
    private fun fileFrom(vm: MeshViewModel, from: Phone, bytes: ByteArray): Pair<String, List<WireMeshPacket>> {
        val offer = FileOffer("plan.pdf", "application/pdf", bytes.size.toLong(), 1024, FileCrypto.newKey())
        val chunks = ChunkedFileTransferManager(app()).startOutboundTransfer(
            offer.transferId, "x", vm.uiState.value.localNodeId, offer.name, offer.mime, bytes, 1024, offer.key
        ).map { it.copy(srcNodeId = from.id, srcCallsign = "Alpha") }
        return FileCrypto.offerText("A file", offer) to chunks
    }

    @Test
    fun unsendingAFileStopsItAndRemovesIt() {
        val vm = tapped()
        val (_, thread) = knownContact(vm)
        // A file goes only to someone nearby, and this contact's packets name no radio.
        vm.toggleInternetEnabled(false)
        vm.sendFileAttachment(thread, "plan.pdf", "application/pdf", ByteArray(60_000) { (it % 251).toByte() })
        settle(ms = 300)
        val file = vm.persistentChatManager.getPacketsForThread(thread).single()
        assertTrue(File(app().filesDir, file.attachmentPath).exists())
        vm.retrySendChatPacket(file)
        settle(ms = 100)
        vm.selectThread(thread)

        vm.unsendMessage(file.id)
        val mark = wire.size
        settle(ms = 4_000)

        assertEquals(0, wire.toList().drop(mark).count { it.type == "FILE_CHUNK" })
        assertEquals(emptyList<String>(), vm.getPendingDtnPacketsSnapshot().filter { it.type == "E2EE_DM" }.map { it.packetId })
        assertFalse(File(app().filesDir, file.attachmentPath).exists())
    }

    @Test
    fun anUnsentFileIsRemovedFromTheRecipient() {
        val vm = tapped()
        val (b, thread) = knownContact(vm)
        val (offerText, chunks) = fileFrom(vm, b, ByteArray(3_000) { 9 })
        vm.receive(dm(vm, b, offerText, id = "f1"))
        chunks.forEach { vm.receive(it) }
        val path = entry(vm, thread, "f1").attachmentPath
        assertTrue(File(app().filesDir, path).exists())

        vm.receive(privately(vm, b, unsend("f1")))

        assertFalse(File(app().filesDir, path).exists())
    }

    @Test
    fun aSharedFileStaysAndARunningOneStops() {
        val vm = tapped()
        val (b, thread) = knownContact(vm)
        val bytes = ByteArray(3_000) { 5 }
        val (first, firstChunks) = fileFrom(vm, b, bytes)
        vm.receive(dm(vm, b, first, id = "f1"))
        firstChunks.forEach { vm.receive(it) }
        val (second, secondChunks) = fileFrom(vm, b, bytes)
        vm.receive(dm(vm, b, second, id = "f2"))
        secondChunks.forEach { vm.receive(it) }
        val path = entry(vm, thread, "f1").attachmentPath

        vm.receive(privately(vm, b, unsend("f1")))
        assertTrue("another entry has the same file", File(app().filesDir, path).exists())

        val (third, thirdChunks) = fileFrom(vm, b, ByteArray(3_000) { 6 })
        vm.receive(dm(vm, b, third, id = "f3"))
        vm.receive(thirdChunks.first())
        vm.receive(privately(vm, b, unsend("f3")))
        thirdChunks.drop(1).forEach { vm.receive(it) }

        assertEquals("", entry(vm, thread, "f3").attachmentPath)
        assertEquals(emptySet<String>(), vm.chunkedFileTransferManager.transfers.value.values
            .filter { it.entryId == "f3" }.map { it.transferId }.toSet())
    }

    // --- Smaller rules --------------------------------------------------------------------------

    @Test
    fun typedTextThatStartsLikeAChangeStaysAMessage() {
        val vm = tapped()
        val (b, thread) = knownContact(vm)
        val typed = marker + unsend("m1")

        val sent = vm.write(thread, typed)
        vm.sendMessageInThread("channel_primary", typed)
        idle()

        assertEquals(1, vm.contents(thread).size)
        assertTrue(vm.contents(thread).single().endsWith(typed))
        assertFalse(opens(vm, b, sent.first())!!.startsWith(marker))
        assertTrue(vm.contents("channel_primary").any { it.endsWith(typed) })
        assertTrue(wire.none { it.type == "CHAT" && it.payload.startsWith(marker) })
    }

    @Test
    fun ownEditsAndUnsendsAreBackedUp() {
        val vm = tapped()
        val (_, thread) = knownContact(vm)
        vm.write(thread, "one")
        val one = own(vm, thread, "one").id
        vm.selectThread(thread)
        vm.prefs.claimedUsername = "tester"
        fun scheduled(change: () -> Unit): Boolean {
            vm._uiState.update { it.copy(isInternetEnabled = true) }
            vm.backupSyncJob = null
            change()
            val job = vm.backupSyncJob
            job?.cancel()
            vm._uiState.update { it.copy(isInternetEnabled = false) }
            return job != null
        }

        assertTrue(scheduled { vm.sendEditedMessage(thread, one, "two") })
        assertTrue(scheduled { vm.unsendMessage(one) })
    }

    @Test
    fun aPrivateChangeIsHandedOnlyWhereItsMessageGoes() {
        val vm = tapped()
        val (b, thread) = knownContact(vm)
        vm.write(thread, "one")
        vm.selectThread(thread)
        vm.unsendMessage(own(vm, thread, "one").id)
        settle()
        wire.clear()

        vm.flushPendingDtnPacketsToPeer(phone().id)
        settle()

        assertEquals(emptyList<String>(), wire.toList().filter { it.type == "MSG_CHANGE" }.map { it.packetId })
    }

    @Test
    fun anUnsentMessageDoesNotComeBack() {
        var vm = tapped()
        val (b, thread) = knownContact(vm)
        val original = dm(vm, b, "regret", id = "m1")
        vm.receive(original)
        vm.receive(privately(vm, b, unsend("m1")))
        vm.selectThread("channel_primary")

        // A restart forgets which packets were seen, and a courier still has the message.
        DoubleRatchetEngine.clearAllSessions()
        vm = tapped()
        vm.receive(dm(vm, b, "regret", id = "m1"))

        assertEquals(listOf("[Message unsent]"), vm.contents(thread))
        assertEquals(0, vm.uiState.value.conversations.single { it.threadId == thread }.unreadCount)
    }

    @Test
    fun aChangeReachesAMessageThatIsOnlyInTheDatabase() {
        val vm = tapped()
        val (b, thread) = knownContact(vm)
        vm.receive(dm(vm, b, "oldest", id = "m1"))
        repeat(210) { vm.oldMessage(thread, "filler $it") }
        val later = newViewModel()

        later.receive(privately(later, b, edit("m1", "changed")))

        assertEquals("changed", later.persistentChatManager.allEntries(thread).single { it.id == "m1" }.content)
    }

    // --- Receipts -------------------------------------------------------------------------------

    @Test
    fun receiptsOfThisPhoneCarryAProof() {
        val vm = tapped()
        val (b, _) = knownContact(vm)
        wire.clear()

        val sent = dm(vm, b, "hello", id = "m1")
        vm.receive(sent)

        val ack = wire.first { it.type == "CHAT_ACK" }
        val key = TacticalE2eeManager.computeEcdhSharedSecret(b.keys.privateKeyBase64, vm.prefs.ecPublicKey)
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }
        val text = "PM_RCPT_V1|CHAT_ACK|m1|${PeerKeyPolicy.idHex(vm.uiState.value.localNodeId)}|${sha256(sent.payload)}"
        val proof = hex(mac.doFinal(text.toByteArray()).copyOf(16))
        assertTrue(ack.packetId, ack.packetId.endsWith("_p$proof"))
        assertEquals("m1", ack.payload)
    }

    @Test
    fun onlyTheRecipientMarksAMessageAsRead() {
        val vm = tapped()
        val (b, thread) = knownContact(vm)
        val c = phone()
        vm.receive(announce(c))
        vm.write(thread, "one")
        vm.write(thread, "two")
        val one = own(vm, thread, "one").id
        val two = own(vm, thread, "two").id

        vm.receive(receipt(vm, b, "CHAT_ACK", one))
        assertTrue(entry(vm, thread, one).isDelivered)

        // The third phone knows the ID and the message ID, not the key of either end.
        vm.receive(receipt(vm, c, "CHAT_READ", two, srcId = b.id, proofBy = c))
        vm.receive(receipt(vm, c, "CHAT_READ", two, srcId = b.id, proofBy = null))
        vm.receive(receipt(vm, c, "CHAT_ACK", two, srcId = b.id, proofBy = null))
        vm.receive(receipt(vm, c, "CHAT_READ", two, proofBy = c))

        assertFalse(entry(vm, thread, two).isDelivered)
        assertNotEquals("READ", entry(vm, thread, two).deliveryStatus)

        vm.receive(receipt(vm, b, "CHAT_READ", two))
        assertEquals("READ", entry(vm, thread, two).deliveryStatus)
    }

    @Test
    fun aContactOn249StillConfirmsDelivery() {
        val vm = tapped()
        val (b, thread) = knownContact(vm)
        vm.write(thread, "one")
        val one = own(vm, thread, "one").id

        vm.receive(receipt(vm, b, "CHAT_ACK", one, proofBy = null))

        assertTrue(entry(vm, thread, one).isDelivered)
    }

    // --- Groups ---------------------------------------------------------------------------------

    @Test
    fun aGroupMessageIsChangedByItsAuthorOnly() {
        val vm = tapped()
        val b = phone()
        val c = phone()
        val outsider = phone()
        val key = TacticalE2eeManager.generateGroupAesKeyBase64()
        group(vm, "g1", key, b, c)
        vm.receive(toGroup(key, b, "of b", type = "GROUP_CHAT", id = "m1"))
        fun change(from: Phone, json: JSONObject, srcId: String = from.id) =
            vm.receive(toGroup(key, from, marker + json, srcId = srcId))

        change(c, edit("m1", "forged").signed(c, "g1"))
        change(c, edit("m1", "forged").signed(c, "g1", by = b.id), srcId = b.id)
        change(c, unsend("m1").signed(c, "g1"))
        change(b, edit("m1", "unsigned"))
        change(b, edit("m1", "other group").signed(b, "g2"))
        change(outsider, react("m1", "👎").signed(outsider, "g1"))
        val reaction = react("m1", "👍").signed(b, "g1")
        change(c, reaction)
        vm.receive(packet(b, "MSG_UNSEND", "m1", dst = "ALL"))

        assertEquals("of b", entry(vm, "group_g1", "m1").content)
        assertFalse(entry(vm, "group_g1", "m1").isUnsent)
        assertTrue(entry(vm, "group_g1", "m1").reactions.isEmpty())

        change(c, react("m1", "✅").signed(c, "g1"))
        change(b, edit("m1", "new").signed(b, "g1"))

        assertEquals("new", entry(vm, "group_g1", "m1").content)
        assertEquals(1, entry(vm, "group_g1", "m1").reactions.getValue("✅").size)
        assertEquals(listOf("new"), vm.contents("group_g1"))

        change(b, unsend("m1").signed(b, "g1"))
        assertTrue(entry(vm, "group_g1", "m1").isUnsent)
    }

    // --- Public channel and app-written entries -------------------------------------------------

    @Test
    fun aPublicChangeNeedsTheAuthorsSignature() {
        val vm = tapped()
        val b = phone()
        val c = phone()
        vm.receive(announce(b), announce(c))
        vm.receive(packet(b, "CHAT", "public", id = "p1"))
        val old = JSONObject().put("targetId", "p1").put("threadId", "channel_primary").put("content", "forged")

        vm.receive(packet(b, "MSG_EDIT", old.toString()), packet(b, "MSG_UNSEND", "p1"))
        vm.receive(inPublic(c, edit("p1", "forged").signed(c, "ALL")))
        vm.receive(inPublic(c, unsend("p1").signed(c, "ALL", by = b.id), srcId = b.id))
        vm.receive(inPublic(b, unsend("p1")))

        assertEquals("public", entry(vm, "channel_primary", "p1").content)
        assertFalse(entry(vm, "channel_primary", "p1").isUnsent)

        vm.receive(inPublic(b, edit("p1", "corrected").signed(b, "ALL")))
        assertEquals("corrected", entry(vm, "channel_primary", "p1").content)
        vm.receive(inPublic(b, unsend("p1").signed(b, "ALL")))
        assertTrue(entry(vm, "channel_primary", "p1").isUnsent)
    }

    @Test
    fun sosAndAppWrittenEntriesAreNotEdited() {
        val vm = tapped()
        val (b, thread) = knownContact(vm)
        val c = phone()
        vm.receive(announce(c))
        val alarm = sos(b)
        vm.receive(alarm)
        val before = entry(vm, "channel_primary", alarm.packetId).content

        vm.receive(inPublic(b, edit(alarm.packetId, "all fine").signed(b, "ALL")))
        vm.receive(inPublic(c, unsend(alarm.packetId).signed(c, "ALL")))

        assertEquals(before, entry(vm, "channel_primary", alarm.packetId).content)
        assertFalse(entry(vm, "channel_primary", alarm.packetId).isUnsent)

        vm.persistentChatManager.savePacket(
            thread,
            MeshPacket(
                id = "call1", sourceId = b.id, destId = vm.uiState.value.localNodeId, sourceCallsign = "Alpha",
                type = PacketType.TEXT, content = "Missed call", hops = 0, rawHexBadge = "[VOICE CALL]", isIncoming = true
            )
        )
        vm.receive(privately(vm, b, edit("call1", "forged")), privately(vm, b, unsend("call1")))
        assertEquals("Missed call", entry(vm, thread, "call1").content)

        vm.receive(dm(vm, b, "a text", id = "m1"))
        vm.receive(privately(vm, b, edit("m1", "[[PM_IMAGE]]:abc")))
        assertEquals("a text", entry(vm, thread, "m1").content)
    }

    @Test
    fun ownFileAndSosEntriesCannotBeEdited() {
        val vm = tapped()
        val (_, thread) = knownContact(vm)
        vm.toggleInternetEnabled(false)
        vm.sendFileAttachment(thread, "plan.pdf", "application/pdf", ByteArray(100))
        settle({ vm.contents(thread).isNotEmpty() })
        val file = vm.persistentChatManager.getPacketsForThread(thread).single()
        vm.persistentChatManager.savePacket(
            "channel_primary",
            file.copy(id = "s1", type = PacketType.SOS, content = "MAYDAY", rawHexBadge = "[s1 | SOS]", attachmentName = "", destId = "ALL")
        )
        wire.clear()

        vm.sendEditedMessage(thread, file.id, "a text")
        vm.sendEditedMessage("channel_primary", "s1", "all fine")
        settle()

        assertEquals(file.content, entry(vm, thread, file.id).content)
        assertEquals("MAYDAY", entry(vm, "channel_primary", "s1").content)
        assertTrue(wire.none { it.type == "MSG_CHANGE" || it.type == "MSG_EDIT" })

        vm.selectThread(thread)
        vm.unsendMessage(file.id)
        settle()
        assertTrue(entry(vm, thread, file.id).isUnsent)
        assertFalse("the name of the file stays private", heard(vm).contains("plan.pdf"))
    }

    // --- Sending --------------------------------------------------------------------------------

    @Test
    fun aChangeWaitsForTheKey() {
        val vm = tapped()
        val b = phone()
        val thread = "dm_" + b.id
        vm.oldMessage(thread, "sent before")
        val id = own(vm, thread, "sent before").id

        vm.sendEditedMessage(thread, id, "SECONDPLACE")
        settle()

        assertEquals("SECONDPLACE", entry(vm, thread, id).content)
        assertFalse(heard(vm).contains("SECONDPLACE"))
        assertTrue(wire.none { it.type == "MSG_CHANGE" })

        vm.receive(announce(b))
        settle({ wire.any { it.type == "MSG_CHANGE" } })

        val sent = wire.first { it.type == "MSG_CHANGE" }
        assertEquals("SECONDPLACE", JSONObject(opens(vm, b, sent)!!.removePrefix(marker)).getString("text"))
        assertEquals("the chat got its short name with the key", "SECONDPLACE", entry(vm, chatWith(vm, b), id).content)
        assertTrue(vm.uiState.value.pendingChangeIds.isEmpty())
        assertFalse(heard(vm).contains("SECONDPLACE"))
    }

    @Test
    fun anUnsentMessageIsNotSentAgain() {
        val vm = tapped()
        val b = phone()
        val thread = "dm_" + b.id
        vm.write(thread, "regret")
        val id = own(vm, thread, "regret").id
        vm.selectThread(thread)

        vm.unsendMessage(id)
        vm.receive(announce(b))
        vm.retrySendChatPacket(entry(vm, chatWith(vm, b), id))
        settle()

        assertTrue(wire.none { it.type == "E2EE_DM" && it.packetId == id })
        assertTrue(vm.getPendingDtnPacketsSnapshot().none { it.packetId == id })
    }

    /** What this phone sends is what another phone of this release accepts. */
    @Test
    fun whatTheAuthorSendsIsWhatTheRecipientApplies() {
        var vm = tapped()
        val (b, thread) = knownContact(vm)
        val key = TacticalE2eeManager.generateGroupAesKeyBase64()
        group(vm, "g1", key, b)
        val a = Phone(E2eeKeyPair(vm.prefs.ecPrivateKey, vm.prefs.ecPublicKey, "fp"))
        assertEquals(a.id, vm.uiState.value.localNodeId)

        vm.write(thread, "private")
        val privateId = own(vm, thread, "private").id
        vm.sendMessageInThread("group_g1", "in the group")
        vm.sendMessageInThread("channel_primary", "to all")
        idle()
        val groupId = own(vm, "group_g1", "in the group").id
        val publicId = own(vm, "channel_primary", "to all").id
        val publicMessage = wire.first { it.type == "CHAT" && it.packetId == publicId }
        wire.clear()

        vm.sendEditedMessage(thread, privateId, "private, changed")
        vm.sendEditedMessage("group_g1", groupId, "in the group, changed")
        vm.sendEditedMessage("channel_primary", publicId, "to all, changed")
        settle()
        val changes = wire.filter { it.type == "MSG_CHANGE" }.distinctBy { it.packetId }
        assertEquals(3, changes.size)
        val privateText = opens(vm, b, changes[0])!!

        vm = anotherPhone(vm)
        vm.receive(announce(a))
        group(vm, "g1", key, a)
        val chat = "dm_" + vm.prefs.peerIds.uiIdOf(a.id)
        vm.receive(dm(vm, a, "private", id = privateId))
        vm.receive(toGroup(key, a, "in the group", type = "GROUP_CHAT", id = groupId))
        vm.receive(publicMessage)

        vm.receive(dm(vm, a, privateText, id = changes[0].packetId).copy(type = "MSG_CHANGE"))
        vm.receive(changes[1], changes[2])

        assertEquals("private, changed", entry(vm, chat, privateId).content)
        assertEquals("in the group, changed", entry(vm, "group_g1", groupId).content)
        assertEquals("to all, changed", entry(vm, "channel_primary", publicId).content)
    }

    @Test
    fun aChangeIsCarriedAndRelayedLikeAMessage() {
        val vm = tapped()
        val (_, thread) = knownContact(vm)
        vm.write(thread, "first")
        val id = own(vm, thread, "first").id

        vm.sendEditedMessage(thread, id, "second")
        settle()

        assertTrue(vm.getPendingDtnPacketsSnapshot().any { it.type == "MSG_CHANGE" })
        val me = vm.uiState.value.localNodeId
        val forOthers = WireMeshPacket(
            packetId = "chg_far", srcNodeId = phone().id, srcCallsign = "Alpha", dstNodeId = phone().id,
            type = "MSG_CHANGE", payload = "x", ttl = 5
        )
        assertNotNull(vm.buildRelayedPacketIfEligible(forOthers, me))
        assertNull(vm.buildRelayedPacketIfEligible(forOthers.copy(packetId = "chg_mine", dstNodeId = me), me))
    }

    @Test
    fun nobodysCustodyAckDropsOrMarksAMessage() {
        val vm = tapped()
        val (_, thread) = knownContact(vm)
        vm.write(thread, "first")
        val id = own(vm, thread, "first").id
        val c = phone()

        vm.receive(packet(c, "DTN_CUSTODY_ACK", id, dst = vm.uiState.value.localNodeId))

        assertTrue(vm.getPendingDtnPacketsSnapshot().any { it.packetId == id })
        assertNotEquals("RELAYED", entry(vm, thread, id).deliveryStatus)
    }

    @Test
    fun typingShowsInTheSendersOwnChatOnly() {
        val vm = tapped()
        val (b, thread) = knownContact(vm)
        val (c, otherThread) = knownContact(vm)
        val me = vm.uiState.value.localNodeId

        // What 2.4.9 sends names the chat as the sender sees it.
        vm.receive(packet(b, "TYPING_START", "dm_$me", dst = me))
        assertNotNull(vm.uiState.value.typingPeersByThread[thread])

        vm.receive(packet(c, "TYPING_START", thread, dst = me))
        vm.receive(packet(b, "TYPING_STOP", "dm_$me", dst = me))
        assertNull("a stranger does not type in another chat", vm.uiState.value.typingPeersByThread[thread])
        assertNotNull(vm.uiState.value.typingPeersByThread[otherThread])
    }
}

/** What the bubble of a message offers and says. */
@RunWith(RobolectricTestRunner::class)
class MessageChangeBubbleTest {

    @get:Rule
    val compose = createComposeRule()

    private fun own(id: String, content: String) = MeshPacket(
        id = id, sourceId = "0xA1B2", destId = "0xF0E1", sourceCallsign = "Alpha", type = PacketType.TEXT,
        content = content, hops = 0, rawHexBadge = "[$id | 0xA1B2->0xF0E1 | DOUBLE RATCHET PMDR3 FS + AES-256-GCM]",
        isIncoming = false
    )

    private fun show(packet: MeshPacket) = compose.setContent {
        PulseMeshTheme { MessageBubble(packet = packet) }
    }

    @Test
    fun anOwnTextOffersEdit() {
        show(own("t1", "hello"))
        compose.onNodeWithTag("bubble_t1").performClick()
        compose.onNodeWithTag("bubble_edit_btn_t1").assertExists()
        compose.onNodeWithTag("bubble_change_note_t1").assertDoesNotExist()
    }

    @Test
    fun anOwnFileOffersNoEdit() {
        show(own("f1", "[[PM_FILE]]:plan.pdf (100B)").copy(attachmentName = "plan.pdf", attachmentSizeBytes = 100L))
        compose.onNodeWithTag("bubble_f1").performClick()
        compose.onNodeWithTag("bubble_edit_btn_f1").assertDoesNotExist()
        compose.onNodeWithTag("bubble_unsend_btn_f1").assertExists()
    }

    @Test
    fun anEditedMessageSaysWhoStillSeesTheOldText() {
        show(own("e1", "hello").copy(editedAtMs = 1L))
        compose.onNodeWithTag("bubble_change_note_e1").assertExists()
    }
}
