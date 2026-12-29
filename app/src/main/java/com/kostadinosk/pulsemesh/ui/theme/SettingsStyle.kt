// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max

val SettingsSafetyColor = Color(0xFFC81E2B)
val SettingsAdvancedColor = Color(0xFF56657A)

/**
 * Gives the Settings screens the colours and shapes of [chatLook]: their cards, buttons, switches and
 * fields read these, so the screens inside each category follow the style without their own code.
 * Surfaces are opaque, so dialogs stay readable.
 */
@Composable
fun SettingsStyle(content: @Composable () -> Unit) {
    // Read before the override: Clean Messenger takes its colours from the Material theme.
    val look = chatLook().opaque()
    val tokens = LocalPulseTokens.current
    val palette = tokens.palette.copy(
        background = look.base.last(), card = look.panel, surface = look.panel, surfaceVariant = look.field,
        border = look.line, textPrimary = look.ink, textSecondary = look.muted, textMuted = look.muted,
        topBarBg = look.nav
    )
    val scheme = MaterialTheme.colorScheme.copy(
        primary = look.accent, onPrimary = if (look.accent.luminance() > 0.35f) Color.Black else Color.White,
        background = look.base.last(), onBackground = look.ink, surface = look.panel, onSurface = look.ink,
        surfaceVariant = look.field, onSurfaceVariant = look.muted, outline = look.muted, outlineVariant = look.line
    )
    CompositionLocalProvider(
        LocalPulseTokens provides tokens.copy(
            palette = palette, accentPrimary = look.accent, cardShape = look.shape, buttonShape = look.shape,
            sheetShape = look.sheetShape, borderWidth = max(look.borderWidth, 0.75.dp), useMonospaceLabels = false
        ),
        LocalPulsePalette provides palette
    ) {
        MaterialTheme(colorScheme = scheme, shapes = MaterialTheme.shapes, typography = MaterialTheme.typography) {
            ChatTypography(content)
        }
    }
}
