// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel

import com.kostadinosk.pulsemesh.model.MeshPacket
import com.kostadinosk.pulsemesh.model.PacketType
import com.kostadinosk.pulsemesh.service.ConnectionDoctor
import com.kostadinosk.pulsemesh.service.NodeReplacementProof
import com.kostadinosk.pulsemesh.service.PeerKeyPolicy
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import com.kostadinosk.pulsemesh.util.DevicePreferences

private const val MAX_CLOCK_AHEAD_MS = 24 * 60 * 60_000L

/**
 * The ID and keys other phones know this phone by. The saved keys are already the new ones when a change is
 * announced, so the old private key is kept here, in memory only, until the announcement is signed.
 */
internal class AnnouncedIdentity(val nodeId: String, val publicKey: String, val privateKey: String) {
    companion object {
        fun of(prefs: DevicePreferences) = AnnouncedIdentity(prefs.nodeId, prefs.ecPublicKey, prefs.ecPrivateKey)
    }
}

/**
 * Tells the others that this phone has a new ID. The payload is what 2.4.9 reads. The proof goes in a field that
 * 2.4.9 reads only for group invites and that every transport keeps.
 */
internal fun MeshViewModel.nodeReplacedPacket(previousNodeId: String, newNodeId: String, newCallsign: String) =
    WireMeshPacket(
        packetId = "nrep_${normalizeId(previousNodeId)}_${normalizeId(newNodeId)}_${System.currentTimeMillis() and 0xFFFF}",
        srcNodeId = newNodeId,
        srcCallsign = newCallsign,
        dstNodeId = "ALL",
        type = "NODE_REPLACED",
        payload = previousNodeId,
        ttl = 5,
        hops = 0,
        senderPubKey = prefs.ecPublicKey,
        srcUsername = _uiState.value.claimedUsername,
        encryptedKeysJson = signNodeReplacement(previousNodeId, newNodeId)
    )

/** Proof for the packet that announces [newNodeId], or empty if this phone cannot sign for [previousNodeId]. */
private fun MeshViewModel.signNodeReplacement(previousNodeId: String, newNodeId: String): String {
    val old = announcedIdentity
    if (PeerKeyPolicy.idHex(old.nodeId) != PeerKeyPolicy.idHex(previousNodeId) || old.privateKey.isBlank()) return ""
    return runCatching {
        NodeReplacementProof.create(previousNodeId, newNodeId, old.publicKey, old.privateKey, System.currentTimeMillis()).toJson()
    }.getOrDefault("")
}

/**
 * NODE_REPLACED: the sender says it had another ID before. Without a proof signed with the old ID's key the
 * sender is a new contact and nothing else changes. With one, the chat and the "verified" mark follow.
 */
internal fun MeshViewModel.moveContactToNewId(c: IncomingPacketContext) {
    val oldId = "0x" + PeerKeyPolicy.idHex(c.packet.payload)
    val newId = c.identityId
    val proof = NodeReplacementProof.fromJson(c.packet.encryptedKeysJson)
    if (proof == null || !isReplacementProven(proof, oldId, newId, c.packet.senderPubKey.trim())) {
        ConnectionDoctor.record("MESH", "NODE_REPLACED_UNPROVEN", "Kept ${ConnectionDoctor.redactId(oldId)}: no proof from its owner")
        return
    }
    prefs.markReplacementUsed(oldId, proof.timestamp)

    // A name change keeps the key, and such a phone returns to its old ID later: that ID keeps its mark.
    val isSameKey = c.packet.senderPubKey.trim() == proof.oldPublicKey
    val wasVerified = prefs.isPeerExplicitlyVerified(oldId)
    if (prefs.getPeerPublicKey(newId) == c.packet.senderPubKey.trim()) {
        prefs.getPeerLinkSecret(oldId)?.let { prefs.savePeerLinkSecret(newId, it) }
        if (wasVerified) prefs.markPeerExplicitlyVerified(newId, true)
        if (wasVerified && !isSameKey) prefs.markPeerExplicitlyVerified(oldId, false)
    }

    val oldThread = "dm_" + prefs.peerIds.uiIdOf(oldId)
    val newThread = "dm_" + c.canonicalSrcId
    if (oldThread in persistentChatManager.getAllThreadIds()) {
        persistentChatManager.mergeThread(oldThread, newThread)
        unreadCountsByThread.remove(oldThread)?.let { moved ->
            unreadCountsByThread.merge(newThread, moved) { a, b -> a + b }
        }
        val now = System.currentTimeMillis()
        val note = if (isSameKey) {
            "${c.effectiveCallsign} has a new ID. The old one confirmed it, so this chat goes on here."
        } else {
            "${c.effectiveCallsign} has a new security key. The old key confirmed it, so this chat goes on here."
        }
        persistentChatManager.savePacket(
            newThread,
            MeshPacket(
                id = "note_${c.packet.packetId}",
                sourceId = c.canonicalSrcId,
                destId = _uiState.value.localNodeId,
                sourceCallsign = c.effectiveCallsign,
                type = PacketType.TEXT,
                content = note,
                hops = 0,
                transport = "SYSTEM",
                rawHexBadge = "[KEY MOVED | PROVEN]",
                isIncoming = true,
                isDelivered = true,
                timestamp = now
            )
        )
    }
    evictReplacedPeerNode(oldId, newId)
}

private fun MeshViewModel.isReplacementProven(
    proof: NodeReplacementProof,
    oldId: String,
    newId: String,
    newKey: String
): Boolean {
    if (PeerKeyPolicy.isShort(oldId) || PeerKeyPolicy.isShort(newId) || oldId == newId) return false
    if (PeerKeyPolicy.isOwnPacket(oldId, _uiState.value.localNodeId, "NODE_REPLACED")) return false
    // The proof names the new ID, so that ID must belong to the key in this packet.
    if (newKey != proof.oldPublicKey && !PeerKeyPolicy.certifies(newId, newKey)) return false
    val known = prefs.getPeerPublicKey(oldId)
    val isOwnersKey = if (known != null) known == proof.oldPublicKey else PeerKeyPolicy.certifies(oldId, proof.oldPublicKey)
    return isOwnersKey &&
        proof.timestamp > prefs.lastReplacementAt(oldId) &&
        proof.timestamp <= System.currentTimeMillis() + MAX_CLOCK_AHEAD_MS &&
        proof.isValid(oldId, newId)
}
