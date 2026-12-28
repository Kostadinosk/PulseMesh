// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.viewmodel.MessageChange
import com.kostadinosk.pulsemesh.viewmodel.payloadHash
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** The web app and phones read each other's changes and receipt proofs: the vectors its tests use too. */
@RunWith(RobolectricTestRunner::class)
class MessageChangeVectorsTest {

    private val vectors = JSONObject(File("../web-pwa/scripts/pm-change-vectors.json").readText())
    private val web = vectors.getJSONObject("web")
    private val phone = vectors.getJSONObject("phone")

    @Test
    fun changesOfBothSidesVerify() {
        for ((who, name) in listOf(web to "webChange", phone to "phoneChange")) {
            val made = vectors.getJSONObject(name)
            val change = MessageChange.parse(made.getString("plaintext"))!!
            assertEquals(made.getString("signedText"), change.signedText())
            assertTrue(TacticalE2eeManager.verifyEcSignature(who.getString("pub"), change.signedText(), change.sig))
        }
    }

    @Test
    fun receiptProofsAreTheSame() {
        assertEquals(vectors.getJSONArray("receipts").getJSONObject(0).getString("hash"), payloadHash(vectors.getString("payload")))
        val secret = TacticalE2eeManager.computeEcdhSharedSecret(phone.getString("priv"), web.getString("pub"))
        val receipts = vectors.getJSONArray("receipts")
        for (i in 0 until receipts.length()) {
            val r = receipts.getJSONObject(i)
            // As directText in ReceiptOps.kt; OpenedReceiptTest holds the phone to it.
            val text = "PM_RCPT_V1|${r.getString("type")}|${r.getString("ackedId")}|" +
                "${r.getString("acker").removePrefix("0x")}|${r.getString("hash")}"
            val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(secret, "HmacSHA256")) }
            val proof = mac.doFinal(text.toByteArray()).copyOf(16).joinToString("") { "%02x".format(it) }
            assertEquals(r.getString("proof"), proof)
        }
    }
}
