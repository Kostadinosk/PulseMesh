// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.model.GroupRequest
import com.kostadinosk.pulsemesh.model.MeshGroup
import com.kostadinosk.pulsemesh.ui.theme.LocalPulsePalette
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.util.AppStrings

/** A name is chosen by the other side: long ones must not push the rest off the card. */
private fun short(name: String, max: Int) = if (name.length <= max) name else name.take(max) + "..."

@Composable
private fun GroupCard(tag: String, title: String, content: @Composable ColumnScope.() -> Unit) {
    val p = LocalPulsePalette.current
    Surface(
        color = p.card,
        contentColor = p.textPrimary,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, p.border),
        modifier = Modifier.fillMaxWidth().testTag(tag)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(text = title, color = p.textSecondary, fontSize = 12.sp)
            content()
        }
    }
}

/**
 * An invitation to a group that waits for the user. The sender's ID is on its own line, because anyone can choose a
 * name. [onDecline] is told whether to ignore this sender's invitations to this group from now on.
 */
@Composable
fun GroupRequestCard(request: GroupRequest, language: String, onAccept: () -> Unit, onDecline: (Boolean) -> Unit) {
    val p = LocalPulsePalette.current
    var ignore by remember(request.senderId, request.group.groupId) { mutableStateOf(false) }
    GroupCard("group_request_card", AppStrings.tr(language, "Group invitation", "Πρόσκληση σε ομάδα")) {
        Text(
            text = short(request.group.groupName, 40),
            fontWeight = FontWeight.Bold,
            fontSize = 15.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = AppStrings.tr(language, "From ", "Από ") + short(request.senderName, 32) + " · " +
                AppStrings.tr(language, "members: ", "μέλη: ") + request.group.memberIds.size,
            color = p.textSecondary,
            fontSize = 12.sp
        )
        Text(text = "ID " + request.senderId.takeLast(8), color = p.textSecondary, fontSize = 12.sp)
        if (!request.isContact) {
            Text(text = AppStrings.tr(language, "Not a contact", "Δεν είναι επαφή"), color = p.textSecondary, fontSize = 12.sp)
        }
        if (request.isUnconfirmed) {
            Text(
                text = AppStrings.tr(
                    language, "The name and the members are not confirmed.", "Το όνομα και τα μέλη δεν είναι επιβεβαιωμένα."
                ),
                color = p.textSecondary,
                fontSize = 12.sp
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
                .toggleable(value = ignore, role = Role.Checkbox, onValueChange = { ignore = it })
                .testTag("group_request_ignore")
        ) {
            Checkbox(checked = ignore, onCheckedChange = null)
            Spacer(Modifier.width(8.dp))
            Text(
                text = AppStrings.tr(
                    language, "If I decline, ignore this sender for this group",
                    "Αν απορρίψω, αγνόησε αυτόν τον αποστολέα για αυτήν την ομάδα"
                ),
                fontSize = 12.sp
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
        ) {
            TextButton(onClick = { onDecline(ignore) }, modifier = Modifier.testTag("group_request_decline")) {
                Text(AppStrings.tr(language, "Decline", "Απόρριψη"))
            }
            Button(onClick = onAccept, modifier = Modifier.testTag("group_request_accept")) {
                Text(AppStrings.tr(language, "Accept", "Αποδοχή"))
            }
        }
    }
}

/** A member's phone said that they left, without proof (2.4.9). The user decides. */
@Composable
fun GroupLeaveCard(groupName: String, memberId: String, language: String, onRemove: () -> Unit, onKeep: () -> Unit) {
    GroupCard("group_leave_card", short(groupName, 40)) {
        Text(
            text = AppStrings.tr(
                language, "$memberId seems to have left the group. This is not confirmed: anyone can send such a message.",
                "Ο $memberId φαίνεται ότι έφυγε από την ομάδα. Δεν είναι επιβεβαιωμένο: τέτοιο μήνυμα μπορεί να στείλει οποιοσδήποτε."
            ),
            fontSize = 13.sp
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
        ) {
            TextButton(onClick = onKeep, modifier = Modifier.testTag("group_leave_keep")) {
                Text(AppStrings.tr(language, "Keep", "Διατήρηση"))
            }
            TextButton(onClick = onRemove, modifier = Modifier.testTag("group_leave_remove")) {
                Text(AppStrings.tr(language, "Remove", "Αφαίρεση"))
            }
        }
    }
}

private fun previewRequest() = GroupRequest(
    MeshGroup("GRP-1234", "Hiking weekend", listOf("0xA1B2", "0xC3D4", "0xE5F6")),
    senderId = "00112233AABBCCDD", senderName = "Maria", receivedAt = 0L, isUnconfirmed = true
)

@Preview(name = "Group invitation", showBackground = true)
@Composable
fun PreviewGroupRequestCard() {
    PulseMeshTheme { GroupRequestCard(previewRequest(), "en", {}, {}) }
}

@Preview(name = "Group invitation (Greek)", showBackground = true)
@Composable
fun PreviewGroupRequestCardGreek() {
    PulseMeshTheme { GroupRequestCard(previewRequest(), "el", {}, {}) }
}

@Preview(name = "Member left", showBackground = true)
@Composable
fun PreviewGroupLeaveCard() {
    PulseMeshTheme { GroupLeaveCard("Hiking weekend", "0xA1B2", "en", {}, {}) }
}
