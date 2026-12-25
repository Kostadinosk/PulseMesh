// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.service

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.*

/**
 * Live Hybrid Cross-Device Mesh Network Service using ntfy.sh JSON Pub/Sub.
 * Strictly guarded by isInternetEnabled(): when Off-Grid Mode is active (isInternetEnabled == false),
 * all HTTP connections are immediately disconnected and blocked at the very first line of every function.
 */
class LiveMeshNetworkService(
    private val scope: CoroutineScope,
    private val localNodeId: () -> String,
    private val localCallsign: () -> String,
    private val channelName: () -> String,
    private val getCurrentLocation: () -> Pair<Double?, Double?>,
    private val getLocationShareMode: () -> com.kostadinosk.pulsemesh.model.LocationShareMode,
    private val getBatteryPercent: () -> Int,
    private val isInternetEnabled: () -> Boolean,
    private val context: Context? = null,
    private val meshPassphrase: () -> String = { "" },
    private val localUsername: () -> String = { "" },
    private val usernameRelayBaseUrl: () -> String = { "" },
    private val myPrivateKeyBase64: () -> String = { "" },
    private val resolvePeerPublicKeyByNodeId: (String) -> String = { "" },
    private val myAuthToken: () -> String = { "" },
    private val resolvePeerPublicKeyByUsername: (String) -> String = { "" },
    private val getInboxCursor: () -> Long = { 0L },
    private val setInboxCursor: (Long) -> Unit = {},
    private val onInternetRestored: (() -> Unit)? = null,
    /** Called when the relay accepted a direct (@username) packet into the recipient's inbox. */
    private val onDirectPacketStored: (String) -> Unit = {}
) {
    private val _incomingPackets = MutableSharedFlow<WireMeshPacket>(extraBufferCapacity = 128)
    val incomingPackets: SharedFlow<WireMeshPacket> = _incomingPackets.asSharedFlow()

    var onRawJsonPacketReceived: ((String) -> Unit)? = null
    var onRealtimeSignalReceived: ((JSONObject) -> Unit)? = null
    var onRealtimeBinaryFrameReceived: ((ByteArray) -> Unit)? = null

    private val _relayStatus = MutableStateFlow("Relay: OFF (Pure BLE)")
    val relayStatus: StateFlow<String> = _relayStatus.asStateFlow()

    val realtimeClient: CloudflareRealtimeClient = CloudflareRealtimeClient(
        scope = scope,
        isInternetEnabled = isInternetEnabled,
        activeRelayUrl = { activeUsernameRelayBaseUrl() },
        localUsername = localUsername,
        authToken = myAuthToken,
        boundNetwork = { cellularNetwork },
        onTextMessage = { raw ->
            runCatching {
                val obj = JSONObject(raw)
                val msgType = obj.optString("type", "")
                if (msgType == "INBOX_WAKEUP") {
                    val base = activeUsernameRelayBaseUrl()
                    val uname = com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.normalizeUsername(localUsername())
                    if (base.isNotEmpty() && uname.length >= 3 && isInternetEnabled()) {
                        pollCustomRelayInboxOnce(base, uname)
                    }
                } else if (msgType == "PM_CHANNEL_FRAME" && obj.has("envelope")) {
                    parseIncomingRelayLine(JSONObject().put("event", "message").put("message", obj.optString("envelope")).toString())
                } else {
                    onRealtimeSignalReceived?.invoke(obj)
                }
            }
        },
        onBinaryMessage = { bytes ->
            onRealtimeBinaryFrameReceived?.invoke(bytes)
        }
    )

    /**
     * Second live connection, joined to the room every phone on this channel shares. The relay has no HTTP
     * channel inbox, so this room is what carries presence and channel packets between Hybrid phones.
     * It needs a registered @username, like the inbox connection.
     */
    private val channelClient: CloudflareRealtimeClient = CloudflareRealtimeClient(
        scope = scope,
        isInternetEnabled = isInternetEnabled,
        activeRelayUrl = { activeUsernameRelayBaseUrl() },
        localUsername = localUsername,
        authToken = myAuthToken,
        boundNetwork = { cellularNetwork },
        onTextMessage = { raw ->
            runCatching {
                val obj = JSONObject(raw)
                if (obj.optString("type") == "PM_CHANNEL_FRAME" && obj.has("envelope")) {
                    channelRx.incrementAndGet()
                    parseIncomingRelayLine(JSONObject().put("event", "message").put("message", obj.optString("envelope")).toString())
                }
            }
        },
        onBinaryMessage = { }
    )

    @Volatile
    private var channelRoomStarted: String = ""

    private val channelTx = java.util.concurrent.atomic.AtomicInteger()
    private val channelRx = java.util.concurrent.atomic.AtomicInteger()
    private val channelUnreadable = java.util.concurrent.atomic.AtomicInteger()
    @Volatile private var channelNote: String = ""
    @Volatile private var lastUnreadableLogMs = 0L

    private fun updateChannelStatus() {
        val room = channelRoomStarted
        val state = when {
            channelNote.isNotEmpty() -> channelNote
            channelClient.isConnected.value -> "connected"
            room.isEmpty() -> "not started"
            else -> "NOT connected"
        }
        ConnectionDoctor.channelStatusLine =
            "Channel room: $state room=${room.take(12)} tx=${channelTx.get()} rx=${channelRx.get()} unreadable=${channelUnreadable.get()}"
    }

    init {
        scope.launch {
            var last: Boolean? = null
            channelClient.isConnected.collect { up ->
                if (last != null && last != up) {
                    ConnectionDoctor.logEvent(
                        ConnectionDoctor.Transport.RELAY,
                        if (up) "CHANNEL_ROOM_CONNECTED" else "CHANNEL_ROOM_DISCONNECTED",
                        "room=${channelRoomStarted.take(12)}"
                    )
                }
                last = up
                updateChannelStatus()
            }
        }
    }

    /** Joins (or re-joins) the shared channel room. With [force] false it leaves a live connection alone. */
    private fun startChannelRoom(force: Boolean = true) {
        val topic = getRelayTopic()
        if (topic.isBlank()) {
            channelNote = "no channel key"
            stopChannelRoom()
            return
        }
        val uname = com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.normalizeUsername(localUsername())
        if (uname.length < 3 || myAuthToken().isBlank()) {
            if (channelNote != "NEEDS @username") {
                ConnectionDoctor.logEvent(
                    ConnectionDoctor.Transport.RELAY,
                    "CHANNEL_NEEDS_USERNAME",
                    "Hybrid finds peers through a registered @username; none is registered on this phone"
                )
            }
            channelNote = "NEEDS @username"
            stopChannelRoom()
            return
        }
        channelNote = ""
        val room = "ch_$topic"
        if (!force && channelRoomStarted == room && channelClient.isConnected.value) return
        channelRoomStarted = room
        channelClient.startOrReconnect(room = room)
        updateChannelStatus()
    }

    private fun stopChannelRoom() {
        channelRoomStarted = ""
        channelClient.stop()
        updateChannelStatus()
    }

    private fun deriveEncryptedInboxFallbackTopic(username: String): String {
        val norm = com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.normalizeUsername(username)
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(("PULSEMESH_USER_INBOX_V2:$norm").toByteArray(Charsets.UTF_8))
        return "pm_u2_" + digest.take(10).joinToString("") { "%02x".format(it) }
    }

    val seenPacketIds = BoundedPacketDedupCache(maxEntries = 4096, ttlMs = 15L * 60L * 1000L)
    private var ntfyStreamJob: Job? = null
    private var usernameInboxJob: Job? = null
    private var heartbeatJob: Job? = null
    private var isRunning = false

    @Volatile
    private var activeHttpConnection: HttpURLConnection? = null

    @Volatile
    private var activeInboxHttpConnection: HttpURLConnection? = null

    @Volatile
    private var cellularNetwork: Network? = null
    private var cellularNetworkCallback: ConnectivityManager.NetworkCallback? = null
    private var generalInternetCallback: ConnectivityManager.NetworkCallback? = null

    private fun isNetworkValidatedInternet(cm: ConnectivityManager, net: Network?): Boolean {
        if (net == null) return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    private fun isDefaultNetworkValidatedInternet(): Boolean {
        val ctx = context ?: return false
        return runCatching {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return@runCatching false
            isNetworkValidatedInternet(cm, cm.activeNetwork)
        }.getOrDefault(false)
    }

    @Synchronized
    private fun ensureCellularNetworkBinding() {
        val ctx = context ?: return
        if (!isInternetEnabled()) return
        if (cellularNetwork != null && cellularNetworkCallback != null) return
        runCatching {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return@runCatching
            if (cellularNetwork == null) {
                // Only bind TRANSPORT_CELLULAR when it actually has validated internet capability
                val existingCellular = cm.allNetworks.firstOrNull { net ->
                    val caps = cm.getNetworkCapabilities(net)
                    caps != null &&
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
                        isNetworkValidatedInternet(cm, net)
                }
                if (existingCellular != null) {
                    cellularNetwork = existingCellular
                }
            }
            if (cellularNetworkCallback == null) {
                val req = NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build()
                val cb = object : ConnectivityManager.NetworkCallback() {
                    override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                        if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                            cellularNetwork = network
                        } else if (cellularNetwork == network) {
                            cellularNetwork = null
                        }
                    }
                    override fun onLost(network: Network) {
                        if (cellularNetwork == network) {
                            cellularNetwork = null
                        }
                    }
                }
                cellularNetworkCallback = cb
                cm.requestNetwork(req, cb)
            }
            if (generalInternetCallback == null && onInternetRestored != null) {
                val netReq = NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build()
                val netCb = object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        onInternetRestored.invoke()
                    }
                }
                generalInternetCallback = netCb
                cm.registerNetworkCallback(netReq, netCb)
            }
        }
    }

    private fun releaseCellularNetworkBinding() {
        val ctx = context ?: return
        val cb = cellularNetworkCallback
        val gcb = generalInternetCallback
        cellularNetworkCallback = null
        generalInternetCallback = null
        cellularNetwork = null
        runCatching {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            if (cb != null) cm?.unregisterNetworkCallback(cb)
            if (gcb != null) cm?.unregisterNetworkCallback(gcb)
        }
    }

    private fun openBoundRelayConnection(url: URL, preferDefaultNetwork: Boolean = false): HttpURLConnection {
        if (!preferDefaultNetwork && isInternetEnabled() && !isDefaultNetworkValidatedInternet()) {
            ensureCellularNetworkBinding()
            val cellNet = cellularNetwork
            if (cellNet != null) {
                com.kostadinosk.pulsemesh.util.NetworkGuard.requireNonLoopback(url.host)
                val bound = runCatching { cellNet.openConnection(url) as? HttpURLConnection }.getOrNull()
                if (bound != null) return bound
            }
        }
        return com.kostadinosk.pulsemesh.util.NetworkGuard.openHttp(url)
    }

    private inline fun <T> withRelayConnectionFallback(
        url: URL,
        block: (HttpURLConnection) -> T
    ): T {
        val primaryConn = openBoundRelayConnection(url, preferDefaultNetwork = false)
        return try {
            block(primaryConn)
        } catch (e: Exception) {
            runCatching { primaryConn.disconnect() }
            if (cellularNetwork != null) {
                val fallbackConn = openBoundRelayConnection(url, preferDefaultNetwork = true)
                try {
                    block(fallbackConn)
                } finally {
                    runCatching { fallbackConn.disconnect() }
                }
            } else {
                throw e
            }
        } finally {
            runCatching { primaryConn.disconnect() }
        }
    }

    companion object {
        private const val TOPIC_PREFIX = "pulsemesh_tac_v3_"

        /**
         * Verifies an optional SHA-256 leaf certificate pin on an HTTPS connection.
         * Returns true when [expectedPinSha256Hex] is blank (pinning not configured) or matches.
         */
        fun verifyCertificatePin(certDerBytes: ByteArray, expectedPinSha256Hex: String): Boolean {
            val cleanPin = expectedPinSha256Hex.trim().lowercase().replace(":", "")
            if (cleanPin.isEmpty()) return true
            val digest = java.security.MessageDigest.getInstance("SHA-256").digest(certDerBytes)
            val actualHex = digest.joinToString("") { "%02x".format(it) }
            return java.security.MessageDigest.isEqual(
                actualHex.toByteArray(Charsets.UTF_8),
                cleanPin.toByteArray(Charsets.UTF_8)
            )
        }

        /**
         * Haversine formula to compute real distance in meters between two GPS coordinates
         */
        fun calculateDistanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val r = 6371000.0 // Earth radius in meters
            val dLat = Math.toRadians(lat2 - lat1)
            val dLon = Math.toRadians(lon2 - lon1)
            val a = sin(dLat / 2).pow(2.0) +
                    cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
                    sin(dLon / 2).pow(2.0)
            val c = 2 * atan2(sqrt(a), sqrt(1 - a))
            return r * c
        }
    }

    private fun reportRelayDoctorState() {
        val enabled = isInternetEnabled()
        val base = activeUsernameRelayBaseUrl()
        val host = if (base.isNotEmpty()) runCatching { java.net.URI(base).host ?: base }.getOrDefault(base) else ""
        ConnectionDoctor.updateRelayState(
            internetEnabled = enabled,
            relayConfigured = base.isNotEmpty(),
            relayHost = host
        )
    }

    fun start() {
        if (isRunning) return
        isRunning = true
        reportRelayDoctorState()
        if (!isInternetEnabled()) {
            ntfyStreamJob?.cancel()
            ntfyStreamJob = null
            usernameInboxJob?.cancel()
            usernameInboxJob = null
            runCatching { activeHttpConnection?.disconnect() }
            activeHttpConnection = null
            runCatching { activeInboxHttpConnection?.disconnect() }
            activeInboxHttpConnection = null
            realtimeClient.stop()
            stopChannelRoom()
            _relayStatus.value = "Relay: OFF (Pure BLE)"
        } else if (activeUsernameRelayBaseUrl().isEmpty()) {
            _relayStatus.value = "Internet relay: not configured"
            ConnectionDoctor.logEvent(ConnectionDoctor.Transport.RELAY, "RELAY_NOT_CONFIGURED", "Hybrid enabled but no relay URL configured")
        } else {
            startStreamingListener()
            refreshUsernameInboxListener()
            realtimeClient.startOrReconnect()
            startChannelRoom()
        }
        startPeriodicHeartbeat()
    }

    fun stop() {
        isRunning = false
        ntfyStreamJob?.cancel()
        ntfyStreamJob = null
        usernameInboxJob?.cancel()
        usernameInboxJob = null
        heartbeatJob?.cancel()
        heartbeatJob = null
        realtimeClient.stop()
        stopChannelRoom()
        runCatching { activeHttpConnection?.disconnect() }
        activeHttpConnection = null
        runCatching { activeInboxHttpConnection?.disconnect() }
        activeInboxHttpConnection = null
        releaseCellularNetworkBinding()
        _relayStatus.value = "Relay: OFF (Pure BLE)"
    }

    fun refreshInternetState() {
        reportRelayDoctorState()
        if (!isInternetEnabled()) {
            ntfyStreamJob?.cancel()
            ntfyStreamJob = null
            usernameInboxJob?.cancel()
            usernameInboxJob = null
            realtimeClient.stop()
            stopChannelRoom()
            runCatching { activeHttpConnection?.disconnect() }
            activeHttpConnection = null
            runCatching { activeInboxHttpConnection?.disconnect() }
            activeInboxHttpConnection = null
            releaseCellularNetworkBinding()
            _relayStatus.value = "Relay: OFF (Pure BLE)"
        } else if (activeUsernameRelayBaseUrl().isEmpty()) {
            _relayStatus.value = "Internet relay: not configured"
            ConnectionDoctor.logEvent(ConnectionDoctor.Transport.RELAY, "RELAY_NOT_CONFIGURED", "Hybrid enabled with no relay server configured")
        } else {
            ensureCellularNetworkBinding()
            if (ntfyStreamJob?.isActive != true) {
                startStreamingListener()
            }
            refreshUsernameInboxListener()
            if (!realtimeClient.isConnected.value) {
                realtimeClient.startOrReconnect()
                startChannelRoom()
            }
            pingMeshNow()
        }
    }

    fun reconnect() {
        if (!isInternetEnabled()) {
            ntfyStreamJob?.cancel()
            ntfyStreamJob = null
            usernameInboxJob?.cancel()
            usernameInboxJob = null
            realtimeClient.stop()
            stopChannelRoom()
            runCatching { activeHttpConnection?.disconnect() }
            activeHttpConnection = null
            runCatching { activeInboxHttpConnection?.disconnect() }
            activeInboxHttpConnection = null
            _relayStatus.value = "Relay: OFF (Pure BLE)"
            return
        }
        ntfyStreamJob?.cancel()
        runCatching { activeHttpConnection?.disconnect() }
        activeHttpConnection = null
        usernameInboxJob?.cancel()
        runCatching { activeInboxHttpConnection?.disconnect() }
        activeInboxHttpConnection = null
        startStreamingListener()
        refreshUsernameInboxListener()
        realtimeClient.startOrReconnect()
        startChannelRoom()
        pingMeshNow()
    }

    fun refreshUsernameInboxListener() {
        if (!isRunning || !isInternetEnabled()) {
            usernameInboxJob?.cancel()
            usernameInboxJob = null
            runCatching { activeInboxHttpConnection?.disconnect() }
            activeInboxHttpConnection = null
            return
        }
        val myUsername = com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.normalizeUsername(localUsername())
        if (myUsername.length < 3) {
            usernameInboxJob?.cancel()
            usernameInboxJob = null
            return
        }
        usernameInboxJob?.cancel()
        runCatching { activeInboxHttpConnection?.disconnect() }
        activeInboxHttpConnection = null
        startUsernameInboxListener(myUsername)
    }

    fun getSanitizedChannel(): String {
        val rawChannel = channelName().lowercase().replace(Regex("[^a-z0-9_]"), "")
        return if (rawChannel.isBlank()) "primary" else rawChannel
    }

    fun getRelayTopic(): String {
        val pass = meshPassphrase().trim()
        return com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.deriveHashedNtfyTopic(pass)
    }

    private fun currentTopicUrl(): String {
        val base = activeUsernameRelayBaseUrl()
        val topic = getRelayTopic()
        if (base.isEmpty() || topic.isBlank()) return ""
        return "$base/v1/inbox/ch_$topic"
    }

    /** Applies [RelayLocationPolicy] for the room that [passphrase] leads to. A room we cannot vouch for is public. */
    private fun applyRelayLocationPolicy(packet: WireMeshPacket, passphrase: String): WireMeshPacket {
        val secret = passphrase.trim()
        return RelayLocationPolicy.filter(
            packet = packet,
            mode = getLocationShareMode(),
            isOwnPacket = OffGridBleMeshEngine.normalizeId(packet.srcNodeId) ==
                OffGridBleMeshEngine.normalizeId(localNodeId()),
            isPublicRoom = secret == com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.APP_WIDE_CHANNEL_KEY ||
                !com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.isValidChannelSecret(secret)
        )
    }

    /**
     * The packet as it goes into the channel room, before sealing and channel encryption.
     * The only place that writes a position into relay JSON.
     */
    internal fun buildChannelJson(packet: WireMeshPacket, passphrase: String = meshPassphrase()): JSONObject {
        val outgoing = applyRelayLocationPolicy(packet, passphrase)
        return JSONObject().apply {
            put("packetId", outgoing.packetId)
            put("srcNodeId", outgoing.srcNodeId)
            put("srcCallsign", outgoing.srcCallsign)
            put("dstNodeId", outgoing.dstNodeId)
            put("type", outgoing.type)
            put("payload", outgoing.payload)
            put("ttl", outgoing.ttl)
            put("hops", outgoing.hops)
            outgoing.lat?.let { put("lat", it) }
            outgoing.lng?.let { put("lng", it) }
            outgoing.accuracy?.let { put("accuracy", it.toDouble()) }
            outgoing.altitude?.let { put("altitude", it) }
            outgoing.battery?.let { put("battery", it) }
            if (outgoing.groupId.isNotBlank()) put("groupId", outgoing.groupId)
            if (outgoing.groupName.isNotBlank()) put("groupName", outgoing.groupName)
            if (outgoing.memberIdsCsv.isNotBlank()) put("memberIds", outgoing.memberIdsCsv)
            if (outgoing.senderPubKey.isNotBlank()) put("pk", outgoing.senderPubKey)
            if (outgoing.encryptedKeysJson.isNotBlank()) put("ekeys", outgoing.encryptedKeysJson)
            if (outgoing.srcUsername.isNotBlank()) put("su", outgoing.srcUsername)
            if (outgoing.dstUsername.isNotBlank()) put("du", outgoing.dstUsername)
            if (outgoing.isGateway) put("gw", true)
            if (outgoing.srcEphemeralId.isNotBlank()) put("ep", outgoing.srcEphemeralId)
            if (outgoing.headerSig.isNotBlank()) put("sig", outgoing.headerSig)
            put("timestamp", outgoing.timestamp)
        }
    }

    /**
     * Broadcasts a real encrypted JSON mesh packet to all active devices on the channel
     */
    fun broadcastPacket(packet: WireMeshPacket) {
        if (!isInternetEnabled()) return
        seenPacketIds.put(packet.packetId)
        scope.launch(Dispatchers.IO) {
            if (!isInternetEnabled()) return@launch
            try {
                val passphrase = meshPassphrase()
                val json = buildChannelJson(packet, passphrase)

                val roomJson: JSONObject = if (com.kostadinosk.pulsemesh.crypto.SealedSignal.isPrivateType(packet.type)) {
                    // Private call signals never go into the shared room in the clear.
                    com.kostadinosk.pulsemesh.crypto.SealedSignal.wrapForChannelRoom(
                        json,
                        resolvePeerPublicKeyByNodeId(packet.dstNodeId)
                    ) ?: return@launch
                } else json
                val encryptedEnvelope = com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.encryptChannelPayload(
                    roomJson.toString(),
                    passphrase
                )
                val topicUrl = currentTopicUrl()
                if (activeUsernameRelayBaseUrl().isEmpty()) {
                    _relayStatus.value = "Internet relay: not configured"
                    reportRelayDoctorState()
                    return@launch
                }
                if (encryptedEnvelope.isBlank() || topicUrl.isBlank()) {
                    _relayStatus.value = "Relay: Set Channel Key in Settings"
                    ConnectionDoctor.logEvent(ConnectionDoctor.Transport.RELAY, "RELAY_CHANNEL_KEY_MISSING", "Set an 8+ char team channel key to broadcast over relay")
                    return@launch
                }

                if (!isInternetEnabled()) return@launch
                if (channelClient.isConnected.value) {
                    val wsFrame = JSONObject()
                        .put("type", "PM_CHANNEL_FRAME")
                        .put("envelope", encryptedEnvelope)
                        .toString()
                    if (runCatching { channelClient.sendText(wsFrame) }.getOrDefault(false)) channelTx.incrementAndGet()
                }
                val url = URL(topicUrl)
                var conn: HttpURLConnection? = null
                try {
                    conn = openBoundRelayConnection(url).apply {
                        requestMethod = "POST"
                        doOutput = true
                        connectTimeout = 8000
                        readTimeout = 8000
                        setRequestProperty("Content-Type", "text/plain; charset=utf-8")
                        setRequestProperty("Cache-Control", "no-cache")
                    }

                    OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                        writer.write(encryptedEnvelope)
                        writer.flush()
                    }

                    val responseCode = conn.responseCode
                    if (responseCode in 200..299 && isInternetEnabled()) {
                        _relayStatus.value = if (cellularNetwork != null) {
                            "Relay: LIVE (4G/5G/eSIM Bound)"
                        } else {
                            "Relay: LIVE (Cross-Phone Ready)"
                        }
                    }
                } finally {
                    runCatching { conn?.disconnect() }
                }
            } catch (_: Exception) {
                // Silent catch for offline / pure RF environments
            }
        }
    }

    /**
     * Dedicated real-time audio frame broadcaster for CALL_AUDIO and VOICE_PTT chunks
     */
    fun broadcastAudioPacket(packet: WireMeshPacket) {
        if (!isInternetEnabled()) return
        seenPacketIds.put(packet.packetId)
        scope.launch(Dispatchers.IO) {
            if (!isInternetEnabled()) return@launch
            try {
                val json = JSONObject().apply {
                    put("packetId", packet.packetId)
                    put("srcNodeId", packet.srcNodeId)
                    put("srcCallsign", packet.srcCallsign)
                    put("dstNodeId", packet.dstNodeId)
                    put("type", packet.type)
                    put("payload", packet.payload)
                    put("ttl", packet.ttl)
                    put("hops", packet.hops)
                    put("timestamp", packet.timestamp)
                }

                val encryptedEnvelope = com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.encryptChannelPayload(
                    json.toString(),
                    meshPassphrase()
                )
                val topicUrl = currentTopicUrl()
                if (activeUsernameRelayBaseUrl().isEmpty()) {
                    _relayStatus.value = "Internet relay: not configured"
                    reportRelayDoctorState()
                    return@launch
                }
                if (encryptedEnvelope.isBlank() || topicUrl.isBlank()) {
                    _relayStatus.value = "Relay: Set Channel Key in Settings"
                    ConnectionDoctor.logEvent(ConnectionDoctor.Transport.RELAY, "RELAY_CHANNEL_KEY_MISSING", "Set an 8+ char team channel key to broadcast over relay")
                    return@launch
                }

                if (!isInternetEnabled()) return@launch
                if (channelClient.isConnected.value) {
                    val wsFrame = JSONObject()
                        .put("type", "PM_CHANNEL_FRAME")
                        .put("envelope", encryptedEnvelope)
                        .toString()
                    if (runCatching { channelClient.sendText(wsFrame) }.getOrDefault(false)) channelTx.incrementAndGet()
                }
                val url = URL(topicUrl)
                var conn: HttpURLConnection? = null
                try {
                    conn = openBoundRelayConnection(url).apply {
                        requestMethod = "POST"
                        doOutput = true
                        connectTimeout = 4000
                        readTimeout = 4000
                        setRequestProperty("Content-Type", "text/plain; charset=utf-8")
                    }

                    OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                        writer.write(encryptedEnvelope)
                        writer.flush()
                    }
                    conn.responseCode
                } finally {
                    runCatching { conn?.disconnect() }
                }
            } catch (_: Exception) {
                // Ignore transient frame drop
            }
        }
    }

    /**
     * Sends an immediate presence & GPS beacon so peers discover this phone right away
     */
    fun pingMeshNow() {
        if (!isInternetEnabled()) return
        val myId = localNodeId()
        if (myId.isBlank()) return
        broadcastPacket(buildPingPacket(myId))
    }

    /** The presence packet: a GPS beacon only when a position may go to the relay, else a heartbeat. */
    internal fun buildPingPacket(myId: String): WireMeshPacket {
        val (lat, lng) = getCurrentLocation()
        val packet = WireMeshPacket(
            packetId = "pkt_${System.currentTimeMillis()}_${(1000..9999).random()}",
            srcNodeId = myId,
            srcCallsign = localCallsign(),
            dstNodeId = "BROADCAST",
            type = "HEARTBEAT",
            payload = "Active PulseMesh Node",
            lat = lat,
            lng = lng,
            battery = getBatteryPercent()
        )
        val allowed = applyRelayLocationPolicy(packet, meshPassphrase())
        return if (allowed.lat != null && allowed.lng != null) allowed.copy(type = "GPS_BEACON") else allowed
    }

    private fun startPeriodicHeartbeat() {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch(Dispatchers.IO) {
            delay(1200)
            if (isInternetEnabled()) {
                startChannelRoom(force = false)
                pingMeshNow()
            }
            while (isActive && isRunning) {
                delay(18_000)
                if (isInternetEnabled()) {
                    // Also picks the room up after a username gets registered, and reports the status line.
                    startChannelRoom(force = false)
                    updateChannelStatus()
                    pingMeshNow()
                }
            }
        }
    }

    private fun startStreamingListener() {
        if (!isInternetEnabled()) {
            _relayStatus.value = "Relay: OFF (Pure BLE)"
            return
        }
        ntfyStreamJob?.cancel()
        ntfyStreamJob = scope.launch(Dispatchers.IO) {
            while (isActive && isRunning) {
                if (!isInternetEnabled()) {
                    _relayStatus.value = "Relay: OFF (Pure BLE)"
                    runCatching { activeHttpConnection?.disconnect() }
                    activeHttpConnection = null
                    break
                }

                var conn: HttpURLConnection? = null
                try {
                    _relayStatus.value = "Relay: Connecting..."
                    if (!isInternetEnabled()) break
                    val topicUrl = currentTopicUrl()
                    if (activeUsernameRelayBaseUrl().isEmpty()) {
                        _relayStatus.value = "Internet relay: not configured"
                        reportRelayDoctorState()
                        delay(5000)
                        continue
                    }
                    if (topicUrl.isBlank()) {
                        _relayStatus.value = "Relay: Set Channel Key in Settings"
                        delay(5000)
                        continue
                    }
                    val streamUrl = URL("$topicUrl/json?since=5s")
                    conn = openBoundRelayConnection(streamUrl).apply {
                        requestMethod = "GET"
                        connectTimeout = 10_000
                        readTimeout = 65_000
                        setRequestProperty("Accept", "application/x-ndjson")
                        setRequestProperty("Cache-Control", "no-cache")
                    }
                    activeHttpConnection = conn

                    val code = conn.responseCode
                    if (code in 200..299 && isInternetEnabled()) {
                        _relayStatus.value = if (cellularNetwork != null) {
                            "Relay: LIVE (4G/5G/eSIM Bound)"
                        } else {
                            "Relay: LIVE (Cross-Phone Ready)"
                        }
                        BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                            var line: String? = null
                            while (isActive && isRunning && isInternetEnabled() && reader.readLine().also { line = it } != null) {
                                val rawLine = line?.trim() ?: continue
                                if (rawLine.isNotEmpty()) {
                                    parseIncomingRelayLine(rawLine)
                                }
                            }
                        }
                    } else {
                        if (isInternetEnabled()) {
                            _relayStatus.value = "Relay: HTTP $code (Retrying)"
                        }
                    }
                } catch (_: Exception) {
                    if (isInternetEnabled()) {
                        _relayStatus.value = "Relay: Reconnecting..."
                    } else {
                        _relayStatus.value = "Relay: OFF (Pure BLE)"
                    }
                } finally {
                    try {
                        conn?.disconnect()
                    } catch (_: Exception) {}
                    if (activeHttpConnection === conn) {
                        activeHttpConnection = null
                    }
                }

                if (isActive && isRunning && isInternetEnabled()) {
                    delay(3000)
                }
            }
        }
    }

    private suspend fun parseIncomingRelayLine(rawLine: String) {
        if (!isInternetEnabled()) return
        try {
            val outer = JSONObject(rawLine)
            val eventType = outer.optString("event", "")
            if (eventType != "message") return

            val rawMessageStr = outer.optString("message", "")
            if (rawMessageStr.isBlank()) return

            val messageStr = com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.decryptChannelPayload(
                rawMessageStr,
                meshPassphrase()
            ) ?: run {
                channelUnreadable.incrementAndGet()
                val nowMs = System.currentTimeMillis()
                if (nowMs - lastUnreadableLogMs > 30_000L) {
                    lastUnreadableLogMs = nowMs
                    ConnectionDoctor.logEvent(
                        ConnectionDoctor.Transport.RELAY,
                        "CHANNEL_FRAME_UNREADABLE",
                        "A frame on this channel could not be decrypted: another phone is using a different channel key"
                    )
                }
                updateChannelStatus()
                return
            }
            if (!messageStr.startsWith("{")) return

            // Private call signals are only accepted sealed to this phone: anything else in the shared room is
            // readable by every PulseMesh user and could be forged, so it is dropped.
            val roomJson = JSONObject(messageStr)
            val roomType = roomJson.optString("type").ifBlank { roomJson.optString("t") }
            val plainJson: String = when {
                roomType == com.kostadinosk.pulsemesh.crypto.SealedSignal.TYPE -> {
                    val dst = roomJson.optString("dstNodeId").ifBlank { roomJson.optString("dstId") }
                    if (OffGridBleMeshEngine.normalizeId(dst) != OffGridBleMeshEngine.normalizeId(localNodeId())) return
                    com.kostadinosk.pulsemesh.crypto.SealedSignal.open(roomJson, localNodeId(), myPrivateKeyBase64()) ?: return
                }
                com.kostadinosk.pulsemesh.crypto.SealedSignal.isPrivateType(roomType) -> return
                else -> messageStr
            }

            onRawJsonPacketReceived?.invoke(plainJson)

            val inner = JSONObject(plainJson)
            val packetId = inner.optString("id").ifBlank { inner.optString("packetId") }
            val srcNodeId = inner.optString("srcId")
                .ifBlank { inner.optString("srcNodeId") }
                .ifBlank { inner.optString("src") }

            if (packetId.isBlank() || srcNodeId.isBlank()) return
            if (OffGridBleMeshEngine.normalizeId(srcNodeId) == OffGridBleMeshEngine.normalizeId(localNodeId())) return

            val srcCallsign = inner.optString("srcName")
                .ifBlank { inner.optString("srcCallsign") }
                .ifBlank { inner.optString("cs", "") }
            if (OffGridBleMeshEngine.isBlockedFakeCallsign(srcCallsign)) return

            val type = inner.optString("type").ifBlank { inner.optString("t", "HEARTBEAT") }
            val payloadStr = inner.optString("payload").ifBlank { inner.optString("p", "") }
            if (type != "CALL_ACCEPT" &&
                type != "CALL_ACCEPT_ACK" &&
                type != "CALL_RING" &&
                type != "CALL_END" &&
                type != "HEARTBEAT" &&
                type != "GPS_BEACON"
            ) {
                if (!seenPacketIds.markIfNew(packetId)) {
                    RelayHeardTracker.note(packetId, inner.optInt("hops", 0))
                    return
                }
            }

            val dstId = inner.optString("dstId")
                .ifBlank { inner.optString("dstNodeId") }
                .ifBlank { inner.optString("dst", "BROADCAST") }

            val packet = WireMeshPacket(
                packetId = packetId,
                srcNodeId = srcNodeId,
                srcCallsign = srcCallsign,
                dstNodeId = dstId,
                type = type,
                payload = payloadStr,
                ttl = inner.optInt("ttl", 7),
                hops = inner.optInt("hops", 0),
                lat = if (inner.has("lat")) inner.getDouble("lat") else null,
                lng = if (inner.has("lng")) inner.getDouble("lng") else null,
                accuracy = when {
                    inner.has("accuracy") -> inner.getDouble("accuracy").toFloat()
                    inner.has("acc") -> inner.getDouble("acc").toFloat()
                    else -> null
                },
                altitude = if (inner.has("altitude")) inner.getDouble("altitude") else null,
                battery = if (inner.has("battery")) inner.getInt("battery") else if (inner.has("bat")) inner.getInt("bat") else null,
                timestamp = inner.optLong("timestamp", inner.optLong("ts", System.currentTimeMillis())),
                sourceTransport = "HYBRID CELL",
                rssiDbm = null,
                groupId = inner.optString("groupId", ""),
                groupName = inner.optString("groupName", ""),
                memberIdsCsv = inner.optString("memberIds", ""),
                senderPubKey = inner.optString("pk", "").ifBlank { inner.optString("senderPubKey", "") },
                encryptedKeysJson = inner.optString("ekeys", "").ifBlank { inner.optString("encryptedKeys", "") },
                srcUsername = inner.optString("su", ""),
                dstUsername = inner.optString("du", ""),
                isGateway = inner.optBoolean("gw", false),
                srcEphemeralId = inner.optString("ep", ""),
                headerSig = inner.optString("sig", "")
            )

            _incomingPackets.emit(packet)
        } catch (_: Exception) {
            // Ignore malformed line
        }
    }

    private fun activeUsernameRelayBaseUrl(): String {
        val custom = usernameRelayBaseUrl().trim().trimEnd('/')
        return if (custom.startsWith("https://") || custom.startsWith("http://")) custom else ""
    }

    data class UsernameClaimLookupResult(
        val reachable: Boolean,
        val claim: com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord?
    )

    data class UsernameClaimPublishResult(
        val success: Boolean,
        val conflict: Boolean,
        val reachable: Boolean
    )

    data class TurnIceServer(
        val urls: List<String>,
        val username: String = "",
        val credential: String = ""
    )

    suspend fun fetchChallengeNonce(username: String): String? = withContext(Dispatchers.IO) {
        if (!isInternetEnabled()) return@withContext null
        val norm = com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.normalizeUsername(username)
        val customBase = activeUsernameRelayBaseUrl()
        if (norm.length < 3 || customBase.isEmpty()) return@withContext null
        runCatching {
            val url = URL("$customBase/v1/users/$norm/challenge")
            withRelayConnectionFallback(url) { conn ->
                conn.requestMethod = "POST"
                conn.connectTimeout = 6000
                conn.readTimeout = 6000
                if (conn.responseCode !in 200..299) return@withRelayConnectionFallback null
                val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                JSONObject(body).optString("nonce", "").ifBlank { null }
            }
        }.getOrNull()
    }

    suspend fun fetchVaultWithUnlockProof(
        username: String,
        unlockProof: String = "",
        legacyUnlockProof: String = "",
        nonce: String = "",
        ecdsaSig: String = ""
    ): com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord? = withContext(Dispatchers.IO) {
        val norm = com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.normalizeUsername(username)
        val customBase = activeUsernameRelayBaseUrl()
        if (norm.length < 3 || customBase.isEmpty()) return@withContext null
        val publicClaim = pollUsernameClaimWithStatus(norm, allowDirectLookup = true).claim ?: return@withContext null
        runCatching {
            val url = URL("$customBase/v1/users/$norm/vault")
            withRelayConnectionFallback(url) { conn ->
                conn.requestMethod = "POST"
                conn.doOutput = true
                conn.connectTimeout = 6000
                conn.readTimeout = 6000
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                if (unlockProof.isNotBlank()) conn.setRequestProperty("X-PulseMesh-Unlock-Proof", unlockProof.trim())
                val reqBody = JSONObject().apply {
                    if (nonce.isNotBlank()) put("nonce", nonce)
                    if (ecdsaSig.isNotBlank()) put("sig", ecdsaSig)
                    if (unlockProof.isNotBlank()) put("unlockProof", unlockProof.trim())
                    if (legacyUnlockProof.isNotBlank()) put("legacyUnlockProof", legacyUnlockProof.trim())
                }.toString()
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use {
                    it.write(reqBody)
                    it.flush()
                }
                if (conn.responseCode !in 200..299) return@withRelayConnectionFallback null
                val respObj = JSONObject(conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() })
                publicClaim.copy(
                    saltHex = respObj.optString("saltHex", publicClaim.saltHex),
                    pinVault = respObj.optString("pinVault", publicClaim.pinVault),
                    recoveryVault = respObj.optString("recoveryVault", publicClaim.recoveryVault)
                )
            }
        }.getOrNull()
    }

    suspend fun fetchTurnCredentials(allowDirectLookup: Boolean = false): List<TurnIceServer> =
        withContext(Dispatchers.IO) {
            if (!allowDirectLookup && !isInternetEnabled()) return@withContext emptyList()
            val customBase = activeUsernameRelayBaseUrl()
            val uname = com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.normalizeUsername(localUsername())
            val token = myAuthToken().trim()
            if (customBase.isEmpty() || uname.length < 3 || token.isBlank()) {
                return@withContext listOf(
                    TurnIceServer(listOf("stun:stun.cloudflare.com:3478", "stun:stun.l.google.com:19302"))
                )
            }
            runCatching {
                val url = URL("$customBase/v1/turn/credentials?username=$uname")
                withRelayConnectionFallback(url) { conn ->
                    conn.requestMethod = "POST"
                    conn.connectTimeout = 6000
                    conn.readTimeout = 6000
                    conn.setRequestProperty("X-PulseMesh-Auth", token)
                    conn.setRequestProperty("X-PM-Auth", token)
                    if (conn.responseCode !in 200..299) return@withRelayConnectionFallback emptyList()
                    val obj = JSONObject(conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() })
                    val arr = obj.optJSONArray("iceServers") ?: return@withRelayConnectionFallback emptyList()
                    val servers = mutableListOf<TurnIceServer>()
                    for (i in 0 until arr.length()) {
                        val sObj = arr.optJSONObject(i) ?: continue
                        val urlsList = mutableListOf<String>()
                        val urlsArr = sObj.optJSONArray("urls")
                        if (urlsArr != null) {
                            for (j in 0 until urlsArr.length()) {
                                urlsArr.optString(j).takeIf { it.isNotBlank() }?.let { urlsList.add(it) }
                            }
                        } else {
                            sObj.optString("urls", "").takeIf { it.isNotBlank() }?.let { urlsList.add(it) }
                        }
                        if (urlsList.isNotEmpty()) {
                            servers.add(
                                TurnIceServer(
                                    urls = urlsList,
                                    username = sObj.optString("username", ""),
                                    credential = sObj.optString("credential", "")
                                )
                            )
                        }
                    }
                    servers
                }
            }.getOrElse {
                listOf(TurnIceServer(listOf("stun:stun.cloudflare.com:3478", "stun:stun.l.google.com:19302")))
            }
        }

    suspend fun testUsernameRelayHealth(rawUrl: String): Pair<Boolean, String> =
        withContext(Dispatchers.IO) {
            val clean = rawUrl.trim().trimEnd('/')
            if (!clean.startsWith("https://") && !clean.startsWith("http://")) {
                return@withContext Pair(false, "URL must start with https:// (or http:// for local tests)")
            }
            var conn: HttpURLConnection? = null
            try {
                val url = URL("$clean/health")
                conn = openBoundRelayConnection(url).apply {
                    requestMethod = "GET"
                    connectTimeout = 5000
                    readTimeout = 5000
                }
                val code = conn.responseCode
                val body = runCatching {
                    conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                }.getOrDefault("")
                if (code in 200..299 && body.contains("\"ok\":true")) {
                    Pair(true, "Connected to Free Encrypted Cloudflare Relay (v2 Atomic E2EE)")
                } else if (code in 200..299) {
                    Pair(true, "Relay reachable (HTTP $code)")
                } else {
                    Pair(false, "Relay returned HTTP $code")
                }
            } catch (e: Exception) {
                Pair(false, "Connection failed: ${e.message ?: "offline"}")
            } finally {
                runCatching { conn?.disconnect() }
            }
        }

    /**
     * Queries the global first-come-first-serve username claim registry.
     * - When custom Cloudflare D1 Relay URL is set: queries `GET /v1/users/:username` (permanent atomic DB).
     * - Otherwise: queries the signed v2 claim topic on `ntfy.sh` and verifies ECDSA signatures.
     */
    suspend fun pollUsernameClaimWithStatus(
        username: String,
        allowDirectLookup: Boolean = false
    ): UsernameClaimLookupResult =
        withContext(Dispatchers.IO) {
            if (!allowDirectLookup && !isInternetEnabled()) return@withContext UsernameClaimLookupResult(false, null)
            val norm = com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.normalizeUsername(username)
            if (norm.length < 3) return@withContext UsernameClaimLookupResult(false, null)

            val customBase = activeUsernameRelayBaseUrl()
            if (customBase.isNotEmpty()) {
                return@withContext try {
                    val url = URL("$customBase/v1/users/$norm")
                    withRelayConnectionFallback(url) { conn ->
                        conn.apply {
                            requestMethod = "GET"
                            connectTimeout = 6000
                            readTimeout = 6000
                            setRequestProperty("Accept", "application/json")
                        }
                        when (conn.responseCode) {
                            404 -> UsernameClaimLookupResult(true, null)
                            in 200..299 -> {
                                val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                                val rec = com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord.fromJson(JSONObject(text))
                                if (rec != null &&
                                    rec.username == norm &&
                                    (rec.claimVersion < 2 || rec.signatureBase64.isBlank() ||
                                        com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.verifyUsernameClaimSignature(rec))
                                ) {
                                    // Public GET /v1/users/:username must never carry vault blobs; strip defensively
                                    UsernameClaimLookupResult(
                                        true,
                                        rec.copy(pinVault = "", recoveryVault = "", saltHex = "", authVerifierHash = "", unlockVerifierHash = "")
                                    )
                                } else {
                                    UsernameClaimLookupResult(true, null)
                                }
                            }
                            else -> UsernameClaimLookupResult(false, null)
                        }
                    }
                } catch (_: Exception) {
                    UsernameClaimLookupResult(false, null)
                }
            }

            // No silent third-party ntfy.sh fallback: require a user-configured /v1 blind relay.
            UsernameClaimLookupResult(false, null)
        }

    suspend fun pollUsernameClaim(
        username: String,
        allowDirectLookup: Boolean = false
    ): com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord? =
        pollUsernameClaimWithStatus(username, allowDirectLookup = allowDirectLookup).claim

    suspend fun publishUsernameClaimWithStatus(
        record: com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord,
        isUpdate: Boolean = false,
        allowDirectLookup: Boolean = false
    ): UsernameClaimPublishResult = withContext(Dispatchers.IO) {
        if (!allowDirectLookup && !isInternetEnabled()) return@withContext UsernameClaimPublishResult(false, false, false)
        val norm = com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.normalizeUsername(record.username)
        if (norm.length < 3) return@withContext UsernameClaimPublishResult(false, false, false)

        val normalizedRecord = record.copy(username = norm)
        val customBase = activeUsernameRelayBaseUrl()
        if (customBase.isNotEmpty()) {
            val relayJson = normalizedRecord.toRelayClaimJson().toString()
            return@withContext try {
                val url = if (isUpdate) URL("$customBase/v1/users/$norm") else URL("$customBase/v1/users/claim")
                withRelayConnectionFallback(url) { conn ->
                    conn.apply {
                        requestMethod = if (isUpdate) "PUT" else "POST"
                        doOutput = true
                        connectTimeout = 6000
                        readTimeout = 6000
                        setRequestProperty("Content-Type", "application/json; charset=utf-8")
                        val tok = myAuthToken()
                        if (isUpdate && tok.isNotBlank()) {
                            setRequestProperty("X-PM-Auth", tok)
                            setRequestProperty("X-PulseMesh-Auth", tok)
                        }
                    }
                    OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                        writer.write(relayJson)
                        writer.flush()
                    }
                    val code = conn.responseCode
                    when {
                        code in 200..299 -> UsernameClaimPublishResult(true, false, true)
                        code == 409 -> UsernameClaimPublishResult(false, true, true)
                        else -> UsernameClaimPublishResult(false, false, false)
                    }
                }
            } catch (_: Exception) {
                UsernameClaimPublishResult(false, false, false)
            }
        }

        // No silent third-party ntfy.sh fallback: require a user-configured /v1 blind relay.
        UsernameClaimPublishResult(false, false, false)
    }

    suspend fun publishUsernameClaim(
        record: com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord,
        allowDirectLookup: Boolean = false
    ): Boolean =
        publishUsernameClaimWithStatus(record, isUpdate = false, allowDirectLookup = allowDirectLookup).success

    /**
     * Permanently deletes a claimed username and its queued inbox from the Cloudflare D1 relay.
     * Authenticated via `X-PM-Auth` token and/or ECDSA P-256 signature over `DELETE|<username>`.
     */
    suspend fun deleteUsernameFromRelay(
        username: String,
        authToken: String = "",
        privateKeyBase64: String = "",
        allowDirectLookup: Boolean = true
    ): Boolean = withContext(Dispatchers.IO) {
        if (!allowDirectLookup && !isInternetEnabled()) return@withContext false
        val norm = com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.normalizeUsername(username)
        val customBase = activeUsernameRelayBaseUrl()
        if (norm.length < 3 || customBase.isEmpty()) return@withContext false
        runCatching {
            val url = URL("$customBase/v1/users/$norm")
            withRelayConnectionFallback(url) { conn ->
                conn.requestMethod = "DELETE"
                conn.connectTimeout = 5000
                conn.readTimeout = 5000
                if (authToken.isNotBlank()) {
                    conn.setRequestProperty("X-PM-Auth", authToken.trim())
                    conn.setRequestProperty("X-PulseMesh-Auth", authToken.trim())
                }
                if (privateKeyBase64.isNotBlank()) {
                    val sig = com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.signMessageWithEcKey(
                        privateKeyBase64 = privateKeyBase64,
                        message = "DELETE|$norm"
                    )
                    if (sig.isNotBlank()) conn.setRequestProperty("X-PM-Signature", sig)
                }
                conn.responseCode in 200..299
            }
        }.getOrDefault(false)
    }

    /**
     * Uploads an encrypted (GZIP + AES-256-GCM "PMB1:") full-account backup snapshot
     * (chats, contacts, trusted peer keys, mesh groups & settings) for cross-device migration.
     */
    suspend fun publishAccountBackup(
        username: String,
        encryptedBackup: String,
        authToken: String,
        authVerifierHash: String,
        publicKeyBase64: String,
        allowDirectLookup: Boolean = false
    ): Boolean = withContext(Dispatchers.IO) {
        if (!allowDirectLookup && !isInternetEnabled()) return@withContext false
        val norm = com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.normalizeUsername(username)
        if (norm.length < 3 || !encryptedBackup.startsWith("PMB1:")) return@withContext false

        val customBase = activeUsernameRelayBaseUrl()
        if (customBase.isNotEmpty()) {
            return@withContext try {
                val url = URL("$customBase/v1/users/$norm/backup")
                withRelayConnectionFallback(url) { conn ->
                    conn.apply {
                        requestMethod = "PUT"
                        doOutput = true
                        connectTimeout = 8000
                        readTimeout = 8000
                        setRequestProperty("Content-Type", "application/json; charset=utf-8")
                        if (authToken.isNotBlank()) {
                            setRequestProperty("X-PM-Auth", authToken)
                            setRequestProperty("X-PulseMesh-Auth", authToken)
                        }
                    }
                    val payload = JSONObject().put("backupBlob", encryptedBackup).toString()
                    OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                        writer.write(payload)
                        writer.flush()
                    }
                    conn.responseCode in 200..299
                }
            } catch (_: Exception) {
                false
            }
        }

        val topic = com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.deriveUsernameBackupTopic(
            norm,
            authVerifierHash,
            publicKeyBase64
        )
        // No silent third-party ntfy.sh backup fallback.
        false
    }

    /**
     * Fetches the latest encrypted ("PMB1:") full-account backup snapshot for cross-device login.
     */
    suspend fun fetchAccountBackup(
        username: String,
        authToken: String,
        authVerifierHash: String,
        publicKeyBase64: String,
        allowDirectLookup: Boolean = false
    ): String? = withContext(Dispatchers.IO) {
        if (!allowDirectLookup && !isInternetEnabled()) return@withContext null
        val norm = com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.normalizeUsername(username)
        if (norm.length < 3) return@withContext null

        val customBase = activeUsernameRelayBaseUrl()
        if (customBase.isNotEmpty()) {
            return@withContext try {
                val url = URL("$customBase/v1/users/$norm/backup")
                withRelayConnectionFallback(url) { conn ->
                    conn.apply {
                        requestMethod = "GET"
                        connectTimeout = 8000
                        readTimeout = 8000
                        setRequestProperty("Accept", "application/json")
                        if (authToken.isNotBlank()) {
                            setRequestProperty("X-PM-Auth", authToken)
                            setRequestProperty("X-PulseMesh-Auth", authToken)
                        }
                    }
                    if (conn.responseCode !in 200..299) return@withRelayConnectionFallback null
                    val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    val blob = JSONObject(body).optString("backupBlob", "").trim()
                    blob.takeIf { it.startsWith("PMB1:") }
                }
            } catch (_: Exception) {
                null
            }
        }

        // No silent third-party ntfy.sh backup fallback.
        null
    }

    /**
     * Sends a direct packet to a distant friend's personal @username inbox.
     * Uses Ephemeral-Static ECDH + AES-256-GCM ("PMU2:") strictly (fails closed without valid peer EC public key).
     */
    fun sendDirectPacketToUsername(
        recipientUsername: String,
        packet: WireMeshPacket,
        allowDirectSend: Boolean = false
    ) {
        if (!allowDirectSend && !isInternetEnabled()) return
        val normRecipient = com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.normalizeUsername(recipientUsername)
        if (normRecipient.length < 3) return
        seenPacketIds.put(packet.packetId)
        scope.launch(Dispatchers.IO) {
            if (!allowDirectSend && !isInternetEnabled()) return@launch
            try {
                val myUname = com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.normalizeUsername(localUsername())
                val json = JSONObject().apply {
                    put("packetId", packet.packetId)
                    put("srcNodeId", packet.srcNodeId)
                    put("srcCallsign", packet.srcCallsign)
                    put("dstNodeId", packet.dstNodeId)
                    put("type", packet.type)
                    put("payload", packet.payload)
                    put("ttl", packet.ttl)
                    put("hops", packet.hops)
                    if (packet.senderPubKey.isNotBlank()) put("pk", packet.senderPubKey)
                    if (myUname.isNotBlank()) put("su", myUname) else if (packet.srcUsername.isNotBlank()) put("su", packet.srcUsername)
                    put("du", normRecipient)
                    if (packet.srcEphemeralId.isNotBlank()) put("ep", packet.srcEphemeralId)
                    if (packet.headerSig.isNotBlank()) put("sig", packet.headerSig)
                    put("timestamp", packet.timestamp)
                }
                val recipientPubKey = resolvePeerPublicKeyByUsername(normRecipient)
                val encryptedEnvelope = com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.encryptUsernameInboxEnvelope(
                    json.toString(),
                    recipientPubKey,
                    normRecipient
                )
                if (encryptedEnvelope.isBlank()) return@launch
                val customBase = activeUsernameRelayBaseUrl()
                if (customBase.isEmpty()) return@launch
                val primaryUrl = URL("$customBase/v1/inbox/$normRecipient")
                val storedCode = runCatching {
                    withRelayConnectionFallback(primaryUrl) { conn ->
                        conn.apply {
                            requestMethod = "POST"
                            doOutput = true
                            connectTimeout = 8000
                            readTimeout = 8000
                            setRequestProperty("Content-Type", "text/plain; charset=utf-8")
                            setRequestProperty("Cache-Control", "no-cache")
                        }
                        OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                            writer.write(encryptedEnvelope)
                            writer.flush()
                        }
                        conn.responseCode
                    }
                }.getOrNull()
                if (storedCode != null && storedCode in 200..299) {
                    runCatching { onDirectPacketStored(packet.packetId) }
                }
            } catch (_: Exception) {
                // Silent catch for offline environments
            }
        }
    }

    private fun startUsernameInboxListener(myUsername: String) {
        val customBase = activeUsernameRelayBaseUrl()
        if (customBase.isEmpty()) return
        realtimeClient.startOrReconnect(room = "inbox:$myUsername")
        startChannelRoom(force = false)
        usernameInboxJob = scope.launch(Dispatchers.IO) {
            while (isActive && isRunning) {
                if (!isInternetEnabled()) break
                pollCustomRelayInboxOnce(customBase, myUsername)
                if (isActive && isRunning && isInternetEnabled()) {
                    // When realtime WebSocket is connected, inbox wakeup notifications arrive instantaneously
                    delay(if (realtimeClient.isConnected.value) 25_000 else 3_500)
                }
            }
        }
    }

    suspend fun pollCustomRelayInboxOnce(customBase: String, myUsername: String) = withContext(Dispatchers.IO) {
        var conn: HttpURLConnection? = null
        try {
            val tok = myAuthToken().trim()
            if (tok.isBlank()) return@withContext
            val afterCursor = getInboxCursor()
            val url = URL("$customBase/v1/inbox/$myUsername?after=$afterCursor")
            conn = openBoundRelayConnection(url).apply {
                requestMethod = "GET"
                connectTimeout = 8000
                readTimeout = 8000
                setRequestProperty("Accept", "application/json")
                setRequestProperty("X-PulseMesh-Auth", tok)
                setRequestProperty("X-PM-Auth", tok)
            }
            activeInboxHttpConnection = conn
            if (conn.responseCode !in 200..299) return@withContext
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val json = JSONObject(body)
            val messages = json.optJSONArray("messages") ?: return@withContext
            var maxId = afterCursor
            for (i in 0 until messages.length()) {
                val item = messages.optJSONObject(i) ?: continue
                val id = item.optLong("id", 0L)
                val envelope = item.optString("envelope", "")
                if (envelope.isNotBlank()) {
                    processDecryptedUsernameEnvelope(envelope, myUsername)
                }
                if (id > maxId) maxId = id
            }
            if (maxId > afterCursor) {
                setInboxCursor(maxId)
                ackCustomRelayInbox(customBase, myUsername, maxId)
            }
        } catch (_: Exception) {
        } finally {
            runCatching { conn?.disconnect() }
            if (activeInboxHttpConnection === conn) {
                activeInboxHttpConnection = null
            }
        }
    }

    private fun ackCustomRelayInbox(customBase: String, myUsername: String, upToId: Long) {
        val priv = myPrivateKeyBase64()
        val tok = myAuthToken().trim()
        val sig = if (priv.isNotBlank()) {
            com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.signMessageWithEcKey(priv, "ACK|$myUsername|$upToId")
        } else ""
        if (sig.isBlank() && tok.isBlank()) return
        var conn: HttpURLConnection? = null
        try {
            val url = URL("$customBase/v1/inbox/$myUsername/ack")
            conn = openBoundRelayConnection(url).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 5000
                readTimeout = 5000
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                if (tok.isNotBlank()) {
                    setRequestProperty("X-PulseMesh-Auth", tok)
                    setRequestProperty("X-PM-Auth", tok)
                }
            }
            val payload = JSONObject().apply {
                put("upToId", upToId)
                put("sig", sig)
            }.toString()
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use {
                it.write(payload)
                it.flush()
            }
            conn.responseCode
        } catch (_: Exception) {
        } finally {
            runCatching { conn?.disconnect() }
        }
    }

    private suspend fun parseIncomingUsernameInboxLine(rawLine: String, myUsername: String) {
        if (!isInternetEnabled()) return
        try {
            val outer = JSONObject(rawLine)
            if (outer.optString("event") != "message") return
            val rawMessageStr = outer.optString("message", "")
            if (rawMessageStr.isBlank()) return
            processDecryptedUsernameEnvelope(rawMessageStr, myUsername)
        } catch (_: Exception) {
        }
    }

    private suspend fun processDecryptedUsernameEnvelope(rawEnvelope: String, myUsername: String) {
        if (!isInternetEnabled()) return
        try {
            val messageStr = com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager.decryptUsernameInboxEnvelope(
                rawEnvelope,
                myPrivateKeyBase64(),
                myUsername
            ) ?: return
            if (!messageStr.startsWith("{")) return

            val inner = JSONObject(messageStr)
            val packetId = inner.optString("id").ifBlank { inner.optString("packetId") }
            val srcNodeId = inner.optString("srcId")
                .ifBlank { inner.optString("srcNodeId") }
                .ifBlank { inner.optString("src") }
            if (packetId.isBlank() || srcNodeId.isBlank()) return
            if (OffGridBleMeshEngine.normalizeId(srcNodeId) == OffGridBleMeshEngine.normalizeId(localNodeId())) return
            if (!seenPacketIds.markIfNew(packetId)) { RelayHeardTracker.note(packetId, inner.optInt("hops", 0)); return }

            val srcCallsign = inner.optString("srcName")
                .ifBlank { inner.optString("srcCallsign") }
                .ifBlank { inner.optString("su", "Peer") }
            if (OffGridBleMeshEngine.isBlockedFakeCallsign(srcCallsign)) return

            val type = inner.optString("type").ifBlank { inner.optString("t", "E2EE_DM") }
            val payloadStr = inner.optString("payload").ifBlank { inner.optString("p", "") }
            val dstId = inner.optString("dstId")
                .ifBlank { inner.optString("dstNodeId") }
                .ifBlank { localNodeId() }

            val packet = WireMeshPacket(
                packetId = packetId,
                srcNodeId = srcNodeId,
                srcCallsign = srcCallsign,
                dstNodeId = dstId,
                type = type,
                payload = payloadStr,
                ttl = inner.optInt("ttl", 7),
                hops = inner.optInt("hops", 0),
                timestamp = inner.optLong("timestamp", inner.optLong("ts", System.currentTimeMillis())),
                sourceTransport = "HYBRID USERNAME",
                rssiDbm = null,
                senderPubKey = inner.optString("pk", "").ifBlank { inner.optString("senderPubKey", "") },
                srcUsername = inner.optString("su", ""),
                dstUsername = inner.optString("du", myUsername),
                srcEphemeralId = inner.optString("ep", ""),
                headerSig = inner.optString("sig", "")
            )
            _incomingPackets.emit(packet)
        } catch (_: Exception) {
        }
    }
}
