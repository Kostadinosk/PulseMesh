// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.service

import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import kotlin.math.abs

/**
 * Self-certifying identity check for packets that arrive over Wi-Fi (UDP, multicast, TCP).
 *
 * Anyone on the same network can send a datagram claiming any node ID or name. A Wi-Fi sender is
 * only shown as a nearby person after it proves identity with all three of:
 *  1. a public key in the packet,
 *  2. a 64-bit node ID that equals the first 8 bytes of SHA-256 of that key (so the ID cannot be
 *     chosen freely), and
 *  3. a valid signature over the immutable packet header made with the matching private key.
 *
 * This replaces name denylists: a fake bot cannot pass because it has no key that hashes to the
 * ID it claims, whatever name it uses.
 */
object LanPeerProof {
    /** Proof older or newer than this relative to our clock is rejected (replay protection). */
    const val MAX_CLOCK_SKEW_MS = 120_000L

    enum class Result(val reason: String) {
        VERIFIED("verified"),
        MISSING_KEY("no public key"),
        MISSING_SIGNATURE("no signature"),
        ID_MISMATCH("node ID does not match public key"),
        BAD_SIGNATURE("signature does not verify"),
        STALE("timestamp outside allowed window")
    }

    private fun hex(id: String): String = id.trim().uppercase().removePrefix("0X")

    fun verify(packet: WireMeshPacket, nowMs: Long = System.currentTimeMillis()): Result {
        val pk = packet.senderPubKey.trim()
        if (pk.isEmpty()) return Result.MISSING_KEY
        if (packet.headerSig.isBlank()) return Result.MISSING_SIGNATURE
        val derived = runCatching { TacticalE2eeManager.derive64BitNodeId(pk) }.getOrNull()
            ?: return Result.ID_MISMATCH
        if (hex(derived) != hex(packet.srcNodeId)) return Result.ID_MISMATCH
        if (abs(nowMs - packet.timestamp) > MAX_CLOCK_SKEW_MS) return Result.STALE
        val ok = runCatching { SignedMeshPacketGuard.verifyPacketHeader(packet, pk) }.getOrDefault(false)
        return if (ok) Result.VERIFIED else Result.BAD_SIGNATURE
    }
}
