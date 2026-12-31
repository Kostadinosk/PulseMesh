// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens.voice

import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.ui.theme.AcceptGreen
import com.kostadinosk.pulsemesh.model.CallPrivacy
import com.kostadinosk.pulsemesh.ui.components.Panel
import com.kostadinosk.pulsemesh.ui.theme.chatLook
import com.kostadinosk.pulsemesh.ui.theme.danger
import com.kostadinosk.pulsemesh.ui.theme.glossy
import com.kostadinosk.pulsemesh.ui.theme.pressable
import com.kostadinosk.pulsemesh.ui.theme.raised

/** How one of the big round call buttons is filled. */
internal enum class CallControlKind { PLAIN, ON, MUTED, END, ACCEPT }

/** One big call button with its name under it. Square in Tactical and Field Ops. */
@Composable
internal fun RowScope.CallControl(
    icon: ImageVector, label: String, kind: CallControlKind, onClick: () -> Unit, tag: String, size: Dp = 68.dp
) {
    val look = chatLook()
    val shape = look.controlShape
    val touches = remember { MutableInteractionSource() }
    val fill = when (kind) {
        CallControlKind.PLAIN -> Modifier.pressable(look, shape)
        CallControlKind.ON -> Modifier.glossy(look, shape)
        CallControlKind.MUTED -> Modifier.glossy(look, shape, color = look.amber)
        CallControlKind.END -> Modifier.danger(look, shape)
        CallControlKind.ACCEPT -> Modifier.glossy(look, shape, color = AcceptGreen)
    }
    val tint = when (kind) {
        CallControlKind.PLAIN -> look.ink
        CallControlKind.ON -> look.onFill
        CallControlKind.MUTED -> Color.Black
        CallControlKind.END, CallControlKind.ACCEPT -> Color.White
    }
    Column(
        modifier = Modifier.weight(1f),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(size)
                .testTag(tag)
                .clickable(touches, indication = null, role = Role.Button, onClick = onClick)
                .then(fill)
                .indication(touches, ripple()),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(29.dp))
        }
        Text(label, color = look.ink, fontSize = 13.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center, maxLines = 2)
    }
}

/** White text and icons can be read on it. */

/** The panel the call buttons stand on. */
@Composable
internal fun CallControls(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Panel(modifier.widthIn(max = 640.dp).padding(horizontal = 24.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 18.dp, bottom = 14.dp),
            verticalAlignment = Alignment.Top,
            content = content
        )
    }
}

/**
 * Who can listen to this call, with a lock that is closed only when it is encrypted. [more] is another short
 * fact after it, such as the quality of the connection.
 */
@Composable
internal fun CallFactPill(privacy: CallPrivacy, text: String, modifier: Modifier = Modifier) {
    val look = chatLook()
    Row(
        modifier = modifier
            .raised(look, look.barShape)
            .padding(horizontal = 15.dp, vertical = 9.dp)
            .testTag(if (privacy == CallPrivacy.NONE) "call_quality_label" else "call_privacy_label"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (privacy != CallPrivacy.NONE) {
            val closed = privacy == CallPrivacy.ENCRYPTED
            Icon(
                imageVector = if (closed) Icons.Outlined.Lock else Icons.Outlined.LockOpen,
                contentDescription = null,
                tint = when (privacy) {
                    CallPrivacy.ENCRYPTED -> look.online
                    CallPrivacy.SETTING_UP -> look.muted
                    else -> look.amber
                },
                modifier = Modifier.size(17.dp)
            )
        }
        Text(text, color = look.ink, fontSize = 14.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center, modifier = Modifier.weight(1f, fill = false))
    }
}
