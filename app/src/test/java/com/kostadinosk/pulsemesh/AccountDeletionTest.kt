// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord
import com.kostadinosk.pulsemesh.model.MeshPacket
import com.kostadinosk.pulsemesh.model.PacketType
import com.kostadinosk.pulsemesh.viewmodel.MeshViewModel
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Erasing an account when other accounts were used on the same phone. Sign-up and login are the real ones. */
@RunWith(RobolectricTestRunner::class)
class AccountDeletionTest : LocalRelayTestBase() {

    private var clock = System.currentTimeMillis() - 3_600_000L

    private fun MeshViewModel.put(thread: String, id: String, from: String, to: String, incoming: Boolean, transport: String = "BLE 1M") =
        persistentChatManager.savePacket(
            thread,
            MeshPacket(
                id = id, sourceId = from, destId = to, type = PacketType.TEXT, content = "text $id", hops = 0, transport = transport,
                sourceCallsign = if (incoming) "Kim" else "${uiState.value.operatorCallsign} (Self)",
                rawHexBadge = "[$id | E2EE]", isIncoming = incoming, timestamp = ++clock
            )
        )

    /** What a user gets and writes: one direct chat, the public channel. */
    private fun MeshViewModel.chat(name: String, peer: String) {
        val me = uiState.value.localNodeId
        put("dm_$peer", "${name}Out", me, peer, incoming = false)
        put("dm_$peer", "${name}In", peer, me, incoming = true)
        put("dm_$peer", "${name}In2", peer, "0x" + me.takeLast(4), incoming = true)
        put("channel_primary", "${name}Pub", me, "ALL", incoming = false)
    }

    private fun MeshViewModel.unassignable(peer: String) {
        put("group_g", "group", peer, "g", incoming = true)
        put("dm_$peer", "portal", "0xWEB1", peer, incoming = true, transport = "WEB PORTAL")
    }

    private fun MeshViewModel.left(): Set<String> = persistentChatManager.getAllThreadIds()
        .flatMap { t -> persistentChatManager.getPacketsForThreadPaged(t, 999, 0).map { it.id } }.toSet()

    private fun of(name: String) = setOf("${name}Out", "${name}In", "${name}In2", "${name}Pub")

    private fun MeshViewModel.erase(name: String) =
        if (name == uiState.value.claimedUsername) deleteAllAccountInformation(name, "", "")
        else deleteAllAccountInformation(name, passphrase, recovery.getValue(name))

    /** As after signing out: the next account gets a key, and so an ID, that is not the earlier account's. */
    private fun ownKeyForTheNextAccount() = newViewModel().prefs.run {
        claimedUsername = ""
        rotateEncryptionKey()
    }

    private fun isNoticed(msg: String) = "another account used this phone" in msg

    /** Ann signs up here, then Bob logs in, who has a key of his own. */
    private fun annThenBob(restarts: Boolean, peer: String = "0x2222"): MeshViewModel {
        makeElsewhere("bob")
        var vm = newViewModel().enter("ann", isLogin = false)
        vm.chat("ann1", "0x1111")
        if (restarts) vm = newViewModel()
        vm.chat("ann2", "0x1111")
        vm.enter("bob", isLogin = true)
        vm.chat("bob1", peer)
        if (restarts) vm = newViewModel()
        vm.chat("bob2", peer)
        vm.unassignable("0x3333")
        vm.put("channel_primary", "others", "0x4444", "ALL", incoming = true)
        return vm
    }

    private val kept = setOf("group", "portal", "others")

    @Test
    fun `each of two accounts can be erased without the other`() {
        for (restarts in listOf(false, true)) for (peer in listOf("0x2222", "0x1111")) for (gone in listOf("ann", "bob")) {
            if (!restarts && peer == "0x1111") continue
            val row = "restarts=$restarts peer=$peer erased=$gone"
            setUp()
            newViewModel().persistentChatManager.wipeAllHistoryForDuress()
            users.clear()
            val vm = annThenBob(restarts, peer)
            val other = if (gone == "ann") "bob" else "ann"
            val (ok, msg) = vm.erase(gone)
            assertTrue("$row $msg", ok && isNoticed(msg))
            assertEquals(row, of(other + "1") + of(other + "2") + kept, newViewModel().left())
        }
    }

    @Test
    fun `after one account is erased the other can be erased completely`() {
        val vm = annThenBob(restarts = true)
        assertTrue(vm.erase("bob").first)
        val next = newViewModel()
        next.chat("nobody", "0x1111")
        val (ok, msg) = next.erase("ann")
        assertTrue(msg, ok)
        assertEquals("what was written without an account stays", of("nobody") + kept, newViewModel().left())
    }

    @Test
    fun `erasing the only account leaves nothing of it`() {
        val vm = newViewModel()
        vm.chat("before", "0x1111")
        vm.enter("ann", isLogin = false)
        vm.chat("ann1", "0x1111")
        val next = newViewModel()
        next.chat("ann2", "0x1111")
        next.unassignable("0x3333")
        next.put("channel_primary", "others", "0x4444", "ALL", incoming = true)
        val (ok, msg) = next.erase("ann")
        assertTrue(msg, ok)
        assertFalse(msg, isNoticed(msg))
        assertEquals(setOf("others"), newViewModel().left())
        assertFalse("no trace of the account", saved().all.values.any { "\"ann\"" in it.toString() })
    }

    @Test
    fun `two accounts on one phone do not take each other's chats`() {
        for (gone in listOf("ann", "bob")) {
            setUp()
            newViewModel().persistentChatManager.wipeAllHistoryForDuress()
            users.clear()
            val vm = newViewModel().enter("ann", isLogin = false)
            vm.chat("ann1", "0x1111")
            newViewModel().chat("ann2", "0x1111")
            ownKeyForTheNextAccount()
            val second = newViewModel().enter("bob", isLogin = false)
            second.chat("bob1", "0x2222")
            val third = newViewModel()
            third.chat("bob2", "0x2222")
            val (ok, msg) = third.erase(gone)
            assertTrue(msg, ok && isNoticed(msg))
            val left = newViewModel().left()
            val other = if (gone == "ann") "bob" else "ann"
            assertTrue("$gone: $left", left.containsAll(of(other + "1") + of(other + "2")))
            assertTrue("$gone: $left", left.none { it in of(gone + "1") })
        }
    }

    @Test
    fun `two accounts that share one key do not take each other's chats`() {
        for (gone in listOf("ann", "bob")) {
            setUp()
            newViewModel().persistentChatManager.wipeAllHistoryForDuress()
            users.clear()
            val vm = newViewModel().enter("ann", isLogin = false)
            vm.chat("ann1", "0x1111")
            newViewModel().chat("ann2", "0x1111")
            val second = newViewModel().enter("bob", isLogin = false)
            second.chat("bob1", "0x2222")
            val third = newViewModel()
            third.chat("bob2", "0x2222")
            val (_, msg) = third.erase(gone)
            // Both sent under the ID of the one key, so what is whose cannot be told: the other's messages stay.
            assertTrue(msg, isNoticed(msg))
            val left = newViewModel().left()
            val other = if (gone == "ann") "bob" else "ann"
            assertTrue("$gone: $left", left.containsAll(of(other + "1") + of(other + "2")))
        }
    }

    @Test
    fun `erasing never reports success when nothing could be found`() {
        val first = newViewModel().enter("ann", isLogin = false)
        val vm = newViewModel()
        assertEquals("sign-up uses the key's ID at once", first.uiState.value.localNodeId, vm.uiState.value.localNodeId)
        vm.chat("ann2", "0x1111")
        vm.enter("bob", isLogin = false)
        newViewModel().chat("bob2", "0x2222")
        val (ok, msg) = newViewModel().erase("ann")
        assertFalse(msg, ok)
        assertTrue(msg, isNoticed(msg))
        assertEquals(of("ann2") + of("bob2"), newViewModel().left())
    }

    @Test
    fun `earlier IDs of an account belong to it`() {
        for (gone in listOf("ann", "bob")) {
            setUp()
            newViewModel().persistentChatManager.wipeAllHistoryForDuress()
            users.clear()
            makeElsewhere("bob")
            val vm = newViewModel().enter("ann", isLogin = false)
            vm.chat("ann1", "0x1111")
            vm.rotateEncryptionKeys()
            vm.chat("ann2", "0x1111")
            vm.regenerateNodeId()
            vm.chat("ann3", "0x1111")
            vm.enter("bob", isLogin = true)
            vm.chat("bob1", "0x2222")
            vm.rotateEncryptionKeys()
            newViewModel().chat("bob2", "0x2222")
            val (ok, msg) = newViewModel().erase(gone)
            assertTrue(msg, ok)
            val ann = of("ann1") + of("ann2") + of("ann3")
            assertEquals(gone, if (gone == "ann") of("bob1") + of("bob2") else ann, newViewModel().left())
        }
    }

    @Test
    fun `a claim that someone sent does not keep chats`() {
        val vm = newViewModel().enter("ann", isLogin = false)
        val made = vm.uiState.value.localNodeId
        vm.chat("ann1", "0x1111")
        val next = newViewModel()
        val old = next.uiState.value.localNodeId
        next.chat("ann2", "0x1111")
        next.rotateEncryptionKeys()
        for ((i, id) in listOf(old, made).withIndex()) {
            val mallory = browser(id)
            val claim = TacticalE2eeManager.signUsernameClaim(
                UsernameClaimRecord(
                    username = "mallory$i", displayName = "Mal", nodeId = id, publicKeyBase64 = mallory.pk, saltHex = "00",
                    pinVault = "PV3:x", recoveryVault = "PV3:x", claimedAt = clock, claimVersion = 3
                ),
                mallory.keys.privateKeyBase64
            )
            next.receive(packet(mallory, "USERNAME_CLAIM", claim.toJson().toString(), dst = "BROADCAST", callsign = "Mal"))
            assertTrue(next.prefs.saveUsernameClaim(claim) || next.prefs.getUsernameClaim("mallory$i") != null)
        }
        val (ok, msg) = newViewModel().erase("ann")
        assertTrue(msg, ok)
        assertFalse(msg, isNoticed(msg))
        assertEquals(emptySet<String>(), newViewModel().left())
    }

    @Test
    fun `an erased account does not come back with its old claim`() {
        val vm = newViewModel().enter("ann", isLogin = false)
        val claim = vm.prefs.getUsernameClaim("ann")!!
        vm.chat("ann1", "0x1111")
        ownKeyForTheNextAccount()
        val bob = newViewModel().enter("bob", isLogin = false)
        bob.chat("bob1", "0x2222")
        val next = newViewModel()
        next.chat("bob2", "0x2222")
        assertTrue(next.erase("ann").first)
        next.receive(packet(phone(), "USERNAME_CLAIM", claim.toPublicWireJson().toString(), dst = "BROADCAST"))
        val (ok, msg) = newViewModel().erase("bob")
        assertTrue(msg, ok && !isNoticed(msg))
        assertEquals(emptySet<String>(), newViewModel().left())
    }

    @Test
    fun `an account that was never used here is erased without a notice`() {
        makeElsewhere("carol")
        val vm = newViewModel().enter("ann", isLogin = false)
        vm.chat("ann1", "0x1111")
        vm.unassignable("0x3333")
        vm.prefs.saveUsernameClaim(UsernameClaimRecord.fromJson(JSONObject(users.getValue("carol")))!!)
        val (ok, msg) = vm.erase("carol")
        assertTrue(msg, ok && !isNoticed(msg))
        assertEquals(of("ann1") + "group" + "portal", vm.left())
        assertNull(vm.prefs.getUsernameClaim("carol"))
    }

    @Test
    fun `accounts of an older version are told apart by their keys`() {
        for (gone in listOf("ann", "bob")) {
            setUp()
            newViewModel().persistentChatManager.wipeAllHistoryForDuress()
            users.clear()
            annThenBob(restarts = true)
            saved().edit().remove("local_accounts_v1").remove("local_accounts_filled").commit()
            val vm = newViewModel()
            val (ok, msg) = vm.erase(gone)
            assertTrue(msg, ok && isNoticed(msg))
            val other = if (gone == "ann") "bob" else "ann"
            assertEquals(gone, of(other + "1") + of(other + "2") + kept, newViewModel().left())
        }
    }

    @Test
    fun `an account from a backup file is one of this phone`() {
        makeElsewhere("carol")
        val other = newViewModel().enter("carol", isLogin = true)
        val file = MemoryFile()
        assertTrue(other.export(file, passphrase).first)
        setUp()
        val vm = newViewModel().enter("ann", isLogin = false)
        vm.chat("ann1", "0x1111")
        assertTrue(vm.import(file, passphrase).first)
        vm.chat("carol1", "0x2222")
        newViewModel().chat("carol2", "0x2222")
        val (ok, msg) = newViewModel().erase("carol")
        assertTrue(msg, ok && isNoticed(msg))
        assertEquals(of("ann1"), newViewModel().left())
    }

    @Test
    fun `the notice is in the language of the user and the duress wipe forgets all accounts`() {
        val vm = annThenBob(restarts = true)
        vm.setAppLanguage("el")
        val (ok, msg) = vm.erase("ann")
        assertTrue(msg, ok)
        assertTrue(msg, "άλλος λογαριασμός" in msg)
        assertTrue("bob" in saved().getString("local_accounts_v1", "").orEmpty())
        assertFalse("ann" in saved().getString("local_accounts_v1", "").orEmpty())
        vm.setDuressPin("9911")
        assertTrue(vm.verifyOrTriggerDuressWipe("9911"))
        assertNull(saved().getString("local_accounts_v1", null))
        newViewModel()
        assertNull(saved().getString("local_accounts_v1", null))
        assertTrue(JSONObject(saved().all.mapValues { it.value.toString() }).toString().let { "\"bob\"" !in it })
    }
}
