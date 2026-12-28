// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens.settings

import com.kostadinosk.pulsemesh.util.AppStrings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.R
import com.kostadinosk.pulsemesh.ui.theme.LocalPulseTokens
import com.kostadinosk.pulsemesh.ui.theme.pulseSurfaceCard
import com.kostadinosk.pulsemesh.util.DevicePreferences

/**
 * Task-oriented Quick Settings card extracted from monolithic SettingsScreen (Task 6 & 7):
 * Surfaces accessibility & privacy controls most users adjust directly.
 */
@Composable
fun SettingsQuickAccessCard(
    lang: String = "en",
    modifier: Modifier = Modifier
) {
    val tokens = LocalPulseTokens.current
    val p = tokens.palette
    val context = LocalContext.current
    val prefs = remember(context) { runCatching { DevicePreferences(context) }.getOrNull() }
    var reduceTransparency by remember { mutableStateOf(prefs?.reduceTransparency ?: false) }
    var reduceMotion by remember { mutableStateOf(prefs?.isReduceMotionEffective(context) ?: false) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .pulseSurfaceCard()
            .padding(16.dp)
            .testTag("settings_quick_access_card"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = AppStrings.tr(lang, "Quick Accessibility & Visuals", "Γρήγορη προσβασιμότητα και εμφάνιση"),
            color = p.textPrimary,
            fontWeight = FontWeight.Bold,
            fontSize = 14.sp
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.ui_reduce_transparency), color = p.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Text(AppStrings.tr(lang, "Use solid high-contrast surfaces instead of blur", "Συμπαγείς επιφάνειες υψηλής αντίθεσης αντί για θόλωμα"), color = p.textSecondary, fontSize = 11.sp, maxLines = 2)
            }
            Switch(
                checked = reduceTransparency,
                onCheckedChange = {
                    reduceTransparency = it
                    prefs?.reduceTransparency = it
                },
                modifier = Modifier.testTag("quick_reduce_transparency_switch")
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.ui_reduce_motion), color = p.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Text(AppStrings.tr(lang, "Disable bubbles, morphing, and shimmer animations", "Απενεργοποίηση φυσαλίδων, μεταμορφώσεων και λάμψεων"), color = p.textSecondary, fontSize = 11.sp, maxLines = 2)
            }
            Switch(
                checked = reduceMotion,
                onCheckedChange = {
                    reduceMotion = it
                    prefs?.reduceMotionOverride = it
                },
                modifier = Modifier.testTag("quick_reduce_motion_switch")
            )
        }
    }
}
