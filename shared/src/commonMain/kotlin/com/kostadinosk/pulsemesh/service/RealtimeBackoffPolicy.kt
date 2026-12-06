// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.service

/** Reconnect timing for the relay WebSocket, the same on every platform. */
object RealtimeBackoffPolicy {
    const val INITIAL_MS = 500L
    const val MAX_MS = 10_000L
    /** Send a PING after this much silence so the relay and NATs keep the link open. */
    const val KEEPALIVE_IDLE_MS = 20_000L
    /** After the app returns to the foreground, wait this long for an answer to a PING before reconnecting. */
    const val RESUME_PROBE_MS = 4_000L

    fun next(currentMs: Long, lastSessionConnected: Boolean): Long =
        if (lastSessionConnected) INITIAL_MS else (currentMs * 2).coerceIn(INITIAL_MS, MAX_MS)
}
