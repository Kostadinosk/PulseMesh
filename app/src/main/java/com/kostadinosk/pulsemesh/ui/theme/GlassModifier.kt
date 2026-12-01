// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.theme

import android.graphics.RenderEffect as AndroidRenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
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
 * Runtime budget & FPS watchdog for simultaneous glass blur layers (Task 5):
 * - Caps active blur layers to [MAX_SIMULTANEOUS_BLUR_LAYERS] (2) so mid-range GPUs stay at 60 fps.
 * - Degrades automatically to translucent gradient fallback if consecutive frame times exceed 20 ms.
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
 * Subtle AGSL edge-refraction lens shader for API 33+ Glass controls (Task 4 & 5).
 * Degrades cleanly to RenderEffect blur on API 31-32 and translucent gradient on API 24-30.
 */
private const val GLASS_LENS_AGSL = """
    uniform shader content;
    uniform float2 resolution;
    half4 main(float2 fragCoord) {
        float2 uv = fragCoord / max(resolution, float2(1.0, 1.0));
        float2 centered = uv - 0.5;
        float dist = length(centered);
        float edgeMask = smoothstep(0.32, 0.50, dist);
        float2 offset = centered * edgeMask * 2.2;
        half4 c = content.eval(fragCoord + offset);
        // Subtle saturation & specular lift along rim
        half luma = dot(c.rgb, half3(0.299, 0.587, 0.114));
        half3 sat = mix(half3(luma), c.rgb, 1.12);
        return half4(clamp(sat + half3(edgeMask * 0.04), 0.0, 1.0), c.a);
    }
"""

/**
 * Shared backdrop glass modifier (Task 5):
 * - NEVER uses `Modifier.blur()` on foreground text/icons.
 * - Uses a backdrop-only `graphicsLayer` with `RenderEffect` (API 31+) or `AGSL RuntimeShader` (API 33+)
 *   when [allowBlur] is true, [isEmergency] is false, and a blur slot is available in [GlassRuntimeBudget].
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

    val wantsBlur = allowBlur &&
        !isOverLiveVideoOrMap &&
        !glass.reduceTransparency &&
        glass.glassBlurRadius > 0.dp &&
        !GlassRuntimeBudget.isFpsDegraded &&
        (p.isAero || p.isLiquidGlass)

    val hasSlot = remember(wantsBlur) {
        if (wantsBlur) GlassRuntimeBudget.tryAcquireBlurSlot() else false
    }
    DisposableEffect(hasSlot) {
        onDispose {
            if (hasSlot) GlassRuntimeBudget.releaseBlurSlot()
        }
    }

    val effectiveTier = if (hasSlot) glass.tier else GlassTier.TRANSLUCENT_GRADIENT
    val baseTint = accentTint ?: glass.glassTint
    val topRim = glass.glassBorderLight
    val bottomRim = glass.glassBorderDark
    val specular = glass.specularHighlight

    val backdropModifier = if (hasSlot && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val radiusPx = glass.glassBlurRadius.value.coerceAtMost(GlassTokens.MAX_BLUR_RADIUS.value)
        Modifier.graphicsLayer {
            clip = true
            this.shape = shape
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && effectiveTier == GlassTier.AGSL_LENS && p.isLiquidGlass) {
                runCatching {
                    val shader = RuntimeShader(GLASS_LENS_AGSL).apply {
                        setFloatUniform("resolution", size.width.coerceAtLeast(1f), size.height.coerceAtLeast(1f))
                    }
                    val blur = AndroidRenderEffect.createBlurEffect(radiusPx, radiusPx, Shader.TileMode.CLAMP)
                    val lens = AndroidRenderEffect.createRuntimeShaderEffect(shader, "content")
                    renderEffect = AndroidRenderEffect.createChainEffect(lens, blur).asComposeRenderEffect()
                }.onFailure {
                    renderEffect = AndroidRenderEffect.createBlurEffect(radiusPx, radiusPx, Shader.TileMode.CLAMP).asComposeRenderEffect()
                }
            } else {
                renderEffect = AndroidRenderEffect.createBlurEffect(radiusPx, radiusPx, Shader.TileMode.CLAMP).asComposeRenderEffect()
            }
        }
    } else {
        Modifier
    }

    this
        .clip(shape)
        .then(backdropModifier)
        .drawBehind {
            // Translucent or opaque-fallback gradient fill
            val fillTop = if (glass.reduceTransparency) baseTint.copy(alpha = 1f) else baseTint
            val fillBottom = if (glass.reduceTransparency) {
                baseTint.copy(alpha = 1f)
            } else {
                baseTint.copy(alpha = (baseTint.alpha + 0.10f).coerceAtMost(0.96f))
            }
            drawRect(brush = Brush.verticalGradient(listOf(fillTop, fillBottom)))

            // Glossy top specular band (Aero gel sheen or subtle Liquid Glass refraction)
            if (!glass.reduceTransparency && (p.isAero || p.isLiquidGlass)) {
                val bandHeight = if (p.isAero) size.height * 0.44f else size.height * 0.28f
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
            // Specular top-left -> bottom-right rim highlight
            val rPx = cornerRadius.toPx()
            drawRoundRect(
                brush = Brush.linearGradient(
                    colors = listOf(topRim, topRim.copy(alpha = 0.25f), bottomRim),
                    start = Offset.Zero,
                    end = Offset(size.width, size.height)
                ),
                cornerRadius = CornerRadius(rPx, rPx),
                style = Stroke(width = 1.dp.toPx())
            )
        }
}
