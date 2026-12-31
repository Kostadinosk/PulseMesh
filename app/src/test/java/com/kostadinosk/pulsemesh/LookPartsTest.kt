// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.kostadinosk.pulsemesh.model.ChatConversation
import com.kostadinosk.pulsemesh.model.MeshNode
import com.kostadinosk.pulsemesh.ui.components.ChatTab
import com.kostadinosk.pulsemesh.ui.components.ChatTabBar
import com.kostadinosk.pulsemesh.ui.components.Hairline
import com.kostadinosk.pulsemesh.ui.components.LocalBarInset
import com.kostadinosk.pulsemesh.ui.components.NoticePill
import com.kostadinosk.pulsemesh.ui.components.Panel
import com.kostadinosk.pulsemesh.ui.components.PulseMeshTopBar
import com.kostadinosk.pulsemesh.ui.components.ReachRow
import com.kostadinosk.pulsemesh.ui.components.RoundButton
import com.kostadinosk.pulsemesh.ui.components.ScreenHeader
import com.kostadinosk.pulsemesh.ui.components.SegmentedControl
import com.kostadinosk.pulsemesh.ui.components.TopBarMode
import com.kostadinosk.pulsemesh.ui.components.peopleInReach
import com.kostadinosk.pulsemesh.ui.components.tabBarInset
import com.kostadinosk.pulsemesh.ui.screens.MeshChatScreen
import com.kostadinosk.pulsemesh.ui.screens.chat.ChatListFilter
import com.kostadinosk.pulsemesh.ui.screens.chat.ChatListState
import com.kostadinosk.pulsemesh.ui.screens.chat.NewChatButton
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.ui.theme.chatBackground
import com.kostadinosk.pulsemesh.ui.theme.chatLook
import com.kostadinosk.pulsemesh.ui.theme.panelRow
import com.kostadinosk.pulsemesh.util.ThemeBrightness
import com.kostadinosk.pulsemesh.util.ThemePreset
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

/** The shared parts of the look: panels, the floating tab bar, the header and the reach row. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-xhdpi")
class LookPartsTest {

    @get:Rule
    val compose = createComposeRule()

    private val icon = Icons.Outlined.Search
    private val english = listOf(ChatTab(1, "Chats", icon), ChatTab(0, "Map", icon), ChatTab(2, "Calls", icon), ChatTab(3, "Settings", icon))
    private val greek = listOf(ChatTab(1, "Μηνύματα", icon), ChatTab(0, "Χάρτης", icon), ChatTab(2, "Κλήσεις", icon), ChatTab(3, "Ρυθμίσεις", icon))

    private fun near(name: String, vararg transports: String = arrayOf("BLE"), ageMs: Long = 0) =
        MeshNode(id = "0x$name", callsign = name, transports = transports.toSet(), lastSeenMs = System.currentTimeMillis() - ageMs)

    private fun state(vararg nodes: MeshNode) = MeshUiState(hasRequiredPermissions = true, nodes = nodes.toList(), activePeerCount = nodes.size)

    @Composable
    private fun FontScale(scale: Float, content: @Composable () -> Unit) {
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, scale), content = content)
    }

    private fun assertWhole(text: String) {
        val node = compose.onNodeWithText(text, useUnmergedTree = true).assertIsDisplayed()
        val results = mutableListOf<TextLayoutResult>()
        node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        val layout = results.first()
        assertEquals("'$text' is broken up", 1, layout.lineCount)
        val drawn = layout.getLineRight(0) - layout.getLineLeft(0)
        assertTrue("'$text' is cut off", drawn <= node.fetchSemanticsNode().size.width + 1)
    }

    private var view: android.view.View? = null

    /** What is on the screen now. */
    private fun pixels(): PixelMap {
        compose.waitForIdle()
        val root = view!!.rootView
        val bitmap = android.graphics.Bitmap.createBitmap(root.width, root.height, android.graphics.Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { root.draw(android.graphics.Canvas(bitmap)) }
        return bitmap.asImageBitmap().toPixelMap()
    }

    // Panels

    /** Rows of a list drawn as slices look like one panel: the same pixels as a panel made in one piece, but for the shade. */
    @Test fun slicesHaveNoSeams() {
        var preset by mutableStateOf(ThemePreset.PRACTICAL_TACTICAL)
        compose.setContent {
            view = LocalView.current
            PulseMeshTheme(themePreset = preset, themeBrightness = ThemeBrightness.LIGHT) {
                val look = chatLook()
                Column(Modifier.fillMaxSize().background(look.base.last())) {
                    LazyColumn(Modifier.fillMaxWidth().height(300.dp).testTag("sliced")) {
                        items(listOf(0, 1, 2, 3)) { i ->
                            Box(Modifier.padding(horizontal = 40.dp).panelRow(look, i == 0, i == 3).fillMaxWidth().height(50.dp))
                        }
                    }
                    Box(Modifier.fillMaxWidth().height(300.dp).testTag("whole")) {
                        Panel(Modifier.padding(horizontal = 40.dp)) { Box(Modifier.height(200.dp)) }
                    }
                }
            }
        }
        for (p in ThemePreset.entries) {
            preset = p
            val screen = pixels()
            val below = compose.onNodeWithTag("whole").fetchSemanticsNode().boundsInRoot.top.toInt()
            // Aero shades from top to bottom, which slices do in steps; everything else must match closely.
            val allowed = if (p == ThemePreset.FRUTIGER_AERO) 0.06f else 0.02f
            for (y in 0 until 460) for (x in listOf(60, 74, 79, 80, 81, 82, 90, 120, 360, 630, 638, 639, 640, 650)) {
                val a = screen[x, y]
                val b = screen[x, below + y]
                val off = maxOf(abs(a.red - b.red), abs(a.green - b.green), abs(a.blue - b.blue))
                assertTrue("$p at $x,$y: $a is not $b", off <= allowed)
            }
        }
    }

    // Tab bar

    @Test fun tabBarSelectsAndTellsWhichTabIsOpen() {
        var selected by mutableStateOf(1)
        compose.setContent { PulseMeshTheme { ChatTabBar(english, selected, 3) { selected = it } } }
        compose.onNodeWithTag("tab_1").assertIsSelected()
        compose.onNodeWithTag("tab_3").assertIsNotSelected().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp).performClick()
        compose.onNodeWithTag("tab_3").assertIsSelected()
        compose.onNodeWithTag("tab_1").assertIsNotSelected()
        assertEquals(3, selected)
        val lefts = listOf(1, 0, 2, 3).map { compose.onNodeWithTag("tab_$it").getUnclippedBoundsInRoot().left }
        assertEquals("Chats, Map, Calls, Settings", lefts.sorted(), lefts)
    }

    @Test fun liteHasNoCallsTab() {
        compose.setContent { PulseMeshTheme { ChatTabBar(english.filter { it.id != 2 }, 1, 0) {} } }
        compose.onNodeWithText("Calls").assertDoesNotExist()
        compose.onNodeWithText("Settings").assertIsDisplayed()
    }

    @Test fun theLastRowCanBeScrolledClearOfTheBar() {
        compose.setContent {
            PulseMeshTheme {
                CompositionLocalProvider(LocalBarInset provides tabBarInset()) {
                    Box(Modifier.fillMaxSize()) {
                        LazyColumn(
                            Modifier.testTag("list"),
                            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = LocalBarInset.current)
                        ) { items((0..40).toList()) { Text("Row $it", Modifier.height(60.dp)) } }
                        ChatTabBar(english, 1, 0, Modifier.align(Alignment.BottomCenter)) {}
                    }
                }
            }
        }
        // Content passes under the bar, and the end of it can still be seen.
        val bar = compose.onNodeWithTag("chat_tab_bar").getUnclippedBoundsInRoot()
        assertTrue(compose.onNodeWithTag("list").getUnclippedBoundsInRoot().bottom > bar.bottom)
        compose.onNodeWithTag("list").performScrollToIndex(40)
        assertTrue(compose.onNodeWithText("Row 40").getUnclippedBoundsInRoot().bottom <= bar.top)
    }

    private fun wholeLabels(tabs: List<ChatTab>, scale: Float) {
        compose.setContent {
            FontScale(scale) {
                PulseMeshTheme { ChatTabBar(tabs, 1, 120, action = { NewChatButton(ChatListState(), "el", null) }) {} }
            }
        }
        tabs.forEach { assertWhole(it.title) }
        compose.onNodeWithContentDescription("Νέα συνομιλία").assertIsDisplayed()
    }

    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    @Test fun greekLabelsAreWholeOnANarrowPhone() = wholeLabels(greek, 1f)

    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    @Test fun greekLabelsAreWholeWithVeryLargeText() = wholeLabels(greek, 2f)

    // Header

    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    @Test fun aLongTitleIsWholeWithVeryLargeText() {
        compose.setContent {
            FontScale(2f) {
                PulseMeshTheme {
                    PulseMeshTopBar(state().copy(appLanguage = "el"), mode = TopBarMode.CHAT_LIST, onSearch = {})
                }
            }
        }
        assertWhole("Συνομιλίες")
        assertWhole("SOS")
        compose.onNodeWithTag("top_bar_sos_btn").assertIsDisplayed()
        compose.onNodeWithTag("chat_open_search").assertIsDisplayed().assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
    }

    @Test fun segmentsAreTabs() {
        var chosen by mutableStateOf(0)
        compose.setContent { PulseMeshTheme { SegmentedControl(listOf("Calls", "Walkie-talkie"), chosen, { chosen = it }) } }
        compose.onNodeWithTag("segment_0").assertIsSelected()
        compose.onNodeWithTag("segment_1").assertHeightIsAtLeast(48.dp).performClick().assertIsSelected()
        assertEquals(1, chosen)
    }

    // Reach row

    private fun showReach(state: MeshUiState, bluetoothOff: Boolean = false, onFix: () -> Unit = {}, onOpen: () -> Unit = {}) = compose.setContent {
        PulseMeshTheme { ReachRow(state, onOpen, bluetoothOff = bluetoothOff, onTurnOnBluetooth = onFix, onRequestPermissions = onFix) }
    }

    @Test fun nobodyInReach() {
        showReach(state())
        compose.onNodeWithText("Nobody in reach yet").assertIsDisplayed()
        compose.onNodeWithTag("reach_avatars").assertDoesNotExist()
    }

    @Test fun onePersonInReachOpensTheDetails() {
        var opened = false
        showReach(state(near("Maria"))) { opened = true }
        compose.onNodeWithText("1 person in reach").assertIsDisplayed()
        compose.onNodeWithTag("top_bar_mesh_status_pill").performClick()
        assertTrue(opened)
    }

    @Test fun threePeopleInReach() {
        showReach(state(near("Maria"), near("Nikos", "WIFI"), near("Alex")))
        compose.onNodeWithText("3 people in reach").assertIsDisplayed()
        compose.onNodeWithTag("reach_avatars", useUnmergedTree = true).assertExists()
    }

    /** The count of known phones also has people who left or who are only on the internet. They are not in reach. */
    @Test fun onlyRealReachCounts() {
        val all = state(near("Maria"), near("Gone", ageMs = 120_000), near("Far", "HYBRID RELAY"), near("Me").copy(isSelf = true))
        assertEquals(listOf("Maria"), peopleInReach(all, System.currentTimeMillis()).map { it.callsign })
        showReach(all)
        compose.onNodeWithText("1 person in reach").assertIsDisplayed()
    }

    @Test fun bluetoothOffSaysSoAndTurnsItOn() {
        var fixed = false
        showReach(state(near("Maria")), bluetoothOff = true, onFix = { fixed = true })
        compose.onNodeWithText("Bluetooth is off").assertIsDisplayed()
        compose.onNodeWithText("in reach", substring = true).assertDoesNotExist()
        compose.onNodeWithTag("bluetooth_turn_on").performClick()
        assertTrue(fixed)
    }

    @Test fun peopleOnTheSameWifiStayWhenBluetoothIsOff() {
        showReach(state(near("Maria"), near("Nikos", "UDP/LAN")), bluetoothOff = true)
        compose.onNodeWithText("1 person in reach").assertIsDisplayed()
        compose.onNodeWithText("Bluetooth is off").assertIsDisplayed()
    }

    @Test fun missingPermissionsSaySoAndAsk() {
        var asked = false
        showReach(state().copy(hasRequiredPermissions = false), onFix = { asked = true })
        compose.onNodeWithText("Some permissions are off").assertIsDisplayed()
        compose.onNodeWithTag("top_bar_grant_perms_btn").performClick()
        assertTrue(asked)
    }

    // Search, filter and "New chat", which moved out of the list

    private val everyone = ChatConversation(threadId = "channel_primary", title = "All", isChannel = true, isEncrypted = false, isPinned = true)

    @Test fun searchOpensTheFieldAndClosingItShowsEveryChat() {
        val list = ChatListState()
        var ui by mutableStateOf(state().copy(conversations = listOf(everyone)))
        val clear = { ui = ui.copy(searchQuery = "") }
        compose.setContent {
            PulseMeshTheme {
                Column {
                    PulseMeshTopBar(ui, mode = TopBarMode.CHAT_LIST, onSearch = { list.toggleSearch(ui.searchQuery, clear) }, isSearchOpen = list.isSearchShown(ui.searchQuery))
                    MeshChatScreen(
                        state = ui, onSendMessage = {}, onBroadcastGpsPin = {}, onOpenSos = {}, onSearchQueryChange = { ui = ui.copy(searchQuery = it) },
                        chatList = list, showNewChatButton = false
                    )
                }
            }
        }
        compose.onNodeWithTag("chat_search_bar").assertDoesNotExist()
        compose.onNodeWithTag("chat_new_button").assertDoesNotExist()
        compose.onNodeWithTag("chat_open_search").assertContentDescriptionEquals("Search chats and people").performClick()
        compose.onNodeWithTag("chat_search_bar").assertIsDisplayed()
        // The filters are still behind the field.
        compose.onNodeWithTag("chat_search_toggle_button").performClick()
        compose.onNodeWithTag("chat_filter_groups").performClick()
        assertEquals(ChatListFilter.GROUPS, list.filter)
        compose.onNodeWithText("Everyone").assertDoesNotExist()
        compose.onNodeWithTag("chat_open_search").performClick()
        compose.onNodeWithTag("chat_search_bar").assertDoesNotExist()
        compose.onNodeWithText("Everyone").assertIsDisplayed()
    }

    @Test fun newChatBesideTheBarOpensTheDialogsOfTheList() {
        val list = ChatListState()
        compose.setContent {
            PulseMeshTheme {
                Box(Modifier.fillMaxSize()) {
                    MeshChatScreen(
                        state = state().copy(conversations = listOf(everyone)), onSendMessage = {}, onBroadcastGpsPin = {}, onOpenSos = {},
                        chatList = list, showNewChatButton = false
                    )
                    ChatTabBar(english, 1, 0, Modifier.align(Alignment.BottomCenter), action = { NewChatButton(list, "en", {}) }) {}
                }
            }
        }
        compose.onNodeWithTag("chat_new_button").performClick()
        compose.onNodeWithTag("top_bar_connect_hub_btn").assertExists()
        compose.onNodeWithTag("create_new_group_button").assertExists()
        compose.onNodeWithTag("chat_connect_username_button").performClick()
        // Not looked up on screen: a dialog with a text field never comes to rest under Robolectric.
        assertTrue(list.isAddingByUsername)
    }

    @Test fun allStylesDraw() {
        var preset by mutableStateOf(ThemePreset.LIQUID_GLASS)
        var dark by mutableStateOf(false)
        var solid by mutableStateOf(false)
        compose.setContent {
            view = LocalView.current
            PulseMeshTheme(themePreset = preset, themeBrightness = if (dark) ThemeBrightness.DARK else ThemeBrightness.LIGHT, reduceTransparency = solid) {
                Column(Modifier.fillMaxSize().chatBackground(chatLook()).testTag("screen")) {
                    ScreenHeader("Calls", state(), onOpenSos = {}) { RoundButton(icon, "Search", {}) }
                    ReachRow(state(near("Maria")), {})
                    SegmentedControl(listOf("A", "B"), 0, {})
                    NoticePill(icon, chatLook().amber, "Not encrypted")
                    Panel { Text("One"); Hairline(20.dp); Text("Two") }
                    ChatTabBar(english, 1, 1) {}
                }
            }
        }
        for (p in ThemePreset.entries) for (d in listOf(false, true)) for (s in listOf(false, true)) {
            preset = p; dark = d; solid = s
            val pixels = pixels()
            val colors = (0 until pixels.height step 7).flatMap { y -> (3 until pixels.width step 11).map { pixels[it, y] } }.toSet()
            assertTrue("$p dark=$d solid=$s", colors.size > 10)
        }
    }

    // The map under the bar

    @Test
    @Config(sdk = [34], qualifiers = "w720dp-h360dp-land")
    fun onItsSideTheMapEndsAboveTheBarAndSharingIsReachable() {
        compose.setContent {
            PulseMeshTheme {
                androidx.compose.runtime.CompositionLocalProvider(LocalBarInset provides 88.dp) {
                    com.kostadinosk.pulsemesh.ui.screens.map.MapScreen(
                        com.kostadinosk.pulsemesh.viewmodel.MeshUiState(),
                        com.kostadinosk.pulsemesh.map.MapLayerStyle.STANDARD,
                        com.kostadinosk.pulsemesh.ui.screens.map.MapActions()
                    )
                }
            }
        }
        val screen = compose.onNodeWithTag("map_screen").fetchSemanticsNode().boundsInRoot
        val barTop = screen.bottom - with(compose.density) { 88.dp.toPx() }
        assertTrue(compose.onNodeWithTag("map_area").fetchSemanticsNode().boundsInRoot.bottom <= barTop + 1)
        assertTrue(compose.onNodeWithTag("map_more_button").fetchSemanticsNode().boundsInRoot.bottom <= barTop + 1)
        val share = compose.onNodeWithTag("map_share_location_button")
        share.performScrollTo()
        compose.onNodeWithTag("map_3state_bottom_sheet").performTouchInput { swipeUp() }
        compose.waitForIdle()
        assertTrue(share.fetchSemanticsNode().boundsInRoot.bottom <= barTop + 1)
    }
}
