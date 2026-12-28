// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.service

/**
 * What each way out of this phone was given to send. Only tests listen: with it they can show that something was
 * not sent anywhere. Null, and so without effect, in the app.
 */
object SendProbe {
    enum class Link { WIFI, BLUETOOTH, ROOM, INBOX, GUESTS }

    /** [text] is the packet as JSON, or the bytes of a binary voice frame, one character per byte. */
    data class Sent(val link: Link, val text: String)

    @Volatile
    var listener: ((Sent) -> Unit)? = null

    fun note(link: Link, packet: WireMeshPacket) {
        listener?.invoke(Sent(link, CompactMeshProtocol.toCanonicalJson(packet)))
    }

    fun note(link: Link, text: String) {
        listener?.invoke(Sent(link, text))
    }

    fun note(link: Link, bytes: ByteArray) {
        listener?.invoke(Sent(link, String(bytes, Charsets.ISO_8859_1)))
    }
}
