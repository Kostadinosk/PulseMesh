// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.theme

import android.content.Context
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.pow

enum class GlassTier {
    AGSL_LENS,
    RENDER_EFFECT_BLUR,
    TRANSLUCENT_GRADIENT
}

@Immutable
data class SurfaceElevations(
    val low: Dp = 1.dp,
    val medium: Dp = 4.dp,
    val high: Dp = 8.dp,
    val floating: Dp = 14.dp
)

@Immutable
data class ShadowStyle(
    val elevation: Dp = 6.dp,
    val ambientAlpha: Float = 0.16f,
    val spotAlpha: Float = 0.24f
)

@Immutable
data class CornerRadii(
    val small: Dp = 10.dp,
    val medium: Dp = 16.dp,
    val large: Dp = 24.dp,
    val pill: Dp = 999.dp
) {
    /** Concentric corner rule: inner radius = outer radius minus padding (clamped >= 4dp). */
    fun concentricInner(outer: Dp, padding: Dp): Dp = (outer - padding).coerceAtLeast(4.dp)
}

@Immutable
data class MotionTokens(
    val fastMs: Int = 140,
    val standardMs: Int = 260,
    val slowMs: Int = 420,
    val springDamping: Float = 0.82f,
    val springStiffness: Float = 420f,
    val reduceMotion: Boolean = false
) {
    fun duration(targetMs: Int): Int = if (reduceMotion) 0 else targetMs
}

/**
 * Single source of truth for glass surfaces, rim highlights, specular gloss, concentric radii,
 * motion, and emergency high-contrast colors across all PulseMesh themes.
 */
@Immutable
data class GlassTokens(
    val tier: GlassTier,
    val reduceTransparency: Boolean,
    val surfaceElevations: SurfaceElevations,
    val glassTint: Color,
    val glassBlurRadius: Dp,
    val glassBorderLight: Color,
    val glassBorderDark: Color,
    val specularHighlight: Color,
    val adaptiveTextScrim: Color,
    val shadowStyle: ShadowStyle,
    val cornerRadii: CornerRadii,
    val motion: MotionTokens,
    val emergencySolidRed: Color = Color(0xFF9B111E),
    val emergencyOnRed: Color = Color.White
) {
    companion object {
        val MAX_BLUR_RADIUS: Dp = 24.dp

        fun resolveGlassTier(
            apiLevel: Int = Build.VERSION.SDK_INT,
            reduceTransparency: Boolean = false,
            isLowPower: Boolean = false,
            fpsDegraded: Boolean = false
        ): GlassTier {
            if (reduceTransparency || isLowPower || fpsDegraded) {
                return GlassTier.TRANSLUCENT_GRADIENT
            }
            return when {
                apiLevel >= Build.VERSION_CODES.TIRAMISU -> GlassTier.AGSL_LENS
                apiLevel >= Build.VERSION_CODES.S -> GlassTier.RENDER_EFFECT_BLUR
                else -> GlassTier.TRANSLUCENT_GRADIENT
            }
        }

        fun isSystemReduceMotionEnabled(context: Context): Boolean {
            return runCatching {
                val scale = Settings.Global.getFloat(
                    context.contentResolver,
                    Settings.Global.ANIMATOR_DURATION_SCALE,
                    1f
                )
                scale == 0f
            }.getOrDefault(false)
        }

        fun forPalette(
            palette: PulseMeshPalette,
            apiLevel: Int = Build.VERSION.SDK_INT,
            reduceTransparency: Boolean = false,
            reduceMotion: Boolean = false,
            isLowPower: Boolean = false,
            fpsDegraded: Boolean = false
        ): GlassTokens {
            val tier = resolveGlassTier(apiLevel, reduceTransparency, isLowPower, fpsDegraded)
            val usesGlass = (palette.isAero || palette.isLiquidGlass) && !reduceTransparency
            val blurRadius = when {
                !usesGlass -> 0.dp
                tier == GlassTier.TRANSLUCENT_GRADIENT -> 0.dp
                palette.isLiquidGlass -> 22.dp
                else -> 16.dp
            }.coerceAtMost(MAX_BLUR_RADIUS)

            val tint = when {
                reduceTransparency -> palette.card.copy(alpha = 1f)
                palette.isLiquidGlass && !palette.isLight -> Color(0xB8101C30)
                palette.isLiquidGlass && palette.isLight -> Color(0xD8F2F7FD)
                palette.isDarkAero -> Color(0xC8092338)
                palette.isAero -> Color(0xDCEBF8FF)
                else -> palette.card
            }
            val borderLight = when {
                palette.isLiquidGlass && !palette.isLight -> Color(0x66E2F1FF)
                palette.isLiquidGlass && palette.isLight -> Color(0xE6FFFFFF)
                palette.isDarkAero -> Color(0x667CE6FF)
                palette.isAero -> Color(0xE6FFFFFF)
                else -> palette.borderBright
            }
            val borderDark = when {
                palette.isLight -> Color(0x2E0A2640)
                else -> Color(0x40000000)
            }
            val specular = when {
                reduceTransparency -> Color.Transparent
                palette.isLight -> Color(0xB3FFFFFF)
                else -> Color(0x33FFFFFF)
            }
            val scrim = if (palette.isLight) Color(0xD9FFFFFF) else Color(0xD9070D18)
            val radii = when {
                palette.isAero -> CornerRadii(small = 14.dp, medium = 20.dp, large = 26.dp, pill = 999.dp)
                palette.isLiquidGlass -> CornerRadii(small = 14.dp, medium = 22.dp, large = 28.dp, pill = 999.dp)
                else -> CornerRadii(small = 8.dp, medium = 14.dp, large = 20.dp, pill = 999.dp)
            }
            val motion = if (reduceMotion) {
                MotionTokens(fastMs = 0, standardMs = 0, slowMs = 0, springDamping = 1f, springStiffness = 10_000f, reduceMotion = true)
            } else {
                MotionTokens(reduceMotion = false)
            }
            return GlassTokens(
                tier = tier,
                reduceTransparency = reduceTransparency,
                surfaceElevations = SurfaceElevations(),
                glassTint = tint,
                glassBlurRadius = blurRadius,
                glassBorderLight = borderLight,
                glassBorderDark = borderDark,
                specularHighlight = specular,
                adaptiveTextScrim = scrim,
                shadowStyle = ShadowStyle(
                    elevation = if (palette.isAero || palette.isLiquidGlass) 8.dp else 3.dp,
                    ambientAlpha = if (palette.isLight) 0.12f else 0.24f,
                    spotAlpha = if (palette.isLight) 0.18f else 0.32f
                ),
                cornerRadii = radii,
                motion = motion
            )
        }

        /** WCAG 2.1 contrast ratio between two opaque colors (1.0 to 21.0). */
        fun contrastRatio(foreground: Color, background: Color): Double {
            fun channel(c: Float): Double =
                if (c <= 0.03928f) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
            fun lum(c: Color): Double =
                0.2126 * channel(c.red) + 0.7152 * channel(c.green) + 0.0722 * channel(c.blue)
            val l1 = lum(foreground)
            val l2 = lum(background)
            val lighter = maxOf(l1, l2)
            val darker = minOf(l1, l2)
            return (lighter + 0.05) / (darker + 0.05)
        }
    }
}

val LocalGlassTokens = staticCompositionLocalOf {
    GlassTokens.forPalette(DarkPulsePalette)
}
