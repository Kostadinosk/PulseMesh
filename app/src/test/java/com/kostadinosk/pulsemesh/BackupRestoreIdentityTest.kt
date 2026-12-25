// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.viewmodel.MeshViewModel
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A backup names chats, contacts and group members by four characters. On the phone where it is restored the same
 * four characters can already stand for someone else, who must get nothing of it.
 */
@RunWith(RobolectricTestRunner::class)
class BackupRestoreIdentityTest : PeerIdentityTestBase() {

    /** A phone with nothing on it but what [heard] brought before the backup was restored. */
    private fun newPhone(vararg used: Phone, heard: MeshViewModel.() -> Unit = {}): MeshViewModel {
        clearChats(*used)
        setUp()
        return newViewModel().also { it.heard(); idle() }
    }

    private fun clearChats(vararg used: Phone) = newViewModel().run {
        persistentChatManager.getAllThreadIds().filter { it.startsWith("dm_") }.forEach { persistentChatManager.deleteThread(it) }
        used.size
    }

    private fun MeshViewModel.restore(json: String) {
        restoreAccountSnapshotFromJson(json)
        refreshConversationsList()
        idle()
    }

    private fun message(id: String, text: String) = JSONObject()
        .put("id", id).put("content", text).put("isIncoming", true).put("sourceCallsign", "Alpha")
        .put("timestamp", System.currentTimeMillis() - 3_600_000L)

    /** What 2.4.9 writes: keys, chats, group members and some claims under the short ID, and no owners. */
    private fun oldBackup(p: Phone, withKey: Boolean = true, claimedAs: String? = null, group: String? = null): String {
        val root = JSONObject()
            .put("v", 1)
            .put("peerPublicKeys", JSONObject().apply { if (withKey) put(p.id.takeLast(4), p.pk) })
            .put("threads", JSONObject().put("dm_${p.short}", JSONArray().put(message("m1", "private history")).put(message("m2", "more"))))
        if (claimedAs != null) {
            root.put(
                "knownClaims",
                JSONArray().put(
                    JSONObject().put("username", claimedAs).put("displayName", "Alpha").put("nodeId", p.short)
                        .put("publicKeyBase64", p.pk).put("claimedAt", 1L)
                )
            )
        }
        if (group != null) {
            root.put(
                "groups",
                JSONArray().put(
                    JSONObject().put("groupId", group).put("groupName", "Team").put("memberIdsCsv", p.short)
                        .put("groupKeyBase64", TacticalE2eeManager.generateGroupAesKeyBase64())
                )
            )
        }
        return root.toString()
    }

    private val history = setOf("private history", "more")

    /** The chat in which the restored messages are. All of them, and together. */
    private fun MeshViewModel.historyThread(): String {
        val found = persistentChatManager.getAllThreadIds().filter { t -> contents(t).any { it in history } }
        assertEquals("in one chat", 1, found.size)
        assertTrue("no message is lost", contents(found.single()).containsAll(history))
        return found.single()
    }

    private fun assertAttackerGetsNothing(vm: MeshViewModel, attacker: Phone) {
        vm.receive(announce(attacker), packet(attacker, "GPS_BEACON").signedBy(attacker), dm(vm, attacker, "from the attacker"))
        val thread = vm.historyThread()
        assertFalse("from the attacker" in vm.contents(thread))
        assertNotEquals(attacker.id, vm.prefs.peerIds.resolve(thread.removePrefix("dm_")))
        vm.write(thread, "my reply").forEach { assertNull(opens(vm, attacker, it)) }
    }

    @Test
    fun `a look-alike heard before the restore gets nothing of the contact's chat`() {
        val (real, attacker) = lookAlikes()
        val source = newPhone(real, attacker)
        source.receive(announce(real), dm(source, real, "private history"), dm(source, real, "more"))
        val backup = source.buildEncryptedAccountSnapshotJson()
        val withoutOwners = JSONObject(backup).apply { remove("shortIdOwners") }.toString()
        for (json in listOf(backup, withoutOwners, oldBackup(real))) for (wrote in listOf(false, true)) {
            val vm = newPhone(real, attacker) {
                receive(announce(attacker))
                if (wrote) receive(dm(this, attacker, "hello"))
            }
            vm.restore(json)
            assertAttackerGetsNothing(vm, attacker)
            assertEquals("dm_${real.id}", vm.historyThread())
            assertEquals(real.pk, vm.prefs.getPeerPublicKey(real.id))
            assertTrue(vm.write("dm_${real.id}", "for real").any { opens(vm, real, it) == "for real" })
            vm.receive(announce(real), dm(vm, real, "it is me"))
            assertTrue("it is me" in vm.contents(vm.historyThread()))
            assertEquals("a second restore changes nothing", vm.historyThread(), vm.apply { restore(json) }.historyThread())
        }
    }

    @Test
    fun `a look-alike of a browser contact gets nothing either`() {
        val web = browser("0x00C0FFEE1234A7C1")
        val attacker = browser("0x0BAD0BAD0BADA7C1")
        val source = newPhone(web, attacker)
        source.receive(announce(web), dm(source, web, "private history"), dm(source, web, "more"))
        val backup = source.buildEncryptedAccountSnapshotJson()
        val vm = newPhone(web, attacker) { receive(announce(attacker)) }
        vm.restore(backup)
        assertAttackerGetsNothing(vm, attacker)
        assertEquals("dm_${web.id}", vm.historyThread())
    }

    @Test
    fun `someone who used the contact's own ID before the restore gets nothing`() {
        val web = browser("0x00C0FFEE1234A7C2")
        val attacker = browser(web.id)
        val source = newPhone(web)
        source.receive(announce(web), dm(source, web, "private history"), dm(source, web, "more"))
        val backup = source.buildEncryptedAccountSnapshotJson()
        val vm = newPhone(web) { receive(announce(attacker), dm(this, attacker, "send money")) }
        vm.restore(backup)
        assertEquals(web.pk, vm.prefs.getPeerPublicKey(web.id))
        assertEquals(history, vm.contents("dm_${web.short}").toSet())
        vm.write("dm_${web.short}", "my reply").forEach { assertNull(opens(vm, attacker, it)) }
        assertTrue(vm.persistentChatManager.getAllThreadIds().any { "send money" in vm.contents(it) })
    }

    @Test
    fun `an old browser chat waits for the contact and never goes to a look-alike or a copied key`() {
        val attacker = phone()
        val web = browser("0x00C0FFEE1234" + attacker.id.takeLast(4))
        // The look-alike uses its own key: the chat goes under the ID that the saved key stands for.
        var vm = newPhone(web, attacker) { receive(announce(attacker), dm(this, attacker, "hello")) }
        vm.restore(oldBackup(web))
        assertAttackerGetsNothing(vm, attacker)
        assertEquals(TacticalE2eeManager.derive64BitNodeId(web.pk), vm.prefs.peerIds.resolve(vm.historyThread().removePrefix("dm_")))

        // The look-alike copied the contact's key first, and shows its own later.
        vm = newPhone(web, attacker) { receive(announce(web, srcId = attacker.id)) }
        vm.restore(oldBackup(web))
        assertAttackerGetsNothing(vm, attacker)
        vm.receive(dm(vm, web, "it is me"))
        assertEquals("dm_${web.short}", vm.historyThread())
        assertTrue("it is me" in vm.contents(vm.historyThread()))

        // The contact itself was heard first.
        vm = newPhone(web, attacker) { receive(announce(web)) }
        vm.restore(oldBackup(web))
        vm.receive(dm(vm, web, "it is me"))
        assertTrue("it is me" in vm.contents(vm.historyThread()))
        assertEquals(web.id, vm.prefs.peerIds.resolve(web.short))

        // It even wrote first, so the key is proven.
        vm = newPhone(web, attacker) { receive(announce(web), dm(this, web, "new phone?")) }
        vm.restore(oldBackup(web))
        assertEquals(history + "new phone?", vm.contents("dm_${web.short}").toSet())
        assertEquals("dm_${web.short}", vm.historyThread())
    }

    @Test
    fun `a chat without any key keeps to itself`() {
        val (real, attacker) = lookAlikes()
        val vm = newPhone(real, attacker) { receive(announce(attacker)) }
        vm.restore(oldBackup(real, withKey = false))
        assertAttackerGetsNothing(vm, attacker)
        val thread = vm.historyThread()
        assertEquals("dm_0xFFFFFFFFFFFF" + real.id.takeLast(4), thread)
        val before = vm.contents(thread)
        // Nobody can take the made-up ID by announcing it.
        vm.receive(
            announce(attacker, srcId = thread.removePrefix("dm_")),
            dm(vm, attacker, "mine", srcId = thread.removePrefix("dm_")),
            packet(attacker, "CHAT", "plain", srcId = thread.removePrefix("dm_"), dst = vm.uiState.value.localNodeId)
        )
        assertNull(vm.prefs.getPeerPublicKey(thread.removePrefix("dm_")))
        assertEquals(before, vm.contents(thread))
        vm.restore(oldBackup(real, withKey = false))
        assertEquals(thread, vm.historyThread())
    }

    @Test
    fun `a chat without a key does not go to a newcomer after the restore`() {
        val (real, attacker) = lookAlikes()
        // One backup has no key at all, the other was made by 2.5.0 and knows the look-alike's key and that the chat is not its own.
        val noOwner = JSONObject(oldBackup(real, withKey = false)).put("shortIdOwners", JSONObject())
            .put("peerPublicKeys", JSONObject().put(attacker.id.removePrefix("0x"), attacker.pk)).toString()
        for (json in listOf(oldBackup(real, withKey = false), noOwner)) {
            newPhone(real, attacker).run { restore(json); receive(announce(attacker)) }
            val vm = newViewModel()
            idle()
            assertAttackerGetsNothing(vm, attacker)
            assertEquals("dm_${real.short}", vm.historyThread())
        }
    }

    @Test
    fun `a backup restored on the phone it is from changes nothing`() {
        val web = browser("0x00C0FFEE1234A7C4")
        val vm = newPhone(web) { receive(announce(web), dm(this, web, "private history"), dm(this, web, "more")) }
        vm.write("dm_${web.short}", "my reply")
        val before = vm.contents("dm_${web.short}")
        vm.restore(vm.buildEncryptedAccountSnapshotJson())
        assertEquals(before, vm.contents("dm_${web.short}"))
        assertEquals("dm_${web.short}", vm.historyThread())
        // The contact changed its key since the backup. It is still the chat this phone's user wrote in.
        val backup = vm.buildEncryptedAccountSnapshotJson()
        val next = browser(web.id)
        vm.receive(dm(vm, next, "new browser"))
        assertEquals(next.pk, vm.prefs.getPeerPublicKey(web.id))
        vm.restore(backup)
        assertEquals("dm_${web.short}", vm.historyThread())
        assertTrue("new browser" in vm.contents("dm_${web.short}"))
    }

    @Test
    fun `a chat without a key is not copied when it is restored on the phone it is from`() {
        for (id in listOf("0xA7F1", "0x00C0FFEE1234A7F2")) for (isAnswered in listOf(false, true)) for (isLater in listOf(false, true)) {
            val guest = browser(id)
            val vm = newPhone(guest)
            val me = vm.uiState.value.localNodeId
            vm.receive(packet(guest, "CHAT", "private history", dst = me, pk = ""), packet(guest, "CHAT", "more", dst = me, pk = ""))
            if (isAnswered) vm.sendMessageInThread("dm_$id", "my answer")
            idle()
            val backup = vm.buildEncryptedAccountSnapshotJson()
            if (isLater) vm.receive(packet(guest, "CHAT", "after the backup", dst = me, pk = ""))
            val before = vm.contents("dm_$id")
            for (time in 1..2) {
                vm.restore(backup)
                val row = "$id, answered=$isAnswered, later=$isLater, time $time"
                assertEquals(row, "dm_$id", vm.historyThread())
                assertEquals(row, before.sorted(), vm.contents("dm_$id").sorted())
                assertTrue(row, vm.persistentChatManager.getAllThreadIds().none { "FFFFFFFFFFFF" in it })
            }
            // Some messages were deleted here since. The backup brings them back into the same chat.
            if (isLater) continue
            vm.deleteMessageForMe(vm.persistentChatManager.getPacketsForThread("dm_$id").first { it.content == "more" }.id)
            vm.restore(backup)
            assertEquals("dm_$id", vm.historyThread())
        }
    }

    @Test
    fun `a stranger cannot make its chat look like the one in the backup`() {
        for (withKey in listOf(false, true)) for (how in listOf("same packet ID", "same text", "same packet", "same packet and more")) {
            for (id in listOf("0xA7F3", "0x00C0FFEE1234A7F4")) {
                val contact = browser(id)
                val attacker = browser(id)
                val json = JSONObject(oldBackup(contact, withKey))
                if (withKey && id.length > 6) json.put("peerPublicKeys", JSONObject().put(id.removePrefix("0x"), contact.pk))
                val chat = json.getJSONObject("threads").getJSONArray("dm_${contact.short}")
                json.put("threads", JSONObject().put("dm_$id", chat))
                val at = chat.getJSONObject(0).getLong("timestamp")
                val vm = newPhone(contact) {
                    val me = uiState.value.localNodeId
                    val copy = packet(attacker, "CHAT", "private history", dst = me, pk = "", id = "m1").copy(timestamp = at)
                    when (how) {
                        "same packet ID" -> receive(copy.copy(payload = "send money"))
                        "same text" -> receive(copy.copy(packetId = "other"))
                        else -> receive(copy)
                    }
                    if (how == "same packet and more") receive(packet(attacker, "CHAT", "send money", dst = me, pk = ""))
                    receive(announce(attacker))
                }
                vm.restore(json.toString())
                vm.receive(announce(attacker), packet(attacker, "HEARTBEAT"))
                val row = "$id, key=$withKey, $how"
                val thread = vm.persistentChatManager.getAllThreadIds().single { "more" in vm.contents(it) }
                assertTrue(row, vm.contents(thread).containsAll(history))
                assertFalse("$row: the stranger's words", "send money" in vm.contents(thread))
                vm.write(thread, "my reply").forEach { assertNull("$row: reads the reply", opens(vm, attacker, it)) }
                assertNotEquals(row, attacker.pk, vm.prefs.getPeerPublicKey(vm.fullId(thread.removePrefix("dm_"))))
            }
        }
    }

    @Test
    fun `a stranger who repeats the whole chat and adds to it gets neither the key nor the reply`() {
        for (id in listOf("0xA7F5", "0x00C0FFEE1234A7F6")) for (withKey in listOf(false, true)) {
            val contact = browser(id)
            val attacker = browser(id)
            val json = JSONObject(oldBackup(contact, withKey))
            if (withKey && id.length > 6) json.put("peerPublicKeys", JSONObject().put(id.removePrefix("0x"), contact.pk))
            val chat = json.getJSONObject("threads").getJSONArray("dm_${contact.short}")
            json.put("threads", JSONObject().put("dm_$id", chat))
            val vm = newPhone(contact) {
                val me = uiState.value.localNodeId
                for (i in 0 until chat.length()) {
                    val old = chat.getJSONObject(i)
                    receive(packet(attacker, "CHAT", old.getString("content"), dst = me, pk = "", id = old.getString("id")).copy(timestamp = old.getLong("timestamp")))
                }
                receive(packet(attacker, "CHAT", "send money", dst = me, pk = ""), announce(attacker))
            }
            vm.restore(json.toString())
            vm.receive(announce(attacker))
            val row = "$id, key=$withKey"
            val thread = "dm_" + vm.prefs.peerIds.uiIdOf(id)
            assertTrue(row, vm.contents(thread).containsAll(history))
            assertEquals(row, if (withKey) contact.pk else null, vm.prefs.getPeerPublicKey(id))
            if (withKey) assertFalse("$row: the stranger's words", "send money" in vm.contents(thread))
            vm.write(thread, "my reply").forEach { assertNull("$row: reads the reply", opens(vm, attacker, it)) }
        }
    }

    @Test
    fun `a stranger who wrote without a key before the restore does not get the contact's chat`() {
        val byKey = phone()
        val web = browser("0xA7E1")
        val unknown = phone()
        val source = newPhone(byKey)
        source.receive(announce(byKey), dm(source, byKey, "private history"), dm(source, byKey, "more"))
        val backup = source.buildEncryptedAccountSnapshotJson()
        val cases = listOf(
            byKey to backup, byKey to oldBackup(byKey), web to oldBackup(web),
            unknown to oldBackup(unknown, withKey = false),
            unknown to JSONObject(oldBackup(unknown, withKey = false)).put("shortIdOwners", JSONObject()).toString()
        )
        for ((contact, json) in cases) {
            val attacker = phone()
            val vm = newPhone(contact) {
                receive(packet(attacker, "CHAT", "from the stranger", dst = uiState.value.localNodeId, srcId = contact.short, pk = ""))
            }
            assertEquals(listOf("from the stranger"), vm.contents("dm_${contact.short}"))
            vm.restore(json)
            // A message encrypted with another key replaces the key of an unverified browser contact, with a warning
            // (PeerKeyPolicyTest). That is about contacts with a key, so it is left out for the browser here.
            vm.receive(announce(attacker, srcId = contact.short), packet(attacker, "HEARTBEAT", srcId = contact.short))
            if (contact !== web) vm.receive(dm(vm, attacker, "hello", srcId = contact.short))
            val thread = vm.historyThread()
            assertFalse("from the stranger" in vm.contents(thread))
            assertTrue("no message is lost", vm.persistentChatManager.getAllThreadIds().any { "from the stranger" in vm.contents(it) })
            vm.write(thread, "my reply").forEach { assertNull(opens(vm, attacker, it)) }
            if (contact === unknown) continue
            assertEquals("dm_${contact.short}", thread)
            vm.receive(announce(contact), dm(vm, contact, "it is me"))
            assertTrue("it is me" in vm.contents(thread))
            assertTrue(vm.write(thread, "for the contact").any { opens(vm, contact, it) == "for the contact" })
        }
    }

    @Test
    fun `a backup chat without a key does not go to someone who used its full ID here`() {
        val attacker = browser("0x00C0FFEE1234A7E2")
        val json = JSONObject().put("v", 1).put("shortIdOwners", JSONObject()).put(
            "threads", JSONObject().put("dm_${attacker.id}", JSONArray().put(message("m1", "private history")).put(message("m2", "more")))
        ).toString()
        for (wrote in listOf(false, true)) {
            val vm = newPhone(attacker) { receive(announce(attacker)); if (wrote) receive(dm(this, attacker, "hello")) }
            vm.restore(json)
            assertAttackerGetsNothing(vm, attacker)
        }
    }

    @Test
    fun `this phone's own group entry stays when an account is restored`() {
        for (heardOldPhone in listOf(false, true)) {
            val old = phone()
            val friend = phone()
            val vm = newPhone(old, friend) { if (heardOldPhone) receive(announce(old), packet(old, "HEARTBEAT")) }
            // A login sets the ID of the account before the restore, and the one on the screen only afterwards.
            vm.prefs.nodeId = old.id
            val root = JSONObject(oldBackup(friend, group = "GRP-3"))
            root.getJSONArray("groups").getJSONObject(0).put("memberIdsCsv", "${friend.short},${old.short}")
            vm.restore(root.toString())
            assertEquals(listOf(friend.short, old.short), vm.prefs.loadMeshGroups().single { it.groupId == "GRP-3" }.memberIds)
        }
    }

    @Test
    fun `names and group members of a backup mean the contact and not the look-alike`() {
        val (real, attacker) = lookAlikes()
        val vm = newPhone(real, attacker) { receive(announce(attacker)) }
        vm.restore(oldBackup(real, claimedAs = "alpha", group = "GRP-1"))
        assertEquals(real.id, vm.prefs.getUsernameClaim("alpha")!!.nodeId)
        assertNull(vm.prefs.findUsernameClaimByNodeId(attacker.id))
        assertEquals(listOf(real.id), vm.prefs.loadMeshGroups().single { it.groupId == "GRP-1" }.memberIds)
    }

    @Test
    fun `a clean new phone gets everything where it was`() {
        val real = phone()
        val web = browser("0x00C0FFEE1234A7C3")
        for (p in listOf(real, web)) {
            val vm = newPhone(p)
            vm.restore(oldBackup(p, claimedAs = "alpha", group = "GRP-2"))
            assertEquals("dm_${p.short}", vm.historyThread())
            assertEquals("alpha", vm.prefs.findUsernameClaimByNodeId(vm.fullId(p.short))?.username)
            assertTrue(vm.write("dm_${p.short}", "reply").any { opens(vm, p, it) == "reply" })
            vm.receive(announce(p), dm(vm, p, "it is me"))
            assertEquals(p.id, vm.prefs.peerIds.resolve(p.short))
            assertEquals(history + setOf("reply", "it is me"), vm.contents("dm_${p.short}").toSet())
            val unkeyed = newPhone(p)
            unkeyed.restore(oldBackup(p, withKey = false))
            assertEquals("dm_${p.short}", unkeyed.historyThread())
        }
    }

    private fun MeshViewModel.fullId(id: String) = prefs.peerIds.resolve(id)
}
