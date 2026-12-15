package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.crypto.SafetyNumberUtil
import com.kostadinosk.pulsemesh.util.QrPairingAction
import com.kostadinosk.pulsemesh.util.QrPairingRouter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class QrSafetyNumberVerifyParseTest {
    @Test
    fun `safety number QR from sheet and web app is recognised`() {
        val sn = SafetyNumberUtil.compute60DigitSafetyNumber("0xAAA1", "pkA", "0xBBB2", "pkB")
        val qr = SafetyNumberUtil.buildVerificationQrPayload("0xAAA1", "0xBBB2", sn)
        val action = QrPairingRouter.parsePayload(qr)
        assertTrue(action is QrPairingAction.VerifySafetyNumberDigits)
        action as QrPairingAction.VerifySafetyNumberDigits
        assertEquals("0xAAA1", action.fromNodeId)
        assertEquals("0xBBB2", action.peerNodeId)
        assertEquals(sn.replace(" ", ""), action.safetyNumber)
    }
}
