// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.model.LocationShareMode
import com.kostadinosk.pulsemesh.service.ConnectionDoctor
import com.kostadinosk.pulsemesh.service.LiveMeshNetworkService
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import java.net.ServerSocket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RelayFailureLogTest {

    @Test
    fun `a failed relay send records RELAY_SEND_FAILED without private data`() {
        // A port that was just closed: the connection is refused.
        val port = ServerSocket(0).use { it.localPort }
        val bob = TacticalE2eeManager.generateKeyPair()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        ConnectionDoctor.resetForTest()
        try {
            val service = LiveMeshNetworkService(
                scope = scope,
                localNodeId = { "0xA11C" },
                localCallsign = { "Alice" },
                channelName = { "primary" },
                getCurrentLocation = { Pair(null, null) },
                getLocationShareMode = { LocationShareMode.OFF },
                getBatteryPercent = { 90 },
                isInternetEnabled = { true },
                localUsername = { "alice" },
                usernameRelayBaseUrl = { "http://127.0.0.1:$port" },
                resolvePeerPublicKeyByUsername = { bob.publicKeyBase64 }
            )
            runBlocking {
                val before = scope.coroutineContext[Job]!!.children.toSet()
                service.sendDirectPacketToUsername(
                    "bob",
                    WireMeshPacket(
                        packetId = "msg_1", srcNodeId = "0xA11C", srcCallsign = "Alice",
                        dstNodeId = "0xB0B0", type = "E2EE_DM", payload = "hello"
                    ),
                    allowDirectSend = true
                )
                withTimeout(10_000) { (scope.coroutineContext[Job]!!.children.toSet() - before).joinAll() }
            }
            val failure = ConnectionDoctor.snapshot.value.events.single { it.code == "RELAY_SEND_FAILED" }
            assertEquals("RELAY", failure.transport)
            // Only the exception class: no username, address or text.
            assertEquals("ConnectException", failure.detail)
            assertFalse(ConnectionDoctor.exportSafeTextLog().contains("bob"))
        } finally {
            scope.cancel()
            ConnectionDoctor.resetForTest()
        }
    }
}
