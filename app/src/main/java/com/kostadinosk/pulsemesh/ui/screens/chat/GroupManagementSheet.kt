// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens.chat

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AdminPanelSettings
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.PersonRemove
import androidx.compose.material.icons.outlined.QrCode
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.model.MeshGroup
import com.kostadinosk.pulsemesh.ui.components.Hairline
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.ui.theme.chatLook
import com.kostadinosk.pulsemesh.util.AppStrings.tr
import com.kostadinosk.pulsemesh.util.QrCodeGenerator

/** The members of a group: add, remove, make admin, change the key, show the invitation code. */
@Composable
fun GroupManagementSheet(
    group: MeshGroup,
    onDismiss: () -> Unit,
    onAddMember: (String) -> Unit,
    onRemoveMember: (String) -> Unit,
    onToggleAdmin: (String) -> Unit,
    onRotateGroupKey: () -> Unit,
    qrInvitePayload: String,
    /** The code is on screen: whoever scans it may now ask to be added. */
    onQrShown: () -> Unit = {},
    lang: String = "en"
) {
    val look = chatLook()
    var newMemberInput by remember { mutableStateOf("") }
    var showQr by remember { mutableStateOf(false) }
    LaunchedEffect(showQr) { if (showQr) onQrShown() }

    val qrBitmap = remember(qrInvitePayload, showQr) {
        if (showQr && qrInvitePayload.isNotBlank()) {
            runCatching { QrCodeGenerator.generateBitmap(qrInvitePayload, pixelSize = 380) }.getOrNull()
        } else null
    }

    ChatDialog(
        title = group.groupName.ifBlank { group.groupId },
        onDismiss = onDismiss,
        modifier = Modifier.testTag("group_mgmt_sheet"),
        dismissText = tr(lang, "Close", "Κλείσιμο")
    ) {
        DialogText(
            tr(
                lang, "Encrypted, ${group.memberIds.size} members. Group key number ${group.keyEpoch}.",
                "Κρυπτογραφημένη, ${group.memberIds.size} μέλη. Κλειδί ομάδας νούμερο ${group.keyEpoch}."
            )
        )
        ChatField(newMemberInput, { newMemberInput = it }, tr(lang, "@name or ID", "@όνομα ή ID"), Modifier.testTag("group_add_member_input"))
        WideButton(
            tr(lang, "Add to the group", "Προσθήκη στην ομάδα"),
            {
                onAddMember(newMemberInput.trim())
                newMemberInput = ""
            },
            Modifier.fillMaxWidth().testTag("group_add_member_btn"), enabled = newMemberInput.isNotBlank()
        )
        Column {
            group.memberIds.forEachIndexed { index, memberId ->
                key(memberId) {
                    val isAdmin = group.adminIds.any { it.equals(memberId, ignoreCase = true) }
                    if (index > 0) Hairline()
                    Row(modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(memberId, color = look.ink, fontFamily = look.metaFont, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            if (isAdmin) Text(tr(lang, "Admin", "Διαχειριστής"), color = look.accent, fontSize = 13.sp)
                        }
                        IconButton(onClick = { onToggleAdmin(memberId) }, modifier = Modifier.size(48.dp)) {
                            Icon(
                                Icons.Outlined.AdminPanelSettings,
                                contentDescription = if (isAdmin) tr(lang, "Remove $memberId as admin", "Αφαίρεση $memberId από διαχειριστή")
                                else tr(lang, "Make $memberId an admin", "Ορισμός $memberId ως διαχειριστή"),
                                tint = if (isAdmin) look.accent else look.muted
                            )
                        }
                        IconButton(onClick = { onRemoveMember(memberId) }, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Outlined.PersonRemove, contentDescription = tr(lang, "Remove $memberId", "Αφαίρεση $memberId"), tint = look.failure)
                        }
                    }
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            WideButton(
                if (showQr) tr(lang, "Hide QR code", "Απόκρυψη κωδικού QR") else tr(lang, "Invite with a QR code", "Πρόσκληση με κωδικό QR"),
                { showQr = !showQr }, Modifier.fillMaxWidth().testTag("group_qr_invite_btn"), ButtonKind.PLAIN, icon = Icons.Outlined.QrCode
            )
            if (showQr) Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                if (qrBitmap != null) Image(
                    bitmap = qrBitmap.asImageBitmap(),
                    contentDescription = tr(lang, "Group invitation QR code", "Κωδικός QR πρόσκλησης στην ομάδα"),
                    modifier = Modifier.size(200.dp)
                )
                if (qrInvitePayload.isNotBlank()) Text(
                    text = qrInvitePayload.take(64) + if (qrInvitePayload.length > 64) "..." else "",
                    color = look.muted, fontFamily = look.metaFont, fontSize = 12.sp
                )
            }
            WideButton(
                tr(lang, "Change the group key", "Αλλαγή κλειδιού ομάδας"), onRotateGroupKey,
                Modifier.fillMaxWidth().testTag("group_rotate_key_btn"), ButtonKind.PLAIN, icon = Icons.Outlined.Key
            )
        }
    }
}

@Composable
private fun SheetPreview(lang: String) = PulseMeshTheme {
    GroupManagementSheet(MeshGroup("GRP-1234", "Hiking weekend", listOf("0xA1B2", "0xC3D4")), {}, {}, {}, {}, {}, "", lang = lang)
}

@Preview(name = "Group members, English")
@Composable
private fun PreviewGroupSheet() = SheetPreview("en")

@Preview(name = "Group members, Greek")
@Composable
private fun PreviewGroupSheetGreek() = SheetPreview("el")
