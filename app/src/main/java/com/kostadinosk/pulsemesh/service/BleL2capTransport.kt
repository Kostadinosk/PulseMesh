// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.service

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.os.Build
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import kotlinx.coroutines.*
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

/**
 * BLE L2CAP Connection-Oriented Channel (CoC) Primary High-Throughput Transport (Android 10+ / API 29+).
 *
 * Security & wire framing (v2.1.8 Task 3):
 * - Uses insecure (no system pairing) L2CAP sockets (`listenUsingInsecureL2capChannel` / `createInsecureL2capChannel`); payloads are signed and encrypted by the app.
 * - Length-prefixed binary framing: `[version=0x02][frameType][uint32_be length][payload]` (zero newline framing).
 * - Carries compact `PMB2` binary as the sole data format (`FRAME_TYPE_DATA_PMB2 = 0x02`).
 * - Enforces an application-layer ECDSA P-256 authenticated handshake (`FRAME_TYPE_HANDSHAKE = 0x01`)
 *   before any data frame is accepted; unauthenticated data frames are dropped and close the link.
 */
class BleL2capTransport(
    private val scope: CoroutineScope,
    private val bluetoothAdapterProvider: () -> BluetoothAdapter?,
    private val isBleReady: () -> Boolean,
    private val onJsonLineReceived: (line: String, device: BluetoothDevice?) -> Unit,
    private val onActiveChannelsChanged: (count: Int, localPsm: Int) -> Unit = { _, _ -> },
    private val localIdentityProvider: () -> Triple<String, String, String> = { Triple("", "", "") },
    private val localCapabilitiesProvider: () -> Int = { 0 },
    private val onPeerAuthenticated: (peerNodeId: String, peerPubKeyB64: String, peerCapabilities: Int) -> Unit = { _, _, _ -> }
) {
    companion object {
        const val WIRE_VERSION: Byte = 0x02
        const val FRAME_TYPE_HANDSHAKE: Byte = 0x01
        const val FRAME_TYPE_DATA_PMB2: Byte = 0x02
        const val MAX_FRAME_BYTES: Int = 65_536
        private const val HANDSHAKE_PREFIX = "PM_L2CAP_HS_V2"
        private val secureRandom = SecureRandom()

        data class L2capFrame(
            val version: Byte,
            val frameType: Byte,
            val payload: ByteArray
        )

        data class HandshakeVerificationResult(
            val ok: Boolean,
            val nodeId: String = "",
            val publicKeyBase64: String = "",
            val capabilitiesMask: Int = 0
        )

        fun writeLengthPrefixedFrame(out: OutputStream, frameType: Byte, payload: ByteArray) {
            require(payload.size <= MAX_FRAME_BYTES) { "L2CAP frame exceeds $MAX_FRAME_BYTES bytes" }
            val dos = DataOutputStream(out)
            dos.writeByte(WIRE_VERSION.toInt())
            dos.writeByte(frameType.toInt())
            dos.writeInt(payload.size)
            if (payload.isNotEmpty()) {
                dos.write(payload)
            }
            dos.flush()
        }

        fun readLengthPrefixedFrame(inp: InputStream): L2capFrame? {
            val dis = DataInputStream(inp)
            val verByte = inp.read()
            if (verByte == -1) return null
            if (verByte.toByte() != WIRE_VERSION) return null
            val typeByte = inp.read()
            if (typeByte == -1) return null
            val len = runCatching { dis.readInt() }.getOrNull() ?: return null
            if (len < 0 || len > MAX_FRAME_BYTES) return null
            val payload = ByteArray(len)
            if (len > 0) {
                runCatching { dis.readFully(payload) }.getOrElse { return null }
            }
            return L2capFrame(WIRE_VERSION, typeByte.toByte(), payload)
        }

        fun buildSignedHandshakePayload(
            nodeId: String,
            publicKeyB64: String,
            privateKeyB64: String,
            capabilitiesMask: Int
        ): ByteArray? {
            if (nodeId.isBlank() || publicKeyB64.isBlank() || privateKeyB64.isBlank()) return null
            val nonceBytes = ByteArray(16).also { secureRandom.nextBytes(it) }
            val nonceHex = nonceBytes.joinToString("") { "%02x".format(it) }
            val canonical = "$HANDSHAKE_PREFIX|$nodeId|$nonceHex|$capabilitiesMask"
            val sig = TacticalE2eeManager.signMessageWithEcKey(privateKeyB64, canonical)
            if (sig.isBlank()) return null
            return JSONObject().apply {
                put("v", 2)
                put("nodeId", nodeId)
                put("pub", publicKeyB64)
                put("nonce", nonceHex)
                put("caps", capabilitiesMask)
                put("sig", sig)
            }.toString().toByteArray(Charsets.UTF_8)
        }

        fun verifySignedHandshakePayload(payload: ByteArray): HandshakeVerificationResult {
            return runCatching {
                val obj = JSONObject(String(payload, Charsets.UTF_8))
                if (obj.optInt("v", 0) != 2) return@runCatching HandshakeVerificationResult(false)
                val nodeId = obj.optString("nodeId").trim()
                val pub = obj.optString("pub").trim()
                val nonce = obj.optString("nonce").trim()
                val caps = obj.optInt("caps", 0)
                val sig = obj.optString("sig").trim()
                if (nodeId.isEmpty() || pub.isEmpty() || nonce.length < 16 || sig.isEmpty()) {
                    return@runCatching HandshakeVerificationResult(false)
                }
                val canonical = "$HANDSHAKE_PREFIX|$nodeId|$nonce|$caps"
                val valid = TacticalE2eeManager.verifyEcSignature(pub, canonical, sig)
                if (valid) {
                    HandshakeVerificationResult(true, nodeId, pub, caps)
                } else {
                    HandshakeVerificationResult(false)
                }
            }.getOrDefault(HandshakeVerificationResult(false))
        }
    }

    @Volatile
    var localPsm: Int = 0
        private set

    private class ChannelState(
        val socket: BluetoothSocket,
        @Volatile var authenticated: Boolean = false,
        @Volatile var peerNodeId: String = "",
        @Volatile var peerCapabilitiesMask: Int = 0
    )

    private var serverSocket: BluetoothServerSocket? = null
    private var acceptJob: Job? = null
    private val activeChannels = ConcurrentHashMap<String, ChannelState>()
    private val pendingConnects: MutableSet<String> = ConcurrentHashMap.newKeySet()

    val connectedDeviceCount: Int
        get() = activeChannels.count { it.value.socket.isConnected && it.value.authenticated }

    fun hasActiveChannel(): Boolean = activeChannels.values.any { it.socket.isConnected && it.authenticated }

    /** True if [nodeId] is the phone at the other end of a channel. A group or "ALL" is nobody's. */
    fun reaches(nodeId: String): Boolean = activeChannels.values.any {
        it.socket.isConnected && it.authenticated && it.peerNodeId.isNotBlank() &&
            PeerKeyPolicy.idHex(it.peerNodeId) == PeerKeyPolicy.idHex(nodeId)
    }

    @SuppressLint("MissingPermission")
    fun startServer() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        if (acceptJob?.isActive == true && serverSocket != null && localPsm > 0) return
        if (!isBleReady()) return

        acceptJob?.cancel()
        acceptJob = scope.launch(Dispatchers.IO) {
            runCatching {
                val adapter = bluetoothAdapterProvider() ?: return@launch
                // Insecure (no pairing) BLE L2CAP CoC server socket (API 29+); the app encrypts payloads itself
                val srv = adapter.listenUsingInsecureL2capChannel()
                serverSocket = srv
                localPsm = srv.psm
                ConnectionDoctor.record("L2CAP", "L2CAP_SERVER_STARTED", "psm=${srv.psm}")
                onActiveChannelsChanged(connectedDeviceCount, localPsm)

                while (isActive) {
                    val sock = runCatching { srv.accept() }.getOrNull() ?: break
                    ConnectionDoctor.record("L2CAP", "L2CAP_ACCEPTED", "inbound channel")
                    val addr = sock.remoteDevice?.address ?: "l2cap_${System.currentTimeMillis()}"
                    registerSocket(addr, sock)
                }
            }.onFailure {
                localPsm = 0
                ConnectionDoctor.record("L2CAP", "L2CAP_SERVER_FAILED", it.javaClass.simpleName + ": " + (it.message ?: "").take(60))
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun connectToPeerIfNeeded(device: BluetoothDevice, remotePsm: Int) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        if (remotePsm <= 0 || !isBleReady()) return
        val addr = device.address ?: return
        val existing = activeChannels[addr]
        if (existing != null && existing.socket.isConnected) return
        if (!pendingConnects.add(addr)) return

        scope.launch(Dispatchers.IO) {
            try {
                // Insecure (no pairing) BLE L2CAP CoC client socket (API 29+); the app encrypts payloads itself
                ConnectionDoctor.record("L2CAP", "L2CAP_CONNECT_START", "psm=$remotePsm")
                val sock = device.createInsecureL2capChannel(remotePsm)
                var connectError: Throwable? = null
                val finished = withTimeoutOrNull(2500L) {
                    runCatching { sock.connect() }.onFailure { connectError = it }
                }
                if (sock.isConnected) {
                    ConnectionDoctor.record("L2CAP", "L2CAP_CONNECTED", "psm=$remotePsm")
                    registerSocket(addr, sock)
                } else {
                    val why = connectError?.let { it.javaClass.simpleName + ": " + (it.message ?: "").take(60) }
                        ?: if (finished == null) "timeout 2.5s" else "not connected"
                    ConnectionDoctor.record("L2CAP", "L2CAP_CONNECT_FAILED", why)
                    runCatching { sock.close() }
                }
            } catch (t: Throwable) {
                // Transient L2CAP connect error; the GATT tier remains active. Record why.
                ConnectionDoctor.record("L2CAP", "L2CAP_CONNECT_ERROR", t.javaClass.simpleName + ": " + (t.message ?: "").take(60))
            } finally {
                pendingConnects.remove(addr)
            }
        }
    }

    private fun registerSocket(addr: String, socket: BluetoothSocket) {
        val state = ChannelState(socket = socket, authenticated = false)
        val old = activeChannels.put(addr, state)
        if (old != null && old.socket !== socket) {
            runCatching { old.socket.close() }
        }

        // Immediately send our signed application-layer handshake frame
        val (myNodeId, myPub, myPriv) = localIdentityProvider()
        val hsBytes = buildSignedHandshakePayload(myNodeId, myPub, myPriv, localCapabilitiesProvider())
        if (hsBytes != null) {
            runCatching {
                synchronized(socket.outputStream) {
                    writeLengthPrefixedFrame(socket.outputStream, FRAME_TYPE_HANDSHAKE, hsBytes)
                }
            }
        }

        scope.launch(Dispatchers.IO) {
            try {
                val bis = BufferedInputStream(socket.inputStream, 8192)
                while (isActive && socket.isConnected) {
                    val frame = readLengthPrefixedFrame(bis) ?: break
                    when (frame.frameType) {
                        FRAME_TYPE_HANDSHAKE -> {
                            val res = verifySignedHandshakePayload(frame.payload)
                            if (!res.ok) {
                                break // Fail closed on invalid handshake signature
                            }
                            state.authenticated = true
                            state.peerNodeId = res.nodeId
                            state.peerCapabilitiesMask = res.capabilitiesMask
                            onPeerAuthenticated(res.nodeId, res.publicKeyBase64, res.capabilitiesMask)
                            onActiveChannelsChanged(connectedDeviceCount, localPsm)
                        }
                        FRAME_TYPE_DATA_PMB2 -> {
                            if (!state.authenticated) {
                                break // Never accept unauthenticated data frames
                            }
                            val decoded = CompactMeshProtocol.decodeCompact(frame.payload, "BLE L2CAP (PMB2)")
                            if (decoded != null) {
                                onJsonLineReceived(CompactMeshProtocol.toCanonicalJson(decoded), socket.remoteDevice)
                            }
                        }
                        else -> break
                    }
                }
            } catch (_: Throwable) {
                // Socket closed
            } finally {
                activeChannels.remove(addr, state)
                runCatching { socket.close() }
                onActiveChannelsChanged(connectedDeviceCount, localPsm)
            }
        }
    }

    /**
     * Broadcasts a compact binary `PMB2` length-prefixed frame across all authenticated BLE L2CAP CoC sockets.
     */
    fun sendCompactOrJson(packet: WireMeshPacket, @Suppress("UNUSED_PARAMETER") useCompactBinary: Boolean = true): Boolean {
        // L2CAP carries only the binary format. Returning false sends the caller to GATT.
        if (!CompactMeshProtocol.canCarry(packet)) return false
        val binaryPmb2 = CompactMeshProtocol.encodeCompact(packet)
        return sendBinaryPmb2Frame(binaryPmb2)
    }

    fun sendBinaryPmb2Frame(pmb2Bytes: ByteArray): Boolean {
        if (activeChannels.isEmpty() || pmb2Bytes.isEmpty() || pmb2Bytes.size > MAX_FRAME_BYTES) return false
        var sentAny = false

        for ((addr, ch) in activeChannels) {
            if (!ch.socket.isConnected) {
                activeChannels.remove(addr, ch)
                continue
            }
            if (!ch.authenticated) continue
            val ok = runCatching {
                val out: OutputStream = ch.socket.outputStream
                synchronized(out) {
                    writeLengthPrefixedFrame(out, FRAME_TYPE_DATA_PMB2, pmb2Bytes)
                }
                true
            }.getOrDefault(false)
            if (ok) {
                sentAny = true
            } else {
                activeChannels.remove(addr, ch)
                runCatching { ch.socket.close() }
            }
        }
        return sentAny
    }

    /**
     * Legacy bridge helper: encodes a JSON mesh line into compact binary `PMB2` before sending over L2CAP.
     */
    fun sendJsonLine(jsonString: String): Boolean {
        val pkt = CompactMeshProtocol.decodeLineAuto(jsonString, "BLE L2CAP") ?: return false
        return sendCompactOrJson(pkt, useCompactBinary = true)
    }

    fun stop() {
        acceptJob?.cancel()
        acceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        localPsm = 0
        for ((_, ch) in activeChannels) {
            runCatching { ch.socket.close() }
        }
        activeChannels.clear()
        pendingConnects.clear()
        onActiveChannelsChanged(0, 0)
    }
}
