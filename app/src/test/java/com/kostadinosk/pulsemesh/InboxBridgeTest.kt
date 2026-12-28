// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.test.core.app.ApplicationProvider
import com.kostadinosk.pulsemesh.service.SendProbe
import com.kostadinosk.pulsemesh.viewmodel.MeshViewModel
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.flow.update
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows

/** A gateway posts a neighbour's message into an inbox, but never one that it got from the internet. */
@RunWith(RobolectricTestRunner::class)
class InboxBridgeTest : PeerIdentityTestBase() {

    private val sent = CopyOnWriteArrayList<SendProbe.Sent>()

    @After
    fun stopListening() {
        SendProbe.listener = null
    }

    private fun gateway(): MeshViewModel {
        val cm = ApplicationProvider.getApplicationContext<Application>()
            .getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = NetworkCapabilities(cm.getNetworkCapabilities(cm.activeNetwork))
        Shadows.shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        Shadows.shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        Shadows.shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, caps)
        return newViewModel().also { vm -> vm._uiState.update { it.copy(isInternetEnabled = true) } }
    }

    private fun postedFor(transport: String): Int {
        val vm = gateway()
        SendProbe.listener = { if (it.link == SendProbe.Link.INBOX) sent += it }
        sent.clear()
        vm.receive(packet(phone(), "E2EE_DM", "x", dst = "0x00AA00BB00CC00DD", id = "fwd_$transport").copy(dstUsername = "bob", sourceTransport = transport))
        val end = System.currentTimeMillis() + 3_000
        while (System.currentTimeMillis() < end && sent.isEmpty()) {
            idle()
            Thread.sleep(20)
        }
        return sent.size
    }

    @Test
    fun `a neighbour's message is posted to the inbox`() = assertEquals(1, postedFor("BLE 1M"))

    @Test
    fun `a message from an inbox is not posted back`() = assertEquals(0, postedFor("HYBRID USERNAME"))
}
