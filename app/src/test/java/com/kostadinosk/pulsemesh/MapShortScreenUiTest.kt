// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kostadinosk.pulsemesh.map.MapLayerStyle
import com.kostadinosk.pulsemesh.model.LocationShareMode
import com.kostadinosk.pulsemesh.model.MeshNode
import com.kostadinosk.pulsemesh.ui.screens.map.MapActions
import com.kostadinosk.pulsemesh.ui.screens.map.MapScreen
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The Map tab when there is little height: a phone on its side, or warnings above the map. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w800dp-h360dp-land")
class MapShortScreenUiTest {

    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<String>()
    private val state = MeshUiState(
        userLatitude = 37.983812, userLongitude = 23.727538, isGpsLocked = true,
        locationShareMode = LocationShareMode.EXACT,
        nodes = listOf(MeshNode(id = "0xA1B2", callsign = "Maria", latitude = 37.987001, longitude = 23.727538, transports = setOf("BLE 1M")))
    )

    /** [width] and [height] are what is left for the screen under the title and the warnings. */
    private fun show(width: Dp, height: Dp) = compose.setContent {
        PulseMeshTheme {
            Box(Modifier.size(width, height)) {
                MapScreen(
                    state, MapLayerStyle.STANDARD,
                    MapActions(onSelectPeer = { calls += "peer" }, onShareLocationNow = { calls += "share" })
                )
            }
        }
    }

    private val roundButtons = listOf("map_center_gps_button", "map_quick_layer_pill", "map_more_button")

    private fun mapIsUsable(minWidth: Dp, minHeight: Dp) {
        compose.onNodeWithTag("map_area").assertWidthIsAtLeast(minWidth).assertHeightIsAtLeast(minHeight)
        roundButtons.forEach { compose.onNodeWithTag(it).assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp) }
    }

    private fun sheetControlsWork() {
        compose.onNodeWithTag("map_tab_pins").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("map_person_0xA1B2").performScrollTo().performClick()
        compose.onNodeWithTag("map_location_share_selector").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("map_share_location_button").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(listOf("peer", "share"), calls)
    }

    @Test
    fun `on its side the map stays and the sheet is beside it`() {
        show(720.dp, 270.dp)
        mapIsUsable(360.dp, 270.dp)
        sheetControlsWork()
    }

    @Test
    fun `on its side with a warning banner every control is still reachable`() {
        show(720.dp, 150.dp)
        mapIsUsable(360.dp, 150.dp)
        sheetControlsWork()
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp")
    fun `a short narrow screen starts with the sheet closed, and it opens and closes`() {
        show(360.dp, 300.dp)
        mapIsUsable(360.dp, 180.dp)
        compose.onNodeWithTag("map_location_share_selector").assertIsDisplayed()
        compose.onNodeWithTag("map_share_location_button").assertDoesNotExist()
        compose.onNodeWithTag("map_sheet_toggle_handle").performClick()
        sheetControlsWork()
        compose.onNodeWithTag("map_sheet_toggle_handle").performScrollTo().performClick()
        compose.onNodeWithTag("map_share_location_button").assertDoesNotExist()
        mapIsUsable(360.dp, 180.dp)
    }
}
