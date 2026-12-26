// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel.controllers

import com.kostadinosk.pulsemesh.model.MeshPacket
import com.kostadinosk.pulsemesh.util.PersistentChatManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Typing indicators and search. Edits, unsends, reactions and receipts are in MessageChangeOps.
 */
class ChatController(
    private val chatManager: PersistentChatManager
) {
    companion object {
        const val TYPE_TYPING_START = "TYPING_START"
        const val TYPE_TYPING_STOP = "TYPING_STOP"
    }

    private val _typingPeersByThread = MutableStateFlow<Map<String, Pair<String, Long>>>(emptyMap())
    val typingPeersByThread: StateFlow<Map<String, Pair<String, Long>>> = _typingPeersByThread.asStateFlow()

    fun searchThread(query: String, threadIdFilter: String? = null): List<Pair<String, MeshPacket>> {
        return chatManager.searchPackets(query, threadIdFilter)
    }

    fun updateTypingIndicator(threadId: String, callsign: String, isTyping: Boolean, nowMs: Long = System.currentTimeMillis()) {
        _typingPeersByThread.update { cur ->
            val next = cur.toMutableMap()
            if (isTyping) next[threadId] = callsign to nowMs else next.remove(threadId)
            next
        }
    }

    fun pruneStaleTyping(nowMs: Long = System.currentTimeMillis()) {
        _typingPeersByThread.update { cur ->
            cur.filterValues { (_, ts) -> (nowMs - ts) <= 4_500L }
        }
    }
}
