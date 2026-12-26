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

    /** The proof of 2.5.0, one tag for each member (see docs/PROTOCOL.md section 10). */
    private fun tag(from: Phone, pk: String, kind: String, gid: String, to: String, name: String, m: String, v: Long, key: String): String {
        val keyHash = if (key.isEmpty()) "" else hex(MessageDigest.getInstance("SHA-256").digest(Base64.decode(key, Base64.DEFAULT)))
        val text = JSONArray(listOf("PM_GROUP_V3", kind, gid, hexId(from), to, name, m, v, keyHash)).toString()
        val secret = TacticalE2eeManager.computeEcdhSharedSecret(from.keys.privateKeyBase64, pk)
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(secret, "HmacSHA256")) }
        return Base64.encodeToString(mac.doFinal(text.toByteArray()).copyOf(16), Base64.NO_WRAP)
    }

    /** An invitation or update for this phone. With [v] null it is one of 2.4.9. */
    private fun invite(
        vm: MeshViewModel, from: Phone, key: String, members: List<Phone>, v: Long?,
        gid: String = "g1", name: String = "Team", srcId: String = from.id, id: String = "ginv_${gid}_${++seq}"
    ): WireMeshPacket {
        val keys = JSONObject().put(ends(myId(vm)), wrapFor(from, vm.prefs.ecPublicKey, key))
        val full = members.map { hexId(it) } + myHex(vm)
        if (v != null) {
            val m = full.joinToString(",")
            val tags = JSONArray()
            full.forEach {
                tags.put(if (it == myHex(vm)) tag(from, vm.prefs.ecPublicKey, "invite", gid, it, name, m, v, key) else "")
            }
            keys.put("pm3", JSONObject().put("v", v).put("m", m).put("t", tags))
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
        return plain.copy(encryptedKeysJson = JSONObject().put("pm3", JSONObject().put("v", v).put("m", m).put("t", tags)).toString())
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
        vm.receive(invite(vm, a, key, listOf(a), null))
        assertEquals(key, keyOf(vm))
    }

    @Test
    fun aGroupStoredBy249StaysAndItsMembersCanChangeIt() {
        var vm = newViewModel()
        val a = phone()
        vm.receive(announce(a))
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
        vm.receive(invite(vm, a, newKey(), listOf(a), Long.MAX_VALUE / 4))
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
            v3.getString("m"), v3.getLong("v"), keyHash)).toString()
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
