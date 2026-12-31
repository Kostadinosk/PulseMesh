// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.kostadinosk.pulsemesh.map.MapAvailability
import com.kostadinosk.pulsemesh.map.MapGap
import com.kostadinosk.pulsemesh.map.MapLayerStyle
import com.kostadinosk.pulsemesh.map.TileSourceRegistry
import com.kostadinosk.pulsemesh.service.CallSignalingState
import com.kostadinosk.pulsemesh.service.DuplexCallState
import com.kostadinosk.pulsemesh.ui.screens.map.MapActions
import com.kostadinosk.pulsemesh.ui.screens.map.MapScreen
import com.kostadinosk.pulsemesh.ui.screens.voice.PulseVoiceHubScreen
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState
import com.kostadinosk.pulsemesh.voice.AudioRoute
import com.kostadinosk.pulsemesh.voice.BluetoothAudioDeviceInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The map never is an unexplained empty background, and the sound button lists only what can play now. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h915dp")
class MapGapAndSoundOutputTest {
    @get:Rule val compose = createComposeRule()

    private fun gap(style: MapLayerStyle, online: Boolean = true, own: Boolean = false, failed: Boolean = false, full: Boolean = true, server: Boolean = false) =
        MapAvailability.gap(style, online, own, failed, full, server)

    @Test fun liteStartsWithTheMapItCanDraw() {
        fun first(own: Boolean, full: Boolean, server: Boolean) = MapAvailability.firstStyle(own, full, server)
        assertEquals(MapLayerStyle.SATELLITE, first(own = false, full = false, server = false))
        assertEquals(MapLayerStyle.STANDARD, first(own = true, full = false, server = false))
        assertEquals(MapLayerStyle.STANDARD, first(own = false, full = false, server = true))
        assertEquals(MapLayerStyle.STANDARD, first(own = false, full = true, server = false))
    }

    @Test fun anEmptyMapHasAReason() {
        assertEquals(MapGap.NO_STREET_MAP_IN_LITE, gap(MapLayerStyle.STANDARD, full = false))
        assertNull(gap(MapLayerStyle.SATELLITE, full = false))
        assertNull(gap(MapLayerStyle.STANDARD, full = false, server = true))
        assertNull(gap(MapLayerStyle.STANDARD))
        assertEquals(MapGap.OFFLINE, gap(MapLayerStyle.STANDARD, online = false))
        assertEquals(MapGap.DID_NOT_LOAD, gap(MapLayerStyle.TOPO, failed = true))
        assertNull(gap(MapLayerStyle.STANDARD, online = false, own = true))
        assertNull(gap(MapLayerStyle.RADAR, online = false))
    }

    @Test fun satelliteKeepsItsPicturesWhenZoomedIn() {
        for (zoom in listOf(3f, 13.9f, 14f, 15f, 19f)) {
            val z = MapAvailability.tileZoom(MapLayerStyle.SATELLITE, zoom, hasOwnMap = false, hasOwnServer = false)
            assertNotNull("zoom $zoom", TileSourceRegistry.builtInRasterTileUrl(MapLayerStyle.SATELLITE, z, 0, 0))
        }
        assertEquals(17, MapAvailability.tileZoom(MapLayerStyle.STANDARD, 17.5f, hasOwnMap = false, hasOwnServer = false))
        assertEquals(17, MapAvailability.tileZoom(MapLayerStyle.SATELLITE, 17.5f, hasOwnMap = true, hasOwnServer = false))
    }

    @Test fun theMapScreenSaysThatItIsOffline() {
        compose.setContent { PulseMeshTheme { MapScreen(MeshUiState(isInternetEnabled = false), MapLayerStyle.SATELLITE, MapActions()) } }
        compose.onNodeWithTag("map_gap_note").assertIsDisplayed()
    }

    private val headset = BluetoothAudioDeviceInfo(deviceId = 7, name = "Buds")
    private val chosen = mutableListOf<String>()

    private fun showCall(state: MeshUiState) = compose.setContent {
        PulseMeshTheme {
            PulseVoiceHubScreen(
                state = state,
                duplexCallState = DuplexCallState(signalingState = CallSignalingState.IN_CALL_ACTIVE, isInCall = true, peerNodeId = "0xA1", peerCallsign = "Maria"),
                onStartCall = {}, onStartGroupCall = {}, onEndCall = {}, onToggleMute = {}, onToggleSpeaker = {}, onStartPtt = {}, onStopPtt = {},
                onAcceptCall = {}, onDeclineCall = {}, onReplayLastRx = {}, onSelectAudioRoute = { chosen += it.name }, onJoinPttChannel = {},
                onToggleCourtesyBeep = {}, onToggleConferenceMute = {}, onKickConferencePeer = {},
                onSelectBluetoothDevice = { route, id -> chosen += "$route $id" }
            )
        }
    }

    private fun tap(tag: String) {
        compose.onNodeWithTag(tag).performClick()
        compose.waitForIdle()
    }

    @Test fun oneTapSwitchesWhenOnlyPairedDevicesAreAround() {
        showCall(MeshUiState(activeAudioRoute = AudioRoute.EARPIECE, bluetoothAudioDevices = listOf(headset.copy(deviceId = -1, isConnected = false))))
        tap("phone_call_speaker_btn")
        assertEquals(listOf("SPEAKER"), chosen)
        compose.onNodeWithTag("call_audio_route_dropdown").assertDoesNotExist()
    }

    @Test fun theListHasOnlyConnectedDevicesAndEachOnce() {
        showCall(
            MeshUiState(
                availableAudioRoutes = listOf(AudioRoute.SPEAKER, AudioRoute.EARPIECE, AudioRoute.BLUETOOTH_SCO),
                bluetoothAudioDevices = listOf(headset, headset.copy(deviceId = 8), BluetoothAudioDeviceInfo(-1, "Old car", isConnected = false))
            )
        )
        tap("phone_call_speaker_btn")
        assertEquals(1, compose.onAllNodesWithText("Buds").fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodesWithText("Old car").fetchSemanticsNodes().size)
        compose.onNodeWithText("Earpiece").assertExists()
        tap("dropdown_route_7")
        assertEquals(listOf("BLUETOOTH_SCO 7"), chosen)
    }
}
