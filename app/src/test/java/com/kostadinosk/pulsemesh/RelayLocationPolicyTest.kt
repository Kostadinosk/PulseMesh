// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.model.LocationShareMode
import com.kostadinosk.pulsemesh.service.RelayLocationPolicy
import com.kostadinosk.pulsemesh.service.SendProbe
import com.kostadinosk.pulsemesh.service.SignedMeshPacketGuard
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import com.kostadinosk.pulsemesh.util.DevicePreferences
import com.kostadinosk.pulsemesh.viewmodel.MeshViewModel
import com.kostadinosk.pulsemesh.viewmodel.buildOutgoingPacket
import kotlinx.coroutines.flow.update
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
class RelayLocationPolicyTest {

    @After
    fun stopPhones() = stopTestPhones()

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

    private fun chat(text: String) = gps.copy(type = "CHAT", dstNodeId = "ALL", payload = text, lat = null, lng = null)

    private fun publicText(text: String, own: Boolean) =
        RelayLocationPolicy.filter(chat(text), LocationShareMode.EXACT, isOwnPacket = own, isPublicRoom = true).payload

    @Test
    fun `no check-in position goes into the public room as text`() {
        val safe = "[CHECK-IN: I AM SAFE] Alice • GPS 37.98381, 23.72754 • Battery 80%"
        val auto = "AUTO CHECK-IN (15m): Operator Alice OK • ⚡80% • GPS 37.98, 23.73"
        for (own in listOf(true, false)) {
            assertEquals("[CHECK-IN: I AM SAFE] Alice • Location not shared • Battery 80%", publicText(safe, own))
            assertTrue(publicText(auto, own).endsWith("Location not shared"))
        }
        assertEquals(safe, RelayLocationPolicy.filter(chat(safe), LocationShareMode.EXACT, true, isPublicRoom = false).payload)
    }

    @Test
    fun `a gateway takes another phone's typed coordinates out of the public room`() {
        assertEquals("meet at Location not shared now", publicText("meet at 37.98381, 23.72754 now", own = false))
        assertEquals("geo:Location not shared", publicText("geo:-33.868800,151.209300", own = false))
        assertEquals("version 2.4, then 3.5", publicText("version 2.4, then 3.5", own = false))
        // What the owner types on this phone is theirs to send.
        assertEquals("meet at 37.98381, 23.72754", publicText("meet at 37.98381, 23.72754", own = true))
    }

    @Test
    fun `a check-in sent again after a switch to the public key has no position`() {
        val vm = MeshViewModel(ApplicationProvider.getApplicationContext<Application>())
        val text = "[CHECK-IN: I AM SAFE] Alice • GPS 37.98381, 23.72754 • Battery 80%"
        fun out() = vm.buildOutgoingPacket(chat(text).copy(srcNodeId = vm.uiState.value.localNodeId)).payload
        vm._uiState.update { it.copy(meshPassphrase = privateKey) }
        assertEquals(text, out())
        vm._uiState.update { it.copy(meshPassphrase = TacticalE2eeManager.APP_WIDE_CHANNEL_KEY) }
        assertFalse(out().contains("37.98"))
    }

    @Test
    fun `a beacon does not take the local IP into the public room`() {
        for (type in listOf("GPS_BEACON", "HEARTBEAT")) for (own in listOf(true, false)) {
            val beacon = gps.copy(type = type, payload = "192.168.1.23")
            val out = RelayLocationPolicy.filter(beacon, LocationShareMode.EXACT, own, isPublicRoom = true)
            assertEquals("MESH_HEARTBEAT", out.payload)
            assertEquals("192.168.1.23", RelayLocationPolicy.filter(beacon, LocationShareMode.EXACT, own, false).payload)
        }
    }

    @Test
    fun `this phone signs its beacon again after the IP is taken out`() {
        val vm = MeshViewModel(ApplicationProvider.getApplicationContext<Application>())
        vm._uiState.update { it.copy(meshPassphrase = TacticalE2eeManager.APP_WIDE_CHANNEL_KEY) }
        val own = SignedMeshPacketGuard.signPacketHeader(
            gps.copy(srcNodeId = vm.uiState.value.localNodeId, payload = "10.0.0.7"), vm.prefs.ecPrivateKey
        )
        val json = vm.meshNetworkService.buildChannelJson(own)
        assertEquals("MESH_HEARTBEAT", json.getString("payload"))
        val sent = own.copy(payload = json.getString("payload"), headerSig = json.getString("sig"))
        assertTrue(SignedMeshPacketGuard.verifyPacketHeader(sent, vm.prefs.ecPublicKey))
    }

    @Test
    fun `map tile requests and tiles never go to the internet room`() {
        val vm = MeshViewModel(ApplicationProvider.getApplicationContext<Application>())
        vm._uiState.update { it.copy(isInternetEnabled = true) }
        val sent = java.util.concurrent.CopyOnWriteArrayList<SendProbe.Sent>()
        SendProbe.listener = { sent += it }
        try {
            for (type in listOf("TILE_REQ", "MAP_TILE_SYNC", "CHAT")) {
                vm.meshNetworkService.broadcastPacket(chat("""{"z":15,"x":18530,"y":12630}""").copy(type = type, packetId = "p_$type"))
            }
            val room = sent.filter { it.link == SendProbe.Link.ROOM }
            assertEquals(1, room.size)
            assertTrue(room.single().text.contains("p_CHAT"))
        } finally {
            SendProbe.listener = null
        }
    }

    @Test
    fun `this phone's sharing mode does not change a position it passes on`() {
        val vm = MeshViewModel(ApplicationProvider.getApplicationContext<Application>())
        for (mode in listOf(LocationShareMode.OFF, LocationShareMode.COARSE)) {
            vm._uiState.update { it.copy(locationShareMode = mode) }
            for (other in listOf(gps.copy(hops = 1), gps.copy(hops = 1, sourceTransport = "WEB PORTAL"))) {
                val out = vm.buildOutgoingPacket(other)
                assertEquals(listOf(other.lat, other.lng, other.accuracy, other.altitude), listOf(out.lat, out.lng, out.accuracy, out.altitude))
            }
        }
        val own = vm.buildOutgoingPacket(gps.copy(srcNodeId = vm.uiState.value.localNodeId))
        assertEquals(37.98, own.lat!!, 1e-9)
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
        val vm = testPhone(ApplicationProvider.getApplicationContext<Application>())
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

    private fun checkIn(mode: LocationShareMode, public: Boolean = false, lat: Double? = 37.983812, lng: Double? = 23.727539) =
        RelayLocationPolicy.checkInPositionText(lat, lng, mode, isPublicRoom = public)

    @Test
    fun `check-in text hides the position when sharing is off or the room is public`() {
        assertEquals("Location not shared", checkIn(LocationShareMode.OFF))
        assertEquals("Location not shared", checkIn(LocationShareMode.OFF, lat = null, lng = null))
        for (mode in LocationShareMode.entries) {
            assertEquals("Location not shared", checkIn(mode, public = true))
            assertEquals("Location not shared", checkIn(mode, public = true, lat = 0.0, lng = 0.0))
        }
    }

    @Test
    fun `check-in text says pending without a fix`() {
        for (mode in listOf(LocationShareMode.COARSE, LocationShareMode.EXACT)) {
            assertEquals("GPS pending", checkIn(mode, lat = null, lng = null))
            assertEquals("GPS pending", checkIn(mode, lat = null))
            assertEquals("GPS pending", checkIn(mode, lng = null))
            assertEquals("GPS pending", checkIn(mode, lat = 0.0, lng = 0.0))
        }
    }

    @Test
    fun `check-in text follows the mode`() {
        assertEquals("GPS 37.98, 23.73", checkIn(LocationShareMode.COARSE))
        assertEquals("GPS 37.9838, 23.7275", checkIn(LocationShareMode.EXACT))
    }

    @Test
    fun `check-in text uses decimal points in a comma language`() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale("el", "GR"))
            assertEquals("GPS 37.98, 23.73", checkIn(LocationShareMode.COARSE))
            assertEquals("GPS 37.9838, 23.7275", checkIn(LocationShareMode.EXACT))
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun `public room means the app-wide key or no usable key`() {
        for (pass in listOf(TacticalE2eeManager.APP_WIDE_CHANNEL_KEY, " ${TacticalE2eeManager.APP_WIDE_CHANNEL_KEY} ", "", "short")) {
            assertTrue(pass, RelayLocationPolicy.isPublicRoom(pass))
        }
        assertFalse(RelayLocationPolicy.isPublicRoom(privateKey))
    }

    private fun sentCheckIn(vm: MeshViewModel, marker: String): String =
        vm.persistentChatManager.getPacketsForThread("channel_primary").first { marker in it.content }.content

    @Test
    fun `I am safe message has no position when sharing is off`() {
        val vm = viewModel(LocationShareMode.OFF, privateKey)
        vm.sendImSafeCheckIn()
        val msg = sentCheckIn(vm, "I AM SAFE")
        assertFalse(msg, msg.contains("37.98"))
        assertTrue(msg, msg.contains("• Location not shared • Battery"))
    }

    private fun checkInTexts(passphrase: String, internet: Boolean): List<String> {
        val vm = viewModel(LocationShareMode.EXACT, passphrase)
        vm._uiState.update { it.copy(isInternetEnabled = internet) }
        vm.sendImSafeCheckIn()
        return listOf(sentCheckIn(vm, "I AM SAFE"), vm.buildAutoCheckInPacket(vm._uiState.value, 5).payload)
    }

    @Test
    fun `check-ins on the public key hide the position, online or off-grid`() {
        DevicePreferences.testRelayUrl = "http://127.0.0.1:1"
        try {
            for (internet in listOf(false, true)) {
                for (msg in checkInTexts(TacticalE2eeManager.APP_WIDE_CHANNEL_KEY, internet)) {
                    assertFalse(msg, msg.contains("37.98"))
                    assertTrue(msg, msg.contains("Location not shared"))
                }
            }
        } finally {
            DevicePreferences.testRelayUrl = null
        }
    }

    @Test
    fun `check-ins on a private key carry the position`() {
        for (msg in checkInTexts(privateKey, internet = false)) {
            assertTrue(msg, msg.contains("GPS 37.9838, 23.7275"))
        }
    }

    @Test
    fun `auto check-in keeps the position fields for nearby radios`() {
        val vm = viewModel(LocationShareMode.EXACT, TacticalE2eeManager.APP_WIDE_CHANNEL_KEY)
        val packet = vm.buildAutoCheckInPacket(vm._uiState.value, 5)
        assertEquals(37.983812, packet.lat!!, 1e-9)
        assertEquals(23.727539, packet.lng!!, 1e-9)
    }
}
