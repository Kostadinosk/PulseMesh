// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.test.junit4.createComposeRule
import com.kostadinosk.pulsemesh.ui.theme.ChatLook
import com.kostadinosk.pulsemesh.ui.theme.GlassTokens
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.ui.theme.chatLook
import com.kostadinosk.pulsemesh.util.ThemeBrightness
import com.kostadinosk.pulsemesh.util.ThemePreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Depth on the five styles: text stays readable on every gradient, and reduce transparency is respected. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DepthLookTest {

    @get:Rule
    val compose = createComposeRule()

    private fun allLooks(reduceTransparency: Boolean): Map<String, ChatLook> {
        val looks = mutableMapOf<String, ChatLook>()
        compose.setContent {
            ThemePreset.entries.forEach { preset ->
                listOf(ThemeBrightness.LIGHT, ThemeBrightness.DARK).forEach { brightness ->
                    PulseMeshTheme(themePreset = preset, themeBrightness = brightness, reduceTransparency = reduceTransparency) {
                        looks["$preset $brightness"] = chatLook()
                    }
                }
            }
        }
        compose.waitForIdle()
        return looks
    }

    private fun assertReadable(where: String, text: Color, back: Color, atLeast: Double) {
        val ratio = GlassTokens.contrastRatio(text.compositeOver(back), back)
        assertTrue("$where: contrast $ratio", ratio >= atLeast)
    }

    @Test
    fun textStaysReadableOnEveryGradient() {
        val looks = allLooks(reduceTransparency = false)
        assertEquals(10, looks.size)
        looks.forEach { (name, look) ->
            // A label sits in the middle of a button, between the two ends of its gradient.
            listOf(0.3f, 0.5f, 0.7f).forEach { t ->
                assertReadable("$name button $t", look.onFill, lerp(look.fillTop, look.fillBottom, t), 4.4)
            }
            look.base.forEach { base ->
                listOf(look.cardTop, look.cardBottom).forEach { card ->
                    assertReadable("$name card title", look.ink, card.compositeOver(base), 4.5)
                    assertReadable("$name card line", look.muted, card.compositeOver(base), 4.5)
                }
            }
            assertTrue("$name has depth", look.cardTop != look.cardBottom && look.fillTop != look.fillBottom && look.gloss > 0f)
        }
    }

    @Test
    fun aeroAndLiquidGlassAreTheGlossiest() {
        val looks = allLooks(reduceTransparency = false)
        looks.forEach { (name, look) ->
            val full = name.startsWith("FRUTIGER_AERO") || name.startsWith("LIQUID_GLASS")
            assertEquals(name, full, look.gloss == 1f)
            assertEquals(name, full, look.canvas != null)
        }
    }

    @Test
    fun reduceTransparencyMakesEverySurfaceSolid() {
        allLooks(reduceTransparency = true).forEach { (name, look) ->
            listOf(look.cardTop, look.cardBottom, look.panel, look.nav, look.field, look.note, look.inBubble, look.outBubble, look.fillTop, look.fillBottom)
                .forEach { assertEquals(name, 1f, it.alpha, 0.001f) }
            assertTrue(name, look.glows.isEmpty() && look.canvas == null && look.gloss == 0f)
        }
    }
}
