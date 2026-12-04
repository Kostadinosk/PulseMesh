// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import android.app.Application
import android.content.Context
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.kostadinosk.pulsemesh.ui.theme.AeroPulsePalette
import com.kostadinosk.pulsemesh.ui.theme.DarkAeroPulsePalette
import com.kostadinosk.pulsemesh.ui.theme.DarkPulsePalette
import com.kostadinosk.pulsemesh.ui.theme.GlassTier
import com.kostadinosk.pulsemesh.ui.theme.GlassTokens
import com.kostadinosk.pulsemesh.ui.theme.LightPulsePalette
import com.kostadinosk.pulsemesh.util.DevicePreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class Task2ThemeArchitectureTest {

    @Test
    fun glassTierFallbackLadder_respectsApiLevelAndAccessibilityOverrides() {
        assertEquals(GlassTier.AGSL_LENS, GlassTokens.resolveGlassTier(apiLevel = 33))
        assertEquals(GlassTier.RENDER_EFFECT_BLUR, GlassTokens.resolveGlassTier(apiLevel = 31))
        assertEquals(GlassTier.RENDER_EFFECT_BLUR, GlassTokens.resolveGlassTier(apiLevel = 32))
        assertEquals(GlassTier.TRANSLUCENT_GRADIENT, GlassTokens.resolveGlassTier(apiLevel = 30))
        assertEquals(GlassTier.TRANSLUCENT_GRADIENT, GlassTokens.resolveGlassTier(apiLevel = 24))

        // Accessibility / power / FPS degradation force lowest tier
        assertEquals(GlassTier.TRANSLUCENT_GRADIENT, GlassTokens.resolveGlassTier(apiLevel = 35, reduceTransparency = true))
        assertEquals(GlassTier.TRANSLUCENT_GRADIENT, GlassTokens.resolveGlassTier(apiLevel = 35, isLowPower = true))
        assertEquals(GlassTier.TRANSLUCENT_GRADIENT, GlassTokens.resolveGlassTier(apiLevel = 35, fpsDegraded = true))
    }

    @Test
    fun glassTokens_enforcesConcentricRadiiBlurCapAndReduceMotion() {
        val aero = GlassTokens.forPalette(AeroPulsePalette, apiLevel = 34, reduceTransparency = false, reduceMotion = false)
        assertTrue(aero.glassBlurRadius <= GlassTokens.MAX_BLUR_RADIUS)
        assertEquals(16.dp, aero.cornerRadii.concentricInner(outer = 26.dp, padding = 10.dp))
        assertEquals(4.dp, aero.cornerRadii.concentricInner(outer = 8.dp, padding = 10.dp))

        val reduced = GlassTokens.forPalette(AeroPulsePalette, apiLevel = 34, reduceTransparency = true, reduceMotion = true)
        assertEquals(0.dp, reduced.glassBlurRadius)
        assertEquals(1f, reduced.glassTint.alpha, 0.001f)
        assertEquals(0, reduced.motion.duration(260))
        assertTrue(reduced.motion.reduceMotion)
    }

    @Test
    fun paletteContrast_meetsWcagAAAndEmergency7To1() {
        val palettes = listOf(DarkPulsePalette, LightPulsePalette, AeroPulsePalette, DarkAeroPulsePalette)
        for (p in palettes) {
            val primaryRatio = GlassTokens.contrastRatio(p.textPrimary, p.background)
            assertTrue("textPrimary/background contrast too low ($primaryRatio)", primaryRatio >= 4.5)

            val glass = GlassTokens.forPalette(p)
            val sosRatio = GlassTokens.contrastRatio(glass.emergencyOnRed, glass.emergencySolidRed)
            assertTrue("Emergency SOS contrast must be >= 7:1, was $sosRatio", sosRatio >= 7.0)
        }
    }

    @Test
    fun accessibilityPreferences_persistReduceTransparencyAndReduceMotion() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        app.getSharedPreferences("pulsemesh_production_v11", Context.MODE_PRIVATE).edit().clear().commit()
        val prefs = DevicePreferences(app)

        assertFalse(prefs.reduceTransparency)
        assertEquals(null, prefs.reduceMotionOverride)

        prefs.reduceTransparency = true
        prefs.reduceMotionOverride = true
        assertTrue(prefs.reduceTransparency)
        assertTrue(prefs.isReduceMotionEffective(app))

        prefs.reduceMotionOverride = false
        assertFalse(prefs.isReduceMotionEffective(app))
    }

    @Test
    fun noNewRawColorLiteralsOutsideUiTheme_enforcesBaselineAndCleanedFiles() {
        val uiRoot = File("src/main/java/com/kostadinosk/pulsemesh/ui")
        if (!uiRoot.exists()) return
        val regex = Regex("""\bColor\s*\(\s*0x[0-9A-Fa-f_]+\s*\)""")
        var totalOutsideTheme = 0
        val cleanedFiles = setOf(
            "components/PulseMeshTopBar.kt",
            "screens/settings/ModularSettingsHub.kt",
            "onboarding/PulseOnboardingScreen.kt"
        )
        uiRoot.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { file ->
            val rel = file.relativeTo(uiRoot).path.replace('\\', '/')
            if (rel.startsWith("theme/")) return@forEach
            val count = regex.findAll(file.readText()).count()
            totalOutsideTheme += count
            if (rel in cleanedFiles) {
                assertEquals("Cleaned file $rel must have ZERO raw Color(0x...) literals", 0, count)
            }
        }
        // Baseline audited in docs/dev/UI_REFORM.md was 65; PulseMeshTopBar removed 4 -> ceiling is 62.
        assertTrue(
            "Raw Color(0x...) literals outside ui/theme/ regressed to $totalOutsideTheme (max allowed: 62)",
            totalOutsideTheme <= 62
        )
    }
}
