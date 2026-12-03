// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.service.ConnectionChecklist
import com.kostadinosk.pulsemesh.service.ConnectionChecklist.Status
import com.kostadinosk.pulsemesh.service.ConnectionDoctorSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectionChecklistTest {
    @Test fun bluetoothOffIsRedWithHint() {
        val steps = ConnectionChecklist.build(ConnectionDoctorSnapshot())
        val bt = steps.first { it.label == "Bluetooth is on" }
        assertEquals(Status.FAIL, bt.status)
        assertTrue(bt.hint.isNotBlank())
    }

    @Test fun healthyLinkIsGreenAndFastLinkChecked() {
        val s = ConnectionDoctorSnapshot(
            bleEnabled = true, blePermissionsOk = true, bleAdvertising = true, bleScanning = true,
            scanResultsTotal60s = 4, connectedGattLinks = 1, connectedL2capLinks = 1
        )
        val steps = ConnectionChecklist.build(s)
        assertTrue(steps.filter { it.label != "Wi-Fi Aware" && it.label != "Wi-Fi link for calls" }.all { it.status == Status.OK })
    }

    @Test fun gattOnlyWarnsAboutChoppyCalls() {
        val s = ConnectionDoctorSnapshot(
            bleEnabled = true, blePermissionsOk = true, bleAdvertising = true, bleScanning = true,
            scanResultsTotal60s = 2, connectedGattLinks = 2, connectedL2capLinks = 0
        )
        val fast = ConnectionChecklist.build(s).first { it.label == "Fast link for calls" }
        assertEquals(Status.WARN, fast.status)
    }

    @Test fun wifiLinkStepNamesTheLinkInUse() {
        val aware = ConnectionChecklist.build(ConnectionDoctorSnapshot(activeWifiLink = "AWARE"))
        assertEquals(Status.OK, aware.first { it.label == "Calls use Wi-Fi Aware" }.status)
        val direct = ConnectionChecklist.build(ConnectionDoctorSnapshot(activeWifiLink = "WIFI"))
        assertEquals(Status.OK, direct.first { it.label == "Calls use Wi-Fi Direct or hotspot" }.status)
        val none = ConnectionChecklist.build(ConnectionDoctorSnapshot())
        val step = none.first { it.label == "Wi-Fi link for calls" }
        assertEquals(Status.WARN, step.status)
        assertTrue(step.hint.contains("Wi-Fi Aware first"))
    }
}
