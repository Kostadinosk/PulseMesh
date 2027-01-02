// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.util

import android.content.SharedPreferences
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.service.PeerKeyPolicy

/** [id] decides keys, sessions and SOS owners. [uiId] names the chat and the row in the people list. */
data class PeerIdentity(val id: String, val uiId: String)

/**
 * Remembers which full ID a four character ID stands for on this phone.
 *
 * The chat list shows and stores short IDs ("dm_0xCAFE"). Many phones can end in CAFE, so the short form
 * belongs to one full ID at most: the first contact that brought a key. Anyone else with that ending is
 * shown under the full ID.
 *
 * Up to 2.4.9 keys and marks were saved under the short ID. The saved key of a phone shows its full ID, so its
 * data moves there by itself. The ID of a browser does not follow from its key: its data moves only through
 * [claim], after the contact signed or encrypted something with that key. A key that is merely attached to a
 * packet moves nothing, because everyone can copy it.
 */
class PeerIdBook(
    private val prefs: SharedPreferences,
    private val onAdopted: (shortId: String, fullId: String) -> Unit
) {
    /**
     * True if the chat under this ID is with someone already: a message came in, or one was encrypted for someone. Set
     * by the view model.
     */
    var isChatInUse: (id: String) -> Boolean = { false }

    /** The full ID (16 hex characters) that owns this short ID, or null. */
    private fun ownerOf(short: String): String? {
        prefs.getString(BIND + short, null)?.let { return it }
        val savedKey = prefs.getString(KEY + short, null) ?: return null
        return PeerKeyPolicy.idHex(TacticalE2eeManager.derive64BitNodeId(savedKey)).takeIf { it.endsWith(short) }
    }

    /**
     * The key saved under exactly this four character ID. Null if there is none, or if any other contact with that
     * ending is known here than [fullId].
     */
    fun keyOfShortOnly(shortId: String, fullId: String): String? {
        val short = PeerKeyPolicy.idHex(shortId)
        val full = PeerKeyPolicy.idHex(fullId)
        if (prefs.getString(BIND + short, null).let { it != null && it != full }) return null
        val hasOther = prefs.all.keys.any { name ->
            val id = when {
                name.startsWith(KEY) -> name.removePrefix(KEY)
                name.startsWith(NEWCOMER) -> name.removePrefix(NEWCOMER)
                else -> ""
            }
            id.length == 16 && id != full && id.endsWith(short)
        }
        return if (hasOther) null else prefs.getString(KEY + short, null)?.trim()
    }

    /** The ID to use for keys and sessions when the app itself holds a possibly short ID (chat, people list). */
    fun resolve(id: String): String {
        val hex = PeerKeyPolicy.idHex(id)
        return "0x" + (if (hex.length > 4) hex else ownerOf(hex) ?: hex)
    }

    /** The ID under which the chat with [id] is shown. */
    fun uiIdOf(id: String): String = if (PeerKeyPolicy.isShort(id)) "0x" + PeerKeyPolicy.idHex(id) else identify(id).uiId

    /** True if nobody is known under this short ID: no key, no owner, and no chat with someone. */
    fun isFree(shortId: String): Boolean {
        val short = PeerKeyPolicy.idHex(shortId)
        return !prefs.contains(BIND + short) && !prefs.contains(KEY + short) && !isChatInUse("0x$short")
    }

    /** True if a key for [id] would open a chat that is already with someone. */
    fun isSomeonesChat(id: String): Boolean = isChatInUse(uiIdOf(slotOf(id)))

    /**
     * Where data about [id] is saved. Once a short ID belongs to a full ID, anything else that arrives under the
     * short form gets a place of its own.
     */
    fun slotOf(id: String): String {
        val hex = PeerKeyPolicy.idHex(id)
        return if (hex.length <= 4 && prefs.contains(BIND + hex)) hex.padStart(16, '0') else hex
    }

    /** Moves data an old version saved under the short form of [id], if its key shows the full ID. */
    fun adoptSaved(id: String) {
        val short = PeerKeyPolicy.idHex(id).takeLast(4)
        if (prefs.contains(KEY + short)) ownerOf(short)?.let { adopt(it) }
    }

    /** Who a packet from [srcId] is about. A short ID never means a contact known by a full ID. */
    fun identify(srcId: String): PeerIdentity {
        val hex = PeerKeyPolicy.idHex(srcId)
        val short = hex.takeLast(4)
        val shortId = "0x$short"
        val fullId = "0x$hex"
        val owner = ownerOf(short)
        if (hex.length <= 4) {
            return if (owner == null) PeerIdentity(shortId, shortId) else strangerId(short).let { PeerIdentity(it, it) }
        }
        if (owner != hex) return PeerIdentity(fullId, fullId)
        adoptSaved(hex)
        return PeerIdentity(fullId, shortId)
    }

    /** Called when a key was accepted for [id]: the first contact with an ending gets its short ID, if it is free. */
    fun settle(id: String) {
        val hex = PeerKeyPolicy.idHex(id)
        val short = hex.takeLast(4)
        if (hex.length <= 4 || prefs.contains(BIND + short)) return
        when {
            ownerOf(short) == hex -> adopt(hex)
            isFree(short) -> prefs.edit().putString(BIND + short, hex).apply()
            !prefs.contains(NEWCOMER + hex) -> noteNewcomer(hex)
        }
    }

    /**
     * Gives every contact that was saved with a full ID its short ID, before a stranger with the same ending can
     * ask for it. Of several contacts with one ending a verified one comes first, then one with a chat. The
     * others keep their chats under the full ID.
     */
    fun bindSaved(hasChat: (id: String) -> Boolean) {
        adoptSavedPhones()
        prefs.all.keys
            .filter { it.startsWith(KEY) }
            .map { it.removePrefix(KEY) }
            .filter { it.length == 16 && !isStranger(it) }
            .groupBy { it.takeLast(4) }
            .forEach { (short, ids) -> if (ownerOf(short) == null) bindBest(short, ids, hasChat) }
    }

    private fun bindBest(short: String, ids: List<String>, hasChat: (String) -> Boolean) {
        val shortKey = prefs.getString(KEY + short, null)
        if (shortKey != null) {
            // The user checked that this key belongs to this full ID.
            ids.firstOrNull { isMarked(it) && prefs.getString(KEY + it, null) == shortKey }?.let { adopt(it) }
            return
        }
        val (rank, best) = ids.groupBy { (if (isMarked(it)) 2 else 0) + (if (hasChat("0x$it")) 1 else 0) }.maxBy { it.key }
        // Nothing says which of them the chat under the short ID is with: rather no one's than the wrong one's.
        if (ids.size > 1 && (rank < 2 || best.size > 1) && hasChat("0x$short")) return
        if (prefs.contains(NEWCOMER + best.min()) && hasChat("0x$short")) return
        prefs.edit().putString(BIND + short, best.min()).apply()
    }

    /** Short IDs and the full IDs they belong to, for the account backup. */
    fun owners(): Map<String, String> = prefs.all.filterKeys { it.startsWith(BIND) }
        .map { (k, v) -> k.removePrefix(BIND) to v.toString() }.toMap()

    /** Restores [owners] for contacts whose key is known, where the short ID is not taken on this phone. */
    fun restoreOwners(saved: Map<String, String>) = saved.forEach { (short, hex) ->
        if (hex.endsWith(short) && prefs.contains(KEY + hex) && !prefs.contains(KEY + short) && !prefs.contains(BIND + short)) {
            prefs.edit().putString(BIND + short, hex).apply()
        }
    }

    /** The key of a contact an old version saved under the short form of [id], while its full ID is not known. */
    fun unclaimedKey(id: String): String? {
        val hex = PeerKeyPolicy.idHex(id)
        val short = hex.takeLast(4)
        return if (hex.length <= 4 || ownerOf(short) != null) null else prefs.getString(KEY + short, null)?.trim()
    }

    /** False if [id] already belongs to another key: one that matches the ID or that the user verified. */
    fun canClaim(id: String): Boolean {
        val hex = PeerKeyPolicy.idHex(id)
        val saved = unclaimedKey(id) ?: return false
        val own = prefs.getString(KEY + hex, null)
        return own == null || own == saved || (!PeerKeyPolicy.certifies(id, own) && !isMarked(hex))
    }

    /** Moves the contact of [unclaimedKey] to [id]. Only after a proof that the holder of that key uses [id]. */
    fun claim(id: String): Boolean {
        if (!canClaim(id)) return false
        val hex = PeerKeyPolicy.idHex(id)
        prefs.edit().putBoolean(CLAIMED + hex, true).apply()
        adopt(hex)
        return true
    }

    /** True for a contact that came here through [claim]: a key that matches the ID is then a different person's. */
    fun isClaimed(id: String): Boolean = prefs.getBoolean(CLAIMED + PeerKeyPolicy.idHex(id), false)

    /**
     * Notes that whoever used [id] at [atMs] holds [key]: a message was encrypted with it, or signed for this ID. A
     * saved time later than now comes from a wrong clock and is replaced.
     */
    fun markProven(id: String, key: String, atMs: Long) {
        val hex = PeerKeyPolicy.idHex(id)
        val last = provenAt(id, key)
        if (last == null || atMs > last || last > System.currentTimeMillis()) {
            prefs.edit().putString(PROVEN + hex, key).putLong(PROVEN_AT + hex, atMs).apply()
        }
    }

    fun provenKey(id: String): String? = prefs.getString(PROVEN + PeerKeyPolicy.idHex(id), null)

    /** When [id] last proved [key], or null if it never did. */
    fun provenAt(id: String, key: String): Long? =
        if (provenKey(id) == key) prefs.getLong(PROVEN_AT + PeerKeyPolicy.idHex(id), 0L) else null

    /** The place for a restored chat when the short ID is taken and nothing says whose chat it is. */
    fun unknownContactId(shortId: String): String = "0x" + UNKNOWN_PREFIX + PeerKeyPolicy.idHex(shortId)

    /** True for an ID of [unknownContactId]. Nobody can send from it or give it a key. */
    fun isUnknownContact(id: String): Boolean =
        PeerKeyPolicy.idHex(id).let { it.length == 16 && it.startsWith(UNKNOWN_PREFIX) }

    /** The place for someone who uses only a short ID that belongs to another contact, see [slotOf]. */
    fun strangerId(shortId: String): String = "0x" + PeerKeyPolicy.idHex(shortId).padStart(16, '0')

    fun isStranger(hex: String): Boolean = hex.length == 16 && hex.startsWith(STRANGER_PREFIX)

    /** Takes a short ID back from someone who has it only because of an attached key. */
    fun release(shortId: String) = prefs.edit().remove(BIND + PeerKeyPolicy.idHex(shortId)).apply()

    /** [id] became known while the chat under its short ID was already with someone, so it never gets that chat. */
    fun noteNewcomer(id: String) = prefs.edit().putBoolean(NEWCOMER + PeerKeyPolicy.idHex(id), true).apply()

    private fun isMarked(slot: String): Boolean =
        if (prefs.contains(VERIFIED + slot)) prefs.getBoolean(VERIFIED + slot, false) else prefs.contains(LINK_SECRET + slot)

    /** True if data saved under the short form of [hex] is really about [hex]. */
    fun ownsShortData(hex: String): Boolean =
        hex.length > 4 && prefs.contains(KEY + hex.takeLast(4)) && ownerOf(hex.takeLast(4)) == hex

    /** Moves everything 2.4.9 saved under short IDs to the full ID its key certifies. */
    private fun adoptSavedPhones() {
        prefs.all.keys.filter { it.startsWith(KEY) && it.length == KEY.length + 4 }.forEach { adoptSaved(it) }
    }

    private fun adopt(hex: String) {
        val short = hex.takeLast(4)
        val edit = prefs.edit().putString(BIND + short, hex)
        val savedKey = prefs.getString(KEY + short, null)
        if (savedKey != null) {
            val sameKey = prefs.getString(KEY + hex, null).let { it == null || it == savedKey }
            // What the full ID has from another key is not about this contact. With the same key it is newer.
            if (!sameKey) ALL.forEach { edit.remove(it + hex) }
            edit.putString(KEY + hex, savedKey)
            for (data in listOf(PREKEY, LINK_SECRET)) {
                if (sameKey && prefs.contains(data + hex)) continue
                prefs.getString(data + short, null)?.let { edit.putString(data + hex, it) }
            }
            if (isMarked(short)) {
                edit.putBoolean(VERIFIED + hex, true)
            } else if (prefs.contains(VERIFIED + short) && !(sameKey && isMarked(hex))) {
                edit.putBoolean(VERIFIED + hex, false)
            }
        }
        ALL.forEach { edit.remove(it + short) }
        edit.apply()
        onAdopted("0x$short", "0x$hex")
    }

    companion object {
        const val KEY = "peer_pubkey_"
        const val PREKEY = "peer_spk_v3_"
        const val VERIFIED = "peer_verified_"
        const val LINK_SECRET = "ks_peer_link_secret_v1_"
        const val CHANGED = "peer_key_changed_"
        const val PENDING = "peer_pending_pubkey_"
        const val CHANGED_AT = "peer_key_changed_at_"
        private const val BIND = "peer_bind_"
        private const val CLAIMED = "peer_claimed_"
        private const val PROVEN = "peer_proven_"
        private const val PROVEN_AT = "peer_proven_at_"
        private const val NEWCOMER = "peer_newcomer_"
        private const val UNKNOWN_PREFIX = "FFFFFFFFFFFF"

        /** See [slotOf]: the place for someone who uses only a short ID that belongs to another contact. */
        private const val STRANGER_PREFIX = "000000000000"
        private val ALL = listOf(KEY, PREKEY, VERIFIED, LINK_SECRET, CHANGED, PENDING, CHANGED_AT)
    }
}
