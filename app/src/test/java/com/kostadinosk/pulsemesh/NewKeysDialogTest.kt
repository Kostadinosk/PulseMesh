// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.kostadinosk.pulsemesh.ui.screens.NewKeysDialog
import com.kostadinosk.pulsemesh.ui.theme.PulseMeshTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NewKeysDialogTest {
    @get:Rule val compose = createComposeRule()

    @Test fun cancelChangesNothingAndOnlyTheButtonConfirms() {
        val events = mutableListOf<String>()
        compose.setContent { PulseMeshTheme { NewKeysDialog("en", { events += "change" }, { events += "cancel" }) } }
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(listOf("cancel"), events)
        compose.onNodeWithTag("new_keys_confirm").performClick()
        assertEquals(listOf("cancel", "change"), events)
    }
}
