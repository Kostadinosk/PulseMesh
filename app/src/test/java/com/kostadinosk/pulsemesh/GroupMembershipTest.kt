// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.util.Base64
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.kostadinosk.pulsemesh.crypto.DoubleRatchetEngine
import com.kostadinosk.pulsemesh.crypto.E2eeKeyPair
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.model.GroupMember
import com.kostadinosk.pulsemesh.model.GroupRequest
import com.kostadinosk.pulsemesh.model.GroupState
import com.kostadinosk.pulsemesh.model.MeshGroup
import com.kostadinosk.pulsemesh.service.PeerKeyPolicy
import com.kostadinosk.pulsemesh.ui.screens.chat.GroupLeaveCard
import com.kostadinosk.pulsemesh.ui.screens.chat.GroupRequestCard
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import com.kostadinosk.pulsemesh.util.QrPairingAction
import com.kostadinosk.pulsemesh.viewmodel.MeshViewModel
import com.kostadinosk.pulsemesh.viewmodel.acceptGroupRequest
import com.kostadinosk.pulsemesh.viewmodel.declineGroupRequest
import com.kostadinosk.pulsemesh.viewmodel.keepGroupMember
import com.kostadinosk.pulsemesh.viewmodel.noteGroupCodeShown
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Only members can change a group. A third phone hears every packet, so it knows the group's ID, its name and the
 * IDs of its members, and can send what it likes under any of them.
 */
@RunWith(RobolectricTestRunner::class)
class GroupMembershipTest : PeerIdentityTestBase() {

    @get:Rule
    val compose = createComposeRule()

    private var seq = 0

    // --- Helpers --------------------------------------------------------------------------------

    private fun newKey() = TacticalE2eeManager.generateGroupAesKeyBase64()

    private fun hexId(p: Phone) = PeerKeyPolicy.idHex(p.id)

    private fun myId(vm: MeshViewModel) = vm.uiState.value.localNodeId

    private fun myHex(vm: MeshViewModel) = PeerKeyPolicy.idHex(myId(vm))

    private fun ends(id: String) = PeerKeyPolicy.idHex(id).takeLast(4)

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

    /** A contact the user has written to. */
    private fun contact(vm: MeshViewModel, p: Phone = phone()): Phone {
        vm.receive(announce(p))
        vm.write("dm_" + vm.prefs.peerIds.uiIdOf(p.id), "hello")
        return p
    }

    private fun wrapFor(from: Phone, pk: String, key: String) =
        TacticalE2eeManager.wrapGroupKeyForMember(key, from.keys.privateKeyBase64, pk)!!

    /** The proof of 2.5.0 for one member (see docs/PROTOCOL.md section 10). */
    private fun tag(from: Phone, pk: String, kind: String, gid: String, to: String, name: String, state: GroupState): String =
        mac(from.keys.privateKeyBase64, pk, textOf(kind, gid, hexId(from), to, name, state))

    private fun textOf(kind: String, gid: String, from: String, to: String, name: String, state: GroupState): String {
        val key = state.keys.firstOrNull()
        val hash = key?.let { hex(MessageDigest.getInstance("SHA-256").digest(Base64.decode(it.text, Base64.DEFAULT))) }.orEmpty()
        return JSONArray(
            listOf(
                "PM_GROUP_V3", kind, gid, from, to, name, state.membersText(), state.nameNumber, key?.number ?: 0,
                key?.maker.orEmpty(), hash
            )
        ).toString()
    }

    private fun mac(privateKey: String, pk: String, text: String): String {
        val secret = TacticalE2eeManager.computeEcdhSharedSecret(privateKey, pk)
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(secret, "HmacSHA256")) }
        return Base64.encodeToString(mac.doFinal(text.toByteArray()).copyOf(16), Base64.NO_WRAP)
    }

    /** The block of [state] with the tag for this phone. With [isForAll], the others have a place without one. */
    private fun blockFor(
        vm: MeshViewModel, from: Phone, kind: String, gid: String, name: String, state: GroupState, isForAll: Boolean,
        me: String = myHex(vm)
    ): JSONObject {
        val mine = tag(from, vm.prefs.ecPublicKey, kind, gid, me, name, state)
        val tags = if (isForAll) state.inFull.map { if (it == me) mine else "" } else listOf(mine)
        val key = state.keys.firstOrNull()
        return JSONObject().put("m", state.membersText()).put("n", state.nameNumber).put("k", key?.number ?: 0)
            .put("w", key?.maker.orEmpty()).put("t", JSONArray(tags))
    }

    /** What [from] has after a change to exactly [members] and this phone. Before it, [from] had [base]. */
    private fun changed(
        vm: MeshViewModel, from: Phone, key: String, members: List<Phone>, k: Int, name: String = "Team",
        base: GroupState? = group(vm)?.state
    ): GroupState {
        val full = members.map { hexId(it) } + myHex(vm)
        val all = full.fold(base ?: GroupState.of(full, "", name, 1)) { state, id -> state.added(id, hexId(from))!! }
        val left = all.inFull.filter { it !in full }.fold(all) { state, id -> state.removed(id, hexId(from)) }
        val named = if (left.name == name) left else left.copy(name = name, nameNumber = left.nameNumber + 1)
        return named.withGivenKey(key, k, hexId(from))
    }

    /**
     * An invitation or update for this phone. [v] is the number of the key; with null it is one of 2.4.9. [base] is
     * what the sender knew before the change: by default the same as this phone.
     */
    private fun invite(
        vm: MeshViewModel, from: Phone, key: String, members: List<Phone>, v: Int?,
        gid: String = "g1", name: String = "Team", srcId: String = from.id, id: String = "ginv_${gid}_${++seq}",
        base: GroupState? = group(vm, gid)?.state
    ): WireMeshPacket {
        val keys = JSONObject().put(ends(myId(vm)), wrapFor(from, vm.prefs.ecPublicKey, key))
        val full = members.map { hexId(it) } + myHex(vm)
        if (v != null) keys.put("pm3", blockFor(vm, from, "invite", gid, name, changed(vm, from, key, members, v, name, base), true))
        return packet(from, "GROUP_INVITE", TacticalE2eeManager.encryptWithGroupKey("Group $name", key)!!, dst = gid, srcId = srcId, id = id)
            .copy(groupId = gid, groupName = name, memberIdsCsv = full.joinToString(",") { "0x" + it.takeLast(4) },
                encryptedKeysJson = keys.toString())
    }

    /** [state] without a key, for this phone alone. */
    private fun stateOnly(vm: MeshViewModel, from: Phone, state: GroupState, name: String = "Team") =
        stateFor(vm, myHex(vm), from, state, name)

    private fun stateFor(vm: MeshViewModel, me: String, from: Phone, state: GroupState, name: String) =
        packet(from, "GROUP_JOIN", "state", dst = myId(vm), id = "gstate_${++seq}").copy(
            groupId = "g1", groupName = name,
            encryptedKeysJson = JSONObject().put("pm3", blockFor(vm, from, "state", "g1", name, state, false, me)).toString()
        )

    private fun chat(from: Phone, key: String, text: String, gid: String = "g1", id: String = "gmsg_${++seq}", members: String = "") =
        packet(from, "GROUP_CHAT", TacticalE2eeManager.encryptWithGroupKey(text, key)!!, dst = gid, id = id)
            .copy(groupId = gid, groupName = "Team", memberIdsCsv = members)

    /** [from] leaves. Not [isProven]: as 2.4.9 says it. */
    private fun leave(
        vm: MeshViewModel, from: Phone, isProven: Boolean = true, gid: String = "g1", srcId: String = from.id,
        base: GroupState = group(vm, gid)!!.state!!
    ): WireMeshPacket {
        val plain = packet(from, "GROUP_LEAVE", srcId, dst = gid, pk = if (isProven) from.pk else "", srcId = srcId, id = "gleave_${++seq}")
            .copy(groupId = gid, groupName = "Team")
        if (!isProven) return plain
        val out = base.removed(hexId(from), hexId(from)).copy(keys = emptyList())
        return plain.copy(encryptedKeysJson = JSONObject().put("pm3", blockFor(vm, from, "leave", gid, "Team", out, true)).toString())
    }

    private fun group(vm: MeshViewModel, gid: String = "g1") = vm.prefs.loadMeshGroups().firstOrNull { it.groupId == gid }

    private fun keyOf(vm: MeshViewModel, gid: String = "g1") = vm.prefs.getGroupAesKey(gid)

    private fun members(vm: MeshViewModel, gid: String = "g1") = group(vm, gid)!!.memberIds.map { ends(it) }.sorted()

    private fun endsOf(vm: MeshViewModel, vararg phones: Phone) = (phones.map { ends(it.id) } + ends(myId(vm))).sorted()

    private fun requests(vm: MeshViewModel) = vm.uiState.value.groupRequests

    private fun notifications() = shadowOf(
        ApplicationProvider.getApplicationContext<Application>().getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    ).allNotifications.size

    /** A group this phone shares with [a] and [b], both contacts, as 2.5.0 makes it. */
    private fun joined(vm: MeshViewModel, key: String, v: Int = 10): Pair<Phone, Phone> {
        val a = contact(vm)
        val b = contact(vm)
        vm.receive(invite(vm, a, key, listOf(a, b), v))
        assertEquals(key, keyOf(vm))
        return a to b
    }

    private fun assertUnchanged(vm: MeshViewModel, key: String, vararg phones: Phone) {
        assertEquals("key", key, keyOf(vm))
        assertEquals("members", endsOf(vm, *phones), members(vm))
        assertEquals("name", "Team", group(vm)!!.groupName)
    }

    // --- Who may change a group -----------------------------------------------------------------

    @Test
    fun aStrangersInviteWithANewKeyIsIgnored() {
        val vm = newViewModel()
        val key = newKey()
        val (a, b) = joined(vm, key)
        val mallory = phone()
        val evil = newKey()
        vm.receive(announce(mallory))

        vm.receive(invite(vm, mallory, evil, listOf(mallory, a, b), 20))
        vm.receive(invite(vm, mallory, evil, listOf(mallory, a, b), null, name = "Mine"))
        // Under a member's ID, with his own key attached.
        vm.receive(invite(vm, mallory, evil, listOf(mallory, a, b), 30, srcId = a.id))
        vm.receive(invite(vm, mallory, evil, listOf(mallory, a, b), null, srcId = a.id))

        assertUnchanged(vm, key, a, b)
    }

    @Test
    fun aStrangerCannotAddThemselves() {
        val vm = newViewModel()
        val key = newKey()
        val (a, b) = joined(vm, key)
        val mallory = contact(vm)

        // Even a contact who is not a member, and even with the group's real key.
        vm.receive(invite(vm, mallory, key, listOf(mallory, a, b), 20))
        vm.receive(invite(vm, mallory, key, listOf(mallory, a, b), null))
        vm.receive(chat(mallory, key, "hi", members = "${mallory.short},${a.short}"))

        assertUnchanged(vm, key, a, b)
    }

    @Test
    fun aMembersKeyRotationIsAcceptedAlsoAfterARestart() {
        var vm = newViewModel()
        val (a, b) = joined(vm, newKey())
        vm = newViewModel()
        val next = newKey()

        vm.receive(invite(vm, a, next, listOf(a, b), 20, name = "New name"))

        assertEquals(next, keyOf(vm))
        assertEquals("New name", group(vm)!!.groupName)
        vm.receive(chat(b, next, "after the change"))
        assertTrue(vm.contents("group_g1").contains("after the change"))
    }

    @Test
    fun aMemberWhoIsNotAContactCanChangeTheGroup() {
        val vm = newViewModel()
        val a = contact(vm)
        val b = phone()
        vm.receive(invite(vm, a, newKey(), listOf(a, b), 10))
        val next = newKey()

        vm.receive(invite(vm, b, next, listOf(a, b), 20))

        assertEquals(next, keyOf(vm))
    }

    @Test
    fun aKeyThatEndsLikeAMembersIsNotThatMember() {
        val vm = newViewModel()
        val (member, lookAlike) = lookAlikes()
        val a = contact(vm)
        val key = newKey()
        vm.receive(invite(vm, a, key, listOf(a, member), 10))
        // The member was never heard here: the look-alike is first with that ending.
        vm.receive(announce(lookAlike))

        vm.receive(invite(vm, lookAlike, newKey(), listOf(a, lookAlike), 20))
        vm.receive(leave(vm, lookAlike))

        assertUnchanged(vm, key, a, member)
    }

    @Test
    fun aKeyPlantedForABrowserContactsIdCannotChangeTheGroup() {
        val vm = newViewModel()
        val a = contact(vm)
        val web = browser()
        val key = newKey()
        vm.receive(invite(vm, a, key, listOf(a, web), 10))
        val mallory = phone()
        vm.receive(announce(mallory, srcId = web.id))

        vm.receive(invite(vm, mallory, newKey(), listOf(a, web), 20, srcId = web.id))

        assertUnchanged(vm, key, a, web)
    }

    @Test
    fun aReplayedOldInvitationBringsBackNeitherKeyNorMember() {
        var vm = newViewModel()
        val a = contact(vm)
        val b = contact(vm)
        val first = invite(vm, a, newKey(), listOf(a, b), 10)
        vm.receive(first)
        val next = newKey()
        vm.receive(invite(vm, a, next, listOf(a), 20))
        vm = newViewModel()

        vm.receive(first, first.copy(packetId = "again", srcNodeId = b.id))

        assertUnchanged(vm, next, a)
    }

    @Test
    fun aRemovedMemberCannotPutThemselvesBack() {
        var vm = newViewModel()
        val key = newKey()
        val (a, b) = joined(vm, key)
        val next = newKey()
        vm.receive(invite(vm, a, next, listOf(a), 20))
        assertEquals(endsOf(vm, a), members(vm))
        vm = newViewModel()

        vm.receive(invite(vm, b, newKey(), listOf(a, b), 30))
        vm.receive(invite(vm, b, key, listOf(a, b), null))
        vm.receive(leave(vm, b, srcId = a.id))

        assertUnchanged(vm, next, a)
        vm.receive(chat(b, key, "still here"))
        assertFalse(vm.contents("group_g1").contains("still here"))
    }

    @Test
    fun aChangedInvitationIsRefused() {
        val vm = newViewModel()
        val key = newKey()
        val (a, b) = joined(vm, key)
        val update = invite(vm, a, newKey(), listOf(a, b), 20)
        val mallory = phone()

        // What a relaying phone can alter: name, member list, numbers and the wrapped key.
        vm.receive(update.copy(packetId = "n", groupName = "Mine"))
        val blocks = JSONObject(update.encryptedKeysJson)
        val v3 = blocks.getJSONObject("pm3")
        v3.put("m", v3.getString("m") + "," + hexId(mallory)).put("t", v3.getJSONArray("t").put(""))
        vm.receive(update.copy(packetId = "m", encryptedKeysJson = blocks.toString()))
        val later = JSONObject(update.encryptedKeysJson)
        later.getJSONObject("pm3").put("k", 99)
        vm.receive(update.copy(packetId = "v", encryptedKeysJson = later.toString()))
        val old = JSONObject(update.encryptedKeysJson).put(ends(myId(vm)), wrapFor(a, vm.prefs.ecPublicKey, newKey()))
        vm.receive(update.copy(packetId = "k", encryptedKeysJson = old.toString()))
        // Without the new block it is an invitation of 2.4.9, which changes nothing here.
        val stripped = JSONObject(update.encryptedKeysJson).apply { remove("pm3") }
        vm.receive(update.copy(packetId = "s", encryptedKeysJson = stripped.toString()))

        assertUnchanged(vm, key, a, b)
    }

    @Test
    fun anInvitationOf249ChangesNothingInAGroupThatIsHere() {
        val vm = newViewModel()
        val key = newKey()
        val (a, b) = joined(vm, key)

        vm.receive(invite(vm, a, newKey(), listOf(a), null, name = "Other"))

        assertUnchanged(vm, key, a, b)
    }

    @Test
    fun aMissingKeyComesFromAMemberOnly() {
        val vm = newViewModel()
        val a = contact(vm)
        val mallory = contact(vm)
        vm.prefs.saveMeshGroups(listOf(MeshGroup("g1", "Team", listOf(a.short, myId(vm)))))
        val key = newKey()

        vm.receive(invite(vm, mallory, newKey(), listOf(a), null))
        assertNull(keyOf(vm))
        // It waits like every invitation of 2.4.9: the key could be that of another of the member's groups.
        vm.receive(invite(vm, a, key, listOf(a), null))
        assertNull(keyOf(vm))
        vm.acceptGroupRequest(requests(vm).single())
        assertEquals(key, keyOf(vm))
        assertEquals(endsOf(vm, a), members(vm))
    }

    @Test
    fun aGroupStoredBy249StaysAndItsMembersCanChangeIt() {
        var vm = newViewModel()
        val a = contact(vm)
        val key = newKey()
        vm.prefs.saveGroupAesKey("g1", key)
        vm.prefs.saveMeshGroups(listOf(MeshGroup("g1", "Team", listOf(a.short, myId(vm)), groupKeyBase64 = key)))
        vm = newViewModel()
        assertUnchanged(vm, key, a)
        val next = newKey()

        vm.receive(invite(vm, a, next, listOf(a), 20))

        assertEquals(next, keyOf(vm))
    }

    @Test
    fun aGroupMessageNeitherMakesNorChangesAGroup() {
        val vm = newViewModel()
        val a = contact(vm)
        vm.receive(chat(a, newKey(), "join us", gid = "g9", members = "${a.short},0x${ends(myId(vm))}"))

        assertNull(group(vm, "g9"))
        assertTrue(vm.contents("group_g9").isEmpty())
        assertTrue(requests(vm).isEmpty())
    }

    @Test
    fun anUnreadableGroupMessageIsNotStoredAndOneNoticeIsShown() {
        val vm = newViewModel()
        val (a, _) = joined(vm, newKey())
        val before = vm.contents("group_g1")

        vm.receive(chat(a, newKey(), "one"))
        vm.receive(chat(a, newKey(), "two"))
        vm.receive(chat(a, newKey(), "three").copy(payload = "in the clear"))

        val added = vm.contents("group_g1") - before.toSet()
        assertEquals(added.toString(), 1, added.size)
        assertFalse(added.toString(), added.single().contains("Decryption Failed") || added.single().contains("in the clear"))
    }

    @Test
    fun aMessageThatCannotBeReadYetIsNotConfirmedAndIsReadWhenTheKeyArrives() {
        val vm = newViewModel()
        val wire = mutableListOf<WireMeshPacket>()
        vm.packetTapForTest = { wire += it }
        val (a, b) = joined(vm, newKey())
        val next = newKey()
        val early = chat(a, next, "with the new key")
        wire.clear()

        vm.receive(early, early)
        assertTrue(wire.map { it.type }.toString(), wire.none { it.type == "CHAT_ACK" })

        vm.receive(invite(vm, a, next, listOf(a, b), 20), early)
        assertTrue(vm.contents("group_g1").contains("with the new key"))
    }

    @Test
    fun aNewKeyIsNotWrappedForAnAnnouncedKeyThatProvesNothing() {
        val vm = newViewModel()
        val a = contact(vm)
        val b = phone()
        vm.receive(invite(vm, a, newKey(), listOf(a, b), 10))
        // Before this phone has heard B, someone announces a key of their own for B's ID.
        val mallory = phone()
        vm.receive(announce(mallory, srcId = b.id))

        vm.rotateGroupKeyById("g1")
        idle()

        assertFalse(JSONObject(sentInvite(vm, "g1").encryptedKeysJson).has(ends(b.id)))
    }

    @Test
    fun aNewKeyIsNotWrappedForAPausedMember() {
        val vm = newViewModel()
        val a = contact(vm)
        val b = contact(vm)
        vm.receive(invite(vm, a, newKey(), listOf(a, b), 10))
        // A name that meant a verified contact now means B.
        val bob = contact(vm)
        fun claim(p: Phone, at: Long) = TacticalE2eeManager.signUsernameClaim(
            com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord("bob", "bob", p.id, p.pk, "", claimedAt = at), p.keys.privateKeyBase64
        )
        assertTrue(vm.prefs.saveUsernameClaim(claim(bob, 1_000L)))
        assertTrue(vm.prefs.acceptChangedPeerPublicKey(bob.id, bob.pk))
        assertTrue(vm.prefs.saveUsernameClaim(claim(b, 2_000L)))

        vm.rotateGroupKeyById("g1")
        idle()

        val blocks = JSONObject(sentInvite(vm, "g1").encryptedKeysJson)
        assertTrue(blocks.has(ends(a.id)))
        assertFalse(blocks.has(ends(b.id)))
    }

    // --- Leaving --------------------------------------------------------------------------------

    @Test
    fun onlyTheMemberCanSayThatTheyLeft() {
        val vm = newViewModel()
        val key = newKey()
        val (a, b) = joined(vm, key)
        val mallory = phone()

        vm.receive(leave(vm, a, isProven = false))
        vm.receive(leave(vm, mallory, srcId = a.id))
        vm.receive(leave(vm, b, srcId = a.id))
        assertUnchanged(vm, key, a, b)

        vm.receive(leave(vm, a))
        assertEquals(endsOf(vm, b), members(vm))
    }

    // --- Invitations from others ----------------------------------------------------------------

    @Test
    fun aContactsInvitationJoins() {
        val vm = newViewModel()
        val (a, b) = joined(vm, newKey())

        assertEquals(endsOf(vm, a, b), members(vm))
        assertTrue(requests(vm).isEmpty())
        assertTrue(vm.uiState.value.conversations.any { it.threadId == "group_g1" })
    }

    @Test
    fun aStrangersInvitationWaitsUntilTheUserAccepts() {
        for (v in listOf<Int?>(null, 10)) {
            setUp()
            var vm = newViewModel()
            vm.persistentChatManager.wipeAllHistoryForDuress()
            val s = phone()
            val key = newKey()
            val before = notifications()

            vm.receive(invite(vm, s, key, listOf(s), v))
            vm.receive(chat(s, key, "buy now"))

            assertNull(group(vm))
            assertNull(keyOf(vm))
            assertTrue(vm.contents("group_g1").isEmpty())
            assertFalse(vm.uiState.value.conversations.any { it.threadId == "group_g1" })
            assertEquals(before, notifications())
            vm = newViewModel()
            val request = requests(vm).single()
            assertEquals(hexId(s), request.senderId)

            vm.acceptGroupRequest(request)

            assertEquals(key, keyOf(vm))
            assertTrue(requests(vm).isEmpty())
            vm.receive(chat(s, key, "welcome"))
            assertTrue(vm.contents("group_g1").contains("welcome"))
        }
    }

    @Test
    fun anInvitationThatDoesNotOpenWithItsSendersKeyIsNothing() {
        val vm = newViewModel()
        val a = contact(vm)
        val mallory = phone()

        vm.receive(invite(vm, mallory, newKey(), listOf(a), 10, srcId = a.id))
        vm.receive(invite(vm, mallory, newKey(), listOf(a), null, srcId = a.id))

        assertNull(group(vm))
        assertTrue(requests(vm).isEmpty())
    }

    @Test
    fun aDeclinedInvitationStaysAway() {
        var vm = newViewModel()
        val s = phone()
        val asked = invite(vm, s, newKey(), listOf(s), 10)
        vm.receive(asked)
        vm.declineGroupRequest(requests(vm).single())
        vm = newViewModel()

        vm.receive(asked.copy(packetId = "again"))

        assertTrue(requests(vm).isEmpty())
        assertNull(group(vm))
    }

    @Test
    fun strangersCannotFillTheListOrPushOutAContact() {
        val vm = newViewModel()
        val a = contact(vm)
        vm.receive(invite(vm, a, newKey(), listOf(a), 10))
        val before = group(vm)!!.state!!
        vm.leaveAndDeleteGroup("g1")
        vm.receive(invite(vm, a, newKey(), listOf(a), 11, base = before.removed(myHex(vm), "")))
        assertEquals(1, requests(vm).size)

        repeat(12) { i ->
            val s = phone()
            vm.receive(invite(vm, s, newKey(), listOf(s), 10, gid = "s$i"))
            vm.receive(invite(vm, s, newKey(), listOf(s), 10, gid = "t$i"))
        }

        assertEquals(6, requests(vm).size)
        assertEquals("one for each stranger", 6, requests(vm).map { it.senderId }.distinct().size)
        assertTrue(requests(vm).any { it.senderId == hexId(a) })
    }

    @Test
    fun aDeletedGroupDoesNotComeBack() {
        var vm = newViewModel()
        val a = contact(vm)
        val b = contact(vm)
        val key = newKey()
        val old = listOf(invite(vm, a, key, listOf(a, b), 10), invite(vm, a, key, listOf(a, b), null))
        vm.receive(old[0])
        val before = group(vm)!!.state!!
        vm.leaveAndDeleteGroup("g1")
        vm = newViewModel()

        vm.receive(old[0].copy(packetId = "r1"), old[1], chat(a, key, "still there?", members = "${a.short},0x${ends(myId(vm))}"))
        assertNull(group(vm))
        assertTrue(requests(vm).isEmpty())
        assertTrue(vm.contents("group_g1").isEmpty())

        // Someone who was not in it cannot ask.
        val c = contact(vm)
        vm.receive(invite(vm, c, newKey(), listOf(c), 50))
        assertNull(group(vm))
        assertTrue(requests(vm).isEmpty())

        // Neither can a member with a change that is not about this phone.
        vm.receive(invite(vm, b, newKey(), listOf(a, b), 50, base = before))
        assertTrue(requests(vm).isEmpty())
        // A member who adds this phone again can, and the user decides.
        val next = newKey()
        vm.receive(invite(vm, b, next, listOf(a, b), 50, base = before.removed(myHex(vm), "")))
        assertNull(group(vm))
        vm.acceptGroupRequest(requests(vm).single())
        assertEquals(next, keyOf(vm))
    }

    @Test
    fun theRequestShowsWhoAsksAndTakesTheAnswer() {
        val request = GroupRequest(MeshGroup("g1", "Team", listOf("0x1111")), "00112233AABBCCDD", "Maria", 0L)
        val answers = mutableListOf<String>()
        compose.setContent {
            PulseMeshTheme { GroupRequestCard(request, "el", { answers += "yes" }, { answers += "no" }) }
        }

        compose.onNodeWithText("Πρόσκληση σε ομάδα").assertExists()
        compose.onNodeWithText("AABBCCDD", substring = true).assertExists()
        compose.onNodeWithText("Αποδοχή").performClick()
        compose.onNodeWithText("Απόρριψη").performClick()
        assertEquals(listOf("yes", "no"), answers)
    }

    // --- Invitations of 2.4.9 prove neither name nor members ------------------------------------

    /** The keys and members are on the air or wrapped for one group like for any other. */
    private fun requestFor(vm: MeshViewModel, gid: String) = requests(vm).single { it.group.groupId == gid }

    @Test
    fun aRecordedInvitationSentAgainAsAnotherGroupOnlyWaits() {
        val vm = newViewModel()
        val alice = contact(vm)
        val mallory = phone()
        // Recorded on the air: one invitation of Alice to this phone, which never got it.
        val heard = invite(vm, alice, newKey(), listOf(alice), null, gid = "work")
        val wrapped = JSONObject(heard.encryptedKeysJson).getString(ends(myId(vm)))
        val forged = heard.copy(
            packetId = "forged", groupId = "fam", dstNodeId = "fam", groupName = "Family",
            memberIdsCsv = "${alice.id},0x${ends(myId(vm))},${mallory.id}",
            encryptedKeysJson = JSONObject().put(ends(myId(vm)), wrapped).toString()
        )

        vm.receive(announce(mallory), forged)
        assertNull(group(vm, "fam"))
        val request = requestFor(vm, "fam")

        // Even after the user accepts it, the names in it prove nothing.
        vm.acceptGroupRequest(request)
        val key = keyOf(vm, "fam")
        vm.receive(invite(vm, mallory, newKey(), listOf(alice, mallory), 2, gid = "fam", name = "Family"))
        assertEquals(key, keyOf(vm, "fam"))
        vm.rotateGroupKeyById("fam")
        idle()
        assertFalse(JSONObject(sentInvite(vm, "fam").encryptedKeysJson).has(ends(mallory.id)))
    }

    @Test
    fun anInvitationOf250WithoutItsProofIsRefused() {
        val vm = newViewModel()
        val alice = contact(vm)
        val heard = invite(vm, alice, TacticalE2eeManager.generateMarkedGroupKeyBase64(), listOf(alice), 1)
        val stripped = JSONObject(heard.encryptedKeysJson).apply { remove("pm3") }

        vm.receive(heard.copy(packetId = "stripped", encryptedKeysJson = stripped.toString()))

        assertNull(group(vm))
        assertTrue(requests(vm).isEmpty())
    }

    @Test
    fun theKeysOf250CarryTheMarkAlsoAfterAChange() {
        val vm = newViewModel()
        val a = contact(vm)
        val gid = vm.createMeshGroup("Team", listOf(a.id)).groupId
        idle()
        assertTrue(TacticalE2eeManager.isMarkedGroupKey(keyOf(vm, gid)!!))
        vm.rotateGroupKeyById(gid)
        idle()
        assertTrue(TacticalE2eeManager.isMarkedGroupKey(keyOf(vm, gid)!!))
    }

    // --- Who is a member ------------------------------------------------------------------------

    @Test
    fun aLookAlikeThatAnnouncedFirstIsNotRecordedAsAMember() {
        var vm = newViewModel()
        val (member, fake) = lookAlikes()
        val a = contact(vm)
        val key = newKey()
        vm.receive(announce(fake))
        vm.prefs.saveMeshGroups(listOf(MeshGroup("g1", "Team", listOf(a.short, member.short, myId(vm)), groupKeyBase64 = key)))
        vm = newViewModel()

        vm.receive(invite(vm, fake, newKey(), listOf(a, fake), 1))

        assertEquals(key, keyOf(vm))
    }

    @Test
    fun aListOf249ProvesOnlyItsSenderAndThisPhone() {
        val vm = newViewModel()
        val a = phone()
        val listed = contact(vm)
        val other = phone()
        val key = newKey()
        vm.receive(announce(a), announce(other))
        vm.receive(invite(vm, a, key, listOf(a, listed, other), null))
        vm.acceptGroupRequest(requests(vm).single())
        assertEquals(setOf(hexId(a), myHex(vm)), group(vm)!!.state!!.inFull.toSet())

        vm.receive(invite(vm, other, newKey(), listOf(a, other), 1))

        assertEquals(key, keyOf(vm))
    }

    // --- The order of changes -------------------------------------------------------------------

    /** A group at number 10 with [n] contacts; returns them and the key. */
    private fun joinedBy(vm: MeshViewModel, n: Int): Pair<List<Phone>, String> {
        val phones = List(n) { contact(vm) }
        val key = newKey()
        vm.receive(invite(vm, phones[0], key, phones, 10))
        assertEquals(key, keyOf(vm))
        return phones to key
    }

    @Test
    fun aMemberWhoseStateCarriesAGoodTagIsNotBelievedWithoutProofAfterwards() {
        val vm = newViewModel()
        val (p, _) = joinedBy(vm, 2)

        // Only 2.5.0 makes these tags, and it proves its receipts.
        assertTrue(vm.prefs.provesReceipts(p[0].pk))
        assertFalse(vm.prefs.provesReceipts(p[1].pk))
    }

    private fun groupInvites(vm: MeshViewModel, gid: String = "g1") =
        vm.getPendingDtnPacketsSnapshot().filter { it.type == "GROUP_INVITE" && it.groupId == gid }

    private fun block(sent: WireMeshPacket) = JSONObject(sent.encryptedKeysJson).getJSONObject("pm3")

    @Test
    fun aRemovalHoldsAgainstAnyNumberOfChangesOfOneWhoMissedIt() {
        for (changes in listOf(1, 2, 14)) {
            setUp()
            var vm = newViewModel()
            vm.persistentChatManager.wipeAllHistoryForDuress()
            vm.dtnController.wipeAll()
            val (p, _) = joinedBy(vm, 3)
            val (a, c, m) = p
            val before = group(vm)!!.state!!
            val k11 = newKey()
            vm.receive(invite(vm, a, k11, listOf(a, c), 11))
            vm = newViewModel()

            // C never heard of the removal and changes the group again and again.
            for (i in 1..changes) vm.receive(invite(vm, c, newKey(), listOf(a, c, m), 10 + i, base = before))
            // M says so too, with the highest numbers there are.
            val high = before.copy(members = before.members + (hexId(m) to GroupMember(999_999, hexId(m))))
            vm.receive(invite(vm, m, newKey(), listOf(a, c, m), 1_000_000, base = high))

            assertUnchanged(vm, k11, a, c)
            val answers = groupInvites(vm)
            assertEquals("answers", 1, answers.size)
            assertEquals(k11, opened(vm, c, answers.single())!!.first)
            assertNull(opened(vm, m, answers.single()))
        }
    }

    @Test
    fun aMemberWhoIsBehindIsSentTheGroup() {
        val vm = newViewModel()
        val (p, k10) = joinedBy(vm, 2)
        val (a, b) = p
        val k11 = newKey()
        vm.receive(invite(vm, a, k11, listOf(a, b), 11))

        vm.receive(invite(vm, b, newKey(), listOf(a, b), 10))

        assertEquals(k11, keyOf(vm))
        assertEquals(k11, opened(vm, b, groupInvites(vm).single())!!.first)
    }

    @Test
    fun aRemovalHoldsOverAChangeMadeHereMeanwhile() {
        val vm = newViewModel()
        val (p, _) = joinedBy(vm, 3)
        val (a, c, m) = p
        val before = group(vm)!!.state!!
        // Offline: this phone changes the key, twice, while A removes M.
        vm.rotateGroupKeyById("g1")
        vm.rotateGroupKeyById("g1")
        idle()
        val theirs = newKey()

        vm.receive(invite(vm, a, theirs, listOf(a, c), 11, base = before))
        idle()

        assertUnchanged(vm, theirs, a, c)
        assertTrue(vm.contents("group_g1").toString(), vm.contents("group_g1").any { "is out of the group" in it && ends(m.id) in it })
    }

    @Test
    fun aMemberAddedHereIsNotDroppedByAChangeMadeAtTheSameTime() {
        val vm = newViewModel()
        val (p, _) = joinedBy(vm, 2)
        val (a, b) = p
        val before = group(vm)!!.state!!
        val d = contact(vm)
        vm.addGroupMember("g1", d.id)
        idle()
        val theirs = newKey()

        vm.receive(invite(vm, b, theirs, listOf(a, b), 12, base = before))
        idle()

        assertUnchanged(vm, theirs, a, b, d)
        // B hears of D, and D gets the key that B made without knowing of them.
        assertTrue(groupInvites(vm).any { sent -> opened(vm, b, sent)?.let { hexId(d) in it.second } == true })
        assertTrue(groupInvites(vm).any { opened(vm, d, it)?.first == theirs })
    }

    @Test
    fun aMemberAddedMeanwhileIsNotDroppedByAnOutdatedChange() {
        val vm = newViewModel()
        val (p, _) = joinedBy(vm, 2)
        val (a, b) = p
        val before = group(vm)!!.state!!
        val d = contact(vm)
        vm.receive(invite(vm, a, newKey(), listOf(a, b, d), 11))
        val theirs = newKey()

        vm.receive(invite(vm, b, theirs, listOf(a, b), 12, base = before))

        assertUnchanged(vm, theirs, a, b, d)
        val answer = opened(vm, b, groupInvites(vm).single())!!
        assertTrue(hexId(d) in answer.second)
    }

    @Test
    fun twoChangesAtTheSameTimeEndTheSameInEitherOrder() {
        val phones = List(2) { phone() }
        val (a, b) = phones
        val k10 = newKey()
        val x = newKey()
        val y = newKey()
        // Two rotations, and a rotation against a removal.
        for (yRemoves in listOf(false, true)) {
            val ends = listOf(false, true).map { isReversed ->
                setUp()
                val vm = newViewModel()
                vm.persistentChatManager.wipeAllHistoryForDuress()
                val c = phone()
                phones.forEach { contact(vm, it) }
                vm.receive(invite(vm, a, k10, listOf(a, b, c), 10))
                val one = invite(vm, a, x, listOf(a, b, c), 11)
                val two = invite(vm, b, y, if (yRemoves) listOf(a, b) else listOf(a, b, c), 11)
                if (isReversed) vm.receive(two, one) else vm.receive(one, two)
                keyOf(vm) to members(vm).size
            }
            assertEquals("removes=$yRemoves", ends[0], ends[1])
            if (yRemoves) assertEquals("the removal holds", y to 3, ends[0])
        }
    }

    @Test
    fun aNumberFarAheadDoesNotFreezeTheGroup() {
        val vm = newViewModel()
        val (p, k10) = joinedBy(vm, 2)
        val (a, m) = p
        val before = group(vm)!!.state!!

        vm.receive(invite(vm, m, newKey(), listOf(a, m), 1_000_001))
        assertEquals("beyond the highest number", k10, keyOf(vm))
        // In steps, up to the highest.
        for (k in listOf(1_000, 900_000, 1_000_000)) vm.receive(invite(vm, m, newKey(), listOf(a, m), k))
        val next = newKey()
        vm.receive(invite(vm, a, next, listOf(a), 11, base = before))
        assertUnchanged(vm, next, a)

        vm.rotateGroupKeyById("g1")
        idle()
        assertNotEquals("the group goes on", next, keyOf(vm))
    }

    @Test
    fun aRemovedMemberIsAddedAgainOnPurpose() {
        var vm = newViewModel()
        val (p, _) = joinedBy(vm, 2)
        val (a, b) = p
        val k11 = newKey()
        vm.receive(invite(vm, a, k11, listOf(a), 11))
        val k12 = newKey()
        vm.receive(invite(vm, a, k12, listOf(a, b), 12))
        assertEquals(k12, keyOf(vm))
        assertEquals(endsOf(vm, a, b), members(vm))

        // And by this phone.
        vm.removeGroupMember("g1", group(vm)!!.memberIds.first { ends(it) == ends(b.id) })
        idle()
        vm = newViewModel()
        vm.addGroupMember("g1", b.id)
        idle()
        assertEquals(endsOf(vm, a, b), members(vm))
        val sent = groupInvites(vm).maxBy { block(it).getInt("k") }
        assertEquals(keyOf(vm), opened(vm, b, sent)!!.first)
    }

    @Test
    fun theNoticeDoesNotAskForAChangeFromThisPhone() {
        val vm = newViewModel()
        val (p, _) = joinedBy(vm, 2)

        vm.receive(chat(p[0], newKey(), "one"), chat(p[0], newKey(), "two"))

        val notices = vm.contents("group_g1").filter { it.contains("could not be read") }
        assertEquals(1, notices.size)
        assertTrue(notices.single(), notices.single().contains("could not be read: 2"))
        assertFalse("no advice that splits the group", notices.single().contains("change", ignoreCase = true))

        // After a change of key, a new one may appear.
        val next = newKey()
        vm.receive(invite(vm, p[0], next, p, 11), chat(p[0], newKey(), "three"))
        assertEquals(2, vm.contents("group_g1").count { it.contains("could not be read") })
    }

    // --- Honest members -------------------------------------------------------------------------

    @Test
    fun aMemberWithANewIdentityStaysAMemberAndGetsTheNextKey() {
        val vm = newViewModel()
        val (p, _) = joinedBy(vm, 2)
        val (a, b) = p
        val a2 = phone()

        vm.receive(replaced(a, a2))
        assertEquals(endsOf(vm, a2, b), members(vm))

        vm.rotateGroupKeyById("g1")
        idle()
        assertEquals(keyOf(vm), opened(vm, a2, groupInvites(vm).last())!!.first)
        val next = newKey()
        vm.receive(invite(vm, a2, next, listOf(a2, b), 12))
        assertEquals(next, keyOf(vm))
    }

    @Test
    fun aMemberWithoutAKnownKeyIsNamedAndSentTheInvitationLater() {
        val vm = newViewModel()
        val a = contact(vm)
        val later = phone()
        vm.receive(invite(vm, a, newKey(), listOf(a, later), 10))

        vm.rotateGroupKeyById("g1")
        idle()
        assertFalse(JSONObject(groupInvites(vm).last().encryptedKeysJson).has(ends(later.id)))
        assertTrue(vm.contents("group_g1").toString(), vm.contents("group_g1").any { it.contains(ends(later.id)) })

        vm.receive(announce(later))
        idle()

        val sent = groupInvites(vm).last()
        assertTrue(JSONObject(sent.encryptedKeysJson).has(ends(later.id)))
        assertEquals(keyOf(vm), opened(vm, later, sent)!!.first)
    }

    private fun join(vm: MeshViewModel, from: Phone, key: String, gid: String = "g1"): WireMeshPacket {
        val without = blockFor(vm, from, "join", gid, "Team", GroupState(), false).getJSONArray("t")
        val block = blockFor(vm, from, "join", gid, "Team", GroupState().withGivenKey(key, 0, ""), false).put("i", without)
        return packet(from, "GROUP_JOIN", "join", dst = myId(vm), id = "gjoin_${++seq}")
            .copy(groupId = gid, groupName = "Team", encryptedKeysJson = JSONObject().put("pm3", block).toString())
    }

    private fun joins(vm: MeshViewModel) = vm.getPendingDtnPacketsSnapshot().filter { it.type == "GROUP_JOIN" }

    @Test
    fun whoScansAFreshCodeIsAddedForAll() {
        var vm = newViewModel()
        val (p, k10) = joinedBy(vm, 1)
        val q = phone()
        vm.noteGroupCodeShown("g1")
        vm = newViewModel()

        vm.receive(join(vm, q, k10))
        idle()

        assertEquals(endsOf(vm, p[0], q), members(vm))
        val sent = groupInvites(vm).last()
        assertEquals(keyOf(vm), opened(vm, q, sent)!!.first)
        assertEquals(keyOf(vm), opened(vm, p[0], sent)!!.first)
        assertNotEquals(k10, keyOf(vm))
    }

    @Test
    fun anOldCodeOrAWrongKeyAddsNobodyAndBothAreTold() {
        for (case in listOf("old", "wrong key")) {
            setUp()
            val vm = newViewModel()
            vm.persistentChatManager.wipeAllHistoryForDuress()
            vm.dtnController.wipeAll()
            val (p, k10) = joinedBy(vm, 1)
            val q = phone()
            vm.noteGroupCodeShown("g1")
            if (case == "old") {
                saved().edit().putLong("group_code_shown_g1", System.currentTimeMillis() - 3_700_000L).commit()
            }

            vm.receive(join(vm, q, if (case == "wrong key") newKey() else k10))
            idle()

            assertUnchanged(vm, k10, p[0])
            assertEquals(case, "no", joins(vm).single().payload)
            assertEquals(case, q.id, joins(vm).single().dstNodeId)
            assertTrue(case, vm.contents("group_g1").any { it.contains("was not added") })
        }
    }

    @Test
    fun scanningACodeAsksToBeAddedAndTakesTheAnswer() {
        val vm = newViewModel()
        val shower = phone()
        val key = newKey()
        val pk = java.net.URLEncoder.encode(shower.pk, "UTF-8")
        val gk = java.net.URLEncoder.encode(key, "UTF-8")

        vm.importInstantJoinQrPayload("pulsemesh://join?id=${shower.id}&pk=$pk&gid=g1&gn=Team&gk=$gk")
        idle()

        val asked = joins(vm).single()
        assertEquals(shower.id, asked.dstNodeId)

        // The shower adds this phone with a normal change.
        val next = newKey()
        vm.receive(invite(vm, shower, next, listOf(shower), 8))
        assertEquals(next, keyOf(vm))
    }

    @Test
    fun theGroupManagementCodeCarriesTheKeyAndTheMembers() {
        val vm = newViewModel()
        val a = contact(vm)
        val gid = vm.createMeshGroup("Team", listOf(a.id)).groupId
        idle()

        val read = com.kostadinosk.pulsemesh.util.QrPairingRouter.parsePayload(vm.buildGroupInviteQr(gid))
            as QrPairingAction.JoinGroup

        assertEquals(keyOf(vm, gid), read.keyBase64)
        assertEquals(2, read.memberIds.size)
        assertEquals(myId(vm), read.inviterNodeId)
    }

    @Test
    fun anAlteredCopyDoesNotUseUpTheInvitation() {
        val vm = newViewModel()
        val (p, _) = joinedBy(vm, 2)
        val (a, b) = p
        val next = newKey()
        val real = invite(vm, a, next, listOf(a), 11)

        vm.receive(real.copy(groupName = "x"), real)

        assertEquals(next, keyOf(vm))
    }

    @Test
    fun aChangeThatArrivesBeforeItsSenderIsAMemberIsTakenLater() {
        val vm = newViewModel()
        val (p, _) = joinedBy(vm, 1)
        val a = p[0]
        val d = contact(vm)
        val k11 = newKey()
        val k12 = newKey()
        val adds = invite(vm, a, k11, listOf(a, d), 11)
        val byD = invite(vm, d, k12, listOf(a, d), 12, base = changed(vm, a, k11, listOf(a, d), 11))

        vm.receive(byD, adds, byD)

        assertEquals(k12, keyOf(vm))
    }

    @Test
    fun oneRequestForEachGroupAndItIsTheNewest() {
        val vm = newViewModel()
        val a = phone()
        val b = phone()
        val old = newKey()
        val new = newKey()
        vm.receive(invite(vm, a, old, listOf(a, b), 10))
        val first = requests(vm).single()
        vm.receive(invite(vm, b, new, listOf(a, b), 11))
        // A stranger who is not in that group cannot take its place.
        val s = phone()
        vm.receive(invite(vm, s, newKey(), listOf(s), 20))

        assertEquals(1, requests(vm).size)
        vm.acceptGroupRequest(first)
        assertEquals(new, keyOf(vm))
        assertTrue(requests(vm).isEmpty())
    }

    @Test
    fun aMessageThatWaitedForTheKeyIsSentWhenItComes() {
        val vm = newViewModel()
        val a = contact(vm)
        vm.prefs.saveMeshGroups(listOf(MeshGroup("g1", "Team", listOf(a.short, myId(vm)))))
        val after = newViewModel()
        after.sendMessageInThread("group_g1", "are you there")
        idle()
        assertTrue(after.getPendingDtnPacketsSnapshot().none { it.type == "GROUP_CHAT" })
        val key = newKey()

        after.receive(invite(after, a, key, listOf(a), null))
        after.acceptGroupRequest(requests(after).single())
        idle()

        val sent = after.getPendingDtnPacketsSnapshot().single { it.type == "GROUP_CHAT" }
        assertEquals("are you there", TacticalE2eeManager.decryptWithGroupKey(sent.payload, key))
    }

    @Test
    fun thePortalUserIsToldWhyNothingWasSent() {
        val vm = newViewModel()
        vm.prefs.saveMeshGroups(listOf(MeshGroup("g1", "Team", listOf(myId(vm)))))
        val after = newViewModel()

        after.handleWebSubmittedPacket(
            com.kostadinosk.pulsemesh.service.WebSubmittedPacket(
                packetId = "web_1", clientNodeId = "", callsign = "Guest", publicKeyBase64 = "", threadId = "group_g1",
                dstNodeId = "g1", type = "CHAT", text = "from the portal", payload = "", lat = null, lng = null,
                waypointTitle = "", waypointType = "", waypointLat = null, waypointLng = null
            )
        )
        idle()

        assertTrue(after.contents("group_g1").toString(), after.contents("group_g1").any { it.contains("was not sent") })
    }

    @Test
    fun a249LeaveRemovesNobodyAndOffersTheRemoval() {
        var vm = newViewModel()
        val (p, k10) = joinedBy(vm, 2)
        val (a, b) = p

        vm.receive(leave(vm, a, isProven = false))
        vm = newViewModel()

        assertUnchanged(vm, k10, a, b)
        val gone = group(vm)!!.log.seemsGone.single()
        assertEquals(ends(a.id), ends(gone))
        vm.removeGroupMember("g1", gone)
        idle()
        assertEquals(endsOf(vm, b), members(vm))
        assertTrue(group(vm)!!.log.seemsGone.isEmpty())
    }

    @Test
    fun twoRemovalsMadeAtTheSameTimeBothHold() {
        val vm = newViewModel()
        val (p, _) = joinedBy(vm, 3)
        val (a, m, n) = p
        val before = group(vm)!!.state!!
        // This phone removes M while A, offline, removes N.
        vm.removeGroupMember("g1", group(vm)!!.memberIds.first { ends(it) == ends(m.id) })
        idle()

        vm.receive(invite(vm, a, newKey(), listOf(a, m), 12, base = before))
        idle()

        assertEquals(endsOf(vm, a), members(vm))
        assertNull("both keys are known to someone who is out", keyOf(vm))
        // Whoever writes next makes the key.
        vm.sendMessageInThread("group_g1", "only for us")
        idle()
        val key = keyOf(vm)!!
        val sent = groupInvites(vm).last { opened(vm, a, it) != null }
        assertEquals(key, opened(vm, a, sent)!!.first)
        assertNull(opened(vm, m, sent))
        assertNull(opened(vm, n, sent))
        val message = vm.getPendingDtnPacketsSnapshot().last { it.type == "GROUP_CHAT" }
        assertEquals("only for us", TacticalE2eeManager.decryptWithGroupKey(message.payload, key))
    }

    @Test
    fun aMessageInFlightWithTheLastKeyIsReadAndItsWriterGetsTheNewOne() {
        val vm = newViewModel()
        val (p, k10) = joinedBy(vm, 2)
        val next = newKey()
        vm.receive(invite(vm, p[0], next, p, 11))

        vm.receive(chat(p[1], k10, "in flight with the old key"))

        assertTrue("in flight with the old key" in vm.contents("group_g1"))
        assertEquals(next, opened(vm, p[1], groupInvites(vm).last())!!.first)
    }

    @Test
    fun strangersWhoAskToJoinFillNothing() {
        val vm = newViewModel()
        vm.persistentChatManager.wipeAllHistoryForDuress()
        vm.dtnController.wipeAll()
        val (p, k10) = joinedBy(vm, 1)

        // Without a code on show there is nothing to answer, and with one there is one line for all of them.
        vm.receive(join(vm, phone(), newKey()))
        assertTrue(joins(vm).isEmpty())
        assertFalse(vm.contents("group_g1").any { it.contains("was not added") })
        vm.noteGroupCodeShown("g1")
        repeat(4) { vm.receive(join(vm, phone(), newKey())) }

        assertUnchanged(vm, k10, p[0])
        assertEquals(1, vm.contents("group_g1").count { it.contains("was not added") })
    }


    @Test
    fun aStateAfterALeaveIsKnownAsSuch() {
        val vm = newViewModel()
        val (p, _) = joinedBy(vm, 3)
        val (a, b, c) = p
        val before = group(vm)!!.state!!
        vm.dtnController.wipeAll()
        vm.receive(leave(vm, c))
        assertEquals(endsOf(vm, a, b), members(vm))
        assertNull("the one who left has the key", keyOf(vm))

        // A, who heard it too, makes the next key: nothing to answer.
        val next = newKey()
        vm.receive(invite(vm, a, next, listOf(a, b), 11))
        assertTrue(groupInvites(vm).isEmpty())

        // B missed the leave and changes the group: C stays out.
        vm.receive(invite(vm, b, newKey(), listOf(a, b, c), 15, base = before))
        assertUnchanged(vm, next, a, b)
    }

    // --- Phones that missed something -----------------------------------------------------------

    private fun lines(vm: MeshViewModel) = vm.contents("group_g1")

    @Test
    fun changesInTheWrongOrderEndTheSame() {
        val vm = newViewModel()
        val (p, _) = joinedBy(vm, 3)
        val (a, b, m) = p
        val d = contact(vm)
        val s1 = changed(vm, a, newKey(), listOf(a, b), 11)
        val s2 = changed(vm, b, newKey(), listOf(a, b, d), 12, base = s1)
        val last = newKey()
        val one = invite(vm, a, s1.keys.single().text, listOf(a, b), 11)
        val two = invite(vm, b, s2.keys.single().text, listOf(a, b, d), 12, base = s1)
        val three = invite(vm, a, last, listOf(a, b, d), 13, base = s2)

        vm.receive(three, one, two, one.copy(packetId = "late"))

        assertUnchanged(vm, last, a, b, d)
        vm.receive(chat(m, s1.keys.single().text, "from outside"))
        assertFalse("from outside" in lines(vm))
    }

    @Test
    fun aMessageWithAnUnknownKeyMakesBothPhonesCompare() {
        var vm = newViewModel()
        val (p, k10) = joinedBy(vm, 3)
        val (a, b, m) = p
        vm.dtnController.wipeAll()
        // A removed M, and this phone never heard of it.
        val next = newKey()
        val message = chat(a, next, "after the removal")
        val state = changed(vm, a, next, listOf(a, b), 11)
        vm.receive(message)

        val asked = groupInvites(vm).single()
        assertEquals("A sees that this phone is behind", k10, opened(vm, a, asked)!!.first)
        assertNull("only for A", opened(vm, b, asked))
        vm.receive(message.copy(), chat(a, next, "another"))
        assertEquals("not for each message", 1, groupInvites(vm).size)

        // A answers. The message is read when its writer sends it again.
        vm.receive(invite(vm, a, next, listOf(a, b), 11, base = state), message)
        assertUnchanged(vm, next, a, b)
        assertTrue("after the removal" in lines(vm))
        assertFalse(lines(vm).any { "could not be read: 3" in it })
    }

    @Test
    fun aMessageWithAKeyOfSomeoneWhoIsOutIsNotReadAndItsWriterIsTold() {
        val vm = newViewModel()
        val (p, k10) = joinedBy(vm, 3)
        val (a, b, m) = p
        val next = newKey()
        vm.receive(invite(vm, a, next, listOf(a, b), 11))
        vm.dtnController.wipeAll()

        // B missed the removal.
        vm.receive(chat(b, k10, "for M as well"))
        assertFalse("for M as well" in lines(vm))
        assertEquals(next, opened(vm, b, groupInvites(vm).single())!!.first)

        // M is told that they are out, and nothing else.
        vm.receive(chat(m, k10, "hello?"))
        assertFalse(lines(vm).any { "hello?" in it })
        val told = joins(vm).single()
        assertEquals(hexId(m), hexOf(told.dstNodeId))
        assertEquals("", told.groupName)
        assertEquals(setOf(hexId(m)), GroupState.membersOf(block(told).getString("m"))!!.keys)
        assertEquals(1, groupInvites(vm).size)
    }

    private fun hexOf(id: String) = PeerKeyPolicy.idHex(id)

    @Test
    fun whoIsRemovedIsToldAndSendsNothingUntilTheyAreAddedAgain() {
        var vm = newViewModel()
        val (p, _) = joinedBy(vm, 2)
        val (a, b) = p
        val without = group(vm)!!.state!!.removed(myHex(vm), hexId(a))

        vm.receive(stateOnly(vm, a, without.goodbyeTo(myHex(vm))!!, name = ""))
        vm = newViewModel()

        assertEquals("Team", group(vm)!!.groupName)
        assertNull(keyOf(vm))
        assertTrue(vm.uiState.value.conversations.any { it.threadId == "group_g1" })
        assertTrue(lines(vm).any { "no longer in this group" in it })
        vm.dtnController.wipeAll()
        vm.sendMessageInThread("group_g1", "am I here")
        idle()
        assertTrue(vm.getPendingDtnPacketsSnapshot().none { it.type == "GROUP_CHAT" || it.type == "GROUP_INVITE" })

        val next = newKey()
        vm.receive(invite(vm, b, next, listOf(a, b), 12, base = without))
        idle()
        assertUnchanged(vm, next, a, b)
        assertTrue(vm.getPendingDtnPacketsSnapshot().any { it.type == "GROUP_CHAT" })
    }

    @Test
    fun aNewIdentityIsNotUndoneByAMemberWhoMissedIt() {
        val vm = newViewModel()
        val (p, _) = joinedBy(vm, 2)
        val (a, b) = p
        val before = group(vm)!!.state!!
        val a2 = phone()
        vm.receive(replaced(a, a2))
        assertNull("the old identity has the key", keyOf(vm))

        vm.receive(invite(vm, b, newKey(), listOf(a, b), 20, base = before))
        assertEquals(endsOf(vm, a2, b), members(vm))
        vm.sendMessageInThread("group_g1", "hello")
        idle()
        val sent = groupInvites(vm).last { opened(vm, a2, it) != null }
        assertEquals(keyOf(vm), opened(vm, a2, sent)!!.first)
        assertNull(opened(vm, a, sent))
    }

    @Test
    fun anUnconfirmedMessageGoesOutAgainWithTheNextKeyIfTheLastOneDied() {
        val vm = newViewModel()
        val (p, _) = joinedBy(vm, 3)
        val (a, b, _) = p
        vm.sendMessageInThread("group_g1", "did you get this")
        idle()
        val first = vm.getPendingDtnPacketsSnapshot().last { it.type == "GROUP_CHAT" }
        val next = newKey()

        vm.receive(invite(vm, a, next, listOf(a, b), 11))
        idle()

        val again = vm.getPendingDtnPacketsSnapshot().last { it.type == "GROUP_CHAT" }
        assertEquals(first.packetId, again.packetId)
        assertEquals("did you get this", TacticalE2eeManager.decryptWithGroupKey(again.payload, next))
    }

    @Test
    fun theChatSaysWhoChangedWhat() {
        val vm = newViewModel()
        val (p, _) = joinedBy(vm, 2)
        val (a, b) = p
        val d = phone()
        vm.receive(invite(vm, a, newKey(), listOf(a, b, d), 11))
        vm.receive(invite(vm, b, newKey(), listOf(a, b, d), 12))
        vm.receive(invite(vm, b, newKey(), listOf(a, b), 13))
        vm.receive(leave(vm, a))

        fun one(vararg words: String) =
            assertEquals("${words.toList()} in ${lines(vm)}", 1, lines(vm).count { line -> words.all { it in line } })
        one(ends(d.id), " came into the group with a message from ", ends(a.id))
        one("The group has a new key", ends(b.id))
        one(ends(d.id), "is out of the group, says", ends(b.id))
        one(ends(a.id), "left the group")
        assertFalse(lines(vm).any { it.startsWith("Group Team") && "updated" in it })
    }

    @Test
    fun aMemberWhoseKeyIsKnownButNotChosenIsNotSaidToBeWaitedFor() {
        var vm = newViewModel()
        val a = contact(vm)
        val b = phone()
        vm.receive(announce(b))
        val key = newKey()
        vm.prefs.saveMeshGroups(listOf(MeshGroup("g1", "Team", listOf(a.short, b.short, myId(vm)), groupKeyBase64 = key)))
        vm = newViewModel()

        // B changes the group. That is not taken, and said once.
        val theirs = invite(vm, b, newKey(), listOf(a, b), 1, base = GroupState.of(listOf(hexId(b), myHex(vm), ends(a.id)), "", "Team"))
        vm.receive(theirs, theirs.copy(packetId = "second"))
        assertEquals(key, keyOf(vm))
        assertEquals(1, lines(vm).count { "did not take the change" in it && "write to them or verify them" in it })

        vm.rotateGroupKeyById("g1")
        idle()
        val line = lines(vm).single { it.startsWith("Not sent to") }
        assertTrue(line, "Write to them or verify them" in line && ends(b.id) in line)

        // The user does.
        vm.dtnController.wipeAll()
        vm.write("dm_" + vm.prefs.peerIds.uiIdOf(b.id), "is it you?")
        idle()
        assertEquals(keyOf(vm), opened(vm, b, groupInvites(vm).single())!!.first)
        val next = newKey()
        vm.receive(invite(vm, b, next, listOf(a, b), 5))
        assertEquals(next, keyOf(vm))
    }

    @Test
    fun whoLeftCannotComeBackWithACodeShownBefore() {
        for (writes in listOf(false, true)) {
            setUp()
            val vm = newViewModel()
            vm.persistentChatManager.wipeAllHistoryForDuress()
            vm.dtnController.wipeAll()
            val (p, k10) = joinedBy(vm, 2)
            val (a, b) = p
            vm.noteGroupCodeShown("g1")
            vm.receive(leave(vm, b))
            if (writes) vm.sendMessageInThread("group_g1", "without B")
            idle()

            vm.receive(join(vm, b, k10))
            idle()

            assertEquals(endsOf(vm, a), members(vm))
            assertEquals("no", joins(vm).last { it.payload != "state" }.payload)
        }
    }

    @Test
    fun aKeptMemberIsNotAskedAboutAgainAndAProvenLeaveCounts() {
        var vm = newViewModel()
        val (p, _) = joinedBy(vm, 2)
        val (a, b) = p
        vm.receive(leave(vm, a, isProven = false))
        vm.keepGroupMember("g1", group(vm)!!.log.seemsGone.single())
        vm = newViewModel()

        vm.receive(leave(vm, a, isProven = false))
        assertTrue(group(vm)!!.log.seemsGone.isEmpty())
        assertEquals(endsOf(vm, a, b), members(vm))

        vm.receive(leave(vm, a))
        assertEquals(endsOf(vm, b), members(vm))
    }

    @Test
    fun theLeaveCardSaysThatItIsNotConfirmed() {
        val answers = mutableListOf<String>()
        compose.setContent {
            PulseMeshTheme { GroupLeaveCard("Team", "0x1111", "en", { answers += "remove" }, { answers += "keep" }) }
        }
        compose.onNodeWithText("not confirmed", substring = true).assertExists()
        compose.onNodeWithText("Remove").performClick()
        compose.onNodeWithText("Keep").performClick()
        assertEquals(listOf("remove", "keep"), answers)
    }

    // --- This phone's own ID --------------------------------------------------------------------

    /** What signing up does to the ID: one made from the name, with the same key. */
    private fun signUp(vm: MeshViewModel, name: String) {
        val before = myId(vm)
        vm.prefs.claimedUsername = name
        vm.prefs.nodeId = TacticalE2eeManager.deriveNodeIdFromCallsign(name)
        vm.applyLocalNodeIdChange(before, vm.prefs.nodeId)
        idle()
    }

    @Test
    fun signingUpChangesNothingInTheGroups() {
        var vm = newViewModel()
        val (p, k10) = joinedBy(vm, 2)
        val (a, b) = p
        val keyId = myId(vm)
        val state = group(vm)!!.state!!

        signUp(vm, "maria_k")
        assertNotEquals(keyId, myId(vm))
        assertEquals(k10, keyOf(vm))
        assertEquals(state, group(vm)!!.state)
        assertEquals(endsOf(vm, a, b), members(vm))
        // The others see changes from the ID that they know, and theirs are taken.
        vm.rotateGroupKeyById("g1")
        idle()
        val sent = groupInvites(vm).last()
        assertEquals(PeerKeyPolicy.idHex(keyId), PeerKeyPolicy.idHex(sent.srcNodeId))
        val gid = vm.createMeshGroup("New", listOf(a.id)).groupId
        idle()
        assertTrue(group(vm, gid)!!.state!!.isIn(PeerKeyPolicy.idHex(keyId)))

        // The next start brings the ID of the key back.
        vm = newViewModel()
        assertEquals(PeerKeyPolicy.idHex(keyId), myHex(vm))
        assertEquals(endsOf(vm, a, b), members(vm))
        val next = newKey()
        vm.receive(invite(vm, a, next, listOf(a, b), 15))
        assertUnchanged(vm, next, a, b)
        assertEquals(endsOf(vm, a), members(vm, gid))
    }

    @Test
    fun aMemberAddedByNameIsInWithTheIdOfTheirKey() {
        val vm = newViewModel()
        val a = phone()
        val nameId = TacticalE2eeManager.deriveNodeIdFromCallsign("nikos_p")
        vm.prefs.saveUsernameClaim(
            com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord(
                username = "nikos_p", displayName = "Nikos", nodeId = nameId, publicKeyBase64 = a.pk, saltHex = "", claimedAt = 1L
            )
        )
        vm.write("dm_" + vm.prefs.peerIds.uiIdOf(nameId), "hello")
        val gid = vm.createMeshGroup("Team", listOf(nameId)).groupId
        idle()

        assertTrue(group(vm, gid)!!.state!!.isIn(hexId(a)))
        val sent = sentInvite(vm, gid)
        assertEquals(keyOf(vm, gid), opened(vm, a, sent)!!.first)
        // 2.4.9 finds itself also by the ID of its name.
        assertTrue(JSONObject(sent.encryptedKeysJson).has(ends(nameId)))
        assertTrue(ends(nameId) in sent.memberIdsCsv)

        vm.removeGroupMember(gid, vm.prefs.peerIds.uiIdOf(nameId))
        idle()
        assertFalse(group(vm, gid)!!.state!!.isIn(hexId(a)))
        assertEquals(endsOf(vm), members(vm, gid))
    }

    @Test
    fun aNewIdentityOfThisPhoneKeepsItInTheGroup() {
        val vm = newViewModel()
        val (p, k10) = joinedBy(vm, 2)
        val (a, b) = p
        val old = myHex(vm)
        val before = group(vm)!!.state!!
        vm.regenerateNodeId()
        idle()
        assertNotEquals(old, myHex(vm))
        assertNull("the old identity has the key", keyOf(vm))
        assertEquals(endsOf(vm, a, b), members(vm))

        // Neither heard the proof: the group goes on without this phone until A adds it as somebody new.
        val next = newKey()
        val theirs = before.added(myHex(vm), hexId(a))!!.withGivenKey(next, 11, hexId(a))
        assertEquals(k10, before.key!!.text)
        vm.receive(rawInvite(vm, a, theirs))
        assertEquals(next, keyOf(vm))
        assertTrue(group(vm)!!.state!!.isIn(myHex(vm)))

        // B did hear it: it is one person again, for this phone and by it for A.
        val known = theirs.withNewId(old, myHex(vm)).withNewKey(newKey(), hexId(b))!!
        vm.receive(rawInvite(vm, b, known.copy(keys = listOf(known.key!!))))
        assertEquals(known.key!!.text, keyOf(vm))
        assertEquals(endsOf(vm, a, b), members(vm))
    }

    /** An invitation of [from] with exactly [state]. */
    private fun rawInvite(vm: MeshViewModel, from: Phone, state: GroupState, me: String = myHex(vm)): WireMeshPacket {
        val key = state.keys.single().text
        val keys = JSONObject().put(ends(myId(vm)), wrapFor(from, vm.prefs.ecPublicKey, key))
            .put("pm3", blockFor(vm, from, "invite", "g1", "Team", state, true, me))
        return packet(from, "GROUP_INVITE", TacticalE2eeManager.encryptWithGroupKey("Group Team", key)!!, dst = "g1", id = "ginv_${++seq}")
            .copy(groupId = "g1", groupName = "Team", memberIdsCsv = "", encryptedKeysJson = keys.toString())
    }

    // --- Whoever is out cannot read on ---------------------------------------------------------

    private fun state(vm: MeshViewModel) = group(vm)!!.state!!

    @Test
    fun whoGoesOutByAnotherOnesNewIdCannotReadOn() {
        val vm = newViewModel()
        val (p, _) = joinedBy(vm, 4)
        val (a, b, m, s) = p
        vm.receive(leave(vm, m))
        vm.sendMessageInThread("group_g1", "m is gone")
        idle()
        val before = keyOf(vm)!!

        vm.receive(replaced(m, s))

        assertEquals(endsOf(vm, a, b), members(vm))
        assertNull("the key that they have", keyOf(vm))
        vm.sendMessageInThread("group_g1", "secret now")
        idle()
        val sent = vm.getPendingDtnPacketsSnapshot().last { it.type == "GROUP_CHAT" }
        assertNotEquals("secret now", TacticalE2eeManager.decryptWithGroupKey(sent.payload, before))
        assertNull(opened(vm, s, groupInvites(vm).last()))
        assertEquals(lines(vm).toString(), 1, lines(vm).count { ends(s.id) in it && "is the same person as a member who is out" in it })
        assertFalse(lines(vm).any { ends(s.id) in it && "left the group" in it })

        // Added again on purpose, they stay in, whatever comes late.
        val old = state(vm)
        vm.addGroupMember("g1", s.id)
        idle()
        assertEquals(endsOf(vm, a, b, s), members(vm))
        vm.receive(replaced(m, s), stateOnly(vm, a, old.copy(keys = emptyList())))
        assertEquals(endsOf(vm, a, b, s), members(vm))
        assertEquals(keyOf(vm), opened(vm, s, groupInvites(vm).last { opened(vm, s, it) != null })!!.first)
    }

    @Test
    fun whoComesInByWordOfAnotherIsNotSaidToBeAddedByThem() {
        val vm = newViewModel()
        val (p, _) = joinedBy(vm, 3)
        val (a, c, m) = p
        val before = state(vm)
        val x = phone()
        val y = phone()
        vm.receive(invite(vm, a, newKey(), listOf(a, c), 11))
        // C has not heard that M is out. M told C that A added X and that this phone added Y.
        val atC = before.merged(before.added(hexId(x), hexId(a))!!.added(hexId(y), myHex(vm))!!, hexId(m))
        vm.receive(stateOnly(vm, c, atC.copy(keys = emptyList())))

        fun line(id: Phone) = lines(vm).single { ends(id.id) in it }
        assertTrue(state(vm).isIn(hexId(x)))
        assertFalse(line(x), "${ends(a.id)}) added" in line(x) || line(x).startsWith("0x${ends(a.id)} added"))
        assertTrue(line(x), "came into the group with a message from" in line(x) && ends(c.id) in line(x))
        assertFalse("the claimed adder in ${line(x)}", ends(a.id) in line(x))
        assertTrue(line(x), "had not heard" in line(x))
        assertTrue(line(y), "this phone did not add" in line(y) && "remove" in line(y))

        // Also if the sender says that it was them: another member can have told them so.
        val z = phone()
        vm.receive(invite(vm, a, newKey(), listOf(a, c, x, y, z), 20))
        assertTrue(line(z), "came into the group with a message from" in line(z) && ends(a.id) in line(z))
        assertFalse(line(z), "had not heard" in line(z))
    }

    @Test
    fun whoPassesAStateOnIsNotSaidToHaveAddedOrRemoved() {
        val vm = newViewModel()
        val (p, _) = joinedBy(vm, 4)
        val (a, c, m, b) = p
        val before = state(vm)
        val x = phone()
        vm.receive(invite(vm, a, newKey(), listOf(a, c, b), 11))
        // M, who is out here, told C that C added X. C has not heard that M is out.
        val atC = before.merged(before.added(hexId(x), hexId(c))!!, hexId(m))
        vm.receive(stateOnly(vm, c, atC.copy(keys = emptyList())))

        fun line(id: Phone) = lines(vm).single { ends(id.id) in it }
        assertTrue(state(vm).isIn(hexId(x)))
        assertTrue(line(x), "came into the group with a message from" in line(x) && ends(c.id) in line(x))
        assertFalse(line(x), " added " in line(x))
        assertTrue(line(x), "had not heard" in line(x))

        // M told C that C removed B. C's phone passes that on without a name.
        vm.receive(stateOnly(vm, c, state(vm).removed(hexId(b), "").copy(keys = emptyList())))
        assertFalse(state(vm).isIn(hexId(b)))
        assertTrue(line(b), "is out of the group, says" in line(b) && ends(c.id) in line(b))
        assertFalse(line(b), " removed " in line(b))
    }

    @Test
    fun whatThisPhoneDidNotDoIsNeitherSaidNorPassedOnAsItsOwn() {
        var vm = newViewModel()
        val (p, _) = joinedBy(vm, 3)
        val (a, m, b) = p
        val own = contact(vm)
        vm.addGroupMember("g1", own.id)
        idle()
        val x = phone()
        val said = state(vm).added(hexId(x), myHex(vm))!!.removed(hexId(b), myHex(vm))
        vm.receive(stateOnly(vm, m, said.copy(keys = emptyList())))

        fun line(id: Phone) = lines(vm).single { ends(id.id) in it }
        assertEquals(endsOf(vm, a, m, own, x), members(vm))
        assertTrue(line(x), "this phone did not add" in line(x) && ends(m.id) in line(x))
        assertTrue(line(b), "this phone did not remove" in line(b) && ends(m.id) in line(b))
        vm = newViewModel()
        assertEquals("X", "", state(vm).byOf(hexId(x)))
        assertEquals("B", "", state(vm).byOf(hexId(b)))
        assertEquals("what this phone did", myHex(vm), state(vm).byOf(hexId(own)))

        // In two steps: somebody else did it, and then that one is said to be this phone.
        val y = phone()
        val ghost = phone()
        val first = state(vm).added(hexId(ghost), hexId(m))!!.added(hexId(y), hexId(ghost))!!
        vm.receive(stateOnly(vm, m, first.copy(keys = emptyList())))
        vm.receive(stateOnly(vm, m, state(vm).withNewId(hexId(ghost), myHex(vm)).copy(keys = emptyList())))
        vm = newViewModel()
        assertTrue(state(vm).isIn(hexId(y)))
        assertEquals("Y", "", state(vm).byOf(hexId(y)))
        assertEquals("what this phone did", myHex(vm), state(vm).byOf(hexId(own)))
    }

    /**
     * Every kind of change in a state that [c] sends. The lines may depend on what changed and who sent it, never on who
     * is said to have done it. Only a claim about this phone's user is answered.
     */
    @Test
    fun noGroupLineNamesWhoIsSaidToHaveDoneIt() {
        val a = phone()
        val c = phone()
        val d = phone()
        val b = phone()
        val e = phone()
        val x = phone()
        val kinds: Map<String, (GroupState, String) -> GroupState> = mapOf(
            "added" to { s, _ -> s.added(hexId(x), "")!! },
            "added again" to { s, _ -> s.added(hexId(e), "")!! },
            "removed" to { s, _ -> s.removed(hexId(b), "") },
            "this phone removed" to { s, me -> s.removed(me, "") },
            "this phone added again" to { s, me -> s.added(me, "")!! },
            "new ID" to { s, _ -> s.withNewId(hexId(b), hexId(x)) },
            "ID of someone who is out" to { s, _ -> s.withNewId(hexId(e), hexId(b)) },
            "new key" to { s, _ -> s }
        )
        /** The new lines after the change [kind], which [doer] is said to have made. */
        fun linesFor(kind: String, doer: (MeshViewModel) -> String): List<String> {
            setUp()
            val vm = newViewModel()
            vm.persistentChatManager.wipeAllHistoryForDuress()
            val all = listOf(a, c, d, b, e)
            all.forEach { contact(vm, it) }
            vm.receive(invite(vm, a, newKey(), all, 10))
            vm.receive(invite(vm, a, newKey(), all - e, 11))
            val me = myHex(vm)
            signUp(vm, "ownname")
            if (kind == "this phone added again") vm.receive(stateFor(vm, me, a, state(vm).removed(me, "").goodbyeTo(me)!!, ""))
            val base = state(vm).copy(keys = emptyList())
            val by = doer(vm)
            val next = kinds.getValue(kind)(base, me)
            // Four characters have to be in the table to be named. Those of a member stand for nobody beside
            // the full ID. Those of this phone's name are out, or they would be somebody who comes in.
            val isOfName = by == ends(myId(vm))
            val named = if (by.length == 4) mapOf(by to GroupMember(if (isOfName) 2 else 1, by)) else emptyMap()
            val said = next.copy(members = named + next.members.mapValues { (first, m) -> if (m == base.members[first]) m else m.copy(by = by) })
            val old = lines(vm)
            if (kind == "new key") vm.receive(rawInvite(vm, c, said.withGivenKey(newKey(), 12, by), me)) else vm.receive(stateFor(vm, me, c, said, "Team"))
            return lines(vm).filter { it !in old }
        }
        for (kind in kinds.keys) {
            val plain = linesFor(kind) { "" }
            assertEquals("$kind: $plain", 1, plain.size)
            assertTrue("$kind: $plain", ends(c.id) in plain.single())
            val others = mapOf("another" to hexId(d), "another by four characters" to ends(d.id), "the sender" to hexId(c), "the member" to hexId(b))
            for ((who, id) in others) assertEquals("$kind by $who", plain, linesFor(kind) { id })
            if ("ID" in kind) continue
            val own = mapOf<String, (MeshViewModel) -> String>(
                "key" to { PeerKeyPolicy.keyedHex(myId(it), it.prefs.ecPublicKey) },
                "key, four characters" to { PeerKeyPolicy.keyedHex(myId(it), it.prefs.ecPublicKey).takeLast(4) },
                "name, four characters" to { ends(TacticalE2eeManager.deriveNodeIdFromCallsign("ownname")) }
            )
            for ((which, id) in own) {
                val line = linesFor(kind, id).single()
                assertTrue("$kind by the ID of the $which: $line", "this phone did not" in line && line.startsWith(plain.single().take(20)))
            }
        }
    }

    @Test
    fun onlyTheirOwnPacketSaysThatSomeoneLeft() {
        val vm = newViewModel()
        val (p, _) = joinedBy(vm, 4)
        val (_, c, b, d) = p
        vm.receive(stateOnly(vm, c, state(vm).removed(hexId(b), hexId(b)).copy(keys = emptyList())))
        vm.receive(leave(vm, d))
        fun line(id: Phone) = lines(vm).single { ends(id.id) in it }
        assertTrue(line(b), "is out of the group, says" in line(b) && ends(c.id) in line(b))
        assertTrue(line(d), "left the group" in line(d))
    }

    @Test
    fun aClaimByFourCharactersIsNotPassedOnAsThisPhones() {
        for (number in 1..2) {
            setUp()
            val vm = newViewModel()
            vm.persistentChatManager.wipeAllHistoryForDuress()
            val (p, _) = joinedBy(vm, 3)
            val (_, m, b) = p
            val x = phone()
            val me = ends(myId(vm))
            val base = state(vm)
            val said = base.copy(members = base.members + (me to GroupMember(number, me))).added(hexId(x), me)!!.removed(hexId(b), me)
            vm.receive(stateOnly(vm, m, said.copy(keys = emptyList())))
            assertEquals(listOf("", ""), listOf(x, b).map { state(vm).members.getValue(hexId(it)).by })
            for (id in listOf(x, b)) assertTrue(lines(vm).single { ends(id.id) in it }.let { "this phone did not" in it })
        }
    }

    @Test
    fun twoInvitationsThatWaitCannotNameThisPhoneTogether() {
        val vm = newViewModel()
        val m = phone()
        vm.receive(announce(m))
        val b = phone()
        val ghost = phone()
        val x = phone()
        val start = GroupState.of(listOf(m, b, ghost).map { hexId(it) } + myHex(vm), newKey(), "Team", 1, 1)
        val one = start.removed(hexId(b), hexId(ghost)).added(hexId(x), hexId(ghost))!!
        vm.receive(rawInvite(vm, m, one.withGivenKey(newKey(), 2, hexId(m))))
        vm.receive(rawInvite(vm, m, one.withNewId(hexId(ghost), myHex(vm)).withGivenKey(newKey(), 3, hexId(m))))
        vm.acceptGroupRequest(requests(vm).single())
        idle()
        val sent = GroupState.membersOf(state(vm).membersText())!!
        assertEquals(listOf("", ""), listOf(b, x).map { sent.getValue(hexId(it)).by })
    }

    @Test
    fun anInvitationToANewGroupCannotNameThisPhoneAsTheOneWhoAdded() {
        val vm = newViewModel()
        val m = contact(vm)
        val x = phone()
        val start = GroupState.of(listOf(hexId(m), myHex(vm)), newKey(), "Team", 1, 1)
        vm.receive(rawInvite(vm, m, start.added(hexId(x), myHex(vm))!!.withGivenKey(newKey(), 2, hexId(m))))
        assertTrue(state(vm).isIn(hexId(x)))
        assertEquals("", state(vm).byOf(hexId(x)))
    }

    /** A group of 2.4.9 with [b] by the ID of their name. [claimKey] is the key in the claim to that name. */
    private fun groupWithNameId(b: Phone, isChosen: Boolean, claimKey: String?): Pair<MeshViewModel, Phone> {
        val vm = newViewModel()
        val a = contact(vm)
        val nameId = TacticalE2eeManager.deriveNodeIdFromCallsign("nikos_p")
        vm.receive(announce(b, srcId = nameId))
        if (isChosen) vm.write("dm_" + vm.prefs.peerIds.uiIdOf(nameId), "hello")
        claimKey?.let {
            vm.prefs.saveUsernameClaim(
                com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord(
                    username = "nikos_p", displayName = "Nikos", nodeId = nameId, publicKeyBase64 = it, saltHex = "", claimedAt = 1L
                )
            )
        }
        vm.prefs.saveMeshGroups(listOf(MeshGroup("g1", "Team", listOf(a.short, "0x" + ends(nameId), myId(vm)), groupKeyBase64 = newKey())))
        return newViewModel() to a
    }

    @Test
    fun aMemberOf249ListedByTheIdOfTheirNameIsKnownByTheirKey() {
        val b = phone()
        val (vm, a) = groupWithNameId(b, isChosen = true, claimKey = b.pk)
        val key = keyOf(vm)!!
        assertEquals("one person, with the key as it was", endsOf(vm, a, b), members(vm))

        // They started again and go by the ID of their key.
        vm.receive(announce(b), chat(b, key, "with the old key"))
        assertTrue("with the old key" in lines(vm))
        vm.rotateGroupKeyById("g1")
        idle()
        assertEquals(keyOf(vm), opened(vm, b, groupInvites(vm).last())!!.first)
        // Their phone, or any other, has four characters for the name.
        val name = ends(TacticalE2eeManager.deriveNodeIdFromCallsign("nikos_p"))
        val theirs = GroupState.of(listOf(hexId(a), hexId(b), name, myHex(vm)), "", "Team")
        val next = newKey()
        vm.receive(rawInvite(vm, a, theirs.withGivenKey(next, 7, hexId(a))))
        assertUnchanged(vm, next, a, b)
        assertTrue(lines(vm).none { "added" in it })

        vm.removeGroupMember("g1", b.short)
        idle()
        assertEquals(endsOf(vm, a), members(vm))
        vm.receive(rawInvite(vm, a, theirs.withGivenKey(newKey(), 9, hexId(a))))
        assertEquals("neither ID comes back", endsOf(vm, a), members(vm))
    }

    @Test
    fun nobodyBecomesAMemberByAClaimToTheirName() {
        // The contact's key is not the one in the claim, or the user never dealt with who has the name.
        for (isChosen in listOf(true, false)) {
            setUp()
            val b = phone()
            val stranger = phone()
            val holder = if (isChosen) b else stranger
            val (vm, _) = groupWithNameId(holder, isChosen, claimKey = stranger.pk)
            val key = keyOf(vm)!!
            val name = ends(TacticalE2eeManager.deriveNodeIdFromCallsign("nikos_p"))
            vm.receive(announce(stranger))
            val theirs = rawInvite(vm, stranger, GroupState.of(listOf(hexId(stranger), myHex(vm)), "", "Team").withGivenKey(newKey(), 5, ""))
            vm.receive(theirs, theirs.copy(packetId = "again"))
            assertEquals(key, keyOf(vm))
            assertFalse(state(vm).isIn(hexId(stranger)))
            assertTrue(name in members(vm))
            // Told once what to do.
            assertEquals(lines(vm).toString(), 1, lines(vm).count { ends(stranger.id) in it && "add them" in it })
        }
    }

    /** What 2.4.9 does with the member list of a group packet (handleGroupInvite in cfd09d6). */
    private class Phone249(val self: String) {
        private var list = emptyList<String>()
        fun takes(packet: WireMeshPacket): Boolean {
            val named = packet.memberIdsCsv.split(",").filter { it.isNotBlank() }.map { it.takeLast(4) }
            if (self !in named.ifEmpty { list } && self !in list) return false
            list = named.ifEmpty { list }
            return true
        }
    }

    @Test
    fun a249PhoneFindsItselfInEveryGroupPacketByNameAndByKey() {
        val vm = newViewModel()
        val a = phone()
        val nameId = TacticalE2eeManager.deriveNodeIdFromCallsign("nikos_p")
        vm.prefs.saveUsernameClaim(
            com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord(
                username = "nikos_p", displayName = "Nikos", nodeId = nameId, publicKeyBase64 = a.pk, saltHex = "", claimedAt = 1L
            )
        )
        vm.write("dm_" + vm.prefs.peerIds.uiIdOf(nameId), "hello")
        val gid = vm.createMeshGroup("Team", listOf(nameId)).groupId
        idle()
        val phones = listOf(Phone249(ends(nameId)), Phone249(ends(a.id)))
        fun check(what: String, packet: WireMeshPacket) =
            phones.forEach { assertTrue("$what at ${it.self}: ${packet.memberIdsCsv}", it.takes(packet)) }
        fun lastOf(type: String) = vm.getPendingDtnPacketsSnapshot().last { it.type == type && it.groupId == gid }

        check("first invitation", lastOf("GROUP_INVITE"))
        vm.rotateGroupKeyById(gid)
        idle()
        check("second invitation", sentInvite(vm, gid))
        listOf("one", "two", "three").forEach { text ->
            vm.sendMessageInThread("group_$gid", text)
            idle()
            check(text, lastOf("GROUP_CHAT"))
        }
        val message = vm.persistentChatManager.getPacketsForThread("group_$gid").first { it.content == "three" }
        vm.dtnController.wipeAll()
        vm.retrySendChatPacket(message)
        idle()
        check("sent again", lastOf("GROUP_CHAT"))
    }

    @Test
    fun whoWasAddedOnlyByOneWhoWasBeingRemovedIsToldWhatToDo() {
        val vm = newViewModel()
        val a = contact(vm)
        val m = contact(vm)
        val b = contact(vm)
        val start = GroupState.of(listOf(hexId(a), hexId(b), hexId(m)), newKey(), "Team", 1, 1)
        val byM = start.added(myHex(vm), hexId(m))!!.withNewKey(newKey(), hexId(m))!!
        vm.receive(rawInvite(vm, m, byM.copy(keys = listOf(byM.key!!))))
        vm.receive(chat(a, newKey(), "we removed M"))

        val notice = lines(vm).single { it.startsWith("Messages that could not be read") }
        assertTrue(notice, "add you again" in notice)
        assertFalse(notice, "Then new messages can be read again" in notice)
    }

    @Test
    fun whoRefusesAPhoneItDoesNotKnowIsToldOnceAndStrangersCannotFillTheChat() {
        val vm = newViewModel()
        val (p, _) = joinedBy(vm, 2)
        val (a, _) = p
        fun from(e: Phone) = rawInvite(vm, e, state(vm).added(hexId(e), hexId(a))!!.withGivenKey(newKey(), 20, ""))
        fun told(e: Phone) = lines(vm).count { ends(e.id) in it && "add them" in it }

        // Under the name of a contact, without their key: not from them.
        val e = contact(vm)
        vm.receive(from(phone()).copy(srcNodeId = e.id, senderPubKey = e.pk))
        assertEquals(0, told(e))
        repeat(20) { vm.receive(from(phone())) }
        assertEquals("strangers", 3, lines(vm).count { "add them" in it })
        // A contact is still told about.
        vm.receive(from(e), from(e))
        assertEquals(1, told(e))
        val advice = lines(vm).single { ends(e.id) in it && "add them" in it }
        assertTrue(advice, "with another ID, leave that entry" in advice)
        assertFalse(advice, "remove that one" in advice)
        assertUnchanged(vm, keyOf(vm)!!, *p.toTypedArray())
    }

    @Test
    fun strangersWhoAskToJoinTakeNoAnswerFromAMember() {
        val vm = newViewModel()
        val (p, k10) = joinedBy(vm, 3)
        val (a, b, _) = p
        vm.receive(invite(vm, a, newKey(), listOf(a, b), 11))
        vm.noteGroupCodeShown("g1")
        repeat(520) { vm.receive(join(vm, phone(), newKey())) }
        vm.dtnController.wipeAll()

        vm.receive(chat(b, k10, "b missed it"))

        assertEquals(1, groupInvites(vm).size)
    }

    @Test
    fun aMessageInFlightWhenSomeoneLeavesGoesOutAgain() {
        val vm = newViewModel()
        val (p, _) = joinedBy(vm, 3)
        val (a, b, m) = p
        vm.sendMessageInThread("group_g1", "in flight")
        idle()
        vm.receive(leave(vm, m))
        val next = newKey()

        vm.receive(invite(vm, a, next, listOf(a, b), 11))
        idle()

        val again = vm.getPendingDtnPacketsSnapshot().single { it.type == "GROUP_CHAT" }
        assertEquals("in flight", TacticalE2eeManager.decryptWithGroupKey(again.payload, next))
    }

    // --- Wiping ---------------------------------------------------------------------------------

    @Test
    fun theWipeAndTheAccountDeletionClearWhatIsKnownOfGroups() {
        for (how in listOf("duress", "deletion")) {
            setUp()
            var vm = newViewModel()
            vm.persistentChatManager.wipeAllHistoryForDuress()
            val (p, _) = joinedBy(vm, 2)
            vm.receive(invite(vm, p[0], newKey(), listOf(p[0]), 11))
            val s = phone()
            val t = phone()
            vm.receive(invite(vm, t, newKey(), listOf(t), 1, gid = "asked"))
            vm.receive(invite(vm, s, newKey(), listOf(s), 1, gid = "declined"))
            vm.declineGroupRequest(requestFor(vm, "declined"))
            vm.leaveAndDeleteGroup("g1")
            vm.noteGroupCodeShown("asked")

            if (how == "duress") {
                vm.setDuressPin("9876")
                assertTrue(vm.verifyOrTriggerDuressWipe("9876"))
                assertTrue(requests(vm).isEmpty())
            } else {
                vm.prefs.deleteAccountInformation("")
            }

            assertTrue(how, vm.prefs.loadGroupRequests().isEmpty())
            assertNull(how, vm.prefs.leftGroup("g1"))
            assertNull(how, vm.prefs.declinedInvite("declined", hexId(s)))
            assertTrue(how, vm.prefs.loadMeshGroups().isEmpty())
            val left = saved().all.keys.filter { it.startsWith("group_") }
            assertTrue("$how $left", left.isEmpty())
        }
    }

    // --- The card -------------------------------------------------------------------------------

    @Test
    fun theCardSaysWhatIsNotKnownAndCanIgnoreTheSender() {
        val request = GroupRequest(
            MeshGroup("g1", "T".repeat(200), listOf("0x1111")), "00112233AABBCCDD", "N".repeat(200), 0L,
            isUnconfirmed = true
        )
        val answers = mutableListOf<Boolean>()
        compose.setContent { PulseMeshTheme { GroupRequestCard(request, "en", {}, { answers += it }) } }

        compose.onNodeWithText("ID AABBCCDD").assertExists()
        compose.onNodeWithText("Not a contact").assertExists()
        compose.onNodeWithText("not confirmed", substring = true).assertExists()
        compose.onNodeWithText("T".repeat(41), substring = true).assertDoesNotExist()
        compose.onNodeWithText("N".repeat(33), substring = true).assertDoesNotExist()
        compose.onNodeWithText("ignore this sender", substring = true).performClick()
        compose.onNodeWithText("Decline").performClick()
        assertEquals(listOf(true), answers)
    }

    @Test
    fun anIgnoredSenderCannotAskForThatGroupAgain() {
        val vm = newViewModel()
        val s = phone()
        vm.receive(invite(vm, s, newKey(), listOf(s), 10))
        vm.declineGroupRequest(requests(vm).single(), ignore = true)

        vm.receive(invite(vm, s, newKey(), listOf(s), 11))

        assertTrue(requests(vm).isEmpty())
    }

    @Test
    fun aStrangerTakesTheOldestStrangersPlaceAndNeverAContacts() {
        val vm = newViewModel()
        val a = contact(vm)
        vm.receive(invite(vm, a, newKey(), listOf(a), null, gid = "friend"))
        repeat(6) { i ->
            val s = phone()
            vm.receive(invite(vm, s, newKey(), listOf(s), 1, gid = "s$i"))
            Thread.sleep(2)
        }

        assertEquals(setOf("friend", "s1", "s2", "s3", "s4", "s5"), requests(vm).map { it.group.groupId }.toSet())
    }

    // --- QR and backup --------------------------------------------------------------------------

    @Test
    fun aQrCodeDoesNotReplaceAGroupThatIsHere() {
        val vm = newViewModel()
        val key = newKey()
        val (a, b) = joined(vm, key)
        val mallory = phone()
        val evil = java.net.URLEncoder.encode(newKey(), "UTF-8")
        val pk = java.net.URLEncoder.encode(mallory.pk, "UTF-8")

        vm.importInstantJoinQrPayload("pulsemesh://join?id=${mallory.id}&pk=$pk&gid=g1&gn=Mine&gk=$evil")
        idle()
        vm.handleQrPairingAction(QrPairingAction.JoinGroup("g1", "Mine", newKey()))
        idle()

        assertUnchanged(vm, key, a, b)
    }

    @Test
    fun aBackupDoesNotReplaceTheKeyOfAGroupThatIsHere() {
        val vm = newViewModel()
        val key = newKey()
        val (a, b) = joined(vm, key)
        val backup = JSONObject(vm.buildEncryptedAccountSnapshotJson())
        backup.getJSONArray("groups").getJSONObject(0).put("groupKeyBase64", newKey()).put("groupName", "Mine")

        vm.restoreAccountSnapshotFromJson(backup.toString())
        idle()

        assertUnchanged(vm, key, a, b)
    }

    @Test
    fun aRestoredGroupStillRefusesOldInvitations() {
        var vm = newViewModel()
        val a = contact(vm)
        val old = invite(vm, a, newKey(), listOf(a), 10)
        vm.receive(old)
        val key = newKey()
        vm.receive(invite(vm, a, key, listOf(a), 20))
        val backup = vm.buildEncryptedAccountSnapshotJson()
        vm.leaveAndDeleteGroup("g1")
        vm.restoreAccountSnapshotFromJson(backup)
        idle()
        vm = newViewModel()

        vm.receive(old.copy(packetId = "again"))

        assertEquals(key, keyOf(vm))
    }

    // --- What this phone sends ------------------------------------------------------------------

    /** What [p] gets out of an invitation: the key and the members, if it is for them and proven. */
    private fun opened(vm: MeshViewModel, p: Phone, sent: WireMeshPacket): Pair<String, List<String>>? {
        val blocks = JSONObject(sent.encryptedKeysJson)
        val v3 = blocks.getJSONObject("pm3")
        val table = GroupState(GroupState.membersOf(v3.getString("m"))!!, nameNumber = v3.getInt("n"))
        val i = table.inFull.indexOf(hexId(p))
        if (i < 0 || !blocks.has(ends(p.id))) return null
        val key = TacticalE2eeManager.unwrapGroupKeyFromMember(
            blocks.getString(ends(p.id)), p.keys.privateKeyBase64, vm.prefs.ecPublicKey
        )!!
        // The tag: made with the secret of the two, over this phone as sender and [p] as recipient.
        val state = table.withGivenKey(key, v3.getInt("k"), v3.getString("w"))
        val text = textOf("invite", sent.groupId, myHex(vm), hexId(p), sent.groupName, state)
        assertEquals(mac(p.keys.privateKeyBase64, vm.prefs.ecPublicKey, text), v3.getJSONArray("t").getString(i))
        return key to table.inFull
    }

    private fun sentInvite(vm: MeshViewModel, gid: String) =
        vm.getPendingDtnPacketsSnapshot().filter { it.type == "GROUP_INVITE" && it.groupId == gid }
            .maxByOrNull { JSONObject(it.encryptedKeysJson).getJSONObject("pm3").getInt("k") }!!

    @Test
    fun removingAMemberGivesTheOthersANewKeyAndTheRemovedOneNone() {
        val vm = newViewModel()
        val a = contact(vm)
        val b = contact(vm)
        val gid = vm.createMeshGroup("Team", listOf(a.id, b.id)).groupId
        idle()
        val first = opened(vm, a, sentInvite(vm, gid))!!.first
        assertEquals(first, opened(vm, b, sentInvite(vm, gid))!!.first)
        val bEntry = group(vm, gid)!!.memberIds.first { ends(it) == ends(b.id) }

        vm.removeGroupMember(gid, bEntry)
        idle()

        val sent = sentInvite(vm, gid)
        val (next, list) = opened(vm, a, sent)!!
        assertNotEquals(first, next)
        assertEquals(next, keyOf(vm, gid))
        assertFalse(hexId(b) in list)
        assertNull(opened(vm, b, sent))
        assertFalse(JSONObject(sent.encryptedKeysJson).has(ends(b.id)))
        assertFalse(sent.memberIdsCsv.contains(ends(b.id)))
    }

    @Test
    fun addingAMemberAndRotatingTellTheGroup() {
        val vm = newViewModel()
        val a = contact(vm)
        val gid = vm.createMeshGroup("Team", listOf(a.id)).groupId
        idle()
        val b = contact(vm)

        vm.addGroupMember(gid, vm.prefs.peerIds.uiIdOf(b.id))
        idle()
        val added = opened(vm, b, sentInvite(vm, gid))!!.first
        assertEquals(added, opened(vm, a, sentInvite(vm, gid))!!.first)

        vm.rotateGroupKeyById(gid)
        idle()
        val rotated = opened(vm, a, sentInvite(vm, gid))!!.first
        assertNotEquals(added, rotated)
        assertEquals(rotated, opened(vm, b, sentInvite(vm, gid))!!.first)
    }

    @Test
    fun theOtherPhoneTakesWhatThisOneSends() {
        // The member's own phone first, to have its identity. It has written to the creator later.
        var other = newViewModel()
        val o = Phone(E2eeKeyPair(other.prefs.ecPrivateKey, other.prefs.ecPublicKey, ""), other.uiState.value.localNodeId)
        val stored = saved().all.toMap()
        saved().edit().clear().commit()
        DoubleRatchetEngine.clearAllSessions()
        val creator = newViewModel()
        creator.receive(announce(o))
        val gid = creator.createMeshGroup("Team", listOf(o.id)).groupId
        idle()
        val sent = sentInvite(creator, gid)
        val key = keyOf(creator, gid)

        creator.persistentChatManager.wipeAllHistoryForDuress()
        saved().edit().clear().apply {
            stored.forEach { (k, value) ->
                when (value) {
                    is String -> putString(k, value)
                    is Boolean -> putBoolean(k, value)
                    is Int -> putInt(k, value)
                    is Long -> putLong(k, value)
                    is Float -> putFloat(k, value)
                    is Set<*> -> putStringSet(k, value.map { it.toString() }.toSet())
                }
            }
        }.commit()
        DoubleRatchetEngine.clearAllSessions()
        other = newViewModel()
        other.receive(sent)

        other.acceptGroupRequest(requests(other).single())
        assertEquals(key, keyOf(other, gid))
        other.leaveAndDeleteGroup(gid)
    }
}
