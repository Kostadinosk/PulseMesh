// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.service

import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.model.LocationShareMode
import java.util.Locale

/** What position, if any, a packet may carry into an internet relay room. */
object RelayLocationPolicy {
    fun filter(
        packet: WireMeshPacket,
        mode: LocationShareMode,
        isOwnPacket: Boolean,
        isPublicRoom: Boolean
    ): WireMeshPacket {
        // The person chose to send this place.
        if (packet.type == "SOS" || packet.type == "WAYPOINT") return packet
        // Every registered user can read the public room, so nobody's position goes there, also not as text.
        // A position that somebody typed on this phone is theirs to send; one typed elsewhere was for the mesh.
        if (isPublicRoom) {
            val bare = packet.withoutPosition()
            // A beacon names the phone's address on the local network, for neighbours to connect to.
            if (packet.type in BEACONS && IPV4.matches(packet.payload.trim())) return bare.copy(payload = "MESH_HEARTBEAT")
            if (packet.type != "CHAT") return bare
            val text = withoutCheckInPosition(packet.payload)
            return bare.copy(payload = if (isOwnPacket) text else publicText(text))
        }
        // Other people's packets keep what their owner chose.
        if (!isOwnPacket) return packet
        if (mode == LocationShareMode.OFF) return packet.withoutPosition()
        val (lat, lng) = OffGridBleMeshEngine.applyLocationShareMode(packet.lat, packet.lng, mode)
        val hasFix = lat != 0.0 || lng != 0.0
        return packet.copy(lat = lat.takeIf { hasFix }, lng = lng.takeIf { hasFix })
    }

    /** A room we cannot vouch for counts as public: the app-wide key, or no usable key. */
    fun isPublicRoom(passphrase: String): Boolean {
        val secret = passphrase.trim()
        return secret == TacticalE2eeManager.APP_WIDE_CHANNEL_KEY || !TacticalE2eeManager.isValidChannelSecret(secret)
    }

    /** The position part of a check-in message, which travels as text and so escapes [filter]. */
    fun checkInPositionText(lat: Double?, lng: Double?, mode: LocationShareMode, isPublicRoom: Boolean): String {
        if (mode == LocationShareMode.OFF || isPublicRoom) return NOT_SHARED
        val (outLat, outLng) = OffGridBleMeshEngine.applyLocationShareMode(lat, lng, mode)
        if (outLat == 0.0 && outLng == 0.0) return "GPS pending"
        val format = if (mode == LocationShareMode.COARSE) "GPS %.2f, %.2f" else "GPS %.4f, %.4f"
        return format.format(Locale.US, outLat, outLng)
    }

    /** A public chat text as a gateway publishes it for another phone. */
    fun publicText(text: String): String = withoutCheckInPosition(text).replace(COORDINATE_PAIR, NOT_SHARED)

    /** The position that the app itself wrote into a check-in, also one of 2.4.9 or of the web page. */
    fun withoutCheckInPosition(text: String): String =
        if (!CHECK_IN_STARTS.any { text.startsWith(it) }) text else text.replace(CHECK_IN_GPS, NOT_SHARED)

    const val NOT_SHARED = "Location not shared"
    private val BEACONS = setOf("GPS_BEACON", "HEARTBEAT")
    private val IPV4 = Regex("""\d{1,3}(\.\d{1,3}){3}""")
    private val CHECK_IN_STARTS = listOf("[CHECK-IN: I AM SAFE]", "AUTO CHECK-IN (")
    private val CHECK_IN_GPS = Regex("""GPS -?\d{1,3}\.\d+, -?\d{1,3}\.\d+""")

    /** Two numbers with three decimals or more, side by side: a place to within about a hundred metres. */
    private val COORDINATE_PAIR = Regex("""(?<![\d.])-?\d{1,3}\.\d{3,}°?[NS]?(?:\s*[,;/]\s*|\s+)-?\d{1,3}\.\d{3,}°?[EW]?""")

    private fun WireMeshPacket.withoutPosition() = copy(lat = null, lng = null, accuracy = null, altitude = null)
}
