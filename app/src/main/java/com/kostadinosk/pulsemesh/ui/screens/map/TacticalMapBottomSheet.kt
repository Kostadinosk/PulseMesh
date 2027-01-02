// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens.map

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.outlined.Place
import com.kostadinosk.pulsemesh.ui.components.Hairline
import com.kostadinosk.pulsemesh.ui.components.LetterAvatar
import com.kostadinosk.pulsemesh.ui.components.RoundButton
import com.kostadinosk.pulsemesh.ui.components.SectionLabel
import com.kostadinosk.pulsemesh.ui.theme.AvatarColors
import com.kostadinosk.pulsemesh.ui.components.LocalBarInset
import com.kostadinosk.pulsemesh.ui.theme.glassBar
import androidx.compose.foundation.background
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
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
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
import com.kostadinosk.pulsemesh.model.LocationShareMode
import com.kostadinosk.pulsemesh.model.MeshNode
import com.kostadinosk.pulsemesh.model.TacticalWaypoint
import com.kostadinosk.pulsemesh.model.WaypointType
import com.kostadinosk.pulsemesh.service.LiveMeshNetworkService
import com.kostadinosk.pulsemesh.service.TacticalSensorService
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

/** "350 m north" from the real positions, or null when either of them is not known. */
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
    return "$about$distance $direction"
}

/** Where someone is and how long ago they were heard, saying only what is known. */
internal fun personLine(lang: String, userLat: Double?, userLon: Double?, node: MeshNode, nowMs: Long): String {
    val place = placeLabel(lang, userLat, userLon, node.latitude, node.longitude)
        ?: if (hasPosition(node.latitude, node.longitude)) tr(lang, "Distance unknown", "Άγνωστη απόσταση")
        else tr(lang, "No location", "Χωρίς τοποθεσία")
    // The time is of the last signal, which need not have carried a position, so it says "heard".
    val minutes = maxOf(0L, (nowMs - node.lastSeenMs) / 60_000)
    val hours = minutes / 60
    val days = hours / 24
    val heard = when {
        minutes < 1 -> tr(lang, "heard just now", "σήμα μόλις τώρα")
        minutes == 1L -> tr(lang, "heard 1 minute ago", "σήμα πριν 1 λεπτό")
        minutes < 60 -> tr(lang, "heard $minutes minutes ago", "σήμα πριν $minutes λεπτά")
        hours == 1L -> tr(lang, "heard 1 hour ago", "σήμα πριν 1 ώρα")
        hours < 24 -> tr(lang, "heard $hours hours ago", "σήμα πριν $hours ώρες")
        days == 1L -> tr(lang, "heard 1 day ago", "σήμα πριν 1 ημέρα")
        else -> tr(lang, "heard $days days ago", "σήμα πριν $days ημέρες")
    }
    val through = if (node.hopCount > 1) tr(lang, "through other phones", "μέσω άλλων τηλεφώνων") else null
    return listOfNotNull(place, heard, through).joinToString(", ")
}

/** The colour of a person, the same in the list, on the map and in their chat. */
internal fun personColor(nodeId: String): Color = AvatarColors[Math.floorMod("dm_$nodeId".hashCode(), AvatarColors.size)]

internal fun shareModeName(lang: String, mode: LocationShareMode): String = when (mode) {
    LocationShareMode.OFF -> tr(lang, "Off", "Ανενεργή")
    LocationShareMode.COARSE -> tr(lang, "Approximate", "Κατά προσέγγιση")
    LocationShareMode.EXACT -> tr(lang, "Exact", "Ακριβής")
}

internal fun pinTypeName(lang: String, type: WaypointType): String = when (type) {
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
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MapBottomSheet(
    state: MeshUiState,
    onSelectPeer: (MeshNode) -> Unit,
    onSelectPin: (TacticalWaypoint) -> Unit,
    onShareLocationNow: () -> Unit,
    onSelectLocationShareMode: (LocationShareMode) -> Unit,
    onRequestGps: () -> Unit,
    modifier: Modifier = Modifier,
    onMessage: (MeshNode) -> Unit = {},
    listMaxHeight: Dp = 132.dp,
    beside: Boolean = false,
    collapsible: Boolean = false,
    openMaxHeight: Dp = Dp.Unspecified
) = ChatTypography {
    val look = chatLook()
    val lang = state.appLanguage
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
            .then(if (collapsible) Modifier.heightIn(max = openMaxHeight) else Modifier)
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
                    else tr(lang, "Show people and pins", "Άτομα και σημεία"),
                    color = look.accent, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, textAlign = TextAlign.Center
                )
            }
        } else if (!beside) {
            // The handle makes the list taller and shorter.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClickLabel = tr(lang, "Resize the list", "Αλλαγή ύψους της λίστας")) { expanded = !expanded }
                    .heightIn(min = 24.dp)
                    .testTag("map_sheet_toggle_handle"),
                contentAlignment = Alignment.Center
            ) {
                Box(Modifier.width(38.dp).height(4.5.dp).clip(look.shape).background(look.muted.copy(alpha = 0.4f)))
            }
        }

        if (!closed) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    // Only the list gives way when there is little height: the sharing row stays in sight.
                    .then(
                        when {
                            beside -> Modifier.weight(1f)
                            collapsible -> Modifier.weight(1f, fill = false)
                            else -> Modifier.heightIn(max = if (expanded) listMaxHeight * 2 else listMaxHeight)
                        }
                    )
                    .testTag("map_sheet_list")
            ) {
                if (people.isEmpty()) {
                    item { EmptyLine(look, tr(lang, "No one else on the map yet.", "Δεν υπάρχει κανείς άλλος στον χάρτη ακόμη.")) }
                }
                itemsIndexed(people, key = { _, node -> node.id }) { index, node ->
                    val now = System.currentTimeMillis()
                    val name = node.callsign
                    if (index > 0) Hairline(TEXT_START)
                    SheetRow(
                        look = look,
                        title = name,
                        line = personLine(lang, state.userLatitude, state.userLongitude, node, now),
                        onClick = { onSelectPeer(node) },
                        tag = "map_person_${node.id}",
                        leading = { LetterAvatar(name, personColor(node.id), 48.dp) },
                        trailing = {
                            RoundButton(
                                Icons.AutoMirrored.Outlined.Chat,
                                tr(lang, "Message $name", "Μήνυμα σε $name"),
                                { onMessage(node) },
                                Modifier.testTag("map_message_${node.id}"),
                                tint = look.accent
                            )
                        }
                    )
                }
                if (state.waypoints.isNotEmpty()) {
                    item { SectionLabel(tr(lang, "Pins", "Σημεία"), Modifier.testTag("map_pins_label")) }
                }
                itemsIndexed(state.waypoints) { index, pin ->
                    if (index > 0) Hairline(TEXT_START)
                    SheetRow(
                        look = look,
                        title = pin.title,
                        line = listOfNotNull(
                            pinTypeName(lang, pin.type),
                            placeLabel(lang, state.userLatitude, state.userLongitude, pin.latitude, pin.longitude),
                            tr(lang, "by ${pin.creatorCallsign}", "από ${pin.creatorCallsign}")
                        ).joinToString(", "),
                        onClick = { onSelectPin(pin) },
                        tag = "map_pin_${pin.id}",
                        leading = { Icon(Icons.Default.LocationOn, contentDescription = null, tint = look.accent, modifier = Modifier.size(28.dp)) }
                    )
                }
            }
        }

        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 6.dp)
                .clip(look.shape)
                .background(look.field)
                .clickable(role = Role.Button, onClickLabel = tr(lang, "change location sharing", "αλλαγή κοινοποίησης θέσης")) { choosingMode = true }
                .testTag("map_location_share_selector")
                .heightIn(min = 54.dp)
                .padding(start = 15.dp, end = 7.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.Center
        ) {
            Row(Modifier.heightIn(min = 48.dp).align(Alignment.CenterVertically), verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (mode == LocationShareMode.OFF) Icons.Default.LocationOff else Icons.Outlined.Place,
                    contentDescription = null, tint = look.ink, modifier = Modifier.size(22.dp)
                )
                Spacer(Modifier.width(11.dp))
                Text(
                    text = tr(lang, "Location sharing: ", "Κοινοποίηση θέσης: ") + shareModeName(lang, mode),
                    color = look.ink, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold
                )
            }
            FlowRow(Modifier.align(Alignment.CenterVertically)) {
                if (mode != LocationShareMode.OFF) {
                    val located = hasPosition(state.userLatitude, state.userLongitude)
                    ShareAction(
                        if (located) tr(lang, "Send now", "Αποστολή τώρα") else tr(lang, "Waiting for GPS", "Αναμονή για GPS"),
                        Modifier
                            .clickable(role = Role.Button) { if (located) onShareLocationNow() else onRequestGps() }
                            .testTag("map_share_location_button")
                    )
                }
                ShareAction(tr(lang, "Change", "Αλλαγή"))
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
private fun SheetRow(
    look: ChatLook,
    title: String,
    line: String,
    onClick: () -> Unit,
    tag: String,
    leading: @Composable () -> Unit,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(tag)
            .clickable(onClick = onClick)
            .heightIn(min = 66.dp)
            .padding(start = 15.dp, end = 13.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { leading() }
        Spacer(Modifier.width(13.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = look.ink, fontWeight = FontWeight.SemiBold, fontSize = 16.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(line, color = look.muted, fontFamily = look.metaFont, fontSize = 14.5.sp)
        }
        if (trailing != null) trailing()
    }
}

/** "Change" and "Send now" in the sharing row. */
@Composable
private fun ShareAction(text: String, modifier: Modifier = Modifier) {
    Box(modifier.heightIn(min = 48.dp).padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
        Text(text, color = chatLook().accent, fontWeight = FontWeight.Bold, fontSize = 14.5.sp)
    }
}

/** Where the text of a row begins, for the line between rows. */
private val TEXT_START = 76.dp

private fun previewState(lang: String) = MeshUiState(
    appLanguage = lang, userLatitude = 37.983812, userLongitude = 23.727538, isGpsLocked = true,
    locationShareMode = LocationShareMode.EXACT,
    nodes = listOf(MeshNode(id = "0xA1B2", callsign = "Maria", latitude = 37.987001, longitude = 23.727539, transports = setOf("BLE 1M")))
)

@Preview(name = "Map sheet, English")
@Composable
private fun PreviewMapBottomSheet() {
    PulseMeshTheme { MapBottomSheet(previewState("en"), {}, {}, {}, {}, {}) }
}

@Preview(name = "Map sheet, Greek")
@Composable
private fun PreviewMapBottomSheetGreek() {
    PulseMeshTheme { MapBottomSheet(previewState("el"), {}, {}, {}, {}, {}) }
}
