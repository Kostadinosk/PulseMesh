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
import com.kostadinosk.pulsemesh.model.MeshPacket
import com.kostadinosk.pulsemesh.model.PacketType
import com.kostadinosk.pulsemesh.service.ConnectionDoctor
import com.kostadinosk.pulsemesh.service.NodeReplacementProof
import com.kostadinosk.pulsemesh.service.SignedMeshPacketGuard
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import com.kostadinosk.pulsemesh.viewmodel.MeshViewModel
import org.junit.After
import org.junit.Before
import org.robolectric.Shadows

/** Phones, browsers and the packets they send, for tests about who a packet is really from. */
abstract class PeerIdentityTestBase {

    @After
    fun stopPhones() = stopTestPhones()

    /** A phone: its ID is the hash of its key, as in every release since 64-bit IDs. */
    class Phone(val keys: E2eeKeyPair, val id: String = TacticalE2eeManager.derive64BitNodeId(keys.publicKeyBase64)) {
        val pk get() = keys.publicKeyBase64
        val short get() = "0x" + id.takeLast(4)
        val spk by lazy { TacticalE2eeManager.generateSignedPreKey(keys.privateKeyBase64, "spk_${id.takeLast(6)}")!! }
    }

    protected fun phone() = Phone(TacticalE2eeManager.generateKeyPair())

    /** A browser: the ID is random, so it does not match the key. */
    protected fun browser(id: String = "0x00C0FFEE1234BEEF") = Phone(TacticalE2eeManager.generateKeyPair(), id)

    /** Two real phones whose IDs end in the same four characters (about 300 tries: birthday problem). */
    protected fun lookAlikes(): Pair<Phone, Phone> {
        val seen = HashMap<String, Phone>()
        while (true) {
            val p = phone()
            seen.put(p.short, p)?.let { return it to p }
        }
    }

    private var seq = 0

    /** The sessions each phone keeps from the messages it sent, by its key. */
    private val sessionsOf = HashMap<String, MutableList<String>>()

    protected fun packet(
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
    protected fun WireMeshPacket.signedBy(p: Phone) = SignedMeshPacketGuard.signPacketHeader(this, p.keys.privateKeyBase64)

    protected fun sosPayload(coord: String = "37.9838°, 23.7275°") = "MAYDAY: EMERGENCY SOS BEACON TRIGGERED BY Alpha @ $coord"

    protected fun sos(from: Phone, coord: String = "37.9838°, 23.7275°", srcId: String = from.id) =
        packet(from, "SOS", sosPayload(coord), srcId = srcId).signedBy(from)

    protected fun clear(from: Phone, srcId: String = from.id) =
        packet(from, "SOS_CLEAR", "SOS CLEARED by Alpha", srcId = srcId).signedBy(from)

    protected fun announce(p: Phone, srcId: String = p.id) =
        packet(p, "KEY_ANNOUNCE", TacticalE2eeManager.buildKeyAnnouncePayload(p.pk, p.spk), dst = "BROADCAST", srcId = srcId)

    /** A first message to this phone, encrypted the 2.4.9 way with the phone's signed prekey. */
    protected fun dm(vm: MeshViewModel, from: Phone, text: String, srcId: String = from.id, id: String = "dm_${++seq}"): WireMeshPacket {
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
        sessionsOf.getOrPut(from.pk) { mutableListOf() } += slot
        return packet(from, "E2EE_DM", ct, dst = vm.uiState.value.localNodeId, srcId = srcId, id = id)
    }

    protected fun idle() = Shadows.shadowOf(Looper.getMainLooper()).idle()

    protected open fun newViewModel() = testPhone(ApplicationProvider.getApplicationContext<Application>())

    protected fun MeshViewModel.receive(vararg packets: WireMeshPacket) = packets.forEach { handleIncomingPacket(it); idle() }

    protected fun MeshViewModel.pins() = uiState.value.waypoints.map { it.id }.filter { it.startsWith("SOS-") }

    protected fun MeshViewModel.incomingIn(thread: String) =
        persistentChatManager.getPacketsForThread(thread).filter { it.isIncoming }.map { it.content }

    protected fun MeshViewModel.allIncomingDms() =
        persistentChatManager.getAllThreadIds().filter { it.startsWith("dm_") }.flatMap { incomingIn(it) }

    @Before
    fun setUp() {
        ConnectionDoctor.resetForTest()
        DoubleRatchetEngine.clearAllSessions()
        val app = ApplicationProvider.getApplicationContext<Application>()
        app.getSharedPreferences("pulsemesh_production_v11", Context.MODE_PRIVATE).edit().clear().commit()
    }

    /**
     * NODE_REPLACED as 2.5.0 sends it: a proof by the old key and a header signature by the new one.
     * Leave out [signer] for a packet of 2.4.9.
     */
    protected fun replaced(
        from: Phone,
        to: Phone,
        signer: Phone? = from,
        named: Phone = to,
        at: Long = System.currentTimeMillis()
    ): WireMeshPacket {
        val plain = packet(to, "NODE_REPLACED", from.id)
        if (signer == null) return plain
        val proof = NodeReplacementProof.create(from.id, named.id, signer.pk, signer.keys.privateKeyBase64, at).toJson()
        return plain.copy(encryptedKeysJson = proof).signedBy(to)
    }

    protected fun sha256(text: String): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

    /** The hash of the payload that this phone last sent under [id]: a receipt's proof names it. */
    protected fun MeshViewModel.hashSent(id: String): String =
        dtnCourierEngine.sent.hashesOf(id.substringBefore("~r")).lastOrNull().orEmpty()

    protected fun saved() = ApplicationProvider.getApplicationContext<Application>()
        .getSharedPreferences("pulsemesh_production_v11", Context.MODE_PRIVATE)

    /** What [p] reads when it tries its own keys on a message this phone sent. Null if it cannot open it. */
    protected fun opens(vm: MeshViewModel, p: Phone, sent: WireMeshPacket): String? {
        sessionsOf[p.pk].orEmpty().asReversed().forEach { slot ->
            DoubleRatchetEngine.decryptV3(slot, sent.payload, p.keys.privateKeyBase64, listOf(vm.prefs.ecPublicKey), { null })
                ?.let { return String(it, Charsets.UTF_8) }
        }
        val slot = "READER_${++seq}"
        val plain = if (sent.payload.startsWith(DoubleRatchetEngine.ENVELOPE_PREFIX_V3)) {
            DoubleRatchetEngine.decryptV3(
                peerId = slot,
                payload = sent.payload,
                localIdentityPrivB64 = p.keys.privateKeyBase64,
                acceptedPeerIdentityPubs = listOf(vm.prefs.ecPublicKey),
                resolveLocalSignedPreKey = { p.spk.privateKeyBase64 to p.spk.publicKeyBase64 }
            )
        } else {
            DoubleRatchetEngine.initSessionAsResponder(
                peerId = slot,
                rootSharedSecret = TacticalE2eeManager.computeEcdhSharedSecret(p.keys.privateKeyBase64, vm.prefs.ecPublicKey),
                localDhPrivateKeyBase64 = p.keys.privateKeyBase64,
                localDhPublicKeyBase64 = p.pk
            )
            DoubleRatchetEngine.decrypt(slot, sent.payload)
        }
        DoubleRatchetEngine.removeSession(slot)
        return plain?.let { String(it, Charsets.UTF_8) }
    }

    /** The user writes [text] in [thread]. Returns every encrypted copy that left this phone for it. */
    protected fun MeshViewModel.write(thread: String, text: String): List<WireMeshPacket> {
        val before = getPendingDtnPacketsSnapshot().map { it.packetId }.toSet()
        sendMessageInThread(thread, text)
        idle()
        return getPendingDtnPacketsSnapshot().filter { it.type == "E2EE_DM" && it.packetId !in before }
    }

    protected fun MeshViewModel.contents(thread: String) =
        persistentChatManager.getPacketsForThread(thread).map { it.content }

    /** A message that is in a chat from an earlier run, with the badge that 2.4.9 gave it: one of ours was encrypted. */
    protected fun MeshViewModel.oldMessage(thread: String, text: String, incoming: Boolean = false) =
        persistentChatManager.savePacket(
            thread,
            MeshPacket(
                id = "old_${++seq}", sourceId = thread.removePrefix("dm_"), destId = thread.removePrefix("dm_"),
                sourceCallsign = "Alpha", type = PacketType.TEXT, content = text, hops = 0,
                rawHexBadge = if (incoming) "[old | 0x1->0x2 | Hop 1]" else "[old | 0x2->0x1 | DOUBLE RATCHET PMDR3 FS + AES-256-GCM]", isIncoming = incoming, isDelivered = true,
                timestamp = System.currentTimeMillis() - 3_600_000L
            )
        )
}
