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
        // Every registered user can read the public room, so nobody's position goes there.
        if (isPublicRoom) return packet.withoutPosition()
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
    fun checkInPositionText(lat: Double?, lng: Double?, mode: LocationShareMode, goesToPublicRoom: Boolean): String {
        if (mode == LocationShareMode.OFF || goesToPublicRoom) return "Location not shared"
        val (outLat, outLng) = OffGridBleMeshEngine.applyLocationShareMode(lat, lng, mode)
        if (outLat == 0.0 && outLng == 0.0) return "GPS pending"
        val format = if (mode == LocationShareMode.COARSE) "GPS %.2f, %.2f" else "GPS %.4f, %.4f"
        return format.format(Locale.US, outLat, outLng)
    }

    private fun WireMeshPacket.withoutPosition() = copy(lat = null, lng = null, accuracy = null, altitude = null)
}
