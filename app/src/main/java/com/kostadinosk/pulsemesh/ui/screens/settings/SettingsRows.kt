// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.ui.components.LocalBarInset
import com.kostadinosk.pulsemesh.ui.components.Panel
import com.kostadinosk.pulsemesh.ui.components.PanelGap
import com.kostadinosk.pulsemesh.ui.components.PanelMargin
import com.kostadinosk.pulsemesh.ui.components.SectionLabel
import com.kostadinosk.pulsemesh.ui.theme.chatLook

/*
 * The parts every settings screen is made of: a page, groups of rows in one panel, and the rows.
 */

/** A scrolling settings page. Groups bring their own side margins. */
@Composable
internal fun SettingsPage(tag: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = LocalBarInset.current)
            .padding(top = 4.dp, bottom = 12.dp)
            .testTag(tag)
    ) { content() }
}

/** Rows that belong together in one panel, with a heading above and a short explanation under it. */
@Composable
internal fun SettingsGroup(
    title: String? = null,
    note: String? = null,
    noteColor: Color = chatLook().muted,
    modifier: Modifier = Modifier,
    lineStart: Dp = 15.dp,
    content: @Composable () -> Unit
) {
    Column(modifier.fillMaxWidth().padding(bottom = PanelGap)) {
        if (title != null) SectionLabel(title)
        Panel(Modifier.padding(horizontal = PanelMargin)) { DividedColumn(lineStart, content) }
        if (note != null) SettingsNote(note, noteColor)
    }
}

/** A short explanation outside a panel, lined up with the headings. */
@Composable
internal fun SettingsNote(text: String, color: Color = chatLook().muted, modifier: Modifier = Modifier) {
    Text(text, color = color, fontSize = 13.sp, lineHeight = 18.sp, modifier = modifier.fillMaxWidth().padding(start = 32.dp, end = 32.dp, top = 8.dp))
}

/** A column that draws a hairline between its children, so rows that come and go need no bookkeeping. */
@Composable
private fun DividedColumn(lineStart: Dp, content: @Composable () -> Unit) {
    val line = chatLook().hairline
    val tops = remember { ArrayList<Int>() }
    Layout(
        content = content,
        modifier = Modifier.drawWithContent {
            drawContent()
            val start = lineStart.toPx()
            val thick = 1.dp.toPx()
            for (i in tops.indices) drawRect(line, Offset(start, tops[i].toFloat()), androidx.compose.ui.geometry.Size(size.width - start, thick))
        }
    ) { measurables, constraints ->
        val placed = measurables.map { it.measure(constraints.copy(minHeight = 0)) }
        layout(constraints.maxWidth, placed.sumOf { it.height }) {
            tops.clear()
            var y = 0
            placed.forEach {
                if (it.height > 0) {
                    if (y > 0) tops.add(y)
                    it.placeRelative(0, y)
                    y += it.height
                }
            }
        }
    }
}

/**
 * One row: an accent line icon, the title (with a subtitle under it), the value on the right and then
 * [trailing] or a chevron. A value that does not fit beside the title goes under it.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingsRow(
    title: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    subtitle: String? = null,
    value: String? = null,
    titleColor: Color = chatLook().ink,
    valueColor: Color = chatLook().muted,
    subtitleColor: Color = chatLook().muted,
    chevron: Boolean = false,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null
) {
    val look = chatLook()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .heightIn(min = 57.dp)
            .padding(horizontal = 15.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (icon != null) Icon(icon, contentDescription = null, tint = look.accent, modifier = Modifier.padding(horizontal = 2.dp).size(25.dp))
        Column(Modifier.weight(1f)) {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(title, color = titleColor, fontSize = 16.5.sp, fontWeight = FontWeight.Medium, modifier = Modifier.align(Alignment.CenterVertically).padding(end = 8.dp))
                if (value != null) Text(value, color = valueColor, fontSize = 14.5.sp, modifier = Modifier.align(Alignment.CenterVertically))
            }
            if (subtitle != null) Text(subtitle, color = subtitleColor, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 2.dp))
        }
        if (trailing != null) trailing()
        if (chevron) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = look.muted, modifier = Modifier.size(20.dp))
    }
}

/** A row that is one switch: the whole row turns it. */
@Composable
internal fun SettingsSwitchRow(
    title: String,
    checked: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null
) {
    SettingsRow(
        title = title, subtitle = subtitle, icon = icon,
        modifier = modifier.toggleable(value = checked, role = Role.Switch, onValueChange = { onToggle() }),
        trailing = { Switch(checked = checked, onCheckedChange = null) }
    )
}

/** One of a few choices; the chosen one has a tick. */
@Composable
internal fun SettingsChoiceRow(
    title: String,
    selected: Boolean,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null
) {
    val accent = chatLook().accent
    SettingsRow(
        title = title, subtitle = subtitle,
        modifier = modifier.selectable(selected = selected, role = Role.RadioButton, onClick = onSelect),
        trailing = {
            if (selected) Icon(Icons.Default.Check, contentDescription = null, tint = accent, modifier = Modifier.size(22.dp))
            else Spacer(Modifier.size(22.dp))
        }
    )
}

/** Something a row does, written in the accent colour, or in red where it destroys. */
@Composable
internal fun SettingsAction(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    color: Color = chatLook().accent,
    enabled: Boolean = true,
    subtitle: String? = null
) {
    val look = chatLook()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 54.dp)
            .padding(horizontal = 15.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        val shown = if (enabled) color else look.muted
        if (icon != null) Icon(icon, contentDescription = null, tint = shown, modifier = Modifier.padding(horizontal = 2.dp).size(23.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = shown, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            if (subtitle != null) Text(subtitle, color = look.muted, fontSize = 13.sp, lineHeight = 18.sp)
        }
    }
}

/** Fields and other free content inside a panel, with the padding of a row. */
@Composable
internal fun SettingsBlock(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(modifier.fillMaxWidth().padding(horizontal = 15.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}
