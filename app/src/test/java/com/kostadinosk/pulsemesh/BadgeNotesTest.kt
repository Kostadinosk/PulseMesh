// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.model.MeshPacket
import com.kostadinosk.pulsemesh.model.PacketType
import com.kostadinosk.pulsemesh.service.FileCrypto
import com.kostadinosk.pulsemesh.service.FileOffer
import com.kostadinosk.pulsemesh.service.WebSubmittedPacket
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import com.kostadinosk.pulsemesh.viewmodel.badgeNotes
import com.kostadinosk.pulsemesh.viewmodel.controllers.ChunkedFileTransferManager
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Every badge that this app and 2.4.9 write, and what a sender chooses in one. */
@RunWith(RobolectricTestRunner::class)
class BadgeNotesTest : PeerIdentityTestBase() {

    private val h = "a".repeat(64)
    private val g = "b".repeat(64)

    private fun notes(badge: String, isIncoming: Boolean = true) = badgeNotes(
        MeshPacket(
            id = "id", sourceId = "0x1", destId = "0x2", sourceCallsign = "A", type = PacketType.TEXT, content = "x",
            hops = 0, rawHexBadge = badge, isIncoming = isIncoming
        )
    )

    @Test
    fun everyBadgeWithAWritersNoteIsRead() {
        val w = "FROM 00AABBCCDDEEFF11"
        val forms = mapOf(
            // A message, private, public or of a group.
            "[m1 | 0x1->0x2 | Hop 1 | $w]" to emptyList(),
            "[m1 | 0x1->0x2 | Hop 1 | $w | PAY $h]" to listOf(h),
            "[m1 | 0x1->0x2 | Hop 1 | $w | PAY $h | PAY $g]" to listOf(h, g),
            "[m1 | 0x1->0x2 | Hop 1 | $w | LEGACY_NO_FS]" to emptyList(),
            "[m1 | 0x1->0x2 | Hop 1 | $w | PAY $h | LEGACY_NO_FS]" to listOf(h),
            // A file of an encrypted offer.
            "[m1 | 0x1->0x2 | $w | PAY $h | KEY 0123456789abcdef | E2EE FILE 0123456789abcdef]" to listOf(h),
            // A plain file.
            "[t1 | 0x1 | $w | NOT ENCRYPTED | FILE 0123abcd]" to emptyList(),
            "[t1 | 0x1 | $w | FILE 0123abcd]" to emptyList(),
            // A voice note in chunks, now and as earlier builds wrote it.
            "[v1 | 0x1 | $w | PAY $h | E2EE VOICENOTE]" to listOf(h),
            "[v1 | 0x1 | $w | PAY $h | VOICENOTE 0123abcd]" to listOf(h),
            "[v1 | 0x1 | $w | E2EE VOICENOTE]" to emptyList(),
            "[v1 | 0x1 | $w | VOICENOTE 0123abcd]" to emptyList()
        )
        for ((badge, hashes) in forms) {
            val read = notes(badge)
            assertEquals(badge, "00AABBCCDDEEFF11", read?.writer)
            assertEquals(badge, hashes, read?.hashes)
        }
    }

    @Test
    fun theOtherBadgesHaveNoNotes() {
        val forms = listOf(
            // 2.4.9
            "[m1 | 0x1->g | Hop 1]", "[m1 | 0x1->0x2 | Hop 1]", "[m1 | 0x1->0x2 | Hop 1 | LEGACY_NO_FS]",
            "[t1 | 0x1 | FILE 0123abcd]", "[t1 | 0x1 | VOICENOTE 0123abcd]",
            // Kinds of the app, received
            "[WAYPOINT | 0x1->ALL | Hop 1]", "[SOS | 0x1->ALL | Hop 1 | PRIORITY]", "[SOS_CLEAR | 0x1->ALL | Hop 1]",
            "[STATUS | 0x1->ALL | Hop 1]", "[WEATHER | 0x1->ALL | Hop 1]",
            // The web portal
            "[SOS_CLEAR | 0x1->ALL | WEB PORTAL]", "[WAYPOINT | 0x1->ALL | WEB PORTAL]", "[SOS | 0x1->ALL | WEB PORTAL]",
            "[m1 | 0x1->0x2 | WEB PORTAL]",
            // Written by the app about itself
            "[GROUP NOTICE]", "[GROUP NOTICE | 2]", "[VOICE CALL]", "[KEY MOVED | PROVEN]",
            "[GRP-1 | AES-256-GCM RANDOM GROUP KEY]",
            // Own messages
            "[p | 0x1->0x2 | GROUP AES-256-GCM]", "[p | GROUP KEY PENDING]", "[p | ECDH KEY EXCHANGE PENDING]",
            "[p | 0x1->0x2 | DOUBLE RATCHET PMDR3 FS + AES-256-GCM]", "[p | 0x1->0x2 | DOUBLE RATCHET PMDR2 | PMDR2_NO_PREKEY]",
            "[p | SECURE SESSION COULD NOT BE ESTABLISHED (X)]", "[p | 0x1->0x2 | E2EE: AES-256-GCM | TAG: ab]",
            "[p | 0x1->ALL | Hops: 0/7 | BLE]", "[p | 0x1->ALL | Hops: 0/5 | BLE]",
            "[p | 0x1->ALL | PRIORITY: EMERGENCY | BLE]", "[p | 0x1->ALL | Hops: 0/7 | WAYPOINT | BLE]",
            "[p | SOS_CLEAR]", "[t | FILE 3B]", "[p | QUICK_STATUS]"
        )
        for (badge in forms) assertNull(badge, notes(badge))
    }

    // --- What a sender chooses -----------------------------------------------------------------

    private val voice = "[[PM_VOICENOTE]]:ADPCM8K:3000:10,20,30:" + Base64.encodeToString(ByteArray(600) { 7 }, Base64.NO_WRAP)
    private val forged = "x | FROM AB | E2EE FILE 0123456789abcdef]"

    @Test
    fun noValueThatASenderChoosesAddsANoteOrAKindOfTheApp() {
        val vm = newViewModel()
        val me = vm.uiState.value.localNodeId
        val b = phone()
        vm.receive(announce(b))
        fun chunks(id: String, dst: String, type: String, body: ByteArray) =
            ChunkedFileTransferManager(ApplicationProvider.getApplicationContext()).startOutboundTransfer(
                transferId = id, threadId = "channel_primary", targetNodeId = dst, fileName = "f", mimeType = type,
                rawBytes = body, chunkSize = 1024
            ).forEach { vm.receive(it.copy(srcNodeId = b.id)) }
        val hostile = listOf(forged, "SOS", "KEY MOVED")

        for ((n, id) in hostile.withIndex()) {
            vm.receive(packet(b, "CHAT", "public $n", id = id))
            vm.receive(dm(vm, b, "private $n", id = id))
            chunks(id, "ALL", "audio/pulsemesh-voicenote", voice.toByteArray())
            chunks("$id ", me, "audio/pulsemesh-voicenote", dm(vm, b, voice, id = "$id ").payload.toByteArray())
            chunks(" $id", "ALL", "text/plain", "hi $n".toByteArray())
            // The offer of an encrypted file.
            val offer = FileOffer("f.txt", "text/plain", 10L, 1024, ByteArray(32) { n.toByte() })
            vm.receive(dm(vm, b, FileCrypto.offerText("sent a file", offer), id = "  $id"))
        }
        // The web portal.
        for (type in listOf("SOS", "SOS_CLEAR", "WAYPOINT", "CHAT")) {
            vm.handleWebSubmittedPacket(
                WebSubmittedPacket(
                    packetId = "$forged $type", type = type, clientNodeId = if (type == "CHAT") "" else forged, callsign = "Web",
                    publicKeyBase64 = "", payload = "web $type", text = "web $type", lat = 1.0, lng = 2.0, threadId = "channel_primary",
                    dstNodeId = "ALL", waypointTitle = "t", waypointType = "DANGER", waypointLat = 1.0, waypointLng = 2.0
                )
            )
        }
        // A source that is no ID.
        for (type in listOf("SOS", "SOS_CLEAR", "STATUS_REPORT", "WEATHER_REPORT", "WAYPOINT", "CHAT")) {
            val payload = if (type == "WAYPOINT") {
                JSONObject().put("lat", 1.0).put("lng", 2.0).put("type", "DANGER").put("title", "t").toString()
            } else "report $type"
            vm.receive(WireMeshPacket(packetId = "r$type", srcNodeId = forged, srcCallsign = "A", dstNodeId = "ALL", type = type, payload = payload))
        }
        idle()

        val entries = vm.persistentChatManager.getAllThreadIds()
            .flatMap { vm.persistentChatManager.getPacketsForThread(it) }.filter { it.isIncoming }
        assertTrue(entries.toString(), entries.count { "VOICENOTE" in it.rawHexBadge } >= 2)
        assertTrue(entries.toString(), entries.any { "E2EE FILE" in it.rawHexBadge })
        val all = vm.persistentChatManager.getAllThreadIds().flatMap { vm.persistentChatManager.getPacketsForThread(it) }
        assertTrue(all.toString(), all.count { "WEB PORTAL" in it.rawHexBadge } >= 3)
        for (e in all) {
            assertFalse(e.rawHexBadge, "| FROM AB" in e.rawHexBadge || "| E2EE FILE 0123456789abcdef" in e.rawHexBadge)
            val kind = e.rawHexBadge.substringAfter('[').substringBefore(" |")
            if (kind == "SOS" || kind == "KEY MOVED") assertTrue(e.rawHexBadge, e.type == PacketType.SOS)
        }
    }
}
