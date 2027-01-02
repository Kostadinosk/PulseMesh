// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.ui.theme.ChatTypography
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.ui.theme.chatBackground
import com.kostadinosk.pulsemesh.ui.theme.chatLook
import com.kostadinosk.pulsemesh.ui.theme.chosen
import com.kostadinosk.pulsemesh.ui.theme.pressable
import com.kostadinosk.pulsemesh.ui.theme.raised
import com.kostadinosk.pulsemesh.ui.theme.sheen
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState

/** The space between the side of the screen and panels, pills and the floating bar. */
val PanelMargin = 16.dp

/** The space under a panel. */
val PanelGap = 14.dp

/**
 * The height at the bottom of the screen that the floating tab bar covers, with the system navigation under it;
 * 0 where there is no bar. A screen that scrolls adds it to the end of its content (`contentPadding` of a
 * LazyColumn, or `padding(bottom = ...)` after `verticalScroll`), so content passes under the bar and the last row
 * can still be scrolled clear of it. Something fixed to the bottom, such as a sheet, adds it inside itself.
 */
val LocalBarInset: ProvidableCompositionLocal<Dp> = compositionLocalOf { 0.dp }

/**
 * Rows that belong together, in one surface of the chosen style. It has no margin of its own: use
 * `Modifier.padding(horizontal = PanelMargin)`. Put a [Hairline] between the rows. Never put a panel in a panel.
 * For the items of a LazyColumn use [com.kostadinosk.pulsemesh.ui.theme.panelRow] instead.
 */
@Composable
fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val look = chatLook()
    Column(modifier = modifier.fillMaxWidth().raised(look, look.panelShape), content = content)
}

/** The thin line between two rows of a panel. [startInset] is where the text of the rows begins: 77 for chat rows, 59 for settings rows. */
@Composable
fun Hairline(startInset: Dp = 0.dp, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(start = startInset).height(1.dp).background(chatLook().hairline))
}

/** The small heading above a panel. */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text, color = chatLook().muted, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
        modifier = modifier.padding(start = 32.dp, end = 32.dp, top = 4.dp, bottom = 9.dp).semantics { heading() }
    )
}

/** A round icon button (square in Tactical and Field Ops): 44 dp to see, 48 dp to touch. [label] is read by TalkBack. */
@Composable
fun RoundButton(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, tint: Color = chatLook().ink) {
    val look = chatLook()
    val touches = remember { MutableInteractionSource() }
    Box(
        modifier = modifier.size(48.dp).clickable(touches, indication = null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Box(Modifier.size(44.dp).pressable(look).indication(touches, ripple()), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(23.dp))
        }
    }
}

/**
 * The top of a tab: a large title, then [actions] (usually [RoundButton]s) and SOS at the end.
 * SOS is left out only when [onOpenSos] is null. A title that does not fit beside the buttons is made a little
 * smaller, and with very large text it goes under them. It adds no space for the status bar.
 */
@Composable
fun ScreenHeader(
    title: String,
    state: MeshUiState,
    onOpenSos: (() -> Unit)?,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {}
) = ChatTypography {
    val look = chatLook()
    val style = TextStyle(
        color = look.ink, fontSize = 32.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.025).em,
        fontFamily = androidx.compose.ui.text.font.FontFamily.SansSerif
    )
    val measurer = rememberTextMeasurer()
    SubcomposeLayout(modifier.fillMaxWidth().padding(start = 22.dp, end = 16.dp, top = 8.dp, bottom = 12.dp)) { constraints ->
        val gap = 8.dp.roundToPx()
        val buttons = subcompose("buttons") {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                actions()
                if (onOpenSos != null) SosButton(state, onOpenSos)
            }
        }.map { it.measure(Constraints(maxWidth = constraints.maxWidth)) }
        val buttonsWidth = buttons.maxOfOrNull { it.width } ?: 0
        val buttonsHeight = buttons.maxOfOrNull { it.height } ?: 0
        val natural = measurer.measure(title, style, softWrap = false, maxLines = 1).size.width + 1
        val beside = (constraints.maxWidth - buttonsWidth - gap).coerceAtLeast(0)
        // Down to three quarters beside the buttons; below that the title gets a line of its own.
        val under = beside < natural * 0.75f
        val room = if (under) constraints.maxWidth else beside
        val scale = (room.toFloat() / natural).coerceAtMost(1f)
        val text = subcompose("title") {
            Text(title, style = style.copy(fontSize = style.fontSize * scale), maxLines = 1, softWrap = false, modifier = Modifier.semantics { heading() })
        }.map { it.measure(Constraints(maxWidth = room)) }
        val textHeight = text.maxOfOrNull { it.height } ?: 0
        val height = if (under) buttonsHeight + textHeight else maxOf(buttonsHeight, textHeight)
        layout(constraints.maxWidth, height) {
            text.forEach { it.placeRelative(0, if (under) buttonsHeight else (height - it.height) / 2) }
            buttons.forEach { it.placeRelative(constraints.maxWidth - it.width, if (under) 0 else (height - it.height) / 2) }
        }
    }
}

/**
 * A choice between two or three pages, each a tab for TalkBack. It has no margin of its own.
 * [segmentTag] names each segment for tests.
 */
@Composable
fun SegmentedControl(
    labels: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    segmentTag: (Int) -> String = { "segment_$it" }
) {
    val look = chatLook()
    val inner = androidx.compose.foundation.shape.RoundedCornerShape((look.barRadius - 4.dp).coerceAtLeast(2.dp))
    // The segments share one line, so very large text grows less here; otherwise words break in the middle.
    val textSize = 15.sp * (1.1f / androidx.compose.ui.platform.LocalDensity.current.fontScale).coerceAtMost(1f)
    Row(modifier.fillMaxWidth().height(IntrinsicSize.Min).raised(look, look.barShape).selectableGroup()) {
        labels.forEachIndexed { index, label ->
            val on = index == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .heightIn(min = 50.dp)
                    .selectable(selected = on, role = Role.Tab) { onSelect(index) }
                    .testTag(segmentTag(index))
                    .padding(4.dp)
                    .then(if (on) Modifier.chosen(look, inner) else Modifier)
                    .padding(horizontal = 2.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(label, color = if (on) look.accent else look.muted, fontSize = textSize, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            }
        }
    }
}

/** A short fact in a pill of its own, such as "Not encrypted. Anyone nearby can listen." It is as wide as its text. */
@Composable
fun NoticePill(icon: ImageVector?, iconTint: Color, text: String, modifier: Modifier = Modifier) {
    val look = chatLook()
    Row(
        modifier = modifier.raised(look, look.barShape).padding(PaddingValues(horizontal = 15.dp, vertical = 9.dp)),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (icon != null) Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(17.dp))
        Text(text, color = look.ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

/** The first letter of a name on its colour. The name itself is always beside it, so TalkBack skips this. */
@Composable
fun LetterAvatar(name: String, color: Color, size: Dp, modifier: Modifier = Modifier) {
    val look = chatLook()
    Box(
        modifier = modifier.size(size).sheen(look, look.avatarShape).clip(look.avatarShape).background(color).clearAndSetSemantics {},
        contentAlignment = Alignment.Center
    ) {
        // Sized by the avatar, not by the text size of the phone.
        val letter = with(androidx.compose.ui.platform.LocalDensity.current) { (size * 0.39f).toSp() }
        Text(
            text = name.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "?",
            color = Color.White, fontWeight = FontWeight.Bold, fontSize = letter, lineHeight = letter, maxLines = 1, overflow = TextOverflow.Visible
        )
    }
}

@Composable
private fun PartsPreview(lang: String) = PulseMeshTheme {
    fun say(en: String, el: String) = com.kostadinosk.pulsemesh.util.AppStrings.tr(lang, en, el)
    val look = chatLook()
    ChatTypography {
        Column(Modifier.chatBackground(look).padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(PanelGap)) {
            ScreenHeader(say("Calls", "Κλήσεις"), MeshUiState(appLanguage = lang), onOpenSos = {}) {
                RoundButton(Icons.Outlined.Search, say("Search", "Αναζήτηση"), {})
            }
            SegmentedControl(listOf(say("Calls", "Κλήσεις"), say("Walkie-talkie", "Ασύρματος")), 0, {}, Modifier.padding(horizontal = PanelMargin))
            NoticePill(
                Icons.Outlined.LockOpen, look.amber, say("Not encrypted. Anyone nearby can listen.", "Χωρίς κρυπτογράφηση. Ακούει όποιος είναι κοντά."),
                Modifier.align(Alignment.CenterHorizontally).padding(horizontal = PanelMargin)
            )
        }
    }
}

@Preview(name = "Parts, English")
@Composable
private fun PreviewParts() = PartsPreview("en")

@Preview(name = "Parts, Greek")
@Composable
private fun PreviewPartsGreek() = PartsPreview("el")
