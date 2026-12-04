// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.service.CallQualityMeter
import kotlin.test.Test
import kotlin.test.assertEquals

class SharedLogicTest {
    @Test fun callQualityClassifiesFromDropRatio() {
        assertEquals(CallQualityMeter.Level.UNKNOWN, CallQualityMeter.classify(5, 5))
        assertEquals(CallQualityMeter.Level.GOOD, CallQualityMeter.classify(100, 5))
        assertEquals(CallQualityMeter.Level.POOR, CallQualityMeter.classify(100, 60))
    }
}
