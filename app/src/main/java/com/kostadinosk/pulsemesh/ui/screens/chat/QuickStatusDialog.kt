// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DirectionsWalk
import androidx.compose.material.icons.outlined.Battery2Bar
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.PanTool
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.model.QuickStatusCode
import com.kostadinosk.pulsemesh.ui.components.Hairline
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.ui.theme.chatLook
import com.kostadinosk.pulsemesh.util.AppStrings.tr

/** A short state such as "Need water", sent to the public chat with one tap. */
@Composable
internal fun QuickStatusDialog(
    language: String,
    voiceOn: Boolean,
    lastCode: String?,
    onSend: (QuickStatusCode) -> Unit,
    onToggleVoice: () -> Unit,
    onDismiss: () -> Unit
) = ChatDialog(
    title = tr(language, "Quick status", "Γρήγορη κατάσταση"),
    onDismiss = onDismiss,
    dismissText = tr(language, "Close", "Κλείσιμο"),
    modifier = Modifier.testTag("quick_status_dialog")
) {
    DialogText(
        tr(language, "One tap sends it to Everyone. Anyone with PulseMesh can read it.", "Με ένα πάτημα στέλνεται σε Όλους. Όποιος έχει το PulseMesh μπορεί να το διαβάσει.")
    )
    Column { QuickStatusRows(language, voiceOn, lastCode, onSend, onToggleVoice) }
}

@Composable
private fun QuickStatusRows(
    language: String, voiceOn: Boolean, lastCode: String?, onSend: (QuickStatusCode) -> Unit, onToggleVoice: () -> Unit
) {
    val look = chatLook()
    QuickStatusCode.entries.forEach { code ->
        val icon = when (code) {
            QuickStatusCode.ALL_OK -> Icons.Outlined.CheckCircle
            QuickStatusCode.LOW_BATTERY -> Icons.Outlined.Battery2Bar
            QuickStatusCode.NEED_WATER -> Icons.Outlined.WaterDrop
            QuickStatusCode.MOVING -> Icons.AutoMirrored.Outlined.DirectionsWalk
            QuickStatusCode.NEED_HELP -> Icons.Outlined.PanTool
        }
        Row(
            modifier = Modifier.fillMaxWidth().clip(look.shape).clickable(role = Role.Button) { onSend(code) }
                .testTag("quick_status_${code.name}").heightIn(min = 52.dp).padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Icon(icon, contentDescription = null, tint = if (code == QuickStatusCode.NEED_HELP) look.failure else look.accent, modifier = Modifier.size(24.dp))
            Text(tr(language, code.spokenEn, code.spokenEl), color = look.ink, fontSize = 16.5.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            if (lastCode == code.name) Text(tr(language, "Last sent", "Τελευταία"), color = look.muted, fontSize = 13.sp)
        }
        Hairline(38.dp)
    }
    Row(
        modifier = Modifier.fillMaxWidth().toggleable(voiceOn, role = Role.Switch) { onToggleVoice() }
            .testTag("quick_status_voice_toggle").heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(tr(language, "Also say it aloud", "Και εκφώνηση"), color = look.ink, fontSize = 16.5.sp, modifier = Modifier.weight(1f))
        Switch(checked = voiceOn, onCheckedChange = null)
    }
}

@Preview(name = "Quick status, English")
@Composable
private fun PreviewQuickStatus() = PulseMeshTheme { Column { QuickStatusRows("en", false, "ALL_OK", {}, {}) } }

@Preview(name = "Quick status, Greek")
@Composable
private fun PreviewQuickStatusGreek() = PulseMeshTheme { Column { QuickStatusRows("el", true, "ALL_OK", {}, {}) } }
