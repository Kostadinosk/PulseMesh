// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.service

import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

/**
 * Authenticated Mesh Packet Header & Flood-Control Engine (v2.1.8 Task 4).
 *
 * - Signs ONLY immutable header fields:
 *   `PM_HDR_V2|<srcEphemeralOrNodeId>|<packetId>|<type>|<timestamp>|<sha256LowerHex(payload)>`
 * - Mutable routing fields (`hops`, `ttl`, `sourceTransport`, `rssiDbm`) stay OUTSIDE the signature
 *   so multi-hop relays can decrement TTL and increment hops without breaking authentication.
 * - Requires valid signatures on SOS, location (`GPS_BEACON`), and call-signaling packets before
 *   triggering UI alerts or rebroadcasting.
 * - Enforces per-source sliding-window rate limits and probabilistic rebroadcast with backoff.
 */
object SignedMeshPacketGuard {

    private const val HEADER_DOMAIN_V2 = "PM_HDR_V2"

    val CRITICAL_SIGNED_TYPES: Set<String> = setOf(
        "SOS",
        "SOS_CLEAR",
        "GPS_BEACON",
        "CALL_RING",
        "CALL_INVITE",
        "GROUP_CALL_INVITE",
        "CALL_ACCEPT",
        "CALL_ACCEPT_ACK",
        "CALL_DECLINE",
        "CALL_END",
        "CALL_RINGING",
        "CALL_BUSY",
        "WEBRTC_SIGNAL",
        "WEBRTC_OFFER",
        "WEBRTC_ANSWER",
        "WEBRTC_ICE"
    )

    /** Call signals that must carry a valid signature from the caller's identity key: unsigned ones are dropped. */
    val SIGNATURE_REQUIRED_CALL_TYPES: Set<String> = setOf(
        "CALL_RING", "CALL_RINGING", "CALL_ACCEPT", "CALL_ACCEPT_ACK", "CALL_DECLINE", "CALL_END", "CALL_BUSY",
        "CALL_INVITE", "GROUP_CALL_INVITE", "WEBRTC_SIGNAL"
    )

    fun isCallSignal(type: String): Boolean =
        type.trim().uppercase().let { it.startsWith("CALL_") && it != "CALL_AUDIO" || it.startsWith("WEBRTC_") || it == "GROUP_CALL_INVITE" }

    fun requiresCallSignature(type: String): Boolean =
        type.trim().uppercase() in SIGNATURE_REQUIRED_CALL_TYPES

    /**
     * Types a receiver drops when unsigned, so a sender must never use a format that loses the signature.
     * Both sides use this. (A receiver can switch the call part off; a sender cannot know that.)
     */
    fun refusedWhenUnsigned(type: String): Boolean =
        requiresCallSignature(type) || type.trim().uppercase().let { it == "SOS" || it == "SOS_CLEAR" }

    /** Types whose signature must reach the receiver. An unsigned NODE_REPLACED still counts as presence. */
    fun needsSignatureOnTheWire(type: String): Boolean =
        refusedWhenUnsigned(type) || type.trim().uppercase() == "NODE_REPLACED"

    val ALL_RADIO_FANOUT_TYPES: Set<String> = setOf(
        "SOS",
        "CALL_RING",
        "CALL_ACCEPT",
        "CALL_ACCEPT_ACK",
        "WEBRTC_OFFER",
        "WEBRTC_ANSWER",
        "WEBRTC_ICE"
    )

    /**
     * The signature ignores padding, and case, in the type, so a relaying phone can change both.
     * Every handler must see the form that was signed.
     */
    fun normalizeType(type: String): String =
        type.trim().let { if (isCriticalSignedType(it)) it.uppercase() else it }

    fun isCriticalSignedType(type: String): Boolean =
        type.trim().uppercase() in CRITICAL_SIGNED_TYPES

    fun isVerifiedFanOutType(type: String): Boolean =
        type.trim().uppercase() in ALL_RADIO_FANOUT_TYPES

    fun buildImmutableHeaderTranscript(
        srcEphemeralOrNodeId: String,
        packetId: String,
        type: String,
        timestamp: Long,
        payload: String
    ): String {
        val payloadHash = MessageDigest.getInstance("SHA-256")
            .digest(payload.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return "$HEADER_DOMAIN_V2|${srcEphemeralOrNodeId.trim()}|${packetId.trim()}|${type.trim().uppercase()}|$timestamp|$payloadHash"
    }

    fun signPacketHeader(
        packet: WireMeshPacket,
        privateKeyB64: String,
        ephemeralIdHex: String = ""
    ): WireMeshPacket {
        val effSrc = ephemeralIdHex.ifBlank { packet.srcEphemeralId.ifBlank { packet.srcNodeId } }
        val transcript = buildImmutableHeaderTranscript(
            srcEphemeralOrNodeId = effSrc,
            packetId = packet.packetId,
            type = packet.type,
            timestamp = packet.timestamp,
            payload = packet.payload
        )
        val sig = TacticalE2eeManager.signMessageWithEcKey(privateKeyB64, transcript)
        return packet.copy(srcEphemeralId = effSrc, headerSig = sig)
    }

    fun verifyPacketHeader(
        packet: WireMeshPacket,
        trustedSenderPubKeyB64: String
    ): Boolean {
        val sig = packet.headerSig.trim()
        val pub = trustedSenderPubKeyB64.trim()
        if (sig.isEmpty() || pub.isEmpty()) return false
        val effSrc = packet.srcEphemeralId.ifBlank { packet.srcNodeId }
        val transcript = buildImmutableHeaderTranscript(
            srcEphemeralOrNodeId = effSrc,
            packetId = packet.packetId,
            type = packet.type,
            timestamp = packet.timestamp,
            payload = packet.payload
        )
        return TacticalE2eeManager.verifyEcSignature(pub, transcript, sig)
    }
}

/**
 * Per-source sliding-window rate limiter + probabilistic rebroadcast controller with hop backoff.
 */
class MeshFloodController(
    private val maxPacketsPerWindow: Int = 20,
    private val windowMs: Long = 10_000L,
    private val rng: java.util.Random = SecureRandom()
) {
    private val sourceTimestamps = ConcurrentHashMap<String, ArrayDeque<Long>>()

    @Synchronized
    fun allowFromSource(sourceKey: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val clean = sourceKey.trim().uppercase()
        if (clean.isEmpty()) return false
        val q = sourceTimestamps.getOrPut(clean) { ArrayDeque() }
        val cutoff = nowMs - windowMs
        while (q.isNotEmpty() && q.first() < cutoff) {
            q.removeFirst()
        }
        if (q.size >= maxPacketsPerWindow) {
            return false
        }
        q.addLast(nowMs)
        return true
    }

    data class RebroadcastDecision(
        val shouldRebroadcast: Boolean,
        val backoffDelayMs: Long,
        val probability: Double
    )

    /**
     * Computes probabilistic rebroadcast decision and randomized jitter/backoff delay.
     * Verified SOS always rebroadcasts with probability 1.0 and minimal backoff; normal flood traffic
     * decays probability as local neighbor density and hop count increase to prevent broadcast storms.
     */
    fun planRebroadcast(
        packet: WireMeshPacket,
        neighborCount: Int,
        isVerifiedCritical: Boolean
    ): RebroadcastDecision {
        if (packet.ttl <= 1) {
            return RebroadcastDecision(false, 0L, 0.0)
        }
        if (isVerifiedCritical && packet.type.equals("SOS", ignoreCase = true)) {
            val jitter = 20L + (rng.nextInt(40)).toLong()
            return RebroadcastDecision(true, jitter, 1.0)
        }
        val density = neighborCount.coerceAtLeast(1)
        val hopPenalty = 1.0 / (1.0 + (packet.hops.coerceAtLeast(0) * 0.25))
        val densityFactor = (3.0 / (density + 2.0)).coerceIn(0.2, 1.0)
        val prob = (hopPenalty * densityFactor).coerceIn(0.15, 1.0)
        val roll = rng.nextDouble()
        val baseBackoff = (50L * (packet.hops.coerceAtLeast(0) + 1)) + (density * 15L)
        val jitter = rng.nextInt(120).toLong()
        return RebroadcastDecision(
            shouldRebroadcast = roll < prob,
            backoffDelayMs = baseBackoff + jitter,
            probability = prob
        )
    }

    fun clear() {
        sourceTimestamps.clear()
    }
}
