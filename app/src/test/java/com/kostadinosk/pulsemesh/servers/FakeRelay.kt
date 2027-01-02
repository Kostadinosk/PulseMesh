// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.servers

import com.kostadinosk.pulsemesh.service.servers.NostrEvent
import com.kostadinosk.pulsemesh.service.servers.ServerSocketConnection
import java.io.BufferedInputStream
import java.io.EOFException
import java.io.IOException
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import org.json.JSONArray
import org.json.JSONObject

/** A Nostr relay on this machine, which behaves as well or as badly as a test wants. */
internal class FakeRelay {
    val stored = CopyOnWriteArrayList<NostrEvent>()
    val received = CopyOnWriteArrayList<String>()
    val connections = AtomicInteger()

    /** Null: takes events. Else it answers false with this reason. */
    @Volatile var refuses: String? = null

    /** Says yes and forgets the event. */
    @Volatile var losesEvents = false

    /** Gives everything twice. */
    @Volatile var givesTwice = false
    @Volatile var isShuffling = false
    @Volatile var neverEnds = false

    /** Says nothing at all, also not that it stored something. */
    @Volatile var isSilent = false
    @Volatile var pageSize = 500

    /** Sent before anything else to who asks for events. %SUB% is the subscription. */
    @Volatile var junk: List<String> = emptyList()

    private var server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    private val port = server.localPort
    val url = "ws://127.0.0.1:$port"
    private val clients = CopyOnWriteArrayList<Client>()

    @Volatile private var isDown = false

    init { listen() }

    private fun listen() {
        val current = server
        thread(isDaemon = true) {
            try {
                while (true) Client(current.accept()).also { clients += it; connections.incrementAndGet(); thread(isDaemon = true) { it.run() } }
            } catch (e: IOException) {
                // Down.
            }
        }
    }

    fun goDown() {
        isDown = true
        server.close()
        clients.forEach { it.close() }
    }

    fun comeBack() {
        isDown = false
        server = ServerSocket().apply { reuseAddress = true; bind(java.net.InetSocketAddress("127.0.0.1", port)) }
        listen()
    }

    val openClients get() = clients.count { !it.isClosed }

    /** Anyone can post: this is what a stranger does. */
    fun post(event: NostrEvent) {
        stored += event
        clients.forEach { it.offer(event) }
    }

    /** Sends all it has once more to everyone who listens. */
    fun replayAll() = stored.forEach { event -> clients.forEach { it.offer(event) } }

    fun sendRaw(text: String) = clients.forEach { it.send(text) }

    private inner class Client(private val socket: Socket) {
        private val subs = java.util.concurrent.ConcurrentHashMap<String, JSONObject>()
        private val out: OutputStream = socket.getOutputStream()
        @Volatile var isClosed = false

        fun close() {
            isClosed = true
            socket.close()
        }

        fun run() {
            try {
                val input = BufferedInputStream(socket.getInputStream())
                val head = StringBuilder()
                while (!head.endsWith("\r\n\r\n")) head.append(input.read().also { if (it < 0) throw EOFException() }.toChar())
                received += head.toString()
                val key = Regex("Sec-WebSocket-Key: (.*)\r\n").find(head)!!.groupValues[1]
                out.write(
                    ("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
                        "Sec-WebSocket-Accept: ${ServerSocketConnection.acceptFor(key)}\r\n\r\n").toByteArray()
                )
                while (true) {
                    val first = input.read()
                    if (first < 0) break
                    val second = input.read()
                    check(second and 0x80 != 0) { "A client has to mask" }
                    fun number(n: Int) = (1..n).fold(0L) { v, _ -> (v shl 8) or input.read().toLong() }
                    val length = when (val l = second and 0x7F) { 126 -> number(2); 127 -> number(8); else -> l.toLong() }.toInt()
                    val mask = ByteArray(4) { input.read().toByte() }
                    val data = ByteArray(length) { (input.read() xor mask[it and 3].toInt()).toByte() }
                    if (first and 0x0F == 1) handle(String(data)) else if (first and 0x0F == 8) break
                }
            } catch (e: IOException) {
                // The phone went away.
            } finally {
                close()
            }
        }

        private fun handle(text: String) {
            received += text
            if (isSilent) return
            val message = JSONArray(text)
            when (message.getString(0)) {
                "EVENT" -> {
                    val event = NostrEvent.parse(message.getJSONObject(1))!!
                    check(event.isAuthentic()) { "The app sent an event that no relay would take" }
                    val reason = refuses
                    if (reason == null && !losesEvents && stored.none { it.id == event.id }) {
                        stored += event
                        clients.forEach { it.offer(event) }
                    }
                    send(JSONArray().put("OK").put(event.id).put(reason == null).put(reason.orEmpty()).toString())
                }
                "REQ" -> {
                    val sub = message.getString(1)
                    val filter = message.getJSONObject(2)
                    subs[sub] = filter
                    junk.forEach { send(it.replace("%SUB%", sub)) }
                    var found = stored.filter { matches(it, filter) }.sortedByDescending { it.createdAt }
                        .take(minOf(pageSize, filter.optInt("limit", 500)))
                    if (isShuffling) found = found.shuffled()
                    found.forEach { give(sub, it) }
                    if (!neverEnds) send("[\"EOSE\",\"$sub\"]")
                }
                "CLOSE" -> subs.remove(message.getString(1))
            }
        }

        private fun matches(event: NostrEvent, filter: JSONObject): Boolean {
            val tags = filter.getJSONArray("#x").let { a -> (0 until a.length()).map { a.getString(it) } }
            return event.kind == filter.getJSONArray("kinds").getInt(0) && event.tag("x") in tags &&
                event.createdAt >= filter.getLong("since") && event.createdAt <= filter.optLong("until", Long.MAX_VALUE)
        }

        private fun give(sub: String, event: NostrEvent) = repeat(if (givesTwice) 2 else 1) { send("[\"EVENT\",\"$sub\",${event.toJson()}]") }

        fun offer(event: NostrEvent) {
            if (!isClosed && !isSilent) subs.filter { (_, filter) -> matches(event, filter) }.keys.forEach { give(it, event) }
        }

        fun send(text: String) {
            val data = text.toByteArray()
            // In two parts, as a server may.
            val half = data.size / 2
            try {
                synchronized(out) { frame(1, data.copyOf(half)); frame(0x80, data.copyOfRange(half, data.size)); out.flush() }
            } catch (e: IOException) {
                isClosed = true
            }
        }

        private fun frame(first: Int, data: ByteArray) {
            out.write(first)
            if (data.size <= 125) out.write(data.size) else {
                out.write(127)
                for (i in 7 downTo 0) out.write((data.size.toLong() ushr (i * 8)).toInt())
            }
            out.write(data)
        }
    }
}
