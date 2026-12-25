// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.model.PacketType
import com.kostadinosk.pulsemesh.service.ConnectionDoctor
import com.kostadinosk.pulsemesh.service.SignedMeshPacketGuard
import com.kostadinosk.pulsemesh.service.SosLocation
import com.kostadinosk.pulsemesh.service.WebSubmittedPacket
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import com.kostadinosk.pulsemesh.viewmodel.MeshViewModel
import java.util.Locale
import kotlinx.coroutines.flow.update
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows

/** The SOS signature covers the payload text but not lat/lng, so the pin must come from the text. */
@RunWith(RobolectricTestRunner::class)
class SosLocationTest {

    private val athens = 37.9838 to 23.7275

    /** The SOS text exactly as 2.4.9 builds it. */
    private fun sosText(
        coord: String,
        callsign: String = "Alpha",
        ice: String = ""
    ) = "MAYDAY: EMERGENCY SOS BEACON TRIGGERED BY $callsign (0xCAFE) @ $coord$ice"

    @Before
    fun setUp() {
        ConnectionDoctor.resetForTest()
        val app = ApplicationProvider.getApplicationContext<Application>()
        app.getSharedPreferences("pulsemesh_production_v11", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun `label writes four decimals with a degree sign`() {
        assertEquals("37.9838°, 23.7275°", SosLocation.label(37.983812, 23.727539))
    }

    @Test
    fun `label keeps dot decimals on a Greek phone`() {
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale("el", "GR"))
            assertEquals("37.9838°, 23.7275°", SosLocation.label(37.983812, 23.727539))
        } finally {
            Locale.setDefault(before)
        }
    }

    @Test
    fun `parse reads the position from the signed text`() {
        assertEquals(athens, SosLocation.parse("MAYDAY: ... (0xAB) @ 37.9838°, 23.7275° | ICE [Blood: A+]"))
        assertEquals(-33.8688 to 151.2093, SosLocation.parse("x @ -33.8688°, 151.2093°"))
        assertEquals(athens, SosLocation.parse(sosText("37.9838°, 23.7275°")))
        assertEquals(athens, SosLocation.parse(sosText("37.9838°, 23.7275°", ice = " | ICE [Blood: A+; Med: none]")))
    }

    @Test
    fun `parse returns null for no fix, out of range, zero and odd text`() {
        listOf(
            "x @ NO GPS LOCK",
            "x @ 95.0000°, 10.0000°",
            "x @ 10.0000°, 181.0000°",
            "x @ 0.0000°, 0.0000°",
            "x @ -0.0000°, 0.0000°",
            "x @ 37,9838°, 23,7275°",
            "x @ °, °",
            "x @ 1e3°, 2°",
            "x @ ٣٧.٩٨٣٨°, ٢٣.٧٢٧٥°",
            "x 37.9838°, 23.7275°",
            "",
            " | ICE [@ 1.0000°, 1.0000°]"
        ).forEach { assertNull(it, SosLocation.parse(it)) }
    }

    @Test
    fun `typed callsign and medical notes cannot move the position`() {
        val fake = "@ 10.0000°, 10.0000°"
        assertEquals(athens, SosLocation.parse(sosText("37.9838°, 23.7275°", callsign = fake)))
        assertEquals(
            athens,
            SosLocation.parse(sosText("37.9838°, 23.7275°", ice = " | ICE [Med: @ 1.0000°, 1.0000°]"))
        )
        assertNull(SosLocation.parse(sosText("NO GPS LOCK", callsign = fake)))
        assertNull(SosLocation.parse(sosText("NO GPS LOCK", ice = " | ICE [Med: @ 1.0000°, 1.0000°]")))
    }

    private fun idle() = Shadows.shadowOf(Looper.getMainLooper()).idle()

    private fun newViewModel() = MeshViewModel(ApplicationProvider.getApplicationContext<Application>())

    private fun receiveSos(vm: MeshViewModel, payload: String, lat: Double?, lng: Double?) {
        val kp = TacticalE2eeManager.generateKeyPair()
        val signed = SignedMeshPacketGuard.signPacketHeader(
            WireMeshPacket(
                packetId = "sos_c_1",
                srcNodeId = "0xCAFE",
                srcCallsign = "Alpha",
                dstNodeId = "ALL",
                type = "SOS",
                payload = payload,
                senderPubKey = kp.publicKeyBase64
            ),
            kp.privateKeyBase64
        )
        // A relaying phone can change lat/lng without breaking the signature.
        vm.handleIncomingPacket(signed.copy(lat = lat, lng = lng, accuracy = 3f, altitude = 900.0))
        idle()
    }

    private fun assertPinAt(vm: MeshViewModel, pos: Pair<Double, Double>) {
        val state = vm.uiState.value
        val pin = state.waypoints.single { it.id == "SOS-CAFE" }
        assertEquals(pos, pin.latitude to pin.longitude)
        val node = state.nodes.single { it.id == "0xCAFE" }
        assertEquals(pos, node.latitude to node.longitude)
        assertTrue(state.incomingSosAlert.contains("Alpha"))
    }

    private fun assertAlarmWithoutPin(vm: MeshViewModel) {
        val state = vm.uiState.value
        assertTrue(state.incomingSosAlert.contains("Alpha"))
        assertTrue(state.waypoints.none { it.id == "SOS-CAFE" })
        val node = state.nodes.single { it.id == "0xCAFE" }
        assertEquals(0.0 to 0.0, node.latitude to node.longitude)
    }

    @Test
    fun `a relay that moves lat and lng cannot move the pin`() {
        val vm = newViewModel()
        vm._uiState.update {
            it.copy(geofenceEnabled = true, geofenceLat = athens.first, geofenceLng = athens.second, geofenceRadiusMeters = 500)
        }
        receiveSos(vm, sosText("37.9838°, 23.7275°"), 0.5, 0.5)
        assertPinAt(vm, athens)
        assertEquals("", vm.uiState.value.geofenceAlertMessage)
    }

    @Test
    fun `a sender with location sharing off still gets a pin from the text`() {
        val vm = newViewModel()
        receiveSos(vm, sosText("37.9838°, 23.7275°"), 0.0, 0.0)
        assertPinAt(vm, athens)
    }

    @Test
    fun `an SOS without a GPS lock alarms with no pin even when fields are set`() {
        val vm = newViewModel()
        receiveSos(vm, sosText("NO GPS LOCK"), 37.98, 23.72)
        assertAlarmWithoutPin(vm)
    }

    private fun sendWebSos(vm: MeshViewModel, lat: Double?, lng: Double?) {
        vm.handleWebSubmittedPacket(
            WebSubmittedPacket(
                packetId = "web_sos_1",
                clientNodeId = "0xD00D",
                callsign = "Webby",
                publicKeyBase64 = "",
                threadId = "channel_primary",
                dstNodeId = "ALL",
                type = "SOS",
                text = "HELP",
                payload = "",
                lat = lat,
                lng = lng,
                waypointTitle = "",
                waypointType = "RALLY",
                waypointLat = null,
                waypointLng = null
            )
        )
        idle()
    }

    private fun webSosContent(vm: MeshViewModel) =
        vm.uiState.value.packets.first { it.type == PacketType.SOS && it.id == "web_sos_1" }.content

    @Test
    fun `web portal SOS writes its position into the signed text`() {
        val vm = newViewModel()
        sendWebSos(vm, 37.983812, 23.727539)
        assertEquals("HELP @ 37.9838°, 23.7275°", webSosContent(vm))
        assertEquals("HELP @ 37.9838°, 23.7275°", vm.uiState.value.incomingSosAlert)
    }

    @Test
    fun `web portal SOS without a position keeps its text`() {
        listOf<Pair<Double?, Double?>>(null to null, 37.98 to null, 0.0 to 0.0).forEach { (lat, lng) ->
            val vm = newViewModel()
            sendWebSos(vm, lat, lng)
            assertEquals("HELP", vm.uiState.value.incomingSosAlert)
        }
    }
}
