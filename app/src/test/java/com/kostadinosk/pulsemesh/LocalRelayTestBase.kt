// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.util.DevicePreferences
import com.kostadinosk.pulsemesh.viewmodel.MeshViewModel
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before

/** Real sign-up and login against a relay on this machine. */
abstract class LocalRelayTestBase : PeerIdentityTestBase() {

    protected val passphrase = "Correct-Horse!2468"
    protected val users = ConcurrentHashMap<String, String>()

    /** The encrypted account backups that a login gets. */
    protected val backups = ConcurrentHashMap<String, String>()
    private lateinit var relay: ServerSocket
    protected val recovery = HashMap<String, String>()

    /** A relay on this machine that only keeps the claims. */
    @Before
    fun startRelay() {
        relay = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        thread(isDaemon = true) {
            while (!relay.isClosed) runCatching { relay.accept() }.getOrNull()?.use { s -> runCatching { answer(s) } }
        }
        DevicePreferences.testRelayUrl = "http://127.0.0.1:${relay.localPort}"
        newViewModel().persistentChatManager.wipeAllHistoryForDuress()
        setUp()
    }

    @After
    fun stopRelay() {
        DevicePreferences.testRelayUrl = null
        relay.close()
    }

    private fun answer(s: java.net.Socket) {
        val input = s.getInputStream().buffered()
        fun line() = buildString { while (true) { val c = input.read(); if (c < 0 || c == '\n'.code) break; if (c != '\r'.code) append(c.toChar()) } }
        val (method, path) = line().split(" ")
        var length = 0
        while (true) {
            val header = line().ifEmpty { break }
            if (header.startsWith("Content-Length:", ignoreCase = true)) length = header.substringAfter(":").trim().toInt()
        }
        val body = ByteArray(length).also { var n = 0; while (n < length) n += input.read(it, n, length - n) }.toString(Charsets.UTF_8)
        val name = path.removePrefix("/v1/users/").substringBefore("?")
        val isUser = path.startsWith("/v1/users/") && "/" !in name
        val reply = when {
            path == "/v1/users/claim" -> "{\"ok\":true}".also { users[JSONObject(body).getString("username")] = body }
            isUser && method == "GET" -> users[name]
            isUser && method == "PUT" -> "{\"ok\":true}".also { users[name] = body }
            path.endsWith("/challenge") -> "{\"ok\":true,\"nonce\":\"n1\"}"
            path.endsWith("/backup") && method == "GET" -> backups[name.removeSuffix("/backup")]?.let { JSONObject().put("backupBlob", it).toString() }
            path.endsWith("/vault") -> users[name.removeSuffix("/vault")]
            path.startsWith("/v1/inbox") -> "{\"messages\":[]}"
            else -> null
        }
        val text = (reply ?: "{}").toByteArray()
        s.getOutputStream().run {
            write("HTTP/1.1 ${if (reply == null) "404 No" else "200 OK"}\r\nContent-Type: application/json\r\nContent-Length: ${text.size}\r\nConnection: close\r\n\r\n".toByteArray())
            write(text)
            flush()
        }
    }

    protected fun MeshViewModel.enter(name: String, isLogin: Boolean): MeshViewModel {
        toggleInternetEnabled(true)
        setUsernameRelayUrl(DevicePreferences.testRelayUrl!!)
        var result: Pair<Boolean, String>? = null
        claimOrRecoverUsername(name, pin = passphrase, isRecoveryMode = isLogin) { ok, msg -> result = ok to msg }
        val end = System.currentTimeMillis() + 20_000
        while (result == null && System.currentTimeMillis() < end) {
            idle()
            Thread.sleep(10)
        }
        assertEquals("$name: ${result?.second}", true, result?.first)
        if (!isLogin) recovery[name] = uiState.value.accountRecoveryKey
        assertEquals(name, uiState.value.claimedUsername)
        return this
    }

    /** An account that was made on another phone, so that it has a key of its own. */
    protected fun makeElsewhere(name: String) {
        newViewModel().enter(name, isLogin = false)
        setUp()
        newViewModel().persistentChatManager.wipeAllHistoryForDuress()
        setUp()
    }
}
