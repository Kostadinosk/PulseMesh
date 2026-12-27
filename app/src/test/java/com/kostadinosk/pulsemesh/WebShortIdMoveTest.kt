// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.crypto.SealedSignal
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.model.LocationShareMode
import com.kostadinosk.pulsemesh.model.MeshGroup
import com.kostadinosk.pulsemesh.service.LiveMeshNetworkService
import com.kostadinosk.pulsemesh.service.NodeReplacementProof
import com.kostadinosk.pulsemesh.service.SignedMeshPacketGuard
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import com.kostadinosk.pulsemesh.viewmodel.MeshViewModel
import com.kostadinosk.pulsemesh.viewmodel.stateOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A web app up to 2.4.9 had a four character ID. A phone follows it to the full ID only with the very same key. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WebShortIdMoveTest : PeerIdentityTestBase() {

    /** The same person after the update: same keys, the ID that they certify. */
    private fun Phone.updated() = Phone(keys)

    private fun MeshViewModel.knows(web: Phone) =
        receive(announce(web), packet(web, "CHAT", "old talk", dst = uiState.value.localNodeId))

    private fun assertStayed(vm: MeshViewModel, web: Phone, moved: Phone) {
        assertTrue(vm.contents("dm_${web.short}").contains("old talk"))
        assertEquals(emptyList<String>(), vm.contents("dm_${moved.short}"))
        assertFalse(vm.prefs.isPeerExplicitlyVerified(moved.id))
        assertNull(vm.prefs.getPeerLinkSecret(moved.id))
    }

    @Test
    fun `the chat, the mark and the pairing secret follow the moved web user`() {
        val vm = newViewModel()
        val web = browser("0x1A2B")
        val moved = web.updated()
        val secret = TacticalE2eeManager.generatePairLinkSecretBase64()
        vm.knows(web)
        vm.prefs.savePeerLinkSecret(web.id, secret)
        vm.prefs.markPeerExplicitlyVerified(web.id, true)
        vm.receive(replaced(web, moved))
        assertTrue(vm.contents("dm_${moved.short}").contains("old talk"))
        assertEquals(emptyList<String>(), vm.contents("dm_${web.short}"))
        assertTrue(vm.prefs.isPeerExplicitlyVerified(moved.id))
        assertEquals(secret, vm.prefs.getPeerLinkSecret(moved.id))
    }

    @Test
    fun `refused when the key saved for the short ID is another one`() {
        val vm = newViewModel()
        val web = browser("0x1A2B")
        val stranger = browser("0x1A2B")
        vm.knows(stranger)
        vm.receive(replaced(web, web.updated()))
        assertStayed(vm, stranger, web.updated())
    }

    @Test
    fun `refused when no key is saved for the short ID`() {
        val vm = newViewModel()
        val web = browser("0x1A2B")
        vm.receive(packet(web, "CHAT", "old talk", dst = vm.uiState.value.localNodeId, pk = ""))
        vm.receive(replaced(web, web.updated()))
        assertStayed(vm, web, web.updated())
    }

    @Test
    fun `refused when the new key is not the old one`() {
        val vm = newViewModel()
        val web = browser("0x1A2B")
        val other = phone()
        vm.knows(web)
        vm.prefs.markPeerExplicitlyVerified(web.id, true)
        vm.receive(replaced(web, other))
        assertStayed(vm, web, other)
        assertTrue(vm.prefs.isPeerExplicitlyVerified(web.id))
    }

    @Test
    fun `refused when another full contact ends in the same four characters`() {
        for (isOtherFirst in listOf(false, true)) {
            setUp()
            val vm = newViewModel()
            val other = phone()
            val web = browser(other.short)
            if (isOtherFirst) vm.receive(announce(other))
            vm.knows(web)
            if (!isOtherFirst) vm.receive(announce(other))
            vm.receive(replaced(web, web.updated()))
            assertEquals("$isOtherFirst", emptyList<String>(), vm.contents("dm_${web.updated().short}"))
        }
    }

    @Test
    fun `the same proof counts once`() {
        val vm = newViewModel()
        val web = browser("0x1A2B")
        val moved = web.updated()
        val at = System.currentTimeMillis()
        vm.knows(web)
        vm.receive(replaced(web, moved, at = at))
        vm.persistentChatManager.deleteThread("dm_${moved.short}")
        vm.prefs.markPeerExplicitlyVerified(moved.id, false)
        vm.oldMessage("dm_${web.short}", "old talk", incoming = true)
        vm.receive(replaced(web, moved, at = at))
        assertStayed(vm, web, moved)
    }

    @Test
    fun `a four character group entry is not handed on`() {
        val vm = newViewModel()
        val web = browser("0x1A2B")
        val moved = web.updated()
        vm.knows(web)
        val group = MeshGroup(groupId = "g1", groupName = "G", memberIds = listOf(web.id, vm.uiState.value.localNodeId))
        vm.prefs.saveMeshGroups(listOf(group))
        vm.receive(replaced(web, moved))
        val state = vm.stateOf(vm.prefs.loadMeshGroups().single())
        assertEquals("1A2B", state.members.getValue("1A2B").id)
        assertEquals(0, state.numberOf(moved.id.removePrefix("0x")))
        assertTrue("the chat still moves", vm.contents("dm_${moved.short}").contains("old talk"))
    }

    // --- The relay inbox and the room, with packets made by the web app's own code ------------------

    private val phonePriv = "MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQgSM25zuBgexX7YbNPS6PofAafA+AF/ESFaig0CPPYyimhRANCAATAGiZwtkUF7uoQOx9A+o29a9ZYoBKPmE9yIuAFa0qeBCt9jdcHjZw13sRh7c18vu1y+VdccqrTTul84wJdChfL"
    private val phonePub = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEwBomcLZFBe7qEDsfQPqNvWvWWKASj5hPciLgBWtKngQrfY3XB42cNd7EYe3NfL7tcvlXXHKq007pfOMCXQoXyw=="
    private val webPub = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE5oPKv3XYQpEIgLQqeESpqzmY/M0HAdw1tt2gi52TbRKO4reI1fAoF6sP/XZEWZllD3Tn0daK8FaKKGSK8P+NhA=="
    private val newId = "0xB1F5B05DC3E2EB73"

    /** NODE_REPLACED from 0x1A2B, sealed by the web app for the relay inbox of @phoneuser. */
    private val envelope = "PMU2:MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAESHFxLK0GZruQHUokR/h1D61gz4UK5oL+k1LUr8nf7VedyAEHy4xTnGaa1pQbw4UrE8d/3PO8eCiT1CnSq/FVdg==:8SMj3eMzlmNUVVwPFqvwdUs8foUqF+JXjIcuKcqcz0Yt0n0OTQju6NOk3A5A2qSpZUiy2706Jc8WyYyxqnF51OxTamhsZt+DLOuf8MEfPsWNW7h+d2vIWuXWwRXbnOm8bAC4OVKfpoLYGaiLNSJA+nl4TXwRw5KruMZcGBCO17co+xDlooU21fXBrsr0Em2CUNeZ1E9R0d8KZXpszLeinAn29kKTi+WL3xSJz1EegUGUGVU/bd7RF+3/jVSqgLXfjSmDIUKMd6OUZhJCj5s6cnHHCgEFkaLTHto8wBBf6J53puKEFL04tNGpkG7ETePFNI95x0is34bGkJSIZwRoFO83WW3VDiR0vzoDnDZ9A2Fj01BJpShOqs8dFVJ6DdnYRvOtw7wih2KXu1SshEQQH6qy0Jt4vMscdNsQ1oCRtMKIRnaqQtc94q/lvRabyNn471aAOuuTlRqmRvWSYoWqB3teFBKIUlEX9maVKOXxPtCFr6KqsLjGbNiy6xTYJXdbeyI9WN0WtJUdVa1BUqze1/y6hmXN8X8uJQtNabEsdivLPgMJL73fe/m4qIeiyDEQBEh1KnzI5EfgXSEQuIgFSc5GJMSb8GDXHVIucaFtgHYrPj3Q29PloVw5RdCkyo3NIzbuh5bXAvPv2YzPK8YJWcrIZUX9YYzhNiRFPLLCqYXe092OXBmzg3EajqDJtc7Lgbh00kDlO7eZrP1dOKT82P/bgiVv/LAhAanyMvrXgeqZvoOKpyrlO936ZDZBDTPFNScEQbrRG9HvaCaq/Hoic9tfH5U8UasqpNsEbwIVMwYXGfvHggk7wS9zj4O842F40uZ8fpJ4sUkl9dKUCh9uXQBbOvXDp8sa2SLGCmjlZ/HiTHQZVG1tRGOqshZa3QUTl1lJNbT9NaE7FId2eoSrunSihDUdOgbX+F0c6Wxl0rl6z7n/OnV4D7fBJwVbk0JXwCNW0X28kn7HbbfisiE/6bOLsEOD2X87+NLuQrNn3DYAjv3YdxOOF9wlKYPzU6TkWcIZUjJlqTiEKhvF3IvtOKoVZJWqSb3T7vSSxw5QJCQrgZaFAumnZhFCjTYyWR/0NiDDhWdEH6teFjkitbqe56Wb99Nt3Q3ZmtEqwP2XM3Sfa8gBDcIa6x64EQ3+o19/dAaMtigIHKE8ftpsrheS8ZlxpIF+wwvvTpSzZTLQULzD++rf7ervrCzBOx2fdYNEm54PVmQanCE6CgdclzNfNpE+sg=="

    /** A hang-up that the web app sealed for the four character form of this phone's ID. */
    private val sealedToShortId = "{\"packetId\": \"call_1\", \"srcNodeId\": \"0xB1F5B05DC3E2EB73\", \"srcCallsign\": \"Web\", \"dstNodeId\": \"0xEBE6\", \"type\": \"SEALED_SIGNAL\", \"payload\": \"PMU2:MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEAfSlNJD96NChdJ1PaiCAjaYZ3sMJShgQlj2U+xaLXYWNaGLm3m5QcWin8FGY5Hwmxvz8wXGp+zlACLcGehi08g==:cb5Rp1L2+vpAEVKuWI/99DdPiWzqx1CAACCDDzTvx0Wx6uN/GkwLcB2Mtqe1MbRwEMfcWh4HNF1Olvj5F9SMucVqrnOWLJosoMOpCOKz16HufZYwuzbwcfpGjU9Z0PWy9NMWFrDvP+37vm2hiG22EcgTiGsBCDOEJWbOZz8hxoC2EXipVeHEXYB8c98TPwDzdQvYXznekxTcpSsQBGIbx6GfJ3HoDmFlMVcK/BwU3TG8UCEFJqyIOK7c1pM=\", \"ttl\": 7, \"hops\": 0, \"timestamp\": 1766600000000}"

    private fun fromInbox(sealed: String): List<WireMeshPacket> = runBlocking {
        val inbox = LiveMeshNetworkService(
            scope = CoroutineScope(Dispatchers.Unconfined),
            localNodeId = { TacticalE2eeManager.derive64BitNodeId(phonePub) },
            localCallsign = { "Phone" },
            channelName = { "" },
            getCurrentLocation = { null to null },
            getLocationShareMode = { LocationShareMode.OFF },
            getBatteryPercent = { 50 },
            isInternetEnabled = { true },
            myPrivateKeyBase64 = { phonePriv }
        )
        val received = mutableListOf<WireMeshPacket>()
        val job = launch(Dispatchers.Unconfined, CoroutineStart.UNDISPATCHED) { inbox.incomingPackets.collect { received += it } }
        inbox.processDecryptedUsernameEnvelope(sealed, "phoneuser")
        job.cancel()
        received
    }

    @Test
    fun `the proof arrives through the relay inbox and moves the chat`() {
        val got = fromInbox(envelope).single()
        assertNotNull(NodeReplacementProof.fromJson(got.encryptedKeysJson))
        assertTrue(SignedMeshPacketGuard.verifyPacketHeader(got, webPub))
        val vm = newViewModel()
        val web = Phone(com.kostadinosk.pulsemesh.crypto.E2eeKeyPair(webPub, "", ""), "0x1A2B")
        vm.receive(packet(web, "KEY_ANNOUNCE", webPub, dst = "BROADCAST"))
        vm.receive(packet(web, "CHAT", "old talk", dst = vm.uiState.value.localNodeId))
        vm.receive(got)
        assertTrue(vm.contents("dm_0x" + newId.takeLast(4)).contains("old talk"))
    }

    @Test
    fun `the relay inbox takes wrapped keys for NODE_REPLACED only`() {
        val other = JSONObject()
            .put("packetId", "inv_1").put("srcNodeId", newId).put("type", "GROUP_INVITE")
            .put("payload", "x").put("ekeys", "{\"a\":\"b\"}")
        val sealed = TacticalE2eeManager.encryptUsernameInboxEnvelope(other.toString(), phonePub, "phoneuser")
        assertEquals("", fromInbox(sealed).single().encryptedKeysJson)
    }

    @Test
    fun `a signal sealed for the short form of this phone's ID opens`() {
        val myId = TacticalE2eeManager.derive64BitNodeId(phonePub)
        val opened = SealedSignal.open(JSONObject(sealedToShortId), myId, phonePriv)
        assertEquals("CALL_END", JSONObject(opened ?: "{}").optString("type"))
        val someoneElse = "0x" + "%016X".format(myId.removePrefix("0x").toULong(16).toLong() xor 1L)
        assertNull(SealedSignal.open(JSONObject(sealedToShortId), someoneElse, phonePriv))
    }
}
