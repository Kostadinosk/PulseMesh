// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.mesh

import com.kostadinosk.pulsemesh.service.WireMeshPacket

/** Pure rules about node identifiers and which packets may be relayed. No state, no platform code. */
object NodeIds {
    /** Short comparison form of a node id: last 4 characters, upper case, prefixes removed. */
    fun normalize(id: String): String =
        id.trim().uppercase().removePrefix("0X").removePrefix("NODE-").removePrefix("PEER-").takeLast(4)

    private val DECRYPTION_PLACEHOLDERS = setOf(
        "[Key Exchange Pending / Decryption Failed]",
        "[Ratchet Key Desync / Decryption Failed]",
        "[Encrypted / Key Verification Failed]"
    )

    fun isDmDecryptionErrorPlaceholder(text: String): Boolean = text in DECRYPTION_PLACEHOLDERS
}

object VoiceRelayEligibility {
    /**
     * Static part of the 2-hop voice relay rule: a targeted voice packet that is still on its first
     * hop and was neither sent by us nor addressed to us or to everyone. Deduplication and the
     * frame-rate cap stay with the caller because they need state.
     */
    fun isEligible(packet: WireMeshPacket, selfNodeId: String): Boolean {
        if (packet.type != "VOICE" && packet.type != "CALL_AUDIO") return false
        if (packet.hops > 0 || packet.ttl <= 1) return false
        val src = NodeIds.normalize(packet.srcNodeId)
        val self = NodeIds.normalize(selfNodeId)
        val dst = NodeIds.normalize(packet.dstNodeId)
        if (src.isBlank() || src == self) return false
        if (dst.isBlank() || dst == "ALL" || dst == "BROADCAST" || dst == self) return false
        return true
    }
}
