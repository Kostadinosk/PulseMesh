// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.kostadinosk.pulsemesh.service.AcousticFsk50Modem
import com.kostadinosk.pulsemesh.service.AutoHotspotNegotiator
import com.kostadinosk.pulsemesh.service.Bell202AcousticModem
import com.kostadinosk.pulsemesh.util.DevicePreferences
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class Task8AcousticAndExperimentalTest {

    @Test
    fun deriveAcousticV2Key_usesStretchedKdfWithPerMessageSaltAndRejectsDefaultPassphrase() {
        val saltA = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
        val saltB = byteArrayOf(8, 7, 6, 5, 4, 3, 2, 1)

        val keyA1 = AcousticFsk50Modem.deriveAcousticV2Key("team-strong-secret", saltA)
        val keyA2 = AcousticFsk50Modem.deriveAcousticV2Key("team-strong-secret", saltA)
        val keyB = AcousticFsk50Modem.deriveAcousticV2Key("team-strong-secret", saltB)

        assertEquals(32, keyA1.size)
        assertArrayEquals(keyA1, keyA2)
        assertFalse("Different per-message salts must derive different keys", keyA1.contentEquals(keyB))

        val rejectedBlank = runCatching { AcousticFsk50Modem.deriveAcousticV2Key("", saltA) }.isFailure
        val rejectedDefault = runCatching { AcousticFsk50Modem.deriveAcousticV2Key("pulsemesh-tactical", saltA) }.isFailure
        assertTrue("Blank passphrase must be rejected", rejectedBlank)
        assertTrue("Default pulsemesh-tactical passphrase must be rejected", rejectedDefault)
    }

    @Test
    fun acousticV2Frame_roundTripWithStretchedPerMessageSaltAndRejectsDefaultDecode() {
        val pass = "ridge-alpha-2026"
        val frame = Bell202AcousticModem.encodeV2EncryptedFrameBytes(
            typeByte = Bell202AcousticModem.TYPE_KEY_VERIFY,
            srcNodeIdHex = "0x4F2A",
            text = "KEYCHK:9F3A",
            passphrase = pass
        )
        val decoded = Bell202AcousticModem.decodeV2EncryptedFrameBytes(frame, pass)
        assertNotNull(decoded)
        assertEquals("KEYCHK:9F3A", decoded!!.text)
        assertEquals(Bell202AcousticModem.TYPE_KEY_VERIFY, decoded.typeByte)

        assertNull(Bell202AcousticModem.decodeV2EncryptedFrameBytes(frame, "pulsemesh-tactical"))
        assertNull(Bell202AcousticModem.decodeV2EncryptedFrameBytes(frame, ""))
        assertNull(Bell202AcousticModem.decodeV2EncryptedFrameBytes(frame, "wrong-pass"))
    }

    @Test
    fun experimentalTransports_defaultOffInDevicePreferencesAndAutoHotspotNegotiator() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        app.getSharedPreferences("pulsemesh_production_v11", Context.MODE_PRIVATE).edit().clear().commit()

        val prefs = DevicePreferences(app)
        assertFalse("Experimental transports must default OFF", prefs.experimentalTransportsEnabled)
        prefs.experimentalTransportsEnabled = true
        assertTrue(prefs.experimentalTransportsEnabled)

        assertTrue(AutoHotspotNegotiator.isUsbOrEthernetInterfaceName("usb0"))
        assertTrue(AutoHotspotNegotiator.isUsbOrEthernetInterfaceName("rndis0"))
        assertTrue(AutoHotspotNegotiator.isUsbOrEthernetInterfaceName("eth0"))
        assertFalse(AutoHotspotNegotiator.isUsbOrEthernetInterfaceName("wlan0"))
    }
}
