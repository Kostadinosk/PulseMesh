// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens.map

import com.kostadinosk.pulsemesh.ui.components.LocalBarInset
import com.kostadinosk.pulsemesh.ui.theme.raised
import com.kostadinosk.pulsemesh.ui.theme.glossy
import com.kostadinosk.pulsemesh.ui.theme.glassBar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddLocationAlt
import androidx.compose.material.icons.filled.LocationOff
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.mesh.PeerProximity
import com.kostadinosk.pulsemesh.model.LocationShareMode
import com.kostadinosk.pulsemesh.model.MeshNode
import com.kostadinosk.pulsemesh.model.TacticalWaypoint
import com.kostadinosk.pulsemesh.model.WaypointType
import com.kostadinosk.pulsemesh.service.LiveMeshNetworkService
import com.kostadinosk.pulsemesh.service.TacticalSensorService
import com.kostadinosk.pulsemesh.ui.screens.ChatAvatar
import com.kostadinosk.pulsemesh.ui.theme.ChatLook
import com.kostadinosk.pulsemesh.ui.theme.ChatTypography
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.ui.theme.chatLook
import com.kostadinosk.pulsemesh.util.AppStrings.tr
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState
import java.util.Locale

/** The device has a position that can be sent or measured from. */
internal fun hasPosition(lat: Double?, lon: Double?): Boolean = lat != null && lon != null && (lat != 0.0 || lon != 0.0)

/** A position sent as "approximate" is rounded to two decimals, so what is measured to it is approximate too. */
private fun isRounded(value: Double) = kotlin.math.abs(value * 100.0 - kotlin.math.round(value * 100.0)) < 1e-6

/** "350 m, north" from the real positions, or null when either of them is not known. */
internal fun placeLabel(lang: String, userLat: Double?, userLon: Double?, lat: Double, lon: Double): String? {
    if (!hasPosition(userLat, userLon) || !hasPosition(lat, lon)) return null
    val meters = LiveMeshNetworkService.calculateDistanceMeters(userLat!!, userLon!!, lat, lon)
    val locale = if (lang == "el") Locale.forLanguageTag("el") else Locale.US
    val distance = if (meters >= 1000) "%.1f km".format(locale, meters / 1000.0) else "${meters.toInt()} m"
    // Eight directions, starting at north and going clockwise.
    val bearing = TacticalSensorService.calculateBearingDegrees(userLat, userLon, lat, lon)
    val direction = listOf(
        tr(lang, "north", "βόρεια"), tr(lang, "north-east", "βορειοανατολικά"),
        tr(lang, "east", "ανατολικά"), tr(lang, "south-east", "νοτιοανατολικά"),
        tr(lang, "south", "νότια"), tr(lang, "south-west", "νοτιοδυτικά"),
        tr(lang, "west", "δυτικά"), tr(lang, "north-west", "βορειοδυτικά")
    )[((bearing + 22.5f) / 45f).toInt() % 8]
    val about = if (isRounded(lat) && isRounded(lon)) tr(lang, "about ", "περίπου ") else ""
    return "$about$distance, $direction"
}

/** Where someone is and how they were last heard, saying only what is known. */
internal fun personLine(lang: String, userLat: Double?, userLon: Double?, node: MeshNode, nowMs: Long): String {
    val place = placeLabel(lang, userLat, userLon, node.latitude, node.longitude)
        ?: if (hasPosition(node.latitude, node.longitude)) tr(lang, "Distance unknown", "Άγνωστη απόσταση")
        else tr(lang, "No location", "Χωρίς τοποθεσία")
    val minutes = (nowMs - node.lastSeenMs) / 60_000
    val heard = when {
        nowMs - node.lastSeenMs > PeerProximity.NEARBY_WINDOW_MS ->
            tr(lang, "last heard ${maxOf(1, minutes)} min ago", "τελευταίο σήμα πριν ${maxOf(1, minutes)} λ.")
        node.hopCount > 1 -> tr(lang, "through other phones", "μέσω άλλων τηλεφώνων")
        PeerProximity.isNearby(node.transports, node.lastSeenMs, nowMs) -> tr(lang, "nearby", "κοντά")
        else -> ""
    }
    return listOf(place, heard).filter { it.isNotBlank() }.joinToString(" · ")
}

internal fun shareModeName(lang: String, mode: LocationShareMode): String = when (mode) {
    LocationShareMode.OFF -> tr(lang, "Off", "Ανενεργή")
    LocationShareMode.COARSE -> tr(lang, "Approximate", "Κατά προσέγγιση")
    LocationShareMode.EXACT -> tr(lang, "Exact", "Ακριβής")
}

private fun pinTypeName(lang: String, type: WaypointType): String = when (type) {
    WaypointType.SOS -> "SOS"
    WaypointType.HAZARD -> tr(lang, "Hazard", "Κίνδυνος")
    WaypointType.SUPPLY -> tr(lang, "Supplies", "Εφόδια")
    WaypointType.WATER -> tr(lang, "Water", "Νερό")
    WaypointType.CACHE -> tr(lang, "Cache", "Κρύπτη")
    WaypointType.RALLY -> tr(lang, "Rally point", "Σημείο συγκέντρωσης")
    WaypointType.MEETUP -> tr(lang, "Meeting place", "Σημείο συνάντησης")
    WaypointType.CAMP -> tr(lang, "Camp", "Καταυλισμός")
}

/** The sheet under the map: people, pins, and sharing your own location. */
@Composable
fun MapBottomSheet(
    state: MeshUiState,
    onSelectPeer: (MeshNode) -> Unit,
    onSelectPin: (TacticalWaypoint) -> Unit,
    onDropPin: () -> Unit,
    onShareLocationNow: () -> Unit,
    onSelectLocationShareMode: (LocationShareMode) -> Unit,
    onRequestGps: () -> Unit,
    modifier: Modifier = Modifier,
    listMaxHeight: Dp = 168.dp,
    collapsible: Boolean = false,
    openMaxHeight: Dp = Dp.Unspecified
) = ChatTypography {
    val look = chatLook()
    val lang = state.appLanguage
    var showPins by rememberSaveable { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    var open by rememberSaveable { mutableStateOf(false) }
    val closed = collapsible && !open
    var choosingMode by remember { mutableStateOf(false) }
    val people = state.nodes.filter { !it.isSelf }
    val mode = state.locationShareMode

    Column(
        modifier = modifier
            .fillMaxWidth()
            .glassBar(look, look.sheetShape)
            .padding(bottom = LocalBarInset.current)
            .then(if (collapsible) Modifier.heightIn(max = openMaxHeight).verticalScroll(rememberScrollState()) else Modifier)
            .testTag("map_3state_bottom_sheet")
    ) {
        if (collapsible) {
            // Words instead of a bare handle: it is the only way to the people and the pins.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button) { open = !open }
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 16.dp)
                    .testTag("map_sheet_toggle_handle"),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    if (open) tr(lang, "Hide the list", "Απόκρυψη λίστας")
                    else tr(lang, "Show people, pins and sharing", "Άτομα, σημεία και κοινοποίηση"),
                    color = look.accent, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, textAlign = TextAlign.Center
                )
            }
        } else {
            // The handle makes the list taller and shorter.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClickLabel = tr(lang, "Resize the list", "Αλλαγή ύψους της λίστας")) { expanded = !expanded }
                    .padding(vertical = 10.dp)
                    .testTag("map_sheet_toggle_handle"),
                contentAlignment = Alignment.Center
            ) {
                Box(Modifier.width(38.dp).height(4.dp).clip(look.shape).background(look.muted.copy(alpha = 0.45f)))
            }
        }

        if (!closed) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .raised(look, tint = look.field)
                    .padding(4.dp)
            ) {
                listOf(false, true).forEach { pins ->
                    val selected = showPins == pins
                    Text(
                        text = if (pins) tr(lang, "Pins", "Σημεία") else tr(lang, "People", "Άτομα"),
                        color = if (selected) look.onFill else look.muted,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .weight(1f)
                            .then(if (selected) Modifier.glossy(look) else Modifier.clip(look.shape))
                            .selectable(selected = selected, role = Role.Tab) { showPins = pins }
                            .padding(vertical = 10.dp)
                            .testTag(if (pins) "map_tab_pins" else "map_tab_people")
                    )
                }
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = if (expanded) listMaxHeight * 2 else listMaxHeight)
                    .testTag("map_sheet_list")
            ) {
                if (!showPins) {
                    if (people.isEmpty()) {
                        item {
                            EmptyLine(look, tr(lang, "No one else on the map yet.", "Δεν υπάρχει κανείς άλλος στον χάρτη ακόμη."))
                        }
                    }
                    items(people, key = { it.id }) { node ->
                        val convo = state.conversations.find { it.peerNodeId == node.id }
                        val now = System.currentTimeMillis()
                        SheetRow(
                            look = look,
                            title = node.callsign,
                            line = personLine(lang, state.userLatitude, state.userLongitude, node, now),
                            onClick = { onSelectPeer(node) },
                            tag = "map_person_${node.id}"
                        ) {
                            ChatAvatar(
                                convo, convo?.threadId ?: "dm_${node.id}", node.callsign, 40.dp, lang,
                                showOnline = PeerProximity.isNearby(node.transports, node.lastSeenMs, now)
                            )
                        }
                    }
                } else {
                    if (state.waypoints.isEmpty()) {
                        item {
                            EmptyLine(look, tr(lang, "No pins yet. Long-press the map to drop one.", "Δεν υπάρχουν σημεία ακόμη. Πατήστε παρατεταμένα τον χάρτη για να βάλετε ένα."))
                        }
                    }
                    items(state.waypoints) { pin ->
                        SheetRow(
                            look = look,
                            title = pin.title,
                            line = listOfNotNull(
                                pinTypeName(lang, pin.type),
                                placeLabel(lang, state.userLatitude, state.userLongitude, pin.latitude, pin.longitude),
                                tr(lang, "by ${pin.creatorCallsign}", "από ${pin.creatorCallsign}")
                            ).joinToString(" · "),
                            onClick = { onSelectPin(pin) },
                            tag = "map_pin_${pin.id}"
                        ) {
                            Icon(Icons.Default.LocationOn, contentDescription = null, tint = look.accent, modifier = Modifier.size(28.dp))
                        }
                    }
                    item {
                        SheetRow(
                            look = look,
                            title = tr(lang, "Drop a pin", "Νέο σημείο"),
                            line = tr(lang, "At the middle of the map", "Στο κέντρο του χάρτη"),
                            onClick = onDropPin,
                            tag = "map_sheet_drop_pin"
                        ) {
                            Icon(Icons.Default.AddLocationAlt, contentDescription = null, tint = look.accent, modifier = Modifier.size(28.dp))
                        }
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button) { choosingMode = true }
                .heightIn(min = 48.dp)
                .padding(horizontal = 20.dp)
                .testTag("map_location_share_selector"),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                if (mode == LocationShareMode.OFF) Icons.Default.LocationOff else Icons.Default.LocationOn,
                contentDescription = null, tint = look.muted, modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = tr(lang, "Location sharing: ", "Κοινοποίηση θέσης: ") + shareModeName(lang, mode),
                color = look.ink, fontSize = 14.sp, modifier = Modifier.weight(1f)
            )
            Text(tr(lang, "Change", "Αλλαγή"), color = look.accent, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
        }

        if (!closed) {
            val located = hasPosition(state.userLatitude, state.userLongitude)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 10.dp)
                    .heightIn(min = 48.dp)
                    .glossy(look)
                    .clickable(role = Role.Button) {
                        when {
                            mode == LocationShareMode.OFF -> choosingMode = true
                            !located -> onRequestGps()
                            else -> onShareLocationNow()
                        }
                    }
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .testTag("map_share_location_button"),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.LocationOn, contentDescription = null, tint = look.onFill, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = when {
                        mode == LocationShareMode.OFF -> tr(lang, "Share my location", "Κοινοποίηση της θέσης μου")
                        !located -> tr(lang, "Waiting for GPS", "Αναμονή για GPS")
                        else -> tr(lang, "Share my location now", "Αποστολή της θέσης μου τώρα")
                    },
                    color = look.onFill, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, textAlign = TextAlign.Center
                )
            }
        }
    }

    if (choosingMode) {
        AlertDialog(
            onDismissRequest = { choosingMode = false },
            title = { Text(tr(lang, "Location sharing", "Κοινοποίηση θέσης")) },
            text = {
                Column {
                    LocationShareMode.entries.forEach { option ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .selectable(selected = option == mode, role = Role.RadioButton) {
                                    choosingMode = false
                                    onSelectLocationShareMode(option)
                                }
                                .padding(vertical = 8.dp)
                                .testTag("map_loc_mode_${option.name.lowercase()}"),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = option == mode, onClick = null, colors = RadioButtonDefaults.colors(selectedColor = look.accent))
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(shareModeName(lang, option), fontWeight = FontWeight.SemiBold)
                                Text(
                                    when (option) {
                                        LocationShareMode.OFF -> tr(lang, "Your position is not sent on its own. An SOS you start can still include it.", "Η θέση σας δεν στέλνεται από μόνη της. Ένα SOS που ξεκινάτε μπορεί και πάλι να την περιλαμβάνει.")
                                        LocationShareMode.COARSE -> tr(lang, "Rounded to about 1 km", "Στρογγυλεμένη σε περίπου 1 km")
                                        LocationShareMode.EXACT -> tr(lang, "Your exact position", "Η ακριβής θέση σας")
                                    },
                                    fontSize = 13.sp
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { choosingMode = false }) { Text(tr(lang, "Close", "Κλείσιμο")) }
            }
        )
    }
}

@Composable
private fun EmptyLine(look: ChatLook, text: String) {
    Text(text, color = look.muted, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp))
}

@Composable
private fun SheetRow(look: ChatLook, title: String, line: String, onClick: () -> Unit, tag: String, leading: @Composable () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(tag)
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .raised(look)
            .clickable(onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { leading() }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = look.ink, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(line, color = look.muted, fontFamily = look.metaFont, fontSize = 13.sp)
        }
    }
}

private fun previewState(lang: String) = MeshUiState(
    appLanguage = lang, userLatitude = 37.983812, userLongitude = 23.727538, isGpsLocked = true,
    locationShareMode = LocationShareMode.EXACT,
    nodes = listOf(MeshNode(id = "0xA1B2", callsign = "Maria", latitude = 37.987001, longitude = 23.727539, transports = setOf("BLE 1M")))
)

@Preview(name = "Map sheet, English")
@Composable
private fun PreviewMapBottomSheet() {
    PulseMeshTheme { MapBottomSheet(previewState("en"), {}, {}, {}, {}, {}, {}) }
}

@Preview(name = "Map sheet, Greek")
@Composable
private fun PreviewMapBottomSheetGreek() {
    PulseMeshTheme { MapBottomSheet(previewState("el"), {}, {}, {}, {}, {}, {}) }
}
