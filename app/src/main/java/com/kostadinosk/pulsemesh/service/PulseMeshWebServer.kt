// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.service

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import com.kostadinosk.pulsemesh.util.NativeTileMapManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.GZIPOutputStream

data class WebPortalStatus(
    val isRunning: Boolean = false,
    val port: Int = 8080,
    val httpsPort: Int = 8443,
    val sslEnabled: Boolean = false,
    val httpsSelfTestPassed: Boolean = false,
    val sslError: String = "",
    val hostIp: String = "",
    val portalUrl: String = "",
    val httpsPortalUrl: String = "",
    val portalAccessUrl: String = "",
    val sessionToken: String = "",
    val tlsCertFingerprintSha256: String = "",
    val allReachableUrls: List<String> = emptyList(),
    val labeledReachableUrls: List<Pair<String, String>> = emptyList(),
    val activeClientCount: Int = 0,
    val wsClientCount: Int = 0,
    val selfTestPassed: Boolean = false,
    val lanSelfTestPassed: Boolean = false,
    val requestsServed: Int = 0,
    val sharedFilesCount: Int = 0,
    val bindError: String = "",
    val statusMessage: String = "Wi-Fi Direct Web Portal Idle"
)

data class WebClientRegistration(
    val nodeId: String,
    val callsign: String,
    val publicKeyBase64: String = "",
    val lat: Double? = null,
    val lng: Double? = null
)

/** [sessionKey] names the browser session that sent it. The node ID does not: a browser chooses that itself. */
data class WebSubmittedPacket(
    val packetId: String,
    val clientNodeId: String,
    val callsign: String,
    val publicKeyBase64: String,
    val threadId: String,
    val dstNodeId: String,
    val type: String,
    val text: String,
    val payload: String,
    val lat: Double?,
    val lng: Double?,
    val waypointTitle: String,
    val waypointType: String,
    val waypointLat: Double?,
    val waypointLng: Double?,
    val sessionKey: String = ""
)

/** Text the page sealed with a team key. Posted to Everyone, nothing would open it. */
private val SEALED_CHANNEL_TEXT = Regex("PM[23]:[A-Za-z0-9+/=]+")

/**
 * What the portal takes from a browser. What it does not take would be published, or go out in clear, so it is
 * refused and the page is told. A private or group chat is taken only as words the phone encrypts itself.
 */
fun portalTakes(p: WebSubmittedPacket): Boolean {
    val toAll = p.dstNodeId.isBlank() || p.dstNodeId.equals("ALL", true) || p.dstNodeId.equals("BROADCAST", true)
    val everyone = toAll && p.threadId == "channel_primary"
    return when (val type = p.type.uppercase()) {
        "CHAT" -> (everyone && !SEALED_CHANNEL_TEXT.matches(p.payload)) || p.threadId.startsWith("dm_") || p.threadId.startsWith("group_") ||
            (p.threadId == "channel_encrypted" && (toAll || p.dstNodeId == "ENC_TACNET"))
        "WAYPOINT", "QUICK_STATUS", "CALL_SPEAK", "REACTION" -> everyone
        // The walkie-talkie is for everyone, whatever the page says.
        "VOICE_PTT", "VOICE" -> true
        // A receipt names a message and a hello says the guest is there: neither carries any words.
        "CHAT_ACK", "CHAT_READ", "HEARTBEAT" -> true
        // A guest has no private calls: a ring is declined, the rest is dropped. None of it is passed on.
        "CALL_RING", "CALL_ACCEPT", "CALL_DECLINE", "CALL_END", "CALL_AUDIO", "WEBRTC_OFFER", "WEBRTC_ANSWER", "WEBRTC_ICE" -> true
        else -> PeerKeyPolicy.isSosFamily(type)
    }
}

/**
 * Pure-Kotlin/Java Embedded HTTP/1.1 + HTTPS SSL + SSE Web Server for PulseMesh.
 * - Binds wildcard dual-stack ServerSocket exclusively on Dispatchers.IO (never on Main Thread).
 * - Automatically detects dynamic Android 11-16 SoftAP / Wi-Fi Direct gateway IPs (p2p*, ap*, swlan*, softap*, wlan1/2)
 *   while strictly filtering out unreachable cellular (rmnet/ccmni) and VPN (tun) interfaces.
 * - Holds a Wi-Fi High-Performance / Low-Latency lock so incoming browser TCP connections never stall.
 * - Bridges Chat, E2EE DMs, Offline Map Tiles, Shared Waypoints, SOS, PTT Voice, and full 1-on-1 Voice Calls.
 */
class PulseMeshWebServer(
    private val context: Context,
    private val scope: CoroutineScope,
    private val buildInfoJson: (portalUrl: String, webClientCount: Int) -> JSONObject,
    private val buildStateJson: (clientNodeId: String) -> JSONObject,
    private val onClientRegistered: (WebClientRegistration) -> Unit,
    private val onWebPacketSubmitted: (WebSubmittedPacket) -> Unit,
    private val canFetchOnlineTiles: () -> Boolean = { false },
    /** False for an ID that belongs to this phone or to somebody known by radio. */
    private val mayClaimId: (nodeId: String, publicKeyBase64: String) -> Boolean = { _, _ -> true }
) {
    companion object {
        private val PREFERRED_PORTS = intArrayOf(8080, 8081, 8082, 8083, 8084, 8085, 8888, 9090)
        private val PREFERRED_HTTPS_PORTS = intArrayOf(8443, 8444, 8445, 8446, 9443)
        private const val MAX_POST_BODY_BYTES = 512 * 1024 // 512 KB cap for JSON API
        private const val MAX_FILE_UPLOAD_BYTES = 5 * 1024 * 1024 // 5 MB cap for offline file transfer
        private const val CLIENT_STALE_MS = 90_000L
        private const val WS_MAGIC_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
        private val TILE_PATH_REGEX = Regex("^/api/tiles/(\\d{1,2})/(\\d+)/(\\d+)\\.png$")
        private val EXCLUDED_IFACE_PREFIXES = listOf(
            "rmnet", "r_rmnet", "ccmni", "tun", "tap", "ppp", "dummy", "lo", "epdg", "iwlan", "v4-rmnet", "clat"
        )

        /** RFC 6455 Sec-WebSocket-Accept derivation (API 24+ and JVM safe). */
        fun computeWebSocketAcceptKey(secWebSocketKey: String): String {
            val sha1 = java.security.MessageDigest.getInstance("SHA-1")
                .digest((secWebSocketKey.trim() + WS_MAGIC_GUID).toByteArray(Charsets.US_ASCII))
            return encodeBase64Standard(sha1)
        }

        private fun encodeBase64Standard(data: ByteArray): String {
            val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
            val out = StringBuilder(((data.size + 2) / 3) * 4)
            var i = 0
            while (i < data.size) {
                val b0 = data[i].toInt() and 0xFF
                val has1 = i + 1 < data.size
                val has2 = i + 2 < data.size
                val b1 = if (has1) data[i + 1].toInt() and 0xFF else 0
                val b2 = if (has2) data[i + 2].toInt() and 0xFF else 0
                out.append(alphabet[b0 ushr 2])
                out.append(alphabet[((b0 and 0x03) shl 4) or (b1 ushr 4)])
                out.append(if (has1) alphabet[((b1 and 0x0F) shl 2) or (b2 ushr 6)] else '=')
                out.append(if (has2) alphabet[b2 and 0x3F] else '=')
                i += 3
            }
            return out.toString()
        }
    }

    private val _status = MutableStateFlow(WebPortalStatus())
    val status: StateFlow<WebPortalStatus> = _status.asStateFlow()

    private val running = AtomicBoolean(false)
    private val starting = AtomicBoolean(false)
    private val selfTestPassed = AtomicBoolean(false)
    private val httpsSelfTestPassed = AtomicBoolean(false)
    private val lanSelfTestPassed = AtomicBoolean(false)
    private val requestsServed = AtomicInteger(0)
    @Volatile
    private var lastBindError: String = ""
    @Volatile
    private var lastSslError: String = ""
    @Volatile
    private var sslSanSignature: String = ""
    @Volatile
    private var serverSocket: ServerSocket? = null
    @Volatile
    private var sslServerSocket: ServerSocket? = null
    @Volatile
    private var boundPort: Int = 8080
    @Volatile
    private var boundHttpsPort: Int = 8443
    @Volatile
    private var preferredHostIp: String = ""

    private var startJob: Job? = null
    @Volatile
    private var acceptThread: Thread? = null
    @Volatile
    private var sslAcceptThread: Thread? = null
    private var maintenanceJob: Job? = null
    private val sharedFilesIndex = CopyOnWriteArrayList<com.kostadinosk.pulsemesh.model.SharedMeshFile>()
    private val sharedFilesDir: File by lazy {
        File(context.filesDir, "pulsemesh_shared_files").apply { mkdirs() }
    }
    private val workerExecutor = Executors.newCachedThreadPool { runnable ->
        Thread(runnable, "PulseMesh-HTTP-Worker").apply {
            isDaemon = true
        }
    }

    private data class CallSignalRecord(
        val seq: Long,
        val type: String,
        val srcNodeId: String,
        val srcCallsign: String,
        val dstNodeId: String,
        val payload: String,
        val timestamp: Long
    )

    private val callSignalSeq = AtomicLong(0L)
    private val recentCallSignals = CopyOnWriteArrayList<CallSignalRecord>()

    private val activeClients = ConcurrentHashMap<String, Long>()
    private val sseStreams = CopyOnWriteArrayList<SseConnection>()
    private val wsConnections = CopyOnWriteArrayList<WsConnection>()
    private val secureRandom = java.security.SecureRandom()
    @Volatile
    private var sessionToken: String = ""
    private val clientTokenBindings = ConcurrentHashMap<String, String>()

    fun getCurrentSessionToken(): String = sessionToken

    private fun generateRandomToken(): String {
        val raw = ByteArray(32)
        secureRandom.nextBytes(raw)
        return android.util.Base64.encodeToString(
            raw,
            android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING
        )
    }

    private fun constantTimeEquals(a: String, b: String): Boolean {
        if (a.isEmpty() || b.isEmpty()) return false
        return java.security.MessageDigest.isEqual(
            a.toByteArray(Charsets.UTF_8),
            b.toByteArray(Charsets.UTF_8)
        )
    }

    private data class RequestAuth(
        val authenticated: Boolean,
        val boundClientNodeId: String = "",
        val isBootstrapToken: Boolean = false
    )

    private fun extractBearerOrHeaderToken(headers: Map<String, String>): String {
        val authHeader = headers["authorization"].orEmpty().trim()
        if (authHeader.startsWith("Bearer ", ignoreCase = true)) {
            return authHeader.substring(7).trim()
        }
        return headers["x-pulsemesh-token"].orEmpty().trim()
    }

    /** Which guest took which ID: the hash of its secret, kept until a wipe. */
    private fun guestPrefs() = context.getSharedPreferences("pm_portal_guests", Context.MODE_PRIVATE)

    /** True if a guest took this ID here. */
    fun isGuestId(nodeId: String): Boolean = guestPrefs().contains(PeerKeyPolicy.idHex(nodeId))

    /** For the emergency wipe: the list has file names and senders. */
    fun forgetSharedFiles() = sharedFilesIndex.clear()

    fun forgetGuests() {
        clientTokenBindings.clear()
        guestPrefs().edit().clear().commit()
    }

    /**
     * The client token of the guest that may use the ID in [registration], or null. The first to ask gets the ID and
     * the token; later the token, sent as "guestSecret", is needed. Everybody at the hotspot has the join token.
     */
    @Synchronized
    private fun claimGuestId(registration: JSONObject): String? {
        val nodeId = registration.optString("nodeId").trim()
        val id = PeerKeyPolicy.idHex(nodeId)
        val offered = registration.optString("guestSecret").trim()
        val known = guestPrefs().getString(id, null)
        val token = if (known == null) {
            if (!mayClaimId(nodeId, registration.optString("publicKeyBase64"))) return null
            generateRandomToken().also { guestPrefs().edit().putString(id, hashOf(it)).apply() }
        } else {
            offered.takeIf { it.isNotEmpty() && constantTimeEquals(hashOf(it), known) } ?: return null
        }
        clientTokenBindings[token] = nodeId
        return token
    }

    private fun hashOf(secret: String): String = java.security.MessageDigest.getInstance("SHA-256")
        .digest(secret.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    private fun authenticateToken(candidate: String): RequestAuth {
        val clean = candidate.trim()
        if (clean.isEmpty()) return RequestAuth(authenticated = false)
        for ((tok, boundNodeId) in clientTokenBindings) {
            if (constantTimeEquals(clean, tok)) {
                return RequestAuth(authenticated = true, boundClientNodeId = boundNodeId, isBootstrapToken = false)
            }
        }
        val activeSessionTok = sessionToken
        if (activeSessionTok.isNotEmpty() && constantTimeEquals(clean, activeSessionTok)) {
            return RequestAuth(authenticated = true, boundClientNodeId = "", isBootstrapToken = true)
        }
        return RequestAuth(authenticated = false)
    }

    private fun isAllowedPortalOrigin(origin: String?): Boolean {
        val clean = origin?.trim().orEmpty()
        if (clean.isEmpty()) return false
        val allowedHosts = LinkedHashSet<String>().apply {
            add("127.0.0.1")
            add("localhost")
            add("pulsemesh.local")
            val hostIp = _status.value.hostIp.trim()
            if (hostIp.isNotEmpty()) add(hostIp)
            for ((ip, _) in resolveRankedLabeledIpv4s()) {
                if (ip.isNotBlank()) add(ip)
            }
        }
        val httpPort = boundPort
        val httpsPort = boundHttpsPort
        for (h in allowedHosts) {
            if (clean == "http://$h:$httpPort" || clean == "https://$h:$httpsPort") {
                return true
            }
            if ((httpPort == 80 && clean == "http://$h") || (httpsPort == 443 && clean == "https://$h")) {
                return true
            }
        }
        return false
    }

    private var nsdManager: NsdManager? = null
    private var nsdRegistrationListener: NsdManager.RegistrationListener? = null
    private var wifiLock: WifiManager.WifiLock? = null

    private val cachedHtmlBytes: ByteArray by lazy {
        runCatching {
            context.assets.open("pulsemesh_web.html").use { it.readBytes() }
        }.getOrElse {
            "<html><body><h1>PulseMesh Web Portal Asset Missing</h1></body></html>".toByteArray(Charsets.UTF_8)
        }
    }

    private val cachedHtmlGzipBytes: ByteArray by lazy {
        runCatching {
            val baos = ByteArrayOutputStream()
            GZIPOutputStream(baos).use { gz -> gz.write(cachedHtmlBytes) }
            baos.toByteArray()
        }.getOrElse { ByteArray(0) }
    }

    private val cachedIconBytes: ByteArray by lazy {
        runCatching {
            context.assets.open("pulsemesh_icon.png").use { it.readBytes() }
        }.getOrElse { ByteArray(0) }
    }

    private val cachedManifestBytes: ByteArray by lazy {
        runCatching {
            context.assets.open("manifest.json").use { it.readBytes() }
                .toString(Charsets.UTF_8)
                .replace("../assets/pulsemesh-logo.png", "/api/icon.png")
                .toByteArray(Charsets.UTF_8)
        }.getOrElse {
            """{"name":"PulseMesh","short_name":"PulseMesh","display":"standalone","start_url":"/"}""".toByteArray(Charsets.UTF_8)
        }
    }

    private val cachedSwBytes: ByteArray by lazy {
        runCatching {
            context.assets.open("sw.js").use { it.readBytes() }
        }.getOrElse { ByteArray(0) }
    }

    private data class SseConnection(
        val socket: Socket,
        val output: OutputStream,
        val clientNodeId: String
    )

    private class WsConnection(
        val socket: Socket,
        val output: OutputStream,
        @Volatile var clientNodeId: String,
        /** The client token of this session, or a key of this connection's own. See [WebSubmittedPacket.sessionKey]. */
        @Volatile var sessionKey: String = "ws-" + java.util.UUID.randomUUID(),
        @Volatile var authenticated: Boolean = false
    )

    fun start(hostIpHint: String = "") {
        if (hostIpHint.isNotBlank()) {
            preferredHostIp = hostIpHint.trim()
        }
        if (running.get() && serverSocket?.isClosed == false) {
            scope.launch(Dispatchers.IO) {
                refreshPortalUrl()
                runSelfTestsAsync()
            }
            return
        }
        if (running.get() && serverSocket?.isClosed != false) {
            running.set(false)
        }
        if (!starting.compareAndSet(false, true)) return

        _status.value = _status.value.copy(
            statusMessage = "Starting Local Hotspot Web Server..."
        )

        startJob?.cancel()
        startJob = scope.launch(Dispatchers.IO) {
            try {
                lastBindError = ""
                val ss = openServerSocket()
                if (ss == null) {
                    _status.value = WebPortalStatus(
                        isRunning = false,
                        bindError = lastBindError.ifBlank { "All ports 8080-9090 unavailable" },
                        statusMessage = "Web Portal failed to bind: ${lastBindError.ifBlank { "ports 8080-9090 busy" }}"
                    )
                    return@launch
                }

                serverSocket = ss
                boundPort = ss.localPort
                sessionToken = generateRandomToken()
                clientTokenBindings.clear()
                running.set(true)
                selfTestPassed.set(false)
                lanSelfTestPassed.set(false)
                requestsServed.set(0)
                acquireWifiLock()
                refreshPortalUrl()
                registerNsdService(boundPort)

                // Dedicated daemon Thread for accept() so coroutine/IO saturation never stalls incoming browser sockets
                runCatching { acceptThread?.interrupt() }
                acceptThread = Thread({
                    while (running.get() && !ss.isClosed) {
                        try {
                            val client = ss.accept()
                            runCatching {
                                client.tcpNoDelay = true
                                client.sendBufferSize = 65536
                                client.setSoLinger(true, 4)
                            }
                            workerExecutor.execute { handleClientSocket(client) }
                        } catch (_: Exception) {
                            if (!running.get() || ss.isClosed) break
                        }
                    }
                }, "PulseMesh-HTTP-Accept").apply {
                    isDaemon = true
                    priority = Thread.NORM_PRIORITY + 1
                    start()
                }

                // Dual-stack SSL/HTTPS listener (:8443) with pure-Kotlin self-signed ECDSA P-256 cert
                // Enables WebCrypto ECDH & microphone getUserMedia on iPhone Safari / Chrome over local Hotspot!
                val initialIps = resolveRankedLabeledIpv4s().map { it.first }
                ensureSslListenerBound(initialIps, refreshAfter = true)

                // Loopback + real LAN/Hotspot IP HTTP 200 self-test right after bind
                scope.launch(Dispatchers.IO) {
                    delay(180L)
                    if (!running.get()) return@launch
                    runSelfTestsAsync()
                }

                // Rapid IP probe bursts while Android brings up SoftAP / Wi-Fi Direct IPv4 addresses, then steady 3s poll
                maintenanceJob?.cancel()
                maintenanceJob = scope.launch(Dispatchers.IO) {
                    val quickProbes = longArrayOf(400L, 1000L, 1800L, 3000L)
                    for (ms in quickProbes) {
                        delay(ms)
                        if (!isActive || !running.get()) return@launch
                        refreshPortalUrl()
                        if (!lanSelfTestPassed.get()) {
                            runSelfTestsAsync()
                        }
                    }
                    var tick = 0
                    while (isActive && running.get()) {
                        delay(3_000L)
                        tick++
                        refreshPortalUrl()
                        if (!selfTestPassed.get() || (!lanSelfTestPassed.get() && tick % 3 == 0)) {
                            runSelfTestsAsync()
                        }
                        if (tick % 5 == 0) {
                            pruneStaleClients()
                            sendSseKeepAlive()
                        }
                    }
                }
            } finally {
                starting.set(false)
            }
        }
    }

    private fun runSelfTestsAsync() {
        if (!running.get()) return
        val port = boundPort
        val loopOk = runHttpSelfTest("127.0.0.1", port)
        selfTestPassed.set(loopOk)
        val httpsOk = if (sslServerSocket?.isClosed == false) {
            runHttpsSelfTest("127.0.0.1", boundHttpsPort)
        } else false
        httpsSelfTestPassed.set(httpsOk)
        val bestIp = _status.value.hostIp
        val lanOk = if (bestIp.isNotBlank() && bestIp != "127.0.0.1") {
            runHttpSelfTest(bestIp, port)
        } else false
        lanSelfTestPassed.set(lanOk)
        refreshPortalUrl()
    }

    fun updateHostIpHint(hostIpHint: String) {
        if (hostIpHint.isNotBlank()) {
            preferredHostIp = hostIpHint.trim()
            if (running.get()) {
                scope.launch(Dispatchers.IO) {
                    refreshPortalUrl()
                    runSelfTestsAsync()
                }
            }
        }
    }

    fun stop() {
        startJob?.cancel()
        startJob = null
        starting.set(false)
        if (!running.getAndSet(false)) {
            releaseWifiLock()
            return
        }
        runCatching { serverSocket?.close() }
        serverSocket = null
        runCatching { sslServerSocket?.close() }
        sslServerSocket = null
        runCatching { acceptThread?.interrupt() }
        acceptThread = null
        runCatching { sslAcceptThread?.interrupt() }
        sslAcceptThread = null
        maintenanceJob?.cancel()
        maintenanceJob = null
        unregisterNsdService()
        releaseWifiLock()
        for (sse in sseStreams) {
            runCatching { sse.socket.close() }
        }
        sseStreams.clear()
        for (ws in wsConnections) {
            runCatching { ws.socket.close() }
        }
        wsConnections.clear()
        activeClients.clear()
        clientTokenBindings.clear()
        sessionToken = ""
        recentCallSignals.clear()
        sslSanSignature = ""
        httpsSelfTestPassed.set(false)
        lastSslError = ""
        _status.value = WebPortalStatus(
            isRunning = false,
            port = boundPort,
            statusMessage = "Wi-Fi Direct Web Portal Stopped"
        )
    }

    fun isRunning(): Boolean = running.get() && serverSocket?.isClosed == false

    fun notifyStateChanged() {
        if (!running.get()) return
        if (sseStreams.isNotEmpty()) {
            val frame = "data: {\"event\":\"refresh\"}\n\n".toByteArray(Charsets.UTF_8)
            broadcastSseBytes(frame)
        }
        if (wsConnections.isNotEmpty()) {
            broadcastWsText("""{"event":"refresh"}""")
        }
    }

    fun notifyVoiceFrame(srcNodeId: String, srcCallsign: String, payloadBase64: String, isCallAudio: Boolean = false) {
        SendProbe.note(SendProbe.Link.GUESTS, "$srcNodeId $payloadBase64")
        if (!running.get() || (sseStreams.isEmpty() && wsConnections.isEmpty()) || payloadBase64.isBlank()) return
        val json = JSONObject().apply {
            put("event", "voice")
            put("srcNodeId", srcNodeId)
            put("srcCallsign", srcCallsign)
            put("payload", payloadBase64)
            put("isCallAudio", isCallAudio)
        }.toString()
        if (sseStreams.isNotEmpty()) {
            broadcastSseBytes("data: $json\n\n".toByteArray(Charsets.UTF_8))
        }
        if (wsConnections.isNotEmpty()) {
            broadcastWsText(json)
        }
    }

    fun notifyCallSignal(type: String, srcNodeId: String, srcCallsign: String, dstNodeId: String, payload: String = "") {
        SendProbe.note(SendProbe.Link.GUESTS, "$type $dstNodeId $payload")
        val seq = callSignalSeq.incrementAndGet()
        val nowMs = System.currentTimeMillis()
        recentCallSignals.add(
            CallSignalRecord(
                seq = seq,
                type = type,
                srcNodeId = srcNodeId,
                srcCallsign = srcCallsign,
                dstNodeId = dstNodeId,
                payload = payload,
                timestamp = nowMs
            )
        )
        while (recentCallSignals.size > 20) {
            runCatching { recentCallSignals.removeAt(0) }
        }
        if (!running.get()) return
        if (sseStreams.isNotEmpty() || wsConnections.isNotEmpty()) {
            val json = JSONObject().apply {
                put("event", "call")
                put("seq", seq)
                put("type", type)
                put("srcNodeId", srcNodeId)
                put("srcCallsign", srcCallsign)
                put("dstNodeId", dstNodeId)
                put("payload", payload)
                put("timestamp", nowMs)
            }.toString()
            if (sseStreams.isNotEmpty()) {
                broadcastSseBytes("data: $json\n\n".toByteArray(Charsets.UTF_8))
            }
            if (wsConnections.isNotEmpty()) {
                broadcastWsText(json)
            }
        }
        notifyStateChanged()
    }

    fun getRecentCallSignalsJson(): org.json.JSONArray {
        val arr = org.json.JSONArray()
        val cutoff = System.currentTimeMillis() - 35_000L
        for (sig in recentCallSignals) {
            if (sig.timestamp < cutoff) continue
            arr.put(
                JSONObject().apply {
                    put("seq", sig.seq)
                    put("type", sig.type)
                    put("srcNodeId", sig.srcNodeId)
                    put("srcCallsign", sig.srcCallsign)
                    put("dstNodeId", sig.dstNodeId)
                    put("payload", sig.payload)
                    put("timestamp", sig.timestamp)
                }
            )
        }
        return arr
    }

    @Synchronized
    private fun ensureSslListenerBound(extraIps: List<String>, refreshAfter: Boolean = false) {
        val sortedSig = extraIps.distinct().sorted().joinToString(",")
        if (sslServerSocket?.isClosed == false && sslSanSignature == sortedSig) {
            return
        }
        val (sslFactory, factoryErr) = LocalSelfSignedTlsFactory.createSslServerSocketFactory(context, extraIps)
        if (sslFactory == null) {
            lastSslError = factoryErr.ifBlank { "SSL factory initialization failed" }
            if (refreshAfter) refreshPortalUrl()
            return
        }
        if (sslServerSocket?.isClosed == false && sslSanSignature.isNotBlank() && sslSanSignature != sortedSig) {
            // Re-bind only when new Hotspot/LAN IPs appear so SAN matches the live AP gateway
            runCatching { sslServerSocket?.close() }
            sslServerSocket = null
            runCatching { sslAcceptThread?.interrupt() }
            sslAcceptThread = null
        }
        val ipv4Any = runCatching { InetAddress.getByName(com.kostadinosk.pulsemesh.util.NetworkGuard.serverBindHost()) }.getOrNull()
        var boundSock: ServerSocket? = null
        for (port in PREFERRED_HTTPS_PORTS) {
            val sock = try {
                val ss = sslFactory.createServerSocket()
                ss.reuseAddress = true
                if (ipv4Any != null) {
                    ss.bind(InetSocketAddress(ipv4Any, port), 64)
                } else {
                    ss.bind(InetSocketAddress(port), 64)
                }
                if (ss is javax.net.ssl.SSLServerSocket) {
                    val supported = ss.supportedProtocols.toSet()
                    val preferred = listOf("TLSv1.3", "TLSv1.2").filter { it in supported }.toTypedArray()
                    if (preferred.isNotEmpty()) ss.enabledProtocols = preferred
                }
                ss
            } catch (e: Exception) {
                lastSslError = "${e.javaClass.simpleName}: ${e.message}"
                null
            }
            if (sock != null) {
                boundSock = sock
                break
            }
        }
        if (boundSock == null) {
            if (lastSslError.isBlank()) lastSslError = "All HTTPS ports 8443-9443 busy"
            if (refreshAfter) refreshPortalUrl()
            return
        }
        lastSslError = ""
        sslSanSignature = sortedSig
        sslServerSocket = boundSock
        boundHttpsPort = boundSock.localPort
        sslAcceptThread = Thread({
            while (running.get() && !boundSock.isClosed) {
                try {
                    val tlsClient = boundSock.accept()
                    runCatching {
                        tlsClient.tcpNoDelay = true
                        tlsClient.sendBufferSize = 65536
                        tlsClient.setSoLinger(true, 4)
                    }
                    workerExecutor.execute { handleClientSocket(tlsClient) }
                } catch (_: Exception) {
                    if (!running.get() || boundSock.isClosed) break
                }
            }
        }, "PulseMesh-HTTPS-Accept").apply {
            isDaemon = true
            priority = Thread.NORM_PRIORITY + 1
            start()
        }
        if (refreshAfter) refreshPortalUrl()
    }

    fun listSharedFiles(): List<com.kostadinosk.pulsemesh.model.SharedMeshFile> = sharedFilesIndex.toList()

    fun addLocalSharedFile(fileName: String, bytes: ByteArray, sender: String): com.kostadinosk.pulsemesh.model.SharedMeshFile? {
        if (bytes.isEmpty() || bytes.size > MAX_FILE_UPLOAD_BYTES) return null
        val safeName = fileName.trim().replace(Regex("[^a-zA-Z0-9._ -]"), "_").take(80).ifBlank { "shared_file.bin" }
        val fileId = "f_${System.currentTimeMillis()}_${(bytes.hashCode() and 0xFFFF).toString(16)}"
        val sha256 = runCatching {
            java.security.MessageDigest.getInstance("SHA-256")
                .digest(bytes)
                .joinToString("") { "%02x".format(it) }
        }.getOrDefault("")
        val dest = File(sharedFilesDir, fileId)
        return runCatching {
            dest.writeBytes(bytes)
            val meta = com.kostadinosk.pulsemesh.model.SharedMeshFile(
                id = fileId,
                name = safeName,
                sizeBytes = bytes.size.toLong(),
                sha256 = sha256,
                sender = sender.ifBlank { "Host" },
                timestamp = System.currentTimeMillis()
            )
            sharedFilesIndex.add(0, meta)
            while (sharedFilesIndex.size > 30) {
                val removed = sharedFilesIndex.removeAt(sharedFilesIndex.lastIndex)
                runCatching { File(sharedFilesDir, removed.id).delete() }
            }
            refreshPortalUrl()
            notifyStateChanged()
            meta
        }.getOrNull()
    }

    fun deleteSharedFile(fileId: String): Boolean {
        val removed = sharedFilesIndex.removeIf { it.id == fileId }
        runCatching { File(sharedFilesDir, fileId).delete() }
        if (removed) {
            refreshPortalUrl()
            notifyStateChanged()
        }
        return removed
    }

    private fun openServerSocket(): ServerSocket? {
        val ipv4Any = runCatching { InetAddress.getByName(com.kostadinosk.pulsemesh.util.NetworkGuard.serverBindHost()) }.getOrNull()
        for (port in PREFERRED_PORTS) {
            val sock = try {
                ServerSocket().apply {
                    reuseAddress = true
                    if (ipv4Any != null) {
                        bind(InetSocketAddress(ipv4Any, port), 64)
                    } else {
                        bind(InetSocketAddress(InetAddress.getByName(com.kostadinosk.pulsemesh.util.NetworkGuard.serverBindHost()), port), 64)
                    }
                }
            } catch (e: Exception) {
                lastBindError = e.message ?: e.javaClass.simpleName
                try {
                    ServerSocket().apply {
                        reuseAddress = true
                        bind(InetSocketAddress(InetAddress.getByName(com.kostadinosk.pulsemesh.util.NetworkGuard.serverBindHost()), port), 64)
                    }
                } catch (e2: Exception) {
                    lastBindError = e2.message ?: e2.javaClass.simpleName
                    null
                }
            }
            if (sock != null) return sock
        }
        return null
    }

    private fun runHttpsSelfTest(host: String, port: Int): Boolean {
        if (host != "127.0.0.1" && host != "localhost") return false
        return runCatching {
            val leafDer = LocalSelfSignedTlsFactory.getLeafCertificateDer(context)
                ?: return@runCatching false
            val certFactory = java.security.cert.CertificateFactory.getInstance("X.509")
            val pinnedCert = certFactory.generateCertificate(java.io.ByteArrayInputStream(leafDer))
            val trustStore = java.security.KeyStore.getInstance(java.security.KeyStore.getDefaultType()).apply {
                load(null, null)
                setCertificateEntry("pulsemesh-local-leaf", pinnedCert)
            }
            val tmf = javax.net.ssl.TrustManagerFactory.getInstance(
                javax.net.ssl.TrustManagerFactory.getDefaultAlgorithm()
            ).apply {
                init(trustStore)
            }
            val sslCtx = javax.net.ssl.SSLContext.getInstance("TLS").apply {
                init(null, tmf.trustManagers, java.security.SecureRandom())
            }
            com.kostadinosk.pulsemesh.util.NetworkGuard.requireNonLoopback(host)
            val url = java.net.URL("https://$host:$port/api/info")
            val conn = (url.openConnection() as javax.net.ssl.HttpsURLConnection).apply {
                sslSocketFactory = sslCtx.socketFactory
                hostnameVerifier = javax.net.ssl.HostnameVerifier { hostname, _ ->
                    hostname == "127.0.0.1" || hostname == "localhost"
                }
                connectTimeout = 1800
                readTimeout = 1800
                requestMethod = "GET"
            }
            try {
                val code = conn.responseCode
                val body = if (code in 200..299) conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) } else ""
                code == 200 && body.contains("pulsemeshHost")
            } finally {
                runCatching { conn.disconnect() }
            }
        }.getOrDefault(false)
    }

    private fun runHttpSelfTest(host: String, port: Int): Boolean {
        return runCatching {
            com.kostadinosk.pulsemesh.util.NetworkGuard.requireNonLoopback(host)
            val url = java.net.URL("http://$host:$port/api/info")
            val conn = (url.openConnection() as java.net.HttpURLConnection).apply {
                connectTimeout = 1500
                readTimeout = 1500
                requestMethod = "GET"
            }
            try {
                val code = conn.responseCode
                val body = if (code in 200..299) conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) } else ""
                code == 200 && body.contains("pulsemeshHost")
            } finally {
                runCatching { conn.disconnect() }
            }
        }.getOrDefault(false)
    }

    private fun acquireWifiLock() {
        runCatching {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return
            if (wifiLock == null) {
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    @Suppress("DEPRECATION")
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wifiLock = wm.createWifiLock(mode, "PulseMesh:WebPortalLock").apply {
                    setReferenceCounted(false)
                }
            }
            if (wifiLock?.isHeld != true) wifiLock?.acquire()
        }
    }

    private fun releaseWifiLock() {
        runCatching {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        }
    }

    private fun refreshPortalUrl() {
        if (!running.get()) return
        val rankedLabeled = resolveRankedLabeledIpv4s()
        val liveIps = rankedLabeled.map { it.first }
        val newSanSig = liveIps.distinct().sorted().joinToString(",")
        if (liveIps.isNotEmpty() && (sslServerSocket?.isClosed != false || sslSanSignature != newSanSig)) {
            ensureSslListenerBound(liveIps, refreshAfter = false)
        }
        val bestPair = rankedLabeled.firstOrNull()
        val bestIp = bestPair?.first
            ?: preferredHostIp.ifBlank { AutoHotspotNegotiator.LOCAL_HOTSPOT_IP }
        val primaryUrl = "http://$bestIp:$boundPort"
        val sslActive = sslServerSocket?.isClosed == false
        val httpsUrl = if (sslActive) "https://$bestIp:$boundHttpsPort" else ""
        val leafFp = LocalSelfSignedTlsFactory.getLeafCertificateSha256Fingerprint(context)
        val activeToken = sessionToken
        val baseAccess = if (sslActive && httpsUrl.isNotBlank()) httpsUrl else primaryUrl
        val accessUrl = if (activeToken.isNotBlank()) {
            val fpParam = if (leafFp.isNotBlank()) "&fp=${java.net.URLEncoder.encode(leafFp, "UTF-8")}" else ""
            "$baseAccess/#token=$activeToken$fpParam"
        } else {
            baseAccess
        }
        val labeledUrls = if (rankedLabeled.isNotEmpty()) {
            rankedLabeled.map { (ip, ifaceName) -> "http://$ip:$boundPort" to ifaceName }
        } else {
            listOf(primaryUrl to "fallback")
        }
        val allUrls = labeledUrls.map { it.first }
        val cur = _status.value
        val ok = selfTestPassed.get()
        val httpsOk = httpsSelfTestPassed.get()
        val lanOk = lanSelfTestPassed.get()
        val hits = requestsServed.get()
        val filesCount = sharedFilesIndex.size
        val wsCount = wsConnections.size
        if (cur.portalUrl != primaryUrl ||
            cur.httpsPortalUrl != httpsUrl ||
            cur.portalAccessUrl != accessUrl ||
            cur.sessionToken != activeToken ||
            cur.tlsCertFingerprintSha256 != leafFp ||
            cur.sslEnabled != sslActive ||
            cur.httpsSelfTestPassed != httpsOk ||
            cur.sslError != lastSslError ||
            cur.allReachableUrls != allUrls ||
            cur.labeledReachableUrls != labeledUrls ||
            cur.activeClientCount != activeClients.size ||
            cur.wsClientCount != wsCount ||
            cur.selfTestPassed != ok ||
            cur.lanSelfTestPassed != lanOk ||
            cur.requestsServed != hits ||
            cur.sharedFilesCount != filesCount ||
            !cur.isRunning
        ) {
            _status.value = WebPortalStatus(
                isRunning = true,
                port = boundPort,
                httpsPort = boundHttpsPort,
                sslEnabled = sslActive,
                httpsSelfTestPassed = httpsOk,
                sslError = lastSslError,
                hostIp = bestIp,
                portalUrl = primaryUrl,
                httpsPortalUrl = httpsUrl,
                portalAccessUrl = accessUrl,
                sessionToken = activeToken,
                tlsCertFingerprintSha256 = leafFp,
                allReachableUrls = allUrls,
                labeledReachableUrls = labeledUrls,
                activeClientCount = activeClients.size,
                wsClientCount = wsCount,
                selfTestPassed = ok,
                lanSelfTestPassed = lanOk,
                requestsServed = hits,
                sharedFilesCount = filesCount,
                bindError = "",
                statusMessage = when {
                    lanOk && sslActive && httpsOk -> "HTTP + SSL HTTPS Verified • LIVE at $httpsUrl"
                    lanOk && sslActive -> "LAN HTTP + SSL Ready • LIVE at $httpsUrl"
                    lanOk -> "LAN & Local HTTP 200 Verified • LIVE at $primaryUrl"
                    ok && sslActive -> "HTTP + SSL HTTPS Ready • LIVE at $httpsUrl"
                    ok -> "Local HTTP 200 Verified • LIVE at $primaryUrl"
                    else -> "Web Portal LIVE at $primaryUrl"
                }
            )
        }
    }

    private fun resolveRankedLabeledIpv4s(): List<Pair<String, String>> {
        val candidates = mutableListOf<Triple<Int, String, String>>()
        runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching
            while (ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val name = iface.name.lowercase()
                if (EXCLUDED_IFACE_PREFIXES.any { name.startsWith(it) }) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                        val ip = addr.hostAddress ?: continue
                        val isPrivate = ip.startsWith("192.168.") || ip.startsWith("10.") ||
                            (ip.startsWith("172.") && (ip.substringAfter("172.").substringBefore('.').toIntOrNull() in 16..31))
                        if (!isPrivate) continue
                        val (priority, label) = when {
                            name.startsWith("ap_br") || name.startsWith("ap") || name.startsWith("swlan") ||
                                name.startsWith("softap") || name.startsWith("sap") || name.startsWith("tether") ||
                                name.startsWith("br") -> 140 to "Hotspot ($name)"
                            name.startsWith("wlan") && name != "wlan0" -> 136 to "Hotspot ($name)"
                            name.startsWith("p2p") || ip == "192.168.49.1" -> 132 to "Wi-Fi Direct ($name)"
                            name.startsWith("wlan") && ip.endsWith(".1") -> 124 to "Wi-Fi AP ($name)"
                            ip.startsWith("192.168.43.") || ip.startsWith("192.168.137.") -> 122 to "Hotspot ($name)"
                            ip.endsWith(".1") -> 112 to "Gateway ($name)"
                            name.startsWith("wlan") -> 88 to "Wi-Fi ($name)"
                            name.startsWith("usb") || name.startsWith("rndis") || name.startsWith("ncm") || name.startsWith("eth") -> 75 to "LAN ($name)"
                            else -> 50 to name
                        }
                        if (priority > 0) {
                            candidates.add(Triple(priority, ip, label))
                        }
                    }
                }
            }
        }
        val seen = HashSet<String>()
        return candidates
            .sortedByDescending { it.first }
            .filter { seen.add(it.second) }
            .map { it.second to it.third }
    }

    private fun pruneStaleClients() {
        val cutoff = System.currentTimeMillis() - CLIENT_STALE_MS
        activeClients.entries.removeIf { it.value < cutoff }
    }

    private fun sendSseKeepAlive() {
        if (sseStreams.isNotEmpty()) {
            broadcastSseBytes(": keepalive\n\n".toByteArray(Charsets.UTF_8))
        }
        if (wsConnections.isNotEmpty()) {
            broadcastWsFrame(0x9, "pm".toByteArray(Charsets.UTF_8))
        }
    }

    private fun broadcastWsText(text: String) {
        broadcastWsFrame(0x1, text.toByteArray(Charsets.UTF_8))
    }

    private fun broadcastWsFrame(opcode: Int, payload: ByteArray) {
        val frame = buildWsFrameBytes(opcode, payload)
        val dead = mutableListOf<WsConnection>()
        for (conn in wsConnections) {
            if (!conn.authenticated) continue
            try {
                synchronized(conn.output) {
                    conn.output.write(frame)
                    conn.output.flush()
                }
            } catch (_: Exception) {
                dead.add(conn)
            }
        }
        for (d in dead) {
            wsConnections.remove(d)
            runCatching { d.socket.close() }
        }
        if (dead.isNotEmpty()) {
            _status.value = _status.value.copy(wsClientCount = wsConnections.size)
        }
    }

    private fun sendWsFrame(conn: WsConnection, opcode: Int, payload: ByteArray) {
        val frame = buildWsFrameBytes(opcode, payload)
        synchronized(conn.output) {
            conn.output.write(frame)
            conn.output.flush()
        }
    }

    private fun buildWsFrameBytes(opcode: Int, payload: ByteArray): ByteArray {
        val len = payload.size
        val headerSize = when {
            len <= 125 -> 2
            len <= 65535 -> 4
            else -> 10
        }
        val frame = ByteArray(headerSize + len)
        frame[0] = (0x80 or (opcode and 0x0F)).toByte() // FIN=1, RSV=0, opcode
        when {
            len <= 125 -> {
                frame[1] = len.toByte()
            }
            len <= 65535 -> {
                frame[1] = 126.toByte()
                frame[2] = ((len ushr 8) and 0xFF).toByte()
                frame[3] = (len and 0xFF).toByte()
            }
            else -> {
                frame[1] = 127.toByte()
                val l64 = len.toLong()
                for (i in 0..7) {
                    frame[2 + i] = ((l64 ushr ((7 - i) * 8)) and 0xFFL).toByte()
                }
            }
        }
        if (len > 0) {
            System.arraycopy(payload, 0, frame, headerSize, len)
        }
        return frame
    }

    private fun handleRegisterJson(obj: JSONObject): String {
        val nodeId = obj.optString("nodeId").trim()
        val callsign = obj.optString("callsign").trim().ifBlank { "WebNode" }
        if (nodeId.isNotBlank()) {
            activeClients[nodeId] = System.currentTimeMillis()
            _status.value = _status.value.copy(activeClientCount = activeClients.size)
            onClientRegistered(
                WebClientRegistration(
                    nodeId = nodeId,
                    callsign = callsign,
                    publicKeyBase64 = obj.optString("publicKeyBase64", ""),
                    lat = if (obj.has("lat") && !obj.isNull("lat")) obj.optDouble("lat") else null,
                    lng = if (obj.has("lng") && !obj.isNull("lng")) obj.optDouble("lng") else null
                )
            )
            notifyStateChanged()
        }
        return nodeId
    }

    /** An SOS and its end are taken from everybody at the hotspot, also from a guest whose ID was refused. */
    private fun isCallForHelp(obj: JSONObject) = PeerKeyPolicy.isSosFamily(obj.optString("type").uppercase())

    /** Null: refused, see [portalTakes]. */
    private fun handleSendJson(obj: JSONObject, boundClientNodeId: String, sessionKey: String): WebSubmittedPacket? {
        val authoritativeClientId = boundClientNodeId.trim()
        require(authoritativeClientId.isNotBlank() || isCallForHelp(obj)) { "Authenticated session must be bound to a clientNodeId" }
        if (authoritativeClientId.isNotBlank()) activeClients[authoritativeClientId] = System.currentTimeMillis()
        val submitted = WebSubmittedPacket(
            packetId = obj.optString("packetId").ifBlank { "web_${System.currentTimeMillis()}" },
            clientNodeId = authoritativeClientId,
            // Without an ID every guest has the join token, so the page's own key tells them apart.
            sessionKey = if (authoritativeClientId.isNotBlank()) sessionKey
                else "join|" + obj.optString("sosKey").ifBlank { obj.optString("srcNodeId") },
            // The page names the sender "srcCallsign".
            callsign = obj.optString("callsign").ifBlank { obj.optString("srcCallsign") }.ifBlank { "WebNode" },
            publicKeyBase64 = obj.optString("publicKeyBase64", ""),
            threadId = obj.optString("threadId", "channel_primary"),
            dstNodeId = obj.optString("dstNodeId", ""),
            type = obj.optString("type", "CHAT").uppercase(),
            text = obj.optString("text", ""),
            payload = obj.optString("payload", ""),
            lat = if (obj.has("lat") && !obj.isNull("lat")) obj.optDouble("lat") else null,
            lng = if (obj.has("lng") && !obj.isNull("lng")) obj.optDouble("lng") else null,
            waypointTitle = obj.optString("waypointTitle", ""),
            waypointType = obj.optString("waypointType", "RALLY"),
            waypointLat = if (obj.has("waypointLat") && !obj.isNull("waypointLat")) obj.optDouble("waypointLat") else null,
            waypointLng = if (obj.has("waypointLng") && !obj.isNull("waypointLng")) obj.optDouble("waypointLng") else null
        )
        if (!portalTakes(submitted)) return null
        onWebPacketSubmitted(submitted)
        when (submitted.type) {
            "VOICE_PTT", "VOICE" -> notifyVoiceFrame(submitted.clientNodeId, submitted.callsign, submitted.payload)
            // Guests have no private calls, so nobody hears of these.
            "CALL_AUDIO", "CALL_RING", "CALL_ACCEPT", "CALL_DECLINE", "CALL_END", "WEBRTC_OFFER", "WEBRTC_ANSWER", "WEBRTC_ICE" -> Unit
            else -> notifyStateChanged()
        }
        return submitted
    }

    private fun serveWebSocketLoop(conn: WsConnection, input: BufferedInputStream) {
        val fragBuffer = ByteArrayOutputStream()
        var fragOpcode = 0
        try {
            while (running.get() && !conn.socket.isClosed) {
                val b0 = input.read()
                if (b0 == -1) break
                val b1 = input.read()
                if (b1 == -1) break

                val fin = (b0 and 0x80) != 0
                val opcode = b0 and 0x0F
                val masked = (b1 and 0x80) != 0
                var payloadLen = (b1 and 0x7F).toLong()
                if (payloadLen == 126L) {
                    val hi = input.read()
                    val lo = input.read()
                    if (hi == -1 || lo == -1) break
                    payloadLen = ((hi shl 8) or lo).toLong()
                } else if (payloadLen == 127L) {
                    var l64 = 0L
                    var eof = false
                    for (i in 0..7) {
                        val b = input.read()
                        if (b == -1) {
                            eof = true
                            break
                        }
                        l64 = (l64 shl 8) or b.toLong()
                    }
                    if (eof) break
                    payloadLen = l64
                }
                if (payloadLen < 0 || payloadLen > MAX_POST_BODY_BYTES) {
                    runCatching { sendWsFrame(conn, 0x8, byteArrayOf(0x03, 0xF1.toByte())) } // 1009 Too Big
                    break
                }
                val maskKey = if (masked) {
                    val m = readExactBytes(input, 4)
                    if (m.size < 4) break
                    m
                } else null

                val payload = if (payloadLen > 0L) {
                    val raw = readExactBytes(input, payloadLen.toInt())
                    if (raw.size < payloadLen.toInt()) break
                    if (maskKey != null) {
                        for (i in raw.indices) {
                            raw[i] = (raw[i].toInt() xor maskKey[i and 3].toInt()).toByte()
                        }
                    }
                    raw
                } else {
                    ByteArray(0)
                }

                when (opcode) {
                    0x8 -> { // Close
                        runCatching { sendWsFrame(conn, 0x8, ByteArray(0)) }
                        break
                    }
                    0x9 -> { // Ping -> Pong
                        if (conn.clientNodeId.isNotBlank()) {
                            activeClients[conn.clientNodeId] = System.currentTimeMillis()
                        }
                        runCatching { sendWsFrame(conn, 0xA, payload) }
                    }
                    0xA -> { // Pong
                        if (conn.clientNodeId.isNotBlank()) {
                            activeClients[conn.clientNodeId] = System.currentTimeMillis()
                        }
                    }
                    0x1, 0x2, 0x0 -> {
                        if (opcode != 0x0) {
                            fragBuffer.reset()
                            fragOpcode = opcode
                        }
                        if (payload.isNotEmpty()) {
                            if (fragBuffer.size() + payload.size <= MAX_POST_BODY_BYTES) {
                                fragBuffer.write(payload)
                            }
                        }
                        if (fin && fragOpcode == 0x1) {
                            val text = fragBuffer.toString("UTF-8")
                            fragBuffer.reset()
                            handleWebSocketTextMessage(conn, text)
                        } else if (fin) {
                            fragBuffer.reset()
                        }
                    }
                }
            }
        } catch (_: Exception) {
            // Client closed socket or transport reset
        } finally {
            wsConnections.remove(conn)
            _status.value = _status.value.copy(wsClientCount = wsConnections.size)
            runCatching { conn.socket.close() }
        }
    }

    private fun handleWebSocketTextMessage(conn: WsConnection, text: String) {
        val obj = runCatching { JSONObject(text) }.getOrNull() ?: return
        val action = obj.optString("action").ifBlank { obj.optString("cmd") }.lowercase()

        // First-message WebSocket authentication when not already authenticated via Authorization header
        if (!conn.authenticated) {
            if (action == "auth") {
                val tok = obj.optString("token").trim()
                val authRes = authenticateToken(tok)
                if (!authRes.authenticated) {
                    val err = JSONObject().put("event", "error").put("error", "unauthorized").toString()
                    runCatching { sendWsFrame(conn, 0x1, err.toByteArray(Charsets.UTF_8)) }
                    runCatching { sendWsFrame(conn, 0x8, byteArrayOf(0x03, 0xF0.toByte())) } // 1008 Policy Violation
                    runCatching { conn.socket.close() }
                    return
                }
                conn.authenticated = true
                runCatching { conn.socket.soTimeout = 0 }
                // Only a guest's own token names an ID. With the join token the connection stays without one.
                if (authRes.boundClientNodeId.isNotBlank()) {
                    conn.clientNodeId = authRes.boundClientNodeId
                    conn.sessionKey = tok
                }
                val okMsg = JSONObject()
                    .put("event", "auth_ok")
                    .put("boundNodeId", conn.clientNodeId)
                    .toString()
                runCatching { sendWsFrame(conn, 0x1, okMsg.toByteArray(Charsets.UTF_8)) }
                return
            }
            val err = JSONObject().put("event", "error").put("error", "auth_required").toString()
            runCatching { sendWsFrame(conn, 0x1, err.toByteArray(Charsets.UTF_8)) }
            runCatching { sendWsFrame(conn, 0x8, byteArrayOf(0x03, 0xF0.toByte())) }
            runCatching { conn.socket.close() }
            return
        }

        when (action) {
            "ping" -> {
                val cid = conn.clientNodeId
                if (cid.isNotBlank()) {
                    activeClients[cid] = System.currentTimeMillis()
                }
                val pong = JSONObject().put("event", "pong").put("ts", System.currentTimeMillis()).toString()
                runCatching { sendWsFrame(conn, 0x1, pong.toByteArray(Charsets.UTF_8)) }
            }
            "register" -> {
                val payloadObj = obj.optJSONObject("data") ?: obj
                var issued = ""
                if (conn.clientNodeId.isNotBlank()) {
                    // Session already bound: prevent rebinding to a different clientNodeId
                    payloadObj.put("nodeId", conn.clientNodeId)
                } else if (payloadObj.optString("nodeId").isNotBlank()) {
                    issued = claimGuestId(payloadObj) ?: run {
                        val err = JSONObject().put("event", "error").put("action", "register").put("error", "id_taken").toString()
                        runCatching { sendWsFrame(conn, 0x1, err.toByteArray(Charsets.UTF_8)) }
                        return
                    }
                    conn.sessionKey = issued
                }
                val registeredId = handleRegisterJson(payloadObj)
                if (conn.clientNodeId.isBlank() && registeredId.isNotBlank()) {
                    conn.clientNodeId = registeredId
                }
                val ack = JSONObject()
                    .put("event", "ack")
                    .put("action", "register")
                    .put("boundNodeId", conn.clientNodeId)
                    .put("clientToken", issued)
                    .put("ok", true)
                    .toString()
                runCatching { sendWsFrame(conn, 0x1, ack.toByteArray(Charsets.UTF_8)) }
            }
            "send" -> {
                val boundId = conn.clientNodeId.trim()
                val payloadObj = obj.optJSONObject("data") ?: obj
                if (boundId.isBlank() && !isCallForHelp(payloadObj)) {
                    val err = JSONObject().put("event", "error").put("action", "send").put("error", "session_not_registered").toString()
                    runCatching { sendWsFrame(conn, 0x1, err.toByteArray(Charsets.UTF_8)) }
                    return
                }
                val submitted = handleSendJson(payloadObj, boundId, conn.sessionKey)
                if (submitted == null) {
                    val err = JSONObject().put("event", "error").put("action", "send").put("error", "not_private")
                        .put("packetId", payloadObj.optString("packetId")).toString()
                    runCatching { sendWsFrame(conn, 0x1, err.toByteArray(Charsets.UTF_8)) }
                    return
                }
                val ack = JSONObject()
                    .put("event", "ack")
                    .put("action", "send")
                    .put("packetId", submitted.packetId)
                    .put("ok", true)
                    .toString()
                runCatching { sendWsFrame(conn, 0x1, ack.toByteArray(Charsets.UTF_8)) }
            }
            "state" -> {
                val cid = conn.clientNodeId
                if (cid.isNotBlank()) {
                    activeClients[cid] = System.currentTimeMillis()
                }
                val snap = buildStateJson(cid)
                val envelope = JSONObject().put("event", "state").put("data", snap).toString()
                runCatching { sendWsFrame(conn, 0x1, envelope.toByteArray(Charsets.UTF_8)) }
            }
        }
    }

    private fun broadcastSseBytes(bytes: ByteArray) {
        val dead = mutableListOf<SseConnection>()
        for (conn in sseStreams) {
            try {
                synchronized(conn.output) {
                    conn.output.write(bytes)
                    conn.output.flush()
                }
            } catch (_: Exception) {
                dead.add(conn)
            }
        }
        for (d in dead) {
            sseStreams.remove(d)
            runCatching { d.socket.close() }
        }
    }

    private fun handleClientSocket(socket: Socket) {
        var keepOpenForSse = false
        try {
            socket.soTimeout = 10_000
            if (socket is javax.net.ssl.SSLSocket) {
                try {
                    socket.startHandshake()
                } catch (_: Exception) {
                    return
                }
            }
            val input = BufferedInputStream(socket.getInputStream(), 16384)
            val output = socket.getOutputStream()
            val isLoopback = socket.inetAddress?.isLoopbackAddress == true

            // Clean HTTP/1.1 persistent keep-alive loop (eliminates Chrome/Safari TCP RST on multi-asset page loads)
            var requestsOnSocket = 0
            while (running.get() && requestsOnSocket < 24) {
                val requestLine = readLineCrLf(input) ?: break
                if (requestLine.isBlank()) continue
                requestsOnSocket++

                val parts = requestLine.trim().split(' ')
                if (parts.size < 2) break
                val method = parts[0].uppercase()
                val fullTarget = parts[1]
                val httpVersion = parts.getOrNull(2)?.uppercase() ?: "HTTP/1.1"

                val headers = HashMap<String, String>()
                while (true) {
                    val line = readLineCrLf(input) ?: break
                    if (line.isEmpty()) break
                    val colon = line.indexOf(':')
                    if (colon > 0) {
                        headers[line.substring(0, colon).trim().lowercase()] =
                            line.substring(colon + 1).trim()
                    }
                }

                val connHeader = headers["connection"]?.lowercase().orEmpty()
                val keepAlive = (httpVersion == "HTTP/1.1" && !connHeader.contains("close")) ||
                    (httpVersion == "HTTP/1.0" && connHeader.contains("keep-alive"))
                val acceptsGzip = headers["accept-encoding"]?.contains("gzip", ignoreCase = true) == true
                val requestOrigin = headers["origin"]?.trim()
                val allowedOrigin = requestOrigin?.takeIf { isAllowedPortalOrigin(it) }
                val isTlsSocket = socket is javax.net.ssl.SSLSocket

                if (method == "OPTIONS") {
                    if (!requestOrigin.isNullOrBlank() && allowedOrigin == null) {
                        writeResponse(output, 403, "Forbidden", "text/plain", ByteArray(0), keepAlive = keepAlive, allowedOrigin = null)
                    } else {
                        writeResponse(output, 204, "No Content", "text/plain", ByteArray(0), keepAlive = keepAlive, allowedOrigin = allowedOrigin)
                    }
                    if (!keepAlive) break else continue
                }

                val qIdx = fullTarget.indexOf('?')
                val path = if (qIdx >= 0) fullTarget.substring(0, qIdx) else fullTarget
                val query = if (qIdx >= 0) parseQuery(fullTarget.substring(qIdx + 1)) else emptyMap()

                val bodyBytes = if (method == "POST") {
                    val cap = if (path == "/api/files/upload") MAX_FILE_UPLOAD_BYTES else MAX_POST_BODY_BYTES
                    val contentLength = headers["content-length"]?.toIntOrNull()?.coerceIn(0, cap) ?: 0
                    if (contentLength > 0) readExactBytes(input, contentLength) else ByteArray(0)
                } else {
                    ByteArray(0)
                }

                val isHead = method == "HEAD"
                if (path != "/api/events" && !isLoopback) {
                    val count = requestsServed.incrementAndGet()
                    _status.value = _status.value.copy(requestsServed = count)
                }

                when {
                    (method == "GET" || isHead) && (path == "/" || path == "/index.html" || path == "/index.htm" || path == "/web" || path == "/web/" || path == "/app" || path == "/app/" || path == "/pulsemesh") -> {
                        val useGzip = acceptsGzip && cachedHtmlGzipBytes.isNotEmpty()
                        writeResponse(
                            output = output,
                            code = 200,
                            reason = "OK",
                            contentType = "text/html; charset=utf-8",
                            body = if (useGzip) cachedHtmlGzipBytes else cachedHtmlBytes,
                            headOnly = isHead,
                            keepAlive = keepAlive,
                            contentEncoding = if (useGzip) "gzip" else null
                        )
                    }

                    (method == "GET" || isHead) && (path == "/manifest.json" || path == "/web/manifest.json") -> {
                        writeResponse(output, 200, "OK", "application/manifest+json; charset=utf-8", cachedManifestBytes, headOnly = isHead, keepAlive = keepAlive)
                    }

                    (method == "GET" || isHead) && (path == "/sw.js" || path == "/web/sw.js") -> {
                        writeResponse(output, 200, "OK", "application/javascript; charset=utf-8", cachedSwBytes, headOnly = isHead, keepAlive = keepAlive)
                    }

                    (method == "GET" || isHead) && (path == "/api/icon.png" || path == "/assets/pulsemesh-logo.png" || path == "/favicon.ico" || path == "/apple-touch-icon.png") -> {
                        if (cachedIconBytes.isNotEmpty()) {
                            writeResponse(output, 200, "OK", "image/png", cachedIconBytes, cacheControl = "public, max-age=86400", headOnly = isHead, keepAlive = keepAlive)
                        } else {
                            writeResponse(output, 404, "Not Found", "text/plain", ByteArray(0), headOnly = isHead, keepAlive = keepAlive)
                        }
                    }

                    (method == "GET" || isHead) && path == "/api/info" -> {
                        val info = buildInfoJson(_status.value.portalUrl, activeClients.size).apply {
                            put("httpsPortalUrl", _status.value.httpsPortalUrl)
                            put("httpsPort", _status.value.httpsPort)
                            put("sslEnabled", _status.value.sslEnabled)
                            put("authRequired", true)
                            put("leafCertUrl", "/api/cert.der")
                            put("tlsFingerprintSha256", LocalSelfSignedTlsFactory.getLeafCertificateSha256Fingerprint(context))
                            put("wsSupported", true)
                            put("wsPath", "/ws")
                            put("wsClients", wsConnections.count { it.authenticated })
                        }
                        writeJson(output, 200, info.toString(), headOnly = isHead, keepAlive = keepAlive, allowedOrigin = allowedOrigin)
                    }

                    (method == "GET" || isHead) && path == "/api/cert.der" -> {
                        val der = LocalSelfSignedTlsFactory.getLeafCertificateDer(context)
                        if (der != null && der.isNotEmpty()) {
                            writeResponse(output, 200, "OK", "application/pkix-cert", der, headOnly = isHead, keepAlive = keepAlive, allowedOrigin = allowedOrigin)
                        } else {
                            writeResponse(output, 404, "Not Found", "text/plain", ByteArray(0), headOnly = isHead, keepAlive = keepAlive, allowedOrigin = allowedOrigin)
                        }
                    }

                    (method == "GET" || isHead) && (path == "/api/ca.crt" || path == "/api/ca.cer" || path == "/api/ca.pem") -> {
                        writeJson(
                            output = output,
                            code = 410,
                            json = """{"ok":false,"error":"root_ca_removed_use_pinned_leaf_cert","leafCertUrl":"/api/cert.der"}""",
                            headOnly = isHead,
                            keepAlive = keepAlive,
                            allowedOrigin = allowedOrigin
                        )
                    }

                    (method == "GET" || isHead) && (path == "/api/ca.mobileconfig" || path == "/ca.mobileconfig") -> {
                        if (!isTlsSocket) {
                            writeJson(
                                output = output,
                                code = 403,
                                json = """{"ok":false,"error":"mobileconfig_disabled_over_http"}""",
                                headOnly = isHead,
                                keepAlive = keepAlive,
                                allowedOrigin = allowedOrigin
                            )
                        } else {
                            val fp = LocalSelfSignedTlsFactory.getLeafCertificateSha256Fingerprint(context)
                            writeJson(
                                output = output,
                                code = 410,
                                json = JSONObject()
                                    .put("ok", false)
                                    .put("error", "root_ca_profile_removed_use_pinned_leaf_cert")
                                    .put("tlsFingerprintSha256", fp)
                                    .toString(),
                                headOnly = isHead,
                                keepAlive = keepAlive,
                                allowedOrigin = allowedOrigin
                            )
                        }
                    }

                    (method == "GET" || isHead) && path == "/api/apk/info" -> {
                        val infoJson = buildInstalledApkInfoJson()
                        writeJson(output, 200, infoJson.toString(), headOnly = isHead, keepAlive = keepAlive)
                    }

                    (method == "GET" || isHead) && path == "/download/pulsemesh.apk.sha256" -> {
                        val apkFile = resolveInstalledApkFile()
                        if (apkFile != null && apkFile.exists() && apkFile.canRead()) {
                            val sha = computeFileSha256(apkFile)
                            val name = "PulseMesh-v${com.kostadinosk.pulsemesh.BuildConfig.VERSION_NAME}-${com.kostadinosk.pulsemesh.BuildConfig.FLAVOR_TIER}.apk"
                            val body = "$sha  $name\n".toByteArray(Charsets.UTF_8)
                            writeResponse(output, 200, "OK", "text/plain; charset=utf-8", body, headOnly = isHead, keepAlive = keepAlive)
                        } else {
                            writeResponse(output, 404, "Not Found", "text/plain", ByteArray(0), headOnly = isHead, keepAlive = keepAlive)
                        }
                    }

                    (method == "GET" || isHead) && path == "/download/pulsemesh.apk" -> {
                        val apkFile = resolveInstalledApkFile()
                        if (apkFile != null && apkFile.exists() && apkFile.canRead()) {
                            val sha = computeFileSha256(apkFile)
                            val name = "PulseMesh-v${com.kostadinosk.pulsemesh.BuildConfig.VERSION_NAME}-${com.kostadinosk.pulsemesh.BuildConfig.FLAVOR_TIER}.apk"
                            val header = buildString {
                                append("HTTP/1.1 200 OK\r\n")
                                append("Content-Type: application/vnd.android.package-archive\r\n")
                                append("Content-Disposition: attachment; filename=\"$name\"\r\n")
                                append("X-PulseMesh-SHA256: $sha\r\n")
                                append("X-Content-Type-Options: nosniff\r\n")
                                append("Content-Length: ${apkFile.length()}\r\n")
                                if (!allowedOrigin.isNullOrBlank()) {
                                    append("Access-Control-Allow-Origin: $allowedOrigin\r\n")
                                    append("Vary: Origin\r\n")
                                }
                                append("Connection: ${if (keepAlive) "keep-alive" else "close"}\r\n\r\n")
                            }
                            output.write(header.toByteArray(Charsets.UTF_8))
                            if (!isHead) {
                                apkFile.inputStream().use { ins ->
                                    val buf = ByteArray(32_768)
                                    while (true) {
                                        val read = ins.read(buf)
                                        if (read <= 0) break
                                        output.write(buf, 0, read)
                                    }
                                }
                            }
                            output.flush()
                        } else {
                            writeResponse(
                                output = output,
                                code = 404,
                                reason = "Not Found",
                                contentType = "text/plain; charset=utf-8",
                                body = "APK binary unavailable on host runtime.".toByteArray(Charsets.UTF_8),
                                headOnly = isHead,
                                keepAlive = keepAlive
                            )
                        }
                    }

                    method == "GET" && path == "/api/state" -> {
                        val auth = authenticateToken(extractBearerOrHeaderToken(headers))
                        if (!auth.authenticated) {
                            writeJson(output, 401, """{"ok":false,"error":"unauthorized"}""", keepAlive = keepAlive, allowedOrigin = allowedOrigin)
                            if (!keepAlive) break else continue
                        }
                        val clientId = auth.boundClientNodeId
                        if (clientId.isNotBlank()) {
                            activeClients[clientId] = System.currentTimeMillis()
                        }
                        val snap = buildStateJson(clientId)
                        writeJson(output, 200, snap.toString(), keepAlive = keepAlive, allowedOrigin = allowedOrigin)
                    }

                    method == "GET" && (path == "/ws" || path == "/api/ws") -> {
                        if (!requestOrigin.isNullOrBlank() && allowedOrigin == null) {
                            writeResponse(output, 403, "Forbidden", "text/plain", "Forbidden WebSocket Origin".toByteArray(Charsets.UTF_8), keepAlive = false, allowedOrigin = null)
                            break
                        }
                        val wsKey = headers["sec-websocket-key"].orEmpty().trim()
                        if (wsKey.isBlank()) {
                            writeResponse(output, 400, "Bad Request", "text/plain", "Missing Sec-WebSocket-Key".toByteArray(Charsets.UTF_8), keepAlive = false, allowedOrigin = allowedOrigin)
                            break
                        }
                        // Require either valid Authorization/X-PulseMesh-Token header on upgrade OR first-message auth within 3s.
                        // Reject tokens in query params per modern web security guidance (prevents token leakage in URLs/logs).
                        if (!query["token"].isNullOrBlank()) {
                            writeJson(output, 400, """{"ok":false,"error":"ws_token_must_not_use_query_string"}""", keepAlive = false, allowedOrigin = allowedOrigin)
                            break
                        }
                        val headerToken = extractBearerOrHeaderToken(headers)
                        val headerAuth = if (headerToken.isNotBlank()) authenticateToken(headerToken) else RequestAuth(false)
                        if (headerToken.isNotBlank() && !headerAuth.authenticated) {
                            writeJson(output, 401, """{"ok":false,"error":"unauthorized"}""", keepAlive = false, allowedOrigin = allowedOrigin)
                            break
                        }

                        val acceptKey = computeWebSocketAcceptKey(wsKey)
                        val initialClientId = headerAuth.boundClientNodeId
                        if (initialClientId.isNotBlank()) {
                            activeClients[initialClientId] = System.currentTimeMillis()
                        }
                        socket.soTimeout = if (headerAuth.authenticated) 0 else 3_000
                        val upgradeResp = buildString {
                            append("HTTP/1.1 101 Switching Protocols\r\n")
                            append("Upgrade: websocket\r\n")
                            append("Connection: Upgrade\r\n")
                            append("Sec-WebSocket-Accept: $acceptKey\r\n")
                            if (!allowedOrigin.isNullOrBlank()) {
                                append("Access-Control-Allow-Origin: $allowedOrigin\r\n")
                                append("Vary: Origin\r\n")
                            }
                            append("\r\n")
                        }
                        output.write(upgradeResp.toByteArray(Charsets.US_ASCII))
                        output.flush()
                        val wsConn = WsConnection(socket, output, initialClientId, authenticated = headerAuth.authenticated)
                        if (initialClientId.isNotBlank()) wsConn.sessionKey = headerToken
                        wsConnections.add(wsConn)
                        _status.value = _status.value.copy(
                            activeClientCount = activeClients.size,
                            wsClientCount = wsConnections.count { it.authenticated }
                        )
                        runCatching {
                            val initMsg = if (headerAuth.authenticated) {
                                """{"event":"connected","ws":true,"authenticated":true}"""
                            } else {
                                """{"event":"auth_required","ws":true}"""
                            }
                            sendWsFrame(wsConn, 0x1, initMsg.toByteArray(Charsets.UTF_8))
                        }
                        serveWebSocketLoop(wsConn, input)
                        break
                    }

                    method == "GET" && path == "/api/events" -> {
                        val sseToken = extractBearerOrHeaderToken(headers).ifBlank { query["token"].orEmpty().trim() }
                        val auth = authenticateToken(sseToken)
                        if (!auth.authenticated) {
                            writeJson(output, 401, """{"ok":false,"error":"unauthorized"}""", keepAlive = keepAlive, allowedOrigin = allowedOrigin)
                            if (!keepAlive) break else continue
                        }
                        val clientId = auth.boundClientNodeId
                        if (clientId.isNotBlank()) {
                            activeClients[clientId] = System.currentTimeMillis()
                        }
                        socket.soTimeout = 0
                        val header = buildString {
                            append("HTTP/1.1 200 OK\r\n")
                            append("Content-Type: text/event-stream\r\n")
                            append("Cache-Control: no-cache\r\n")
                            append("X-Content-Type-Options: nosniff\r\n")
                            append("Connection: keep-alive\r\n")
                            if (!allowedOrigin.isNullOrBlank()) {
                                append("Access-Control-Allow-Origin: $allowedOrigin\r\n")
                                append("Vary: Origin\r\n")
                            }
                            append("\r\n")
                            append(": connected\n\n")
                        }
                        output.write(header.toByteArray(Charsets.UTF_8))
                        output.flush()
                        sseStreams.add(SseConnection(socket, output, clientId))
                        keepOpenForSse = true
                        break
                    }

                    method == "POST" && path == "/api/register" -> {
                        val auth = authenticateToken(extractBearerOrHeaderToken(headers))
                        if (!auth.authenticated) {
                            writeJson(output, 401, """{"ok":false,"error":"unauthorized"}""", keepAlive = keepAlive, allowedOrigin = allowedOrigin)
                            if (!keepAlive) break else continue
                        }
                        val obj = runCatching { JSONObject(String(bodyBytes, Charsets.UTF_8)) }.getOrNull()
                        if (obj == null) {
                            writeJson(output, 400, """{"ok":false,"error":"invalid_json"}""", keepAlive = keepAlive, allowedOrigin = allowedOrigin)
                            if (!keepAlive) break else continue
                        }
                        // If caller already has a bound client token, lock registration to that bound nodeId
                        if (auth.boundClientNodeId.isNotBlank()) {
                            obj.put("nodeId", auth.boundClientNodeId)
                        }
                        if (obj.optString("nodeId").isBlank()) {
                            writeJson(output, 400, """{"ok":false,"error":"missing_node_id"}""", keepAlive = keepAlive, allowedOrigin = allowedOrigin)
                            if (!keepAlive) break else continue
                        }
                        val issuedClientToken = if (auth.boundClientNodeId.isNotBlank()) {
                            extractBearerOrHeaderToken(headers)
                        } else {
                            claimGuestId(obj)
                        }
                        if (issuedClientToken == null) {
                            writeJson(output, 409, """{"ok":false,"error":"id_taken"}""", keepAlive = keepAlive, allowedOrigin = allowedOrigin)
                            if (!keepAlive) break else continue
                        }
                        val registeredNodeId = handleRegisterJson(obj)
                        val resp = JSONObject()
                            .put("ok", true)
                            .put("clientToken", issuedClientToken)
                            .put("boundNodeId", registeredNodeId)
                            .toString()
                        writeJson(output, 200, resp, keepAlive = keepAlive, allowedOrigin = allowedOrigin)
                    }

                    method == "POST" && path == "/api/send" -> {
                        val auth = authenticateToken(extractBearerOrHeaderToken(headers))
                        if (!auth.authenticated) {
                            writeJson(output, 401, """{"ok":false,"error":"unauthorized"}""", keepAlive = keepAlive, allowedOrigin = allowedOrigin)
                            if (!keepAlive) break else continue
                        }
                        val obj = runCatching { JSONObject(String(bodyBytes, Charsets.UTF_8)) }.getOrNull()
                        if (obj == null) {
                            writeJson(output, 400, """{"ok":false,"error":"invalid_json"}""", keepAlive = keepAlive, allowedOrigin = allowedOrigin)
                            if (!keepAlive) break else continue
                        }
                        if (auth.boundClientNodeId.isBlank() && !isCallForHelp(obj)) {
                            writeJson(output, 403, """{"ok":false,"error":"session_not_registered"}""", keepAlive = keepAlive, allowedOrigin = allowedOrigin)
                            if (!keepAlive) break else continue
                        }
                        if (handleSendJson(obj, auth.boundClientNodeId, extractBearerOrHeaderToken(headers)) == null) {
                            writeJson(output, 422, """{"ok":false,"error":"not_private"}""", keepAlive = keepAlive, allowedOrigin = allowedOrigin)
                        } else {
                            writeJson(output, 200, """{"ok":true}""", keepAlive = keepAlive, allowedOrigin = allowedOrigin)
                        }
                    }

                    method == "GET" && path == "/api/files" -> {
                        val auth = authenticateToken(extractBearerOrHeaderToken(headers))
                        if (!auth.authenticated) {
                            writeJson(output, 401, """{"ok":false,"error":"unauthorized"}""", keepAlive = keepAlive, allowedOrigin = allowedOrigin)
                            if (!keepAlive) break else continue
                        }
                        val arr = org.json.JSONArray()
                        for (f in sharedFilesIndex) {
                            arr.put(JSONObject().apply {
                                put("id", f.id)
                                put("name", f.name)
                                put("sizeBytes", f.sizeBytes)
                                put("sha256", f.sha256)
                                put("sender", f.sender)
                                put("timestamp", f.timestamp)
                            })
                        }
                        writeJson(output, 200, JSONObject().put("files", arr).toString(), keepAlive = keepAlive, allowedOrigin = allowedOrigin)
                    }

                    method == "POST" && path == "/api/files/upload" -> {
                        val auth = authenticateToken(extractBearerOrHeaderToken(headers))
                        if (!auth.authenticated) {
                            writeJson(output, 401, """{"ok":false,"error":"unauthorized"}""", keepAlive = keepAlive, allowedOrigin = allowedOrigin)
                            if (!keepAlive) break else continue
                        }
                        val contentTypeHdr = headers["content-type"].orEmpty().lowercase(java.util.Locale.US)
                        var fname = query["name"]?.ifBlank { "upload.bin" } ?: "upload.bin"
                        var sender = query["sender"]?.ifBlank { "WebNode" } ?: "WebNode"
                        var payloadBytes = bodyBytes
                        if (contentTypeHdr.contains("application/json") || (bodyBytes.isNotEmpty() && bodyBytes[0] == '{'.code.toByte())) {
                            runCatching {
                                val j = JSONObject(String(bodyBytes, Charsets.UTF_8))
                                val jName = j.optString("fileName").ifBlank { j.optString("name") }
                                if (jName.isNotBlank()) fname = jName
                                val jSender = j.optString("senderCallsign").ifBlank { j.optString("sender") }
                                if (jSender.isNotBlank()) sender = jSender
                                val b64 = j.optString("base64Data")
                                if (b64.isNotBlank()) {
                                    payloadBytes = android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
                                }
                            }
                        }
                        val saved = addLocalSharedFile(fname, payloadBytes, sender)
                        if (saved != null) {
                            val resp = JSONObject().apply {
                                put("ok", true)
                                put("id", saved.id)
                                put("name", saved.name)
                                put("fileName", saved.name)
                                put("sizeBytes", saved.sizeBytes)
                                put("sha256", saved.sha256)
                            }
                            writeJson(output, 200, resp.toString(), keepAlive = keepAlive, allowedOrigin = allowedOrigin)
                        } else {
                            writeJson(output, 400, """{"ok":false,"error":"empty_or_too_large"}""", keepAlive = keepAlive, allowedOrigin = allowedOrigin)
                        }
                    }

                    method == "GET" && path == "/api/files/download" -> {
                        val auth = authenticateToken(extractBearerOrHeaderToken(headers))
                        if (!auth.authenticated) {
                            writeJson(output, 401, """{"ok":false,"error":"unauthorized"}""", keepAlive = keepAlive, allowedOrigin = allowedOrigin)
                            if (!keepAlive) break else continue
                        }
                        val fid = query["id"].orEmpty().replace(Regex("[^a-zA-Z0-9_-]"), "")
                        val meta = sharedFilesIndex.firstOrNull { it.id == fid }
                        val targetFile = if (fid.isNotBlank()) File(sharedFilesDir, fid) else null
                        if (meta != null && targetFile != null && targetFile.exists()) {
                            val bytes = runCatching { targetFile.readBytes() }.getOrNull() ?: ByteArray(0)
                            val dlHeader = buildString {
                                append("HTTP/1.1 200 OK\r\n")
                                append("Content-Type: application/octet-stream\r\n")
                                append("Content-Disposition: attachment; filename=\"${meta.name.replace("\"", "")}\"\r\n")
                                append("X-SHA256: ${meta.sha256}\r\n")
                                append("X-Content-Type-Options: nosniff\r\n")
                                append("Content-Length: ${bytes.size}\r\n")
                                if (!allowedOrigin.isNullOrBlank()) {
                                    append("Access-Control-Allow-Origin: $allowedOrigin\r\n")
                                    append("Vary: Origin\r\n")
                                }
                                append("Connection: ${if (keepAlive) "keep-alive" else "close"}\r\n\r\n")
                            }
                            output.write(dlHeader.toByteArray(Charsets.UTF_8))
                            output.write(bytes)
                            output.flush()
                        } else {
                            writeResponse(output, 404, "Not Found", "text/plain", ByteArray(0), keepAlive = keepAlive, allowedOrigin = allowedOrigin)
                        }
                    }

                    method == "GET" && path.startsWith("/api/tiles/") -> {
                        val auth = authenticateToken(extractBearerOrHeaderToken(headers))
                        if (!auth.authenticated) {
                            writeJson(output, 401, """{"ok":false,"error":"unauthorized"}""", keepAlive = keepAlive, allowedOrigin = allowedOrigin)
                            if (!keepAlive) break else continue
                        }
                        val match = TILE_PATH_REGEX.matchEntire(path)
                        if (match == null) {
                            writeResponse(output, 404, "Not Found", "text/plain", ByteArray(0), keepAlive = keepAlive)
                        } else {
                            val z = match.groupValues[1].toIntOrNull() ?: -1
                            val x = match.groupValues[2].toIntOrNull() ?: -1
                            val y = match.groupValues[3].toIntOrNull() ?: -1
                            val tileFile = findCachedTileFile(z, x, y)
                            val cachedBytes = if (tileFile != null && tileFile.exists() && tileFile.length() > 0L) {
                                runCatching { tileFile.readBytes() }.getOrNull()
                            } else null
                            if (cachedBytes != null && cachedBytes.isNotEmpty()) {
                                writeResponse(output, 200, "OK", "image/png", cachedBytes, cacheControl = "public, max-age=86400", keepAlive = keepAlive)
                            } else if (canFetchOnlineTiles()) {
                                val fetchedBytes = NativeTileMapManager.fetchTileBytesOnline(context, z, x, y)
                                if (fetchedBytes != null && fetchedBytes.isNotEmpty()) {
                                    writeResponse(output, 200, "OK", "image/png", fetchedBytes, cacheControl = "public, max-age=86400", keepAlive = keepAlive)
                                } else {
                                    writeResponse(output, 404, "Not Found", "text/plain", ByteArray(0), keepAlive = keepAlive)
                                }
                            } else {
                                writeResponse(output, 404, "Not Found", "text/plain", ByteArray(0), keepAlive = keepAlive)
                            }
                        }
                    }

                    else -> {
                        writeResponse(output, 404, "Not Found", "text/plain", "Not Found".toByteArray(Charsets.UTF_8), keepAlive = keepAlive)
                    }
                }

                if (!keepAlive) break
            }
        } catch (_: Exception) {
            // Connection idle-timed-out or dropped cleanly by client
        } finally {
            if (!keepOpenForSse) {
                runCatching { socket.close() }
            }
        }
    }

    private fun findCachedTileFile(z: Int, x: Int, y: Int): File? {
        if (z !in 0..19 || x < 0 || y < 0) return null
        val primary = NativeTileMapManager.getTileFile(context, z, x, y)
        if (primary.exists() && primary.length() > 0L) return primary
        val legacy = File(File(context.cacheDir, "osm_tiles"), "${z}_${x}_${y}.png")
        if (legacy.exists() && legacy.length() > 0L) return legacy
        return null
    }

    private fun writeJson(
        output: OutputStream,
        code: Int,
        json: String,
        headOnly: Boolean = false,
        keepAlive: Boolean = false,
        allowedOrigin: String? = null
    ) {
        val reason = when (code) {
            200 -> "OK"
            401 -> "Unauthorized"
            403 -> "Forbidden"
            422 -> "Unprocessable Content"
            404 -> "Not Found"
            410 -> "Gone"
            else -> "Bad Request"
        }
        writeResponse(
            output = output,
            code = code,
            reason = reason,
            contentType = "application/json; charset=utf-8",
            body = json.toByteArray(Charsets.UTF_8),
            headOnly = headOnly,
            keepAlive = keepAlive,
            allowedOrigin = allowedOrigin
        )
    }

    private fun writeResponse(
        output: OutputStream,
        code: Int,
        reason: String,
        contentType: String,
        body: ByteArray,
        cacheControl: String = "no-store",
        headOnly: Boolean = false,
        keepAlive: Boolean = false,
        contentEncoding: String? = null,
        contentDisposition: String? = null,
        allowedOrigin: String? = null
    ) {
        val header = buildString {
            append("HTTP/1.1 $code $reason\r\n")
            append("Content-Type: $contentType\r\n")
            append("Content-Length: ${body.size}\r\n")
            if (!contentDisposition.isNullOrBlank()) {
                append("Content-Disposition: $contentDisposition\r\n")
            }
            if (!contentEncoding.isNullOrBlank()) {
                append("Content-Encoding: $contentEncoding\r\n")
                append("Vary: Accept-Encoding\r\n")
            }
            append("Cache-Control: $cacheControl\r\n")
            append("X-Content-Type-Options: nosniff\r\n")
            append("X-Frame-Options: DENY\r\n")
            append("Referrer-Policy: no-referrer\r\n")
            append("Cross-Origin-Resource-Policy: same-origin\r\n")
            if (!allowedOrigin.isNullOrBlank()) {
                append("Access-Control-Allow-Origin: $allowedOrigin\r\n")
                append("Access-Control-Allow-Methods: GET, POST, HEAD, OPTIONS\r\n")
                append("Access-Control-Allow-Headers: Content-Type, Authorization, X-PulseMesh-Token\r\n")
                append("Vary: Origin\r\n")
            }
            if (keepAlive) {
                append("Connection: keep-alive\r\n")
                append("Keep-Alive: timeout=10, max=24\r\n\r\n")
            } else {
                append("Connection: close\r\n\r\n")
            }
        }
        output.write(header.toByteArray(Charsets.UTF_8))
        if (!headOnly && body.isNotEmpty()) output.write(body)
        output.flush()
    }

    private fun readLineCrLf(input: BufferedInputStream): String? {
        val baos = ByteArrayOutputStream()
        var prev = -1
        while (true) {
            val b = input.read()
            if (b == -1) {
                return if (baos.size() == 0) null else baos.toString("UTF-8")
            }
            if (b == '\n'.code) {
                val bytes = baos.toByteArray()
                val len = if (prev == '\r'.code && bytes.isNotEmpty()) bytes.size - 1 else bytes.size
                return String(bytes, 0, len, Charsets.UTF_8)
            }
            if (baos.size() < 8192) {
                baos.write(b)
            }
            prev = b
        }
    }

    private fun readExactBytes(input: BufferedInputStream, length: Int): ByteArray {
        val buf = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val n = input.read(buf, offset, length - offset)
            if (n <= 0) break
            offset += n
        }
        return if (offset == length) buf else buf.copyOf(offset)
    }

    private fun parseQuery(qs: String): Map<String, String> {
        val out = HashMap<String, String>()
        for (pair in qs.split('&')) {
            val eq = pair.indexOf('=')
            if (eq > 0) {
                val k = runCatching { URLDecoder.decode(pair.substring(0, eq), "UTF-8") }.getOrDefault(pair.substring(0, eq))
                val v = runCatching { URLDecoder.decode(pair.substring(eq + 1), "UTF-8") }.getOrDefault(pair.substring(eq + 1))
                out[k] = v
            }
        }
        return out
    }

    private fun registerNsdService(port: Int) {
        runCatching {
            val mgr = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
            nsdManager = mgr
            val serviceInfo = NsdServiceInfo().apply {
                serviceName = "PulseMesh-Web"
                serviceType = "_http._tcp."
                setPort(port)
            }
            val listener = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(info: NsdServiceInfo) {}
                override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) {}
                override fun onServiceUnregistered(info: NsdServiceInfo) {}
                override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) {}
            }
            nsdRegistrationListener = listener
            mgr.registerService(serviceInfo, NsdManager.PROTOCOL_DNS_SD, listener)
        }
    }

    private fun unregisterNsdService() {
        runCatching {
            val listener = nsdRegistrationListener
            nsdRegistrationListener = null
            if (listener != null) {
                nsdManager?.unregisterService(listener)
            }
        }
    }

    private fun resolveInstalledApkFile(): File? {
        val src = runCatching { context.applicationInfo?.sourceDir }.getOrNull()?.trim().orEmpty()
        if (src.isBlank()) return null
        val f = File(src)
        return if (f.exists() && f.isFile && f.canRead()) f else null
    }

    private fun computeFileSha256(file: File): String {
        return runCatching {
            val md = java.security.MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(32_768)
            file.inputStream().use { ins ->
                while (true) {
                    val read = ins.read(buf)
                    if (read <= 0) break
                    md.update(buf, 0, read)
                }
            }
            md.digest().joinToString("") { "%02x".format(it) }
        }.getOrDefault("")
    }

    private fun buildInstalledApkInfoJson(): JSONObject {
        val apkFile = resolveInstalledApkFile()
        val sha = if (apkFile != null) computeFileSha256(apkFile) else ""
        val sizeBytes = apkFile?.length() ?: 0L
        val flavor = com.kostadinosk.pulsemesh.BuildConfig.FLAVOR_TIER
        val versionName = com.kostadinosk.pulsemesh.BuildConfig.VERSION_NAME
        val versionCode = com.kostadinosk.pulsemesh.BuildConfig.VERSION_CODE
        val fileName = "PulseMesh-v$versionName-$flavor.apk"
        return JSONObject().apply {
            put("available", apkFile != null && sizeBytes > 0L)
            put("versionName", versionName)
            put("versionCode", versionCode)
            put("flavor", flavor)
            put("fileName", fileName)
            put("sizeBytes", sizeBytes)
            put("sha256", sha)
            put("downloadUrl", "/download/pulsemesh.apk")
            put("sha256Url", "/download/pulsemesh.apk.sha256")
        }
    }
}
