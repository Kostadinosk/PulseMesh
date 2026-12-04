// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.mesh

/**
 * How long a phone waits before repeating (relaying) a packet, and when it should skip the repeat.
 *
 * Weaker received signal means a shorter wait, so the farthest phones repeat first and extend the reach.
 * Strong-signal phones wait longer; if they hear someone else repeat the same packet meanwhile, they skip it.
 * Urgent and real-time traffic never waits long and is never skipped.
 */
object RelayDelayPolicy {
    const val URGENT_MIN_MS = 30L
    const val URGENT_MAX_MS = 80L
    const val MIN_MS = 60L
    const val SPREAD_MS = 290L // strongest signal waits MIN_MS + SPREAD_MS
    const val JITTER_MS = 60L
    const val WEAKEST_DBM = -100
    const val STRONGEST_DBM = -50
    const val UNKNOWN_DBM = -75

    private val URGENT_PREFIXES = listOf("SOS", "CALL", "VOICE", "WEBRTC", "KEY_", "GROUP_CALL", "HOTSPOT", "DTN", "NODE_", "USERNAME")
    private val URGENT_EXACT = setOf("CHAT_ACK", "CHAT_READ", "TYPING_START", "TYPING_STOP")

    fun isUrgent(type: String): Boolean {
        val t = type.uppercase()
        return t in URGENT_EXACT || URGENT_PREFIXES.any { t.startsWith(it) }
    }

    /** [rand01] is a random value in [0, 1) so the policy stays deterministic and testable. */
    fun delayMs(type: String, rssiDbm: Int?, rand01: Double): Long {
        val r = rand01.coerceIn(0.0, 0.999999)
        if (isUrgent(type)) return URGENT_MIN_MS + (r * (URGENT_MAX_MS - URGENT_MIN_MS + 1)).toLong()
        val rssi = (rssiDbm ?: UNKNOWN_DBM).coerceIn(WEAKEST_DBM, STRONGEST_DBM)
        val strength = (rssi - WEAKEST_DBM).toDouble() / (STRONGEST_DBM - WEAKEST_DBM)
        return MIN_MS + (strength * SPREAD_MS).toLong() + (r * JITTER_MS).toLong()
    }

    fun isBroadcastDestination(dst: String): Boolean {
        val d = dst.trim().uppercase()
        return d.isEmpty() || d == "ALL" || d == "BROADCAST"
    }

    /**
     * Skip our repeat only for non-urgent broadcasts, and only if a copy was heard with more hops than the one
     * we received (so another phone already repeated it). Directed messages are always repeated.
     */
    fun shouldSkipRepeat(type: String, dst: String, receivedHops: Int, heardHops: Int?): Boolean =
        heardHops != null && heardHops > receivedHops && !isUrgent(type) && isBroadcastDestination(dst)
}
