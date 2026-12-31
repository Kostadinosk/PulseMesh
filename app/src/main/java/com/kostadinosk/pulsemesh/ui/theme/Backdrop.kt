// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.theme

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp

/**
 * What is behind the screens: water and a hill in Aero, soft colours in Liquid Glass, a grid in Field Ops, and a
 * plain colour in the others. It never moves.
 *
 * [calm] leaves out the bubbles and the bright wave lines. Use it where loose text, such as message times, can come low.
 */
fun Modifier.chatBackground(look: ChatLook, calm: Boolean = false): Modifier = drawWithCache {
    val art: DrawScope.() -> Unit = when (look.backdrop) {
        Backdrop.WATER -> water(look, calm)
        Backdrop.COLOURS -> colours(look)
        Backdrop.GRID -> grid(look)
        Backdrop.PLAIN -> ({ drawRect(look.base.last()) })
    }
    onDrawBehind(art)
}

/** The strongest colours of the drawing, over which panels and loose text must stay readable. */
internal fun backdropColours(look: ChatLook, calm: Boolean = false): List<Color> = when (look.backdrop) {
    Backdrop.WATER -> listOf(sea(look, calm), hill(look, calm)).map { it.compositeOver(look.base.last()) }
    Backdrop.COLOURS -> listOf(blue(look), green(look))
    else -> emptyList()
}

// Paler when calm: small grey text sits right on it.
private fun sea(look: ChatLook, calm: Boolean) =
    (if (look.isDark) Color(0xFF0D6A8C) else Color(0xFF5FC6EE)).copy(alpha = if (calm) 0.4f else 1f)
private fun hill(look: ChatLook, calm: Boolean) =
    (if (look.isDark) Color(0xFF0F7A5C) else Color(0xFF7DDFB8)).copy(alpha = if (calm) 0.4f else 1f)
private fun blue(look: ChatLook) = if (look.isDark) Color(0xFF1C4F80) else Color(0xFF9CC7EE)
private fun green(look: ChatLook) = if (look.isDark) Color(0xFF17524C) else Color(0xFFB9D9D3)

/** The drawings are 390 by 844: [x] and [y] give a point of them on this screen. */
private fun CacheDrawScope.water(look: ChatLook, calm: Boolean): DrawScope.() -> Unit {
    val w = size.width
    val h = size.height
    fun x(v: Float) = v / 390f * w
    fun y(v: Float) = v / 844f * h
    val dark = look.isDark
    val sky = Brush.verticalGradient(0f to look.base.first(), 0.6f to look.base.last(), 1f to look.base.last(), startY = 0f, endY = h)
    val sea = sea(look, calm)
    val hill = hill(look, calm)
    val glint = if (dark) Color(0xFF8FE6FF) else Color.White

    fun seaLine() = Path().apply {
        moveTo(x(0f), y(668f))
        cubicTo(x(90f), y(622f), x(170f), y(700f), x(260f), y(670f))
        cubicTo(x(350f), y(640f), x(360f), y(622f), x(390f), y(632f))
    }
    fun hillLine() = Path().apply {
        moveTo(x(0f), y(762f))
        cubicTo(x(80f), y(790f), x(150f), y(726f), x(240f), y(746f))
        cubicTo(x(330f), y(766f), x(350f), y(790f), x(390f), y(762f))
    }
    fun Path.filled() = apply { lineTo(w, h); lineTo(0f, h); close() }

    val seaBody = seaLine().filled()
    val hillBody = hillLine().filled()
    val seaEdge = seaLine()
    val hillEdge = hillLine()
    val seaFill = Brush.verticalGradient(listOf(sea.copy(alpha = sea.alpha * 0.75f), sea), startY = y(622f), endY = h)
    val hillFill = Brush.verticalGradient(listOf(hill.copy(alpha = hill.alpha * 0.85f), hill), startY = y(740f), endY = h)
    val stroke = Stroke(1.5.dp.toPx())
    val thin = Stroke(1.dp.toPx())

    class Bubble(val center: Offset, val radius: Float, val fill: Brush)
    val bubbles = if (calm) emptyList() else listOf(Triple(40f, 690f, 20.dp), Triple(362f, 668f, 34.dp), Triple(78f, 738f, 9.dp)).map { (bx, by, size) ->
        val r = size.toPx()
        val center = Offset(x(bx), y(by))
        Bubble(
            center, r,
            Brush.radialGradient(
                0f to Color.White.copy(alpha = 0.5f), 0.7f to Color.White.copy(alpha = 0.08f), 1f to Color.White.copy(alpha = 0.3f),
                center = center + Offset(-r * 0.3f, -r * 0.4f), radius = r * 1.5f
            )
        )
    }
    return {
        drawRect(sky)
        drawPath(seaBody, seaFill)
        if (!calm) drawPath(seaEdge, Color.White.copy(alpha = 0.6f), style = stroke)
        drawPath(hillBody, hillFill)
        if (!calm) drawPath(hillEdge, Color.White.copy(alpha = 0.55f), style = stroke)
        bubbles.forEach { b ->
            drawCircle(b.fill, b.radius, b.center)
            drawCircle(glint.copy(alpha = 0.45f), b.radius, b.center, style = thin)
            drawOval(
                Color.White.copy(alpha = 0.6f),
                topLeft = b.center + Offset(-b.radius * 0.66f, -b.radius * 0.65f), size = Size(b.radius * 0.72f, b.radius * 0.4f)
            )
        }
    }
}

/** Three soft bands: blue at the top, green rising to the right, blue at the bottom. */
private fun CacheDrawScope.colours(look: ChatLook): DrawScope.() -> Unit {
    val w = size.width
    val h = size.height
    val blue = blue(look)
    val green = green(look)
    fun Color.none() = copy(alpha = 0f)
    val top = Brush.linearGradient(
        0f to blue, 0.35f to blue, 1f to blue.none(), start = Offset(w * 0.45f, 0f), end = Offset(w * 0.58f, h * 0.19f)
    )
    val middle = Brush.linearGradient(
        0f to green.none(), 0.32f to green, 0.66f to green, 1f to green.none(),
        start = Offset(w * 0.36f, h * 0.50f), end = Offset(w * 0.62f, h * 0.90f)
    )
    val bottom = Brush.linearGradient(
        0f to blue.none(), 0.75f to blue, 1f to blue, start = Offset(w * 0.5f, h * 0.87f), end = Offset(w * 0.54f, h * 0.98f)
    )
    return {
        drawRect(look.base.last())
        drawRect(top)
        drawRect(middle)
        drawRect(bottom)
    }
}

private fun CacheDrawScope.grid(look: ChatLook): DrawScope.() -> Unit {
    val step = 26.dp.toPx()
    val line = 1.dp.toPx()
    val color = look.accent.copy(alpha = 0.06f)
    val lines = Path().apply {
        var at = step
        while (at < size.width) { moveTo(at, 0f); lineTo(at, size.height); at += step }
        at = step
        while (at < size.height) { moveTo(0f, at); lineTo(size.width, at); at += step }
    }
    val stroke = Stroke(line)
    return {
        drawRect(look.base.last())
        drawPath(lines, color, style = stroke)
    }
}
