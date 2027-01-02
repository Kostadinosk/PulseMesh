// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.service.servers

import android.util.Base64
import com.kostadinosk.pulsemesh.service.VerifiedTls
import com.kostadinosk.pulsemesh.util.NetworkGuard
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ProtocolException
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.security.SecureRandom

/** The address as it is stored, or null if [text] is none. */
fun serverUrlOrNull(text: String): String? = ServerAddress.parse(text)?.url

/** The address of one server, as the user may give it. */
internal class ServerAddress private constructor(val host: String, val port: Int, val path: String, val isTls: Boolean) {
    /** How the server is stored and shown. The same server always gives the same text. */
    val url: String = buildString {
        append(if (isTls) "wss://" else "ws://").append(host)
        if (port != defaultPort) append(':').append(port)
        if (path != "/") append(path)
    }
    private val defaultPort get() = if (isTls) 443 else 80
    val hostHeader: String get() = if (port == defaultPort) host else "$host:$port"

    companion object {
        private val HOST = Regex("[a-z0-9]([a-z0-9.-]*[a-z0-9])?")
        private val PATH = Regex("[A-Za-z0-9/._~-]*")

        /** Null if it is no address of a server. Only encrypted connections: tests may also use one to this machine. */
        fun parse(text: String): ServerAddress? {
            val clean = text.trim()
            val scheme = clean.substringBefore("://", "").lowercase()
            val isTls = scheme != "ws"
            if (scheme !in setOf("", "wss", "ws") || clean.length > 200) return null
            val rest = if (scheme.isEmpty()) clean else clean.substringAfter("://")
            val authority = rest.substringBefore('/').lowercase()
            val host = authority.substringBefore(':')
            val portText = authority.substringAfter(':', if (isTls) "443" else "80")
            val port = if (portText.length <= 5 && portText.all { it in '0'..'9' }) portText.toIntOrNull() ?: 0 else 0
            val path = "/" + rest.substringAfter('/', "").trimEnd('/')
            if (!HOST.matches(host) || ".." in host || port !in 1..65535 || !PATH.matches(path)) return null
            val isLocal = host == "localhost" || host == "127.0.0.1"
            if (!isTls && !(isLocal && NetworkGuard.isBlocking)) return null
            if (isTls && !isLocal && "." !in host || host == ServerSettings.PULSEMESH_HOST) return null
            return ServerAddress(host, port, path, isTls)
        }
    }
}

/**
 * One WebSocket to a server nobody has to trust. It sends no account, token, app name or language: the server learns
 * the address this phone connects from and what is written into the socket.
 */
internal class ServerSocketConnection(private val address: ServerAddress, private val random: SecureRandom) {
    /** Everything the server sent that is not text of the size this app reads. */
    class Misbehaved(message: String) : ProtocolException(message)

    private val writeLock = Any()

    @Volatile
    private var raw: Socket? = null

    @Volatile
    private var isClosed = false
    private lateinit var socket: Socket
    private lateinit var input: BufferedInputStream

    fun open() {
        NetworkGuard.requireNonLoopback(address.host)
        val plain = Socket()
        raw = plain
        if (isClosed) throw IOException("Closed")
        plain.connect(InetSocketAddress(address.host, address.port), CONNECT_TIMEOUT_MS)
        plain.soTimeout = CONNECT_TIMEOUT_MS
        plain.tcpNoDelay = true
        socket = if (address.isTls) VerifiedTls.wrap(plain, address.host, address.port) else plain
        input = BufferedInputStream(socket.getInputStream(), 16_384)
        val key = Base64.encodeToString(ByteArray(16).also { random.nextBytes(it) }, Base64.NO_WRAP)
        val request = "GET ${address.path} HTTP/1.1\r\nHost: ${address.hostHeader}\r\nUpgrade: websocket\r\n" +
            "Connection: Upgrade\r\nSec-WebSocket-Key: $key\r\nSec-WebSocket-Version: 13\r\n\r\n"
        socket.getOutputStream().apply { write(request.toByteArray(Charsets.US_ASCII)); flush() }
        val head = readHead()
        if (!Regex("HTTP/1\\.1 101( .*)?").matches(head.first())) throw IOException("No WebSocket: ${head.first().take(40)}")
        val accept = head.firstOrNull { it.startsWith("sec-websocket-accept:", ignoreCase = true) }?.substringAfter(':')?.trim()
        if (accept != acceptFor(key)) throw ProtocolException("Wrong handshake")
    }

    private fun readHead(): List<String> {
        val bytes = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b < 0) throw EOFException("Handshake ended")
            bytes.write(b)
            if (bytes.size() > MAX_HEAD) throw Misbehaved("Handshake too long")
            if (b == '\n'.code) {
                val text = bytes.toString("ISO-8859-1")
                if (text.endsWith("\r\n\r\n")) return text.trimEnd().split("\r\n")
            }
        }
    }

    /** How many bytes the last text had, also if it was not kept. */
    var lastSize = 0
        private set

    /**
     * The next text, or null if [idleMs] passed without one. Pings are answered on the way. A text of more than
     * [MAX_MESSAGE] is read but not kept, and gives "": a stranger can make an honest server send one.
     */
    fun read(idleMs: Int): String? {
        var message: ByteArrayOutputStream? = null
        var controls = 0
        var size = 0L
        while (true) {
            // Only the wait for the first byte may end quietly: in the middle of a frame there is no way back.
            socket.soTimeout = if (message == null) idleMs else FRAME_TIMEOUT_MS
            val first = try {
                input.read()
            } catch (e: SocketTimeoutException) {
                if (message == null) return null
                throw e
            }
            if (first < 0) throw EOFException("Server closed")
            socket.soTimeout = FRAME_TIMEOUT_MS
            val second = readByte()
            val isLast = first and 0x80 != 0
            val opcode = first and 0x0F
            if (first and 0x70 != 0 || second and 0x80 != 0) throw Misbehaved("Frame not allowed")
            var length = (second and 0x7F).toLong()
            if (length == 126L) length = readNumber(2) else if (length == 127L) length = readNumber(8)
            if (length < 0 || length > MAX_SKIPPED) throw Misbehaved("Frame too long")
            if (opcode >= 8) {
                if (!isLast || length > 125) throw Misbehaved("Control frame not allowed")
                val payload = readBytes(length.toInt())
                when (opcode) {
                    8 -> throw EOFException("Server closed")
                    9 -> write(0xA, payload)
                    10 -> Unit
                    else -> throw Misbehaved("Frame not known")
                }
                if (++controls > MAX_CONTROLS) throw Misbehaved("Too many pings")
                continue
            }
            when {
                opcode == 1 && message == null -> message = ByteArrayOutputStream()
                opcode == 0 && message != null -> Unit
                else -> throw Misbehaved("Frame not expected")
            }
            if (++controls > MAX_CONTROLS) throw Misbehaved("Too many parts")
            val whole = message!!
            size += length
            if (size > MAX_SKIPPED) throw Misbehaved("Message too long")
            if (size <= MAX_MESSAGE) whole.write(readBytes(length.toInt())) else skip(length)
            if (isLast) {
                lastSize = size.toInt()
                return if (size <= MAX_MESSAGE) whole.toString("UTF-8") else ""
            }
        }
    }

    private fun readByte(): Int = input.read().also { if (it < 0) throw EOFException("Server closed") }

    private fun readNumber(bytes: Int): Long {
        var n = 0L
        repeat(bytes) { n = (n shl 8) or readByte().toLong() }
        return n
    }

    private fun skip(bytes: Long) {
        val part = ByteArray(8_192)
        var left = bytes
        while (left > 0) {
            val n = input.read(part, 0, minOf(left, part.size.toLong()).toInt())
            if (n < 0) throw EOFException("Server closed")
            left -= n
        }
    }

    private fun readBytes(size: Int): ByteArray {
        val out = ByteArray(size)
        var at = 0
        while (at < size) {
            val n = input.read(out, at, size - at)
            if (n < 0) throw EOFException("Server closed")
            at += n
        }
        return out
    }

    fun send(text: String) = write(1, text.toByteArray(Charsets.UTF_8))

    fun ping() = write(9, ByteArray(0))

    private fun write(opcode: Int, payload: ByteArray) {
        val frame = ByteArrayOutputStream(payload.size + 14)
        frame.write(0x80 or opcode)
        when {
            payload.size <= 125 -> frame.write(0x80 or payload.size)
            payload.size <= 0xFFFF -> {
                frame.write(0x80 or 126)
                for (shift in listOf(8, 0)) frame.write(payload.size ushr shift)
            }
            else -> {
                frame.write(0x80 or 127)
                for (i in 7 downTo 0) frame.write((payload.size.toLong() ushr (i * 8)).toInt())
            }
        }
        val mask = ByteArray(4).also { random.nextBytes(it) }
        frame.write(mask)
        frame.write(ByteArray(payload.size) { (payload[it].toInt() xor mask[it and 3].toInt()).toByte() })
        synchronized(writeLock) {
            socket.getOutputStream().apply { write(frame.toByteArray()); flush() }
        }
    }

    /** From any thread. The plain socket goes first: closing TLS can wait for a server that does not read. */
    fun close() {
        isClosed = true
        try {
            raw?.close()
        } catch (e: IOException) {
            // It is of no use any more either way.
            raw = null
        }
    }

    companion object {
        /** The largest event this app sends is about 60 KB, and a server wraps it in a few bytes. */
        const val MAX_MESSAGE = 96 * 1024

        /** More than relays usually take from anyone. */
        private const val MAX_SKIPPED = 2 * 1024 * 1024
        private const val MAX_HEAD = 8 * 1024
        private const val MAX_CONTROLS = 256
        private const val CONNECT_TIMEOUT_MS = 12_000
        private const val FRAME_TIMEOUT_MS = 20_000

        fun acceptFor(key: String): String = Base64.encodeToString(
            MessageDigest.getInstance("SHA-1").digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").toByteArray(Charsets.US_ASCII)),
            Base64.NO_WRAP
        )
    }
}
