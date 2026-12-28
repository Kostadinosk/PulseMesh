// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.util.ThemePreset
import kotlin.math.hypot

/** Round (or square) letter avatars, one colour per chat. */
val AvatarColors = listOf(Color(0xFF7A4BC2), Color(0xFF0A7F72), Color(0xFFB4500F), Color(0xFF3B62B5))
val EveryoneAvatarColor = Color(0xFF0A63C9)
/** The "Unverified" mark on a light background, darker than the palette's amber so it can be read. */
val UnverifiedOnLight = Color(0xFF92400E)

/** A soft patch of colour behind the chat screens, placed by fractions of the screen. */
data class Glow(val x: Float, val y: Float, val color: Color, val reach: Float = 0.45f)

/** Colours and shapes of the chat list, the open chat and the tab bar, one set for every app style. */
@Immutable
data class ChatLook(
    val base: List<Color>,
    val glows: List<Glow> = emptyList(),
    val ink: Color,
    val muted: Color,
    val line: Color,
    val panel: Color,
    val nav: Color,
    val accent: Color,
    val fill: Brush,
    val onFill: Color,
    val badge: Color,
    val onBadge: Color,
    val online: Color,
    val inBubble: Color,
    val outBubble: Color,
    val onOutBubble: Color,
    val outLine: Color? = null,
    val note: Color,
    val field: Color,
    val borderWidth: Dp = 0.dp,
    val radius: Dp = 16.dp,
    val bubbleRadius: Dp = 18.dp,
    val sheetRadius: Dp = 22.dp,
    val avatarRadiusPercent: Int = 50,
    /** Times, subtitles and tab names in a monospace font. */
    val monoMeta: Boolean = false,
    /** The outgoing bubble is so strong that warnings in it need their own background. */
    val strongOut: Boolean = false
) {
    val shape: Shape get() = RoundedCornerShape(radius)
    val bubbleShape: Shape get() = RoundedCornerShape(bubbleRadius)
    val sheetShape: Shape get() = RoundedCornerShape(topStart = sheetRadius, topEnd = sheetRadius)
    val avatarShape: Shape get() = RoundedCornerShape(avatarRadiusPercent)
    val metaFont: FontFamily get() = if (monoMeta) FontFamily.Monospace else FontFamily.SansSerif

    /** Without see-through surfaces, for the "reduce transparency" setting. */
    fun opaque(): ChatLook {
        val back = base.last()
        fun Color.flat() = compositeOver(back)
        return copy(
            glows = emptyList(), panel = panel.flat(), nav = nav.flat(), inBubble = inBubble.flat(),
            outBubble = outBubble.flat(), note = note.flat(), field = field.flat()
        )
    }
}

fun Modifier.chatBackground(look: ChatLook): Modifier = drawBehind {
    if (look.base.size == 1) drawRect(look.base[0]) else drawRect(Brush.verticalGradient(look.base))
    look.glows.forEach { g ->
        val center = Offset(size.width * g.x, size.height * g.y)
        val far = hypot(maxOf(center.x, size.width - center.x), maxOf(center.y, size.height - center.y))
        if (far > 0f) {
            drawRect(Brush.radialGradient(listOf(g.color, g.color.copy(alpha = 0f)), center = center, radius = far * g.reach))
        }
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

/** Follows the Material colours, so the wallpaper colours of Android 12 and newer stay. */
@Composable
private fun cleanMessengerLook(dark: Boolean): ChatLook {
    val c = MaterialTheme.colorScheme
    return ChatLook(
        base = listOf(c.background), ink = c.onBackground, muted = c.onSurfaceVariant, line = c.outlineVariant,
        panel = c.surface, nav = c.surfaceVariant, accent = c.primary, fill = SolidColor(c.primaryContainer),
        onFill = c.onPrimaryContainer, badge = c.primary, onBadge = c.onPrimary, online = c.primary,
        inBubble = c.surfaceVariant, outBubble = c.primary, onOutBubble = c.onPrimary, note = c.secondaryContainer,
        field = c.surfaceVariant,
        radius = 28.dp, bubbleRadius = 22.dp, sheetRadius = 28.dp, strongOut = true
    )
}

private val GlassLightLook = ChatLook(
    base = listOf(Color(0xFFEBF1F9)),
    glows = listOf(Glow(.12f, .08f, Color(0xFFB9E0FF)), Glow(.95f, .62f, Color(0xFFC9F3E2)), Glow(.2f, .92f, Color(0xFFDCD6FF), .4f)),
    ink = Color(0xFF0B1220), muted = Color(0xFF334155), line = Color.White, panel = Color(0x8CFFFFFF),
    nav = Color(0xB8FFFFFF), accent = Color(0xFF0284C7), fill = SolidColor(Color(0xFF0284C7)), onFill = Color.White,
    badge = Color(0xFF0284C7), onBadge = Color.White, online = Color(0xFF059669), inBubble = Color(0xB3FFFFFF),
    outBubble = Color(0xFFD9F1FF), onOutBubble = Color(0xFF082F49), note = Color(0x99FFFFFF), field = Color(0xB3FFFFFF), borderWidth = 1.5.dp, radius = 20.dp, bubbleRadius = 22.dp, sheetRadius = 28.dp
)

private val GlassDarkLook = ChatLook(
    base = listOf(Color(0xFF070B14)),
    glows = listOf(Glow(.12f, .08f, Color(0xFF12436B)), Glow(.95f, .62f, Color(0xFF0E4A3A)), Glow(.2f, .92f, Color(0xFF33245E), .4f)),
    ink = Color(0xFFF8FAFC), muted = Color(0xFFCBD5E1), line = Color(0x33FFFFFF), panel = Color(0x99111A2B),
    nav = Color(0xCC111A2B), accent = Color(0xFF38BDF8), fill = SolidColor(Color(0xFF38BDF8)), onFill = Color(0xFF04131E),
    badge = Color(0xFF38BDF8), onBadge = Color(0xFF04131E), online = Color(0xFF34D399), inBubble = Color(0xB31B2940),
    outBubble = Color(0xFF10324A), onOutBubble = Color(0xFFE0F2FE), note = Color(0x991B2940), field = Color(0xCC1B2940), borderWidth = 1.5.dp, radius = 20.dp, bubbleRadius = 22.dp, sheetRadius = 28.dp
)

private val TacticalDarkLook = ChatLook(
    base = listOf(Color(0xFF0A0E14)), ink = Color(0xFFF1F5F9), muted = Color(0xFF94A3B8), line = Color(0xFF283850),
    panel = Color(0xFF101620), nav = Color(0xFF141C28), accent = Color(0xFF00E676), fill = SolidColor(Color(0xFF00E676)),
    onFill = Color(0xFF00210F), badge = Color(0xFF00E676), onBadge = Color(0xFF00210F), online = Color(0xFF00E676),
    inBubble = Color(0xFF1C2738), outBubble = Color(0xFF00381B), onOutBubble = Color(0xFFF1F5F9),
    note = Color(0xFF141C28), field = Color(0xFF1C2738),
    borderWidth = 1.dp, radius = 10.dp, bubbleRadius = 12.dp, sheetRadius = 14.dp
)

private val TacticalLightLook = ChatLook(
    base = listOf(Color(0xFFF2F5F9)), ink = Color(0xFF0F172A), muted = Color(0xFF475569), line = Color(0xFFC2D0E0),
    panel = Color.White, nav = Color.White, accent = Color(0xFF007A41), fill = SolidColor(Color(0xFF007A41)),
    onFill = Color.White, badge = Color(0xFF007A41), onBadge = Color.White, online = Color(0xFF008F4C),
    inBubble = Color.White, outBubble = Color(0xFFD8F5E5), onOutBubble = Color(0xFF0F172A),
    note = Color(0xFFE4ECF4), field = Color(0xFFE4ECF4),
    borderWidth = 1.dp, radius = 10.dp, bubbleRadius = 12.dp, sheetRadius = 14.dp
)

private val FieldOpsDarkLook = TacticalDarkLook.copy(
    line = Color(0xFF2C6F50), nav = Color(0xFF101620), fill = SolidColor(Color(0xFF101620)), onFill = Color(0xFF00E676),
    outBubble = Color(0xFF005B2E), outLine = Color(0xFF00E676), note = Color(0xFF101620), field = Color(0xFF141C28),
    radius = 3.dp, bubbleRadius = 3.dp, sheetRadius = 3.dp, avatarRadiusPercent = 9, monoMeta = true
)

/** The drawings show Field Ops only in the dark; the light version uses the style's daylight colours. */
private val FieldOpsLightLook = TacticalLightLook.copy(
    base = listOf(Color(0xFFECEFF3)), line = Color(0xFF64748B), panel = Color(0xFFF9FBFD), nav = Color(0xFFF9FBFD),
    fill = SolidColor(Color(0xFFF9FBFD)), onFill = Color(0xFF00663A), outLine = Color(0xFF007A41),
    note = Color(0xFFF9FBFD), radius = 3.dp, bubbleRadius = 3.dp, sheetRadius = 3.dp, avatarRadiusPercent = 9, monoMeta = true
)

private val AeroLightLook = ChatLook(
    base = listOf(Color(0xFF9BDCFF), Color(0xFFD6F2FF), Color(0xFFEEFBFF), Color(0xFFEEFBFF)),
    glows = listOf(Glow(.85f, .04f, Color.White, .3f), Glow(.08f, .88f, Color(0xFFB8F5CF))),
    ink = Color(0xFF072A44), muted = Color(0xFF215273), line = Color(0xFF64BBE8), panel = Color(0xCCF3FBFF),
    nav = Color(0xE0E6F7FF), accent = Color(0xFF006FBD), fill = Brush.verticalGradient(listOf(Color(0xFF1E8FE0), Color(0xFF0070C4))),
    onFill = Color.White, badge = Color(0xFF006FBD), onBadge = Color.White, online = Color(0xFF0BA354),
    inBubble = Color(0xEEEBF4FB), outBubble = Color(0xFFC5F7E3), onOutBubble = Color(0xFF072A44),
    note = Color(0xDDD4F0FF), field = Color(0xD9FFFFFF),
    borderWidth = 1.5.dp, radius = 22.dp, bubbleRadius = 20.dp, sheetRadius = 26.dp
)

private val AeroDarkLook = ChatLook(
    base = listOf(Color(0xFF072238), Color(0xFF041320), Color(0xFF041320)),
    glows = listOf(Glow(.85f, .06f, Color(0x4438CFFF), .35f), Glow(.08f, .88f, Color(0x3319E68C))),
    ink = Color(0xFFF0F9FF), muted = Color(0xFF9AD4F5), line = Color(0x703CB8F0), panel = Color(0xCC0A2236),
    nav = Color(0xDF071C2E), accent = Color(0xFF38CFFF), fill = Brush.verticalGradient(listOf(Color(0xFF6FE0FF), Color(0xFF1AA8DD))),
    onFill = Color(0xFF02131F), badge = Color(0xFF38CFFF), onBadge = Color(0xFF02131F), online = Color(0xFF19E68C),
    inBubble = Color(0xDD0D2B44), outBubble = Color(0xFF094132), onOutBubble = Color(0xFFF0F9FF),
    note = Color(0xAA083E5C), field = Color(0xFF0E2D45),
    borderWidth = 1.5.dp, radius = 22.dp, bubbleRadius = 20.dp, sheetRadius = 26.dp
)
