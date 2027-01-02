// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.service.WireMeshPacket
import com.kostadinosk.pulsemesh.viewmodel.MeshViewModel
import java.net.HttpURLConnection
import java.net.URL
import java.util.Collections
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The requests exactly as the hotspot page makes them (main.js, sendToPortal: no threadId and no text), sent to the
 * real portal of a phone. Only what is public anyway may go on; anything private is refused, and the page is told.
 */
@RunWith(RobolectricTestRunner::class)
class PortalRequestSecrecyTest : PeerIdentityTestBase() {

    private val wire = Collections.synchronizedList(mutableListOf<WireMeshPacket>())

    private val guestId = "0x5555666677778888"
    private val friend = "0x1111222233334444"

    private fun withPortal(block: (MeshViewModel, (String, String, String) -> Int) -> Unit) {
        val vm = newViewModel()
        vm.packetTapForTest = { wire += it }
        val server = vm.pulseMeshWebServer
        try {
            server.start("127.0.0.1")
            val until = System.currentTimeMillis() + 5_000
            while ((!server.isRunning() || !server.status.value.selfTestPassed) && System.currentTimeMillis() < until) Thread.sleep(20)
            fun post(path: String, token: String, body: JSONObject): Pair<Int, String> {
                val c = URL("http://127.0.0.1:${server.status.value.port}$path").openConnection() as HttpURLConnection
                c.requestMethod = "POST"
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.setRequestProperty("Authorization", "Bearer $token")
                c.outputStream.use { it.write(body.toString().toByteArray()) }
                val code = c.responseCode
                return code to if (code == 200) c.inputStream.bufferedReader().use { it.readText() } else ""
            }
            val (code, answer) = post(
                "/api/register", server.getCurrentSessionToken(), JSONObject().put("nodeId", guestId).put("callsign", "Guest")
            )
            assertEquals(200, code)
            val token = JSONObject(answer).getString("clientToken")
            idle()
            wire.clear()
            var seq = 0
            block(vm) { type, dst, payload ->
                val body = JSONObject().put("packetId", "web_${++seq}").put("srcNodeId", guestId).put("srcCallsign", "Guest")
                    .put("sosKey", "k").put("dstNodeId", dst).put("type", type).put("payload", payload)
                    .put("timestamp", System.currentTimeMillis())
                post("/api/send", token, body).first.also { idle() }
            }
        } finally {
            server.stop()
        }
    }

    private fun stored(vm: MeshViewModel) =
        vm.persistentChatManager.exportAllThreadsMap().values.flatten().map { it.content }

    @Test
    fun whatIsPrivateIsRefusedAndNeverPublished() = withPortal { vm, send ->
        val private = listOf(
            "E2EE_DM" to "PMDR3:private-message",
            "MSG_CHANGE" to "private-edit",
            "CHAT_DELETE" to "private-unsend",
            "REACTION" to "private-reaction",
            "CHAT" to "private-chat",
            "GROUP_CHAT" to "private-group",
            "QUICK_STATUS" to "private-status",
            "KEY_REQ" to "private-key-request",
            "RTC_OFFER" to "private-call-setup"
        )
        val answers = private.flatMap { (type, payload) ->
            listOf(friend, vm.uiState.value.localNodeId).map { dst -> "$type to $dst" to send(type, dst, payload) }
        } + ("public MSG_CHANGE" to send("MSG_CHANGE", "ALL", "private-public-change"))
        // What was published or stored comes first: that is the harm. Then what the page was told.
        assertEquals(emptyList<String>(), wire.toList().filter { "private-" in it.payload }.map { "${it.type} ${it.dstNodeId} ${it.payload}" })
        assertEquals(emptyList<String>(), stored(vm).filter { "private-" in it })
        assertEquals(emptyList<String>(), answers.filter { it.second != 422 }.map { it.first })
    }

    /** The page's team-key channel text is no words for Everyone: nothing here opens it. */
    @Test
    fun teamKeyTextIsNotPostedToEveryone() = withPortal { vm, send ->
        assertEquals(422, send("CHAT", "ALL", "PM3:AbCd+/09="))
        assertEquals(422, send("CHAT", "ALL", "PM2:AbCd+/09="))
        assertTrue(wire.none { it.type == "CHAT" })
        assertTrue(stored(vm).none { it.startsWith("PM") })
    }

    @Test
    fun whatIsPublicStillGoes() = withPortal { vm, send ->
        assertEquals(200, send("CHAT", "ALL", "hello all"))
        assertEquals("hello all", wire.single { it.type == "CHAT" }.payload)
        assertEquals(200, send("SOS", "ALL", "help"))
        assertEquals(200, send("SOS_CLEAR", "ALL", "safe"))
        assertEquals(200, send("VOICE", "ALL", "AAAA"))
        assertEquals(200, send("CHAT_ACK", friend, "PKT#1"))
        assertEquals(200, send("CHAT_READ", friend, "PKT#2"))
        assertEquals(friend, wire.single { it.type == "CHAT_READ" }.dstNodeId)
        assertTrue(wire.none { it.type == "CHAT" && it.payload.startsWith("PKT#") })
        // The page's hello reaches the phone and is nobody's message.
        wire.clear()
        assertEquals(200, send("HEARTBEAT", "ALL", "PING"))
        assertTrue(wire.toList().toString(), wire.none { it.payload == "PING" })
        assertTrue(stored(vm).none { it == "PING" })
    }
}
