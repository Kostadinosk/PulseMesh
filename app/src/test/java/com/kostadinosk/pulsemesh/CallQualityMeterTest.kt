// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.service.CallQualityMeter
import com.kostadinosk.pulsemesh.service.CallQualityMeter.Level
import org.junit.Assert.assertEquals
import org.junit.Test

class CallQualityMeterTest {
    @Test fun fewFramesIsUnknown() = assertEquals(Level.UNKNOWN, CallQualityMeter.classify(5, 5))
    @Test fun lowLossIsGood() = assertEquals(Level.GOOD, CallQualityMeter.classify(100, 10))
    @Test fun midLossIsWeak() = assertEquals(Level.WEAK, CallQualityMeter.classify(100, 25))
    @Test fun highLossIsPoor() = assertEquals(Level.POOR, CallQualityMeter.classify(100, 60))
    @Test fun negativeDeltaIsTreatedAsZero() = assertEquals(Level.GOOD, CallQualityMeter.classify(100, -5))
}
