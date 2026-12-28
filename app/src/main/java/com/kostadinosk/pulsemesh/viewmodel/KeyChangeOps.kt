// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel

import com.kostadinosk.pulsemesh.crypto.SafetyNumberUtil
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.model.KeyNotice
import com.kostadinosk.pulsemesh.model.MeshPacket
import com.kostadinosk.pulsemesh.service.PeerKeyPolicy
import com.kostadinosk.pulsemesh.util.AppStrings
import kotlinx.coroutines.flow.update

/**
 * What the safety number screen shows. [key] is the contact's key on the screen, the one that "verified" will mean.
 * No [digits] while no key is known. [isNewKey]: they are for a key that changed and that nobody checked yet.
 */
data class SafetyView(
    val peerId: String, val key: String?, val digits: String?, val isVerified: Boolean, val isNewKey: Boolean = false
)

/** A scanned code added [fullId]. Is the old chat [oldThread], which has no key, with that person? */
data class OldChatQuestion(val oldThread: String, val fullId: String, val name: String)

/** The 60 digits from both full IDs and both public keys, so that both phones and the web app show the same. */
internal fun safetyDigits(localId: String, localKey: String, peerId: String, peerKey: String): String? {
    if (!TacticalE2eeManager.isValidEcPublicKeyBase64(peerKey) || !TacticalE2eeManager.isValidEcPublicKeyBase64(localKey)) return null
    var peer = PeerKeyPolicy.idHex(peerId)
    if (PeerKeyPolicy.isShort(peer)) {
        // A phone saved under four characters computes with the ID of its key. A web app up to 2.4.9 has only the four.
        val ofKey = PeerKeyPolicy.idHex(TacticalE2eeManager.derive64BitNodeId(peerKey))
        if (ofKey.endsWith(peer)) peer = ofKey
    }
    return SafetyNumberUtil.compute60DigitSafetyNumber("0x" + PeerKeyPolicy.idHex(localId), localKey, "0x$peer", peerKey)
}

internal fun pausedText(lang: String, names: String): String = AppStrings.tr(
    lang,
    "Not sent to $names: their security key changed. Check it in the chat first.",
    "Δεν στάλθηκε σε: $names. Το κλειδί ασφαλείας άλλαξε. Ελέγξτε το πρώτα στη συνομιλία."
)

internal fun unknownContactText(lang: String): String = AppStrings.tr(
    lang,
    "Nothing can be sent in this chat: it came from a backup and it is not known whose it is. " +
        "Add your contact again to write to them.",
    "Δεν μπορεί να σταλεί τίποτα σε αυτή τη συνομιλία: προέρχεται από αντίγραφο ασφαλείας και δεν είναι γνωστό " +
        "με ποιον είναι. Προσθέστε ξανά την επαφή σας για να της γράψετε."
)

/** A key that waits for the user comes first: it is the one there is something to decide about. */
private fun MeshViewModel.shownKeyOf(fullId: String): String? =
    (prefs.getPendingChangedPeerPublicKey(fullId) ?: contactKeyOf(fullId))
        ?.takeIf { TacticalE2eeManager.isValidEcPublicKeyBase64(it) && !prefs.peerIds.isUnknownContact(fullId) }

internal fun MeshViewModel.safetyNumberOf(uiId: String): SafetyView {
    val full = fullIdOf(uiId)
    val key = shownKeyOf(full)
    return SafetyView(
        peerId = "0x" + PeerKeyPolicy.idHex(full),
        key = key,
        digits = key?.let { safetyDigits(_uiState.value.localNodeId, prefs.ecPublicKey, full, it) },
        isVerified = prefs.isContactVerified(uiId),
        isNewKey = prefs.keyNotice(full) != KeyNotice.NONE
    )
}

/** The user checked [seenKey] of this contact. False, and nothing changes, if that is not the key any more. */
internal fun MeshViewModel.acceptChangedPeerKey(uiId: String, seenKey: String): Boolean {
    val full = fullIdOf(uiId)
    if (seenKey.isBlank() || shownKeyOf(full) != seenKey) return false
    if (!prefs.acceptChangedPeerPublicKey(full, seenKey)) return false
    securityController.resetPeerRatchetSession(full)
    showPeerKey(full, seenKey)
    refreshConversationsList()
    flushPendingKeyExchangeDmsForPeer(full)
    announcePublicKey(force = true)
    triggerHaptic(45)
    return true
}

internal fun MeshViewModel.isSendingPaused(id: String): Boolean = prefs.keyNotice(fullIdOf(id)) == KeyNotice.PAUSED

/** True for a message written before the contact's key changed: it does not go to the new key by itself. */
internal fun MeshViewModel.isOlderThanKeyChange(peerId: String, packet: MeshPacket): Boolean =
    packet.timestamp <= prefs.peerKeyChangedAt(fullIdOf(peerId))

/** After a scanned code: what waited for the check goes out, and an old chat without a key is asked about. */
internal fun MeshViewModel.onScannedKey(peerId: String, key: String) {
    if (!TacticalE2eeManager.isValidEcPublicKeyBase64(key)) return
    val full = fullIdOf(peerId)
    if (prefs.getPeerPublicKey(full) != key.trim()) return
    showPeerKey(full, key.trim())
    refreshConversationsList()
    flushPendingKeyExchangeDmsForPeer(full)
    askAboutOldChat(full)
}

/**
 * Four characters are cheap to copy, so a code never takes the chat under them by itself: only the user knows
 * whether it is this person's.
 */
private fun MeshViewModel.askAboutOldChat(fullId: String) {
    val hex = PeerKeyPolicy.idHex(fullId)
    if (hex.length <= 4) return
    val short = "0x" + hex.takeLast(4)
    val thread = "dm_$short"
    if (PeerKeyPolicy.idHex(prefs.peerIds.resolve(short)) != hex.takeLast(4) || prefs.getPeerPublicKey(short) != null) return
    if (!persistentChatManager.hasPacket(thread) { it.showsChatIsWithSomeone(short) }) return
    val name = persistentChatManager.getLastPeerCallsign(thread) ?: short
    _uiState.update { it.copy(oldChatQuestion = OldChatQuestion(thread, "0x$hex", name)) }
}

internal fun MeshViewModel.answerOldChatQuestion(join: Boolean) {
    val question = _uiState.value.oldChatQuestion ?: return
    _uiState.update { it.copy(oldChatQuestion = null) }
    if (!join) return
    val newThread = "dm_" + question.fullId
    prefs.dropHeldKey(question.oldThread.removePrefix("dm_"))
    moveChatOf(question.oldThread, newThread)
    // The short ID is free now, so it goes to this contact and the chat is shown under it.
    prefs.peerIds.settle(question.fullId)
    refreshConversationsList()
    flushPendingKeyExchangeDmsForPeer(question.fullId)
}
