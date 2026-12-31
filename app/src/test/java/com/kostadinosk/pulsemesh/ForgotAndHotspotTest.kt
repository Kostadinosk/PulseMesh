// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.kostadinosk.pulsemesh.service.WebPortalStatus
import com.kostadinosk.pulsemesh.ui.components.ConnectShareSheetContent
import com.kostadinosk.pulsemesh.ui.components.ForgotPassphraseContent
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import com.kostadinosk.pulsemesh.util.HotspotState
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w400dp-h900dp")
class ForgotAndHotspotTest {

    @get:Rule
    val compose = createComposeRule()

    private val page = WebPortalStatus(isRunning = true, portalUrl = "http://192.168.43.1:8080", httpsPortalUrl = "https://192.168.43.1:8443", portalAccessUrl = "https://192.168.43.1:8443/#token=x")

    private fun share(hotspot: HotspotState) = compose.setContent {
        PulseMeshTheme { ConnectShareSheetContent(MeshUiState(webPortalStatus = page, hotspotState = hotspot), 1, {}, {}, {}, {}, {}, {}) }
    }

    @Test
    fun `the code for the Wi-Fi is only there when its name and password are known`() {
        assertEquals("WIFI:T:WPA;S:AndroidShare_1;P:abc\\;12345;;", HotspotState(true, "AndroidShare_1", "abc;12345").wifiQr)
        assertEquals("", HotspotState(true, "System Hotspot (Active)", "").wifiQr)
        assertEquals("", HotspotState(false, "AndroidShare_1", "abc12345").wifiQr)
    }

    @Test
    fun `an iPhone gets the Wi-Fi first and then the page`() {
        share(HotspotState(true, "AndroidShare_1", "abc12345"))
        compose.onNodeWithTag("connect_hub_wifi_qr").assertIsDisplayed()
        compose.onNodeWithText("Password: abc12345").assertExists()
        compose.onNodeWithTag("connect_hub_page_qr").assertDoesNotExist()
        compose.onNodeWithTag("connect_hub_step_1").performClick()
        compose.onNodeWithTag("connect_hub_page_qr").assertIsDisplayed()
        compose.onNodeWithTag("connect_hub_wifi_qr").assertDoesNotExist()
    }

    @Test
    fun `without a password there is an explanation and no code`() {
        share(HotspotState(true, "System Hotspot (Active)", ""))
        compose.onNodeWithTag("connect_hub_wifi_qr").assertDoesNotExist()
        compose.onNodeWithTag("connect_hub_no_wifi").assertExists()
    }

    private val asked = mutableListOf<List<String>>()

    private fun forgot(isLoggedIn: Boolean) = compose.setContent {
        PulseMeshTheme {
            ForgotPassphraseContent("en", if (isLoggedIn) "ann" else "", isLoggedIn, { user, key, next, done ->
                asked += listOf(user, key, next)
                done(true, "Changed")
            }, {}, {})
        }
    }

    private fun type(tag: String, text: String) = compose.onNodeWithTag(tag).performScrollTo().performTextInput(text)
    private fun set() = compose.onNodeWithTag("forgot_set_btn").performScrollTo().performClick()

    @Test
    fun `a wrong key or two different passphrases are not sent`() {
        forgot(isLoggedIn = false)
        compose.onNodeWithTag("forgot_set_btn").assertIsNotEnabled()
        type("forgot_username", "ann")
        type("forgot_key", "PMRK-1234")
        type("forgot_new", "Better-Horse!9753")
        type("forgot_again", "Better-Horse!975")
        set()
        compose.onNodeWithTag("forgot_message").assertExists()
        type("forgot_key", "-5678-9ABC-DEF0-1234-5678-9ABC-DEF0")
        set()
        compose.onNodeWithText("The two are not the same.").assertExists()
        assertEquals(0, asked.size)
        type("forgot_again", "3")
        set()
        assertEquals(listOf(listOf("ann", "PMRK-1234-5678-9ABC-DEF0-1234-5678-9ABC-DEF0", "Better-Horse!9753")), asked)
        compose.onNodeWithTag("forgot_done").assertIsDisplayed()
    }

    @Test
    fun `a phone that is logged in is not asked for the key`() {
        forgot(isLoggedIn = true)
        compose.onNodeWithTag("forgot_key").assertDoesNotExist()
        type("forgot_new", "Better-Horse!9753")
        type("forgot_again", "Better-Horse!9753")
        set()
        assertEquals(1, asked.size)
    }

    @Test
    fun `replacing the account of this phone needs a yes`() {
        val answers = mutableListOf<Boolean>()
        compose.setContent {
            PulseMeshTheme { com.kostadinosk.pulsemesh.ui.screens.settings.BackupQuestionDialog("en", "@bravo", "@ann") { answers += it } }
        }
        compose.onNodeWithText("This phone is @ann. The file is from @bravo.", substring = true).assertExists()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithTag("backup_question_yes").performClick()
        assertEquals(listOf(false, true), answers)
    }
}
