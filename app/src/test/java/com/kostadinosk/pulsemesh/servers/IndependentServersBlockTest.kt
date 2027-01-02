// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.servers

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.kostadinosk.pulsemesh.service.servers.ServerRow
import com.kostadinosk.pulsemesh.service.servers.ServerState
import com.kostadinosk.pulsemesh.service.servers.ServersUiState
import com.kostadinosk.pulsemesh.ui.screens.settings.IndependentServersBlock
import com.kostadinosk.pulsemesh.ui.screens.settings.serverStateText
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.util.ThemeBrightness
import com.kostadinosk.pulsemesh.util.ThemePreset
import com.kostadinosk.pulsemesh.viewmodel.ServersAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w320dp-h640dp")
class IndependentServersBlockTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val actions = mutableListOf<ServersAction>()
    private val off = ServersUiState(servers = listOf(ServerRow("wss://relay.example.org", null)))
    private var state by mutableStateOf(off)

    private fun show(lang: String, fontScale: Float = 1f) = rule.setContent {
        PulseMeshTheme(themePreset = ThemePreset.PRACTICAL_TACTICAL, themeBrightness = ThemeBrightness.DARK) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                Column(Modifier.verticalScroll(rememberScrollState())) { IndependentServersBlock(lang, state, { actions += it }) }
            }
        }
    }

    @Test
    fun `the switches show the state and ask for the change`() {
        show("en")
        rule.onNodeWithTag("independent_servers_switch").assertIsOff().performClick()
        rule.onNodeWithTag("pulsemesh_server_off_switch").performScrollTo().assertIsOff().performClick()
        assertEquals(listOf(ServersAction.SetEnabled(true), ServersAction.SetPulseMeshServerOff(true)), actions)
        state = off.copy(isEnabled = true, isPulseMeshServerOff = true)
        rule.onNodeWithTag("independent_servers_switch").assertIsOn()
        rule.onNodeWithTag("pulsemesh_server_off_switch").assertIsOn()
    }

    @Test
    fun `a server can be added and removed, and a wrong address says so`() {
        show("en")
        rule.onNodeWithTag("server_add_field").performScrollTo().performTextInput("http://nope")
        rule.onNodeWithTag("server_add_button").performScrollTo().performClick()
        rule.onNodeWithText("Not added", substring = true).assertExists()
        assertEquals(emptyList<ServersAction>(), actions)
        rule.onNodeWithTag("server_add_field").performTextInput("x")
        rule.onNodeWithText("Not added", substring = true).assertDoesNotExist()
        rule.onNodeWithContentDescription("Remove wss://relay.example.org").performScrollTo().performClick()
        assertEquals(listOf<ServersAction>(ServersAction.Remove("wss://relay.example.org")), actions)
    }

    @Test
    fun `every state of a server has its own true words in both languages`() {
        val on = off.copy(isEnabled = true, isInternetOn = true, hasContacts = true)
        for (lang in listOf("en", "el")) {
            val texts = ServerState.entries.map { serverStateText(lang, on, ServerRow("wss://a.org", it)) } + listOf(
                off, on.copy(isInternetOn = false), on.copy(hasContacts = false), on
            ).map { serverStateText(lang, it, ServerRow("wss://a.org", null)) }
            assertEquals(texts.size, texts.toSet().size)
        }
        assertNotEquals(serverStateText("en", on, ServerRow("", null)), serverStateText("el", on, ServerRow("", null)))
    }

    @Test
    fun `Greek at twice the text size on a narrow phone keeps every control within reach`() {
        state = off.copy(isEnabled = true, isOverContactLimit = true)
        show("el", fontScale = 2f)
        val width = rule.onRoot().fetchSemanticsNode().size.width
        for (tag in listOf("independent_servers_switch", "server_remove_wss://relay.example.org", "server_add_button", "pulsemesh_server_off_switch")) {
            rule.onNodeWithTag(tag).performScrollTo().assertHeightIsAtLeast(48.dp)
                .assert(SemanticsMatcher("fits the width") { it.boundsInRoot.left >= 0f && it.boundsInRoot.right <= width })
        }
        rule.onNodeWithText("Ανεξάρτητοι διακομιστές (πειραματικό)").assertExists()
    }
}
