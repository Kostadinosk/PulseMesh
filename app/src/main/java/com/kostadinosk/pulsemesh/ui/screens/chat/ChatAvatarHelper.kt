// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens.chat

/**
 * Focused avatar initials & thread display helper extracted from MeshChatScreen.kt (Task 7).
 */
object ChatAvatarHelper {
    fun deriveInitials(displayName: String, fallbackNodeId: String?): String {
        val clean = displayName.trim().removePrefix("@").trim()
        val words = clean.split(Regex("[\\s_-]+")).filter { it.isNotBlank() }
        return when {
            words.size >= 2 -> "${words[0].first()}${words[1].first()}".uppercase()
            clean.length >= 2 -> clean.take(2).uppercase()
            clean.length == 1 -> clean.uppercase()
            else -> fallbackNodeId?.takeLast(2)?.uppercase() ?: "DM"
        }
    }
}
