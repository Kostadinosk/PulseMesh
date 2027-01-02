// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.outlined.Chat
import androidx.compose.material.icons.outlined.Terrain
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.BuildConfig
import com.kostadinosk.pulsemesh.model.MeshNode
import com.kostadinosk.pulsemesh.service.TacticalSensorService
import com.kostadinosk.pulsemesh.ui.screens.map.hasPosition
import com.kostadinosk.pulsemesh.ui.screens.map.personColor
import com.kostadinosk.pulsemesh.ui.screens.map.personLine
import com.kostadinosk.pulsemesh.ui.theme.ChatTypography
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.ui.theme.chatLook
import com.kostadinosk.pulsemesh.ui.theme.glassBar
import com.kostadinosk.pulsemesh.util.AppStrings.tr

/**
 * Someone tapped on the map: where they are, and writing or calling them. Battery and signal strength are not shown,
 * because a phone that never sent them only has a stand-in value here.
 */
@Composable
fun TelemetryHudCard(
    node: MeshNode,
    userLat: Double?,
    userLon: Double?,
    onClose: () -> Unit,
    onCall: () -> Unit,
    onMessage: () -> Unit,
    deviceHeadingDeg: Float = 0f,
    userAltitudeMeters: Double? = null,
    onVerifyFingerprint: (String) -> Unit = {},
    modifier: Modifier = Modifier,
    lang: String = "en"
) = ChatTypography {
    val look = chatLook()
    val altitude = if (node.isSelf) userAltitudeMeters ?: node.altitudeM else node.altitudeM
    // 0 is what a phone without a compass gives: then there is no arrow, only the direction in words.
    val arrow = if (deviceHeadingDeg != 0f && !node.isSelf && userLat != null && userLon != null && hasPosition(node.latitude, node.longitude)) {
        TacticalSensorService.calculateRelativeBearingDegrees(
            TacticalSensorService.calculateBearingDegrees(userLat, userLon, node.latitude, node.longitude), deviceHeadingDeg
        )
    } else null

    Column(
        modifier = modifier.navigationBarsPadding().padding(horizontal = PanelMargin, vertical = 12.dp).widthIn(max = 600.dp).fillMaxWidth()
            .glassBar(look, look.panelShape).heightIn(max = 380.dp).verticalScroll(rememberScrollState()).padding(vertical = 12.dp)
            .testTag("map_person_card")
    ) {
        Row(
            Modifier.padding(start = 16.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            LetterAvatar(node.callsign, personColor(node.id), 50.dp)
            Column(Modifier.weight(1f)) {
                Text(node.callsign, color = look.ink, fontSize = 19.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    if (node.isSelf) tr(lang, "This phone", "Αυτό το κινητό") else personLine(lang, userLat, userLon, node, System.currentTimeMillis()),
                    color = look.muted, fontSize = 15.sp, lineHeight = 20.sp
                )
            }
            if (arrow != null) {
                Icon(
                    Icons.Default.Navigation, contentDescription = tr(lang, "The arrow points to them", "Το βέλος δείχνει προς το άτομο"),
                    tint = look.accent, modifier = Modifier.size(26.dp).rotate(arrow)
                )
            }
            RoundButton(Icons.Default.Close, tr(lang, "Close", "Κλείσιμο"), onClose)
        }
        if (altitude != 0.0) {
            SheetRow(Icons.Outlined.Terrain, tr(lang, "Height above the sea", "Υψόμετρο")) {
                Text("${altitude.toInt()} m", color = look.muted, fontSize = 15.sp)
            }
        }
        if (!node.isSelf) {
            SheetRow(
                Icons.Outlined.VerifiedUser, tr(lang, "Safety number", "Αριθμός ασφαλείας"),
                Modifier.clickable(role = Role.Button) { onVerifyFingerprint(node.id) },
                note = if (node.safetyFingerprint.isNotBlank()) tr(lang, "Compare it to be sure it is them", "Συγκρίνετέ τον για να είστε σίγουροι")
                else tr(lang, "Their key is not known yet", "Το κλειδί τους δεν είναι γνωστό ακόμα")
            ) { Icon(Icons.Default.ChevronRight, contentDescription = null, tint = look.muted, modifier = Modifier.size(20.dp)) }
            Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                BigButton(tr(lang, "Message", "Μήνυμα"), onMessage, Modifier.weight(1f), main = true, icon = Icons.Outlined.Chat)
                if (BuildConfig.IS_FULL_FLAVOR) BigButton(tr(lang, "Call", "Κλήση"), onCall, Modifier.weight(1f), icon = Icons.Default.Call)
            }
        }
    }
}

@Preview(name = "Person on the map")
@Composable
private fun PreviewPersonCard() {
    PulseMeshTheme {
        TelemetryHudCard(
            MeshNode(id = "0x1", callsign = "Alpha-01", latitude = 37.99, longitude = 23.73, altitudeM = 120.0, lastSeenMs = System.currentTimeMillis()),
            37.98, 23.72, {}, {}, {}, deviceHeadingDeg = 20f
        )
    }
}
