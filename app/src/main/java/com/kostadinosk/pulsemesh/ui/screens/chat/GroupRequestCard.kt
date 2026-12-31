// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens.chat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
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
import com.kostadinosk.pulsemesh.ui.components.Panel
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.ui.theme.chatLook
import com.kostadinosk.pulsemesh.util.AppStrings

/** A name is chosen by the other side: long ones must not push the rest off the card. */
private fun short(name: String, max: Int) = if (name.length <= max) name else name.take(max) + "..."

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GroupCard(tag: String, title: String, buttons: @Composable () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val look = chatLook()
    Panel(Modifier.testTag(tag)) {
        Column(modifier = Modifier.padding(15.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(text = title, color = look.muted, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            content()
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End), verticalArrangement = Arrangement.spacedBy(10.dp)
            ) { buttons() }
        }
    }
}

/**
 * An invitation to a group that waits for the user. The sender's ID is on its own line, because anyone can choose a
 * name. [onDecline] is told whether to ignore this sender's invitations to this group from now on.
 */
@Composable
fun GroupRequestCard(request: GroupRequest, language: String, onAccept: () -> Unit, onDecline: (Boolean) -> Unit) {
    val look = chatLook()
    fun tr(en: String, el: String) = AppStrings.tr(language, en, el)
    var ignore by remember(request.senderId, request.group.groupId) { mutableStateOf(false) }
    GroupCard("group_request_card", tr("Group invitation", "Πρόσκληση σε ομάδα"), buttons = {
        WideButton(tr("Decline", "Απόρριψη"), { onDecline(ignore) }, Modifier.testTag("group_request_decline"), ButtonKind.PLAIN)
        WideButton(tr("Accept", "Αποδοχή"), onAccept, Modifier.testTag("group_request_accept"))
    }) {
        Text(
            text = short(request.group.groupName, 40), color = look.ink, fontWeight = FontWeight.SemiBold, fontSize = 17.sp,
            maxLines = 2, overflow = TextOverflow.Ellipsis
        )
        val sender = short(request.senderName, 32)
        val count = request.group.memberIds.size
        DialogText(tr("From $sender, $count members", "Από $sender, $count μέλη"))
        DialogText("ID " + request.senderId.takeLast(8))
        if (!request.isContact) DialogText(tr("Not a contact", "Δεν είναι επαφή"), look.warning)
        if (request.isUnconfirmed) DialogText(
            tr("The name and the members are not confirmed.", "Το όνομα και τα μέλη δεν είναι επιβεβαιωμένα."), look.warning
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
                .toggleable(value = ignore, role = Role.Checkbox, onValueChange = { ignore = it })
                .testTag("group_request_ignore")
                .heightIn(min = 48.dp)
        ) {
            Checkbox(
                checked = ignore, onCheckedChange = null,
                colors = CheckboxDefaults.colors(checkedColor = look.accent, checkmarkColor = look.onAccent, uncheckedColor = look.muted)
            )
            Spacer(Modifier.width(10.dp))
            DialogText(
                tr("If I decline, ignore this sender for this group", "Αν απορρίψω, αγνόησε αυτόν τον αποστολέα για αυτήν την ομάδα"), look.ink
            )
        }
    }
}

/** A member's phone said that they left, without proof (2.4.9). The user decides. */
@Composable
fun GroupLeaveCard(groupName: String, memberId: String, language: String, onRemove: () -> Unit, onKeep: () -> Unit) {
    GroupCard("group_leave_card", short(groupName, 40), buttons = {
        WideButton(AppStrings.tr(language, "Keep", "Διατήρηση"), onKeep, Modifier.testTag("group_leave_keep"), ButtonKind.PLAIN)
        WideButton(AppStrings.tr(language, "Remove", "Αφαίρεση"), onRemove, Modifier.testTag("group_leave_remove"), ButtonKind.PLAIN)
    }) {
        DialogText(
            AppStrings.tr(
                language, "$memberId seems to have left the group. This is not confirmed: anyone can send such a message.",
                "Ο $memberId φαίνεται ότι έφυγε από την ομάδα. Δεν είναι επιβεβαιωμένο: τέτοιο μήνυμα μπορεί να στείλει οποιοσδήποτε."
            ),
            chatLook().ink
        )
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
