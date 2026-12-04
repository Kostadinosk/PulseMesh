// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.mesh

import com.kostadinosk.pulsemesh.crypto.SafetyNumberUtil
import com.kostadinosk.pulsemesh.service.ConnectionChecklist
import com.kostadinosk.pulsemesh.service.ConnectionDoctorSnapshot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SafetyAndChecklistTest {
    @Test fun safetyNumberMatchesIndependentPythonReferenceAndIsSymmetric() {
        // Reference value computed with Python hashlib (SHA-512, same construction).
        val expected = "15776 88576 62495 73935 18540 82766 78499 84490 57267 24720 50554 53655"
        assertEquals(expected, SafetyNumberUtil.compute60DigitSafetyNumber("0XAAAA", "keyA", "0XBBBB", "keyB"))
        assertEquals(expected, SafetyNumberUtil.compute60DigitSafetyNumber("0XBBBB", "keyB", "0XAAAA", "keyA"))
    }

    @Test fun checklistFlagsBluetoothOff() {
        val steps = ConnectionChecklist.build(ConnectionDoctorSnapshot(bleEnabled = false))
        assertEquals(ConnectionChecklist.Status.FAIL, steps.first { it.label == "Bluetooth is on" }.status)
        assertTrue(steps.first { it.label == "Bluetooth is on" }.hint.isNotBlank())
    }
}
