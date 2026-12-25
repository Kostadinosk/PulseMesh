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
import com.kostadinosk.pulsemesh.viewmodel.MeshViewModel
import com.kostadinosk.pulsemesh.viewmodel.bridgedPresenceCopy
import com.kostadinosk.pulsemesh.viewmodel.buildIncomingContext
import com.kostadinosk.pulsemesh.viewmodel.buildOutgoingPacket
import java.util.Locale
import kotlinx.coroutines.flow.update
import org.junit.Assert.assertEquals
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
        val ring = signed(type = "CALL_RING", payload = "RING", id = "call_c_1", dst = vm.uiState.value.localNodeId)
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
            signed(type = "CALL_RING", payload = "RING", id = "call_old", dst = vm.uiState.value.localNodeId)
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
        val real = clear()
        listOf(
            real.copy(headerSig = ""),
            real.copy(headerSig = "", type = " sos_clear "),
            real.copy(headerSig = "", sourceTransport = "WEB PORTAL"),
            real.copy(payload = "SOS CLEARED by Alpha"),
            real.copy(timestamp = real.timestamp + 1)
        ).forEach { forged ->
            val vm = newViewModel()
            deliver(vm, signed())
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
        deliver(vm, clear())
        assertEquals("HELP", vm.uiState.value.incomingSosAlert)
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
            val compact = CompactMeshProtocol.isCompactLine(vm.offGridBleEngine.gattWireLine(packet, useCompactBinary = true))
            assertEquals(type, isRefused, !compact)
            isRefused
        }
        assertEquals(setOf("SOS", "SOS_CLEAR") + SignedMeshPacketGuard.SIGNATURE_REQUIRED_CALL_TYPES, refused.toSet())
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
}
