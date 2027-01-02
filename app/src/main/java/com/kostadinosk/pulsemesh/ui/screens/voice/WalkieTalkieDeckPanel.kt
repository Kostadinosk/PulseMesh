// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens.voice

import com.kostadinosk.pulsemesh.util.AppStrings.tr
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.ui.theme.LocalPulsePalette
import com.kostadinosk.pulsemesh.voice.PttChannelState

/**
 * Zello-style Walkie-Talkie PTT Channel Deck:
 * - Named channel pills (`#tactical`, `#ops`, `#medic`, plus custom `#channel` join dialog)
 * - Active floor-holder banner
 * - Courtesy Roger Beep toggle
 */
@Composable
fun WalkieTalkieDeckPanel(
    channels: List<PttChannelState>,
    activeChannelId: String,
    courtesyBeepEnabled: Boolean,
    onJoinChannel: (String) -> Unit,
    onToggleCourtesyBeep: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    lang: String = "en"
) {
    val p = LocalPulsePalette.current
    val effectiveChannels = channels.ifEmpty {
        listOf(
            PttChannelState("#tactical", "#tactical", isJoined = true),
            PttChannelState("#ops", "#ops", isJoined = false),
            PttChannelState("#medic", "#medic", isJoined = false)
        )
    }
    val currentChannel = effectiveChannels.firstOrNull { it.channelId == activeChannelId } ?: effectiveChannels.first()
    var showJoinDialog by remember { mutableStateOf(false) }
    var customChannelName by remember { mutableStateOf("") }

    Surface(
        color = p.card,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, p.border),
        modifier = modifier
            .fillMaxWidth()
            .testTag("walkie_talkie_deck_panel")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = tr(lang, "PTT CHANNELS", "ΚΑΝΑΛΙΑ PTT"),
                    color = p.cyan,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 10.sp
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = tr(lang, "Roger Beep", "Ηχητικό λήξης (Roger)"),
                        color = p.textSecondary,
                        fontSize = 11.sp
                    )
                    Switch(
                        checked = courtesyBeepEnabled,
                        onCheckedChange = onToggleCourtesyBeep,
                        modifier = Modifier.testTag("ptt_courtesy_beep_switch")
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                effectiveChannels.forEach { ch ->
                    val selected = ch.channelId == activeChannelId
                    Surface(
                        color = if (selected) p.emerald.copy(alpha = 0.2f) else p.surfaceVariant,
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, if (selected) p.emerald else p.border),
                        modifier = Modifier
                            .clickable { onJoinChannel(ch.channelId) }
                            .testTag("ptt_channel_chip_${ch.channelId}")
                    ) {
                        Text(
                            text = ch.channelId,
                            color = if (selected) p.emerald else p.textSecondary,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                        )
                    }
                }
                Surface(
                    color = p.surfaceVariant,
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(1.dp, p.cyan.copy(alpha = 0.5f)),
                    modifier = Modifier
                        .clickable { showJoinDialog = true }
                        .testTag("ptt_join_channel_btn")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.Add, contentDescription = tr(lang, "Join Channel", "Σύνδεση σε κανάλι"), tint = p.cyan, modifier = Modifier.size(13.dp))
                        Spacer(Modifier.width(3.dp))
                        Text(tr(lang, "Join", "Σύνδεση"), color = p.cyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.testTag("ptt_floor_holder_banner")
            ) {
                Icon(
                    imageVector = Icons.Default.GraphicEq,
                    contentDescription = null,
                    tint = if (currentChannel.activeFloorNodeId.isNotBlank()) p.emerald else p.textMuted,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = if (currentChannel.activeFloorNodeId.isNotBlank()) {
                        tr(lang, "FLOOR: ${currentChannel.activeFloorCallsign.ifBlank { currentChannel.activeFloorNodeId }} on ${currentChannel.channelId}", "ΜΙΛΑ: ${currentChannel.activeFloorCallsign.ifBlank { currentChannel.activeFloorNodeId }} στο ${currentChannel.channelId}")
                    } else {
                        tr(lang, "FLOOR CLEAR on ${currentChannel.channelId}", "ΕΛΕΥΘΕΡΟ στο ${currentChannel.channelId}")
                    },
                    color = if (currentChannel.activeFloorNodeId.isNotBlank()) p.emerald else p.textMuted,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp
                )
            }
        }
    }

    if (showJoinDialog) {
        AlertDialog(
            onDismissRequest = { showJoinDialog = false },
            title = { Text(tr(lang, "Join PTT Channel", "Σύνδεση σε κανάλι PTT")) },
            text = {
                OutlinedTextField(
                    value = customChannelName,
                    onValueChange = { customChannelName = it },
                    label = { Text(tr(lang, "Channel (e.g. alpha_ops)", "Κανάλι (π.χ. alpha_ops)")) },
                    singleLine = true
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (customChannelName.isNotBlank()) {
                            onJoinChannel(customChannelName)
                            customChannelName = ""
                        }
                        showJoinDialog = false
                    }
                ) {
                    Text(tr(lang, "JOIN", "ΣΥΝΔΕΣΗ"))
                }
            },
            dismissButton = {
                TextButton(onClick = { showJoinDialog = false }) { Text(tr(lang, "Cancel", "Ακύρωση")) }
            }
        )
    }
}
