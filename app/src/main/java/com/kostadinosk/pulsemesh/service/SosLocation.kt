// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.service

import java.util.Locale

/**
 * The position of an SOS, carried in its payload text. The packet signature covers that text but not the
 * lat/lng fields, so a relaying phone can change the fields and never the text.
 */
object SosLocation {

    // ASCII digits and a dot only. "NO GPS LOCK" counts as a position, so typed text before it cannot stand in.
    private const val NUMBER = "(-?[0-9]{1,3}(?:\\.[0-9]+)?)"
    private val POSITION = Regex("@ (?:$NUMBER°, $NUMBER°|NO GPS LOCK)")

    /** For the transports, which see a packet before its type is normalized or its signature checked. */
    fun isSosType(type: String): Boolean = type.trim().equals("SOS", ignoreCase = true)

    /** An SOS longer than this does not fit Bluetooth GATT. */
    const val MAX_PAYLOAD_BYTES = 2048

    /** [text] cut to [maxBytes] of UTF-8, with "…" at the end if anything is missing. */
    fun shorten(text: String, maxBytes: Int): String {
        if (text.toByteArray(Charsets.UTF_8).size <= maxBytes) return text
        var left = maxBytes - "…".toByteArray(Charsets.UTF_8).size
        var end = 0
        while (end < text.length) {
            val next = end + Character.charCount(text.codePointAt(end))
            left -= text.substring(end, next).toByteArray(Charsets.UTF_8).size
            if (left < 0) break
            end = next
        }
        return text.substring(0, end) + "…"
    }

    fun label(lat: Double, lng: Double): String = String.format(Locale.US, "%.4f°, %.4f°", lat, lng)

    /** The last position before the medical notes, or null when there is none worth a pin. */
    fun parse(payload: String): Pair<Double, Double>? {
        val match = POSITION.findAll(payload.substringBefore(" | ICE [")).lastOrNull() ?: return null
        val lat = match.groupValues[1].toDoubleOrNull() ?: return null
        val lng = match.groupValues[2].toDoubleOrNull() ?: return null
        if (lat !in -90.0..90.0 || lng !in -180.0..180.0 || (lat == 0.0 && lng == 0.0)) return null
        return lat to lng
    }

    private const val LAST_KNOWN_WORDS = "last known|τελευταία γνωστή"
    private val LAST_KNOWN = Regex("""^ \(((?:$LAST_KNOWN_WORDS) [0-9]{2}:[0-9]{2})\)""")

    /** Bytes [markLastKnown] may add. An SOS leaves them free so that it can be sent again. */
    const val LAST_KNOWN_RESERVE_BYTES = 64

    /** "(last known 14:02)" behind the position of an SOS that is sent again, or null. */
    fun lastKnownMark(payload: String): String? {
        val head = payload.substringBefore(" | ICE [")
        val position = POSITION.findAll(head).lastOrNull() ?: return null
        return LAST_KNOWN.find(head.substring(position.range.last + 1))?.value?.trim()
    }

    /** [payload] saying that its position is the one of [time]. Unchanged if it has none. */
    fun markLastKnown(payload: String, label: String, time: String): String {
        val position = POSITION.findAll(payload.substringBefore(" | ICE [")).lastOrNull()
        if (position == null || position.groupValues[1].isEmpty() || lastKnownMark(payload) != null) return payload
        val end = position.range.last + 1
        return payload.substring(0, end) + " ($label $time)" + payload.substring(end)
    }

    private val VIA = Regex("^SOS (?:from .* via |από .* μέσω )", RegexOption.DOT_MATCHES_ALL)

    /** True for an SOS that a phone sent for someone on its hotspot page: its position is not the phone's. */
    fun isViaAnother(payload: String): Boolean = VIA.containsMatchIn(payload)

    /** [packet] with its unsigned position fields replaced by what the signed text says. */
    fun withSignedPosition(packet: WireMeshPacket): WireMeshPacket {
        val position = parse(packet.payload)
        return packet.copy(lat = position?.first, lng = position?.second, accuracy = null, altitude = null)
    }
}
