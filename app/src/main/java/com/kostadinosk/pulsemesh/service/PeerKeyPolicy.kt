// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.service

import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager

/**
 * The only place that decides whether a key someone offers for an ID may be used.
 *
 * A key is "certified" when it hashes to the full 64-bit ID: nobody else can make such a key, so it is
 * never replaced. IDs of browsers and of names are not hashes, so their first key is trusted and a
 * different one needs proof, or the user's decision if the user verified the contact.
 */
object PeerKeyPolicy {
    enum class Decision { KEEP, ACCEPT, ACCEPT_CHANGED, HOLD_PENDING, REJECT }

    /** Upper case hex of an ID without its prefix: 4 characters for a short ID, up to 16 for a full one. */
    fun idHex(id: String): String {
        val clean = id.trim().uppercase().removePrefix("0X").removePrefix("NODE-").removePrefix("PEER-")
        return if (clean.length > 4) clean.takeLast(16) else clean.padStart(4, '0')
    }

    fun isShort(id: String): Boolean = idHex(id).length <= 4

    /** Four characters can never certify a key. */
    fun certifies(nodeId: String, key: String?): Boolean {
        val hex = idHex(nodeId)
        return hex.length == 16 && !key.isNullOrBlank() && idHex(TacticalE2eeManager.derive64BitNodeId(key)) == hex
    }

    /** Hex of the ID that [key] certifies. Of [id] if that is no key. After signing up a phone uses one made from its name. */
    fun keyedHex(id: String, key: String): String =
        idHex(if (TacticalE2eeManager.isValidEcPublicKeyBase64(key)) TacticalE2eeManager.derive64BitNodeId(key) else id)

    /** True if two IDs can be the same: a short form counts, another full ID with the same ending does not. */
    fun sameId(src: String, self: String): Boolean {
        val a = idHex(src)
        val b = idHex(self)
        return a == b || ((a.length <= 4 || b.length <= 4) && a.takeLast(4) == b.takeLast(4))
    }

    fun isSosFamily(type: String): Boolean = type.trim().uppercase().let { it == "SOS" || it == "SOS_CLEAR" }

    /**
     * True if a packet from [src] is dropped as this phone's own. Routing knows only the last 4 characters, so a
     * stranger who shares ours is dropped too, except when that person calls for help.
     */
    fun isOwnPacket(src: String, self: String, type: String): Boolean =
        sameId(src, self) || (idHex(src).takeLast(4) == idHex(self).takeLast(4) && !isSosFamily(type))

    /**
     * [proven]: the packet shows its sender holds [offeredKey] (valid signature, or it decrypts with that key).
     * [isSomeonesChat]: there is a chat under this ID, but no key. A proof says who holds the key, not that this is
     * the person in the chat, so only the user can say that.
     */
    fun decide(
        nodeId: String,
        cachedKey: String?,
        offeredKey: String,
        verified: Boolean,
        proven: Boolean = false,
        isSomeonesChat: Boolean = false
    ): Decision = when {
        cachedKey == offeredKey -> Decision.KEEP
        certifies(nodeId, cachedKey) -> Decision.REJECT
        cachedKey.isNullOrBlank() ->
            if (isSomeonesChat && !certifies(nodeId, offeredKey)) Decision.HOLD_PENDING else Decision.ACCEPT
        verified -> Decision.HOLD_PENDING
        certifies(nodeId, offeredKey) -> Decision.ACCEPT
        proven -> Decision.ACCEPT_CHANGED
        else -> Decision.REJECT
    }
}
