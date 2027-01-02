// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel

import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.model.KeyNotice
import com.kostadinosk.pulsemesh.model.MeshNode
import com.kostadinosk.pulsemesh.service.ConnectionDoctor
import com.kostadinosk.pulsemesh.service.PeerKeyPolicy
import com.kostadinosk.pulsemesh.service.PeerKeyPolicy.Decision
import com.kostadinosk.pulsemesh.service.SignedMeshPacketGuard
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import com.kostadinosk.pulsemesh.util.PeerIdentity
import com.kostadinosk.pulsemesh.viewmodel.controllers.DmDecryptResult
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlinx.coroutines.flow.update

/** A signature proves who holds a key only while it is fresh: an old packet must not bring an old key back. */
private const val KEY_PROOF_MAX_AGE_MS = 10 * 60_000L

private const val SESSION_RESET_INTERVAL_MS = 60_000L

/** In-memory state for deciding who a packet is really from. */
private const val MAX_CONFIRMED_COPIES = 4000

/**
 * Message packets that were confirmed, by [com.kostadinosk.pulsemesh.service.packetCopyKey]. The oldest are forgotten
 * first, and those without proof, which anyone can fill up, do not push out the others.
 */
internal class ConfirmedCopies(private val max: Int = MAX_CONFIRMED_COPIES) {
    class Copy(val opened: OpenedPayload?)

    private fun bounded() = object : LinkedHashMap<String, Copy>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Copy>?) = size > max
    }
    private val proven = bounded()
    private val plain = bounded()

    @Synchronized
    operator fun get(key: String): Copy? = proven[key] ?: plain[key]

    @Synchronized
    fun note(key: String, opened: OpenedPayload?) {
        (if (opened == null) plain else proven)[key] = Copy(opened)
    }

    @Synchronized
    fun clear() {
        proven.clear()
        plain.clear()
    }
}

internal class PeerIdentityState {
    val lastSessionResetMs = ConcurrentHashMap<String, Long>()

    /** IDs this phone used earlier in this run. Echoes of its own packets still carry them. */
    val formerOwnIds: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Group packets this phone could not take, by group, so that a later copy is taken once it can be. */
    val droppedGroupPackets = ConcurrentHashMap<String, MutableSet<String>>()
    /** Invitations that were not taken: the same ID may be tried again. */
    val refusedInvites: MutableSet<String> = ConcurrentHashMap.newKeySet()
    val confirmedCopies = ConfirmedCopies()

    /** When each contact, by full ID, last sent a position signed with its key. */
    val signedFixAtMs = ConcurrentHashMap<String, Long>()

    /** True once group copies that 2.4.9 queued have been given their list. */
    var hasListedOldCopies = false
    /** Until when nobody is told the same about a group again, by group, member and state. */
    val groupAnswersUntilMs = ConcurrentHashMap<String, Long>()

    fun clearGroups() {
        droppedGroupPackets.clear()
        refusedInvites.clear()
        confirmedCopies.clear()
        groupAnswersUntilMs.clear()
    }
}

/** The full ID behind an ID the app shows or stores. */
internal fun MeshViewModel.fullIdOf(id: String): String = prefs.peerIds.resolve(id)

/** A short ID under which nobody is known yet can be any contact with that ending. */
internal fun MeshViewModel.isSameContact(a: String, b: String): Boolean {
    val x = PeerKeyPolicy.idHex(fullIdOf(a))
    val y = PeerKeyPolicy.idHex(fullIdOf(b))
    if (x == y) return true
    return PeerKeyPolicy.sameId(x, y) && prefs.peerIds.isFree(if (x.length <= 4) x else y)
}

/** The peer list has one row per short ID. Null if the row there is about someone else. */
internal fun MeshViewModel.rowOf(id: String): MeshNode? =
    peersBackingMap[normalizeId(id)]?.takeIf { isSameContact(it.id, id) }

/** The key to use for a contact the app has chosen (chat, call, people list). */
internal fun MeshViewModel.contactKeyOf(id: String): String? {
    val full = fullIdOf(id)
    return prefs.getPeerPublicKey(full)
        ?: rowOf(full)?.publicKeyBase64?.takeIf { it.isNotBlank() }
        ?: prefs.findUsernameClaimByNodeId(full)?.publicKeyBase64?.takeIf { it.isNotBlank() }
}

/** The contact's key changed, or a different one waits for the user's decision. */
internal fun MeshViewModel.hasKeyWarning(id: String): Boolean = prefs.keyNotice(fullIdOf(id)) != KeyNotice.NONE

/** The signature covers `srcEphemeralId` when it is set, and then says nothing about the source ID itself. */
internal fun signatureCoversSource(packet: WireMeshPacket): Boolean =
    packet.srcEphemeralId.isBlank() || packet.srcEphemeralId.trim() == packet.srcNodeId.trim()

private fun isValidKey(key: String) = TacticalE2eeManager.isValidEcPublicKeyBase64(key)

/** True if the packet is signed with the attached key, for this source ID, and recently. */
private fun provesAttachedKey(packet: WireMeshPacket): Boolean =
    packet.headerSig.isNotBlank() && isValidKey(packet.senderPubKey) && signatureCoversSource(packet) &&
        abs(System.currentTimeMillis() - packet.timestamp) <= KEY_PROOF_MAX_AGE_MS &&
        SignedMeshPacketGuard.verifyPacketHeader(packet, packet.senderPubKey)

/** True if the packet is signed with the key known for its source ID, or with a key that matches that ID. */
internal fun MeshViewModel.isSignedByItsSource(packet: WireMeshPacket): Boolean {
    if (packet.headerSig.isBlank()) return false
    val known = prefs.getPeerPublicKey(packet.srcNodeId)
        ?: packet.senderPubKey.takeIf { PeerKeyPolicy.certifies(packet.srcNodeId, it) }
        ?: return false
    return SignedMeshPacketGuard.verifyPacketHeader(packet, known)
}

internal fun MeshViewModel.endRetirement(id: String) {
    retiredNodes.clear(id)
    autoHotspotNegotiator.endRetirement(id)
    offGridBleEngine.endRetirement(id)
}

/** Who signed an SOS or its clear. [owner] names the alarm and the pin. */
internal data class SosSigner(val owner: String, val key: String, val confirmed: Boolean)

/**
 * Null if nobody's valid signature is on it. A signature with a key other than the contact's still raises the
 * alarm, but under the signer's own name so that it can touch nothing that belongs to the contact.
 */
internal fun MeshViewModel.identifySosSigner(packet: WireMeshPacket, who: PeerIdentity): SosSigner? {
    val attached = packet.senderPubKey.trim()
    val known = prefs.getPeerPublicKey(who.id)
    val signer = listOfNotNull(known, attached.takeIf { it != known && isValidKey(it) })
        .firstOrNull { SignedMeshPacketGuard.verifyPacketHeader(packet, it) } ?: return null
    // A short ID that belongs to a known contact was given to a stranger's place by identify().
    val isStrangerUnderShortId = PeerKeyPolicy.isShort(packet.srcNodeId) && !PeerKeyPolicy.isShort(who.id)
    val certified = PeerKeyPolicy.certifies(who.id, signer)
    val belongs = !isStrangerUnderShortId && when {
        signer == known -> true
        !certified && !signatureCoversSource(packet) -> false
        // An SOS brings a first key, or the one that matches the ID. It never changes a contact's key.
        known == null || certified -> prefs.offerPeerPublicKey(who.id, signer) == Decision.ACCEPT
        else -> false
    }
    val owner = PeerKeyPolicy.idHex(who.id)
    // While an SOS is active, only its signer (or the key that matches the ID) can replace or clear it.
    val activeSigner = sosAlarms.signerOf(owner)
    if (belongs && (activeSigner == null || activeSigner == signer || certified)) return SosSigner(owner, signer, true)
    return SosSigner("U" + PeerKeyPolicy.idHex(TacticalE2eeManager.derive64BitNodeId(signer)), signer, false)
}

/** Checks a signed call signal or position. False if it must be dropped. */
internal fun MeshViewModel.acceptsSignature(packet: WireMeshPacket, who: PeerIdentity): Boolean {
    val known = prefs.getPeerPublicKey(who.id)
    if (known != null && SignedMeshPacketGuard.verifyPacketHeader(packet, known)) {
        noteSignature(packet, who, known)
        return true
    }
    val attached = packet.senderPubKey.trim()
    if (!isValidKey(attached) || !SignedMeshPacketGuard.verifyPacketHeader(packet, attached)) return false
    if (!signatureCoversSource(packet) && !PeerKeyPolicy.certifies(who.id, attached)) return false
    val isAccepted = isKeyInUse(prefs.offerPeerPublicKey(who.id, attached, proven = provesAttachedKey(packet)))
    if (isAccepted) noteSignature(packet, who, attached)
    return isAccepted
}

/**
 * An old packet sent again says only where the contact was at that time, so the signed time counts. A time later
 * than now says nothing: the packet can be sent again until then.
 */
private fun MeshViewModel.noteSignature(packet: WireMeshPacket, who: PeerIdentity, key: String) {
    if (!signatureCoversSource(packet) || !PeerKeyPolicy.sameId(packet.srcNodeId, who.id)) return
    if (packet.timestamp <= System.currentTimeMillis()) prefs.peerIds.markProven(who.id, key, packet.timestamp)
}

internal fun isKeyInUse(decision: Decision): Boolean =
    decision == Decision.KEEP || decision == Decision.ACCEPT || decision == Decision.ACCEPT_CHANGED

/** Offers the key a packet carries. Null if it carries none. */
internal fun MeshViewModel.offerAttachedKey(packet: WireMeshPacket, who: PeerIdentity): Decision? {
    val key = packet.senderPubKey.trim()
    if (!isValidKey(key)) return null
    if (prefs.getPeerPublicKey(who.id) == key) return prefs.offerPeerPublicKey(who.id, key)
    return prefs.offerPeerPublicKey(who.id, key, proven = provesAttachedKey(packet))
}

/** True for a call signal from someone who only shares the last four characters with the other side of the call. */
internal fun MeshViewModel.isLookAlikeOfCallPeer(packet: WireMeshPacket, who: PeerIdentity): Boolean {
    if (!SignedMeshPacketGuard.requiresCallSignature(packet.type) || packet.type == "CALL_RING") return false
    val ui = _uiState.value
    val other = ui.activePrivateCallNode?.id ?: ui.incomingPrivateCall?.id ?: ui.remoteCallerId
    if (other.isBlank() || normalizeId(other) != normalizeId(who.id)) return false
    val full = fullIdOf(other)
    return !PeerKeyPolicy.isShort(full) && !PeerKeyPolicy.isShort(who.id) && full != who.id
}

/** Ends the chat session so the next message starts a new one, at most once a minute per contact. */
internal fun MeshViewModel.resetSessionOnRequest(peerNodeId: String): Boolean {
    val now = System.currentTimeMillis()
    val key = PeerKeyPolicy.idHex(peerNodeId)
    val last = peerIdentity.lastSessionResetMs[key]
    if (last != null && now - last in 0 until SESSION_RESET_INTERVAL_MS) return false
    peerIdentity.lastSessionResetMs[key] = now
    securityController.resetPeerRatchetSession(peerNodeId)
    return true
}

/**
 * Decrypts a direct message with the contact's key only. If it was made with the different key it carries, that
 * proves its sender holds that key, and [PeerKeyPolicy] decides. Null while no key is known.
 */
internal fun MeshViewModel.decryptFromContact(c: IncomingPacketContext, payload: String): DmDecryptResult? {
    if (c.openedDm != null && payload == c.packet.payload) return c.openedDm
    val offered = c.packet.senderPubKey.trim()
    val known = contactKeyOf(c.identityId) ?: return null
    val result = securityController.decryptDmResult(c.identityId, known, payload)
    if (!result.isDecryptionFailure) onKeyProven(c.identityId, known)
    if (!result.isDecryptionFailure || offered == known || !isValidKey(offered)) return result
    if (PeerKeyPolicy.certifies(c.identityId, known) || prefs.isPeerExplicitlyVerified(c.identityId)) return result
    if (!securityController.decryptsWithKey(offered, payload)) return result
    val decision = prefs.offerPeerPublicKey(c.identityId, offered, proven = true)
    if (!isKeyInUse(decision)) return result
    val opened = securityController.decryptDmResult(c.identityId, offered, payload)
    onPeerKeyDecided(c.identityId, decision)
    return opened
}

/** Offers a key that came from the network and updates what depends on it. Returns the key in use afterwards. */
internal fun MeshViewModel.processIncomingPeerPublicKeyImpl(peerNodeId: String, incomingPubKey: String): String? {
    val clean = incomingPubKey.trim()
    if (!isValidKey(clean)) return null
    val normPeer = normalizeId(peerNodeId)
    if (normPeer.isBlank() || normPeer == normalizeId(_uiState.value.localNodeId)) return null
    return onPeerKeyDecided(peerNodeId, prefs.offerPeerPublicKey(peerNodeId, clean))
}

/** Updates rows and waiting messages after [decision]. Returns the key in use. */
internal fun MeshViewModel.onPeerKeyDecided(peerNodeId: String, decision: Decision): String? {
    val effectiveKey = prefs.getPeerPublicKey(peerNodeId)
    if (effectiveKey == null) {
        // The key waits for the user, and the chat shows that.
        if (decision == Decision.HOLD_PENDING) refreshConversationsList()
        return null
    }
    if (decision == Decision.REJECT) return effectiveKey
    showPeerKey(peerNodeId, effectiveKey)
    refreshConversationsList()
    if (decision == Decision.HOLD_PENDING) return effectiveKey
    flushPendingKeyExchangeDmsForPeer(peerNodeId)
    val hsStatus = autoHotspotNegotiator.status.value
    if (hsStatus.isHotspotHost && hsStatus.ssid.isNotBlank() && hsStatus.passphrase.isNotBlank()) {
        shareHotspotCredentialsWithPairedPeers(
            ssid = hsStatus.ssid,
            passphrase = hsStatus.passphrase,
            hostIp = hsStatus.hostIp,
            targetPeerId = peerNodeId
        )
    }
    return effectiveKey
}

/** Shows the contact's key and warning in the people list. */
internal fun MeshViewModel.showPeerKey(peerNodeId: String, key: String) {
    val normPeer = normalizeId(peerNodeId)
    val safetyFp = TacticalE2eeManager.computePairwiseSafetyFingerprint(prefs.ecPublicKey, key)
    val warning = hasKeyWarning(peerNodeId)
    fun MeshNode.withKey() = copy(publicKeyBase64 = key, safetyFingerprint = safetyFp, isKeyChangedWarning = warning)
    rowOf(peerNodeId)?.let { peersBackingMap[normPeer] = it.withKey() }
    _uiState.update { current ->
        current.copy(
            nodes = current.nodes.map { node ->
                if (!node.isSelf && isSameContact(node.id, peerNodeId)) node.withKey() else node
            }
        )
    }
}

internal fun MeshViewModel.logKeyRefused(packet: WireMeshPacket) = ConnectionDoctor.logEvent(
    ConnectionDoctor.Transport.DM,
    "KEY_ID_MISMATCH",
    "Dropped ${packet.type} from ${ConnectionDoctor.redactId(packet.srcNodeId)}: its key does not match the ID"
)

/**
 * True if a browser on the web portal may use [nodeId]. Browsers pick their own ID, so one may never use, or
 * end like, the ID of this phone or of anyone known by radio. A browser that comes back brings the same [key].
 */
internal fun MeshViewModel.mayBrowserUse(nodeId: String, key: String): Boolean {
    val norm = normalizeId(nodeId)
    if (norm.isBlank() || norm == normalizeId(_uiState.value.localNodeId)) return false
    if (prefs.peerIds.unclaimedKey(nodeId).let { it != null && it != key.trim() }) return false
    val holder = fullIdOf("0x$norm")
    if (!PeerKeyPolicy.isShort(holder) && holder != "0x" + PeerKeyPolicy.idHex(nodeId)) return false
    val row = peersBackingMap[norm]
    if (row != null) return "WEB PORTAL" in row.transports
    val known = prefs.getPeerPublicKey(nodeId)
    // A contact cannot be taken over by showing its public key: only a guest of this portal comes back.
    if (!pulseMeshWebServer.isGuestId(nodeId)) {
        return known == null && persistentChatManager.getAllThreadIds().none {
            it.startsWith("dm_") && PeerKeyPolicy.idHex(it.removePrefix("dm_")) == PeerKeyPolicy.idHex(nodeId)
        }
    }
    // The guest's token says who it is, so a message without a key is the guest's too.
    return key.isBlank() || known == null || known == key.trim()
}

/** How long after a signed position an unsigned one is not believed. */
private const val SIGNED_FIX_HOLDS_MS = 10 * 60_000L

/**
 * False if the position of an unsigned packet of [id] is not to be believed: its sender signs, and did so lately.
 * A sender that never signs (the internet presence, a gateway's copy, the web page) keeps moving.
 */
internal fun MeshViewModel.mayMoveUnsigned(id: String): Boolean {
    val at = peerIdentity.signedFixAtMs[PeerKeyPolicy.idHex(fullIdOf(id))] ?: return true
    return System.currentTimeMillis() - at >= SIGNED_FIX_HOLDS_MS
}

/** True if [packet] may move its sender. A signed position of a known key is noted. */
internal fun MeshViewModel.takesPositionOf(packet: WireMeshPacket, id: String): Boolean {
    if (packet.lat == null || packet.lng == null) return true
    val key = contactKeyOf(id)
    if (key != null && packet.headerSig.isNotBlank() && SignedMeshPacketGuard.verifyPacketHeader(packet, key)) {
        peerIdentity.signedFixAtMs[PeerKeyPolicy.idHex(fullIdOf(id))] = System.currentTimeMillis()
        return true
    }
    return mayMoveUnsigned(id)
}
