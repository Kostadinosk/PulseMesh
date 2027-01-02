// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.theme

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.translate
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/*
 * The materials of all five styles, in one place: panels, buttons, bubbles and bars.
 * Everything is drawn with plain shapes and gradients prepared once. Nothing here blurs, so long lists stay smooth.
 */

/**
 * A soft shadow is a few outlines of growing size on top of each other: how far each grows, as a part of the blur, and
 * how much of the shadow it carries (a bell curve). The smaller ones show where the shadow is moved down.
 */
private val SHADOW_STEPS = listOf(
    -0.72f to 0.05f, -0.54f to 0.09f, -0.36f to 0.13f, -0.18f to 0.16f, 0f to 0.17f, 0.18f to 0.15f, 0.36f to 0.11f, 0.54f to 0.08f, 0.76f to 0.05f
)

/** A strong, wide shadow over something light, like a dark bar over the map, would show the outlines as rings. */
private val FINE_SHADOW_STEPS = SHADOW_STEPS.flatMap { (part, weight) ->
    listOf(-0.06f, 0f, 0.06f).map { part + it to weight / 3 }
}

/** Far enough past an open side of a panel slice that no corner or shadow end comes back into the row. */
private val BEYOND = 72.dp

private fun Outline.moved(x: Float, y: Float): Outline = when (this) {
    is Outline.Rectangle -> Outline.Rectangle(rect.translate(x, y))
    is Outline.Rounded -> Outline.Rounded(roundRect.translate(Offset(x, y)))
    is Outline.Generic -> Outline.Generic(Path().apply { addPath(path, Offset(x, y)) })
}

private fun Outline.asPath() = Path().apply { addOutline(this@asPath) }

/** Everything drawn for one surface: [behind] goes under the content, [body] is the surface itself. */
private class Slab(val behind: DrawScope.() -> Unit, val body: DrawScope.() -> Unit)

/**
 * Prepares one surface. A surface that is not [first] or not [last] is a slice of a taller one: that side has
 * no corners, edge or shadow end, so slices on top of each other look like one piece.
 */
private fun CacheDrawScope.slab(
    shape: Shape, fill: Fill?, edge: Color, edgeWidth: Dp, lift: Lift, first: Boolean = true, last: Boolean = true
): Slab {
    val beyond = BEYOND.toPx()
    val top = if (first) 0f else -beyond
    val full = Size(size.width, size.height - top + if (last) 0f else beyond)
    val outline = shape.createOutline(full, layoutDirection, this).moved(0f, top)
    val path = outline.asPath()
    val brush = fill?.slice(first, last)?.brush(size.height)
    val width = edgeWidth.toPx()
    val edgePath = if (edge.alpha > 0f && width > 0f && full.width > width && full.height > width) {
        shape.createOutline(Size(full.width - width, full.height - width), layoutDirection, this).moved(width / 2, top + width / 2).asPath()
    } else null
    val edgeStroke = Stroke(width)

    // The part of the surface that is not covered by the same surface moved by [by].
    fun rim(by: Float): Path = Path.combine(PathOperation.Difference, path, Path().apply { addPath(path, Offset(0f, by)) })
    val shine = if (lift.shine.alpha > 0f && first) rim(width + 1.dp.toPx()) else null
    val press = if (lift.press.alpha > 0f && first) listOf(0.25f, 0.5f, 0.75f, 1f).map { rim(width + lift.pressDepth.toPx() * it) } else emptyList()
    val underline = if (lift.underline.alpha > 0f && last) rim(-(width + 2.dp.toPx())) else null
    val pressColor = lift.press.copy(alpha = lift.press.alpha * 0.3f)

    val corner = (outline as? Outline.Rounded)?.roundRect?.topLeftCornerRadius?.x?.coerceAtMost(minOf(full.width, full.height) / 2) ?: 0f
    val blur = lift.blur.toPx()
    val dy = lift.dy.toPx()
    // Outlines that stay hidden under the surface are not drawn.
    val steps = if (lift.shadow.alpha > 0.3f && blur > 12.dp.toPx()) FINE_SHADOW_STEPS else SHADOW_STEPS
    val shadowSteps = steps.filter { (part, _) -> blur * part + dy > 0f && full.minDimension + blur * part * 2 > 0f }
    val solidEdge = lift.shadow.alpha > 0f && blur == 0f && dy > 0f
    val soft = lift.shadow.alpha > 0f && blur > 0f
    val seeThrough = fill != null && !fill.isOpaque
    val one = 1.dp.toPx()

    fun DrawScope.grown(by: Float, down: Float, color: Color) = drawRoundRect(
        color = color,
        topLeft = Offset(-by, top - by + down),
        size = Size(full.width + by * 2, full.height + by * 2),
        cornerRadius = CornerRadius((corner + by).coerceAtLeast(0f))
    )
    val drawShadow: DrawScope.() -> Unit = {
        if (soft) {
            shadowSteps.forEach { (part, weight) ->
                grown(blur * part, dy, lift.shadow.copy(alpha = lift.shadow.alpha * weight))
            }
        }
        if (lift.contact.alpha > 0f) grown(one * 0.5f, one, lift.contact)
    }
    val slice = !first || !last
    val clip = Rect(-beyond, if (first) -beyond else 0f, size.width + beyond, if (last) size.height + beyond else size.height)
    fun inSlice(draw: DrawScope.() -> Unit): DrawScope.() -> Unit =
        if (slice) ({ clipRect(clip.left, clip.top, clip.right, clip.bottom) { draw() } }) else draw

    return Slab(
        behind = inSlice {
            if (solidEdge) translate(0f, dy) { drawPath(path, lift.shadow) }
            if (soft || lift.contact.alpha > 0f) {
                // Kept outside the surface, so it does not show through a see-through one.
                if (seeThrough) clipPath(path, ClipOp.Difference) { drawShadow() } else drawShadow()
            }
        },
        body = inSlice {
            if (brush != null) drawPath(path, brush)
            if (shine != null) drawPath(shine, lift.shine)
            press.forEach { drawPath(it, pressColor) }
            if (underline != null) drawPath(underline, lift.underline)
            if (edgePath != null) drawPath(edgePath, edge, style = edgeStroke)
        }
    )
}

private fun Modifier.surface(shape: Shape, fill: Fill, edge: Color, edgeWidth: Dp, lift: Lift): Modifier = drawWithCache {
    val slab = slab(shape, fill, edge, edgeWidth, lift)
    onDrawBehind {
        slab.behind(this)
        slab.body(this)
    }
}.clip(shape)

/** The material of panels, pills and fields. [tint] gives it a plain colour instead. */
fun Modifier.raised(look: ChatLook, shape: Shape = look.shape, tint: Color? = null, border: Color? = look.edge): Modifier =
    surface(shape, tint?.let { Fill(it) } ?: look.material, border ?: Color.Transparent, look.borderWidth, look.lift)

/**
 * One row of a panel whose rows are separate items of a LazyColumn. Give every item of the panel this modifier,
 * after the side margin, and the rows look like one panel:
 * `Modifier.padding(horizontal = PanelMargin).panelRow(look, first = i == 0, last = i == rows.lastIndex)`.
 * Put a [com.kostadinosk.pulsemesh.ui.components.Hairline] on top of every row but the first, and no space between items.
 */
fun Modifier.panelRow(look: ChatLook, first: Boolean, last: Boolean): Modifier = drawWithCache {
    val slab = slab(look.panelShape, look.material, look.edge, look.borderWidth, look.lift, first, last)
    onDrawBehind {
        slab.behind(this)
        slab.body(this)
    }
}.clip(if (first && last) look.panelShape else PanelSliceShape(look.panelShape, first, last))

/** The outline of one row of a panel: only the first and the last row have corners. */
private data class PanelSliceShape(val panel: Shape, val first: Boolean, val last: Boolean) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        if (!first && !last) return Outline.Rectangle(Rect(0f, 0f, size.width, size.height))
        val beyond = with(density) { BEYOND.toPx() }
        return panel.createOutline(Size(size.width, size.height + beyond), layoutDirection, density).moved(0f, if (first) 0f else -beyond)
    }
}

/** A neutral button: the round icon buttons and the grey call controls. */
fun Modifier.pressable(look: ChatLook, shape: Shape = look.buttonShape): Modifier =
    surface(shape, look.button, look.edge, look.borderWidth, look.buttonLift)

/** The one main button of a screen. [color] gives another colour, shaded the way this style shades buttons. */
fun Modifier.glossy(look: ChatLook, shape: Shape = look.shape, color: Color? = null): Modifier =
    if (color == null) surface(shape, look.primary, look.primaryEdge, 1.dp, look.primaryLift)
    else surface(shape, look.shade(color), Color.Transparent, 0.dp, look.buttonLift)

/** SOS and "End call". */
fun Modifier.danger(look: ChatLook, shape: Shape = look.buttonShape): Modifier =
    surface(shape, look.red, look.redEdge, 1.dp, look.redLift)

/** The chosen tab or segment inside a bar. */
fun Modifier.chosen(look: ChatLook, shape: Shape): Modifier =
    surface(shape, look.selected, Color.Transparent, 0.dp, look.selectedLift)

/** The round hollow the talk button sits in. */
fun Modifier.hollow(look: ChatLook, shape: Shape): Modifier =
    surface(shape, look.well, if (look.cut > 0.dp) look.edge else Color.Transparent, 1.dp, look.wellLift)

/** A message. */
fun Modifier.bubble(look: ChatLook, outgoing: Boolean, shape: Shape = look.bubbleShape): Modifier = surface(
    shape, if (outgoing) look.outFill else look.inFill, if (outgoing) look.outEdge else look.edge, look.borderWidth, look.bubbleLift
)

/** A bar or sheet that content passes under: nearly solid, so what is beneath does not mix with its text. */
fun Modifier.glassBar(look: ChatLook, shape: Shape): Modifier =
    surface(shape, look.bar, look.edge, look.borderWidth, look.lift)

/** The shine and shadow of an avatar, laid over something that has its own colour. */
fun Modifier.sheen(look: ChatLook, shape: Shape): Modifier = overlay(look, shape, look.avatarLift)

private fun Modifier.overlay(look: ChatLook, shape: Shape, lift: Lift): Modifier = drawWithCache {
    val under = slab(shape, null, Color.Transparent, 0.dp, lift.copy(shine = Color.Transparent))
    val over = slab(shape, look.avatarShine, Color.Transparent, 0.dp, Lift(shine = lift.shine))
    onDrawWithContent {
        under.behind(this)
        drawContent()
        over.body(this)
    }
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
        modifier = if (enabled) modifier.overlay(look, InsetShape(shape), look.buttonLift) else modifier,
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
        layoutDirection: LayoutDirection,
        density: Density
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
