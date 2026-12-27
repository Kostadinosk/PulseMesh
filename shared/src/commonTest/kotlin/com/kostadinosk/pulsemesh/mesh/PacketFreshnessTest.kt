// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.mesh

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNull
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

    @Test fun hangUpFromAnEarlierCallDoesNotEndTheNewOne() {
        val callStart = now - 4_000L
        // Sent 20 s ago, delivered late: it belongs to the previous attempt.
        assertTrue(PacketFreshness.endedBeforeThisCall("CALL_END", now - 20_000, now, null, callStart))
        assertTrue(PacketFreshness.endedBeforeThisCall("CALL_DECLINE", now - 20_000, now, null, callStart))
    }

    @Test fun hangUpSentDuringTheNewCallStillEndsIt() {
        val callStart = now - 4_000L
        assertFalse(PacketFreshness.endedBeforeThisCall("CALL_END", now - 500, now, null, callStart))
        // Slightly behind our own start (clock jitter) is still honoured.
        assertFalse(PacketFreshness.endedBeforeThisCall("CALL_DECLINE", now - 6_000, now, null, callStart))
    }

    @Test fun onlyEndingSignalsAreChecked() {
        assertFalse(PacketFreshness.endedBeforeThisCall("CALL_ACCEPT", now - 20_000, now, null, now - 4_000L))
        assertFalse(PacketFreshness.endedBeforeThisCall("CALL_END", 0L, now, null, now - 4_000L))
        assertFalse(PacketFreshness.endedBeforeThisCall("CALL_END", now - 20_000, now, null, 0L))
    }

    @Test fun peerClockOffsetIsAllowedFor() {
        // Peer clock is 60 s behind: its timestamps look a minute old, but relative age says it was sent just now.
        assertFalse(PacketFreshness.endedBeforeThisCall("CALL_END", now - 60_000, now, 500L, now - 4_000L))
    }
}
