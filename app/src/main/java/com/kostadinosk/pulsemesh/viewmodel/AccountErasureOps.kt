// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel

import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.data.db.MessageEntity
import com.kostadinosk.pulsemesh.service.PeerKeyPolicy
import com.kostadinosk.pulsemesh.util.AppStrings

/** True if a sender's name holds exactly this @username, not a longer one. */
internal fun namesAccount(callsign: String, username: String): Boolean = username.isNotBlank() &&
    Regex("(?<![\\p{L}\\p{N}_-])@" + Regex.escape(username) + "(?![\\p{L}\\p{N}_-])", RegexOption.IGNORE_CASE).containsMatchIn(callsign)

/**
 * Accounts that an older version used on this phone are not in the list of local accounts. A saved claim alone is no
 * proof, because others send claims too, also with a vault. It is one if it is signed with a key that was this phone's:
 * the current one, or one whose ID this phone wrote messages under. Nobody else can sign with that key.
 */
internal fun MeshViewModel.findEarlierAccounts() {
    if (prefs.isLocalAccountsFilled) return
    val ownIds = persistentChatManager.ownSourceIds().map { PeerKeyPolicy.idHex(it) }.filter { it.length == 16 }.toSet() + prefs.currentIds()
    for (claim in prefs.getAllKnownUsernameClaims()) {
        if (!TacticalE2eeManager.isValidEcPublicKeyBase64(claim.publicKeyBase64)) continue
        val keyId = PeerKeyPolicy.idHex(TacticalE2eeManager.derive64BitNodeId(claim.publicKeyBase64))
        if (keyId !in ownIds || !TacticalE2eeManager.verifyUsernameClaimSignature(claim)) continue
        // Sign-up uses the ID made from the name until the next start.
        prefs.addLocalAccount(claim.username, listOf(keyId, claim.nodeId, TacticalE2eeManager.deriveNodeIdFromCallsign(claim.username)))
    }
    prefs.isLocalAccountsFilled = true
}

/**
 * What [deleteMessagesOfAccount] did. [unassigned]: messages that are still here although they can be the account's.
 * [isOtherUserKnown]: someone else used this phone too, so not everything here was the account's.
 */
internal class AccountErasure(val removed: Int, val unassigned: Int, val isOtherUserKnown: Boolean, val isContact: (id: String) -> Boolean) {

    fun result(lang: String, username: String): Pair<Boolean, String> {
        val kept = if (!isOtherUserKnown) "" else " " + AppStrings.tr(
            lang,
            "Some messages were kept because another account used this phone.",
            "Ορισμένα μηνύματα διατηρήθηκαν, επειδή και άλλος λογαριασμός χρησιμοποίησε αυτό το τηλέφωνο."
        )
        if (removed == 0 && unassigned > 0) {
            return false to AppStrings.tr(
                lang,
                "The login data of @$username was deleted, but none of its messages could be told apart from others.",
                "Τα στοιχεία σύνδεσης του @$username διαγράφηκαν, αλλά κανένα μήνυμά του δεν ξεχώρισε από τα υπόλοιπα."
            ) + kept
        }
        return true to AppStrings.tr(
            lang,
            "Deleted all local account data for @$username ($removed message(s) removed).",
            "Διαγράφηκαν όλα τα τοπικά δεδομένα του λογαριασμού @$username (μηνύματα που αφαιρέθηκαν: $removed)."
        ) + kept
    }
}

/**
 * Deletes what an account wrote or received. [ids]: IDs that are known to be its own, besides the ones it used here.
 * [isOwn]: it is logged in now.
 *
 * If nobody else used this phone, all direct and group chats go, and everything this phone wrote. Otherwise the ID that
 * this phone had in a message tells whose it is. Where that ID is missing or was used by two accounts, the message
 * stays. The name in an own message says nothing: after a second sign-up it is still the name of the first account.
 */
internal fun MeshViewModel.deleteMessagesOfAccount(username: String, ids: Set<String> = emptySet(), isOwn: Boolean = false): AccountErasure {
    val name = TacticalE2eeManager.normalizeUsername(username)
    val accounts = prefs.localAccounts()
    val current = prefs.currentIds() + PeerKeyPolicy.idHex(_uiState.value.localNodeId)
    val target = accounts[name].orEmpty() + ids.filter { it.isNotBlank() }.map { PeerKeyPolicy.idHex(it) } + if (isOwn) current else emptySet()
    // Whoever uses the phone now counts as someone else, also without an account.
    val others = (accounts - name).values.toList() + if (isOwn) emptyList() else listOf(current)
    val othersIds = others.flatten().toSet()
    val isOnlyUser = isOwn && others.isEmpty()

    fun ownIdIn(row: MessageEntity): String? = when {
        !row.isIncoming -> row.sourceId
        !row.threadId.startsWith("dm_") -> null
        // What a guest of the web portal wrote to the contact.
        PeerKeyPolicy.sameId(row.destId, row.threadId.removePrefix("dm_")) && row.transport == "WEB PORTAL" -> null
        else -> row.destId
    }
    fun isIn(id: String?, all: Set<String>) = id != null && all.any { PeerKeyPolicy.sameId(id, it) }

    val contactIds = target - othersIds
    fun isContact(id: String) = id.isNotBlank() && PeerKeyPolicy.idHex(fullIdOf(id)) in contactIds
    var unassigned = 0
    val removed = persistentChatManager.deleteWhere { row ->
        val isPublic = row.threadId.startsWith("channel_")
        val ownId = ownIdIn(row)
        val canBeTarget = isIn(ownId, target)
        val canBeOther = isIn(ownId, othersIds)
        val isWithTarget = (row.isIncoming && (isContact(row.sourceId) || namesAccount(row.sourceCallsign, name))) ||
            (row.threadId.startsWith("dm_") && isContact(row.threadId.removePrefix("dm_")))
        val isGone = when {
            isOnlyUser -> !row.isIncoming || !isPublic || isWithTarget
            canBeTarget != canBeOther -> canBeTarget || (isWithTarget && name !in accounts)
            else -> isWithTarget && !canBeOther
        }
        // An account that is not in the list was here only if this phone wrote something under an ID nobody else had.
        val isPossible = if (isOwn || name in accounts) !row.isIncoming || !isPublic else !row.isIncoming
        if (!isGone && canBeTarget == canBeOther && isPossible) unassigned++
        isGone
    }
    return AccountErasure(removed, unassigned, isOtherUserKnown = !isOnlyUser && (isOwn || name in accounts || unassigned > 0), ::isContact)
}
