// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.viewmodel.buildWebPortalStateJsonImpl
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The hotspot page learns of chats and SOS only from the state it asks for. */
@RunWith(RobolectricTestRunner::class)
class PortalStateSosTest : PeerIdentityTestBase() {

    private fun JSONObject.alarmTimes() = getJSONArray("sosAlarms").let { a -> (0 until a.length()).map { a.getJSONObject(it).getLong("at") } }
    private fun JSONObject.clearedTimes() = getJSONArray("sosCleared").let { a -> (0 until a.length()).map { a.getLong(it) } }

    @Test
    fun `state lists an SOS until it is cleared`() {
        val vm = newViewModel()
        val other = phone()
        val call = sos(other)
        vm.receive(call)
        val before = vm.buildWebPortalStateJsonImpl("0x00C0FFEE1234BEEF")
        assertEquals(listOf(call.timestamp), before.alarmTimes())
        assertTrue(before.getJSONArray("sosAlarms").getJSONObject(0).getString("text").contains("MAYDAY"))
        vm.receive(clear(other))
        val after = vm.buildWebPortalStateJsonImpl("0x00C0FFEE1234BEEF")
        assertEquals(emptyList<Long>(), after.alarmTimes())
        assertEquals(listOf(call.timestamp), after.clearedTimes())
    }

    @Test
    fun `state lists the host phone's own SOS until it is cancelled`() {
        val vm = newViewModel()
        vm.toggleSosBeacon()
        idle()
        val raised = vm.buildWebPortalStateJsonImpl("0x00C0FFEE1234BEEF").alarmTimes()
        assertEquals(1, raised.size)
        vm.toggleSosBeacon()
        idle()
        val after = vm.buildWebPortalStateJsonImpl("0x00C0FFEE1234BEEF")
        assertEquals(emptyList<Long>(), after.alarmTimes())
        assertEquals(raised, after.clearedTimes())
    }
}
