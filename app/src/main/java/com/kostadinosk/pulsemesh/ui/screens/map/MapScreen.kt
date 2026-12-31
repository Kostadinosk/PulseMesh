// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens.map

import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import com.kostadinosk.pulsemesh.ui.components.LetterAvatar
import com.kostadinosk.pulsemesh.ui.components.PanelMargin
import com.kostadinosk.pulsemesh.ui.components.peopleInReach
import com.kostadinosk.pulsemesh.ui.components.reachText
import com.kostadinosk.pulsemesh.ui.components.rememberReachClock
import com.kostadinosk.pulsemesh.ui.theme.glassBar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.LocationSearching
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.R
import com.kostadinosk.pulsemesh.map.MapAvailability
import com.kostadinosk.pulsemesh.map.MapGap
import com.kostadinosk.pulsemesh.map.MapLayerStyle
import com.kostadinosk.pulsemesh.model.LocationShareMode
import com.kostadinosk.pulsemesh.model.MeshNode
import com.kostadinosk.pulsemesh.model.WaypointType
import com.kostadinosk.pulsemesh.ui.components.LocalBarInset
import com.kostadinosk.pulsemesh.ui.components.SosButton
import com.kostadinosk.pulsemesh.ui.components.TacticalMap
import com.kostadinosk.pulsemesh.ui.components.TacticalMapController
import com.kostadinosk.pulsemesh.ui.theme.ChatTypography
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.ui.theme.chatLook
import com.kostadinosk.pulsemesh.util.AppStrings
import com.kostadinosk.pulsemesh.util.AppStrings.tr
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState

/** What the Map tab asks the rest of the app to do. */
data class MapActions(
    val onSelectPeer: (MeshNode?) -> Unit = {},
    val onSelectLayerStyle: (MapLayerStyle) -> Unit = {},
    val onSetManualLocation: (Double, Double) -> Unit = { _, _ -> },
    val onRequestGps: () -> Unit = {},
    val onDropWaypoint: (String, WaypointType, Double, Double) -> Unit = { _, _, _, _ -> },
    val onDismissGeofenceAlert: () -> Unit = {},
    val onShareLocationNow: () -> Unit = {},
    val onSelectLocationShareMode: (LocationShareMode) -> Unit = {},
    val onImportMapPack: () -> Unit = {},
    val onImportGpxKml: () -> Unit = {},
    val onExportGpx: () -> Unit = {},
    val onOpenConnectHub: () -> Unit = {},
    val onOpenConnectionDetails: () -> Unit = {},
    val onOpenSos: () -> Unit = {},
    val onMessage: (MeshNode) -> Unit = {}
)

/** The map with who is in reach, SOS and its buttons over it, and the sheet with people, pins and location sharing. */
@Composable
fun MapScreen(
    state: MeshUiState,
    layerStyle: MapLayerStyle,
    actions: MapActions,
    modifier: Modifier = Modifier,
    bluetoothOff: Boolean = false
) = ChatTypography {
    val look = chatLook()
    val lang = state.appLanguage
    val context = LocalContext.current
    val controller = remember { TacticalMapController() }
    var headingUp by remember { mutableStateOf(false) }
    var rulerOn by remember { mutableStateOf(false) }
    var showLayers by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    var showExternalMap by remember { mutableStateOf(false) }
    fun layerName(style: MapLayerStyle) = AppStrings.resolve(
        context, lang,
        when (style) {
            MapLayerStyle.STANDARD -> R.string.map_layer_standard
            MapLayerStyle.TOPO -> R.string.map_layer_topo
            MapLayerStyle.SATELLITE -> R.string.map_layer_satellite
            MapLayerStyle.RADAR -> R.string.map_layer_radar
        }
    )

    var topHeight by remember { mutableStateOf(0.dp) }
    val density = LocalDensity.current

    BoxWithConstraints(modifier = modifier.fillMaxSize().testTag("map_screen")) {
        // The sheet never takes so much that the map is gone. When there is little height (a phone on its
        // side, or warnings above), it goes beside a wide map, and under a narrow one it starts closed.
        // What the floating tab bar covers does not count as height.
        val barInset = LocalBarInset.current
        val height = maxHeight - barInset
        val sheetBeside = maxWidth >= 600.dp && height < 480.dp
        // Large text makes the sheet taller, so it starts closed sooner.
        val sheetCollapsible = !sheetBeside && height < 440.dp * maxOf(1f, density.fontScale * 0.75f)
        val listMax = if (sheetCollapsible) 150.dp else minOf(132.dp, height * 0.2f)
        val openMax = height * 0.7f
        val sheet: @Composable (Modifier) -> Unit = { sheetModifier ->
            MapBottomSheet(
                state = state,
                onSelectPeer = { node ->
                    if (hasPosition(node.latitude, node.longitude)) controller.showPlace(node.latitude, node.longitude)
                    actions.onSelectPeer(node)
                },
                onSelectPin = { controller.showPlace(it.latitude, it.longitude) },
                onMessage = actions.onMessage,
                onShareLocationNow = actions.onShareLocationNow,
                onSelectLocationShareMode = actions.onSelectLocationShareMode,
                onRequestGps = actions.onRequestGps,
                modifier = sheetModifier,
                listMaxHeight = listMax,
                beside = sheetBeside,
                collapsible = sheetCollapsible,
                openMaxHeight = openMax
            )
        }
        // The map keeps its place in this tree in both layouts, so it is not rebuilt when the height changes.
        Row(Modifier.fillMaxSize()) {
        // Beside the sheet nothing keeps the map's buttons and its attribution clear of the bar, so it ends above it.
        Column(Modifier.weight(1f).fillMaxHeight().padding(bottom = if (sheetBeside) barInset else 0.dp)) {
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().testTag("map_area")) {
                // Four buttons on top of each other, under the top row, need this much; otherwise they go side by side.
                val buttonsInRow = maxHeight < topHeight + 208.dp
                TacticalMap(
                    userLat = state.userLatitude,
                    userLon = state.userLongitude,
                    isGpsLocked = state.isGpsLocked,
                    nodes = state.nodes,
                    selectedNode = state.selectedNode,
                    onSelectNode = actions.onSelectPeer,
                    onSetManualLocation = actions.onSetManualLocation,
                    onRequestGps = actions.onRequestGps,
                    isInternetEnabled = state.isInternetEnabled,
                    deviceHeadingDeg = state.deviceHeadingDeg,
                    barometricAltitudeMeters = state.barometricAltitudeMeters,
                    waypoints = state.waypoints,
                    onDropWaypoint = actions.onDropWaypoint,
                    locationShareMode = state.locationShareMode,
                    breadcrumbs = if (state.showMapTrail) state.breadcrumbs else emptyList(),
                    geofenceEnabled = state.geofenceEnabled,
                    geofenceLat = state.geofenceLat,
                    geofenceLng = state.geofenceLng,
                    geofenceRadiusMeters = state.geofenceRadiusMeters,
                    geofenceAlertMessage = state.geofenceAlertMessage,
                    onDismissGeofenceAlert = actions.onDismissGeofenceAlert,
                    hasBarometerSensor = state.hasBarometerSensor,
                    barometricPressureHpa = state.barometricPressureHpa,
                    weatherTrendLabel = state.weatherTrendLabel,
                    isStormAlertActive = state.isStormAlertActive,
                    appLanguage = lang,
                    externalLayerStyle = layerStyle,
                    onLayerStyleChanged = actions.onSelectLayerStyle,
                    compactHudMode = true,
                    externalCompassRotateEnabled = headingUp,
                    externalRulerMode = rulerOn,
                    onRulerModeChanged = { rulerOn = it },
                    controller = controller,
                    overlayTop = topHeight + 8.dp,
                    modifier = Modifier.fillMaxSize()
                )

                val buttons: @Composable () -> Unit = {
                    MapButton(
                        icon = if (state.isGpsLocked) Icons.Default.MyLocation else Icons.Default.LocationSearching,
                        label = tr(lang, "Center on me", "Κεντράρισμα σε εμένα"),
                        tag = "map_center_gps_button"
                    ) { controller.centerOnMe() }
                    Box {
                        MapButton(Icons.Default.Layers, tr(lang, "Map Style", "Στυλ χάρτη"), "map_quick_layer_pill") { showLayers = true }
                        DropdownMenu(expanded = showLayers, onDismissRequest = { showLayers = false }) {
                            MapLayerStyle.entries.forEach { style ->
                                MenuRow(layerName(style), "map_sheet_layer_${style.name.lowercase()}", checked = style == layerStyle) {
                                    showLayers = false
                                    actions.onSelectLayerStyle(style)
                                }
                            }
                        }
                    }
                    MapButton(Icons.Default.Add, tr(lang, "Drop a pin", "Νέο σημείο"), "map_drop_waypoint_button") { controller.dropPinAtCenter() }
                    Box {
                        MapButton(Icons.Default.MoreVert, tr(lang, "More map tools", "Περισσότερα εργαλεία χάρτη"), "map_more_button") { showMenu = true }
                        DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                            fun run(action: () -> Unit): () -> Unit = { showMenu = false; action() }
                            Text(
                                text = if (hasPosition(state.userLatitude, state.userLongitude)) {
                                    "%.4f, %.4f".format(state.userLatitude, state.userLongitude)
                                } else {
                                    tr(lang, "Acquiring GPS...", "Αναζήτηση GPS...")
                                },
                                fontSize = 13.sp,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp).testTag("map_top_coord_pill")
                            )
                            // Zooming keeps the menu open, so it can be pressed again.
                            MenuRow(tr(lang, "Zoom In", "Μεγέθυνση"), "map_zoom_in_button") { controller.zoomIn() }
                            MenuRow(tr(lang, "Zoom Out", "Σμίκρυνση"), "map_zoom_out_button") { controller.zoomOut() }
                            MenuRow(tr(lang, "Measure distance", "Μέτρηση απόστασης"), "map_ruler_toggle", checked = rulerOn, onClick = run { rulerOn = !rulerOn })
                            MenuRow(tr(lang, "Turn map with my heading", "Περιστροφή χάρτη με την πορεία μου"), "map_compass_rotate_toggle", checked = headingUp, onClick = run { headingUp = !headingUp })
                            MenuRow(tr(lang, "Ping nearby phones", "Σήμα στα κοντινά τηλέφωνα"), "map_ping_button", onClick = run(actions.onShareLocationNow))
                            HorizontalDivider()
                            MenuRow(tr(lang, "Download an offline area", "Λήψη περιοχής εκτός σύνδεσης"), "map_download_region_button", onClick = run { controller.openOfflineDownload() })
                            MenuRow(tr(lang, "Import map pack", "Εισαγωγή πακέτου χάρτη"), "map_import_pack_btn", onClick = run(actions.onImportMapPack))
                            MenuRow(tr(lang, "External map (web address)", "Εξωτερικός χάρτης (διεύθυνση web)"), "map_external_button", onClick = run { showExternalMap = true })
                            MenuRow(tr(lang, "Import GPX", "Εισαγωγή GPX"), "map_import_gpx_btn", onClick = run(actions.onImportGpxKml))
                            MenuRow(tr(lang, "Export GPX", "Εξαγωγή GPX"), "map_gpx_export_btn", onClick = run(actions.onExportGpx))
                            HorizontalDivider()
                            MenuRow(tr(lang, "Connect & Share", "Σύνδεση & Κοινοποίηση"), "map_connect_share_button", onClick = run(actions.onOpenConnectHub))
                            MenuRow(tr(lang, "Connection details", "Στοιχεία σύνδεσης"), "map_connection_details_button", onClick = run(actions.onOpenConnectionDetails))
                        }
                    }
                }
                Column(Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .onSizeChanged { topHeight = with(density) { it.height.toDp() } }
                            .padding(start = PanelMargin, end = PanelMargin, top = 6.dp)
                            .testTag("map_top_bar"),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(Modifier.weight(1f)) {
                            ReachPill(state, bluetoothOff, actions.onOpenConnectionDetails)
                        }
                        Spacer(Modifier.width(8.dp))
                        SosButton(state, actions.onOpenSos)
                    }
                    // One pill holds the map's buttons, with a line between them.
                    val pill = Modifier
                        .align(Alignment.End)
                        .padding(end = PanelMargin, top = 10.dp)
                        .glassBar(look, look.barShape)
                    if (buttonsInRow) {
                        Row(pill) { buttons() }
                    } else {
                        Column(pill.width(48.dp)) { buttons() }
                    }
                }

                val hasOwnMap = remember(layerStyle, state.isInternetEnabled) { MapAvailability.hasOwnMap(context) }
                val gap = MapAvailability.gap(layerStyle, state.isInternetEnabled, hasOwnMap, controller.didStreetMapFail)
                if (gap != null && !rulerOn) {
                    MapGapNote(
                        gap, lang,
                        onShowSatellite = { actions.onSelectLayerStyle(MapLayerStyle.SATELLITE) }.takeIf { layerStyle != MapLayerStyle.SATELLITE && gap != MapGap.OFFLINE },
                        modifier = Modifier.align(Alignment.BottomCenter).padding(start = 12.dp, end = 12.dp, bottom = 32.dp)
                    )
                }
                if (rulerOn) {
                    Text(
                        text = tr(lang, "Ruler on: long-press the map. Tap here to stop.", "Χάρακας: πατήστε παρατεταμένα τον χάρτη. Πατήστε εδώ για τέλος."),
                        color = look.ink,
                        fontSize = 13.sp,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(start = 12.dp, end = 12.dp, bottom = 32.dp)
                            .clip(look.shape)
                            .background(look.opaque().nav)
                            .clickable { rulerOn = false }
                            .padding(horizontal = 14.dp, vertical = 14.dp)
                            .testTag("map_ruler_chip")
                    )
                }
            }
            if (!sheetBeside) sheet(Modifier)
        }
        if (sheetBeside) sheet(Modifier.width(300.dp).fillMaxHeight().verticalScroll(rememberScrollState()))
        }
    }

    if (showExternalMap) {
        AlertDialog(
            onDismissRequest = { showExternalMap = false },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) { ExternalMapSourceCard(lang = lang) }
            },
            confirmButton = {
                TextButton(onClick = { showExternalMap = false }) { Text(tr(lang, "Close", "Κλείσιμο")) }
            }
        )
    }
}

/** Says why the map is empty and what helps. */
@Composable
private fun MapGapNote(gap: MapGap, lang: String, onShowSatellite: (() -> Unit)?, modifier: Modifier) {
    val look = chatLook()
    Column(
        modifier.clip(look.shape).background(look.opaque().nav).padding(horizontal = 16.dp, vertical = 12.dp).testTag("map_gap_note"),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = when (gap) {
                MapGap.OFFLINE -> tr(
                    lang, "No internet, so only places you have already looked at show here. People and pins still work.",
                    "Χωρίς internet εμφανίζονται μόνο μέρη που έχετε ήδη δει. Τα άτομα και τα σημεία λειτουργούν."
                )
                MapGap.NO_STREET_MAP_IN_LITE -> tr(
                    lang, "The Lite app has no street map. Satellite works here.",
                    "Η έκδοση Lite δεν έχει χάρτη δρόμων. Ο δορυφορικός λειτουργεί εδώ."
                )
                MapGap.DID_NOT_LOAD -> tr(
                    lang, "The street map did not load. Check your internet, or use satellite.",
                    "Ο χάρτης δρόμων δεν φορτώθηκε. Ελέγξτε το internet ή δείτε τον δορυφορικό."
                )
            },
            color = look.ink, fontSize = 14.sp
        )
        if (onShowSatellite != null) {
            TextButton(onClick = onShowSatellite, modifier = Modifier.testTag("map_gap_satellite")) {
                Text(tr(lang, "Show satellite", "Δορυφορικός χάρτης"), color = look.accent)
            }
        }
    }
}

/** Who is in reach, over the map. It opens the connection details. */
@Composable
private fun ReachPill(state: MeshUiState, bluetoothOff: Boolean, onOpen: () -> Unit) {
    val look = chatLook()
    val lang = state.appLanguage
    val clock = rememberReachClock()
    val people = remember(state.nodes, clock, bluetoothOff) {
        peopleInReach(state, maxOf(clock, System.currentTimeMillis()), bluetoothOff)
    }
    Row(
        modifier = Modifier
            .glassBar(look, look.barShape)
            .clickable(
                role = Role.Button, onClick = onOpen,
                onClickLabel = tr(lang, "open connection details", "άνοιγμα στοιχείων σύνδεσης")
            )
            .testTag("map_reach_pill")
            .heightIn(min = 48.dp)
            .padding(start = if (people.isEmpty()) 16.dp else 8.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (people.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy((-11).dp)) {
                people.take(3).forEach { person ->
                    Box(Modifier.clip(look.avatarShape).background(look.ring).padding(2.dp)) {
                        LetterAvatar(person.callsign, personColor(person.id), 30.dp)
                    }
                }
            }
            Spacer(Modifier.width(9.dp))
        }
        Text(
            text = if (people.isEmpty()) reachText(0, lang) else tr(lang, "${people.size} in reach", "${people.size} σε εμβέλεια"),
            color = look.ink, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold
        )
    }
}

/** One button of the pill. */
@Composable
private fun MapButton(icon: ImageVector, label: String, tag: String, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(48.dp).testTag(tag)) {
        Icon(icon, contentDescription = label, tint = chatLook().ink, modifier = Modifier.size(23.dp))
    }
}

@Composable
private fun MenuRow(text: String, tag: String, checked: Boolean = false, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(text) },
        onClick = onClick,
        trailingIcon = if (checked) {
            { Icon(Icons.Default.Check, contentDescription = null) }
        } else null,
        modifier = Modifier.testTag(tag)
    )
}

@Preview(name = "Map, English", heightDp = 700)
@Composable
private fun PreviewMapScreen() {
    PulseMeshTheme { MapScreen(MeshUiState(), MapLayerStyle.STANDARD, MapActions()) }
}

@Preview(name = "Map, Greek", heightDp = 700)
@Composable
private fun PreviewMapScreenGreek() {
    PulseMeshTheme { MapScreen(MeshUiState(appLanguage = "el"), MapLayerStyle.STANDARD, MapActions()) }
}

@Preview(name = "Map on its side, English", widthDp = 720, heightDp = 270)
@Composable
private fun PreviewMapScreenLandscape() {
    PulseMeshTheme { MapScreen(MeshUiState(), MapLayerStyle.STANDARD, MapActions()) }
}

@Preview(name = "Map on its side, Greek", widthDp = 720, heightDp = 270)
@Composable
private fun PreviewMapScreenLandscapeGreek() {
    PulseMeshTheme { MapScreen(MeshUiState(appLanguage = "el"), MapLayerStyle.STANDARD, MapActions()) }
}
