// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.kostadinosk.pulsemesh.ui.theme.Backdrop
import com.kostadinosk.pulsemesh.ui.theme.ChatLook
import com.kostadinosk.pulsemesh.ui.theme.GlassTokens
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.ui.theme.backdropColours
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

/** The materials of the five styles: text stays readable on every one, and reduce transparency is respected. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DepthLookTest {

    @get:Rule
    val compose = createComposeRule()

    private var seen: Map<String, ChatLook> = emptyMap()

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
        seen = looks
        return looks
    }

    private val allLooksOpaque: Map<String, ChatLook>
        get() = seen.entries.associate { "${it.key} reduced" to it.value.opaque() }

    private val unreadable = mutableListOf<String>()

    private fun checkReadable(where: String, text: Color, back: Color, atLeast: Double) {
        val ratio = GlassTokens.contrastRatio(text.compositeOver(back), back)
        if (ratio < atLeast) unreadable += "$where: contrast $ratio"
    }

    /** Where a panel can lie in this look: the plain background and the strongest colours drawn on it. */
    private fun grounds(look: ChatLook) = look.base + backdropColours(look)

    @Test
    fun textStaysReadableOnEveryMaterial() {
        val looks = allLooks(reduceTransparency = false) + allLooksOpaque
        assertEquals(20, looks.size)
        looks.forEach { (name, look) ->
            val ends = listOf(0f, 0.5f, 1f)
            for (ground in grounds(look)) for (t in ends) {
                for ((part, fill) in listOf("panel" to look.material, "bar" to look.bar)) {
                    val back = fill.at(t).compositeOver(ground)
                    checkReadable("$name title on $part $t", look.ink, back, 4.5)
                    checkReadable("$name line on $part $t", look.muted, back, 4.5)
                    checkReadable("$name accent on $part $t", look.accent, back, 4.5)
                    checkReadable("$name chosen tab in $part $t", look.accent, look.selected.at(t).compositeOver(back), 4.5)
                }
                val panel = look.material.at(t).compositeOver(ground)
                checkReadable("$name line in field", look.muted, look.field.compositeOver(panel), 4.5)
                checkReadable("$name received message $t", look.ink, look.inFill.at(t).compositeOver(ground), 4.5)
                checkReadable("$name sent message $t", look.onOutBubble, look.outFill.at(t).compositeOver(ground), 4.5)
            }
            // A label sits in the middle of a button, between the light top and the lower end of its fill.
            listOf(0.33f, 0.42f, 0.495f, 0.5f, 0.6f, 0.67f).forEach { t ->
                checkReadable("$name button $t", look.onFill, look.primary.at(t), 4.5)
                checkReadable("$name SOS $t", Color.White, look.red.at(t), 4.5)
            }
            checkReadable("$name badge", look.onBadge, look.badge, 4.5)
            // Text straight on the background, as in an open chat.
            (look.base + backdropColours(look, calm = true)).forEach { checkReadable("$name loose text", look.muted, it, 4.5) }
        }
        assertEquals(emptyList<String>(), unreadable)
    }

    @Test
    fun everyStyleHasItsOwnMaterial() {
        val looks = allLooks(reduceTransparency = false)
        assertEquals(10, looks.size)
        looks.forEach { (name, look) ->
            when {
                name.startsWith("FRUTIGER_AERO") -> {
                    // The hard break of Aero glass, half way down.
                    assertTrue(name, look.primary.stops.any { it.first == 0.49f } && look.primary.stops.any { it.first == 0.5f })
                    assertEquals(name, Backdrop.WATER, look.backdrop)
                }
                name.startsWith("LIQUID_GLASS") -> {
                    assertTrue(name, !look.material.isOpaque && !look.primary.isFlat)
                    assertEquals(name, Backdrop.COLOURS, look.backdrop)
                }
                name.startsWith("CLEAN_MESSENGER") -> assertTrue(name, look.primary.isFlat && look.material.isFlat && look.backdrop == Backdrop.PLAIN)
                name.startsWith("PRACTICAL_TACTICAL") -> {
                    assertTrue(name, look.primary.isFlat && look.material.isFlat && look.backdrop == Backdrop.PLAIN)
                    assertTrue("$name has a solid lower edge", look.lift.blur == 0.dp && look.lift.dy == 2.dp && look.primaryLift.dy == 3.dp)
                }
                else -> assertTrue(name, look.cut == 12.dp && look.monoMeta && look.backdrop == Backdrop.GRID)
            }
        }
    }

    @Test
    fun reduceTransparencyMakesEverySurfaceSolid() {
        allLooks(reduceTransparency = true).forEach { (name, look) ->
            listOf(look.material, look.bar, look.button, look.primary, look.red, look.selected, look.well, look.inFill, look.outFill)
                .forEach { assertTrue(name, it.isOpaque) }
            assertEquals(name, 1f, look.field.alpha, 0.001f)
            assertEquals(name, Backdrop.PLAIN, look.backdrop)
        }
    }

    @Test
    fun panelSlicesMeetInTheSameColour() {
        allLooks(reduceTransparency = false).forEach { (name, look) ->
            val first = look.material.slice(first = true, last = false)
            val middle = look.material.slice(first = false, last = false)
            val last = look.material.slice(first = false, last = true)
            assertEquals(name, first.at(1f), middle.at(0f))
            assertEquals(name, middle.at(1f), last.at(0f))
            assertEquals(name, look.material.at(0f), first.at(0f))
            assertEquals(name, look.material.at(1f), last.at(1f))
        }
    }
}
