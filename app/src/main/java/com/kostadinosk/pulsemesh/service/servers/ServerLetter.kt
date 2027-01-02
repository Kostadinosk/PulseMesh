// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.service.servers

import com.kostadinosk.pulsemesh.crypto.DoubleRatchetEngine
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import org.json.JSONException
import org.json.JSONObject

/** Someone the user chose and whose key this phone has. [id] is their full ID. */
internal data class ServerContact(val id: String, val key: String)

/** The `sourceTransport` of a packet that came this way. */
internal const val SERVERS_TRANSPORT = "HYBRID SERVERS"

/** What an envelope holds: one packet for one person, without position, battery, address or user name. */
internal class ServerLetter(val packet: WireMeshPacket, val preKey: String, val sentAtMs: Long) {
    enum class Fit { YES, NOT_FOR_SERVERS, NEEDS_PREKEY }

    companion object {
        /** Says only which signed prekey its sender uses now. */
        const val TYPE_PREKEY = "SERVERS_PREKEY"
        private const val MAX_ID = 200
        private const val MAX_AGE_MS = 10 * Mailbox.DAY_MS
        private const val MAX_AHEAD_MS = 2 * Mailbox.DAY_MS
        private val PROOF = Regex("_p[0-9a-f]{32}$")

        /** Only the receipt of a group has one. */
        private val MEMBER_PROOF = Regex("_m[0-9a-f]{32}_p[0-9a-f]{32}$")

        /**
         * The one place that decides what may leave over a server. Everything else stays: public and group messages,
         * SOS, positions, calls, files, and any text that the ratchet has not closed.
         */
        fun fit(packet: WireMeshPacket): Fit = when (packet.type) {
            "E2EE_DM", "MSG_CHANGE" -> when {
                packet.groupId.isNotBlank() || packet.encryptedKeysJson.isNotBlank() -> Fit.NOT_FOR_SERVERS
                packet.payload.startsWith(DoubleRatchetEngine.ENVELOPE_PREFIX_V3) -> Fit.YES
                // A session without a signed prekey is weaker. The message waits until there is one.
                packet.payload.startsWith(DoubleRatchetEngine.ENVELOPE_PREFIX) -> Fit.NEEDS_PREKEY
                else -> Fit.NOT_FOR_SERVERS
            }
            // A receipt without proof counts for nothing at the other end.
            "CHAT_ACK", "CHAT_READ" ->
                if (packet.groupId.isBlank() && packet.payload.length <= MAX_ID &&
                    !MEMBER_PROOF.containsMatchIn(packet.packetId) && PROOF.containsMatchIn(packet.packetId)
                ) Fit.YES else Fit.NOT_FOR_SERVERS
            "KEY_RESYNC" -> if (packet.payload.length <= MAX_ID) Fit.YES else Fit.NOT_FOR_SERVERS
            else -> Fit.NOT_FOR_SERVERS
        }

        fun write(packet: WireMeshPacket): JSONObject = JSONObject()
            .put("v", 1).put("id", packet.packetId).put("t", packet.type).put("p", packet.payload)
            .put("ts", packet.timestamp).put("src", packet.srcNodeId).put("n", packet.srcCallsign)

        /** Null if it is nothing a contact may send this way. The key and the recipient are set by the receiver. */
        fun parse(plain: ByteArray, nowMs: Long): ServerLetter? {
            val json = try {
                JSONObject(String(plain, Charsets.UTF_8))
            } catch (e: JSONException) {
                return null
            }
            if (json.optInt("v") != 1) return null
            val sentAt = json.optLong("at")
            if (sentAt !in nowMs - MAX_AGE_MS..nowMs + MAX_AHEAD_MS) return null
            val packet = WireMeshPacket(
                packetId = json.optString("id"), srcNodeId = json.optString("src"),
                srcCallsign = json.optString("n").take(64), dstNodeId = "", type = json.optString("t"),
                payload = json.optString("p"), ttl = 1, timestamp = json.optLong("ts"), sourceTransport = SERVERS_TRANSPORT
            )
            if (packet.packetId.isBlank() || packet.packetId.length > MAX_ID || packet.srcNodeId.length > 64) return null
            if (packet.timestamp <= 0 || packet.timestamp > nowMs + MAX_AHEAD_MS) return null
            if (packet.type != TYPE_PREKEY && fit(packet) != Fit.YES) return null
            return ServerLetter(packet, json.optString("k"), sentAt)
        }
    }
}
