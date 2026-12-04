// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.mesh

import com.kostadinosk.pulsemesh.service.WireMeshPacket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NodeIdsTest {
    private fun voice(src: String = "NODE-AAAA1111", dst: String = "NODE-BBBB2222", hops: Int = 0, ttl: Int = 3, type: String = "VOICE") =
        WireMeshPacket("p1", src, "x", dst, type, "", ttl = ttl, hops = hops)

    @Test fun normalizeStripsPrefixesAndKeepsLastFour() {
        assertEquals("1111", NodeIds.normalize(" node-aaaa1111 "))
        assertEquals("AB12", NodeIds.normalize("0xab12"))
    }

    @Test fun placeholders() {
        assertTrue(NodeIds.isDmDecryptionErrorPlaceholder("[Key Exchange Pending / Decryption Failed]"))
        assertFalse(NodeIds.isDmDecryptionErrorPlaceholder("hello"))
    }

    @Test fun voiceRelayRules() {
        assertTrue(VoiceRelayEligibility.isEligible(voice(), "NODE-CCCC3333"))
        assertFalse(VoiceRelayEligibility.isEligible(voice(type = "CHAT"), "NODE-CCCC3333"))
        assertFalse(VoiceRelayEligibility.isEligible(voice(hops = 1), "NODE-CCCC3333"))
        assertFalse(VoiceRelayEligibility.isEligible(voice(ttl = 1), "NODE-CCCC3333"))
        assertFalse(VoiceRelayEligibility.isEligible(voice(dst = "ALL"), "NODE-CCCC3333"))
        assertFalse(VoiceRelayEligibility.isEligible(voice(dst = "NODE-CCCC3333"), "NODE-CCCC3333"))
        assertFalse(VoiceRelayEligibility.isEligible(voice(src = "NODE-CCCC3333"), "NODE-CCCC3333"))
    }
}
