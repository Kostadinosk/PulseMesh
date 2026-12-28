// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel

import com.kostadinosk.pulsemesh.crypto.DoubleRatchetEngine
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.model.MeshPacket
import com.kostadinosk.pulsemesh.service.PeerKeyPolicy
import com.kostadinosk.pulsemesh.service.SignedMeshPacketGuard
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import com.kostadinosk.pulsemesh.viewmodel.controllers.DmDecryptResult
import kotlinx.coroutines.flow.update

/**
 * Settles who owns which short ID and chat before a packet or a screen can ask for one. [isBeingRestored] tells
 * which chats a backup brings.
 */
internal fun MeshViewModel.bindSavedContacts(isBeingRestored: (threadId: String) -> Boolean = { false }) {
    prefs.peerIds.isChatInUse = { id ->
        isBeingRestored("dm_$id") || persistentChatManager.hasPacket("dm_$id") { it.showsChatIsWithSomeone(id) }
    }
    prefs.peerIds.bindSaved { persistentChatManager.getLastPacket("dm_$it") != null || isBeingRestored("dm_$it") }
}

/**
 * True if this entry means that the chat with [chatId] is with a certain person already, also if the key is gone.
 *
 * An own message does if it was encrypted for someone. Its badge says so in all versions since 2.2.6 at least, also
 * in a backup. Calls, files and waiting messages have other badges: they are how a first contact can start. Without
 * a badge nothing is known, and then a stranger must not get the chat.
 *
 * An incoming entry does unless it is one that this person did not write as a message: a call note or system line of
 * this app, a file (its sender names the chat, so it can be anyone), or what a guest of the web portal wrote to them.
 */
internal fun MeshPacket.showsChatIsWithSomeone(chatId: String): Boolean = when {
    !isIncoming -> "RATCHET" in rawHexBadge || "E2EE" in rawHexBadge || (rawHexBadge.isBlank() && !waitsForKey())
    rawHexBadge == "[VOICE CALL]" || rawHexBadge == "[KEY MOVED | PROVEN]" || FILE_BADGE.containsMatchIn(rawHexBadge) -> false
    else -> transport != "WEB PORTAL" || !PeerKeyPolicy.sameId(destId, chatId)
}

/** The end of the badge of a received file. The start holds the packet ID, which the sender chooses. */
private val FILE_BADGE = Regex(""" \| (FILE|VOICENOTE) [^|]*]$""")

/** How an own message is marked that waits for the user to check the contact's new key. */
internal const val PAUSED_TRANSPORT = "Paused: security key changed"

/** True for an own message that could not be encrypted yet: no key is known, or sending is paused. */
internal fun MeshPacket.waitsForKey(): Boolean =
    !isIncoming && (transport == "ECDH KEY PENDING" || transport == "Waiting for key exchange" ||
        transport == PAUSED_TRANSPORT ||
        rawHexBadge.contains("KEY EXCHANGE PENDING"))

/**
 * Up to 2.4.9 contacts were saved under four characters. If the key of such a contact does not show its full ID (a
 * browser), the first packet that proves the sender holds that key does: one it signed for this source ID, or a
 * message that decrypts with it. Returns the message in that case, because it can be decrypted only once.
 */
internal fun MeshViewModel.claimSavedContact(packet: WireMeshPacket): DmDecryptResult? {
    val key = prefs.peerIds.unclaimedKey(packet.srcNodeId) ?: return null
    if (!prefs.peerIds.canClaim(packet.srcNodeId)) return null
    if (packet.headerSig.isNotBlank() && signatureCoversSource(packet) && SignedMeshPacketGuard.verifyPacketHeader(packet, key)) {
        giveSavedContact(packet.srcNodeId, key)
        return null
    }
    val isForMe = PeerKeyPolicy.idHex(packet.dstNodeId).takeLast(4) == PeerKeyPolicy.idHex(_uiState.value.localNodeId).takeLast(4)
    if (packet.type != "E2EE_DM" || !isForMe) return null
    val shortId = "0x" + normalizeId(packet.srcNodeId)
    val hadSession = DoubleRatchetEngine.hasSession(normalizeId(packet.srcNodeId))
    val opened = securityController.decryptDmResult(shortId, key, packet.payload)
    if (opened.isDecryptionFailure) {
        if (!hadSession) securityController.resetPeerRatchetSession(shortId)
        return null
    }
    giveSavedContact(packet.srcNodeId, key)
    return opened
}

private fun MeshViewModel.giveSavedContact(srcId: String, key: String) {
    val fullId = "0x" + PeerKeyPolicy.idHex(srcId)
    // Someone else used this ID before with another key. What they wrote does not go into the contact's chat.
    prefs.getPeerPublicKey(fullId)?.takeIf { it != key }?.let { otherKey ->
        moveChatOf("dm_$fullId", "dm_" + TacticalE2eeManager.derive64BitNodeId(otherKey))
    }
    // The session that is in use is the saved one. It moves with the contact.
    securityController.resetPeerRatchetSession(fullId)
    prefs.peerIds.claim(fullId)
    prefs.peerIds.markProven(fullId, key, System.currentTimeMillis())
}

/** A message from [id] was decrypted with [key]. */
internal fun MeshViewModel.onKeyProven(id: String, key: String) {
    prefs.peerIds.markProven(id, key, System.currentTimeMillis())
    if (prefs.peerIds.unclaimedKey(id) == key) prefs.peerIds.claim(id)
}

/** Removes a chat of this phone with itself. A contact whose ID only ends like ours keeps its chat. */
internal fun MeshViewModel.deleteOwnChat(threadId: String) {
    if (PeerKeyPolicy.sameId(fullIdOf(threadId.removePrefix("dm_")), _uiState.value.localNodeId)) {
        persistentChatManager.deleteThread(threadId)
    }
}

/** Moves a chat and its unread count. */
internal fun MeshViewModel.moveChat(fromThread: String, toThread: String) {
    if (fromThread == toThread) return
    persistentChatManager.mergeThread(fromThread, toThread) { it.showsChatIsWithSomeone(fromThread.removePrefix("dm_")) }
    unreadCountsByThread.remove(fromThread)?.let { unreadCountsByThread.merge(toThread, it, Int::plus) }
}

/** Moves a chat that turned out to be with someone else. If it is open, it stays open. */
internal fun MeshViewModel.moveChatOf(fromThread: String, toThread: String) {
    moveChat(fromThread, toThread)
    _uiState.update { if (it.selectedThreadId == fromThread) it.copy(selectedThreadId = toThread) else it }
}

/**
 * The IDs to show as chats, one per contact, and which thread went into which. Chats are joined only if both are
 * under forms of one ID, or if [provenOtherIdOf] or [chosenByNameOf] says so. An equal key or name alone is
 * something anyone can send.
 */
internal fun MeshViewModel.joinChats(ids: List<String>): Pair<List<String>, Map<String, String>> {
    val moved = HashMap<String, String>()
    fun join(from: String, to: String) {
        if (from == to) return
        moveChat("dm_$from", "dm_$to")
        moved["dm_$from"] = "dm_$to"
    }
    val contacts = ids.groupBy { fullIdOf(it) }.map { (fullId, forms) ->
        // A chat is always kept under the ID that incoming messages use (see PeerIdBook).
        prefs.peerIds.uiIdOf(fullId).also { uiId -> forms.forEach { join(it, uiId) } }
    }
    val byName = chosenByNameOf(contacts)
    val shown = contacts.map { id ->
        (provenOtherIdOf(id) ?: byName[id])?.also { join(id, it) } ?: id
    }
    return shown.distinct() to moved.mapValues { (_, to) -> moved[to] ?: to }
}

/**
 * The ID that the key of [id] stands for, if the contact uses that ID now. 2.4.9 changes its ID when a name is
 * reserved and returns to the ID of its key later. Everyone can work out this ID and send that key from it, so both
 * IDs must have proved the key, and the other one more recently. What anyone wrote unencrypted counts for neither.
 */
private fun MeshViewModel.provenOtherIdOf(id: String): String? {
    val fullId = fullIdOf(id)
    val key = prefs.getPeerPublicKey(fullId) ?: return null
    val other = TacticalE2eeManager.derive64BitNodeId(key)
    if (PeerKeyPolicy.idHex(other) == PeerKeyPolicy.idHex(fullId) || prefs.getPeerPublicKey(other) != key) return null
    val now = System.currentTimeMillis()
    val provenHere = prefs.peerIds.provenAt(fullId, key) ?: return null
    // A time later than now is from a wrong clock. Whatever proves the other ID from now on is more recent.
    if (provenHere > now) prefs.peerIds.markProven(fullId, key, now)
    val provenThere = prefs.peerIds.provenAt(other, key)?.takeIf { it <= now } ?: return null
    return prefs.peerIds.uiIdOf(other).takeIf { provenThere > provenHere }
}

/**
 * A chat opened by typing a name that nobody had announced yet waits under a made-up ID, without a key. It goes to
 * the first contact that signs for the name, as long as it is not with someone.
 */
private fun MeshViewModel.chosenByNameOf(ids: List<String>): Map<String, String> {
    val waiting = ids.filter {
        prefs.getPeerPublicKey(fullIdOf(it)) == null && persistentChatManager.getLastPacket("dm_$it") != null &&
            !prefs.peerIds.isChatInUse(it)
    }
    if (waiting.isEmpty()) return emptyMap()
    val out = HashMap<String, String>()
    for (claim in prefs.getAllKnownUsernameClaims()) {
        val madeUp = PeerKeyPolicy.idHex(TacticalE2eeManager.deriveNodeIdFromCallsign(claim.username))
        val id = waiting.firstOrNull { PeerKeyPolicy.idHex(it) == madeUp } ?: continue
        if (PeerKeyPolicy.idHex(claim.nodeId) == madeUp || prefs.getPeerPublicKey(claim.nodeId) != claim.publicKeyBase64.trim()) continue
        if (TacticalE2eeManager.verifyUsernameClaimSignature(claim)) out[id] = prefs.peerIds.uiIdOf(claim.nodeId)
    }
    return out
}
