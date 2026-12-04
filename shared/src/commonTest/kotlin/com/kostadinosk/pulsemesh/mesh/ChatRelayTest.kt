// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.mesh

import com.kostadinosk.pulsemesh.service.WireMeshPacket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChatRelayTest {
    private val self = "NODE-CCCC3333"
    private fun pkt(type: String = "CHAT", dst: String = "ALL", ttl: Int = 5, id: String = "p1", src: String = "NODE-AAAA1111") =
        WireMeshPacket(id, src, "x", dst, type, "", ttl = ttl)

    @Test fun relaysChat() = assertTrue(ChatRelayEligibility.isEligible(pkt(), self))
    @Test fun skipsOwnAndLowTtl() {
        assertFalse(ChatRelayEligibility.isEligible(pkt(src = self), self))
        assertFalse(ChatRelayEligibility.isEligible(pkt(ttl = 1), self))
    }
    @Test fun skipsTransportEchoes() {
        assertFalse(ChatRelayEligibility.isEligible(pkt(id = "ble_1"), self))
        assertFalse(ChatRelayEligibility.isEligible(pkt(id = "udp_hb_1"), self))
    }
    @Test fun skipsUnknownTypesAndHeartbeats() {
        assertFalse(ChatRelayEligibility.isEligible(pkt(type = "HEARTBEAT"), self))
        assertFalse(ChatRelayEligibility.isEligible(pkt(type = "VOICE_STREAM"), self))
    }
    @Test fun acksAndDmsToUsStop() {
        assertFalse(ChatRelayEligibility.isEligible(pkt(type = "CHAT_ACK", dst = "ALL"), self))
        assertFalse(ChatRelayEligibility.isEligible(pkt(type = "E2EE_DM", dst = self), self))
        assertTrue(ChatRelayEligibility.isEligible(pkt(type = "E2EE_DM", dst = "NODE-BBBB2222"), self))
    }

    @Test fun previews() {
        assertNull(ConversationPreview.format("  ") { null })
        assertEquals("hi", ConversationPreview.format("hi") { null })
        assertEquals("📷 Photo: cat", ConversationPreview.format("[[PM_IMAGE]]:abc||cat") { null })
        assertEquals("📷 Tactical Photo", ConversationPreview.format("[[PM_IMAGE]]:abc") { null })
        assertEquals("🎙️ Voice note (3s)", ConversationPreview.format("[[PM_VOICENOTE]]:x") { 3200L })
        assertEquals("🎙️ Voice note (1s)", ConversationPreview.format("[[PM_VOICENOTE]]:x") { null })
    }
}
