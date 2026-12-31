// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.util.ThemePreset

/** Letter avatars, one colour per person or chat. */
val AvatarColors = listOf(
    Color(0xFF7B4CC4), Color(0xFF0D8573), Color(0xFFC2571A), Color(0xFF3B62C0), Color(0xFFB83A73), Color(0xFF0F7A94)
)
val EveryoneAvatarColor = Color(0xFF1769D2)
/** The "Unverified" mark on a light background, darker than the palette's amber so it can be read. */
val UnverifiedOnLight = Color(0xFF92400E)

/** A colour from top to bottom: flat, shaded, or with the hard break of Aero glass. */
@Immutable
data class Fill(val stops: List<Pair<Float, Color>>) {
    constructor(flat: Color) : this(listOf(0f to flat))
    constructor(top: Color, bottom: Color) : this(listOf(0f to top, 1f to bottom))

    val isFlat: Boolean get() = stops.size == 1
    val isOpaque: Boolean get() = stops.all { it.second.alpha == 1f }

    /** The colour at [t], 0 at the top and 1 at the bottom. */
    fun at(t: Float): Color {
        val next = stops.indexOfFirst { it.first >= t }
        if (next == -1) return stops.last().second
        if (next == 0) return stops.first().second
        val (from, a) = stops[next - 1]
        val (to, b) = stops[next]
        return if (to == from) b else lerp(a, b, (t - from) / (to - from))
    }

    fun brush(height: Float): Brush =
        if (isFlat) SolidColor(stops[0].second) else Brush.verticalGradient(*stops.toTypedArray(), startY = 0f, endY = height)

    /** Laid over [back] and solid. */
    fun over(back: Color) = Fill(stops.map { it.first to it.second.compositeOver(back) })

    /** The part of this fill for one row of a panel: the shade runs through the first and the last row. */
    fun slice(first: Boolean, last: Boolean): Fill = when {
        isFlat || (first && last) -> this
        first -> Fill(at(0f), at(0.5f))
        last -> Fill(at(0.5f), at(1f))
        else -> Fill(at(0.5f))
    }
}

/** How something stands out from what is behind it. Drawn by Depth.kt without any blur. */
@Immutable
data class Lift(
    /** With [blur] 0 this is a solid lower edge of [dy], otherwise a soft shadow or a glow. */
    val shadow: Color = Color.Transparent,
    val blur: Dp = 0.dp,
    val dy: Dp = 0.dp,
    /** A thin tight shadow right at the edge. */
    val contact: Color = Color.Transparent,
    /** A light line inside the top edge. */
    val shine: Color = Color.Transparent,
    /** A shadow inside the top edge, for something pressed in. */
    val press: Color = Color.Transparent,
    val pressDepth: Dp = 2.dp,
    /** A line inside the bottom edge. */
    val underline: Color = Color.Transparent
)

/** What is behind the screens. See Backdrop.kt. */
enum class Backdrop { PLAIN, WATER, COLOURS, GRID }

/** How a plain colour becomes a button in this style. */
enum class Gloss { FLAT, SOFT, HARD }

/**
 * The look of one app style, light or dark: colours, materials and shapes. Every screen takes them from
 * [chatLook]. Use the modifiers in Depth.kt and the parts in LookParts.kt to draw with them.
 */
@Immutable
data class ChatLook(
    val base: List<Color>,
    val backdrop: Backdrop = Backdrop.PLAIN,
    val isDark: Boolean,
    val ink: Color,
    val muted: Color,
    val accent: Color,
    val onAccent: Color,
    val online: Color,
    val amber: Color,
    /** Between rows of one panel. */
    val hairline: Color,
    /** The gap around small avatars and presence dots: close to the panel colour. */
    val ring: Color,
    /** Every panel, pill and field. */
    val material: Fill,
    /** The same material for bars with content passing beneath: nearly solid, so text under it does not show. */
    val bar: Fill,
    val edge: Color,
    val lift: Lift,
    val button: Fill,
    val buttonLift: Lift,
    val primary: Fill,
    val onFill: Color,
    val primaryEdge: Color,
    val primaryLift: Lift,
    val red: Fill,
    val redEdge: Color,
    val redLift: Lift,
    val selected: Fill,
    val selectedLift: Lift = Lift(),
    /** The ring around the talk button. */
    val well: Fill,
    val wellLift: Lift = Lift(),
    /** A field or note inside a panel. */
    val field: Color,
    val inFill: Fill,
    val outFill: Fill,
    val onOutBubble: Color,
    val outEdge: Color = Color.Transparent,
    val bubbleLift: Lift = Lift(),
    /** Laid over the colour of an avatar. */
    val avatarShine: Fill? = null,
    val avatarLift: Lift = Lift(),
    val gloss: Gloss = Gloss.FLAT,
    val borderWidth: Dp = 1.dp,
    /** Radii of the parts: single rows, panels, floating bars, buttons, bubbles, avatars (null: round), call controls (null: round). */
    val radius: Dp = 20.dp,
    val panelRadius: Dp = 26.dp,
    val barRadius: Dp = 32.dp,
    val buttonRadius: Dp = 22.dp,
    val bubbleRadius: Dp = 20.dp,
    val avatarRadius: Dp? = null,
    val controlRadius: Dp? = null,
    /** The cut corners of Field Ops panels. */
    val cut: Dp = 0.dp,
    /** Times and other small facts in a monospace font. */
    val monoMeta: Boolean = false,
    /** The outgoing bubble is so strong that warnings in it need their own background. */
    val strongOut: Boolean = false
) {
    private fun cutOr(r: Dp): Shape = if (cut > 0.dp) CutCornerShape(topEnd = cut, bottomStart = cut) else RoundedCornerShape(r)

    /** Plain rounded corners for a single row, field or wide button. */
    val shape: Shape get() = RoundedCornerShape(radius)
    /** A single row that stands alone, such as the reach row. */
    val rowShape: Shape get() = cutOr(radius)
    val panelShape: Shape get() = cutOr(panelRadius)
    /** Floating bars, pills and search fields. */
    val barShape: Shape get() = RoundedCornerShape(barRadius)
    /** The floating header of a chat. */
    val headerShape: Shape get() = cutOr(barRadius)
    val buttonShape: Shape get() = RoundedCornerShape(buttonRadius)
    val bubbleShape: Shape get() = RoundedCornerShape(bubbleRadius)
    val sheetShape: Shape get() = RoundedCornerShape(topStart = panelRadius, topEnd = panelRadius)
    val avatarShape: Shape get() = avatarRadius?.let { RoundedCornerShape(it) } ?: CircleShape
    /** The big round buttons of a call. */
    val controlShape: Shape get() = controlRadius?.let { RoundedCornerShape(it) } ?: CircleShape
    val metaFont: FontFamily get() = if (monoMeta) FontFamily.Monospace else FontFamily.SansSerif

    /** Single colours, for Material parts that take no gradient. */
    val panel: Color get() = material.at(0.5f)
    val nav: Color get() = bar.at(0.5f)
    val note: Color get() = material.at(0.5f)
    val inBubble: Color get() = inFill.at(0.5f)
    val outBubble: Color get() = outFill.at(0.5f)
    val line: Color get() = if (edge.alpha > 0f) edge else hairline
    val outLine: Color? get() = outEdge.takeIf { it.alpha > 0f }
    val badge: Color get() = accent
    val onBadge: Color get() = onAccent

    /** [color] as a button of this style. */
    fun shade(color: Color): Fill = when (gloss) {
        Gloss.FLAT -> Fill(color)
        Gloss.SOFT -> Fill(lerp(color, Color.White, 0.08f), lerp(color, Color.Black, 0.10f))
        Gloss.HARD -> Fill(
            listOf(
                0f to lerp(color, Color.White, 0.45f), 0.32f to lerp(color, Color.White, 0.06f),
                0.49f to color, 0.5f to lerp(color, Color.Black, 0.14f), 1f to lerp(color, Color.White, 0.08f)
            )
        )
    }

    /** Without see-through surfaces or a drawn background, for the "reduce transparency" setting. */
    fun opaque(): ChatLook {
        val back = base.last()
        val solid = material.over(back)
        val panel = solid.at(0.5f)
        return copy(
            base = listOf(back), backdrop = Backdrop.PLAIN,
            material = solid, bar = bar.over(back), button = button.over(panel), primary = primary.over(panel),
            red = red.over(panel), selected = selected.over(panel), well = well.over(back), field = field.compositeOver(panel),
            inFill = inFill.over(back), outFill = outFill.over(back), ring = ring.compositeOver(panel)
        )
    }
}

/** The chat screens use the normal font in every style; [ChatLook.monoMeta] adds monospace details. */
@Composable
fun ChatTypography(content: @Composable () -> Unit) {
    fun TextStyle.sans() = copy(fontFamily = FontFamily.SansSerif, letterSpacing = 0.sp)
    val t = MaterialTheme.typography
    val typography = t.copy(
        headlineSmall = t.headlineSmall.sans(), titleLarge = t.titleLarge.sans(), titleMedium = t.titleMedium.sans(),
        titleSmall = t.titleSmall.sans(), bodyLarge = t.bodyLarge.sans(), bodyMedium = t.bodyMedium.sans(),
        bodySmall = t.bodySmall.sans(), labelLarge = t.labelLarge.sans(), labelMedium = t.labelMedium.sans(),
        labelSmall = t.labelSmall.sans()
    )
    MaterialTheme(colorScheme = MaterialTheme.colorScheme, shapes = MaterialTheme.shapes, typography = typography) {
        ProvideTextStyle(LocalTextStyle.current.sans(), content)
    }
}

@Composable
fun chatLook(): ChatLook {
    val tokens = LocalPulseTokens.current
    val look = when (tokens.preset) {
        ThemePreset.LIQUID_GLASS -> if (tokens.isDark) GlassDarkLook else GlassLightLook
        ThemePreset.PRACTICAL_TACTICAL -> if (tokens.isDark) TacticalDarkLook else TacticalLightLook
        ThemePreset.FIELD_OPS_HUD -> if (tokens.isDark) FieldOpsDarkLook else FieldOpsLightLook
        ThemePreset.FRUTIGER_AERO -> if (tokens.isDark) AeroDarkLook else AeroLightLook
        ThemePreset.CLEAN_MESSENGER -> cleanMessengerLook(tokens.isDark)
    }
    return if (LocalGlassTokens.current.reduceTransparency) look.opaque() else look
}

/** Follows the Material colours, so the wallpaper colours of Android 12 and newer stay. Theme.kt has the green ones. */
@Composable
private fun cleanMessengerLook(dark: Boolean): ChatLook {
    val c = MaterialTheme.colorScheme
    val material = if (dark) c.surfaceContainerLow else c.surfaceContainerLowest
    val shadow = Color(0xFF143024)
    return ChatLook(
        base = listOf(if (dark) c.surface else c.surfaceContainer), isDark = dark,
        ink = c.onSurface, muted = c.onSurfaceVariant, accent = c.primary, onAccent = c.onPrimary,
        online = if (dark) Color(0xFF4CD98A) else Color(0xFF1C9C56), amber = if (dark) Color(0xFFF0B34A) else Color(0xFFC77700),
        hairline = c.onSurface.copy(alpha = 0.08f), ring = material,
        material = Fill(material), bar = Fill(material), edge = Color.Transparent,
        lift = if (dark) Lift(Color(0x66000000), 14.dp, 4.dp) else Lift(shadow.copy(alpha = 0.10f), 14.dp, 4.dp, contact = shadow.copy(alpha = 0.14f)),
        button = Fill(if (dark) c.surfaceContainerHighest else c.surfaceContainerHigh), buttonLift = Lift(),
        primary = Fill(c.primary), onFill = c.onPrimary, primaryEdge = Color.Transparent,
        primaryLift = if (dark) Lift(Color(0x77000000), 12.dp, 3.dp) else Lift(c.primary.copy(alpha = 0.3f), 10.dp, 3.dp),
        red = Fill(if (dark) Color(0xFFD13645) else Color(0xFFC62335)), redEdge = Color.Transparent, redLift = Lift(),
        selected = Fill(c.secondaryContainer), well = Fill(if (dark) c.surfaceContainerLow else c.surfaceContainerHighest),
        field = if (dark) c.surfaceContainerHigh else c.surfaceContainer,
        inFill = Fill(if (dark) c.surfaceContainer else c.surfaceContainerLowest),
        outFill = Fill(if (dark) c.primaryContainer else c.primary), onOutBubble = if (dark) c.onPrimaryContainer else c.onPrimary,
        bubbleLift = if (dark) Lift() else Lift(contact = shadow.copy(alpha = 0.12f)), strongOut = true
    )
}

private fun hard(vararg stops: Pair<Float, Long>) = Fill(stops.map { it.first to Color(it.second) })
private fun shaded(top: Long, bottom: Long) = Fill(Color(top), Color(bottom))
private fun flat(color: Long) = Fill(Color(color))

/*
 * The values of the approved drawings. Where white text sits on a fill (the buttons of Aero and Glass, SOS in
 * Field Ops, outgoing bubbles in Glass), the middle of the fill is a little darker than drawn, for 4.5:1.
 */

private val AeroShine = hard(0f to 0x66FFFFFF, 0.49f to 0x14FFFFFF, 0.5f to 0x00000000, 1f to 0x26000000)

private val AeroLightLook = ChatLook(
    base = listOf(Color(0xFF8FD3FB), Color(0xFFD8F3FF)), backdrop = Backdrop.WATER, isDark = false,
    ink = Color(0xFF06263D), muted = Color(0xFF2A5875), accent = Color(0xFF0062AB), onAccent = Color.White,
    online = Color(0xFF1FB655), amber = Color(0xFFC77700), hairline = Color(0x220A5C8F), ring = Color(0xFFF4FBFF),
    material = shaded(0xE8FFFFFF, 0xB8FFFFFF), bar = shaded(0xFCFFFFFF, 0xF9E6F6FF), edge = Color.White,
    lift = Lift(Color(0x330A5C8F), 22.dp, 8.dp, contact = Color(0x260A5C8F), shine = Color.White),
    button = hard(0f to 0xFFFFFFFF, 0.5f to 0xFFD9EFFB, 0.51f to 0xFFC5E5F7, 1f to 0xFFE9F7FF),
    buttonLift = Lift(Color(0x260A5C8F), 8.dp, 3.dp, contact = Color(0x550A5C8F)),
    primary = hard(0f to 0xFF7FD0FB, 0.32f to 0xFF1678C2, 0.49f to 0xFF1576BF, 0.5f to 0xFF0668B0, 1f to 0xFF1F9AE4),
    onFill = Color.White, primaryEdge = Color(0xFF0A69B0),
    primaryLift = Lift(Color(0x660A6FB8), 16.dp, 6.dp, shine = Color(0xB0FFFFFF)),
    red = hard(0f to 0xFFFF8D8D, 0.32f to 0xFFDA2A3B, 0.49f to 0xFFD42434, 0.5f to 0xFFBE0E21, 1f to 0xFFE2303D),
    redEdge = Color(0xFFA30D1D), redLift = Lift(Color(0x55CC1226), 12.dp, 4.dp, shine = Color(0xA0FFFFFF)),
    selected = shaded(0xFFE2F4FF, 0xFFC4E6FB), selectedLift = Lift(press = Color(0x550A5C8F)),
    well = shaded(0xFFA9D9F2, 0xFFF4FCFF), wellLift = Lift(press = Color(0x660A5C8F), pressDepth = 9.dp), field = Color(0xFFD8EFFB),
    inFill = shaded(0xFFFFFFFF, 0xFFEEF8FF), outFill = shaded(0xFFD9FBD0, 0xFFAEEEA6), onOutBubble = Color(0xFF0B3312),
    outEdge = Color(0xFF83D17C), bubbleLift = Lift(Color(0x330A5C8F), 6.dp, 2.dp, shine = Color.White),
    avatarShine = AeroShine, avatarLift = Lift(Color(0x440A3C5F), 5.dp, 2.dp), gloss = Gloss.HARD
)

private val AeroDarkLook = ChatLook(
    base = listOf(Color(0xFF04203A), Color(0xFF0A4460)), backdrop = Backdrop.WATER, isDark = true,
    ink = Color(0xFFEEFAFF), muted = Color(0xFFA4CBE0), accent = Color(0xFF6FDCFF), onAccent = Color(0xFF032032),
    online = Color(0xFF3FE07C), amber = Color(0xFFFFC14D), hairline = Color(0x249ADFFF), ring = Color(0xFF123D58),
    material = shaded(0xE01A4A68, 0xD90B2C44), bar = shaded(0xFA1A4A68, 0xF90B2C44), edge = Color(0x407FD4FF),
    lift = Lift(Color(0x77000000), 24.dp, 10.dp, shine = Color(0x55BDEAFF)),
    button = hard(0f to 0xFF3A7396, 0.5f to 0xFF1D5071, 0.51f to 0xFF164462, 1f to 0xFF215A7D),
    buttonLift = Lift(Color(0x66000000), 8.dp, 3.dp, shine = Color(0x66BDEAFF)),
    primary = hard(0f to 0xFFA8ECFF, 0.49f to 0xFF4FCDF6, 0.5f to 0xFF22B0E4, 1f to 0xFF4CCAF3),
    onFill = Color(0xFF032032), primaryEdge = Color(0xFFBDF1FF),
    primaryLift = Lift(Color(0x5538C8FF), 22.dp, shine = Color(0x99FFFFFF)),
    red = hard(0f to 0xFFFF8D8D, 0.32f to 0xFFDA2A3B, 0.49f to 0xFFD42434, 0.5f to 0xFFBC0E20, 1f to 0xFFE2303D),
    redEdge = Color(0xFFFF9CA3), redLift = Lift(Color(0x77000000), 12.dp, 4.dp, shine = Color(0x80FFFFFF)),
    selected = shaded(0xFF0A2A40, 0xFF154A69), selectedLift = Lift(press = Color(0xAA000000), pressDepth = 3.dp),
    well = shaded(0xFF04182A, 0xFF1A4A68), wellLift = Lift(press = Color(0xCC000000), pressDepth = 9.dp), field = Color(0xFF08263B),
    inFill = shaded(0xFF24587A, 0xFF17435F), outFill = shaded(0xFF278055, 0xFF1A6A44), onOutBubble = Color(0xFFF0FFF5),
    outEdge = Color(0x406FE0A0), bubbleLift = Lift(Color(0x66000000), 6.dp, 2.dp, shine = Color(0x30FFFFFF)),
    avatarShine = AeroShine, avatarLift = Lift(Color(0x77000000), 6.dp, 2.dp), gloss = Gloss.HARD, strongOut = true
)

private val GlassLightLook = ChatLook(
    base = listOf(Color(0xFFDBE6F2)), backdrop = Backdrop.COLOURS, isDark = false,
    ink = Color(0xFF0D1726), muted = Color(0xFF3E4C60), accent = Color(0xFF0A62B5), onAccent = Color.White,
    online = Color(0xFF17A45A), amber = Color(0xFFC77700), hairline = Color(0x1F23426A), ring = Color(0xFFF3F7FB),
    material = flat(0x94FFFFFF), bar = flat(0xF9EDF4FB), edge = Color(0xD0FFFFFF),
    lift = Lift(Color(0x2B23426A), 28.dp, 10.dp, shine = Color.White),
    button = flat(0xA6FFFFFF), buttonLift = Lift(Color(0x2E23426A), 10.dp, 3.dp, shine = Color.White),
    primary = shaded(0xFF1A7ED4, 0xFF0A66B8), onFill = Color.White, primaryEdge = Color(0xFF6FC0FF),
    primaryLift = Lift(Color(0x5C0A74CF), 20.dp, 8.dp, shine = Color(0x90FFFFFF)),
    red = shaded(0xFFE43748, 0xFFCF1C31), redEdge = Color(0xFFFF8B96),
    redLift = Lift(Color(0x50CF1C31), 14.dp, 5.dp, shine = Color(0x80FFFFFF)),
    selected = flat(0xF0FFFFFF), selectedLift = Lift(Color(0x3323426A), 8.dp, 2.dp, shine = Color.White),
    well = flat(0x66FFFFFF), wellLift = Lift(press = Color(0x3023426A), pressDepth = 9.dp), field = Color(0x8CFFFFFF),
    inFill = flat(0xC9FFFFFF), outFill = shaded(0xFF1478D0, 0xFF0F6EC2), onOutBubble = Color.White, outEdge = Color(0xFF6FBDF7),
    bubbleLift = Lift(Color(0x2423426A), 9.dp, 3.dp, shine = Color(0x70FFFFFF)),
    avatarShine = shaded(0x3DFFFFFF, 0x1F000000), avatarLift = Lift(Color(0x3323426A), 6.dp, 2.dp, shine = Color(0x70FFFFFF)),
    gloss = Gloss.SOFT, strongOut = true
)

private val GlassDarkLook = ChatLook(
    base = listOf(Color(0xFF0B1220)), backdrop = Backdrop.COLOURS, isDark = true,
    ink = Color(0xFFF3F7FC), muted = Color(0xFFB6C3D4), accent = Color(0xFF8FD0FF), onAccent = Color(0xFF05213A),
    online = Color(0xFF3DDC84), amber = Color(0xFFFFC14D), hairline = Color(0x1AFFFFFF), ring = Color(0xFF1F2F47),
    material = flat(0x9C24354F), bar = flat(0xF91B2A42), edge = Color(0x26FFFFFF),
    lift = Lift(Color(0x88000000), 28.dp, 12.dp, shine = Color(0x3DFFFFFF)),
    button = flat(0x1FFFFFFF), buttonLift = Lift(Color(0x66000000), 10.dp, 3.dp, shine = Color(0x47FFFFFF)),
    primary = shaded(0xFF1E81D6, 0xFF0F68BB), onFill = Color.White, primaryEdge = Color(0x808FD0FF),
    primaryLift = Lift(Color(0x660A74CF), 22.dp, 8.dp, shine = Color(0x80FFFFFF)),
    red = shaded(0xFFE43B4C, 0xFFCF2036), redEdge = Color(0x80FF9AA4),
    redLift = Lift(Color(0x77000000), 14.dp, 5.dp, shine = Color(0x70FFFFFF)),
    selected = flat(0x1CFFFFFF), selectedLift = Lift(shine = Color(0x40FFFFFF)),
    well = flat(0x40000000), wellLift = Lift(press = Color(0x99000000), pressDepth = 9.dp), field = Color(0x14FFFFFF),
    inFill = flat(0x21FFFFFF), outFill = shaded(0xFF1874C4, 0xFF1165B0), onOutBubble = Color.White, outEdge = Color(0x507CC6FF),
    bubbleLift = Lift(Color(0x55000000), 9.dp, 3.dp, shine = Color(0x26FFFFFF)),
    avatarShine = shaded(0x33FFFFFF, 0x26000000), avatarLift = Lift(Color(0x66000000), 6.dp, 2.dp, shine = Color(0x50FFFFFF)),
    gloss = Gloss.SOFT, strongOut = true
)

private val TacticalLightLook = ChatLook(
    base = listOf(Color(0xFFE6E8E1)), isDark = false,
    ink = Color(0xFF191D17), muted = Color(0xFF565C50), accent = Color(0xFF345C27), onAccent = Color.White,
    online = Color(0xFF3F9A3A), amber = Color(0xFFC77700), hairline = Color(0xFFD9DCD2), ring = Color(0xFFF8F9F5),
    material = flat(0xFFF8F9F5), bar = flat(0xFFF8F9F5), edge = Color(0xFFC3C8BA), lift = Lift(Color(0xFFC3C8BA), dy = 2.dp),
    button = flat(0xFFE9ECE3), buttonLift = Lift(Color(0xFFC3C8BA), dy = 2.dp),
    primary = flat(0xFF3E6B2F), onFill = Color.White, primaryEdge = Color(0xFF2C5020), primaryLift = Lift(Color(0xFF27471C), dy = 3.dp),
    red = flat(0xFFC22A22), redEdge = Color(0xFF8F1A14), redLift = Lift(Color(0xFF7D1610), dy = 3.dp),
    selected = flat(0xFFD6E2CB), well = flat(0xFFD5D9CC), wellLift = Lift(press = Color(0xFFBCC2B1), pressDepth = 3.dp), field = Color(0xFFE9ECE3),
    inFill = flat(0xFFF8F9F5), outFill = flat(0xFFD3E3C5), onOutBubble = Color(0xFF18240F), outEdge = Color(0xFFA9C094),
    bubbleLift = Lift(Color(0xFFC3C8BA), dy = 1.dp),
    radius = 12.dp, panelRadius = 14.dp, barRadius = 14.dp, buttonRadius = 11.dp, bubbleRadius = 13.dp,
    avatarRadius = 13.dp, controlRadius = 16.dp
)

private val TacticalDarkLook = TacticalLightLook.copy(
    base = listOf(Color(0xFF11140F)), isDark = true,
    ink = Color(0xFFECEEE6), muted = Color(0xFFA5AB9A), accent = Color(0xFFA3D47C), onAccent = Color(0xFF12200A),
    online = Color(0xFF7FD14F), amber = Color(0xFFF0B34A), hairline = Color(0xFF30362B), ring = Color(0xFF1D211A),
    material = flat(0xFF1D211A), bar = flat(0xFF1D211A), edge = Color(0xFF363C30), lift = Lift(Color(0xFF090B08), dy = 2.dp),
    button = flat(0xFF2A3025), buttonLift = Lift(Color(0xFF090B08), dy = 2.dp),
    primary = flat(0xFF8CC063), onFill = Color(0xFF12200A), primaryEdge = Color(0xFFA9D684), primaryLift = Lift(Color(0xFF4D7432), dy = 3.dp),
    red = flat(0xFFD03A30), redEdge = Color(0xFFF0736A),
    selected = flat(0xFF33402A), well = flat(0xFF0A0C09), wellLift = Lift(press = Color.Black, pressDepth = 3.dp), field = Color(0xFF2A3025),
    inFill = flat(0xFF262B22), outFill = flat(0xFF3A5528), onOutBubble = Color(0xFFF1F8EA), outEdge = Color(0xFF56773F),
    bubbleLift = Lift(Color(0xFF090B08), dy = 1.dp)
)

private val FieldOpsDarkLook = ChatLook(
    base = listOf(Color(0xFF040806)), backdrop = Backdrop.GRID, isDark = true,
    ink = Color(0xFFDCFBE8), muted = Color(0xFF76B392), accent = Color(0xFF00E676), onAccent = Color(0xFF00210F),
    online = Color(0xFF00E676), amber = Color(0xFFFFC14D), hairline = Color(0x2600E676), ring = Color(0xFF07130D),
    material = flat(0xE807130D), bar = flat(0xF707130D), edge = Color(0x5900E676), lift = Lift(),
    button = flat(0xFF0A2015), buttonLift = Lift(),
    primary = flat(0xFF00E676), onFill = Color(0xFF00210F), primaryEdge = Color(0xFF00E676), primaryLift = Lift(Color(0x4000E676), 18.dp),
    red = flat(0xFFE3172F), redEdge = Color(0xFFFF2D47), redLift = Lift(Color(0x40FF2D47), 14.dp),
    selected = flat(0x2600E676), selectedLift = Lift(underline = Color(0xFF00E676)),
    well = flat(0xFF020403), wellLift = Lift(), field = Color(0xFF0A2015),
    inFill = flat(0xFF0A1C13), outFill = flat(0xFF00431F), onOutBubble = Color(0xFFDCFBE8), outEdge = Color(0x8000E676),
    radius = 4.dp, panelRadius = 4.dp, barRadius = 6.dp, buttonRadius = 4.dp, bubbleRadius = 5.dp,
    avatarRadius = 4.dp, controlRadius = 6.dp, cut = 12.dp, monoMeta = true
)

/** The drawings show Field Ops only in the dark. This is the same console in daylight. */
private val FieldOpsLightLook = FieldOpsDarkLook.copy(
    base = listOf(Color(0xFFE8EFEA)), isDark = false,
    ink = Color(0xFF0B2416), muted = Color(0xFF3D5F4C), accent = Color(0xFF00663A), onAccent = Color.White,
    online = Color(0xFF008F4C), amber = Color(0xFFC77700), hairline = Color(0x2600663A), ring = Color(0xFFFBFDFB),
    material = flat(0xF2FBFDFB), bar = flat(0xF7FBFDFB), edge = Color(0x6600663A),
    button = flat(0xFFE1EEE6), primary = flat(0xFF00713F), onFill = Color.White, primaryEdge = Color(0xFF00562F), primaryLift = Lift(),
    red = flat(0xFFC8142C), redEdge = Color(0xFFA30D1D), redLift = Lift(),
    selected = flat(0x2600663A), selectedLift = Lift(underline = Color(0xFF00663A)),
    well = flat(0xFFDCE8E0), field = Color(0xFFE1EEE6),
    inFill = flat(0xFFF9FCFA), outFill = flat(0xFFC9ECD7), onOutBubble = Color(0xFF0B2416), outEdge = Color(0x8000663A)
)
