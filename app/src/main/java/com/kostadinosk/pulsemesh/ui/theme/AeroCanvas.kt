// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.theme

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.sin

/**
 * Frutiger Aero Light & Aero Night atmospheric Canvas backdrop (Task 3):
 * - Sky-blue to aqua-green gradient canvas (Light) or deep teal & navy canvas (Aero Night)
 * - Soft white light bloom + subtle slow-drifting bubbles and lens-flare bokeh orbs
 * - Zero image assets; completely static when `reduceMotion` is enabled.
 */
@Composable
fun AeroAtmosphereBackground(
    modifier: Modifier = Modifier
) {
    val tokens = LocalPulseTokens.current
    val glass = LocalGlassTokens.current
    val p = tokens.palette
    val reduceMotion = glass.motion.reduceMotion

    val driftPhase = if (reduceMotion) {
        0f
    } else {
        val transition = rememberInfiniteTransition(label = "aero_bubbles")
        val phase by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 18_000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "aero_bubble_phase"
        )
        phase
    }

    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        val isNight = p.isDarkAero || !p.isLight

        // 1. Base sky-to-aqua (Light) or deep teal-to-navy (Aero Night) gradient
        val bgStops = if (isNight) {
            arrayOf(
                0.00f to Color(0xFF04111E),
                0.38f to Color(0xFF08253A),
                0.76f to Color(0xFF0B374F),
                1.00f to Color(0xFF062133)
            )
        } else {
            arrayOf(
                0.00f to Color(0xFFC8ECFF),
                0.40f to Color(0xFFDDF6FF),
                0.76f to Color(0xFFCFF8EE),
                1.00f to Color(0xFFE5FBF7)
            )
        }
        drawRect(brush = Brush.verticalGradient(colorStops = bgStops))

        // 2. Soft white / aqua top light bloom
        val bloomColor = if (isNight) Color(0x3638CFFF) else Color(0xB8FFFFFF)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(bloomColor, Color.Transparent),
                center = Offset(w * 0.20f, h * 0.12f),
                radius = size.minDimension * 0.65f
            ),
            radius = size.minDimension * 0.65f,
            center = Offset(w * 0.20f, h * 0.12f)
        )

        // 3. Subtle lens-flare bokeh orbs & drifting bubbles (static when reduceMotion = true)
        val orbColor = if (isNight) Color(0x2A19E68C) else Color(0x55FFFFFF)
        val rimColor = if (isNight) Color(0x407CE6FF) else Color(0x88FFFFFF)
        val bubbles = listOf(
            Triple(0.16f, 0.28f, 38.dp.toPx()),
            Triple(0.78f, 0.22f, 52.dp.toPx()),
            Triple(0.64f, 0.68f, 44.dp.toPx()),
            Triple(0.26f, 0.80f, 30.dp.toPx()),
            Triple(0.86f, 0.84f, 34.dp.toPx())
        )
        bubbles.forEachIndexed { idx, (fx, fy, radius) ->
            val dy = if (reduceMotion) 0f else sin((driftPhase * 2f * PI + idx * 1.1).toDouble()).toFloat() * 14.dp.toPx()
            val cx = w * fx
            val cy = h * fy + dy
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(orbColor, Color.Transparent),
                    center = Offset(cx - radius * 0.25f, cy - radius * 0.25f),
                    radius = radius
                ),
                radius = radius,
                center = Offset(cx, cy)
            )
            drawCircle(
                color = rimColor,
                radius = radius * 0.92f,
                center = Offset(cx, cy),
                style = Stroke(width = 1.dp.toPx())
            )
        }
    }
}

/**
 * Glossy Frutiger Aero pill button with gel top highlight, 26dp capsule shape, and 48dp min target.
 */
@Composable
fun AeroGlossPillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Color? = null
) {
    val tokens = LocalPulseTokens.current
    val glass = LocalGlassTokens.current
    val shape = RoundedCornerShape(glass.cornerRadii.pill)
    val tint = accent ?: tokens.accentPrimary

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .heightIn(min = 48.dp)
            .glass(
                shape = shape,
                cornerRadius = 24.dp,
                allowBlur = !glass.reduceTransparency,
                accentTint = tint.copy(alpha = if (glass.reduceTransparency) 1f else 0.86f)
            )
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = text,
                color = if (tokens.isDark) Color.Black else Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp
            )
        }
    }
}
