// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.mesh

/**
 * Real-time packets are only meaningful for a short time. A call ring, accept or voice frame that
 * was held up in a queue, a courier store or a slow relay must be dropped when it finally arrives:
 * a ring from five minutes ago must not ring the phone, and a late voice frame must not start a call.
 *
 * Age is measured against the sender's timestamp, so the limits leave room for small clock
 * differences between phones. Chat messages are not limited here (they are meant to be delivered late).
 */
object PacketFreshness {
    const val CALL_SIGNAL_MAX_AGE_MS = 45_000L
    const val VOICE_MAX_AGE_MS = 15_000L

    private val CALL_SIGNALS = setOf(
        "CALL_RING", "CALL_RINGING", "CALL_BUSY", "CALL_INVITE", "GROUP_CALL_INVITE",
        "CALL_ACCEPT", "CALL_ACCEPT_ACK", "CALL_DECLINE", "CALL_END",
        "WEBRTC_SIGNAL", "WEBRTC_OFFER", "WEBRTC_ANSWER", "WEBRTC_ICE"
    )
    private val VOICE_FRAMES = setOf("VOICE", "VOICE_STREAM", "VOICE_PTT", "CALL_AUDIO")

    fun isRealtime(type: String): Boolean = type in CALL_SIGNALS || type in VOICE_FRAMES

    /** True when the packet may still be acted on. A missing timestamp (0) is not treated as stale. */
    fun isFresh(type: String, packetTimestampMs: Long, nowMs: Long, relativeAgeMs: Long? = null): Boolean {
        if (packetTimestampMs <= 0L) return true
        val limit = when (type) {
            in CALL_SIGNALS -> CALL_SIGNAL_MAX_AGE_MS
            in VOICE_FRAMES -> VOICE_MAX_AGE_MS
            else -> return true
        }
        if (nowMs - packetTimestampMs <= limit) return true
        // Stale by our clock: still fresh if this peer's clock is known to be off and the packet is recent after correcting it.
        return relativeAgeMs != null && relativeAgeMs <= limit
    }

    private val CALL_ENDINGS = setOf("CALL_END", "CALL_DECLINE", "CALL_BUSY")

    /**
     * True for a hang-up, decline or busy signal that the sender sent before the current call began.
     * Such a packet belongs to an earlier attempt (a late relay delivery or a repeated burst) and must
     * not end the call that is ringing now. A packet with no timestamp, or no known call start, is kept.
     */
    fun endedBeforeThisCall(
        type: String,
        packetTimestampMs: Long,
        nowMs: Long,
        relativeAgeMs: Long?,
        currentCallStartedMs: Long,
        toleranceMs: Long = 3_000L
    ): Boolean {
        if (type !in CALL_ENDINGS || packetTimestampMs <= 0L || currentCallStartedMs <= 0L) return false
        val ageMs = relativeAgeMs ?: (nowMs - packetTimestampMs)
        val sentAtLocalMs = nowMs - ageMs
        return sentAtLocalMs < currentCallStartedMs - toleranceMs
    }

    /**
     * Whether a voice frame may switch an outgoing ringing call to "in call" (fallback for a lost
     * CALL_ACCEPT). Only a fresh frame addressed to us alone, from the person we are calling. A
     * walkie-talkie broadcast (to everyone) never answers a call.
     */
    fun mayVoiceFrameAnswerCall(
        isBroadcast: Boolean,
        addressedToUs: Boolean,
        fromCalledPeer: Boolean,
        packetTimestampMs: Long,
        nowMs: Long
    ): Boolean = !isBroadcast && addressedToUs && fromCalledPeer && isFresh("VOICE", packetTimestampMs, nowMs)
}
