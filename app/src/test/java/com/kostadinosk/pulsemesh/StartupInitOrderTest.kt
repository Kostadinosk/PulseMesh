// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import android.app.Application
import android.net.ConnectivityManager
import android.net.NetworkRequest
import androidx.test.core.app.ApplicationProvider
import com.kostadinosk.pulsemesh.viewmodel.MeshViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowConnectivityManager
import org.robolectric.shadows.ShadowNetwork
import java.io.File

/** A real phone answers a new network callback at once, while the ViewModel is still being built. */
@Implements(ConnectivityManager::class)
class AnswersAtOnceConnectivityManager : ShadowConnectivityManager() {
    @Implementation
    override fun registerNetworkCallback(request: NetworkRequest, callback: ConnectivityManager.NetworkCallback) {
        super.registerNetworkCallback(request, callback)
        delivered++
        // The app registers inside runCatching, so a crash in the callback is kept for the test.
        runCatching { callback.onAvailable(ShadowNetwork.newInstance(1)) }.onFailure { failure = it }
    }

    companion object {
        var delivered = 0
        var failure: Throwable? = null
    }
}

@RunWith(RobolectricTestRunner::class)
class StartupInitOrderTest {

    @Test
    @Config(shadows = [AnswersAtOnceConnectivityManager::class])
    fun `a network callback that runs during construction finds the ViewModel complete`() {
        val vm = MeshViewModel(ApplicationProvider.getApplicationContext<Application>())
        assertTrue(vm.uiState.value.isInternetEnabled)
        assertTrue(AnswersAtOnceConnectivityManager.delivered > 0)
        assertNull(AnswersAtOnceConnectivityManager.failure)
    }

    /** Anything declared below init is still null for whatever init starts or registers. */
    @Test
    fun `MeshViewModel declares every property above its init block`() {
        val lines = File("src/main/java/com/kostadinosk/pulsemesh/viewmodel/MeshViewModel.kt").readLines()
        val property = Regex("""^ {4}(@\S+\s+)*((private|internal|public|protected|override|open|final|lateinit|const)\s+)*(val|var)\s""")
        val init = lines.indexOfFirst { it.startsWith("    init {") }
        assertTrue(init > 0)
        // A getter without a stored value has nothing to initialize.
        val late = lines.drop(init).filterIndexed { _, line -> property.containsMatchIn(line) && ('=' in line || " by " in line || "lateinit" in line) }
        assertEquals(emptyList<String>(), late)
    }
}
