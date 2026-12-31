// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens.voice

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.model.ConferencePeerStatus
import com.kostadinosk.pulsemesh.ui.components.Hairline
import com.kostadinosk.pulsemesh.ui.components.LetterAvatar
import com.kostadinosk.pulsemesh.ui.components.Panel
import com.kostadinosk.pulsemesh.ui.theme.AvatarColors
import com.kostadinosk.pulsemesh.ui.theme.LocalPulseTokens
import com.kostadinosk.pulsemesh.ui.theme.chatLook
import com.kostadinosk.pulsemesh.util.AppStrings.tr

/**
 * Multi-peer Audio Conference Grid (up to 6 peers) displaying per-peer speaking rings
 * and host Mute / Kick controls.
 */
@Composable
fun ConferenceGridPanel(
    peers: List<ConferencePeerStatus>,
    onToggleMutePeer: (String) -> Unit,
    onKickPeer: (String) -> Unit,
    modifier: Modifier = Modifier,
    lang: String = "en"
) {
    if (peers.isEmpty()) return
    val look = chatLook()
    val visiblePeers = peers.take(6)

    Column(modifier.fillMaxWidth()) {
        Text(
            text = tr(lang, "In this call, ${visiblePeers.size} of 6", "Σε αυτή την κλήση, ${visiblePeers.size} από 6"),
            color = look.muted, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = 16.dp, bottom = 8.dp).semantics { heading() }
        )
        Panel(Modifier.testTag("conference_grid_panel")) {
            visiblePeers.forEachIndexed { index, peer ->
                if (index > 0) Hairline(startInset = 68.dp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 64.dp)
                        .padding(start = 15.dp, end = 6.dp)
                        .testTag("conference_peer_${peer.nodeId}"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(13.dp)
                ) {
                    LetterAvatar(peer.callsign, AvatarColors[Math.floorMod(peer.nodeId.hashCode(), AvatarColors.size)], 40.dp)
                    Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                        Text(
                            peer.callsign, color = look.ink, fontWeight = FontWeight.SemiBold, fontSize = 16.sp,
                            maxLines = 2, overflow = TextOverflow.Ellipsis
                        )
                        val note = when {
                            peer.isMuted -> tr(lang, "Muted", "Σε σίγαση")
                            peer.isSpeaking -> tr(lang, "Speaking", "Μιλάει")
                            else -> ""
                        }
                        if (note.isNotEmpty()) Text(note, color = if (peer.isMuted) look.muted else look.accent, fontSize = 14.sp)
                    }
                    IconButton(onClick = { onToggleMutePeer(peer.nodeId) }, modifier = Modifier.testTag("conference_mute_${peer.nodeId}")) {
                        Icon(
                            imageVector = if (peer.isMuted) Icons.Default.MicOff else Icons.Default.Mic,
                            contentDescription = if (peer.isMuted) tr(lang, "Unmute ${peer.callsign}", "Άρση σίγασης: ${peer.callsign}")
                            else tr(lang, "Mute ${peer.callsign}", "Σίγαση: ${peer.callsign}"),
                            tint = if (peer.isMuted) LocalPulseTokens.current.statusDanger else look.ink
                        )
                    }
                    IconButton(onClick = { onKickPeer(peer.nodeId) }, modifier = Modifier.testTag("conference_kick_${peer.nodeId}")) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = tr(lang, "Remove ${peer.callsign} from the call", "Αφαίρεση από την κλήση: ${peer.callsign}"),
                            tint = look.muted
                        )
                    }
                }
            }
        }
    }
}
