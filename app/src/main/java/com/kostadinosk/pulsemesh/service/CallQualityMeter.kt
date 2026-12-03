// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.service

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Live Good / Weak / Poor call quality, derived from the share of voice frames the link could not
 * send in the last interval (the same numbers as the VOICE_STATS Doctor line).
 */
object CallQualityMeter {
    enum class Level { UNKNOWN, GOOD, WEAK, POOR }

    private val _level = MutableStateFlow(Level.UNKNOWN)
    val level: StateFlow<Level> = _level.asStateFlow()

    /** Pure, testable: drop ratio of one interval. Too few frames means not enough data. */
    fun classify(queuedDelta: Long, droppedDelta: Long): Level {
        if (queuedDelta < 20L) return Level.UNKNOWN
        val pct = (droppedDelta.coerceAtLeast(0L) * 100) / queuedDelta
        return when {
            pct <= 10 -> Level.GOOD
            pct <= 30 -> Level.WEAK
            else -> Level.POOR
        }
    }

    fun update(queuedDelta: Long, droppedDelta: Long) { _level.value = classify(queuedDelta, droppedDelta) }
    fun reset() { _level.value = Level.UNKNOWN }
}
