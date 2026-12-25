// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.model.LocationShareMode
import com.kostadinosk.pulsemesh.service.RelayLocationPolicy
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import com.kostadinosk.pulsemesh.viewmodel.MeshViewModel
import kotlinx.coroutines.flow.update
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RelayLocationPolicyTest {

    private val gps = WireMeshPacket(
        packetId = "pkt_gps_1", srcNodeId = "0xA11C", srcCallsign = "Alice", dstNodeId = "BROADCAST",
        type = "GPS_BEACON", payload = "Active PulseMesh Node",
        lat = 37.983812, lng = 23.727539, accuracy = 5f, altitude = 90.0
    )

    private val privateKey = "alpha-squad-secret-99"

    @Before
    fun setUp() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        app.getSharedPreferences("pulsemesh_production_v11", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun assertNoPosition(p: WireMeshPacket) {
        assertNull(p.lat)
        assertNull(p.lng)
        assertNull(p.accuracy)
        assertNull(p.altitude)
    }

    @Test
    fun `public room never carries a position`() {
        for (mode in LocationShareMode.entries) for (own in listOf(true, false)) {
            assertNoPosition(RelayLocationPolicy.filter(gps, mode, isOwnPacket = own, isPublicRoom = true))
        }
    }

    @Test
    fun `private room follows the mode`() {
        fun own(m: LocationShareMode) = RelayLocationPolicy.filter(gps, m, isOwnPacket = true, isPublicRoom = false)
        assertNoPosition(own(LocationShareMode.OFF))
        assertEquals(37.98, own(LocationShareMode.COARSE).lat!!, 1e-9)
        assertEquals(23.73, own(LocationShareMode.COARSE).lng!!, 1e-9)
        assertEquals(37.983812, own(LocationShareMode.EXACT).lat!!, 1e-9)
        assertEquals(23.727539, own(LocationShareMode.EXACT).lng!!, 1e-9)
    }

    @Test
    fun `private room keeps what another owner chose`() {
        for (mode in LocationShareMode.entries) {
            assertEquals(gps, RelayLocationPolicy.filter(gps, mode, isOwnPacket = false, isPublicRoom = false))
        }
    }

    @Test
    fun `own packet without a GPS fix has null position`() {
        val noFix = gps.copy(lat = 0.0, lng = 0.0)
        val out = RelayLocationPolicy.filter(noFix, LocationShareMode.EXACT, isOwnPacket = true, isPublicRoom = false)
        assertNull(out.lat)
        assertNull(out.lng)
    }

    @Test
    fun `SOS and WAYPOINT keep their position`() {
        for (type in listOf("SOS", "WAYPOINT")) {
            val chosen = gps.copy(type = type)
            for (own in listOf(true, false)) for (public in listOf(true, false)) {
                assertSame(chosen, RelayLocationPolicy.filter(chosen, LocationShareMode.OFF, own, public))
            }
        }
    }

    private fun viewModel(mode: LocationShareMode, passphrase: String): MeshViewModel {
        val vm = MeshViewModel(ApplicationProvider.getApplicationContext<Application>())
        vm._uiState.update {
            it.copy(
                localNodeId = "0xA11C",
                userLatitude = 37.983812,
                userLongitude = 23.727539,
                locationShareMode = mode,
                meshPassphrase = passphrase,
                isInternetEnabled = false
            )
        }
        return vm
    }

    @Test
    fun `real service JSON has no position when sharing is off`() {
        val vm = viewModel(LocationShareMode.OFF, TacticalE2eeManager.APP_WIDE_CHANNEL_KEY)
        val json = vm.meshNetworkService.buildChannelJson(gps)
        for (key in listOf("lat", "lng", "accuracy", "altitude")) assertFalse(key, json.has(key))
        assertFalse(json.toString().contains("37.98"))
    }

    @Test
    fun `bridged packet from another node has no position in the public room`() {
        val bridged = gps.copy(packetId = "gw_ul_BEEF_1", srcNodeId = "0xBEEF", hops = 1)
        for (pass in listOf(TacticalE2eeManager.APP_WIDE_CHANNEL_KEY, "  ", "short")) {
            val json = viewModel(LocationShareMode.EXACT, pass).meshNetworkService.buildChannelJson(bridged)
            for (key in listOf("lat", "lng", "accuracy", "altitude")) assertFalse("$pass $key", json.has(key))
            assertEquals("GPS_BEACON", json.getString("type"))
        }
    }

    @Test
    fun `real service JSON follows the mode in a private room`() {
        val off = viewModel(LocationShareMode.OFF, privateKey).meshNetworkService.buildChannelJson(gps)
        assertFalse(off.has("lat"))
        val coarse = viewModel(LocationShareMode.COARSE, privateKey).meshNetworkService.buildChannelJson(gps)
        assertEquals(37.98, coarse.getDouble("lat"), 1e-9)
        val exact = viewModel(LocationShareMode.EXACT, privateKey).meshNetworkService.buildChannelJson(gps)
        assertEquals(37.983812, exact.getDouble("lat"), 1e-9)
    }

    @Test
    fun `ping is a heartbeat when no position may be sent`() {
        fun ping(mode: LocationShareMode, pass: String) =
            viewModel(mode, pass).meshNetworkService.buildPingPacket("0xA11C")

        for (p in listOf(
            ping(LocationShareMode.OFF, privateKey),
            ping(LocationShareMode.EXACT, TacticalE2eeManager.APP_WIDE_CHANNEL_KEY)
        )) {
            assertEquals("HEARTBEAT", p.type)
            assertNull(p.lat)
            assertNull(p.lng)
        }
        val shared = ping(LocationShareMode.EXACT, privateKey)
        assertEquals("GPS_BEACON", shared.type)
        assertTrue(shared.lat != null && shared.lng != null)
    }
}
