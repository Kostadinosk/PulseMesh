// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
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

/** An invitation to a group that waits for the user. The sender's ID is shown, because anyone can choose a name. */
@Composable
fun GroupRequestCard(request: GroupRequest, language: String, onAccept: () -> Unit, onDecline: () -> Unit) {
    val p = LocalPulsePalette.current
    val id = request.senderId.takeLast(8)
    Surface(
        color = p.card,
        contentColor = p.textPrimary,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, p.border),
        modifier = Modifier.fillMaxWidth().testTag("group_request_card")
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                text = AppStrings.tr(language, "Group invitation", "Πρόσκληση σε ομάδα"),
                color = p.textSecondary,
                fontSize = 12.sp
            )
            Text(
                text = request.group.groupName,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = AppStrings.tr(language, "From ", "Από ") + "${request.senderName} ($id) · " +
                    AppStrings.tr(language, "members: ", "μέλη: ") + request.group.memberIds.size,
                color = p.textSecondary,
                fontSize = 12.sp
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
            ) {
                TextButton(onClick = onDecline, modifier = Modifier.testTag("group_request_decline")) {
                    Text(AppStrings.tr(language, "Decline", "Απόρριψη"))
                }
                Button(onClick = onAccept, modifier = Modifier.testTag("group_request_accept")) {
                    Text(AppStrings.tr(language, "Accept", "Αποδοχή"))
                }
            }
        }
    }
}

private fun previewRequest() = GroupRequest(
    MeshGroup("GRP-1234", "Hiking weekend", listOf("0xA1B2", "0xC3D4", "0xE5F6")),
    senderId = "00112233AABBCCDD", senderName = "Maria", receivedAt = 0L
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
