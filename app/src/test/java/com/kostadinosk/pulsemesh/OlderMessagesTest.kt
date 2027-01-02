// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.model.MeshPacket
import com.kostadinosk.pulsemesh.model.PacketType
import com.kostadinosk.pulsemesh.viewmodel.MeshViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A chat opens with its newest 200 messages; the older ones can be loaded. */
@RunWith(RobolectricTestRunner::class)
class OlderMessagesTest : PeerIdentityTestBase() {

    private val thread = "channel_primary"

    private fun MeshViewModel.shown() = uiState.value.activeThreadPackets.map { it.content }.filter { it.startsWith("m") }

    @Test
    fun `older messages are loaded page by page and stay`() {
        val vm = newViewModel()
        val start = System.currentTimeMillis() - 1_000_000L
        for (i in 1..450) {
            vm.persistentChatManager.savePacket(
                thread,
                MeshPacket(id = "m$i", sourceId = "0xAB", destId = "ALL", sourceCallsign = "A", type = PacketType.TEXT,
                    content = "m$i", hops = 0, rawHexBadge = "[m$i]", isIncoming = true, timestamp = start + i)
            )
        }
        vm.selectThread(thread)
        idle()
        assertTrue(vm.shown().size <= 200)
        assertTrue(vm.uiState.value.hasOlderMessages)

        vm.loadOlderMessages()
        assertTrue(vm.shown().size > 300)
        vm.loadOlderMessages()
        assertEquals((450 downTo 1).map { "m$it" }, vm.shown())
        assertFalse(vm.uiState.value.hasOlderMessages)

        vm.refreshConversationsList()
        idle()
        assertEquals(450, vm.shown().size)
        vm.selectThread(null)
        vm.selectThread(thread)
        idle()
        assertTrue(vm.shown().size <= 200)
    }
}
