// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import android.app.Application
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.kostadinosk.pulsemesh.service.LiveBleRadioService
import com.kostadinosk.pulsemesh.util.DevicePreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** Values that code compares must not change with the app's language. */
@RunWith(RobolectricTestRunner::class)
class GreekStoredValuesTest {

    @Test
    @Suppress("DEPRECATION")
    fun `a scan without a name keeps the known name in Greek`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        DevicePreferences(context).appLanguage = "el"
        val service = LiveBleRadioService(context, CoroutineScope(Dispatchers.Unconfined))
        val callback = LiveBleRadioService::class.java.getDeclaredField("scanCallback")
            .apply { isAccessible = true }.get(service) as ScanCallback
        val device = (context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
            .getRemoteDevice("AA:BB:CC:DD:EE:FF")
        fun scan(name: String?) {
            shadowOf(device).setName(name)
            callback.onScanResult(ScanSettings.CALLBACK_TYPE_ALL_MATCHES, ScanResult(device, null, -50, 0L))
        }
        scan("Trail Watch")
        scan(null)
        assertEquals("Trail Watch", service.scannedDevices.value.single().name)
    }
}
