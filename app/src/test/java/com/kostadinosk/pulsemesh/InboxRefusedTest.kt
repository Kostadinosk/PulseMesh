// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.model.LocationShareMode
import com.kostadinosk.pulsemesh.service.LiveMeshNetworkService
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Collections

/**
 * A relay that refuses a direct message (507 full inbox, 429 limit) holds nothing, so the message must not be
 * marked as relayed: it stays WAITING on this phone instead of showing ON ITS WAY.
 */
@RunWith(RobolectricTestRunner::class)
class InboxRefusedTest {

    @Test
    fun onlyAnAcceptedMessageIsMarkedAsStored() {
        val replies = listOf(507, 429, 201)
        val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val requests = Collections.synchronizedList(mutableListOf<String>())
        Thread {
            runCatching {
                for (code in replies) server.accept().use { socket ->
                    val input = socket.getInputStream()
                    val head = StringBuilder()
                    while (!head.endsWith("\r\n\r\n")) head.append(input.read().toChar())
                    var left = Regex("(?i)content-length: *(\\d+)").find(head)?.groupValues?.get(1)?.toInt() ?: 0
                    while (left > 0 && input.read() >= 0) left--
                    requests.add(head.lineSequence().first())
                    socket.getOutputStream().write(
                        "HTTP/1.1 $code X\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray()
                    )
                }
            }
        }.apply { isDaemon = true }.start()

        val bob = TacticalE2eeManager.generateKeyPair()
        val stored = Collections.synchronizedList(mutableListOf<String>())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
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
                usernameRelayBaseUrl = { "http://127.0.0.1:${server.localPort}" },
                resolvePeerPublicKeyByUsername = { bob.publicKeyBase64 },
                onDirectPacketStored = { stored.add(it) }
            )
            runBlocking {
                for (code in replies) {
                    val before = scope.coroutineContext[Job]!!.children.toSet()
                    service.sendDirectPacketToUsername(
                        "bob",
                        WireMeshPacket(
                            packetId = "msg_$code", srcNodeId = "0xA11C", srcCallsign = "Alice",
                            dstNodeId = "0xB0B0", type = "E2EE_DM", payload = "hello"
                        ),
                        allowDirectSend = true
                    )
                    withTimeout(10_000) { (scope.coroutineContext[Job]!!.children.toSet() - before).joinAll() }
                }
            }
            assertEquals(List(3) { "POST /v1/inbox/bob HTTP/1.1" }, requests.toList())
            assertEquals(listOf("msg_201"), stored.toList())
        } finally {
            scope.cancel()
            server.close()
        }
    }
}
