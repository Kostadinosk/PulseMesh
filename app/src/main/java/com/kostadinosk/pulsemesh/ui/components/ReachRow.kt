// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.mesh.PeerProximity
import com.kostadinosk.pulsemesh.model.MeshNode
import com.kostadinosk.pulsemesh.ui.theme.AvatarColors
import com.kostadinosk.pulsemesh.ui.theme.ChatTypography
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.ui.theme.chatLook
import com.kostadinosk.pulsemesh.ui.theme.glossy
import com.kostadinosk.pulsemesh.ui.theme.raised
import com.kostadinosk.pulsemesh.util.AppStrings.tr
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState
import kotlinx.coroutines.delay

/**
 * The people a radio of this phone has heard in the last 90 seconds, itself or through other phones. Contacts that
 * are only reachable over the internet are not in it. With Bluetooth off, only those on the same Wi-Fi count.
 */
fun peopleInReach(state: MeshUiState, nowMs: Long, bluetoothOff: Boolean = false): List<MeshNode> = state.nodes
    .filter { !it.isSelf && it.id.isNotBlank() && PeerProximity.isNearby(it.transports, it.lastSeenMs, nowMs) }
    .filter { !bluetoothOff || PeerProximity.hasWifiLink(it.transports) }
    .distinctBy { it.id.trim().uppercase().removePrefix("0X") }

/** "3 people in reach". */
fun reachText(count: Int, lang: String): String = when (count) {
    0 -> tr(lang, "Nobody in reach yet", "Κανείς σε εμβέλεια ακόμα")
    1 -> tr(lang, "1 person in reach", "1 άτομο σε εμβέλεια")
    else -> tr(lang, "$count people in reach", "$count άτομα σε εμβέλεια")
}

/** The clock for [peopleInReach], so someone who went away also leaves the screen. */
@Composable
fun rememberReachClock(): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(10_000L)
            now = System.currentTimeMillis()
        }
    }
    return now
}

/**
 * Who is in reach, under the title of the chat list. It opens the connection details. When Bluetooth or a
 * permission is off it says so and has the button that fixes it.
 */
@Composable
fun ReachRow(
    state: MeshUiState,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    bluetoothOff: Boolean = false,
    onTurnOnBluetooth: () -> Unit = {},
    onRequestPermissions: () -> Unit = {}
) = ChatTypography {
    val look = chatLook()
    val lang = state.appLanguage
    val clock = rememberReachClock()
    // Someone heard since the clock last moved is still counted: the state brings a newer time with it.
    val people = remember(state.nodes, clock, bluetoothOff) { peopleInReach(state, maxOf(clock, System.currentTimeMillis()), bluetoothOff) }
    val permissionsOff = !state.hasRequiredPermissions

    val problem = when {
        bluetoothOff -> tr(lang, "Bluetooth is off", "Το Bluetooth είναι κλειστό")
        permissionsOff -> tr(lang, "Some permissions are off", "Λείπουν κάποιες άδειες")
        else -> null
    }
    val title = if (people.isEmpty() && problem != null) problem else reachText(people.size, lang)
    val detail = when {
        problem != null && people.isNotEmpty() -> problem
        bluetoothOff -> tr(lang, "Nearby phones, calls and Wi-Fi invites need it", "Χρειάζεται για κοντινά κινητά, κλήσεις και προσκλήσεις Wi-Fi")
        permissionsOff -> tr(lang, "People nearby may not be found", "Ίσως δεν βρεθούν άτομα κοντά σας")
        state.isInternetEnabled && state.usernameRelayUrl.isBlank() ->
            tr(lang, "Internet is on, but no relay is set", "Το internet είναι ανοιχτό, αλλά δεν έχει οριστεί relay")
        state.isInternetEnabled && state.claimedUsername.isBlank() ->
            tr(lang, "Set a @username to be found over the internet", "Ορίστε @username για να σας βρίσκουν μέσω internet")
        else -> null
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .raised(look, look.rowShape)
            .clickable(
                role = Role.Button, onClick = onOpen,
                onClickLabel = tr(lang, "open connection details", "άνοιγμα στοιχείων σύνδεσης")
            )
            .testTag("top_bar_mesh_status_pill")
            .heightIn(min = 52.dp)
            .padding(start = 10.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (people.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy((-11).dp), modifier = Modifier.testTag("reach_avatars")) {
                people.take(3).forEach { person ->
                    // The gap in the panel colour keeps overlapping avatars apart.
                    Box(Modifier.clip(look.avatarShape).background(look.ring).padding(2.dp)) {
                        LetterAvatar(person.callsign, AvatarColors[Math.floorMod("dm_${person.id}".hashCode(), AvatarColors.size)], 30.dp)
                    }
                }
            }
        }
        Column(Modifier.weight(1f).padding(start = if (people.isEmpty()) 6.dp else 0.dp)) {
            Text(title, color = look.ink, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
            if (detail != null) Text(detail, color = look.muted, fontSize = 12.5.sp, lineHeight = 16.sp)
        }
        when {
            bluetoothOff -> FixButton(tr(lang, "Turn on", "Άνοιγμα"), "bluetooth_turn_on", onTurnOnBluetooth)
            permissionsOff -> FixButton(tr(lang, "Allow", "Άδειες"), "top_bar_grant_perms_btn", onRequestPermissions)
            else -> Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = look.muted, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun FixButton(text: String, tag: String, onClick: () -> Unit) {
    val look = chatLook()
    val touches = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier.heightIn(min = 48.dp).clickable(touches, indication = null, role = Role.Button, onClick = onClick).testTag(tag),
        contentAlignment = Alignment.Center
    ) {
        Box(Modifier.heightIn(min = 36.dp).glossy(look, look.buttonShape).indication(touches, ripple()).padding(horizontal = 14.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
            Text(text, color = look.onFill, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun ReachPreview(lang: String) = PulseMeshTheme {
    val near = listOf("Maria", "Nikos", "Alex").map { MeshNode(id = it, callsign = it, transports = setOf("BLE")) }
    Column(Modifier.background(chatLook().base.last()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ReachRow(MeshUiState(appLanguage = lang, hasRequiredPermissions = true, nodes = near), onOpen = {})
        ReachRow(MeshUiState(appLanguage = lang, hasRequiredPermissions = true), onOpen = {})
        ReachRow(MeshUiState(appLanguage = lang), onOpen = {})
        ReachRow(MeshUiState(appLanguage = lang, hasRequiredPermissions = true), onOpen = {}, bluetoothOff = true)
    }
}

@Preview(name = "Reach row, English")
@Composable
private fun PreviewReachRow() = ReachPreview("en")

@Preview(name = "Reach row, Greek")
@Composable
private fun PreviewReachRowGreek() = ReachPreview("el")
