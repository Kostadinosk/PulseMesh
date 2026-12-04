// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.voice

import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Mixes simultaneous speakers in a group call. Playback used to put every speaker's chunks into one
 * first-in-first-out queue, so two people talking at once played back to back and old chunks were dropped.
 *
 * With one active speaker nothing changes ([isMixing] is false and the caller plays the chunk directly).
 * With two or more, chunks wait here per speaker and [drain] returns them summed, scaled by 1/sqrt(n) and
 * soft-limited, so the output never wraps or clips hard.
 */
class PcmSourceMixer(
    private val activeWindowMs: Long = 400L,
    private val maxQueuedSamples: Int = 8000, // 1 s at 8 kHz per speaker
) {
    private class Src(val queue: ArrayDeque<Short> = ArrayDeque(), var lastPushMs: Long = 0L)

    private val sources = HashMap<String, Src>()

    /** Registers a chunk. Returns true if it was queued for mixing, false if the caller should play it directly. */
    @Synchronized
    fun offer(sourceId: String, pcm: ShortArray, nowMs: Long): Boolean {
        val s = sources.getOrPut(sourceId) { Src() }
        s.lastPushMs = nowMs
        val othersActive = sources.any { (id, o) -> id != sourceId && (nowMs - o.lastPushMs <= activeWindowMs || o.queue.isNotEmpty()) }
        if (!othersActive && s.queue.isEmpty()) return false
        for (v in pcm) s.queue.addLast(v)
        while (s.queue.size > maxQueuedSamples) s.queue.removeFirst()
        return true
    }

    @Synchronized
    fun isMixing(nowMs: Long): Boolean =
        sources.values.count { nowMs - it.lastPushMs <= activeWindowMs || it.queue.isNotEmpty() } >= 2

    /** Returns up to [maxSamples] mixed samples, or null when nothing is queued. */
    @Synchronized
    fun drain(maxSamples: Int, nowMs: Long): ShortArray? {
        val active = sources.values.filter { it.queue.isNotEmpty() }
        if (active.isEmpty()) {
            sources.entries.removeAll { nowMs - it.value.lastPushMs > 5_000L }
            return null
        }
        val k = minOf(maxSamples, active.maxOf { it.queue.size })
        val scale = 1.0 / sqrt(active.size.toDouble())
        val out = ShortArray(k)
        for (i in 0 until k) {
            var sum = 0.0
            for (s in active) if (s.queue.isNotEmpty()) sum += s.queue.removeFirst().toDouble()
            val v = sum * scale
            val limited = if (kotlin.math.abs(v) > 24000.0) 32760.0 * tanh(v / 32760.0) else v
            out[i] = limited.toInt().coerceIn(-32767, 32767).toShort()
        }
        return out
    }

    @Synchronized
    fun clear() = sources.clear()
}
