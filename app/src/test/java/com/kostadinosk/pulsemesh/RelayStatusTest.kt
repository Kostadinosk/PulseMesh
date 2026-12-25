// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.model.LocationShareMode
import com.kostadinosk.pulsemesh.service.LiveMeshNetworkService
import com.kostadinosk.pulsemesh.service.relayStatusText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RelayStatusTest {

    private fun service(internetOn: Boolean) = LiveMeshNetworkService(
        scope = CoroutineScope(Dispatchers.Unconfined),
        localNodeId = { "0x4F2A" },
        localCallsign = { "Kilo-1" },
        channelName = { "primary" },
        getCurrentLocation = { Pair(null, null) },
        getLocationShareMode = { LocationShareMode.OFF },
        getBatteryPercent = { 88 },
        isInternetEnabled = { internetOn }
    )

    @Test
    fun `status text follows internet mode, relay, username and connection`() {
        assertEquals("Relay: OFF (Pure BLE)", relayStatusText(false, true, true, true))
        assertEquals("Internet relay: not configured", relayStatusText(true, false, true, false))
        assertEquals("Internet relay: register a @username to use the shared channel", relayStatusText(true, true, false, false))
        assertEquals("Internet relay: connecting", relayStatusText(true, true, true, false))
        assertEquals("Internet relay: connected", relayStatusText(true, true, true, true))
    }

    @Test
    fun `service with internet off reports OFF after start and after stop`() {
        val service = service(internetOn = false)
        service.start()
        assertEquals("Relay: OFF (Pure BLE)", service.relayStatus.value)
        service.stop()
        assertEquals("Relay: OFF (Pure BLE)", service.relayStatus.value)
    }

    @Test
    fun `service with internet on reports OFF again after stop`() {
        val service = service(internetOn = true)
        service.start()
        assertEquals("Internet relay: not configured", service.relayStatus.value)
        service.stop()
        assertEquals("Relay: OFF (Pure BLE)", service.relayStatus.value)
    }
}
