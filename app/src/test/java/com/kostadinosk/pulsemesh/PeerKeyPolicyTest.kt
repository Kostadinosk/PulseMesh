// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.kostadinosk.pulsemesh.crypto.DoubleRatchetEngine
import com.kostadinosk.pulsemesh.crypto.E2eeKeyPair
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.service.CallSignalingState
import com.kostadinosk.pulsemesh.service.CompactMeshProtocol
import com.kostadinosk.pulsemesh.service.ConnectionDoctor
import com.kostadinosk.pulsemesh.service.NodeReplacementProof
import com.kostadinosk.pulsemesh.service.PeerKeyPolicy
import com.kostadinosk.pulsemesh.service.PeerKeyPolicy.Decision
import com.kostadinosk.pulsemesh.service.SignedMeshPacketGuard
import com.kostadinosk.pulsemesh.service.WebClientRegistration
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import com.kostadinosk.pulsemesh.viewmodel.AnnouncedIdentity
import com.kostadinosk.pulsemesh.viewmodel.MeshViewModel
import com.kostadinosk.pulsemesh.viewmodel.nodeReplacedPacket
import kotlinx.coroutines.flow.update
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows

/** A contact's key must match its ID, and only the holder of an ID's key can retire it. */
@RunWith(RobolectricTestRunner::class)
class PeerKeyPolicyTest {

    /** A phone: its ID is the hash of its key, as in every release since 64-bit IDs. */
    private class Phone(val keys: E2eeKeyPair, val id: String = TacticalE2eeManager.derive64BitNodeId(keys.publicKeyBase64)) {
        val pk get() = keys.publicKeyBase64
        val short get() = "0x" + id.takeLast(4)
        val spk by lazy { TacticalE2eeManager.generateSignedPreKey(keys.privateKeyBase64, "spk_${id.takeLast(6)}")!! }
    }

    private fun phone() = Phone(TacticalE2eeManager.generateKeyPair())

    /** A browser: the ID is random, so it does not match the key. */
    private fun browser(id: String = "0x00C0FFEE1234BEEF") = Phone(TacticalE2eeManager.generateKeyPair(), id)

    /** Two real phones whose IDs end in the same four characters (about 300 tries: birthday problem). */
    private fun lookAlikes(): Pair<Phone, Phone> {
        val seen = HashMap<String, Phone>()
        while (true) {
            val p = phone()
            seen.put(p.short, p)?.let { return it to p }
        }
    }

    private var seq = 0

    private fun packet(
        from: Phone,
        type: String,
        payload: String = "",
        dst: String = "ALL",
        pk: String = from.pk,
        srcId: String = from.id,
        callsign: String = "Alpha",
        id: String = "pkt_${++seq}"
    ) = WireMeshPacket(
        packetId = id, srcNodeId = srcId, srcCallsign = callsign, dstNodeId = dst,
        type = type, payload = payload, senderPubKey = pk
    )

    /** Signed exactly as 2.4.9 signs: header signature, no other new field. */
    private fun WireMeshPacket.signedBy(p: Phone) = SignedMeshPacketGuard.signPacketHeader(this, p.keys.privateKeyBase64)

    private fun sosPayload(coord: String = "37.9838°, 23.7275°") = "MAYDAY: EMERGENCY SOS BEACON TRIGGERED BY Alpha @ $coord"

    private fun sos(from: Phone, coord: String = "37.9838°, 23.7275°", srcId: String = from.id) =
        packet(from, "SOS", sosPayload(coord), srcId = srcId).signedBy(from)

    private fun clear(from: Phone, srcId: String = from.id) =
        packet(from, "SOS_CLEAR", "SOS CLEARED by Alpha", srcId = srcId).signedBy(from)

    private fun announce(p: Phone, srcId: String = p.id) =
        packet(p, "KEY_ANNOUNCE", TacticalE2eeManager.buildKeyAnnouncePayload(p.pk, p.spk), dst = "BROADCAST", srcId = srcId)

    /** A first message to this phone, encrypted the 2.4.9 way with the phone's signed prekey. */
    private fun dm(vm: MeshViewModel, from: Phone, text: String, srcId: String = from.id, id: String = "dm_${++seq}"): WireMeshPacket {
        val spk = vm.prefs.getActiveSignedPreKey()!!
        val slot = "SIM_$id"
        DoubleRatchetEngine.initSessionV3AsInitiator(
            peerId = slot,
            localIdentityPrivB64 = from.keys.privateKeyBase64,
            localIdentityPubB64 = from.pk,
            peerIdentityPubB64 = vm.prefs.ecPublicKey,
            peerSpkId = spk.spkId,
            peerSpkPubB64 = spk.publicKeyBase64,
            peerSpkSigB64 = spk.signatureBase64
        )
        val ct = DoubleRatchetEngine.encrypt(slot, text.toByteArray(Charsets.UTF_8))!!
        DoubleRatchetEngine.removeSession(slot)
        return packet(from, "E2EE_DM", ct, dst = vm.uiState.value.localNodeId, srcId = srcId, id = id)
    }

    private fun idle() = Shadows.shadowOf(Looper.getMainLooper()).idle()

    private fun newViewModel() = MeshViewModel(ApplicationProvider.getApplicationContext<Application>())

    private fun MeshViewModel.receive(vararg packets: WireMeshPacket) = packets.forEach { handleIncomingPacket(it); idle() }

    private fun MeshViewModel.pins() = uiState.value.waypoints.map { it.id }.filter { it.startsWith("SOS-") }

    private fun MeshViewModel.incomingIn(thread: String) =
        persistentChatManager.getPacketsForThread(thread).filter { it.isIncoming }.map { it.content }

    private fun MeshViewModel.allIncomingDms() =
        persistentChatManager.getAllThreadIds().filter { it.startsWith("dm_") }.flatMap { incomingIn(it) }

    @Before
    fun setUp() {
        ConnectionDoctor.resetForTest()
        DoubleRatchetEngine.clearAllSessions()
        val app = ApplicationProvider.getApplicationContext<Application>()
        app.getSharedPreferences("pulsemesh_production_v11", Context.MODE_PRIVATE).edit().clear().commit()
    }

    // --- The table ---

    @Test
    fun `the known key is kept`() {
        val p = phone()
        val b = browser()
        assertEquals(Decision.KEEP, PeerKeyPolicy.decide(p.id, p.pk, p.pk, verified = false))
        assertEquals(Decision.KEEP, PeerKeyPolicy.decide(b.id, b.pk, b.pk, verified = true, proven = true))
    }

    @Test
    fun `a certified key is never replaced`() {
        val p = phone()
        for (verified in listOf(false, true)) for (proven in listOf(false, true)) {
            assertEquals(Decision.REJECT, PeerKeyPolicy.decide(p.id, p.pk, phone().pk, verified, proven))
        }
    }

    @Test
    fun `a certified key is accepted when none or a not certified one is known`() {
        val p = phone()
        assertEquals(Decision.ACCEPT, PeerKeyPolicy.decide(p.id, null, p.pk, verified = false))
        assertEquals(Decision.ACCEPT, PeerKeyPolicy.decide(p.id, phone().pk, p.pk, verified = false))
        assertEquals(Decision.ACCEPT, PeerKeyPolicy.decide(p.id, phone().pk, p.pk, verified = true))
    }

    @Test
    fun `a first not certified key is accepted`() {
        assertEquals(Decision.ACCEPT, PeerKeyPolicy.decide("0x00C0FFEE1234BEEF", null, phone().pk, verified = false))
    }

    @Test
    fun `a new key for a verified contact waits for the user`() {
        for (proven in listOf(false, true)) {
            assertEquals(Decision.HOLD_PENDING, PeerKeyPolicy.decide("0x00C0FFEE1234BEEF", phone().pk, phone().pk, true, proven))
        }
    }

    @Test
    fun `a new key for another contact needs proof`() {
        val old = phone().pk
        val new = phone().pk
        assertEquals(Decision.REJECT, PeerKeyPolicy.decide("0x00C0FFEE1234BEEF", old, new, verified = false))
        assertEquals(Decision.ACCEPT_CHANGED, PeerKeyPolicy.decide("0x00C0FFEE1234BEEF", old, new, verified = false, proven = true))
        // Four characters cannot certify a key, whatever they are.
        val p = phone()
        assertEquals(Decision.REJECT, PeerKeyPolicy.decide(p.short, old, p.pk, verified = false))
    }

    // --- Any packet can carry a key ---

    @Test
    fun `an unsigned heartbeat with another key changes nothing and a forged clear after it removes nothing`() {
        for (victim in listOf(phone(), browser())) {
            setUp()
            val vm = newViewModel()
            val attacker = phone()
            vm.receive(announce(victim), sos(victim))
            assertEquals(1, vm.pins().size)
            val alarm = vm.uiState.value.incomingSosAlert

            vm.receive(packet(victim, "HEARTBEAT", pk = attacker.pk))
            assertEquals(victim.pk, vm.prefs.getPeerPublicKey(victim.id))
            assertEquals(victim.pk, vm.peersBackingMap[victim.id.takeLast(4)]!!.publicKeyBase64)
            assertNull(vm.prefs.getPendingChangedPeerPublicKey(victim.id))

            vm.receive(clear(attacker, srcId = victim.id))
            assertEquals(1, vm.pins().size)
            assertEquals(alarm, vm.uiState.value.incomingSosAlert)
            assertEquals(victim.pk, vm.prefs.getPeerPublicKey(victim.id))

            vm.receive(clear(victim))
            assertEquals(emptyList<String>(), vm.pins())
            assertEquals("", vm.uiState.value.incomingSosAlert)
        }
    }

    @Test
    fun `no packet type can replace a certified key or its prekey`() {
        val vm = newViewModel()
        val victim = phone()
        val attacker = phone()
        vm.receive(announce(victim))
        assertEquals(victim.spk.spkId, vm.prefs.getPeerSignedPreKey(victim.id)?.spkId)
        val claim = TacticalE2eeManager.signUsernameClaim(
            com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord(
                username = "victim_name", displayName = "V", nodeId = victim.id, publicKeyBase64 = attacker.pk,
                saltHex = "", claimedAt = 5L, spkId = attacker.spk.spkId,
                spkPublicKeyBase64 = attacker.spk.publicKeyBase64, spkSignatureBase64 = attacker.spk.signatureBase64
            ),
            attacker.keys.privateKeyBase64
        )
        vm.receive(
            announce(attacker, srcId = victim.id),
            packet(victim, "KEY_REQ", pk = attacker.pk, dst = vm.uiState.value.localNodeId),
            packet(victim, "KEY_RESYNC", pk = attacker.pk, dst = vm.uiState.value.localNodeId),
            packet(victim, "USERNAME_CLAIM", claim.toJson().toString(), pk = attacker.pk),
            packet(victim, "KEY_VERIFY:" + com.kostadinosk.pulsemesh.service.Bell202AcousticModem.fingerprintChecksum8(attacker.pk), pk = attacker.pk),
            packet(attacker, "GPS_BEACON", srcId = victim.id).signedBy(attacker)
        )
        assertEquals(victim.pk, vm.prefs.getPeerPublicKey(victim.id))
        assertEquals(victim.spk.spkId, vm.prefs.getPeerSignedPreKey(victim.id)?.spkId)
        assertFalse(vm.prefs.isPeerKeyChanged(victim.id))
        assertFalse(vm.prefs.isPeerExplicitlyVerified(victim.id))
        assertTrue(vm.prefs.getUsernameClaim("victim_name")?.publicKeyBase64 != attacker.pk)
    }

    @Test
    fun `a message encrypted with another key is not shown as the contact`() {
        val vm = newViewModel()
        val victim = phone()
        val attacker = phone()
        vm.receive(announce(victim), dm(vm, victim, "real"))
        vm.receive(dm(vm, attacker, "forged", srcId = victim.id))
        assertEquals(listOf("real"), vm.allIncomingDms())
        assertEquals(victim.pk, vm.prefs.getPeerPublicKey(victim.id))
        // The real contact still gets through afterwards.
        vm.receive(dm(vm, victim, "still me"))
        assertEquals(setOf("real", "still me"), vm.allIncomingDms().toSet())
    }

    @Test
    fun `a verified contact with a new key is held and nothing falls back`() {
        val vm = newViewModel()
        val old = browser()
        val new = browser(old.id)
        vm.receive(announce(old))
        vm.prefs.markPeerExplicitlyVerified(old.id, true)
        vm.receive(announce(new), dm(vm, new, "who is this"))
        assertEquals(old.pk, vm.prefs.getPeerPublicKey(old.id))
        assertEquals(new.pk, vm.prefs.getPendingChangedPeerPublicKey(old.id))
        assertTrue(vm.prefs.isPeerKeyChanged(old.id))
        assertTrue(vm.prefs.isPeerExplicitlyVerified(old.id))
        assertEquals(emptyList<String>(), vm.allIncomingDms())
        vm.refreshConversationsList()
        assertTrue("reading the chat list must not accept the key", vm.prefs.isPeerKeyChanged(old.id))
        assertTrue(vm.uiState.value.conversations.single { it.threadId == "dm_${old.short}" }.isKeyChangedWarning)

        // Accepting is the user's choice.
        vm.acceptChangedPeerKey(old.short)
        assertEquals(new.pk, vm.prefs.getPeerPublicKey(old.id))
        assertFalse(vm.prefs.isPeerKeyChanged(old.id))
    }

    @Test
    fun `an unverified browser contact that proves its new key goes on in the same chat`() {
        val vm = newViewModel()
        val old = browser()
        val new = browser(old.id)
        vm.receive(announce(old), dm(vm, old, "one"))
        vm.receive(announce(new))
        assertEquals("an announcement proves nothing", old.pk, vm.prefs.getPeerPublicKey(old.id))
        vm.receive(dm(vm, new, "two"))
        assertEquals(new.pk, vm.prefs.getPeerPublicKey(old.id))
        assertEquals(setOf("one", "two"), vm.incomingIn("dm_${old.short}").toSet())
        assertTrue(vm.uiState.value.conversations.single { it.threadId == "dm_${old.short}" }.isKeyChangedWarning)
    }

    // --- Short IDs ---

    @Test
    fun `a short ID never touches a contact known by its full ID`() {
        val vm = newViewModel()
        val victim = phone()
        val attacker = phone()
        vm.receive(announce(victim), dm(vm, victim, "hello"), sos(victim))
        vm.prefs.markPeerExplicitlyVerified(victim.id, true)
        val session = DoubleRatchetEngine.exportSessionStateJson(victim.id.removePrefix("0x"))
        assertNotNull("the session belongs to the full ID", session)
        val pins = vm.uiState.value.waypoints
        val alarm = vm.uiState.value.incomingSosAlert

        vm.receive(
            announce(attacker, srcId = victim.short),
            packet(attacker, "KEY_RESYNC", dst = vm.uiState.value.localNodeId, srcId = victim.short),
            dm(vm, attacker, "from a short ID", srcId = victim.short),
            clear(attacker, srcId = victim.short)
        )
        assertEquals(victim.pk, vm.prefs.getPeerPublicKey(victim.id))
        assertEquals(victim.spk.spkId, vm.prefs.getPeerSignedPreKey(victim.id)?.spkId)
        assertTrue(vm.prefs.isPeerExplicitlyVerified(victim.id))
        assertEquals(session, DoubleRatchetEngine.exportSessionStateJson(victim.id.removePrefix("0x")))
        assertEquals(pins, vm.uiState.value.waypoints)
        assertEquals(alarm, vm.uiState.value.incomingSosAlert)
        assertEquals(listOf("hello"), vm.incomingIn("dm_${victim.short}"))

        // A signed SOS under the short ID still alarms, marked, next to the known one.
        vm.receive(sos(attacker, "40.0000°, 22.0000°", srcId = victim.short))
        assertTrue(vm.uiState.value.incomingSosAlert.endsWith("(identity not confirmed)"))
        assertEquals(2, vm.pins().size)
        assertTrue(vm.uiState.value.waypoints.containsAll(pins))

        // Nor can storage be reached through the short form.
        assertNotEquals(victim.pk, vm.prefs.getPeerPublicKey(victim.short))
        assertFalse(vm.prefs.isPeerExplicitlyVerified(victim.short))
    }

    @Test
    fun `a full ID is never answered with a stranger's short entry but old saved data stays readable`() {
        val vm = newViewModel()
        val p = phone()
        val stranger = phone()
        vm.prefs.trustAndUpdatePeerPublicKey(p.short, stranger.pk)
        vm.prefs.markPeerExplicitlyVerified(p.short, true)
        assertNull(vm.prefs.getPeerPublicKey(p.id))
        assertFalse(vm.prefs.isPeerExplicitlyVerified(p.id))

        // 2.4.9 stored a phone's key, prekey and marks under the last four characters.
        val old = phone()
        vm.prefs.trustAndUpdatePeerPublicKey(old.short, old.pk)
        vm.prefs.markPeerExplicitlyVerified(old.short, true)
        vm.prefs.savePeerSignedPreKey(old.short, old.pk, old.spk.spkId, old.spk.publicKeyBase64, old.spk.signatureBase64)
        assertEquals(old.pk, vm.prefs.getPeerPublicKey(old.id))
        assertTrue(vm.prefs.isPeerExplicitlyVerified(old.id))
        assertEquals(old.spk.spkId, vm.prefs.getPeerSignedPreKey(old.id)?.spkId)
        vm.receive(announce(old), dm(vm, old, "after the update"), announce(phone(), srcId = old.id))
        assertEquals(old.pk, vm.prefs.getPeerPublicKey(old.id))
        assertTrue(vm.prefs.isPeerExplicitlyVerified(old.id))
        assertEquals(listOf("after the update"), vm.incomingIn("dm_${old.short}"))
    }

    // --- IDs that end the same ---

    @Test
    fun `two people whose IDs end the same each get their own pin, alarm, key and chat`() {
        val vm = newViewModel()
        val (a, b) = lookAlikes()
        vm.receive(announce(a), announce(b), dm(vm, a, "from a"), dm(vm, b, "from b"))
        assertEquals(a.pk, vm.prefs.getPeerPublicKey(a.id))
        assertEquals(b.pk, vm.prefs.getPeerPublicKey(b.id))
        val threads = vm.persistentChatManager.getAllThreadIds().filter { it.startsWith("dm_") }
        assertEquals(2, threads.size)
        assertEquals(setOf(listOf("from a"), listOf("from b")), threads.map { vm.incomingIn(it) }.toSet())
        assertTrue(vm.uiState.value.conversations.map { it.threadId }.containsAll(threads))

        vm.receive(sos(a), sos(b, "40.0000°, 22.0000°"))
        assertEquals(2, vm.pins().size)
        assertFalse(vm.uiState.value.incomingSosAlert.contains("not confirmed"))
        val alarmOfB = vm.uiState.value.incomingSosAlert
        vm.receive(clear(a))
        assertEquals(1, vm.pins().size)
        assertEquals(40.0, vm.uiState.value.waypoints.single { it.id.startsWith("SOS-") }.latitude, 0.0)
        assertEquals(alarmOfB, vm.uiState.value.incomingSosAlert)
        vm.receive(clear(b))
        assertEquals("", vm.uiState.value.incomingSosAlert)
    }

    @Test
    fun `an answer goes to the right one of two look-alikes`() {
        val vm = newViewModel()
        val (a, b) = lookAlikes()
        vm.receive(announce(a), announce(b))
        for (p in listOf(a, b, a)) {
            val before = vm.persistentChatManager.getAllThreadIds()
            vm.receive(dm(vm, p, "ping from ${p.id}"))
            val thread = vm.persistentChatManager.getAllThreadIds().single { "ping from ${p.id}" in vm.incomingIn(it) }
            vm.sendMessageInThread(thread, "pong to ${p.id} (${before.size})")
            idle()
            val sent = vm.getPendingDtnPacketsSnapshot().last { it.type == "E2EE_DM" }
            val spk = p.spk
            val plain = DoubleRatchetEngine.decryptV3(
                peerId = "READ_${sent.packetId}", payload = sent.payload, localIdentityPrivB64 = p.keys.privateKeyBase64,
                acceptedPeerIdentityPubs = listOf(vm.prefs.ecPublicKey),
                resolveLocalSignedPreKey = { spk.privateKeyBase64 to spk.publicKeyBase64 }
            )
            // The first answer opens a session only this phone can read; later ones go on inside it.
            if (plain != null) assertTrue(String(plain, Charsets.UTF_8).startsWith("pong to ${p.id}"))
            val other = if (p === a) b else a
            assertNull(
                DoubleRatchetEngine.decryptV3(
                    peerId = "SPY_${sent.packetId}", payload = sent.payload, localIdentityPrivB64 = other.keys.privateKeyBase64,
                    acceptedPeerIdentityPubs = listOf(vm.prefs.ecPublicKey),
                    resolveLocalSignedPreKey = { other.spk.privateKeyBase64 to other.spk.publicKeyBase64 }
                )
            )
        }
    }

    @Test
    fun `someone whose ID ends like mine still reaches me with an SOS`() {
        val vm = newViewModel()
        val p = phone()
        vm._uiState.update { it.copy(localNodeId = "0x0123456789AB" + p.id.takeLast(4)) }
        vm.receive(sos(p))
        assertTrue(vm.uiState.value.incomingSosAlert.contains("Alpha"))
        assertEquals(1, vm.pins().size)
        vm.offGridBleEngine.handleIncomingL2capLine(vm.offGridBleEngine.packetToJson(clear(p)), null)
        idle()
        assertEquals("", vm.uiState.value.incomingSosAlert)
    }

    // --- SOS signed with an unknown key ---

    @Test
    fun `an SOS signed with another key alarms but is marked and changes nothing of the contact`() {
        for ((victim, verified) in listOf(phone() to false, browser() to false, browser() to true)) {
            setUp()
            val vm = newViewModel()
            val attacker = phone()
            vm.receive(announce(victim), sos(victim))
            vm.prefs.markPeerExplicitlyVerified(victim.id, verified)
            val node = vm.peersBackingMap[victim.id.takeLast(4)]!!
            val pin = vm.uiState.value.waypoints.single { it.id.startsWith("SOS-") }
            val alarm = vm.uiState.value.incomingSosAlert

            vm.receive(sos(attacker, "10.0000°, 10.0000°", srcId = victim.id))
            assertTrue(vm.uiState.value.incomingSosAlert.endsWith("(identity not confirmed)"))
            assertTrue(pin in vm.uiState.value.waypoints)
            assertEquals(victim.pk, vm.prefs.getPeerPublicKey(victim.id))
            val after = vm.peersBackingMap[victim.id.takeLast(4)]!!
            assertEquals(node.latitude to node.longitude, after.latitude to after.longitude)
            assertEquals(node.publicKeyBase64, after.publicKeyBase64)

            // The same signer can end its own alarm, and only that one: the banner goes back to the contact's.
            vm.receive(clear(attacker, srcId = victim.id))
            assertEquals(alarm, vm.uiState.value.incomingSosAlert)
            assertEquals(listOf(pin.id), vm.pins())
        }
    }

    @Test
    fun `a contact that proves a new key cannot clear an SOS sent with the old one`() {
        val vm = newViewModel()
        val old = browser()
        val new = browser(old.id)
        vm.receive(sos(old), packet(new, "GPS_BEACON").signedBy(new))
        assertEquals(new.pk, vm.prefs.getPeerPublicKey(old.id))
        vm.receive(clear(new))
        assertEquals(1, vm.pins().size)
        assertTrue(vm.uiState.value.incomingSosAlert.contains("Alpha"))
    }

    @Test
    fun `an old signed packet does not bring an old key back`() {
        val vm = newViewModel()
        val old = browser()
        val new = browser(old.id)
        val recorded = packet(old, "GPS_BEACON").copy(timestamp = System.currentTimeMillis() - 3_600_000L).signedBy(old)
        vm.receive(announce(old), dm(vm, new, "new key"))
        assertEquals(new.pk, vm.prefs.getPeerPublicKey(old.id))
        vm.receive(recorded)
        assertEquals(new.pk, vm.prefs.getPeerPublicKey(old.id))
    }

    @Test
    fun `an SOS survives a relay that changes the attached key`() {
        val vm = newViewModel()
        val p = phone()
        vm.receive(announce(p), sos(p).copy(senderPubKey = phone().pk))
        assertTrue(vm.uiState.value.incomingSosAlert.contains("Alpha"))
        assertFalse(vm.uiState.value.incomingSosAlert.contains("not confirmed"))
        assertEquals(p.pk, vm.prefs.getPeerPublicKey(p.id))
    }

    @Test
    fun `a dismissed alarm does not come back when another one is cleared`() {
        val vm = newViewModel()
        val a = phone()
        val b = phone()
        vm.receive(sos(a))
        vm.dismissIncomingSosAlert()
        vm.receive(sos(b), clear(b))
        assertEquals("", vm.uiState.value.incomingSosAlert)
        assertEquals(1, vm.pins().size)
    }

    // --- Retiring ---

    @Test
    fun `an unsigned NODE_REPLACED retires nobody and the victim's SOS alarms`() {
        val vm = newViewModel()
        val victim = phone()
        val attacker = phone()
        vm.receive(announce(victim), dm(vm, victim, "hi"))
        vm.prefs.markPeerExplicitlyVerified(victim.id, true)
        vm.receive(packet(attacker, "NODE_REPLACED", victim.id, callsign = "Mallory"))
        assertTrue(vm.uiState.value.nodes.any { it.id == victim.short })
        assertFalse(vm.isPeerNodeRetired(victim.id))
        assertFalse(vm.autoHotspotNegotiator.isPeerRetired(victim.id))
        assertFalse(vm.offGridBleEngine.isPeerRetired(victim.id))
        assertFalse(vm.prefs.isPeerExplicitlyVerified(attacker.id))
        assertEquals(listOf("hi"), vm.incomingIn("dm_${victim.short}"))
        assertTrue("the new ID is a new contact", vm.uiState.value.nodes.any { it.id == attacker.short })
        vm.receive(sos(victim))
        assertTrue(vm.uiState.value.incomingSosAlert.contains("Alpha"))
        assertEquals(1, vm.pins().size)
    }

    /** NODE_REPLACED as 2.5.0 sends it. Leave out [signer] for a packet of 2.4.9. */
    private fun replaced(from: Phone, to: Phone, signer: Phone? = from, named: Phone = to, at: Long = System.currentTimeMillis()) =
        packet(to, "NODE_REPLACED", from.id).copy(
            encryptedKeysJson = signer?.let {
                NodeReplacementProof.create(from.id, named.id, it.pk, it.keys.privateKeyBase64, at).toJson()
            }.orEmpty()
        )

    @Test
    fun `a proven new key keeps the chat and the verified mark`() {
        val vm = newViewModel()
        val old = phone()
        val new = phone()
        val secret = TacticalE2eeManager.generatePairLinkSecretBase64()
        vm.receive(announce(old), dm(vm, old, "before"))
        vm.prefs.savePeerLinkSecret(old.id, secret)
        assertTrue(vm.prefs.isPeerExplicitlyVerified(old.id))
        vm.selectThread("dm_${old.short}")

        vm.receive(replaced(old, new))
        assertEquals(new.pk, vm.prefs.getPeerPublicKey(new.id))
        assertTrue(vm.prefs.isPeerExplicitlyVerified(new.id))
        assertEquals(secret, vm.prefs.getPeerLinkSecret(new.id))
        assertFalse("the mark moved", vm.prefs.isPeerExplicitlyVerified(old.id))
        assertTrue(vm.isPeerNodeRetired(old.id))
        assertFalse(vm.uiState.value.nodes.any { it.id == old.short })
        assertEquals("dm_${new.short}", vm.uiState.value.selectedThreadId)
        assertFalse("dm_${old.short}" in vm.persistentChatManager.getAllThreadIds())
        val chat = vm.incomingIn("dm_${new.short}")
        assertTrue("before" in chat)
        assertEquals("one visible note", 1, chat.count { it.contains("new security key") })

        vm.receive(replaced(old, new).copy(packetId = "nrep_2"), dm(vm, new, "after"))
        assertTrue("after" in vm.incomingIn("dm_${new.short}"))
    }

    @Test
    fun `a proven new key keeps a mark the user set by hand and gives none to others`() {
        for (verified in listOf(true, false)) {
            setUp()
            val vm = newViewModel()
            val old = phone()
            val new = phone()
            vm.receive(announce(old))
            // No pairing secret here: that one counts as verified by itself.
            if (verified) vm.prefs.markPeerExplicitlyVerified(old.id, true)
            vm.receive(replaced(old, new))
            assertTrue(vm.isPeerNodeRetired(old.id))
            assertEquals(verified, vm.prefs.isPeerExplicitlyVerified(new.id))
            assertFalse(vm.prefs.isPeerExplicitlyVerified(old.id))
        }
    }

    @Test
    fun `a replacement proof counts only for the two IDs and the key it was made for`() {
        val vm = newViewModel()
        val victim = phone()
        val attacker = phone()
        val real = phone()
        vm.receive(announce(victim))
        vm.prefs.markPeerExplicitlyVerified(victim.id, true)
        vm.receive(
            replaced(victim, attacker, signer = null),
            replaced(victim, attacker, signer = attacker),
            replaced(victim, attacker, signer = victim, named = real),
            // The real proof, sent by someone else under the new ID with another key.
            replaced(victim, real).copy(senderPubKey = attacker.pk),
            replaced(victim, real, at = System.currentTimeMillis() + 48 * 3_600_000L)
        )
        assertTrue(vm.prefs.isPeerExplicitlyVerified(victim.id))
        assertFalse(vm.prefs.isPeerExplicitlyVerified(attacker.id))
        assertFalse(vm.isPeerNodeRetired(victim.id))
        assertTrue(vm.uiState.value.nodes.any { it.id == victim.short })
    }

    @Test
    fun `this phone signs its own replacement with the old key and every format keeps the proof`() {
        val vm = newViewModel()
        val me = vm.announcedIdentity
        vm.rotateEncryptionKeys()
        val newId = vm.prefs.nodeId
        assertNotEquals(me.nodeId, newId)
        assertEquals("the next change is signed with the new key", newId, vm.announcedIdentity.nodeId)
        // Build the announcement again as it was built during the change.
        vm.announcedIdentity = me
        val sent = vm.nodeReplacedPacket(me.nodeId, newId, "Me")

        for (got in listOf(
            CompactMeshProtocol.decodeLegacyJson(CompactMeshProtocol.toCanonicalJson(sent), "x"),
            CompactMeshProtocol.decodeLegacyJson(vm.offGridBleEngine.packetToJson(sent), "x"),
            CompactMeshProtocol.decodeLineAuto(CompactMeshProtocol.encodeCompactLine(sent), "x")
        )) {
            assertEquals("2.4.9 reads the old ID here", me.nodeId, got!!.payload.trim())
            val proof = NodeReplacementProof.fromJson(got.encryptedKeysJson)!!
            assertEquals(me.publicKey, proof.oldPublicKey)
            assertTrue(proof.isValid(me.nodeId, newId))
            assertFalse(proof.isValid(me.nodeId, phone().id))
        }
    }

    @Test
    fun `a phone signs no replacement for an ID whose key it no longer has`() {
        val vm = newViewModel()
        val before = vm.prefs.nodeId
        vm.prefs.wipeSensitiveVaultForDuress()
        assertNotEquals(before, vm.prefs.nodeId)
        // A packet for the change could only be signed with the key of before, and is not signed with another one.
        vm.announcedIdentity = AnnouncedIdentity.of(vm.prefs)
        assertEquals("", vm.nodeReplacedPacket(before, vm.prefs.nodeId, "Me").encryptedKeysJson)
    }

    @Test
    fun `retiring never blocks an SOS and a signed packet ends it`() {
        val vm = newViewModel()
        val p = phone()
        vm.receive(announce(p))
        vm.evictReplacedPeerNode(p.id, phone().id)
        assertTrue(vm.isPeerNodeRetired(p.id))
        vm.receive(packet(p, "HEARTBEAT"))
        assertTrue("an unsigned packet does not end it", vm.isPeerNodeRetired(p.id))
        vm.receive(sos(phone(), srcId = p.id))
        assertTrue(vm.uiState.value.incomingSosAlert.endsWith("(identity not confirmed)"))
        assertTrue("another key does not end it", vm.isPeerNodeRetired(p.id))

        vm.receive(sos(p))
        assertTrue(vm.uiState.value.incomingSosAlert.contains("Alpha"))
        assertFalse(vm.uiState.value.incomingSosAlert.contains("not confirmed"))
        assertFalse(vm.isPeerNodeRetired(p.id))
        assertFalse(vm.autoHotspotNegotiator.isPeerRetired(p.id))
        assertFalse(vm.offGridBleEngine.isPeerRetired(p.id))
        assertTrue(vm.uiState.value.nodes.any { it.id == p.short })
    }

    @Test
    fun `retiring one ID leaves a look-alike alone`() {
        val vm = newViewModel()
        val (a, b) = lookAlikes()
        vm.evictReplacedPeerNode(a.id, phone().id)
        assertTrue(vm.isPeerNodeRetired(a.id))
        assertFalse(vm.isPeerNodeRetired(b.id))
        vm.receive(announce(b), dm(vm, b, "not retired"))
        assertEquals(listOf("not retired"), vm.allIncomingDms())
    }

    @Test
    fun `a radio address that carries two IDs retires neither`() {
        val vm = newViewModel()
        val adapter = (ApplicationProvider.getApplicationContext<Application>()
            .getSystemService(Context.BLUETOOTH_SERVICE) as android.bluetooth.BluetoothManager).adapter
        val device = adapter.getRemoteDevice("AA:BB:CC:DD:EE:01")
        val a = phone()
        val relayed = phone()
        for (p in listOf(a, relayed)) {
            vm.offGridBleEngine.handleIncomingL2capLine(vm.offGridBleEngine.packetToJson(announce(p)), device)
            idle()
        }
        assertTrue(vm.uiState.value.nodes.map { it.id }.containsAll(listOf(a.short, relayed.short)))
        assertFalse(vm.isPeerNodeRetired(a.id))
        assertFalse(vm.offGridBleEngine.isPeerRetired(a.id))
    }

    // --- Session resets ---

    @Test
    fun `unsigned resync requests reset a session at most once a minute`() {
        val vm = newViewModel()
        val p = phone()
        val me = vm.uiState.value.localNodeId
        val slot = p.id.removePrefix("0x")
        vm.receive(announce(p), dm(vm, p, "hello"))
        assertTrue(DoubleRatchetEngine.hasSession(slot))
        vm.receive(packet(p, "KEY_RESYNC", "x", dst = me))
        assertFalse("the first request is honoured", DoubleRatchetEngine.hasSession(slot))

        vm.receive(dm(vm, p, "again"))
        assertTrue(DoubleRatchetEngine.hasSession(slot))
        vm.receive(
            packet(p, "KEY_RESYNC", "y", dst = me),
            announce(p),
            packet(p, "E2EE_DM", DoubleRatchetEngine.ENVELOPE_PREFIX_V3 + "bm90IGpzb24=", dst = me)
        )
        assertTrue(DoubleRatchetEngine.hasSession(slot))
    }

    // --- Browsers ---

    @Test
    fun `a browser cannot take over the ID of a phone or of the host`() {
        val vm = newViewModel()
        val victim = phone()
        val attacker = phone()
        vm.receive(announce(victim))
        val hostNodes = vm.uiState.value.nodes.filter { it.isSelf }
        for (id in listOf(victim.id, victim.short, "0x111111111111" + victim.id.takeLast(4), vm.uiState.value.localNodeId)) {
            for (pk in listOf(attacker.pk, victim.pk, "")) {
                vm.handleWebClientRegistration(WebClientRegistration(id, "Mallory", pk))
                idle()
            }
        }
        val row = vm.peersBackingMap[victim.id.takeLast(4)]!!
        assertEquals("Alpha", row.callsign)
        assertEquals(victim.pk, row.publicKeyBase64)
        assertFalse(row.transports.contains("WEB PORTAL"))
        assertEquals(victim.pk, vm.prefs.getPeerPublicKey(victim.id))
        assertEquals(hostNodes, vm.uiState.value.nodes.filter { it.isSelf })

        val b = browser("0x00C0FFEE12340B0B")
        vm.handleWebClientRegistration(WebClientRegistration(b.id, "Webby", b.pk))
        idle()
        assertEquals("Webby", vm.peersBackingMap["0B0B"]!!.callsign)
        assertEquals(b.pk, vm.prefs.getPeerPublicKey(b.id))
    }

    // --- The user's own choice ---

    @Test
    fun `a scanned code may replace a key that does not match the ID but not one that does`() {
        val vm = newViewModel()
        val p = phone()
        val web = browser()
        val webNew = browser(web.id)
        val attacker = phone()
        vm.receive(announce(p), announce(web))
        fun scan(id: String, pk: String) =
            vm.importInstantJoinQrPayload("pulsemesh://join?id=$id&cs=Someone&pk=${java.net.URLEncoder.encode(pk, "UTF-8")}&ws=" +
                java.net.URLEncoder.encode(TacticalE2eeManager.generatePairLinkSecretBase64(), "UTF-8"))
        assertFalse(scan(p.id, attacker.pk).first)
        assertEquals(p.pk, vm.prefs.getPeerPublicKey(p.id))
        assertFalse("nothing of a wrong code is saved", vm.prefs.isPeerExplicitlyVerified(p.id))
        assertTrue(scan(web.id, webNew.pk).first)
        assertEquals(webNew.pk, vm.prefs.getPeerPublicKey(web.id))
        assertTrue(vm.prefs.isPeerExplicitlyVerified(web.id))
    }

    // --- 2.4.9 ---

    @Test
    fun `packets built the 2_4_9 way still work in both directions`() {
        val vm = newViewModel()
        val p = phone()
        vm.sendMessageInThread("dm_${p.short}", "queued before any key")
        idle()
        vm.receive(announce(p), dm(vm, p, "hello from 2.4.9"))
        assertEquals(listOf("hello from 2.4.9"), vm.incomingIn("dm_${p.short}"))
        val queued = vm.getPendingDtnPacketsSnapshot().first { it.type == "E2EE_DM" }
        val spk = p.spk
        val plain = DoubleRatchetEngine.decryptV3(
            peerId = "OLD_PHONE", payload = queued.payload, localIdentityPrivB64 = p.keys.privateKeyBase64,
            acceptedPeerIdentityPubs = listOf(vm.prefs.ecPublicKey),
            resolveLocalSignedPreKey = { spk.privateKeyBase64 to spk.publicKeyBase64 }
        )
        assertEquals("queued before any key", plain?.let { String(it, Charsets.UTF_8) })

        val ring = packet(p, "CALL_RING", "RING", dst = vm.uiState.value.localNodeId).signedBy(p)
        vm.receive(CompactMeshProtocol.decodeLegacyJson(CompactMeshProtocol.toCanonicalJson(ring), "BLE GATT")!!)
        assertEquals(CallSignalingState.RINGING_INCOMING, vm.uiState.value.callState)
    }
}
