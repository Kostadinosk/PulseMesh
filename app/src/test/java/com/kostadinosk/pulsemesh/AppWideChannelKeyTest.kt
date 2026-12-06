// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Every phone shares one relay channel key, so they meet on the same relay channel with no setup. */
@RunWith(RobolectricTestRunner::class)
class AppWideChannelKeyTest {
    @Test fun theAppWideKeyIsAValidRandomFormatKey() {
        val k = TacticalE2eeManager.APP_WIDE_CHANNEL_KEY
        assertTrue(TacticalE2eeManager.isValidChannelSecret(k))
        assertTrue(TacticalE2eeManager.isRandomChannelKey(k))
    }

    @Test fun twoPhonesWithTheAppWideKeyGetTheSameRelayChannelAndCanReadEachOther() {
        val k = TacticalE2eeManager.APP_WIDE_CHANNEL_KEY
        val topicA = TacticalE2eeManager.deriveHashedNtfyTopic(k)
        val topicB = TacticalE2eeManager.deriveHashedNtfyTopic(k)
        assertTrue(topicA.isNotBlank())
        assertEquals(topicA, topicB)
        val sealed = TacticalE2eeManager.encryptChannelPayload("{\"type\":\"HEARTBEAT\"}", k)
        assertEquals("{\"type\":\"HEARTBEAT\"}", TacticalE2eeManager.decryptChannelPayload(sealed, k))
    }

    @Test fun aPhoneWithItsOwnRandomKeyLandsOnADifferentChannel() {
        val own = TacticalE2eeManager.generateRandomChannelKey()
        assertNotEquals(
            TacticalE2eeManager.deriveHashedNtfyTopic(TacticalE2eeManager.APP_WIDE_CHANNEL_KEY),
            TacticalE2eeManager.deriveHashedNtfyTopic(own)
        )
    }
}
