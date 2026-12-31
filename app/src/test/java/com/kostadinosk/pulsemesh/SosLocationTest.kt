// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.model.LocationShareMode
import com.kostadinosk.pulsemesh.model.PacketType
import com.kostadinosk.pulsemesh.service.BleL2capTransport
import com.kostadinosk.pulsemesh.service.CallSignalingState
import com.kostadinosk.pulsemesh.service.CompactMeshProtocol
import com.kostadinosk.pulsemesh.service.ConnectionDoctor
import com.kostadinosk.pulsemesh.service.SignedMeshPacketGuard
import com.kostadinosk.pulsemesh.service.SosLocation
import com.kostadinosk.pulsemesh.service.WebSubmittedPacket
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import com.kostadinosk.pulsemesh.service.packetCopyKey
import com.kostadinosk.pulsemesh.viewmodel.MeshViewModel
import com.kostadinosk.pulsemesh.viewmodel.bridgedPresenceCopy
import com.kostadinosk.pulsemesh.viewmodel.buildIncomingContext
import com.kostadinosk.pulsemesh.viewmodel.buildOutgoingPacket
import com.kostadinosk.pulsemesh.viewmodel.endPortalSos
import java.util.Locale
import kotlinx.coroutines.flow.update
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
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

    @After
    fun stopPhones() = stopTestPhones()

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

    private fun newViewModel() = testPhone(ApplicationProvider.getApplicationContext<Application>())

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
        val expected = "SOS from Webby via ${vm.uiState.value.operatorCallsign}: HELP @ 37.9838°, 23.7275°"
        assertEquals(expected, webSosContent(vm))
        assertEquals(expected, vm.uiState.value.incomingSosAlert)
    }

    @Test
    fun `web portal SOS without a position says so`() {
        listOf<Pair<Double?, Double?>>(null to null, 37.98 to null, 0.0 to 0.0).forEach { (lat, lng) ->
            val vm = newViewModel()
            sendWebSos(vm, lat, lng)
            val expected = "SOS from Webby via ${vm.uiState.value.operatorCallsign}: HELP @ NO GPS LOCK"
            assertEquals(expected, vm.uiState.value.incomingSosAlert)
        }
    }

    // --- Every radio path ---

    private val senderKeys by lazy { TacticalE2eeManager.generateKeyPair() }

    private fun signed(
        type: String = "SOS",
        payload: String = sosText("37.9838°, 23.7275°"),
        id: String = "sos_c_1",
        dst: String = "ALL"
    ): WireMeshPacket = SignedMeshPacketGuard.signPacketHeader(
        WireMeshPacket(
            packetId = id,
            srcNodeId = "0xCAFE",
            srcCallsign = "Alpha",
            dstNodeId = dst,
            type = type,
            payload = payload,
            senderPubKey = senderKeys.publicKeyBase64
        ),
        senderKeys.privateKeyBase64
    )

    /** The three places a transport tells the map about a peer before any signature check. */
    private val radios: List<Pair<String, (MeshViewModel, WireMeshPacket) -> Unit>> = listOf(
        "BLE GATT" to { vm, p ->
            val line = vm.offGridBleEngine.packetToJson(p)
            vm.offGridBleEngine.handleIncomingGattPayload("$line\n".toByteArray(Charsets.UTF_8), null)
        },
        "BLE L2CAP" to { vm, p -> vm.offGridBleEngine.handleIncomingL2capLine(vm.offGridBleEngine.packetToJson(p), null) },
        "Wi-Fi" to { vm, p -> vm.autoHotspotNegotiator.handleIncomingJsonLine(CompactMeshProtocol.toCanonicalJson(p), "") }
    )

    private fun marker(vm: MeshViewModel) = vm.peersBackingMap["CAFE"]?.let { it.latitude to it.longitude }

    @Test
    fun `no radio moves the sender marker from SOS coordinate fields`() {
        radios.forEach { (name, deliver) ->
            listOf("SOS", " sos ").forEach { type ->
                val vm = newViewModel()
                val unsigned = WireMeshPacket(
                    packetId = "forged_$name", srcNodeId = "0xCAFE", srcCallsign = "Alpha", dstNodeId = "ALL",
                    type = type, payload = sosText("NO GPS LOCK"), lat = 0.5, lng = 0.5
                )
                deliver(vm, unsigned)
                idle()
                assertEquals("$name unsigned '$type'", 0.0 to 0.0, marker(vm))
            }
        }
    }

    @Test
    fun `a tampered copy of a real SOS cannot move the marker on any radio`() {
        radios.forEach { (name, deliver) ->
            val vm = newViewModel()
            val real = signed()
            deliver(vm, real)
            idle()
            deliver(vm, real.copy(lat = 0.5, lng = 0.5))
            idle()
            assertEquals("$name marker", athens, marker(vm))
        }
    }

    @Test
    fun `a relayed SOS does not pick up the relay phone's altitude or accuracy`() {
        val vm = newViewModel()
        vm.setManualGpsLocation(40.0, 22.0)
        vm._uiState.update { it.copy(locationShareMode = LocationShareMode.EXACT, barometricAltitudeMeters = 123.0) }
        val relayed = signed().copy(lat = athens.first, lng = athens.second, hops = 1)

        val out = vm.buildOutgoingPacket(relayed)
        assertEquals(athens, out.lat to out.lng)
        assertNull(out.altitude)
        assertNull(out.accuracy)

        val own = vm.buildOutgoingPacket(
            relayed.copy(srcNodeId = vm.uiState.value.localNodeId, headerSig = "", srcEphemeralId = "")
        )
        assertEquals(123.0, own.altitude!!, 0.0)
        assertNotNull(own.accuracy)
    }

    // --- Plain JSON over Wi-Fi / hotspot ---

    private fun receiveJson(vm: MeshViewModel, json: String) {
        vm.handleIncomingRawJson(json, "HOTSPOT WIFI", null)
        idle()
    }

    @Test
    fun `a signed SOS sent as plain JSON alarms and pins`() {
        val vm = newViewModel()
        receiveJson(vm, CompactMeshProtocol.toCanonicalJson(signed().copy(lat = 0.5, lng = 0.5)))
        assertPinAt(vm, athens)
    }

    @Test
    fun `plain JSON SOS with a changed payload or no signature is refused`() {
        val real = signed()
        listOf(
            real.copy(payload = sosText("10.0000°, 10.0000°")),
            real.copy(headerSig = "")
        ).forEach { bad ->
            val vm = newViewModel()
            receiveJson(vm, CompactMeshProtocol.toCanonicalJson(bad))
            assertEquals("", vm.uiState.value.incomingSosAlert)
            assertTrue(vm.uiState.value.waypoints.none { it.id == "SOS-CAFE" })
        }
    }

    @Test
    fun `a signed call ring sent as plain JSON is accepted`() {
        val vm = newViewModel()
        val ring = signed(type = "CALL_RING", payload = "RING", id = "call_c_1", dst = "ALL")
        receiveJson(vm, CompactMeshProtocol.toCanonicalJson(ring))
        assertEquals(CallSignalingState.RINGING_INCOMING, vm.uiState.value.callState)
    }

    // --- Pins and types ---

    private fun receiveWaypoint(vm: MeshViewModel, wpId: String, lat: Double, lng: Double) {
        val json = org.json.JSONObject().apply {
            put("id", wpId)
            put("title", "Pin")
            put("type", "RALLY")
            put("lat", lat)
            put("lon", lng)
        }.toString()
        vm.handleIncomingPacket(
            WireMeshPacket(
                packetId = "wp_${wpId.trim()}_$lat", srcNodeId = "0xBAD1", srcCallsign = "Mallory",
                dstNodeId = "ALL", type = "WAYPOINT", payload = json
            )
        )
        idle()
    }

    @Test
    fun `an unsigned waypoint cannot take over an SOS pin`() {
        val vm = newViewModel()
        vm.handleIncomingPacket(signed())
        idle()
        listOf("SOS-CAFE", " sos-cafe ", "Sos-CAFE").forEachIndexed { i, id ->
            receiveWaypoint(vm, id, 1.0 + i, 1.0)
        }
        assertPinAt(vm, athens)
        assertEquals(1, vm.uiState.value.waypoints.count { it.id.trim().equals("SOS-CAFE", ignoreCase = true) })
        assertTrue(vm.uiState.value.packets.none { it.type == PacketType.WAYPOINT })

        receiveWaypoint(vm, "WP-12", 2.0, 3.0)
        val pin = vm.uiState.value.waypoints.single { it.id == "WP-12" }
        assertEquals(2.0 to 3.0, pin.latitude to pin.longitude)
    }

    @Test
    fun `an SOS with a padded or lower case type alarms once with the signed pin`() {
        listOf("SOS ", "sos", " Sos").forEach { type ->
            val vm = newViewModel()
            val real = signed()
            vm.handleIncomingPacket(real.copy(type = type, lat = 0.5, lng = 0.5))
            idle()
            vm.handleIncomingPacket(real)
            idle()
            assertPinAt(vm, athens)
            assertEquals(type, 1, vm.uiState.value.packets.count { it.type == PacketType.SOS })
        }
    }

    @Test
    fun `padding the type does not let a stale ring through`() {
        val vm = newViewModel()
        val old = SignedMeshPacketGuard.signPacketHeader(
            signed(type = "CALL_RING", payload = "RING", id = "call_old", dst = "ALL")
                .copy(timestamp = System.currentTimeMillis() - 3_600_000L, headerSig = ""),
            senderKeys.privateKeyBase64
        )
        vm.handleIncomingPacket(old.copy(type = "CALL_RING "))
        idle()
        assertEquals(CallSignalingState.IDLE, vm.uiState.value.callState)
    }

    // --- SOS clear ---

    private val otherKeys by lazy { TacticalE2eeManager.generateKeyPair() }

    /** A second phone, which may copy the first one's callsign. */
    private fun fromOther(type: String, payload: String, id: String, callsign: String = "Alpha") =
        SignedMeshPacketGuard.signPacketHeader(
            WireMeshPacket(
                packetId = id,
                srcNodeId = "0xBEEF",
                srcCallsign = callsign,
                dstNodeId = "ALL",
                type = type,
                payload = payload,
                senderPubKey = otherKeys.publicKeyBase64
            ),
            otherKeys.privateKeyBase64
        )

    private fun clear() = signed(type = "SOS_CLEAR", payload = "SOS CLEARED by Alpha (0xCAFE)", id = "clr_1")

    private fun deliver(vm: MeshViewModel, packet: WireMeshPacket) {
        vm.handleIncomingPacket(packet)
        idle()
    }

    private fun pins(vm: MeshViewModel) = vm.uiState.value.waypoints.map { it.id }.filter { it.startsWith("SOS-") }

    @Test
    fun `an unsigned or tampered clear leaves the pin and the alarm`() {
        val sos = signed()
        val real = clear()
        listOf(
            real.copy(headerSig = ""),
            real.copy(headerSig = "", type = " sos_clear "),
            real.copy(headerSig = "", sourceTransport = "WEB PORTAL"),
            real.copy(payload = "SOS CLEARED by Alpha"),
            real.copy(timestamp = real.timestamp + 1)
        ).forEach { forged ->
            val vm = newViewModel()
            deliver(vm, sos)
            deliver(vm, forged)
            assertPinAt(vm, athens)
            // A refused copy must not use up the packet ID of the real clear.
            deliver(vm, real)
            assertEquals(emptyList<String>(), pins(vm))
        }
    }

    @Test
    fun `a signed clear from the same phone removes the pin and the alarm`() {
        val vm = newViewModel()
        deliver(vm, signed())
        deliver(vm, clear())
        assertEquals(emptyList<String>(), pins(vm))
        assertEquals("", vm.uiState.value.incomingSosAlert)
    }

    @Test
    fun `another phone with the same callsign cannot clear an SOS`() {
        val vm = newViewModel()
        deliver(vm, signed())
        deliver(vm, fromOther("SOS_CLEAR", "SOS CLEARED by Alpha (0xCAFE)", "clr_other"))
        assertPinAt(vm, athens)
    }

    @Test
    fun `one of two active SOS can clear without touching the other`() {
        val vm = newViewModel()
        deliver(vm, signed())
        // The second SOS is on the banner and names the first phone in its notes.
        deliver(vm, fromOther("SOS", sosText("40.0000°, 22.0000°", ice = " | ICE [Med: with Alpha (0xCAFE)]"), "sos_b", "Bravo"))
        val banner = vm.uiState.value.incomingSosAlert
        deliver(vm, clear())
        assertEquals(listOf("SOS-BEEF"), pins(vm))
        assertEquals(banner, vm.uiState.value.incomingSosAlert)
    }

    @Test
    fun `clearing from the web portal still works on the host phone`() {
        val vm = newViewModel()
        sendWebSos(vm, 37.983812, 23.727539)
        vm.handleWebSubmittedPacket(
            WebSubmittedPacket(
                packetId = "web_clr_1", clientNodeId = "0xD00D", callsign = "Webby", publicKeyBase64 = "",
                threadId = "channel_primary", dstNodeId = "ALL", type = "SOS_CLEAR", text = "", payload = "",
                lat = null, lng = null, waypointTitle = "", waypointType = "RALLY", waypointLat = null, waypointLng = null
            )
        )
        idle()
        assertEquals("", vm.uiState.value.incomingSosAlert)
    }

    // --- Web portal clear ---

    private fun sendWebClear(vm: MeshViewModel, clientNodeId: String) {
        vm.handleWebSubmittedPacket(
            WebSubmittedPacket(
                packetId = "web_clr_$clientNodeId", clientNodeId = clientNodeId, callsign = "Alpha", publicKeyBase64 = "",
                threadId = "channel_primary", dstNodeId = "ALL", type = "SOS_CLEAR", text = "", payload = "",
                lat = null, lng = null, waypointTitle = "", waypointType = "RALLY", waypointLat = null, waypointLng = null
            )
        )
        idle()
    }

    @Test
    fun `a browser claiming a radio node's ID cannot clear its SOS`() {
        val vm = newViewModel()
        deliver(vm, signed())
        sendWebClear(vm, "0xCAFE")
        assertPinAt(vm, athens)
    }

    @Test
    fun `a radio SOS takes the banner back from a portal SOS with the same node ID`() {
        val vm = newViewModel()
        vm.handleWebSubmittedPacket(
            WebSubmittedPacket(
                packetId = "web_sos_cafe", clientNodeId = "0xCAFE", callsign = "Alpha", publicKeyBase64 = "",
                threadId = "channel_primary", dstNodeId = "ALL", type = "SOS", text = "HELP", payload = "",
                lat = null, lng = null, waypointTitle = "", waypointType = "RALLY", waypointLat = null, waypointLng = null
            )
        )
        idle()
        deliver(vm, signed())
        sendWebClear(vm, "0xCAFE")
        assertPinAt(vm, athens)
    }

    @Test
    fun `a radio clear does not remove a portal SOS banner`() {
        val vm = newViewModel()
        vm.handleWebSubmittedPacket(
            WebSubmittedPacket(
                packetId = "web_sos_cafe", clientNodeId = "0xCAFE", callsign = "Alpha", publicKeyBase64 = "",
                threadId = "channel_primary", dstNodeId = "ALL", type = "SOS", text = "HELP", payload = "",
                lat = null, lng = null, waypointTitle = "", waypointType = "RALLY", waypointLat = null, waypointLng = null
            )
        )
        idle()
        val portal = vm.uiState.value.incomingSosAlert
        deliver(vm, clear())
        assertEquals(portal, vm.uiState.value.incomingSosAlert)
    }

    // --- Signatures survive every path ---

    private val longNote = " | ICE [Med: " + "Αλλεργία στην πενικιλίνη. ".repeat(23) + "]"

    private fun longSos() = signed(payload = sosText("37.9838°, 23.7275°", ice = longNote))

    private fun assertSignatureValid(p: WireMeshPacket) =
        assertTrue("signature", SignedMeshPacketGuard.verifyPacketHeader(p, senderKeys.publicKeyBase64))

    /** Feeds [line] to the real GATT reassembler in [size] byte pieces, as a small-MTU link would. */
    private fun receiveGattChunks(vm: MeshViewModel, line: String, size: Int) {
        val bytes = "\n$line\n".toByteArray(Charsets.UTF_8)
        for (from in bytes.indices step size) {
            vm.offGridBleEngine.handleIncomingGattPayload(bytes.copyOfRange(from, minOf(from + size, bytes.size)), null)
        }
        idle()
    }

    @Test
    fun `a long SOS with Greek medical notes survives chunked GATT`() {
        listOf(20, 182, 509).forEach { size ->
            val vm = newViewModel()
            val sos = longSos()
            assertTrue(sos.payload.length > 600)
            receiveGattChunks(vm, vm.offGridBleEngine.gattWireLine(sos, useCompactBinary = false), size)
            assertPinAt(vm, athens)
            assertTrue("chunk size $size", vm.uiState.value.incomingSosAlert.contains(longNote))
        }
    }

    @Test
    fun `a signed packet is never put on GATT in the compact format`() {
        val vm = newViewModel()
        val ring = signed(type = "CALL_RING", payload = "RING", id = "call_c_2", dst = "0xBEEF")
        listOf(longSos(), ring).forEach { p ->
            val line = vm.offGridBleEngine.gattWireLine(p, useCompactBinary = true)
            assertSignatureValid(CompactMeshProtocol.decodeLineAuto(line)!!)
        }
        val chat = ring.copy(type = "CHAT", headerSig = "")
        assertTrue(CompactMeshProtocol.isCompactLine(vm.offGridBleEngine.gattWireLine(chat, useCompactBinary = true)))
    }

    /** An authenticated, connected L2CAP channel whose output can be read. */
    private fun fakeL2capChannel(vm: MeshViewModel): java.io.ByteArrayOutputStream {
        val sink = java.io.ByteArrayOutputStream()
        @Suppress("DEPRECATION")
        val socket = android.bluetooth.BluetoothAdapter.getDefaultAdapter()
            .getRemoteDevice("AA:BB:CC:DD:EE:FF")
            .createRfcommSocketToServiceRecord(java.util.UUID.randomUUID())
        socket.connect()
        // The shadow's pipe is small, so drain it as it fills.
        val written = Shadows.shadowOf(socket).outputStreamSink
        kotlin.concurrent.thread(isDaemon = true) {
            val buffer = ByteArray(512)
            runCatching {
                while (true) {
                    val n = written.read(buffer)
                    if (n < 0) break
                    synchronized(sink) { sink.write(buffer, 0, n) }
                }
            }
        }
        val transport = vm.offGridBleEngine.l2capTransport
        val stateClass = Class.forName(transport.javaClass.name + "\$ChannelState")
        val constructor = stateClass.declaredConstructors.first { it.parameterCount == 4 }
        constructor.isAccessible = true
        val channels = transport.javaClass.getDeclaredField("activeChannels").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        (channels.get(transport) as MutableMap<String, Any>)["AA:BB"] = constructor.newInstance(socket, true, "", 0)
        return sink
    }

    @Test
    fun `a signed packet is never put on L2CAP`() {
        val vm = newViewModel()
        val sink = fakeL2capChannel(vm)
        assertEquals(false, vm.offGridBleEngine.sendOverL2cap(longSos()))
        Thread.sleep(200)
        assertEquals(0, sink.size())

        // The long SOS goes to GATT instead; an unsigned chat behind it still uses compact on L2CAP.
        vm.offGridBleEngine.broadcastPacketChunked(longSos())
        vm.offGridBleEngine.broadcastPacketChunked(
            WireMeshPacket(packetId = "chat_1", srcNodeId = "0xCAFE", srcCallsign = "Alpha", dstNodeId = "ALL", type = "CHAT", payload = "hi")
        )
        val deadline = System.currentTimeMillis() + 5_000
        while (sink.size() == 0 && System.currentTimeMillis() < deadline) Thread.sleep(20)
        Thread.sleep(300)
        val input = synchronized(sink) { sink.toByteArray() }.inputStream()
        val types = generateSequence { if (input.available() > 0) BleL2capTransport.readLengthPrefixedFrame(input) else null }
            .map { CompactMeshProtocol.decodeCompact(it.payload)!!.type }
            .toList()
        assertTrue("$types", types.isNotEmpty() && types.all { it == "CHAT" })
    }

    @Test
    fun `a signed packet goes over Wi-Fi as JSON even when compact is asked for`() {
        val vm = newViewModel()
        val sink = java.io.ByteArrayOutputStream()
        val socket = object : java.net.Socket() {
            override fun getOutputStream(): java.io.OutputStream = sink
        }
        val field = vm.autoHotspotNegotiator.javaClass.getDeclaredField("activeTcpSockets").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        (field.get(vm.autoHotspotNegotiator) as MutableCollection<java.net.Socket>).add(socket)
        vm.autoHotspotNegotiator.sendCompactPacket(longSos(), useCompactBinary = true)
        val deadline = System.currentTimeMillis() + 5_000
        while (!sink.toString("UTF-8").contains("sos_c_1\"") && System.currentTimeMillis() < deadline) Thread.sleep(20)
        val line = sink.toString("UTF-8").lines().first { it.contains("sos_c_1") }
        assertSignatureValid(CompactMeshProtocol.decodeLineAuto(line)!!)
    }

    @Test
    fun `a stored courier bundle keeps its signature`() {
        val vm = newViewModel()
        vm.dtnController.enqueue(signed())
        assertSignatureValid(vm.dtnController.activeBundles().single { it.packetId == "sos_c_1" })
    }

    // --- Internet bridge ---

    @Test
    fun `a bridged beacon is accepted under its new packet ID`() {
        val beacon = signed(type = "GPS_BEACON", payload = "10.0.0.2", id = "ping_1").copy(lat = 40.0, lng = 22.0)
        listOf(false, true).forEach { fromInternet ->
            val bridged = bridgedPresenceCopy(beacon, fromInternet, "CAFE", System.currentTimeMillis())
            val vm = newViewModel()
            deliver(vm, bridged)
            assertEquals(40.0 to 22.0, marker(vm))
        }
    }

    // --- Which types may lose their signature ---

    @Test
    fun `a signed GPS beacon goes over L2CAP and the receiver accepts it`() {
        val sender = newViewModel()
        val sink = fakeL2capChannel(sender)
        val beacon = signed(type = "GPS_BEACON", payload = "10.0.0.2", id = "ping_2").copy(lat = 40.0, lng = 22.0)
        assertTrue(sender.offGridBleEngine.sendOverL2cap(beacon))
        val deadline = System.currentTimeMillis() + 5_000
        while (synchronized(sink) { sink.size() } == 0 && System.currentTimeMillis() < deadline) Thread.sleep(20)
        Thread.sleep(200)
        val frame = BleL2capTransport.readLengthPrefixedFrame(synchronized(sink) { sink.toByteArray() }.inputStream())!!

        val receiver = newViewModel()
        deliver(receiver, CompactMeshProtocol.decodeCompact(frame.payload, "BLE L2CAP (PMB2)")!!)
        assertEquals(40.0 to 22.0, marker(receiver))
    }

    @Test
    fun `every type a receiver refuses unsigned keeps its signature on the wire`() {
        val vm = newViewModel()
        val refused = SignedMeshPacketGuard.CRITICAL_SIGNED_TYPES.filter { type ->
            val packet = signed(type = type, payload = "x", id = "id_$type", dst = vm.uiState.value.localNodeId)
            val isRefused = vm.buildIncomingContext(packet.copy(headerSig = "")) == null
            val line = vm.offGridBleEngine.gattWireLine(packet, useCompactBinary = true)
            // 2.5.0 signs its group invitation, and the signature must arrive. Only the unsigned one of 2.4.9 passes
            // this far, and its handler decides whether it rings.
            val needsSignature = isRefused || type == "GROUP_CALL_INVITE"
            assertEquals(type, needsSignature, !CompactMeshProtocol.isCompactLine(line))
            if (needsSignature) assertSignatureValid(CompactMeshProtocol.decodeLineAuto(line)!!)
            isRefused
        }
        assertEquals(
            setOf("SOS", "SOS_CLEAR") + SignedMeshPacketGuard.SIGNATURE_REQUIRED_CALL_TYPES - "GROUP_CALL_INVITE",
            refused.toSet()
        )
    }

    // --- GATT receive buffer ---

    private fun gattBufferedBytes(vm: MeshViewModel): Int {
        val field = vm.offGridBleEngine.javaClass.getDeclaredField("gattRxBuffers").apply { isAccessible = true }
        return (field.get(vm.offGridBleEngine) as Map<*, *>).values.sumOf { (it as java.io.ByteArrayOutputStream).size() }
    }

    @Test
    fun `a peer that never sends a newline cannot grow the buffer without bound`() {
        val vm = newViewModel()
        val chunk = ByteArray(512) { 'a'.code.toByte() }
        repeat(200) { vm.offGridBleEngine.handleIncomingGattPayload(chunk, null) }
        assertTrue("buffered ${gattBufferedBytes(vm)}", gattBufferedBytes(vm) <= 98_304)

        receiveGattChunks(vm, vm.offGridBleEngine.gattWireLine(signed(), useCompactBinary = false), 182)
        assertPinAt(vm, athens)
    }

    @Test
    fun `a line of 30000 Greek characters still arrives`() {
        val vm = newViewModel()
        val sos = signed(payload = sosText("37.9838°, 23.7275°", ice = " | ICE [Med: " + "α".repeat(30_000) + "]"))
        receiveGattChunks(vm, vm.offGridBleEngine.gattWireLine(sos, useCompactBinary = false), 509)
        assertPinAt(vm, athens)
    }

    // --- SOS from the hotspot page: sent in the host's name ---

    private fun capture(vm: MeshViewModel): MutableList<WireMeshPacket> {
        val sent = java.util.concurrent.CopyOnWriteArrayList<WireMeshPacket>()
        vm.packetTapForTest = { sent.add(it) }
        return sent
    }

    /** Another phone. It shares the preferences of this test run, so it gets its own node ID. */
    private fun otherPhone() = newViewModel().also { vm ->
        vm._uiState.update { it.copy(localNodeId = "0x1111AAAA2222BBBB", operatorCallsign = "Rescuer") }
    }

    private fun web(
        vm: MeshViewModel, type: String, client: String = "0xD00D", text: String = "HELP",
        lat: Double? = null, lng: Double? = null, id: String = "web_${type}_$client", callsign: String = "Webby",
        session: String = ""
    ) {
        vm.handleWebSubmittedPacket(
            WebSubmittedPacket(
                packetId = id, clientNodeId = client, callsign = callsign, publicKeyBase64 = "",
                threadId = "channel_primary", dstNodeId = "ALL", type = type, text = text, payload = "",
                lat = lat, lng = lng, waypointTitle = "", waypointType = "SOS", waypointLat = lat, waypointLng = lng, sessionKey = session
            )
        )
        idle()
    }

    private fun signedByHost(vm: MeshViewModel, p: WireMeshPacket) =
        SignedMeshPacketGuard.verifyPacketHeader(p, vm.prefs.ecPublicKey)

    @Test
    fun `a hotspot page SOS is signed by the host and alarms other phones`() {
        val host = newViewModel()
        val sent = capture(host)
        web(host, "SOS", lat = athens.first, lng = athens.second)
        val sos = sent.single { it.type == "SOS" }
        assertEquals(host.uiState.value.localNodeId, sos.srcNodeId)
        assertEquals(host.uiState.value.operatorCallsign, sos.srcCallsign)
        assertTrue(sos.payload, sos.payload.startsWith("SOS from Webby via ${host.uiState.value.operatorCallsign}: HELP"))
        assertTrue("signed", signedByHost(host, sos))
        assertEquals(athens, sos.lat to sos.lng)

        val other = otherPhone()
        deliver(other, sos)
        assertTrue(other.uiState.value.incomingSosAlert.contains("Webby"))
        val pin = other.uiState.value.waypoints.single { it.type == com.kostadinosk.pulsemesh.model.WaypointType.SOS }
        assertEquals(athens, pin.latitude to pin.longitude)
    }

    @Test
    fun `a guest whose ID ends like the host's never gets a packet signed as the host`() {
        val host = newViewModel()
        host._uiState.update { it.copy(localNodeId = "0x1111222233334444") }
        val sent = capture(host)
        listOf("0x4444", "0x1111222233334444", "0xFFFF000000004444").forEach { guest ->
            web(host, "SOS_CLEAR", client = guest, text = "cancel")
            web(host, "CALL_END", client = guest)
        }
        sent.forEach { assertTrue("${it.type} from ${it.srcNodeId}", !signedByHost(host, it)) }
        // Also for any critical packet that carries the guest's ID.
        val forged = host.buildOutgoingPacket(
            WireMeshPacket(
                packetId = "g1", srcNodeId = "0x4444", srcCallsign = "Webby", dstNodeId = "ALL",
                type = "SOS_CLEAR", payload = "x", sourceTransport = "WEB PORTAL"
            )
        )
        assertEquals("", forged.headerSig)
        assertEquals("", forged.senderPubKey)
    }

    @Test
    fun `a browser clear reaches other phones only when nothing else is still calling`() {
        val host = newViewModel()
        val sent = capture(host)
        web(host, "SOS", client = "0xD001", callsign = "Ann", id = "s1")
        web(host, "SOS", client = "0xD002", callsign = "Ben", id = "s2")
        sent.clear()
        web(host, "SOS_CLEAR", client = "0xD003", id = "c0")
        assertTrue(sent.none { it.type == "SOS" || it.type == "SOS_CLEAR" })
        assertTrue(host.uiState.value.incomingSosAlert.contains("via"))

        web(host, "SOS_CLEAR", client = "0xD002", id = "c2")
        // Ann is still calling: her SOS is sent again, and nothing is cancelled.
        assertTrue(sent.none { it.type == "SOS_CLEAR" })
        assertTrue(sent.single { it.type == "SOS" }.payload.contains("Ann"))
        assertTrue(host.uiState.value.incomingSosAlert.contains("Ann"))

        sent.clear()
        web(host, "SOS_CLEAR", client = "0xD001", id = "c1")
        val clear = sent.single { it.type == "SOS_CLEAR" }
        assertTrue("signed", signedByHost(host, clear))
        assertEquals("", host.uiState.value.incomingSosAlert)
    }

    @Test
    fun `the host cancelling its own SOS does not cancel a browser's`() {
        val host = newViewModel()
        val sent = capture(host)
        host.toggleSosBeacon()
        idle()
        web(host, "SOS", callsign = "Ann", id = "s1")
        Thread.sleep(5)
        sent.clear()
        host.toggleSosBeacon()
        idle()
        val other = otherPhone()
        val clear = sent.single { it.type == "SOS_CLEAR" }
        val again = sent.single { it.type == "SOS" }
        // In either order of arrival the browser's SOS stays.
        deliver(other, again)
        deliver(other, clear)
        assertTrue(other.uiState.value.incomingSosAlert.contains("Ann"))
        assertTrue(host.uiState.value.incomingSosAlert.contains("Ann"))
    }

    @Test
    fun `a browser cancelling while the host is calling repeats the host's SOS`() {
        val host = newViewModel()
        val sent = capture(host)
        host.toggleSosBeacon()
        idle()
        web(host, "SOS", callsign = "Ann", id = "s1")
        sent.clear()
        web(host, "SOS_CLEAR", id = "c1")
        assertTrue(sent.none { it.type == "SOS_CLEAR" })
        assertTrue(sent.single { it.type == "SOS" }.payload.startsWith("MAYDAY"))
    }

    @Test
    fun `a hotspot page SOS does not replace the alarm of a signed SOS`() {
        val vm = newViewModel()
        deliver(vm, signed())
        val banner = vm.uiState.value.incomingSosAlert
        web(vm, "SOS")
        assertEquals(banner, vm.uiState.value.incomingSosAlert)
        assertPinAt(vm, athens)
        web(vm, "SOS_CLEAR")
        assertEquals(banner, vm.uiState.value.incomingSosAlert)
        // Once the signed one is cleared the portal one shows.
        web(vm, "SOS", id = "w2")
        deliver(vm, clear())
        assertTrue(vm.uiState.value.incomingSosAlert.contains("Webby"))
    }

    @Test
    fun `long text from the hotspot page is shortened but keeps name and position`() {
        val host = newViewModel()
        val sent = capture(host)
        web(host, "SOS", text = "β".repeat(5_000) + " | ICE [", lat = athens.first, lng = athens.second)
        val payload = sent.single { it.type == "SOS" }.payload
        assertTrue(payload.toByteArray().size <= 2048)
        assertTrue(payload.startsWith("SOS from Webby via "))
        assertEquals(athens, SosLocation.parse(payload))
    }

    // --- Copies that must not use up the ID of the real SOS ---

    @Test
    fun `an unsigned or forged copy with the same ID does not block the real SOS`() {
        radios.forEach { (name, deliverOver) ->
            val real = signed()
            listOf(
                real.copy(headerSig = "", srcEphemeralId = ""),
                real.copy(payload = sosText("10.0000°, 10.0000°"))
            ).forEach { forged ->
                val vm = newViewModel()
                deliverOver(vm, forged)
                idle()
                deliverOver(vm, real)
                idle()
                assertTrue(name, vm.uiState.value.incomingSosAlert.contains("Alpha"))
                assertPinAt(vm, athens)
            }
        }
    }

    @Test
    fun `the unsigned L2CAP copy from a 2_4_9 phone does not block its signed SOS`() {
        val vm = newViewModel()
        val real = signed()
        val compact = CompactMeshProtocol.encodeCompactLine(real)
        vm.offGridBleEngine.handleIncomingL2capLine(compact, null)
        idle()
        assertEquals("", vm.uiState.value.incomingSosAlert)
        vm.offGridBleEngine.handleIncomingGattPayload(
            "${vm.offGridBleEngine.packetToJson(real)}\n".toByteArray(Charsets.UTF_8), null
        )
        idle()
        assertPinAt(vm, athens)
    }

    @Test
    fun `a signed SOS has its own copy key and the same one on every path`() {
        val real = signed()
        val json = org.json.JSONObject(CompactMeshProtocol.toCanonicalJson(real))
        val key = packetCopyKey(real)
        assertEquals(key, packetCopyKey(json, real.packetId, "SOS", real.srcNodeId))
        assertEquals(key, packetCopyKey(real.copy(lat = 1.0, lng = 1.0, hops = 3, ttl = 2)))
        assertNotEquals(key, packetCopyKey(real.copy(headerSig = "")))
        assertNotEquals(key, packetCopyKey(real.copy(headerSig = "junk")))
        assertNotEquals(key, packetCopyKey(real.copy(timestamp = real.timestamp + 1)))
    }

    // --- Old clears and old SOS ---

    private fun signedAt(type: String, ts: Long, id: String, payload: String = sosText("37.9838°, 23.7275°")) =
        SignedMeshPacketGuard.signPacketHeader(
            signed(type = type, payload = payload, id = id).copy(timestamp = ts, headerSig = ""),
            senderKeys.privateKeyBase64
        )

    @Test
    fun `an SOS clear older than the SOS clears nothing`() {
        val vm = newViewModel()
        val now = System.currentTimeMillis()
        deliver(vm, signedAt("SOS", now, "s_new"))
        deliver(vm, signedAt("SOS_CLEAR", now - 60_000, "c_old", "SOS CLEARED by Alpha"))
        assertPinAt(vm, athens)
        assertTrue(vm.uiState.value.packets.none { it.content.startsWith("SOS CLEARED") })
        deliver(vm, signedAt("SOS_CLEAR", now + 1, "c_new", "SOS CLEARED by Alpha"))
        assertEquals("", vm.uiState.value.incomingSosAlert)
        assertEquals(emptyList<String>(), pins(vm))
    }

    @Test
    fun `replaying an old SOS and its clear does not silence a newer one`() {
        val vm = newViewModel()
        val now = System.currentTimeMillis()
        deliver(vm, signedAt("SOS", now, "s_new"))
        deliver(vm, signedAt("SOS", now - 3_600_000, "s_old", sosText("10.0000°, 10.0000°")))
        deliver(vm, signedAt("SOS_CLEAR", now - 3_000_000, "c_old", "SOS CLEARED by Alpha"))
        assertPinAt(vm, athens)
    }

    @Test
    fun `cancelling our own SOS leaves another person's alarm on screen`() {
        val vm = newViewModel()
        vm.setManualGpsLocation(40.0, 22.0)
        vm.toggleSosBeacon()
        idle()
        deliver(vm, fromOther("SOS", sosText("37.9838°, 23.7275°"), "sos_o", "${vm.uiState.value.operatorCallsign}"))
        val banner = vm.uiState.value.incomingSosAlert
        vm.toggleSosBeacon()
        idle()
        assertEquals(banner, vm.uiState.value.incomingSosAlert)
        assertEquals(listOf("SOS-BEEF"), pins(vm))
    }

    private fun later(ms: Long) = Shadows.shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(ms))

    @Test
    fun `an SOS goes out again unchanged until it is stopped, then its clear does for a while`() {
        val vm = newViewModel()
        vm.setManualGpsLocation(40.0, 22.0)
        val sent = capture(vm)
        vm.toggleSosBeacon()
        idle()
        later(com.kostadinosk.pulsemesh.viewmodel.SOS_REPEAT_MS * 2 + 100)
        val calls = sent.filter { it.type == "SOS" }
        assertTrue("repeated: ${calls.size}", calls.size >= 3)
        assertEquals("a phone that has it does not ring again", 1, calls.map { com.kostadinosk.pulsemesh.service.packetCopyKey(it) }.distinct().size)

        vm.toggleSosBeacon()
        idle()
        sent.clear()
        later(com.kostadinosk.pulsemesh.viewmodel.SOS_REPEAT_MS + 100)
        assertEquals(listOf("SOS_CLEAR"), sent.map { it.type }.filter { it.startsWith("SOS") })
        later(com.kostadinosk.pulsemesh.viewmodel.SOS_CLEAR_REPEAT_MS)
        sent.clear()
        later(com.kostadinosk.pulsemesh.viewmodel.SOS_REPEAT_MS * 4)
        assertTrue(sent.none { it.type.startsWith("SOS") })
    }

    @Test
    fun `an SOS raised without a position is sent again with it once it is known`() {
        val vm = newViewModel()
        vm._uiState.update { it.copy(userLatitude = null, userLongitude = null) }
        val sent = capture(vm)
        vm.toggleSosBeacon()
        idle()
        assertNull(SosLocation.parse(sent.single { it.type == "SOS" }.payload))
        vm._uiState.update { it.copy(userLatitude = 40.0, userLongitude = 22.0) }
        later(com.kostadinosk.pulsemesh.viewmodel.SOS_REPEAT_MS + 100)
        val newest = sent.last { it.type == "SOS" }
        assertEquals(40.0 to 22.0, SosLocation.parse(newest.payload))
        val other = otherPhone()
        deliver(other, newest)
        assertTrue(other.uiState.value.incomingSosAlert.isNotBlank())
    }

    @Test
    fun `an unsigned waypoint of type SOS does not draw an SOS pin`() {
        val vm = newViewModel()
        val json = org.json.JSONObject().put("id", "WP-1").put("title", "Help").put("type", "SOS")
            .put("lat", 2.0).put("lon", 3.0).toString()
        deliver(vm, WireMeshPacket(
            packetId = "wp_sos", srcNodeId = "0xBAD1", srcCallsign = "Mallory", dstNodeId = "ALL",
            type = "WAYPOINT", payload = json
        ))
        val pin = vm.uiState.value.waypoints.single { it.id == "WP-1" }
        assertNotEquals(com.kostadinosk.pulsemesh.model.WaypointType.SOS, pin.type)
    }

    @Test
    fun `a browser waypoint of type SOS is an ordinary pin`() {
        val vm = newViewModel()
        val sent = capture(vm)
        web(vm, "WAYPOINT", lat = 2.0, lng = 3.0)
        assertTrue(vm.uiState.value.waypoints.none { it.type == com.kostadinosk.pulsemesh.model.WaypointType.SOS })
        assertEquals("HAZARD", org.json.JSONObject(sent.single { it.type == "WAYPOINT" }.payload).getString("type"))
    }

    @Test
    fun `a new SOS without a position marks the older pin as the last known place`() {
        val vm = newViewModel()
        val now = System.currentTimeMillis()
        deliver(vm, signedAt("SOS", now - 60_000, "s1"))
        deliver(vm, signedAt("SOS", now, "s2", sosText("NO GPS LOCK")))
        val pin = vm.uiState.value.waypoints.single { it.id == "SOS-CAFE" }
        assertEquals(athens, pin.latitude to pin.longitude)
        assertEquals(now - 60_000, pin.timestamp)
        val time = java.text.SimpleDateFormat("HH:mm", Locale.US).format(java.util.Date(now - 60_000))
        assertTrue(pin.title, pin.title.endsWith("(last known $time)"))
        // A third one does not stack the mark, and the clear still removes the pin.
        deliver(vm, signedAt("SOS", now + 1, "s3", sosText("NO GPS LOCK")))
        assertEquals(pin.title, vm.uiState.value.waypoints.single { it.id == "SOS-CAFE" }.title)
        deliver(vm, signedAt("SOS_CLEAR", now + 2, "c1", "SOS CLEARED by Alpha"))
        assertEquals(emptyList<String>(), pins(vm))
    }

    // --- Size ---

    private fun wifiSink(vm: MeshViewModel, count: Int = 1): List<java.io.ByteArrayOutputStream> {
        val field = vm.autoHotspotNegotiator.javaClass.getDeclaredField("activeTcpSockets").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val sockets = field.get(vm.autoHotspotNegotiator) as MutableCollection<java.net.Socket>
        return List(count) {
            val sink = java.io.ByteArrayOutputStream()
            sockets.add(object : java.net.Socket() {
                override fun getOutputStream(): java.io.OutputStream = sink
                override fun getInetAddress(): java.net.InetAddress = java.net.InetAddress.getByName("10.0.0.${it + 2}")
                override fun isConnected() = true
            })
            sink
        }
    }

    private fun awaitLine(sink: java.io.ByteArrayOutputStream, text: String, ms: Long = 3_000): String? {
        val deadline = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < deadline) {
            sink.toString("UTF-8").lines().firstOrNull { it.contains(text) }?.let { return it }
            Thread.sleep(20)
        }
        return null
    }

    @Test
    fun `an SOS with 5000 characters of medical notes is shortened, sent and alarms`() {
        val vm = newViewModel()
        vm.setManualGpsLocation(athens.first, athens.second)
        vm._uiState.update {
            it.copy(isInternetEnabled = false, iceBloodType = "A+", iceNotes = "Αλλεργία 🚑 ".repeat(500))
        }
        val sent = capture(vm)
        vm.toggleSosBeacon()
        idle()
        val sos = sent.single { it.type == "SOS" }
        assertTrue("${sos.payload.toByteArray().size}", sos.payload.toByteArray().size <= 2048)
        assertTrue(sos.payload.contains("BY ${vm.uiState.value.operatorCallsign} "))
        assertTrue(sos.payload.contains("Blood: A+"))
        assertTrue(sos.payload.endsWith("…]"))
        assertEquals(sos.payload, String(sos.payload.toByteArray(), Charsets.UTF_8))
        assertEquals(athens, SosLocation.parse(sos.payload))
        val other = otherPhone()
        deliver(other, sos)
        assertTrue(other.uiState.value.incomingSosAlert.contains("BY"))
    }

    @Test
    fun `relaying an oversized SOS never throws and still uses every radio`() {
        val vm = newViewModel()
        vm._uiState.update { it.copy(isInternetEnabled = false) }
        val sink = wifiSink(vm).single()
        val big = signed(payload = sosText("37.9838°, 23.7275°", ice = " | ICE [Med: " + "α".repeat(5_000) + "]"))
        vm.sendMeshPacket(big.copy(hops = 1))
        assertNotNull(awaitLine(sink, "sos_c_1"))
        // An oversized chat does not throw either.
        vm.sendMeshPacket(big.copy(type = "CHAT", headerSig = "", packetId = "big_chat"))
    }

    @Test
    fun `a relayed SOS keeps its signed position when this phone shares none`() {
        val vm = newViewModel()
        vm._uiState.update { it.copy(locationShareMode = LocationShareMode.OFF) }
        val out = vm.buildOutgoingPacket(signed().copy(lat = athens.first, lng = athens.second, hops = 1))
        assertEquals(athens, out.lat to out.lng)
    }

    @Test
    fun `the Wi-Fi hub forwards no unsigned SOS or SOS clear`() {
        val vm = newViewModel()
        val (first, second) = wifiSink(vm, 2)
        fun arrive(p: WireMeshPacket) = vm.autoHotspotNegotiator.handleIncomingJsonLine(CompactMeshProtocol.toCanonicalJson(p), "")
        arrive(signed(type = "SOS_CLEAR", id = "clr_forged", payload = "x").copy(headerSig = ""))
        arrive(signed(id = "sos_forged").copy(headerSig = "", type = " sos "))
        // The real ones follow under the same IDs.
        arrive(signed(type = "SOS_CLEAR", id = "clr_forged", payload = "y"))
        arrive(signed(id = "sos_forged"))
        listOf(first, second).forEach { sink ->
            val deadline = System.currentTimeMillis() + 3_000
            fun forwarded() = sink.toString("UTF-8").lines().filter { it.contains("\"ttl\":") && it.contains("forged") }
            while (forwarded().size < 2 && System.currentTimeMillis() < deadline) Thread.sleep(20)
            Thread.sleep(200)
            val lines = forwarded().map { org.json.JSONObject(it) }
            assertEquals(2, lines.size)
            assertTrue(lines.all { it.optString("sig").isNotBlank() })
        }
    }

    // --- Who may cancel a browser's SOS ---

    @Test
    fun `a stranger who takes a guest's node ID cannot cancel the SOS`() {
        val host = newViewModel()
        val sent = capture(host)
        web(host, "SOS", client = "0xA11", callsign = "Ann", id = "s1", session = "token-ann")
        val banner = host.uiState.value.incomingSosAlert
        sent.clear()
        web(host, "SOS_CLEAR", client = "0xA11", callsign = "Ann", id = "c1", session = "token-ben")
        assertTrue(sent.none { it.type == "SOS_CLEAR" })
        assertEquals(banner, host.uiState.value.incomingSosAlert)
        assertTrue(host.uiState.value.packets.none { it.content.startsWith("SOS CANCELLED") })
        // A second SOS from the stranger does not replace Ann's either.
        web(host, "SOS", client = "0xA11", callsign = "Ann", id = "s2", session = "token-ben")
        sent.clear()
        web(host, "SOS_CLEAR", client = "0xA11", id = "c2", session = "token-ben")
        assertTrue(sent.none { it.type == "SOS_CLEAR" })
        web(host, "SOS_CLEAR", client = "0xA11", id = "c3", session = "token-ann")
        assertEquals(1, sent.count { it.type == "SOS_CLEAR" })
    }

    @Test
    fun `the portal server tells two sessions with one node ID apart`() {
        val submitted = java.util.concurrent.CopyOnWriteArrayList<WebSubmittedPacket>()
        val server = com.kostadinosk.pulsemesh.service.PulseMeshWebServer(
            context = ApplicationProvider.getApplicationContext<Application>(),
            scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO),
            buildInfoJson = { _, _ -> org.json.JSONObject() },
            buildStateJson = { org.json.JSONObject() },
            onClientRegistered = {},
            onWebPacketSubmitted = { submitted.add(it) }
        )
        try {
            server.start("127.0.0.1")
            val deadline = System.currentTimeMillis() + 5_000
            while ((!server.isRunning() || !server.status.value.selfTestPassed) && System.currentTimeMillis() < deadline) Thread.sleep(50)
            fun post(path: String, token: String, body: String): org.json.JSONObject {
                val c = java.net.URL("http://127.0.0.1:${server.status.value.port}$path").openConnection() as java.net.HttpURLConnection
                c.requestMethod = "POST"
                c.doOutput = true
                c.setRequestProperty("Authorization", "Bearer $token")
                c.outputStream.use { it.write(body.toByteArray()) }
                return org.json.JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            }
            fun register(token: String, id: String = "0xA11") =
                post("/api/register", token, """{"nodeId":"$id","callsign":"Ann"}""").getString("clientToken")
            val join = server.getCurrentSessionToken()
            val ann = register(join)
            val ben = register(join, "0xB22")
            // A reload keeps the token, so the same person can still cancel.
            assertEquals(ann, register(ann))
            listOf(ann, ben, ann).forEach { post("/api/send", it, """{"type":"SOS","text":"x"}""") }
            val keys = submitted.map { it.sessionKey }
            assertTrue(keys.all { it.isNotBlank() })
            assertNotEquals(keys[0], keys[1])
            assertEquals(keys[0], keys[2])
        } finally {
            server.stop()
        }
    }

    // --- Old positions and abandoned calls ---

    private val lastKnown = Regex("\\(last known [0-9]{2}:[0-9]{2}\\)")

    @Test
    fun `a SOS that is sent again says its position is the last known one`() {
        val host = newViewModel()
        host.setManualGpsLocation(40.0, 22.0)
        val sent = capture(host)
        host.toggleSosBeacon()
        idle()
        web(host, "SOS", client = "0xD001", callsign = "Ann", id = "s1", lat = athens.first, lng = athens.second)
        web(host, "SOS", client = "0xD002", callsign = "Ben", id = "s2")
        sent.clear()
        web(host, "SOS_CLEAR", client = "0xD002", id = "c2")
        val again = sent.filter { it.type == "SOS" }
        assertEquals(2, again.size)
        again.forEach { assertTrue(it.payload, lastKnown.containsMatchIn(it.payload)) }
        val ann = again.single { it.payload.contains("Ann") }
        assertEquals(athens, SosLocation.parse(ann.payload))

        val other = otherPhone()
        deliver(other, ann)
        val pin = other.uiState.value.waypoints.single { it.type == com.kostadinosk.pulsemesh.model.WaypointType.SOS }
        assertTrue(pin.title, lastKnown.containsMatchIn(pin.title))
        // A later SOS without a position keeps the mark and its time.
        val title = pin.title
        deliver(other, again.single { it.payload.startsWith("MAYDAY") }.let { own ->
            SignedMeshPacketGuard.signPacketHeader(
                own.copy(packetId = "nofix", payload = "MAYDAY @ NO GPS LOCK", headerSig = "", timestamp = own.timestamp + 5),
                host.prefs.ecPrivateKey
            )
        })
        val kept = other.uiState.value.waypoints.single { it.type == com.kostadinosk.pulsemesh.model.WaypointType.SOS }
        assertEquals(lastKnown.findAll(kept.title).count(), 1)
        assertTrue(title, kept.title.isNotBlank())
    }

    @Test
    fun `a browser's SOS does not move the host on other phones`() {
        val host = newViewModel()
        host._uiState.update { it.copy(barometricAltitudeMeters = 123.0) }
        val sent = capture(host)
        web(host, "SOS", lat = athens.first, lng = athens.second)
        val sos = sent.single { it.type == "SOS" }
        assertNull(sos.altitude)
        assertNull(sos.accuracy)
        val other = otherPhone()
        deliver(other, sos)
        val hostRow = other.uiState.value.nodes.single { !it.isSelf }
        assertEquals(0.0 to 0.0, hostRow.latitude to hostRow.longitude)
        assertEquals(1, other.uiState.value.waypoints.size)
    }

    @Test
    fun `the host can end browser SOS that nobody cancels`() {
        val host = newViewModel()
        val sent = capture(host)
        web(host, "SOS", callsign = "Ann", id = "s1", session = "gone")
        assertEquals(1, host.uiState.value.portalSosCount)
        sent.clear()
        host.endPortalSos()
        idle()
        assertTrue(signedByHost(host, sent.single { it.type == "SOS_CLEAR" }))
        assertEquals(0, host.uiState.value.portalSosCount)
        assertEquals("", host.uiState.value.incomingSosAlert)
        sent.clear()
        host.toggleSosBeacon()
        idle()
        host.toggleSosBeacon()
        idle()
        assertTrue(sent.none { it.type == "SOS" && it.payload.contains("Ann") })
    }

    @Test
    fun `ending browser SOS while the host is calling keeps the host's`() {
        val host = newViewModel()
        val sent = capture(host)
        host.toggleSosBeacon()
        idle()
        web(host, "SOS", callsign = "Ann", id = "s1")
        sent.clear()
        host.endPortalSos()
        idle()
        assertTrue(sent.none { it.type == "SOS_CLEAR" })
        assertTrue(sent.single { it.type == "SOS" }.payload.startsWith("MAYDAY"))
    }

    @Test
    fun `dismissing the alarm on screen leaves a browser SOS to be seen`() {
        val vm = newViewModel()
        deliver(vm, signed())
        web(vm, "SOS")
        vm.dismissIncomingSosAlert()
        assertTrue(vm.uiState.value.incomingSosAlert.contains("Webby"))
        vm.dismissIncomingSosAlert()
        assertEquals("", vm.uiState.value.incomingSosAlert)
    }

    @Test
    fun `a new SOS after the sender's clock was corrected is shown`() {
        val vm = newViewModel()
        val now = System.currentTimeMillis()
        deliver(vm, signedAt("SOS", now + 3_600_000, "fast", sosText("10.0000°, 10.0000°")))
        vm.dismissIncomingSosAlert()
        deliver(vm, signedAt("SOS", now, "corrected"))
        assertPinAt(vm, athens)
        deliver(vm, signedAt("SOS_CLEAR", now + 1, "c", "SOS CLEARED by Alpha"))
        assertEquals("", vm.uiState.value.incomingSosAlert)
    }

    @Test
    fun `a host SOS sent again follows the location setting in its fields`() {
        listOf(LocationShareMode.OFF, LocationShareMode.COARSE, LocationShareMode.EXACT).forEach { mode ->
            val host = newViewModel()
            host.setManualGpsLocation(37.983812, 23.727539)
            host._uiState.update { it.copy(locationShareMode = mode) }
            val sent = capture(host)
            host.toggleSosBeacon()
            idle()
            val first = sent.single { it.type == "SOS" }
            web(host, "SOS", callsign = "Ann", id = "s_$mode")
            sent.clear()
            web(host, "SOS_CLEAR", id = "c_$mode")
            val again = sent.single { it.type == "SOS" }
            // The fields are rounded from the text's four decimals.
            assertEquals("$mode", first.lat!!, again.lat!!, 0.0001)
            assertEquals("$mode", first.lng!!, again.lng!!, 0.0001)
            assertNull(again.accuracy)
        }
    }

    // --- Late copies, the real page's JSON, many alarms ---

    @Test
    fun `the JSON the hotspot page sends keeps the guest's name and text`() {
        val submitted = java.util.concurrent.CopyOnWriteArrayList<WebSubmittedPacket>()
        val server = com.kostadinosk.pulsemesh.service.PulseMeshWebServer(
            context = ApplicationProvider.getApplicationContext<Application>(),
            scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO),
            buildInfoJson = { _, _ -> org.json.JSONObject() },
            buildStateJson = { org.json.JSONObject() },
            onClientRegistered = {},
            onWebPacketSubmitted = { submitted.add(it) }
        )
        try {
            server.start("127.0.0.1")
            val deadline = System.currentTimeMillis() + 5_000
            while ((!server.isRunning() || !server.status.value.selfTestPassed) && System.currentTimeMillis() < deadline) Thread.sleep(50)
            fun post(path: String, token: String, body: String): org.json.JSONObject {
                val c = java.net.URL("http://127.0.0.1:${server.status.value.port}$path").openConnection() as java.net.HttpURLConnection
                c.requestMethod = "POST"
                c.doOutput = true
                c.setRequestProperty("Authorization", "Bearer $token")
                c.outputStream.use { it.write(body.toByteArray()) }
                return org.json.JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            }
            val token = post("/api/register", server.getCurrentSessionToken(), """{"nodeId":"0xA11","callsign":"Ann"}""")
                .getString("clientToken")
            // web-pwa/src/main.js, sendToPortal.
            post(
                "/api/send", token,
                """{"srcNodeId":"0xA11","srcCallsign":"Ann","dstNodeId":"ALL","type":"SOS",""" +
                    """"payload":"EMERGENCY SOS from Ann (0xA11) • GPS 0, 0","lat":37.9838,"lng":23.7275,"timestamp":1}"""
            )
        } finally {
            server.stop()
        }
        val host = newViewModel()
        val sent = capture(host)
        host.handleWebSubmittedPacket(submitted.single())
        idle()
        val payload = sent.single { it.type == "SOS" }.payload
        assertTrue(payload, payload.startsWith("SOS from Ann via "))
        assertTrue(payload, payload.contains("EMERGENCY SOS from Ann (0xA11)"))
        assertEquals(athens, SosLocation.parse(payload))
    }

    @Test
    fun `an older SOS that arrives a few minutes late does not replace the newer one`() {
        val vm = newViewModel()
        val now = System.currentTimeMillis()
        deliver(vm, signedAt("SOS", now, "s_new"))
        val banner = vm.uiState.value.incomingSosAlert
        deliver(vm, signedAt("SOS", now - 5 * 60_000, "s_old", sosText("10.0000°, 10.0000°", ice = "old")))
        assertEquals(banner, vm.uiState.value.incomingSosAlert)
        assertPinAt(vm, athens)
    }

    @Test
    fun `a guest SOS sent again does not replace the host's own in either order`() {
        val host = newViewModel()
        host.setManualGpsLocation(40.0, 22.0)
        val sent = capture(host)
        host.toggleSosBeacon()
        idle()
        web(host, "SOS", client = "0xD001", callsign = "Ann", id = "s1", lat = athens.first, lng = athens.second)
        web(host, "SOS", client = "0xD002", callsign = "Ben", id = "s2")
        sent.clear()
        web(host, "SOS_CLEAR", client = "0xD002", id = "c2")
        val own = sent.single { it.type == "SOS" && it.payload.startsWith("MAYDAY") }
        val guest = sent.single { it.type == "SOS" && it.payload.contains("Ann") }
        listOf(listOf(own, guest), listOf(guest, own)).forEach { order ->
            val other = otherPhone()
            order.forEach { deliver(other, it) }
            assertTrue(other.uiState.value.incomingSosAlert, other.uiState.value.incomingSosAlert.contains("MAYDAY"))
            val pin = other.uiState.value.waypoints.single { it.type == com.kostadinosk.pulsemesh.model.WaypointType.SOS }
            assertEquals(40.0 to 22.0, pin.latitude to pin.longitude)
        }
    }

    private fun sosFromStranger(i: Int): WireMeshPacket {
        val kp = TacticalE2eeManager.generateKeyPair()
        return SignedMeshPacketGuard.signPacketHeader(
            WireMeshPacket(
                packetId = "many_$i", srcNodeId = "0xAB0$i", srcCallsign = "S$i", dstNodeId = "ALL",
                type = "SOS", payload = "help $i", senderPubKey = kp.publicKeyBase64
            ),
            kp.privateKeyBase64
        )
    }

    @Test
    fun `many alarms are dismissed in three taps and a later one still shows`() {
        val vm = newViewModel()
        (1..8).forEach { deliver(vm, sosFromStranger(it)) }
        vm.dismissIncomingSosAlert()
        assertTrue(vm.uiState.value.incomingSosAlert.contains("S7"))
        vm.dismissIncomingSosAlert()
        assertTrue(vm.uiState.value.incomingSosAlert.contains("S6"))
        assertTrue(vm.uiState.value.incomingSosAlert, vm.uiState.value.incomingSosAlert.contains("+5 more SOS"))
        vm.dismissIncomingSosAlert()
        assertEquals("", vm.uiState.value.incomingSosAlert)
        deliver(vm, sosFromStranger(9))
        assertTrue(vm.uiState.value.incomingSosAlert.contains("S9"))
    }

    @Test
    fun `an alarm that arrives while dismissing starts the count again and a browser SOS is still shown`() {
        val vm = newViewModel()
        web(vm, "SOS")
        (1..4).forEach { deliver(vm, sosFromStranger(it)) }
        vm.dismissIncomingSosAlert()
        vm.dismissIncomingSosAlert()
        deliver(vm, sosFromStranger(5))
        assertTrue(vm.uiState.value.incomingSosAlert.contains("S5"))
        vm.dismissIncomingSosAlert()
        assertTrue(vm.uiState.value.incomingSosAlert.contains("S2"))
        vm.dismissIncomingSosAlert()
        vm.dismissIncomingSosAlert()
        assertTrue(vm.uiState.value.incomingSosAlert, vm.uiState.value.incomingSosAlert.contains("Webby"))
        vm.dismissIncomingSosAlert()
        assertEquals("", vm.uiState.value.incomingSosAlert)
    }
}
