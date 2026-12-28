// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel

import com.kostadinosk.pulsemesh.util.AppStrings
import com.kostadinosk.pulsemesh.model.MeshPacket
import com.kostadinosk.pulsemesh.model.PacketType
import com.kostadinosk.pulsemesh.service.ConnectionDoctor
import com.kostadinosk.pulsemesh.service.NodeReplacementProof
import com.kostadinosk.pulsemesh.service.PeerKeyPolicy
import com.kostadinosk.pulsemesh.service.SignedMeshPacketGuard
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
 * Tells the others that this phone has a new ID. The payload is what 2.4.9 reads. The proof by the old key goes in
 * a field that 2.4.9 reads only for group invites and that every transport keeps. The new key signs the packet
 * itself, so each [copy] with its own packet ID is signed for itself.
 */
internal fun MeshViewModel.nodeReplacedPacket(previousNodeId: String, newNodeId: String, newCallsign: String, copy: Int = 1) =
    SignedMeshPacketGuard.signPacketHeader(WireMeshPacket(
        packetId = "nrep_${normalizeId(previousNodeId)}_${normalizeId(newNodeId)}_${System.currentTimeMillis() and 0xFFFF}" +
            (if (copy > 1) "_$copy" else ""),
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
    ), prefs.ecPrivateKey)

/** Proof for the packet that announces [newNodeId], or empty if this phone cannot sign for [previousNodeId]. */
private fun MeshViewModel.signNodeReplacement(previousNodeId: String, newNodeId: String): String {
    val old = announcedIdentity
    if (PeerKeyPolicy.idHex(old.nodeId) != PeerKeyPolicy.idHex(previousNodeId) || old.privateKey.isBlank()) return ""
    return runCatching {
        NodeReplacementProof.create(previousNodeId, newNodeId, old.publicKey, old.privateKey, System.currentTimeMillis()).toJson()
    }.getOrDefault("")
}

/**
 * NODE_REPLACED: the sender says it had another ID before. The old ID's key must have signed that, and the new ID's
 * key too: otherwise anyone could push a chat into someone else's. Without both, or if a contact with a life of its
 * own is already there, the sender is just a contact and nothing else changes.
 */
internal fun MeshViewModel.moveContactToNewId(c: IncomingPacketContext) {
    val oldId = "0x" + PeerKeyPolicy.idHex(c.packet.payload)
    val newId = c.identityId
    val newKey = c.packet.senderPubKey.trim()
    val proof = NodeReplacementProof.fromJson(c.packet.encryptedKeysJson)
    if (proof == null || !isSignedByNewId(c.packet, newId, newKey) || !isReplacementProven(proof, oldId, newId, newKey)) {
        ConnectionDoctor.record("MESH", "NODE_REPLACED_UNPROVEN", "Kept ${ConnectionDoctor.redactId(oldId)}: not signed by both IDs")
        return
    }
    // Anyone can send from four characters, so a group entry under them does not say that it was this contact.
    if (!PeerKeyPolicy.isShort(oldId)) replaceGroupMember(oldId, newId)
    if (hasOwnHistory(newId)) {
        ConnectionDoctor.record("MESH", "NODE_REPLACED_NOT_EMPTY", "Kept ${ConnectionDoctor.redactId(oldId)}: the new ID is a contact already")
        return
    }
    prefs.markReplacementUsed(oldId, proof.timestamp)
    // The old key itself said where the contact went: no warning about that.
    prefs.clearPeerKeyChangeNotice(oldId)
    prefs.clearPeerKeyChangeNotice(newId)

    // A name change keeps the key, and such a phone returns to its old ID later: that ID keeps its mark.
    val isSameKey = newKey == proof.oldPublicKey
    val wasVerified = prefs.isPeerExplicitlyVerified(oldId)
    prefs.getPeerLinkSecret(oldId)?.let { prefs.savePeerLinkSecret(newId, it) }
    prefs.markPeerExplicitlyVerified(newId, wasVerified)
    if (wasVerified && !isSameKey) prefs.markPeerExplicitlyVerified(oldId, false)

    val oldThread = "dm_" + prefs.peerIds.uiIdOf(oldId)
    val newThread = "dm_" + c.canonicalSrcId
    if (oldThread in persistentChatManager.getAllThreadIds()) {
        moveChat(oldThread, newThread)
        val now = System.currentTimeMillis()
        val name = c.effectiveCallsign
        val note = if (isSameKey) {
            AppStrings.tr(
                prefs.appLanguage,
                "$name has a new ID. The old one confirmed it, so this chat goes on here.",
                "Ο/Η $name έχει νέο αναγνωριστικό. Το παλιό το επιβεβαίωσε, οπότε η συνομιλία συνεχίζεται εδώ."
            )
        } else {
            AppStrings.tr(
                prefs.appLanguage,
                "$name has a new security key. The old key confirmed it, so this chat goes on here.",
                "Ο/Η $name έχει νέο κλειδί ασφαλείας. Το παλιό κλειδί το επιβεβαίωσε, οπότε η συνομιλία συνεχίζεται εδώ."
            )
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

/** The new key signed this packet for the new ID, matches that ID and is the one in use for it. */
private fun MeshViewModel.isSignedByNewId(packet: WireMeshPacket, newId: String, newKey: String): Boolean =
    PeerKeyPolicy.certifies(newId, newKey) && prefs.getPeerPublicKey(newId) == newKey &&
        packet.headerSig.isNotBlank() && signatureCoversSource(packet) &&
        SignedMeshPacketGuard.verifyPacketHeader(packet, newKey)

/** True if the user already has a chat with [id], verified it or paired with it. */
private fun MeshViewModel.hasOwnHistory(id: String): Boolean =
    prefs.isPeerExplicitlyVerified(id) || prefs.getPeerLinkSecret(id) != null ||
        persistentChatManager.getLastPacket("dm_" + prefs.peerIds.uiIdOf(id)) != null

private fun MeshViewModel.isReplacementProven(
    proof: NodeReplacementProof,
    oldId: String,
    newId: String,
    newKey: String
): Boolean {
    if (PeerKeyPolicy.isShort(newId) || oldId == newId) return false
    if (PeerKeyPolicy.isOwnPacket(oldId, _uiState.value.localNodeId, "NODE_REPLACED")) return false
    val isOwnersKey = if (PeerKeyPolicy.isShort(oldId)) {
        // A web app up to 2.4.9. It is followed only if it keeps the key that this phone has for it.
        newKey == proof.oldPublicKey && prefs.peerIds.keyOfShortOnly(oldId, newId) == proof.oldPublicKey
    } else {
        val known = prefs.getPeerPublicKey(oldId)
        if (known != null) known == proof.oldPublicKey else PeerKeyPolicy.certifies(oldId, proof.oldPublicKey)
    }
    return isOwnersKey &&
        proof.timestamp > prefs.lastReplacementAt(oldId) &&
        proof.timestamp <= System.currentTimeMillis() + MAX_CLOCK_AHEAD_MS &&
        proof.isValid(oldId, newId)
}
