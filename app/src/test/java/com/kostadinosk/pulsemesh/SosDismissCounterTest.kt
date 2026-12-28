// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.viewmodel.SosAlarms
import org.junit.Assert.assertEquals
import org.junit.Test

class SosDismissCounterTest {
    @Test
    fun `clearing an alarm starts the dismiss count again`() {
        val alarms = SosAlarms()
        ('a'..'f').forEach { alarms.add("$it", "SOS $it", "key$it") }
        repeat(2) { alarms.dismiss(alarms.latest()!!.first) }
        alarms.remove("a")
        // Not the third in a row any more: the next dismissal takes only the alarm on screen.
        assertEquals(0, alarms.unshownOnNextDismiss())
        alarms.dismiss(alarms.latest()!!.first)
        assertEquals("c", alarms.latest()?.first)
    }
}
