// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord
import com.kostadinosk.pulsemesh.service.CompactMeshProtocol
import com.kostadinosk.pulsemesh.service.NodeReplacementProof
import com.kostadinosk.pulsemesh.service.PeerKeyPolicy
import com.kostadinosk.pulsemesh.service.SignedMeshPacketGuard
import com.kostadinosk.pulsemesh.viewmodel.AnnouncedIdentity
import com.kostadinosk.pulsemesh.viewmodel.MeshViewModel
import com.kostadinosk.pulsemesh.viewmodel.nodeReplacedPacket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Everyone can copy a public key into a packet. A contact's chat, key, mark and session go to a sender only if
 * it signs, or encrypts, with that key. In each test the attacker speaks first and then the real contact.
 */
@RunWith(RobolectricTestRunner::class)
class AttachedKeyIsNoProofTest : PeerIdentityTestBase() {

    /** What 2.4.9 saved: [slot] is the short ID (from packets) or the full one (from a QR code or a claim). */
    private fun saveAsOldVersion(p: Phone, slot: String, verified: Boolean, chat: String? = null) {
        val hex = slot.removePrefix("0x")
        val spk = org.json.JSONObject()
            .put("spkId", p.spk.spkId).put("spkPub", p.spk.publicKeyBase64).put("spkSig", p.spk.signatureBase64)
            .put("ik", p.pk).put("ts", 1L)
        val edit = saved().edit().putString("peer_pubkey_$hex", p.pk).putString("peer_spk_v3_$hex", spk.toString())
        if (verified) edit.putBoolean("peer_verified_$hex", true)
        if (chat != null) newViewModel().run { oldMessage(chat, "private history", incoming = true); idle() }
        edit.commit()
    }

    /** The user answers in [thread]: the contact can read it, the attacker cannot. */
    private fun assertOnlyReaches(vm: MeshViewModel, thread: String, contact: Phone, attacker: Phone, isPaused: Boolean = false) {
        val sent = vm.write(thread, "my reply")
        // Another key was offered for a verified contact: nothing leaves until the user checks.
        if (isPaused) return assertTrue("nothing is sent", sent.isEmpty())
        assertTrue("the reply was sent", sent.isNotEmpty())
        assertTrue(sent.all { opens(vm, attacker, it) == null })
        assertTrue(sent.any { opens(vm, contact, it) == "my reply" })
    }

    /** Everything an attacker can send with a copied key, then its own. */
    private fun attack(vm: MeshViewModel, contact: Phone, attacker: Phone) {
        vm.receive(
            packet(contact, "HEARTBEAT", srcId = attacker.id),
            packet(contact, "KEY_REQ", srcId = attacker.id),
            packet(contact, "HEARTBEAT", srcId = attacker.id, pk = ""),
            packet(contact, "CHAT", "hi", dst = vm.uiState.value.localNodeId, srcId = attacker.id),
            announce(contact, srcId = attacker.id),
            announce(attacker),
            packet(attacker, "GPS_BEACON").signedBy(attacker),
            dm(vm, attacker, "from the attacker"),
            packet(attacker, "KEY_RESYNC", dst = vm.uiState.value.localNodeId)
        )
    }

    // --- Contacts saved by 2.4.9 ---

    @Test
    fun `a browser contact saved under its short ID is not taken with a copied key`() {
        for (verified in listOf(true, false)) for (provesBySignature in listOf(true, false)) {
            setUp()
            val attacker = phone()
            val web = browser("0x00C0FFEE1234" + attacker.id.takeLast(4))
            val thread = "dm_${web.short}"
            saveAsOldVersion(web, web.short, verified, chat = thread)
            val vm = newViewModel()
            idle()

            attack(vm, web, attacker)
            assertEquals(verified, vm.prefs.isContactVerified(web.short))
            assertFalse(vm.prefs.isPeerExplicitlyVerified(attacker.id))
            assertEquals(listOf("private history"), vm.contents(thread))
            assertOnlyReaches(vm, thread, web, attacker)

            // The key alone does not show the real one either. A signature or a message does.
            vm.receive(announce(web))
            assertEquals(web.short, vm.prefs.peerIds.resolve(web.short))
            if (provesBySignature) vm.receive(packet(web, "GPS_BEACON").signedBy(web))
            vm.receive(dm(vm, web, "it is me"))
            assertEquals(web.id, vm.prefs.peerIds.resolve(web.short))
            assertEquals(web.pk, vm.prefs.getPeerPublicKey(web.id))
            assertEquals(verified, vm.prefs.isPeerExplicitlyVerified(web.id))
            assertEquals(setOf("private history", "my reply", "it is me"), vm.contents(thread).toSet())
            assertOnlyReaches(vm, thread, web, attacker)
        }
    }

    @Test
    fun `someone who poses as a saved browser contact before it speaks gets nothing of its chat`() {
        val attacker = phone()
        val web = browser("0x00C0FFEE1234A1B2")
        val thread = "dm_${web.short}"
        saveAsOldVersion(web, web.short, verified = true, chat = thread)
        val vm = newViewModel()
        idle()
        vm.receive(announce(attacker, srcId = web.id), dm(vm, attacker, "send money", srcId = web.id))
        assertEquals(listOf("private history"), vm.contents(thread))
        assertOnlyReaches(vm, thread, web, attacker)
        vm.receive(dm(vm, web, "it is me"))
        assertEquals(web.pk, vm.prefs.getPeerPublicKey(web.id))
        assertTrue(vm.prefs.isPeerExplicitlyVerified(web.id))
        assertEquals(setOf("private history", "my reply", "it is me"), vm.contents(thread).toSet())
        assertOnlyReaches(vm, thread, web, attacker)
    }

    @Test
    fun `a signature made for another ID claims nothing`() {
        val attacker = phone()
        val web = browser("0x00C0FFEE1234" + attacker.id.takeLast(4))
        saveAsOldVersion(web, web.short, verified = true)
        val vm = newViewModel()
        // The real signed packet, sent on under the attacker's ID. The signature names the ID it was made for.
        vm.receive(packet(web, "GPS_BEACON").signedBy(web).copy(srcNodeId = attacker.id))
        assertEquals(web.short, vm.prefs.peerIds.resolve(web.short))
        assertFalse(vm.prefs.isPeerExplicitlyVerified(attacker.id))
    }

    @Test
    fun `a message sent on under another ID does not hand the contact to that ID's key`() {
        for (verified in listOf(true, false)) {
            setUp()
            val attacker = phone()
            val web = browser("0x00C0FFEE1234" + attacker.id.takeLast(4))
            saveAsOldVersion(web, web.short, verified, chat = "dm_${web.short}")
            val vm = newViewModel()
            idle()
            vm.receive(dm(vm, web, "it is me", srcId = attacker.id), announce(attacker))
            assertOnlyReaches(vm, "dm_${web.short}", web, attacker, isPaused = verified)
        }
    }

    @Test
    fun `a phone saved under its short ID keeps everything`() {
        val (real, attacker) = lookAlikes()
        val thread = "dm_${real.short}"
        saveAsOldVersion(real, real.short, verified = true, chat = thread)
        val vm = newViewModel()
        idle()
        attack(vm, real, attacker)
        assertOnlyReaches(vm, thread, real, attacker)
        vm.receive(announce(real), dm(vm, real, "it is me"))
        assertEquals(real.id, vm.prefs.peerIds.resolve(real.short))
        assertTrue(vm.prefs.isPeerExplicitlyVerified(real.id))
        assertEquals(setOf("private history", "my reply", "it is me"), vm.contents(thread).toSet())
    }

    @Test
    fun `a phone saved only under its full ID keeps everything`() {
        for (thread in listOf<(Phone) -> String>({ "dm_${it.id}" }, { "dm_${it.short}" })) {
            setUp()
            val (real, attacker) = lookAlikes()
            saveAsOldVersion(real, real.id, verified = true, chat = thread(real))
            val vm = newViewModel()
            idle()
            attack(vm, real, attacker)
            assertEquals(real.id, vm.prefs.peerIds.resolve(real.short))
            assertOnlyReaches(vm, "dm_${real.short}", real, attacker)
            vm.receive(announce(real), dm(vm, real, "it is me"))
            assertTrue(vm.prefs.isPeerExplicitlyVerified(real.id))
            assertEquals(real.pk, vm.prefs.getPeerPublicKey(real.id))
            assertEquals(setOf("private history", "my reply", "it is me"), vm.contents("dm_${real.short}").toSet())
        }
    }

    @Test
    fun `of two saved contacts with one ending each keeps its own chat`() {
        val (a, b) = lookAlikes()
        saveAsOldVersion(a, a.id, verified = false, chat = "dm_${a.id}")
        saveAsOldVersion(b, b.id, verified = true)
        val vm = newViewModel()
        idle()
        vm.refreshConversationsList()
        assertEquals("the verified contact has the short ID", b.id, vm.prefs.peerIds.resolve(b.short))
        assertEquals(listOf("private history"), vm.contents("dm_${a.id}"))
        vm.receive(dm(vm, a, "from a"), dm(vm, b, "from b"))
        assertEquals(setOf("private history", "from a"), vm.contents("dm_${a.id}").toSet())
        assertEquals(listOf("from b"), vm.contents("dm_${b.short}"))
        assertOnlyReaches(vm, "dm_${a.id}", a, b)
        assertOnlyReaches(vm, "dm_${b.short}", b, a)
        assertEquals(1, vm.uiState.value.conversations.count { it.threadId == "dm_${a.id}" })
    }

    @Test
    fun `without a verified contact the one with a chat keeps the short ID`() {
        val (a, b) = lookAlikes()
        for ((talked, silent) in listOf(a to b, b to a)) {
            setUp()
            saveAsOldVersion(talked, talked.id, verified = false, chat = "dm_${talked.id}")
            saveAsOldVersion(silent, silent.id, verified = false)
            val vm = newViewModel()
            idle()
            assertEquals(talked.id, vm.prefs.peerIds.resolve(talked.short))
            vm.persistentChatManager.deleteThread("dm_${talked.id}")
            vm.persistentChatManager.deleteThread("dm_${talked.short}")
        }
    }

    @Test
    fun `an unsent message goes to the contact it was written for`() {
        val (a, b) = lookAlikes()
        saveAsOldVersion(b, b.id, verified = true)
        saveAsOldVersion(a, a.id, verified = false)
        val vm = newViewModel()
        idle()
        // 2.4.9 noted the short ID as the destination, also in a chat under the full one.
        vm.oldMessage("dm_${a.id}", "for a only")
        val old = vm.persistentChatManager.getPacketsForThread("dm_${a.id}").single().copy(destId = a.short, isDelivered = false)
        vm.persistentChatManager.savePacket("dm_${a.id}", old)
        vm.retrySendChatPacket(old, forceReencryptDm = true)
        idle()
        val sent = vm.getPendingDtnPacketsSnapshot().filter { it.type == "E2EE_DM" }
        assertTrue(sent.all { opens(vm, b, it) == null })
        assertTrue(sent.any { opens(vm, a, it) == "for a only" })
    }

    // --- A chat with someone whose key is not known yet ---

    @Test
    fun `a chat with someone without a key is not handed to the first key with that ending`() {
        val (real, attacker) = lookAlikes()
        val vm = newViewModel()
        vm.receive(packet(real, "CHAT", "hello", dst = vm.uiState.value.localNodeId, pk = ""))
        vm.receive(announce(attacker))
        vm.refreshConversationsList()
        val thread = vm.persistentChatManager.getAllThreadIds().single { "hello" in vm.contents(it) }
        assertEquals(real.id, vm.prefs.peerIds.resolve(thread.removePrefix("dm_")))
        vm.receive(announce(real))
        assertOnlyReaches(vm, thread, real, attacker)
    }

    @Test
    fun `a message to a name goes to the one who signs for the name`() {
        val vm = newViewModel()
        val friend = phone()
        val copier = phone()
        val waiting = "dm_" + TacticalE2eeManager.deriveNodeIdFromCallsign("alpha")
        vm.sendMessageInThread(waiting, "for alpha")
        vm.receive(
            packet(friend, "USERNAME_CLAIM", claim("alpha", copier.id, friend).copy(signatureBase64 = "").toPublicWireJson().toString(), srcId = copier.id),
            packet(friend, "USERNAME_CLAIM", claim("alpha", friend.id, friend).toPublicWireJson().toString()),
            announce(friend)
        )
        assertEquals(listOf("for alpha"), vm.contents("dm_${friend.short}"))
        val sent = vm.getPendingDtnPacketsSnapshot().filter { it.type == "E2EE_DM" }
        assertTrue(sent.any { opens(vm, friend, it) == "for alpha" })
        assertTrue(sent.all { opens(vm, copier, it) == null })
    }

    @Test
    fun `a scanned code says which full ID a saved browser contact has`() {
        val web = browser("0x00C0FFEE12347A7B")
        saveAsOldVersion(web, web.short, verified = true, chat = "dm_${web.short}")
        val vm = newViewModel()
        idle()
        assertTrue(vm.prefs.trustAndUpdatePeerPublicKey(web.id, web.pk))
        assertEquals(web.id, vm.prefs.peerIds.resolve(web.short))
        assertTrue(vm.prefs.isPeerExplicitlyVerified(web.id))
    }

    @Test
    fun `a group key goes to the chosen one of two look-alikes`() {
        val (a, b) = lookAlikes()
        val vm = newViewModel()
        vm.receive(announce(a), announce(b))
        vm.createMeshGroup("Team", listOf(b.id))
        val group = vm.uiState.value.meshGroups.last { it.groupName == "Team" }
        val invite = vm.getPendingDtnPacketsSnapshot().last { it.type == "GROUP_INVITE" }
        val wrapped = org.json.JSONObject(invite.encryptedKeysJson).getString(b.id.takeLast(4))
        fun unwrap(p: Phone) = TacticalE2eeManager.unwrapGroupKeyFromMember(wrapped, p.keys.privateKeyBase64, vm.prefs.ecPublicKey)
        assertEquals(group.groupKeyBase64, unwrap(b))
        assertNull(unwrap(a))
    }

    @Test
    fun `a restored backup gives every chat back to its contact`() {
        val (real, other) = lookAlikes()
        val vm = newViewModel()
        vm.receive(announce(real), dm(vm, real, "private history"), announce(other), dm(vm, other, "other chat"))
        vm.receive(packet(other, "USERNAME_CLAIM", claim("other_one", other.id, other).toPublicWireJson().toString()))
        val backup = vm.buildEncryptedAccountSnapshotJson()
        val withoutOwners = org.json.JSONObject(backup).apply { remove("shortIdOwners") }.toString()
        for (json in listOf(backup, withoutOwners)) {
            listOf(real, other).forEach { vm.persistentChatManager.deleteThread("dm_${it.short}"); vm.persistentChatManager.deleteThread("dm_${it.id}") }
            saved().edit().clear().commit()
            val fresh = newViewModel()
            fresh.restoreAccountSnapshotFromJson(json)
            fresh.refreshConversationsList()
            assertEquals(listOf("private history"), fresh.contents("dm_${real.short}"))
            assertEquals(listOf("other chat"), fresh.contents("dm_${other.id}"))
            fresh.receive(announce(other))
            // A backup of 2.4.9 does not say whose chat it is. Then it is no one's, never the wrong one's.
            val owner = if (json == backup) real.id else real.short
            assertEquals(owner, fresh.prefs.peerIds.resolve(real.short))
        }
    }

    @Test
    fun `a chat with someone whose ID ends like mine is not deleted`() {
        val vm = newViewModel()
        val thread = "dm_0x00C0FFEE1234" + vm.uiState.value.localNodeId.takeLast(4)
        vm.oldMessage(thread, "private history")
        vm.refreshConversationsList()
        vm.selectThread(thread)
        assertEquals(listOf("private history"), vm.contents(thread))
    }

    @Test
    fun `an old chat without a key is not given to a newcomer at the next start`() {
        val (real, attacker) = lookAlikes()
        newViewModel().run { oldMessage("dm_${real.short}", "private history", incoming = true); idle() }
        newViewModel().receive(announce(attacker), dm(newViewModel(), attacker, "hello"))
        val vm = newViewModel()
        idle()
        vm.refreshConversationsList()
        assertEquals(listOf("private history"), vm.contents("dm_${real.short}"))
        assertEquals(real.short, vm.prefs.peerIds.resolve(real.short))
    }

    // --- NODE_REPLACED ---

    @Test
    fun `a proof cannot name someone else's ID as the new one`() {
        for (isSigned in listOf(false, true)) {
            setUp()
            val vm = newViewModel()
            val victim = phone()
            val attacker = phone()
            vm.receive(announce(victim), announce(attacker), dm(vm, attacker, "send the money to 666"))
            vm.prefs.markPeerExplicitlyVerified(attacker.id, true)
            val evil = replaced(attacker, victim).copy(headerSig = "", srcEphemeralId = "")
            vm.receive(if (isSigned) evil.signedBy(attacker) else evil)
            assertEquals(emptyList<String>(), vm.contents("dm_${victim.short}"))
            assertEquals(listOf("send the money to 666"), vm.contents("dm_${attacker.short}"))
            assertFalse(vm.prefs.isPeerExplicitlyVerified(victim.id))
            assertOnlyReaches(vm, "dm_${victim.short}", victim, attacker)
        }
    }

    @Test
    fun `a move never touches a contact that already has a chat, a mark or a pairing secret`() {
        for (has in listOf("chat", "mark", "secret")) {
            setUp()
            val vm = newViewModel()
            val old = phone()
            val new = phone()
            val oldSecret = TacticalE2eeManager.generatePairLinkSecretBase64()
            val newSecret = TacticalE2eeManager.generatePairLinkSecretBase64()
            vm.receive(announce(old), dm(vm, old, "old chat"), announce(new))
            vm.prefs.savePeerLinkSecret(old.id, oldSecret)
            when (has) {
                "chat" -> vm.receive(dm(vm, new, "new chat"))
                "mark" -> vm.prefs.markPeerExplicitlyVerified(new.id, true)
                "secret" -> {
                    vm.prefs.savePeerLinkSecret(new.id, newSecret)
                    vm.prefs.markPeerExplicitlyVerified(new.id, false) // the secret alone is enough
                }
            }
            vm.receive(replaced(old, new))
            assertEquals(has, listOf("old chat"), vm.contents("dm_${old.short}"))
            assertEquals(has, if (has == "chat") listOf("new chat") else emptyList(), vm.contents("dm_${new.short}"))
            assertEquals(has, if (has == "secret") newSecret else null, vm.prefs.getPeerLinkSecret(new.id))
            assertEquals(has, oldSecret, vm.prefs.getPeerLinkSecret(old.id))
            assertFalse(has, vm.isPeerNodeRetired(old.id))
        }
    }

    @Test
    fun `this phone signs NODE_REPLACED with the new key and no format drops the signature`() {
        val vm = newViewModel()
        val me = vm.announcedIdentity
        vm.rotateEncryptionKeys()
        val newId = vm.prefs.nodeId
        vm.announcedIdentity = me
        for (copy in 1..3) {
            val sent = vm.nodeReplacedPacket(me.nodeId, newId, "Me", copy)
            for (useCompact in listOf(false, true)) {
                val line = vm.offGridBleEngine.gattWireLine(sent, useCompactBinary = useCompact)
                val got = CompactMeshProtocol.decodeLineAuto(line, "x")!!
                assertTrue(SignedMeshPacketGuard.verifyPacketHeader(got, vm.prefs.ecPublicKey))
                assertTrue(NodeReplacementProof.fromJson(got.encryptedKeysJson)!!.isValid(me.nodeId, newId))
                // 2.4.9 looks at these three only.
                assertEquals("NODE_REPLACED", got.type)
                assertEquals(me.nodeId, got.payload.trim())
                assertEquals(newId, got.srcNodeId)
            }
        }
        vm.announcedIdentity = AnnouncedIdentity.of(vm.prefs)
    }

    // --- Chats are not joined by what a packet says ---

    @Test
    fun `a chat is not joined with the chat of the contact whose key was copied`() {
        for (type in listOf("CHAT", "DM", "E2EE_DM")) {
            setUp()
            val vm = newViewModel()
            val real = phone()
            val attacker = phone()
            vm.receive(announce(real), dm(vm, real, "old private talk"))
            vm.prefs.markPeerExplicitlyVerified(real.id, true)
            Thread.sleep(5)
            vm.receive(packet(attacker, type, "hi from me", dst = vm.uiState.value.localNodeId, pk = real.pk))
            vm.refreshConversationsList()
            vm.receive(announce(attacker))
            vm.refreshConversationsList()
            assertEquals(type, listOf("old private talk"), vm.contents("dm_${real.short}"))
            assertOnlyReaches(vm, "dm_${real.short}", real, attacker)
            assertFalse(vm.prefs.isPeerExplicitlyVerified(attacker.id))
        }
    }

    @Test
    fun `someone who returns to the ID of its key goes on in one chat`() {
        val vm = newViewModel()
        val byKey = phone()
        val byName = Phone(byKey.keys, "0x00000000ABCD1234")
        vm.receive(announce(byKey), dm(vm, byKey, "one"))
        Thread.sleep(5)
        // Signed up with a name: 2.4.9 uses another ID until the next start. Nothing moves to an ID without its key.
        vm.receive(announce(byName), dm(vm, byName, "two"))
        assertEquals(listOf("one"), vm.contents("dm_${byKey.short}"))
        Thread.sleep(5)
        vm.receive(dm(vm, byKey, "three"))
        assertEquals(setOf("one", "two", "three"), vm.contents("dm_${byKey.short}").toSet())
    }

    @Test
    fun `a chat does not move to the ID that a copied key stands for`() {
        for (verified in listOf(true, false)) {
            setUp()
            val vm = newViewModel()
            val web = browser(if (verified) "0x00C0FFEE1234A7D1" else "0x00C0FFEE1234A7D2")
            val madeUp = Phone(web.keys)
            val thread = "dm_${web.short}"
            vm.receive(announce(web), dm(vm, web, "old private talk"))
            if (verified) vm.prefs.markPeerExplicitlyVerified(web.id, true)
            vm.selectThread(thread)
            Thread.sleep(5)
            // Nothing here is signed or encrypted: the attacker has only the public key.
            vm.receive(
                packet(madeUp, "CHAT", "plaintext from the attacker", dst = vm.uiState.value.localNodeId),
                announce(madeUp),
                packet(madeUp, "GPS_BEACON", id = "unsigned")
            )
            vm.refreshConversationsList()
            assertEquals(listOf("old private talk"), vm.contents(thread))
            assertEquals(thread, vm.uiState.value.selectedThreadId)
            assertEquals(listOf(web.short), vm.write(thread, "my reply").map { it.dstNodeId }.distinct())
            vm.receive(dm(vm, web, "web writes again"))
            assertEquals(setOf("old private talk", "my reply", "web writes again"), vm.contents(thread).toSet())
            assertEquals(verified, vm.prefs.isContactVerified(web.short))
        }
    }

    @Test
    fun `only a new signed or encrypted message shows that a contact went back to the ID of its key`() {
        val vm = newViewModel()
        val byKey = phone()
        val byName = Phone(byKey.keys, "0x00000000ABCD5678")
        vm.receive(announce(byKey), dm(vm, byKey, "one"))
        val old = packet(byKey, "GPS_BEACON", id = "old").copy(timestamp = System.currentTimeMillis() - 1).signedBy(byKey)
        Thread.sleep(5)
        vm.receive(announce(byName), dm(vm, byName, "two"))
        Thread.sleep(5)
        vm.receive(
            packet(byKey, "CHAT", "forged", dst = vm.uiState.value.localNodeId),
            announce(byKey),
            old
        )
        vm.refreshConversationsList()
        assertEquals("the target proved itself long ago, that is not enough", listOf("two"), vm.contents("dm_${byName.short}"))
        vm.receive(packet(byKey, "GPS_BEACON", id = "new").signedBy(byKey))
        vm.refreshConversationsList()
        assertEquals(setOf("one", "two", "forged"), vm.contents("dm_${byKey.short}").toSet())
    }

    @Test
    fun `forged plaintext does not hold a chat back`() {
        val vm = newViewModel()
        val byKey = phone()
        val byName = Phone(byKey.keys, "0x00000000ABCD9ABC")
        vm.receive(announce(byKey), announce(byName), dm(vm, byName, "one"))
        Thread.sleep(5)
        vm.receive(dm(vm, byKey, "two"), packet(byName, "CHAT", "forged", dst = vm.uiState.value.localNodeId))
        vm.refreshConversationsList()
        assertTrue(vm.contents("dm_${byKey.short}").containsAll(listOf("one", "two")))
    }

    @Test
    fun `an SOS from an ID like the placeholder for unknown contacts still alarms`() {
        val vm = newViewModel()
        val caller = browser("0xFFFFFFFFFFFF7A7A")
        vm.receive(sos(caller))
        assertTrue(vm.uiState.value.incomingSosAlert, "Alpha" in vm.uiState.value.incomingSosAlert)
        assertEquals(1, vm.pins().size)
        vm.receive(clear(caller))
        assertEquals("", vm.uiState.value.incomingSosAlert)
    }

    @Test
    fun `a signed time in the future proves nothing now`() {
        val vm = newViewModel()
        val byKey = phone()
        val byName = Phone(byKey.keys, "0x00000000ABCD9ABD")
        val fromFastClock = packet(byKey, "GPS_BEACON", id = "fast").copy(timestamp = System.currentTimeMillis() + 86_400_000L).signedBy(byKey)
        vm.receive(announce(byKey), dm(vm, byKey, "one"), fromFastClock)
        Thread.sleep(5)
        vm.receive(announce(byName), dm(vm, byName, "two"))
        Thread.sleep(5)
        vm.receive(fromFastClock)
        vm.refreshConversationsList()
        assertEquals("sent again by anyone", listOf("two"), vm.contents("dm_${byName.short}"))
        vm.receive(dm(vm, byKey, "three"))
        assertTrue(vm.contents("dm_${byKey.short}").containsAll(listOf("one", "two", "three")))
    }

    @Test
    fun `a proof time from a wrong clock does not last`() {
        val day = 86_400_000L
        for (isTargetWrong in listOf(true, false)) {
            setUp()
            val vm = newViewModel()
            val byKey = phone()
            val byName = Phone(byKey.keys, if (isTargetWrong) "0x00000000ABCD9ABE" else "0x00000000ABCD9ABF")
            vm.receive(announce(byKey), dm(vm, byKey, "one"), announce(byName))
            // This phone's own clock was a day ahead.
            vm.prefs.peerIds.markProven(if (isTargetWrong) byKey.id else byName.id, byKey.pk, System.currentTimeMillis() + day)
            vm.receive(dm(vm, byName, "two"))
            vm.refreshConversationsList()
            assertEquals(listOf("two"), vm.contents("dm_${byName.short}"))
            Thread.sleep(5)
            vm.receive(dm(vm, byKey, "three"))
            assertTrue(vm.contents("dm_${byKey.short}").containsAll(listOf("one", "two", "three")))
        }
    }

    @Test
    fun `a proof time from a wrong clock on the ID left behind does not hold the chat back`() {
        val vm = newViewModel()
        val byKey = phone()
        val byName = Phone(byKey.keys, "0x00000000ABCD9AC1")
        vm.receive(announce(byKey), dm(vm, byKey, "one"), announce(byName), dm(vm, byName, "two"))
        vm.prefs.peerIds.markProven(byName.id, byKey.pk, System.currentTimeMillis() + 86_400_000L)
        // The contact never uses the old ID again, so nothing else corrects the time.
        for (text in listOf("three", "four")) {
            Thread.sleep(5)
            vm.receive(dm(vm, byKey, text))
        }
        assertTrue(vm.contents("dm_${byKey.short}").containsAll(listOf("one", "two", "three", "four")))
    }

    private fun claim(name: String, nodeId: String, p: Phone, displayName: String = "Alpha") =
        TacticalE2eeManager.signUsernameClaim(
            UsernameClaimRecord(
                username = name, displayName = displayName, nodeId = nodeId, publicKeyBase64 = p.pk,
                saltHex = "", claimedAt = System.currentTimeMillis()
            ),
            p.keys.privateKeyBase64
        )

    @Test
    fun `a username is not moved to another ID with a copied key`() {
        val vm = newViewModel()
        val real = phone()
        val attacker = phone()
        vm.receive(
            packet(real, "USERNAME_CLAIM", claim("alpha", real.id, real).toPublicWireJson().toString()),
            packet(real, "USERNAME_CLAIM", claim("alpha", attacker.id, real).copy(signatureBase64 = "").toPublicWireJson().toString(), srcId = attacker.id),
            packet(attacker, "USERNAME_CLAIM", claim("alpha", attacker.id, attacker).toPublicWireJson().toString()),
            packet(attacker, "USERNAME_CLAIM", claim("other", real.short, attacker).toPublicWireJson().toString()),
            packet(attacker, "USERNAME_CLAIM", claim("other2", real.id, attacker).copy(publicKeyBase64 = "").toPublicWireJson().toString())
        )
        assertEquals(real.id, vm.prefs.getUsernameClaim("alpha")!!.nodeId)
        assertEquals(real.pk, vm.prefs.getUsernameClaim("alpha")!!.publicKeyBase64)
        assertEquals("alpha", vm.prefs.findUsernameClaimByNodeId(real.id)!!.username)
        assertNull(vm.prefs.getUsernameClaim("other2"))
    }

    // --- The start-up clean-up ---

    @Test
    fun `a claim with a blocked name is refused and costs no contact its key`() {
        for (contact in listOf(phone(), browser("0x00C0FFEE1234C3D4"))) {
            setUp()
            var vm = newViewModel()
            val attacker = phone()
            vm.receive(announce(contact))
            vm.prefs.markPeerExplicitlyVerified(contact.id, true)
            vm.receive(packet(attacker, "USERNAME_CLAIM", claim("zz_op", contact.id, contact, "Bot").toPublicWireJson().toString()))
            assertNull(vm.prefs.getUsernameClaim("zz_op"))

            // 2.4.9 did save such claims. The clean-up drops them and nothing else.
            saved().edit().putString(
                "known_username_claims_json",
                org.json.JSONArray().put(claim("zz_op", contact.id, contact, "Bot").toJson()).toString()
            ).commit()
            vm = newViewModel()
            idle()
            assertNull(vm.prefs.getUsernameClaim("zz_op"))
            assertEquals(contact.pk, vm.prefs.getPeerPublicKey(contact.id))
            vm.receive(announce(attacker, srcId = contact.id))
            assertEquals(contact.pk, vm.prefs.getPeerPublicKey(contact.id))
            assertTrue(vm.prefs.isPeerExplicitlyVerified(contact.id))
            // A browser's ID does not match its key, so another key for it can be its new one.
            assertOnlyReaches(vm, "dm_${contact.short}", contact, attacker, isPaused = !PeerKeyPolicy.certifies(contact.id, contact.pk))
        }
    }

    @Test
    fun `a mark without a key is no mark and is not given to the next key`() {
        val web = browser("0x00C0FFEE1234E5F6")
        val attacker = phone()
        for (mark in listOf("mark", "secret")) {
            setUp()
            val vm = newViewModel()
            if (mark == "mark") {
                vm.prefs.markPeerExplicitlyVerified(web.id, true)
            } else {
                vm.prefs.savePeerLinkSecret(web.id, TacticalE2eeManager.generatePairLinkSecretBase64())
            }
            assertFalse(vm.prefs.isPeerExplicitlyVerified(web.id))
            vm.receive(announce(attacker, srcId = web.id))
            assertEquals(attacker.pk, vm.prefs.getPeerPublicKey(web.id))
            assertFalse(vm.prefs.isPeerExplicitlyVerified(web.id))
        }
    }

    // --- SOS ---

    @Test
    fun `the sender of an unconfirmed SOS can clear it after its new key was accepted`() {
        val vm = newViewModel()
        val old = browser()
        val new = browser(old.id)
        vm.receive(announce(old), sos(new))
        assertTrue(vm.uiState.value.incomingSosAlert.endsWith("(identity not confirmed)"))
        vm.receive(packet(new, "GPS_BEACON").signedBy(new))
        assertEquals(new.pk, vm.prefs.getPeerPublicKey(old.id))
        vm.receive(clear(phone(), srcId = old.id))
        assertEquals(1, vm.pins().size)
        vm.receive(clear(new))
        assertEquals("", vm.uiState.value.incomingSosAlert)
        assertEquals(emptyList<String>(), vm.pins())
    }

    @Test
    fun `the sender of an SOS can clear it after its key was replaced`() {
        val vm = newViewModel()
        val old = browser()
        val new = browser(old.id)
        vm.receive(sos(old), packet(new, "GPS_BEACON").signedBy(new), clear(old))
        assertEquals("", vm.uiState.value.incomingSosAlert)
        assertEquals(emptyList<String>(), vm.pins())
        assertNotNull(vm.prefs.getPeerPublicKey(old.id))
    }
}
