// Copyright (c) 2026 Konstantinos Kourtis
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
 * Up to 2.4.9 keys and marks were saved under the short ID. They move to the full ID as soon as the
 * contact's key shows which one it is.
 */
class PeerIdBook(
    private val prefs: SharedPreferences,
    private val onAdopted: (shortId: String, fullId: String) -> Unit
) {
    /** The full ID (16 hex characters) that owns this short ID, or null. */
    private fun ownerOf(short: String): String? {
        prefs.getString(BIND + short, null)?.let { return it }
        val savedKey = prefs.getString(KEY + short, null) ?: return null
        return PeerKeyPolicy.idHex(TacticalE2eeManager.derive64BitNodeId(savedKey)).takeIf { it.endsWith(short) }
    }

    /** The ID to use for keys and sessions when the app itself holds a possibly short ID (chat, people list). */
    fun resolve(id: String): String {
        val hex = PeerKeyPolicy.idHex(id)
        return "0x" + (if (hex.length > 4) hex else ownerOf(hex) ?: hex)
    }

    /** The ID under which the chat with [id] is shown. */
    fun uiIdOf(id: String): String = if (PeerKeyPolicy.isShort(id)) "0x" + PeerKeyPolicy.idHex(id) else identify(id, "").uiId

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

    /** Who a packet from [srcId] carrying [pk] is about. A short ID never means a contact known by a full ID. */
    fun identify(srcId: String, pk: String): PeerIdentity {
        val hex = PeerKeyPolicy.idHex(srcId)
        val short = hex.takeLast(4)
        val shortId = "0x$short"
        val fullId = "0x$hex"
        val owner = ownerOf(short)
        if (hex.length <= 4) {
            val stranger = "0x" + short.padStart(16, '0')
            return if (owner == null) PeerIdentity(shortId, shortId) else PeerIdentity(stranger, stranger)
        }
        if (owner == hex) {
            adoptSaved(hex)
            return PeerIdentity(fullId, shortId)
        }
        if (owner != null) return PeerIdentity(fullId, fullId)
        val shortKey = prefs.getString(KEY + short, null)?.trim() ?: return PeerIdentity(fullId, shortId)
        val ownKey = prefs.getString(KEY + hex, null)?.trim()
        if (shortKey == pk.trim() && (ownKey == null || ownKey == shortKey)) {
            adopt(hex)
            return PeerIdentity(fullId, shortId)
        }
        // Without a key, a contact saved by an old version cannot be told apart: keep the old behavior.
        return if (pk.isBlank() && ownKey == null) PeerIdentity(shortId, shortId) else PeerIdentity(fullId, fullId)
    }

    /** Called when a key was accepted for [id]: the first contact with an ending gets its short ID. */
    fun settle(id: String) {
        val hex = PeerKeyPolicy.idHex(id)
        val short = hex.takeLast(4)
        if (hex.length <= 4 || prefs.contains(BIND + short)) return
        val shortKey = prefs.getString(KEY + short, null)
        when {
            shortKey == null -> prefs.edit().putString(BIND + short, hex).apply()
            ownerOf(short) == hex || shortKey == prefs.getString(KEY + hex, null) -> adopt(hex)
        }
    }

    /** True if data saved under the short form of [hex] is really about [hex]. */
    fun ownsShortData(hex: String): Boolean =
        hex.length > 4 && prefs.contains(KEY + hex.takeLast(4)) && ownerOf(hex.takeLast(4)) == hex

    /** Moves everything 2.4.9 saved under short IDs to the full ID its key certifies. */
    fun adoptSavedPhones() {
        prefs.all.keys.filter { it.startsWith(KEY) && it.length == KEY.length + 4 }.forEach { adoptSaved(it) }
    }

    private fun adopt(hex: String) {
        val short = hex.takeLast(4)
        val edit = prefs.edit().putString(BIND + short, hex)
        val savedKey = prefs.getString(KEY + short, null)
        if (savedKey != null) {
            val sameKey = prefs.getString(KEY + hex, null).let { it == null || it == savedKey }
            edit.putString(KEY + hex, savedKey)
            prefs.getString(PREKEY + short, null)?.let { edit.putString(PREKEY + hex, it) }
            if (prefs.getBoolean(VERIFIED + short, false)) {
                edit.putBoolean(VERIFIED + hex, true)
            } else if (!sameKey) {
                edit.putBoolean(VERIFIED + hex, false)
            }
            prefs.getString(LINK_SECRET + short, null)
                ?.takeIf { !sameKey || !prefs.contains(LINK_SECRET + hex) }
                ?.let { edit.putString(LINK_SECRET + hex, it) }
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
        private val ALL = listOf(KEY, PREKEY, VERIFIED, LINK_SECRET, CHANGED, PENDING, CHANGED_AT)
    }
}
