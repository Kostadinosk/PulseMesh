// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.kostadinosk.pulsemesh.service.AutoHotspotNegotiator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.util.ReflectionHelpers
import org.robolectric.annotation.Config

/** Before Android 10 the app cannot join a Wi-Fi network itself, so it says how to do it by hand. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OldAndroidHotspotJoinTest {

    @Test
    fun `joining from an invite on Android 9 does not stay at starting`() {
        // The Android 9 image is not downloaded for the tests; the version number is what the code looks at.
        ReflectionHelpers.setStaticField(android.os.Build.VERSION::class.java, "SDK_INT", 28)
        val n = AutoHotspotNegotiator(
            context = ApplicationProvider.getApplicationContext<Application>(),
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
            localNodeId = { "0x1111111111111111" },
            onSendBleGattPacket = {},
            onPacketReceived = {}
        )
        n.handleHotspotAutoJoin("0x2222222222222222", "DIRECT-ab-Phone", "secret123", "192.168.49.1", isManualJoin = true)

        val status = n.status.value
        assertEquals("HOTSPOT: OFF", status.buttonStateText)
        assertEquals("IDLE", status.role)
        assertEquals("DIRECT-ab-Phone", status.ssid)
        assertEquals("secret123", status.passphrase)
        assertTrue(status.statusMessage, "Wi-Fi settings" in status.statusMessage)
    }
}
