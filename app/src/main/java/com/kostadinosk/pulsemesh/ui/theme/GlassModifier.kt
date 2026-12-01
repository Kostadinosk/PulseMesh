// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.theme

import android.graphics.RenderEffect as AndroidRenderEffect
import android.graphics.Shader
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Runtime budget & FPS watchdog for simultaneous backdrop blur layers:
 * - Caps active backdrop blur layers to [MAX_SIMULTANEOUS_BLUR_LAYERS] (2) so mid-range GPUs stay at 60 fps.
 * - Degrades automatically to non-blur frosted gradient if consecutive frame times exceed 20 ms.
 */
object GlassRuntimeBudget {
    const val MAX_SIMULTANEOUS_BLUR_LAYERS = 2
    private const val FRAME_DEGRADE_THRESHOLD_MS = 20.0
    private const val CONSECUTIVE_SLOW_FRAMES_TRIGGER = 5

    private val activeBlurLayers = AtomicInteger(0)
    private val fpsDegradedFlag = AtomicBoolean(false)
    private val slowFrameStreak = AtomicInteger(0)

    val isFpsDegraded: Boolean
        get() = fpsDegradedFlag.get()

    val currentBlurLayerCount: Int
        get() = activeBlurLayers.get()

    fun tryAcquireBlurSlot(): Boolean {
        if (fpsDegradedFlag.get()) return false
        while (true) {
            val cur = activeBlurLayers.get()
            if (cur >= MAX_SIMULTANEOUS_BLUR_LAYERS) return false
            if (activeBlurLayers.compareAndSet(cur, cur + 1)) return true
        }
    }

    fun releaseBlurSlot() {
        val next = activeBlurLayers.decrementAndGet()
        if (next < 0) activeBlurLayers.set(0)
    }

    fun recordFrameTimeMs(frameDurationMs: Double) {
        if (frameDurationMs > FRAME_DEGRADE_THRESHOLD_MS) {
            if (slowFrameStreak.incrementAndGet() >= CONSECUTIVE_SLOW_FRAMES_TRIGGER) {
                fpsDegradedFlag.set(true)
            }
        } else {
            slowFrameStreak.set(0)
        }
    }

    fun resetForTest() {
        activeBlurLayers.set(0)
        fpsDegradedFlag.set(false)
        slowFrameStreak.set(0)
    }
}

/**
 * Backdrop-only blur modifier for dedicated background layers BEHIND sibling foreground content.
 * Never attach this to a container that holds text, icons, or controls.
 */
fun Modifier.glassBackdropBlurOnly(
    blurRadius: Dp = 14.dp,
    enabled: Boolean = true
): Modifier = composed {
    val glass = LocalGlassTokens.current
    val wantsBlur = enabled &&
        !glass.reduceTransparency &&
        !GlassRuntimeBudget.isFpsDegraded &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    val hasSlot = remember(wantsBlur) {
        if (wantsBlur) GlassRuntimeBudget.tryAcquireBlurSlot() else false
    }
    DisposableEffect(hasSlot) {
        onDispose {
            if (hasSlot) GlassRuntimeBudget.releaseBlurSlot()
        }
    }

    if (hasSlot && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val px = blurRadius.value.coerceAtMost(GlassTokens.MAX_BLUR_RADIUS.value)
        this.graphicsLayer {
            renderEffect = AndroidRenderEffect.createBlurEffect(px, px, Shader.TileMode.CLAMP).asComposeRenderEffect()
        }
    } else {
        this
    }
}

/**
 * Shared frosted glass surface modifier for cards, rows, pills, and bars:
 * - NEVER applies a `RenderEffect` blur to `this.graphicsLayer`, so foreground text, icons,
 *   and controls stay 100% razor-sharp on every card and every API level (24 to 36).
 * - Renders consistent translucent frosted depth, specular top sheen, subtle inner glow,
 *   and top-left to bottom-right rim highlight across all cards on screen.
 * - Always renders emergency surfaces (`isEmergency = true`) 100% solid with >= 7:1 contrast.
 */
fun Modifier.glass(
    shape: Shape,
    cornerRadius: Dp = 22.dp,
    allowBlur: Boolean = true,
    isEmergency: Boolean = false,
    isOverLiveVideoOrMap: Boolean = false,
    accentTint: Color? = null
): Modifier = composed {
    val tokens = LocalPulseTokens.current
    val glass = LocalGlassTokens.current
    val p = tokens.palette

    // Emergency exception: SOS & security warnings NEVER use transparency.
    if (isEmergency) {
        return@composed this
            .clip(shape)
            .background(glass.emergencySolidRed, shape)
            .border(1.5.dp, glass.emergencyOnRed.copy(alpha = 0.85f), shape)
    }

    val baseTint = accentTint ?: glass.glassTint
    val topRim = glass.glassBorderLight
    val bottomRim = glass.glassBorderDark
    val specular = glass.specularHighlight
    val forceOpaque = glass.reduceTransparency || isOverLiveVideoOrMap || !allowBlur

    this
        .clip(shape)
        .drawBehind {
            // Consistent frosted glass gradient fill (never blurs child text or icons)
            val fillTop = if (forceOpaque) baseTint.copy(alpha = 0.98f) else baseTint
            val fillBottom = if (forceOpaque) {
                baseTint.copy(alpha = 1f)
            } else {
                baseTint.copy(alpha = (baseTint.alpha + 0.12f).coerceAtMost(0.95f))
            }
            drawRect(brush = Brush.verticalGradient(listOf(fillTop, fillBottom)))

            // Glossy top specular band (Aero gel sheen or Liquid Glass top refraction)
            if (!forceOpaque && (p.isAero || p.isLiquidGlass)) {
                val bandHeight = if (p.isAero) size.height * 0.42f else size.height * 0.26f
                drawRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(specular, Color.Transparent),
                        startY = 0f,
                        endY = bandHeight
                    ),
                    size = Size(size.width, bandHeight)
                )
            }
        }
        .drawWithContent {
            drawContent()
            // Crisp specular top-left -> bottom-right rim highlight
            val rPx = cornerRadius.toPx()
            drawRoundRect(
                brush = Brush.linearGradient(
                    colors = listOf(topRim, topRim.copy(alpha = 0.28f), bottomRim),
                    start = Offset.Zero,
                    end = Offset(size.width, size.height)
                ),
                cornerRadius = CornerRadius(rPx, rPx),
                style = Stroke(width = 1.dp.toPx())
            )
        }
}
