// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A direct message sealed by the web app (PWA) must open on Android, and the other way round. */
@RunWith(RobolectricTestRunner::class)
class WebInboxEnvelopeInteropTest {
    private val webPriv = "MIGHAgEAMBMGByqGSM49AgEGCCqGSM49AwEHBG0wawIBAQQgSM25zuBgexX7YbNPS6PofAafA+AF/ESFaig0CPPYyimhRANCAATAGiZwtkUF7uoQOx9A+o29a9ZYoBKPmE9yIuAFa0qeBCt9jdcHjZw13sRh7c18vu1y+VdccqrTTul84wJdChfL"
    private val webPub = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEwBomcLZFBe7qEDsfQPqNvWvWWKASj5hPciLgBWtKngQrfY3XB42cNd7EYe3NfL7tcvlXXHKq007pfOMCXQoXyw=="
    private val webEnvelope = "PMU2:MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAETpiNhbpZoLep34x0yLzObOwTvZWPn1miJPesMTM/xBtwNQneh4cV0sYYg69fJmGGZdBPyVX2JVAiQfkNxHnwlw==:xxGRXxfhHnXBjUtkakn+UIqXe53j4aGcPNgnX1mEZzVJ1TJRmh4cfGym5LONKkcS4Ib/+i1t3yY3O8gPuCue2IHKu0eJox5bmEoJeDZRJac5YA1MpiiTYpNLaZIA"
    private val webJson = "{\"packetId\":\"pwa_1\",\"type\":\"CHAT\",\"payload\":\"hello from the web\"}"

    @Test fun androidOpensAnEnvelopeSealedByTheWebApp() {
        assertEquals(webJson, TacticalE2eeManager.decryptUsernameInboxEnvelope(webEnvelope, webPriv, "zzfixture"))
    }

    @Test fun androidSealedEnvelopeOpensWithTheWebKey() {
        val sealed = TacticalE2eeManager.encryptUsernameInboxEnvelope(webJson, webPub, "zzfixture")
        println("ANDROID_ENVELOPE=" + sealed)
        assertEquals(webJson, TacticalE2eeManager.decryptUsernameInboxEnvelope(sealed, webPriv, "zzfixture"))
    }
}
