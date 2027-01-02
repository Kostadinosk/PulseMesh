// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.kostadinosk.pulsemesh.util.AppStrings
import com.kostadinosk.pulsemesh.util.DevicePreferences
import com.kostadinosk.pulsemesh.util.say
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Status lines follow the app's language switch; what code compares stays English. */
@RunWith(RobolectricTestRunner::class)
class GreekStatusTest {

    @Test
    fun `default status lines have Greek`() {
        val state = MeshUiState()
        listOf(
            state.hotspotButtonText, state.gpsStatusMessage, state.pttStatus, state.lastPingSweepReport,
            state.p2pTileSyncStatus, state.routerSummary
        ).forEach {
            assertNotEquals(it, AppStrings.status("el", it))
            assertEquals(it, AppStrings.status("en", it))
        }
    }

    @Test
    fun `services speak the saved language`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        DevicePreferences(context).appLanguage = "el"
        assertEquals("Γεια", context.say("Hello", "Γεια"))
        DevicePreferences(context).appLanguage = "en"
        assertEquals("Hello", context.say("Hello", "Γεια"))
    }
}
