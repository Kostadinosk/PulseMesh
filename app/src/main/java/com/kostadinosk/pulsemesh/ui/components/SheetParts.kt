// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.ui.theme.ChatTypography
import com.kostadinosk.pulsemesh.ui.theme.chatLook
import com.kostadinosk.pulsemesh.util.AppStrings

/** A sheet from the bottom of the screen in the chosen style. Put a [SheetBody] in it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LookSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val look = chatLook()
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = look.base.last(),
        contentColor = look.ink,
        shape = look.sheetShape,
        dragHandle = null,
        content = content
    )
}

/** The title with its close button, and under it [content], which scrolls. */
@Composable
fun SheetBody(
    title: String,
    lang: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String = "",
    content: @Composable ColumnScope.() -> Unit
) = ChatTypography {
    val look = chatLook()
    Column(modifier.fillMaxWidth().padding(start = PanelMargin, end = PanelMargin, top = 14.dp)) {
        Row(Modifier.padding(start = 6.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, color = look.ink, fontSize = 24.sp, lineHeight = 29.sp, fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
                if (subtitle.isNotBlank()) Text(subtitle, color = look.muted, fontSize = 15.sp, lineHeight = 20.sp)
            }
            RoundButton(Icons.Default.Close, AppStrings.tr(lang, "Close", "Κλείσιμο"), onClose)
        }
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 4.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(PanelGap), content = content
        )
    }
}

/** One row of a panel: an icon, a title with an explanation under it, and what is at the end. */
@Composable
fun SheetRow(
    icon: ImageVector,
    title: String,
    modifier: Modifier = Modifier,
    note: String = "",
    tint: Color = chatLook().accent,
    end: @Composable () -> Unit = {}
) {
    val look = chatLook()
    Row(
        modifier = modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 18.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = look.ink, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            if (note.isNotBlank()) Text(note, color = look.muted, fontSize = 14.sp, lineHeight = 19.sp)
        }
        end()
    }
}

/** A [SheetRow] that turns something on and off. */
@Composable
fun SheetSwitchRow(
    icon: ImageVector,
    title: String,
    checked: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    note: String = "",
    enabled: Boolean = true
) = SheetRow(
    icon, title, modifier.toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = { onToggle() }), note
) { LookSwitch(checked, enabled) }

/** The switch of a row that is itself what one touches. Off, it is still easy to see in the dark styles. */
@Composable
fun LookSwitch(checked: Boolean, enabled: Boolean = true) {
    val look = chatLook()
    Switch(
        checked = checked, onCheckedChange = null, enabled = enabled,
        colors = SwitchDefaults.colors(
            checkedTrackColor = look.accent, checkedThumbColor = look.onAccent, checkedBorderColor = look.accent,
            uncheckedTrackColor = Color.Transparent, uncheckedThumbColor = look.muted, uncheckedBorderColor = look.muted
        )
    )
}

/** A short explanation under a panel or between two parts. */
@Composable
fun SheetNote(text: String, modifier: Modifier = Modifier, centered: Boolean = false) = Text(
    text, color = chatLook().muted, fontSize = 15.sp, lineHeight = 20.sp, textAlign = if (centered) TextAlign.Center else TextAlign.Start,
    modifier = modifier.fillMaxWidth().padding(horizontal = 6.dp)
)

/** A code to scan. The white around it is part of it: without it cameras do not find the code on a dark screen. */
@Composable
fun QrPicture(bitmap: Bitmap, label: String, size: Dp, modifier: Modifier = Modifier) {
    Box(modifier.background(Color.White, chatLook().shape).padding(14.dp)) {
        Image(bitmap.asImageBitmap(), contentDescription = label, modifier = Modifier.size(size))
    }
}

/** A labelled text field, as one row of a panel. */
@Composable
fun LookField(
    label: String,
    value: String,
    onValue: (String) -> Unit,
    modifier: Modifier = Modifier,
    hint: String = "",
    prefix: String = "",
    singleLine: Boolean = true,
    transformation: VisualTransformation = VisualTransformation.None,
    keyboard: KeyboardOptions = KeyboardOptions.Default,
    trailing: (@Composable () -> Unit)? = null
) {
    val look = chatLook()
    val style = TextStyle(color = look.ink, fontSize = 18.sp, fontWeight = FontWeight.Medium)
    Row(verticalAlignment = Alignment.CenterVertically) {
        BasicTextField(
            value = value, onValueChange = onValue, singleLine = singleLine, minLines = if (singleLine) 1 else 3, textStyle = style,
            cursorBrush = SolidColor(look.accent), visualTransformation = transformation, keyboardOptions = keyboard,
            modifier = modifier.weight(1f).semantics { contentDescription = label },
            decorationBox = { field ->
                Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(label, color = look.muted, fontSize = 14.sp)
                    Row {
                        if (prefix.isNotEmpty()) Text(prefix, style = style.copy(color = look.muted))
                        Box(Modifier.weight(1f)) {
                            if (value.isEmpty() && hint.isNotEmpty()) Text(hint, style = style.copy(color = look.muted, fontWeight = FontWeight.Normal))
                            field()
                        }
                    }
                }
            }
        )
        trailing?.invoke()
    }
}
