// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.service

import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import org.json.JSONObject

/**
 * Shows that the owner of an old ID chose its new ID: a signature made with the OLD key over both IDs.
 *
 * It travels in the `encryptedKeysJson` field of NODE_REPLACED. Every transport keeps that field, and 2.4.9
 * reads it only in group invites, so an old phone still sees the packet it knows (payload = old ID).
 */
data class NodeReplacementProof(val oldPublicKey: String, val timestamp: Long, val signature: String) {

    fun isValid(oldId: String, newId: String): Boolean =
        TacticalE2eeManager.verifyEcSignature(oldPublicKey, transcript(oldId, newId, timestamp), signature)

    fun toJson(): String =
        JSONObject().put("v", 1).put("opk", oldPublicKey).put("ts", timestamp).put("sig", signature).toString()

    companion object {
        private fun transcript(oldId: String, newId: String, timestamp: Long): String =
            "PM_REPLACE_V1|0x${PeerKeyPolicy.idHex(oldId)}|0x${PeerKeyPolicy.idHex(newId)}|$timestamp"

        fun create(oldId: String, newId: String, oldPublicKey: String, oldPrivateKey: String, timestamp: Long) =
            NodeReplacementProof(
                oldPublicKey = oldPublicKey,
                timestamp = timestamp,
                signature = TacticalE2eeManager.signMessageWithEcKey(oldPrivateKey, transcript(oldId, newId, timestamp))
            )

        fun fromJson(raw: String): NodeReplacementProof? = runCatching {
            val o = JSONObject(raw)
            NodeReplacementProof(o.getString("opk").trim(), o.getLong("ts"), o.getString("sig").trim())
                .takeIf { o.getInt("v") == 1 && TacticalE2eeManager.isValidEcPublicKeyBase64(it.oldPublicKey) }
        }.getOrNull()
    }
}
