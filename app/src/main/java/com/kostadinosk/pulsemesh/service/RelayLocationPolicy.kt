// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.service

import com.kostadinosk.pulsemesh.model.LocationShareMode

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

    private fun WireMeshPacket.withoutPosition() = copy(lat = null, lng = null, accuracy = null, altitude = null)
}
