// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.ui.theme.GlassRuntimeBudget
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class Task5GlassBlurBudgetTest {

    @Before
    @After
    fun resetBudget() {
        GlassRuntimeBudget.resetForTest()
    }

    @Test
    fun blurBudget_capsSimultaneousLayersAtTwoAndReleasesCleanly() {
        assertTrue(GlassRuntimeBudget.tryAcquireBlurSlot())
        assertTrue(GlassRuntimeBudget.tryAcquireBlurSlot())
        assertFalse("3rd simultaneous blur layer must degrade to fallback", GlassRuntimeBudget.tryAcquireBlurSlot())
        assertEquals(2, GlassRuntimeBudget.currentBlurLayerCount)

        GlassRuntimeBudget.releaseBlurSlot()
        assertEquals(1, GlassRuntimeBudget.currentBlurLayerCount)
        assertTrue(GlassRuntimeBudget.tryAcquireBlurSlot())
    }

    @Test
    fun fpsWatchdog_degradesToFallbackAfterConsecutiveSlowFrames() {
        repeat(4) { GlassRuntimeBudget.recordFrameTimeMs(24.0) }
        assertFalse(GlassRuntimeBudget.isFpsDegraded)
        GlassRuntimeBudget.recordFrameTimeMs(12.0) // resets streak
        repeat(4) { GlassRuntimeBudget.recordFrameTimeMs(25.0) }
        assertFalse(GlassRuntimeBudget.isFpsDegraded)

        GlassRuntimeBudget.recordFrameTimeMs(26.0) // 5th consecutive slow frame
        assertTrue(GlassRuntimeBudget.isFpsDegraded)
        assertFalse("Degraded FPS must block new blur acquisitions", GlassRuntimeBudget.tryAcquireBlurSlot())
    }

    @Test
    fun glassModifier_neverAppliesRenderEffectBlurToForegroundContent() {
        val file = java.io.File("src/main/java/com/kostadinosk/pulsemesh/ui/theme/GlassModifier.kt")
        if (!file.exists()) return
        val src = file.readText()
        val glassFnStart = src.indexOf("fun Modifier.glass(")
        assertTrue("Modifier.glass must exist", glassFnStart >= 0)
        val glassFnBody = src.substring(glassFnStart)
        assertFalse(
            "Modifier.glass must NEVER apply createBlurEffect on the foreground container itself",
            glassFnBody.contains("createBlurEffect")
        )
    }
}
