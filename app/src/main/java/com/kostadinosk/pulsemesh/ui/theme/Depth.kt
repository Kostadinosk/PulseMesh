// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.theme

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.translate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp

/*
 * Depth for all five styles, in one place: raised cards, glossy buttons and icons, and glass bars.
 * Everything is drawn with gradients. Nothing here blurs, so long lists stay smooth.
 */

/** A soft shadow drawn only outside [outline], so it does not show through see-through cards. */
private fun DrawScope.softShadow(outline: Outline, path: Path, drop: Color) {
    val radius = when (outline) {
        is Outline.Rounded -> outline.roundRect.topLeftCornerRadius.x
        else -> 0f
    }
    clipPath(path, ClipOp.Difference) {
        for (step in 1..3) {
            val grow = step * 1.5.dp.toPx()
            drawRoundRect(
                color = drop.copy(alpha = drop.alpha / 3.6f),
                topLeft = Offset(-grow, -grow + 3.dp.toPx()),
                size = Size(size.width + grow * 2, size.height + grow * 2),
                cornerRadius = CornerRadius(radius + grow)
            )
        }
    }
}

/** The light top edge. */
private fun DrawScope.rimLight(outline: Outline, rim: Color) {
    drawOutline(
        outline,
        Brush.verticalGradient(listOf(rim, rim.copy(alpha = 0f)), endY = size.height * 0.5f),
        style = Stroke(width = 2.dp.toPx())
    )
}

private fun Modifier.surface(
    look: ChatLook,
    shape: Shape,
    top: Color,
    bottom: Color,
    border: Color?,
    dome: Boolean
): Modifier = drawWithCache {
    val outline = shape.createOutline(size, layoutDirection, this)
    val path = Path().apply { addOutline(outline) }
    val body = Brush.verticalGradient(listOf(top, bottom))
    val shine = if (dome && look.gloss > 0f) {
        Brush.verticalGradient(
            0f to Color.White.copy(alpha = 0.34f * look.gloss),
            0.36f to Color.White.copy(alpha = 0.04f * look.gloss),
            0.37f to Color.Transparent,
            0.72f to Color.Transparent,
            1f to Color.Black.copy(alpha = 0.16f * look.gloss)
        )
    } else null
    val width = look.borderWidth.toPx()
    onDrawBehind {
        softShadow(outline, path, look.drop)
        drawOutline(outline, body)
        if (shine != null) drawOutline(outline, shine)
        if (border != null && width > 0f) drawOutline(outline, border, style = Stroke(width))
        rimLight(outline, look.rim)
    }
}.clip(shape)

/** A card of its own for one chat, person or setting. [tint] colours a bubble or a field. */
fun Modifier.raised(
    look: ChatLook,
    shape: Shape = look.shape,
    tint: Color? = null,
    border: Color? = look.line
): Modifier = surface(
    look, shape,
    top = tint?.let { lerp(it, Color.White, 0.06f * look.depth).copy(alpha = it.alpha) } ?: look.cardTop,
    bottom = tint?.let { lerp(it, Color.Black, 0.07f * look.depth).copy(alpha = it.alpha) } ?: look.cardBottom,
    border = border, dome = false
)

/** A glossy button. Without a [color] it takes the style's primary fill. */
fun Modifier.glossy(look: ChatLook, shape: Shape = look.shape, color: Color? = null): Modifier = surface(
    look, shape,
    top = color?.let { lerp(it, Color.White, 0.10f * look.depth) } ?: look.fillTop,
    bottom = color?.let { lerp(it, Color.Black, 0.18f * look.depth) } ?: look.fillBottom,
    border = look.outLine ?: Color.White.copy(alpha = 0.3f * look.gloss), dome = true
)

/** The same shine laid over something that has its own colour: avatars, icons, the SOS button. */
fun Modifier.sheen(look: ChatLook, shape: Shape): Modifier = drawWithCache {
    val outline = shape.createOutline(size, layoutDirection, this)
    val path = Path().apply { addOutline(outline) }
    // Kept strong enough to show even with reduce transparency, where the white shine is off.
    val shine = Brush.verticalGradient(
        0f to Color.White.copy(alpha = 0.30f * look.gloss),
        0.44f to Color.White.copy(alpha = 0.06f * look.gloss),
        0.45f to Color.Transparent,
        0.6f to Color.Transparent,
        1f to Color.Black.copy(alpha = 0.10f + 0.14f * look.gloss)
    )
    onDrawWithContent {
        softShadow(outline, path, look.drop)
        drawContent()
        drawOutline(outline, shine)
        rimLight(outline, look.rim.copy(alpha = look.rim.alpha * 0.7f))
    }
}

/** A glass bar or sheet, built on the shared [glass] modifier. */
fun Modifier.glassBar(look: ChatLook, shape: Shape, tint: Color = look.nav): Modifier = drawWithCache {
    val outline = shape.createOutline(size, layoutDirection, this)
    val path = Path().apply { addOutline(outline) }
    onDrawBehind {
        clipPath(path, ClipOp.Difference) {
            for (step in 1..3) {
                drawRect(look.drop.copy(alpha = look.drop.alpha / 4f), Offset(0f, -step * 2.dp.toPx()), size)
            }
        }
    }
}.glass(shape = shape, cornerRadius = 0.dp, accentTint = tint)
    .drawWithCache {
        onDrawBehind { drawLine(look.rim, Offset.Zero, Offset(size.width, 0f), 1.5.dp.toPx()) }
    }

/** The Material button with the shine of the chosen style. Screens import it in place of `Button`. */
@Composable
fun DepthButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = ButtonDefaults.shape,
    colors: ButtonColors = ButtonDefaults.buttonColors(),
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    content: @Composable RowScope.() -> Unit
) {
    val look = chatLook()
    Button(
        onClick = onClick,
        modifier = if (enabled) modifier.sheen(look, InsetShape(shape)) else modifier,
        enabled = enabled,
        shape = shape,
        colors = colors,
        contentPadding = contentPadding,
        content = content
    )
}

/** A 40 dp button is laid out 48 dp high for touch: keep the shine on the part that is seen. */
private class InsetShape(private val shape: Shape) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: androidx.compose.ui.unit.LayoutDirection,
        density: androidx.compose.ui.unit.Density
    ): Outline {
        val height = with(density) { size.height.toDp() }
        val inset = if (height > 47.5.dp && height < 48.5.dp) with(density) { 4.dp.toPx() } else 0f
        val inner = shape.createOutline(Size(size.width, size.height - inset * 2), layoutDirection, density)
        return when (inner) {
            is Outline.Rectangle -> Outline.Rectangle(inner.rect.translate(0f, inset))
            is Outline.Rounded -> Outline.Rounded(inner.roundRect.translate(Offset(0f, inset)))
            is Outline.Generic -> Outline.Generic(Path().apply { addPath(inner.path, Offset(0f, inset)) })
        }
    }
}
