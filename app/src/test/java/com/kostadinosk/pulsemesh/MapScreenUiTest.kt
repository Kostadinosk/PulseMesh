// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.kostadinosk.pulsemesh.map.MapLayerStyle
import com.kostadinosk.pulsemesh.model.LocationShareMode
import com.kostadinosk.pulsemesh.model.MeshNode
import com.kostadinosk.pulsemesh.model.TacticalWaypoint
import com.kostadinosk.pulsemesh.model.WaypointType
import com.kostadinosk.pulsemesh.ui.screens.map.MapActions
import com.kostadinosk.pulsemesh.ui.screens.map.MapScreen
import com.kostadinosk.pulsemesh.ui.screens.map.personLine
import com.kostadinosk.pulsemesh.ui.screens.map.placeLabel
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h915dp")
class MapScreenUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val maria = MeshNode(
        id = "0xA1B2", callsign = "Maria", latitude = 37.987001, longitude = 23.727538, transports = setOf("BLE 1M")
    )
    private val located = MeshUiState(
        userLatitude = 37.983812, userLongitude = 23.727538, isGpsLocked = true, nodes = listOf(maria),
        locationShareMode = LocationShareMode.EXACT
    )

    private val calls = mutableListOf<String>()
    private val actions = MapActions(
        onSelectPeer = { calls += "peer ${it?.callsign}" },
        onSelectLayerStyle = { if (it != MapLayerStyle.STANDARD) calls += "layer $it" },
        onRequestGps = { calls += "gps" },
        onShareLocationNow = { calls += "share" },
        onSelectLocationShareMode = { calls += "mode $it" },
        onImportMapPack = { calls += "pack" },
        onImportGpxKml = { calls += "import" },
        onExportGpx = { calls += "export" },
        onOpenConnectHub = { calls += "hub" },
        onOpenConnectionDetails = { calls += "details" },
        onMessage = { calls += "message ${it.callsign}" }
    )

    private fun show(state: MeshUiState) = compose.setContent {
        PulseMeshTheme { MapScreen(state, MapLayerStyle.STANDARD, actions) }
    }

    private fun tap(tag: String) = compose.onNodeWithTag(tag).performClick()
    private fun menu(tag: String) {
        tap("map_more_button")
        compose.onNodeWithTag(tag).performScrollTo().performClick()
    }

    /**
     * Taps something that opens the pin dialog and checks that a dialog came up. Under Robolectric a text field
     * in a dialog never lets Compose go idle, so nothing in the dialog can be looked up: this must end a test.
     */
    private fun tapAndExpectDialog(tag: String) {
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag(tag).performClick()
        repeat(20) { compose.mainClock.advanceTimeByFrame() }
        assertTrue(ShadowDialog.getShownDialogs().any { it.isShowing })
    }

    @Test
    fun `who is in reach and SOS float over the map`() {
        show(located)
        compose.onNodeWithText("1 in reach").assertIsDisplayed()
        compose.onNodeWithTag("top_bar_sos_btn").assertIsDisplayed()
        tap("map_reach_pill")
        assertEquals(listOf("details"), calls)
    }

    @Test
    fun `with nobody in reach the pill says so`() {
        show(located.copy(nodes = emptyList(), appLanguage = "el"))
        compose.onNodeWithText("Κανείς σε εμβέλεια ακόμα").assertIsDisplayed()
    }

    @Test
    fun `the chat button of a person opens a message to them`() {
        show(located)
        tap("map_message_0xA1B2")
        assertEquals(listOf("message Maria"), calls)
    }

    @Test
    fun `round buttons, sheet and share button are on screen`() {
        show(located)
        listOf("map_center_gps_button", "map_quick_layer_pill", "map_more_button", "map_3state_bottom_sheet",
            "map_location_share_selector", "map_share_location_button").forEach {
            compose.onNodeWithTag(it).assertIsDisplayed()
        }
        compose.onNodeWithText("354 m north, heard just now").assertExists()
        compose.onNodeWithText("Location sharing: Exact").assertExists()
        tap("map_person_0xA1B2")
        tap("map_share_location_button")
        assertEquals(listOf("peer Maria", "share"), calls)
    }

    @Test
    fun `with sharing off the row asks for a choice and nothing can be sent`() {
        show(located.copy(locationShareMode = LocationShareMode.OFF))
        compose.onNodeWithText("Location sharing: Off").assertExists()
        compose.onNodeWithTag("map_share_location_button").assertDoesNotExist()
        tap("map_location_share_selector")
        assertEquals(emptyList<String>(), calls)
        compose.onNodeWithTag("map_loc_mode_off").assertIsSelected()
        tap("map_loc_mode_coarse")
        assertEquals(listOf("mode COARSE"), calls)
    }

    @Test
    fun `without a position the button asks for GPS`() {
        show(MeshUiState(locationShareMode = LocationShareMode.EXACT))
        compose.onNodeWithText("Waiting for GPS").assertExists()
        tap("map_share_location_button")
        tap("map_center_gps_button")
        assertEquals(listOf("gps", "gps"), calls)
    }

    @Test
    fun `pins are listed under the people, and the plus button drops one`() {
        show(located.copy(waypoints = listOf(TacticalWaypoint("w1", "North gate", WaypointType.RALLY, 37.99, 23.73, "Nikos", 0L, ""))))
        compose.onNodeWithTag("map_sheet_list").performScrollToNode(hasTestTag("map_pin_w1"))
        compose.onNodeWithText("North gate").assertExists()
        tapAndExpectDialog("map_drop_waypoint_button")
    }

    @Test
    fun `tools moved into the menu still work`() {
        show(located)
        listOf("map_import_pack_btn", "map_import_gpx_btn", "map_gpx_export_btn", "map_ping_button",
            "map_connect_share_button", "map_connection_details_button").forEach { menu(it) }
        assertEquals(listOf("pack", "import", "export", "share", "hub", "details"), calls)

        menu("map_ruler_toggle")
        compose.onNodeWithTag("map_ruler_chip").assertIsDisplayed()
        tap("map_ruler_chip")
        compose.onNodeWithTag("map_ruler_chip").assertDoesNotExist()
    }

    @Test
    fun `the external map form opens from the menu`() {
        show(located)
        tap("map_more_button")
        tapAndExpectDialog("map_external_button")
    }

    @Test
    fun `zoom, coordinates and layers are reachable`() {
        show(located)
        tap("map_more_button")
        compose.onNodeWithTag("map_top_coord_pill").assertExists()
        compose.onNodeWithTag("map_zoom_in_button").performClick()
        compose.onNodeWithTag("map_zoom_out_button").performClick()
    }

    @Test
    fun `a map style is picked from the layers button`() {
        show(located)
        tap("map_quick_layer_pill")
        tap("map_sheet_layer_topo")
        assertEquals("layer TOPO", calls.last())
    }

    @Test
    fun `distances come only from real positions`() {
        assertNull(placeLabel("en", null, null, 37.98, 23.72))
        assertNull(placeLabel("en", 37.98, 23.72, 0.0, 0.0))
        assertEquals("about 1.1 km north", placeLabel("en", 37.98, 23.72, 37.99, 23.72))
        val now = System.currentTimeMillis()
        assertEquals("No location, heard just now", personLine("en", 37.98, 23.72, maria.copy(latitude = 0.0, longitude = 0.0, lastSeenMs = now), now))
        assertEquals(
            "No location, heard 5 minutes ago",
            personLine("en", 37.98, 23.72, maria.copy(latitude = 0.0, longitude = 0.0, lastSeenMs = now - 300_000), now)
        )
        assertEquals("No location, heard just now", personLine("en", 37.98, 23.72, maria.copy(latitude = 0.0, longitude = 0.0, transports = setOf("RELAY"), lastSeenMs = now), now))
    }
}
