// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.mesh

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PacketFreshnessTest {
    private val now = 10_000_000L
    private val fiveMin = 5 * 60_000L

    @Test fun callRingFromFiveMinutesAgoIsDropped() = assertFalse(PacketFreshness.isFresh("CALL_RING", now - fiveMin, now))
    @Test fun staleAcceptIsDropped() = assertFalse(PacketFreshness.isFresh("CALL_ACCEPT", now - 60_000, now))
    @Test fun freshRingPasses() = assertTrue(PacketFreshness.isFresh("CALL_RING", now - 3_000, now))
    @Test fun staleVoiceFrameIsDropped() = assertFalse(PacketFreshness.isFresh("VOICE", now - 20_000, now))
    @Test fun chatIsNeverLimited() = assertTrue(PacketFreshness.isFresh("E2EE_DM", now - fiveMin * 10, now))
    @Test fun missingTimestampIsNotStale() = assertTrue(PacketFreshness.isFresh("CALL_RING", 0L, now))
    @Test fun smallClockSkewIsTolerated() = assertTrue(PacketFreshness.isFresh("CALL_ACCEPT", now - 30_000, now))

    @Test fun walkieTalkieBroadcastNeverAnswersACall() {
        assertFalse(PacketFreshness.mayVoiceFrameAnswerCall(true, true, true, now - 500, now))
        assertFalse(PacketFreshness.mayVoiceFrameAnswerCall(false, false, true, now - 500, now))
        assertFalse(PacketFreshness.mayVoiceFrameAnswerCall(false, true, false, now - 500, now))
        assertFalse(PacketFreshness.mayVoiceFrameAnswerCall(false, true, true, now - 60_000, now))
        assertTrue(PacketFreshness.mayVoiceFrameAnswerCall(false, true, true, now - 500, now))
    }
}
