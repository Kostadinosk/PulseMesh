// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens.voice

import androidx.compose.runtime.Immutable

/**
 * Focused call UI state holder extracted from SimpleCallVoiceScreen.kt (Task 7).
 */
@Immutable
data class VoiceCallUiState(
    val peerDisplayName: String = "",
    val isInCall: Boolean = false,
    val isMuted: Boolean = false,
    val isSpeakerOn: Boolean = false,
    val elapsedSeconds: Int = 0,
    val transportLabel: String = "Off-Grid"
) {
    fun formattedDuration(): String {
        val mins = (elapsedSeconds.coerceAtLeast(0)) / 60
        val secs = (elapsedSeconds.coerceAtLeast(0)) % 60
        return "%02d:%02d".format(mins, secs)
    }
}
