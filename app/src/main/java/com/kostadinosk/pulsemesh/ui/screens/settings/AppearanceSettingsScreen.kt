// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens.settings

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.ui.theme.ChatLook
import com.kostadinosk.pulsemesh.ui.theme.LocalPulseTokens
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.ui.theme.bubble
import com.kostadinosk.pulsemesh.ui.theme.chatBackground
import com.kostadinosk.pulsemesh.ui.theme.chatLook
import com.kostadinosk.pulsemesh.ui.theme.raised
import com.kostadinosk.pulsemesh.util.AppStrings
import com.kostadinosk.pulsemesh.util.ThemeBrightness
import com.kostadinosk.pulsemesh.util.ThemePreset

/**
 * Appearance and language: the five styles with a small picture of each, light or dark, and the language.
 */
@Composable
fun AppearanceSettingsScreen(
    selectedPreset: ThemePreset,
    selectedBrightness: ThemeBrightness,
    appLanguage: String,
    onSelectPreset: (ThemePreset) -> Unit,
    onSelectBrightness: (ThemeBrightness) -> Unit,
    onSelectLanguage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val lang = appLanguage
    SettingsPage("appearance_settings_screen", modifier) {
        SettingsGroup(title = AppStrings.tr(lang, "Style", "Στυλ"), lineStart = 101.dp) {
            ThemePreset.entries.forEach { preset ->
                val selected = selectedPreset == preset
                val look = chatLook()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectable(selected = selected, role = Role.RadioButton) { onSelectPreset(preset) }
                        .testTag("theme_preset_${preset.name.lowercase()}")
                        .padding(horizontal = 15.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    StylePreview(preset, selectedBrightness)
                    Column(Modifier.weight(1f)) {
                        Text(preset.displayName, color = look.ink, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                        Text(styleInWords(preset, lang), color = look.muted, fontSize = 12.5.sp, lineHeight = 17.sp)
                    }
                    if (selected) {
                        Icon(Icons.Default.Check, contentDescription = null, tint = look.accent, modifier = Modifier.size(22.dp))
                    } else {
                        Spacer(Modifier.size(22.dp))
                    }
                }
            }
        }
        SettingsGroup(title = AppStrings.tr(lang, "Light or dark", "Φωτεινό ή σκούρο")) {
            ThemeBrightness.entries.forEach { mode ->
                SettingsChoiceRow(
                    title = AppStrings.option(lang, mode.displayName),
                    selected = selectedBrightness == mode,
                    onSelect = { onSelectBrightness(mode) },
                    modifier = Modifier.testTag("theme_brightness_${mode.name.lowercase()}")
                )
            }
        }
        SettingsGroup(title = AppStrings.tr(lang, "Language", "Γλώσσα")) {
            listOf("en" to "English", "el" to "Ελληνικά").forEach { (code, label) ->
                SettingsChoiceRow(
                    title = label,
                    selected = appLanguage.equals(code, ignoreCase = true),
                    onSelect = { onSelectLanguage(code) },
                    modifier = Modifier.testTag("lang_choice_$code")
                )
            }
        }
    }
}

private fun styleInWords(preset: ThemePreset, lang: String): String = when (preset) {
    ThemePreset.LIQUID_GLASS -> AppStrings.tr(lang, "See-through panels over soft colours", "Διάφανα πλαίσια πάνω σε απαλά χρώματα")
    ThemePreset.PRACTICAL_TACTICAL -> AppStrings.tr(lang, "Plain solid panels in olive green", "Απλά συμπαγή πλαίσια σε λαδί πράσινο")
    ThemePreset.CLEAN_MESSENGER -> AppStrings.tr(lang, "Simple and calm, like a messenger", "Απλό και ήρεμο, σαν εφαρμογή μηνυμάτων")
    ThemePreset.FIELD_OPS_HUD -> AppStrings.tr(lang, "Green, with cut corners and a grid", "Πράσινο, με κομμένες γωνίες και πλέγμα")
    ThemePreset.FRUTIGER_AERO -> AppStrings.tr(lang, "Glossy buttons over sky and water", "Γυαλιστερά κουμπιά πάνω σε ουρανό και νερό")
}

/** A small true picture of a style, drawn with its own background and materials. */
@Composable
private fun StylePreview(preset: ThemePreset, brightness: ThemeBrightness) {
    PulseMeshTheme(themePreset = preset, themeBrightness = brightness) {
        val look = chatLook()
        Column(
            modifier = Modifier
                .size(width = 72.dp, height = 60.dp)
                .clip(RoundedCornerShape(12.dp))
                .chatBackground(look)
                .border(1.dp, look.hairline, RoundedCornerShape(12.dp))
                .padding(6.dp)
                .clearAndSetSemantics {},
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Box(Modifier.fillMaxWidth().height(13.dp).raised(look, small(look.panelShape, look)))
            Box(Modifier.width(34.dp).height(11.dp).bubble(look, outgoing = false, shape = small(look.bubbleShape, look)))
            Box(Modifier.align(Alignment.End).width(38.dp).height(11.dp).bubble(look, outgoing = true, shape = small(look.bubbleShape, look)))
        }
    }
}

/** The corners of [shape] at a fifth of their size, for the small picture. */
private fun small(shape: Shape, look: ChatLook): Shape =
    if (shape is CutCornerShape) CutCornerShape(topEnd = look.cut / 3, bottomStart = look.cut / 3) else RoundedCornerShape(look.bubbleRadius / 4)

@Preview(name = "Appearance Settings Liquid Glass Dark", showBackground = true)
@Composable
fun PreviewAppearanceSettingsDark() {
    PulseMeshTheme(themePreset = ThemePreset.LIQUID_GLASS, themeBrightness = ThemeBrightness.DARK) {
        Surface(color = LocalPulseTokens.current.palette.background) {
            AppearanceSettingsScreen(
                selectedPreset = ThemePreset.LIQUID_GLASS,
                selectedBrightness = ThemeBrightness.DARK,
                appLanguage = "en",
                onSelectPreset = {},
                onSelectBrightness = {},
                onSelectLanguage = {}
            )
        }
    }
}
