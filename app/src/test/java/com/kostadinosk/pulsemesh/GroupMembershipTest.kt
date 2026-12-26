// Copyright (c) 2026 Konstantinos Kourtis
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
import com.kostadinosk.pulsemesh.model.MeshGroup
import com.kostadinosk.pulsemesh.model.GroupRequest
import com.kostadinosk.pulsemesh.service.PeerKeyPolicy
import com.kostadinosk.pulsemesh.ui.screens.chat.GroupRequestCard
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import com.kostadinosk.pulsemesh.util.QrPairingAction
import com.kostadinosk.pulsemesh.viewmodel.MeshViewModel
import com.kostadinosk.pulsemesh.viewmodel.acceptGroupRequest
import com.kostadinosk.pulsemesh.viewmodel.declineGroupRequest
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

    private fun mark(key: String) = hex(MessageDigest.getInstance("SHA-256").digest(Base64.decode(key, Base64.DEFAULT))).take(12)

    /** The proof of 2.5.0, one tag for each member (see docs/PROTOCOL.md section 10). */
    private fun tag(
        from: Phone, pk: String, kind: String, gid: String, to: String, name: String, m: String, v: Long, key: String,
        base: Long = v - 1, removed: String = "", history: String = ""
    ): String {
        val keyHash = if (key.isEmpty()) "" else hex(MessageDigest.getInstance("SHA-256").digest(Base64.decode(key, Base64.DEFAULT)))
        val text = JSONArray(listOf("PM_GROUP_V3", kind, gid, hexId(from), to, name, m, v, keyHash, base, removed, history)).toString()
        val secret = TacticalE2eeManager.computeEcdhSharedSecret(from.keys.privateKeyBase64, pk)
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(secret, "HmacSHA256")) }
        return Base64.encodeToString(mac.doFinal(text.toByteArray()).copyOf(16), Base64.NO_WRAP)
    }

    /**
     * An invitation or update for this phone. With [v] null it is one of 2.4.9. The sender knows the states whose
     * keys are in [after] (by default the one this phone has) and says it dropped [removed] (by default whom this
     * phone lists and the sender does not).
     */
    private fun invite(
        vm: MeshViewModel, from: Phone, key: String, members: List<Phone>, v: Long?,
        gid: String = "g1", name: String = "Team", srcId: String = from.id, id: String = "ginv_${gid}_${++seq}",
        after: List<String>? = null, removed: List<String>? = null
    ): WireMeshPacket {
        val keys = JSONObject().put(ends(myId(vm)), wrapFor(from, vm.prefs.ecPublicKey, key))
        val full = members.map { hexId(it) } + myHex(vm)
        if (v != null) {
            val m = full.joinToString(",")
            val history = (after ?: listOfNotNull(keyOf(vm, gid))).map { mark(it) }.filter { it != mark(key) }
            val here = group(vm, gid)?.fullMemberIds.orEmpty()
            val dropped = removed?.map { "$it:$v:${mark(key)}" }
                ?: (here.filter { it !in full }.map { "$it:$v:${mark(key)}" })
            val r = dropped.joinToString(",")
            val h = history.joinToString(",")
            val tags = JSONArray()
            full.forEach {
                tags.put(
                    if (it != myHex(vm)) "" else
                        tag(from, vm.prefs.ecPublicKey, "invite", gid, it, name, m, v, key, v - 1, r, h)
                )
            }
            keys.put("pm3", JSONObject().put("v", v).put("m", m).put("b", v - 1).put("r", r).put("h", h).put("t", tags))
        }
        return packet(from, "GROUP_INVITE", TacticalE2eeManager.encryptWithGroupKey("Group $name", key)!!, dst = gid, srcId = srcId, id = id)
            .copy(groupId = gid, groupName = name, memberIdsCsv = full.joinToString(",") { "0x" + it.takeLast(4) },
                encryptedKeysJson = keys.toString())
    }

    private fun chat(from: Phone, key: String, text: String, gid: String = "g1", id: String = "gmsg_${++seq}", members: String = "") =
        packet(from, "GROUP_CHAT", TacticalE2eeManager.encryptWithGroupKey(text, key)!!, dst = gid, id = id)
            .copy(groupId = gid, groupName = "Team", memberIdsCsv = members)

    private fun leave(vm: MeshViewModel, from: Phone, v: Long?, gid: String = "g1", srcId: String = from.id): WireMeshPacket {
        val plain = packet(from, "GROUP_LEAVE", srcId, dst = gid, pk = if (v == null) "" else from.pk, srcId = srcId, id = "gleave_${++seq}")
            .copy(groupId = gid, groupName = "Team")
        if (v == null) return plain
        val m = myHex(vm)
        val tags = JSONArray(listOf(tag(from, vm.prefs.ecPublicKey, "leave", gid, m, "Team", m, v, "")))
        val block = JSONObject().put("v", v).put("m", m).put("b", v - 1).put("r", "").put("h", "").put("t", tags)
        return plain.copy(encryptedKeysJson = JSONObject().put("pm3", block).toString())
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
    private fun joined(vm: MeshViewModel, key: String, v: Long = 10): Pair<Phone, Phone> {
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
        vm.receive(leave(vm, lookAlike, 20))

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
        vm.receive(leave(vm, b, 40, srcId = a.id))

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

        // What a relaying phone can alter: name, member list, version and the wrapped key.
        vm.receive(update.copy(packetId = "n", groupName = "Mine"))
        val blocks = JSONObject(update.encryptedKeysJson)
        val v3 = blocks.getJSONObject("pm3")
        v3.put("m", v3.getString("m") + "," + hexId(mallory)).put("t", v3.getJSONArray("t").put(""))
        vm.receive(update.copy(packetId = "m", encryptedKeysJson = blocks.toString()))
        val later = JSONObject(update.encryptedKeysJson)
        later.getJSONObject("pm3").put("v", 99)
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

    // --- Leaving --------------------------------------------------------------------------------

    @Test
    fun onlyTheMemberCanSayThatTheyLeft() {
        val vm = newViewModel()
        val key = newKey()
        val (a, b) = joined(vm, key)
        val mallory = phone()

        vm.receive(leave(vm, a, null))
        vm.receive(leave(vm, mallory, 10, srcId = a.id))
        vm.receive(leave(vm, b, 10, srcId = a.id))
        assertUnchanged(vm, key, a, b)

        vm.receive(leave(vm, a, 10))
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
        for (v in listOf<Long?>(null, 10)) {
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
        vm.leaveAndDeleteGroup("g1")
        vm.receive(invite(vm, a, newKey(), listOf(a), 500))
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

        // A member can, and the user decides.
        val next = newKey()
        vm.receive(invite(vm, b, next, listOf(a, b), 50))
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
        vm.receive(invite(vm, mallory, newKey(), listOf(alice, mallory), 2, gid = "fam", name = "Family", after = listOf(key!!)))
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
        assertEquals(setOf(hexId(a), myHex(vm)), group(vm)!!.fullMemberIds!!.toSet())

        vm.receive(invite(vm, other, newKey(), listOf(a, other), 1, after = listOf(key)))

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

    private fun groupInvites(vm: MeshViewModel, gid: String = "g1") =
        vm.getPendingDtnPacketsSnapshot().filter { it.type == "GROUP_INVITE" && it.groupId == gid }

    private fun block(sent: WireMeshPacket) = JSONObject(sent.encryptedKeysJson).getJSONObject("pm3")

    @Test
    fun aChangeOfAMemberWhoMissedARemovalIsRefusedAndAnsweredOnce() {
        for (changes in 1..2) {
            setUp()
            var vm = newViewModel()
            vm.persistentChatManager.wipeAllHistoryForDuress()
            vm.dtnController.wipeAll()
            val (p, k10) = joinedBy(vm, 3)
            val (a, c, m) = p
            val k11 = newKey()
            vm.receive(invite(vm, a, k11, listOf(a, c), 11))
            vm = newViewModel()

            // C never heard of the removal and changes the group, once or twice.
            var known = listOf(k10)
            var last = ""
            for (i in 1..changes) {
                last = newKey()
                vm.receive(invite(vm, c, last, listOf(a, c, m), 10L + i, after = known, removed = emptyList()))
                known = listOf(last) + known
            }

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

        vm.receive(invite(vm, b, newKey(), listOf(a, b), 10, after = emptyList()))

        assertEquals(k11, keyOf(vm))
        assertEquals(k11, opened(vm, b, groupInvites(vm).single())!!.first)
    }

    @Test
    fun thisPhonesOutdatedChangeIsMadeAgainWithoutTheRemovedMember() {
        val vm = newViewModel()
        val (p, k10) = joinedBy(vm, 3)
        val (a, c, m) = p
        // Offline: this phone changes the key while A removes M.
        vm.rotateGroupKeyById("g1")
        idle()
        val mine = keyOf(vm)!!
        val theirs = newKey()

        vm.receive(invite(vm, a, theirs, listOf(a, c), 11, after = listOf(k10), removed = listOf(hexId(m))))
        idle()

        val now = keyOf(vm)!!
        assertNotEquals(mine, now)
        assertNotEquals(theirs, now)
        assertEquals(endsOf(vm, a, c), members(vm))
        val sent = groupInvites(vm).last()
        assertEquals(12L, block(sent).getLong("v"))
        assertEquals(now, opened(vm, a, sent)!!.first)
        assertNull(opened(vm, m, sent))
        assertTrue(block(sent).getString("r").contains(hexId(m)))
    }

    @Test
    fun aMemberAddedHereIsNotDroppedByAChangeMadeAtTheSameTime() {
        val vm = newViewModel()
        val (p, k10) = joinedBy(vm, 2)
        val (a, b) = p
        val d = contact(vm)
        vm.addGroupMember("g1", d.id)
        idle()
        val mine = keyOf(vm)!!

        vm.receive(invite(vm, b, newKey(), listOf(a, b), 12, after = listOf(k10), removed = emptyList()))
        idle()

        assertEquals(endsOf(vm, a, b, d), members(vm))
        val sent = groupInvites(vm).last()
        assertEquals(13L, block(sent).getLong("v"))
        assertNotEquals(mine, keyOf(vm))
        assertEquals(keyOf(vm), opened(vm, d, sent)!!.first)
    }

    @Test
    fun aMemberAddedMeanwhileIsNotDroppedByAnOutdatedChange() {
        val vm = newViewModel()
        val (p, k10) = joinedBy(vm, 2)
        val (a, b) = p
        val d = contact(vm)
        val k11 = newKey()
        vm.receive(invite(vm, a, k11, listOf(a, b, d), 11))

        vm.receive(invite(vm, b, newKey(), listOf(a, b), 12, after = listOf(k10), removed = emptyList()))

        assertUnchanged(vm, k11, a, b, d)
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
                val one = invite(vm, a, x, listOf(a, b, c), 11, after = listOf(k10), removed = emptyList())
                val two = invite(
                    vm, b, y, if (yRemoves) listOf(a, b) else listOf(a, b, c), 11, after = listOf(k10),
                    removed = if (yRemoves) listOf(hexId(c)) else emptyList()
                )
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

        vm.receive(invite(vm, m, newKey(), listOf(a, m), Long.MAX_VALUE / 2 - 1))
        assertEquals(k10, keyOf(vm))
        val next = newKey()
        vm.receive(invite(vm, a, next, listOf(a), 11))

        assertEquals(next, keyOf(vm))
        assertEquals(endsOf(vm, a), members(vm))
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
        val sent = groupInvites(vm).maxBy { block(it).getLong("v") }
        assertEquals(keyOf(vm), opened(vm, b, sent)!!.first)
        assertFalse(block(sent).getString("r").contains(hexId(b)))
    }

    @Test
    fun theNoticeDoesNotAskForAChangeFromThisPhone() {
        val vm = newViewModel()
        val (p, _) = joinedBy(vm, 2)

        vm.receive(chat(p[0], newKey(), "one"), chat(p[0], newKey(), "two"))

        val notices = vm.contents("group_g1").filter { it.contains("could not be read") }
        assertEquals(1, notices.size)
        assertTrue(notices.single(), notices.single().contains("could not be read: 2"))
        assertTrue(notices.single().contains("Do not change the group on this phone"))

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

    private fun join(vm: MeshViewModel, from: Phone, key: String, v: Long, gid: String = "g1"): WireMeshPacket {
        val to = myHex(vm)
        val withKey = tag(from, vm.prefs.ecPublicKey, "join", gid, to, "Team", to, v, key)
        val without = tag(from, vm.prefs.ecPublicKey, "join", gid, to, "Team", to, v, "")
        val block = JSONObject().put("v", v).put("m", to).put("b", v - 1).put("r", "").put("h", "")
            .put("t", JSONArray(listOf(withKey))).put("i", JSONArray(listOf(without)))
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

        vm.receive(join(vm, q, k10, 10))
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

            vm.receive(join(vm, q, if (case == "wrong key") newKey() else k10, 10))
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

        vm.importInstantJoinQrPayload("pulsemesh://join?id=${shower.id}&pk=$pk&gid=g1&gn=Team&gv=7&gk=$gk")
        idle()

        val asked = joins(vm).single()
        assertEquals(shower.id, asked.dstNodeId)
        assertEquals(7L, block(asked).getLong("v"))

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
        val (p, k10) = joinedBy(vm, 1)
        val a = p[0]
        val d = contact(vm)
        val k11 = newKey()
        val k12 = newKey()
        val adds = invite(vm, a, k11, listOf(a, d), 11)
        val byD = invite(vm, d, k12, listOf(a, d), 12, after = listOf(k11, k10), removed = emptyList())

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
        vm.receive(invite(vm, b, new, listOf(a, b), 11, after = listOf(old)))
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

        vm.receive(leave(vm, a, null))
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
        val (p, k10) = joinedBy(vm, 3)
        val (a, m, n) = p
        // This phone removes M while A, offline, removes N and then changes the key once more.
        vm.removeGroupMember("g1", group(vm)!!.memberIds.first { ends(it) == ends(m.id) })
        idle()
        val k11 = newKey()

        vm.receive(invite(vm, a, newKey(), listOf(a, m), 12, after = listOf(k11, k10), removed = listOf(hexId(n))))
        idle()

        assertEquals(endsOf(vm, a), members(vm))
        val sent = groupInvites(vm).maxBy { block(it).getLong("v") }
        assertEquals(13L, block(sent).getLong("v"))
        assertEquals(keyOf(vm), opened(vm, a, sent)!!.first)
        assertNull(opened(vm, m, sent))
        assertNull(opened(vm, n, sent))
    }

    @Test
    fun aMessageThatCannotBeReadIsStillNotedForAMissedChange() {
        val vm = newViewModel()
        val (p, k10) = joinedBy(vm, 2)
        val next = newKey()
        vm.receive(chat(p[0], next, "early"))
        vm.receive(invite(vm, p[0], next, p, 11))
        vm.receive(chat(p[1], k10, "in flight with the old key"))

        assertEquals(2, vm.contents("group_g1").count { it.contains("could not be read") })
    }

    @Test
    fun strangersWhoAskToJoinFillNothing() {
        val vm = newViewModel()
        vm.persistentChatManager.wipeAllHistoryForDuress()
        vm.dtnController.wipeAll()
        val (p, k10) = joinedBy(vm, 1)

        // Without a code on show there is nothing to answer, and with one there is one line for all of them.
        vm.receive(join(vm, phone(), newKey(), 10))
        assertTrue(joins(vm).isEmpty())
        assertFalse(vm.contents("group_g1").any { it.contains("was not added") })
        vm.noteGroupCodeShown("g1")
        repeat(4) { vm.receive(join(vm, phone(), newKey(), 10)) }

        assertUnchanged(vm, k10, p[0])
        assertEquals(1, vm.contents("group_g1").count { it.contains("was not added") })
    }

    @Test
    fun aNumberFarAheadIsNotBuiltUponEither() {
        val vm = newViewModel()
        val (p, k10) = joinedBy(vm, 2)
        val (a, m) = p
        vm.addGroupMember("g1", contact(vm).id)
        idle()
        val mine = keyOf(vm)

        vm.receive(invite(vm, m, newKey(), listOf(a, m), 5_000_000L, after = listOf(k10), removed = emptyList()))
        idle()

        assertEquals(mine, keyOf(vm))
        assertEquals(11L, group(vm)!!.version)
    }

    @Test
    fun aStateAfterALeaveIsKnownAsSuch() {
        val vm = newViewModel()
        val (p, k10) = joinedBy(vm, 3)
        val (a, b, c) = p
        vm.receive(leave(vm, c, 10))
        assertEquals(endsOf(vm, a, b), members(vm))
        val atLeave = group(vm)!!

        // A, who heard it too, sends the same state: nothing to answer.
        vm.dtnController.wipeAll()
        val removal = "${hexId(c)}:11:${atLeave.log.mark}:l"
        vm.receive(invite(vm, a, k10, listOf(a, b), 11, removed = listOf(), after = listOf(k10)).let { same ->
            stateWith(vm, a, same, k10, removal)
        })
        assertEquals(11L, group(vm)!!.version)
        assertTrue(groupInvites(vm).isEmpty())

        // B missed the leave and changes the group: C stays out.
        vm.receive(invite(vm, b, newKey(), listOf(a, b, c), 11, after = emptyList(), removed = emptyList()))
        assertUnchanged(vm, k10, a, b)
    }

    /** [sent] with [removal] as its remembered removals, tagged again by [from]. */
    private fun stateWith(vm: MeshViewModel, from: Phone, sent: WireMeshPacket, key: String, removal: String): WireMeshPacket {
        val keys = JSONObject(sent.encryptedKeysJson)
        val block = keys.getJSONObject("pm3")
        val list = block.getString("m").split(",")
        val tags = JSONArray()
        list.forEach {
            tags.put(
                if (it != myHex(vm)) "" else tag(
                    from, vm.prefs.ecPublicKey, "invite", sent.groupId, it, sent.groupName, block.getString("m"),
                    block.getLong("v"), key, block.getLong("b"), removal, block.getString("h")
                )
            )
        }
        block.put("r", removal).put("t", tags)
        return sent.copy(encryptedKeysJson = keys.toString())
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
        val list = v3.getString("m").split(",")
        val i = list.indexOf(hexId(p))
        if (i < 0) return null
        val key = TacticalE2eeManager.unwrapGroupKeyFromMember(
            blocks.getString(ends(p.id)), p.keys.privateKeyBase64, vm.prefs.ecPublicKey
        )!!
        // The tag: made with the secret of the two, over this phone as sender and [p] as recipient.
        val keyHash = hex(MessageDigest.getInstance("SHA-256").digest(Base64.decode(key, Base64.DEFAULT)))
        val text = JSONArray(listOf("PM_GROUP_V3", "invite", sent.groupId, myHex(vm), hexId(p), sent.groupName,
            v3.getString("m"), v3.getLong("v"), keyHash, v3.getLong("b"), v3.getString("r"), v3.getString("h"))).toString()
        val mac = Mac.getInstance("HmacSHA256").apply {
            init(SecretKeySpec(TacticalE2eeManager.computeEcdhSharedSecret(p.keys.privateKeyBase64, vm.prefs.ecPublicKey), "HmacSHA256"))
        }
        assertEquals(Base64.encodeToString(mac.doFinal(text.toByteArray()).copyOf(16), Base64.NO_WRAP),
            v3.getJSONArray("t").getString(i))
        return key to list
    }

    private fun sentInvite(vm: MeshViewModel, gid: String) =
        vm.getPendingDtnPacketsSnapshot().filter { it.type == "GROUP_INVITE" && it.groupId == gid }
            .maxByOrNull { JSONObject(it.encryptedKeysJson).getJSONObject("pm3").getLong("v") }!!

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
