// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.kostadinosk.pulsemesh.crypto.AppLockManager
import com.kostadinosk.pulsemesh.crypto.AppLockTimeout
import com.kostadinosk.pulsemesh.crypto.DoubleRatchetEngine
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.model.*
import com.kostadinosk.pulsemesh.service.CompactMeshProtocol
import com.kostadinosk.pulsemesh.service.ConnectionDoctor
import com.kostadinosk.pulsemesh.service.DtnCourierEngine
import com.kostadinosk.pulsemesh.util.PersistentChatManager
import com.kostadinosk.pulsemesh.viewmodel.controllers.*
import com.kostadinosk.pulsemesh.service.TacticalAudioService
import com.kostadinosk.pulsemesh.service.BleTxDiagnosticState
import com.kostadinosk.pulsemesh.service.LiveBleRadioService
import com.kostadinosk.pulsemesh.service.RawBleDeviceRecord
import com.kostadinosk.pulsemesh.util.DetectedHardwareInfo
import com.kostadinosk.pulsemesh.util.DevicePreferences
import com.kostadinosk.pulsemesh.util.HardwareDetector
import com.kostadinosk.pulsemesh.util.HardwareMismatchReport
import com.kostadinosk.pulsemesh.util.RootDetector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random

/** Handles `DtnController.TYPE_DTN_BLOOM_SYNC`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleDtnBloomSync(c: IncomingPacketContext): Boolean {
    with(c) {
        val missing = dtnController.onRemoteBloomSyncReceived(packet.payload)
        if (missing.isNotEmpty()) {
            viewModelScope.launch(Dispatchers.IO) {
                for (bundle in missing) {
                    sendOmniPacket(bundle)
                    delay(80L)
                }
            }
        }
    }
    return true
}

/** Handles `DtnController.TYPE_DTN_CUSTODY_ACK`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleDtnCustodyAck(c: IncomingPacketContext): Boolean {
    with(c) {
        val remaining = dtnController.onCustodyAckReceived(packet.payload.trim())
        _uiState.update { it.copy(pendingDtnCount = remaining) }
    }
    return true
}

/** Handles `ChunkedFileTransferManager.TYPE_FILE_OFFER`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleFileOffer(c: IncomingPacketContext): Boolean {
    with(c) {
        chunkedFileTransferManager.handleIncomingOffer(packet.payload, "dm_${canonicalSrcId}")
    }
    return true
}

/** Handles `ChunkedFileTransferManager.TYPE_FILE_CHUNK`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleFileChunk(c: IncomingPacketContext): Boolean {
    with(c) {
        chunkedFileTransferManager.handleIncomingChunk(packet.payload)?.let { done ->
            val isChunkedVoiceNote = done.mimeType.equals("audio/pulsemesh-voicenote", ignoreCase = true)
            val resolvedContent = if (isChunkedVoiceNote) {
                val rawText = runCatching { java.io.File(done.blobPath).readText(Charsets.UTF_8).trim() }.getOrDefault("")
                val fbKey = packet.senderPubKey.ifBlank { prefs.getPendingChangedPeerPublicKey(canonicalSrcId).orEmpty() }
                when {
                    rawText.startsWith(DoubleRatchetEngine.ENVELOPE_PREFIX) || rawText.startsWith("E2EE_ECDH_V2:") -> {
                        val pk = prefs.getPeerPublicKey(canonicalSrcId) ?: fbKey
                        decryptDmWithRatchetOrEcdh(canonicalSrcId, pk, rawText, fbKey)
                    }
                    else -> rawText.ifBlank { "[[PM_FILE]]:${done.fileName} (${done.totalBytes}B)" }
                }
            } else {
                "[[PM_FILE]]:${done.fileName} (${done.totalBytes}B)"
            }
            val vnParsed = if (isChunkedVoiceNote) com.kostadinosk.pulsemesh.voice.VoiceNoteEngine.parsePayload(resolvedContent) else null
            val mediaPacket = MeshPacket(
                id = done.transferId,
                sourceId = canonicalSrcId,
                destId = packet.dstNodeId,
                sourceCallsign = effectiveCallsign,
                type = PacketType.TEXT,
                content = resolvedContent,
                hops = receivedHops,
                rssiDbm = resolvedRssiDbm,
                transport = resolvedTransport,
                rawHexBadge = "[${done.transferId} | $canonicalSrcId | ${if (isChunkedVoiceNote) "VOICENOTE" else "FILE"} ${done.sha256.take(8)}]",
                isIncoming = true,
                timestamp = packet.timestamp,
                attachmentPath = if (isChunkedVoiceNote) "" else done.blobPath,
                attachmentMime = done.mimeType,
                attachmentName = if (isChunkedVoiceNote) "" else done.fileName,
                attachmentSizeBytes = done.totalBytes,
                voiceDurationMs = vnParsed?.durationMs ?: 0L
            )
            persistentChatManager.savePacket(done.threadId, mediaPacket)
            refreshConversationsList()
            val ackPayload = org.json.JSONObject().put("tid", done.transferId).toString()
            sendMeshPacket(
                com.kostadinosk.pulsemesh.service.WireMeshPacket(
                    packetId = "fack_${done.transferId}",
                    srcNodeId = state.localNodeId,
                    srcCallsign = state.operatorCallsign,
                    dstNodeId = canonicalSrcId,
                    type = ChunkedFileTransferManager.TYPE_FILE_ACK,
                    payload = ackPayload
                )
            )
        }
    }
    return true
}

/** Handles `ChunkedFileTransferManager.TYPE_FILE_ACK`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleFileAck(c: IncomingPacketContext): Boolean {
    with(c) {
        chunkedFileTransferManager.handleIncomingAck(packet.payload)
    }
    return true
}

/** Handles `"TILE_REQ"`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleTileReq(c: IncomingPacketContext): Boolean {
    with(c) {
        // Gateway Peer serves offline neighbors' map tile requests over BLE/Wi-Fi Direct!
        if (state.isInternetEnabled && state.internetGatewayBridgeEnabled && hasValidatedOsInternet()) {
            runCatching {
                val obj = org.json.JSONObject(packet.payload)
                val z = obj.optInt("z", -1)
                val x = obj.optInt("x", -1)
                val y = obj.optInt("y", -1)
                if (z in 0..19 && x >= 0 && y >= 0) {
                    viewModelScope.launch(Dispatchers.IO) {
                        val pngBytes = com.kostadinosk.pulsemesh.util.NativeTileMapManager.fetchTileBytesOnline(
                            context = getApplication(),
                            z = z,
                            x = x,
                            y = y
                        )
                        if (pngBytes != null && pngBytes.size in 32..65536) {
                            val b64 = android.util.Base64.encodeToString(pngBytes, android.util.Base64.NO_WRAP)
                            val payloadJson = org.json.JSONObject().apply {
                                put("z", z)
                                put("x", x)
                                put("y", y)
                                put("b64", b64)
                            }.toString()
                            val replyPkt = com.kostadinosk.pulsemesh.service.WireMeshPacket(
                                packetId = "tile_${z}_${x}_${y}_${System.currentTimeMillis() and 0xFFFF}",
                                srcNodeId = state.localNodeId,
                                srcCallsign = state.operatorCallsign,
                                dstNodeId = canonicalSrcId,
                                type = "MAP_TILE_SYNC",
                                payload = payloadJson,
                                ttl = 3,
                                hops = 0,
                                isGateway = true
                            )
                            val replyJson = org.json.JSONObject().apply {
                                put("id", replyPkt.packetId)
                                put("packetId", replyPkt.packetId)
                                put("type", "MAP_TILE_SYNC")
                                put("t", "MAP_TILE_SYNC")
                                put("srcId", replyPkt.srcNodeId)
                                put("src", replyPkt.srcNodeId)
                                put("srcName", replyPkt.srcCallsign)
                                put("cs", replyPkt.srcCallsign)
                                put("dstId", replyPkt.dstNodeId)
                                put("dst", replyPkt.dstNodeId)
                                put("ttl", replyPkt.ttl)
                                put("hops", 0)
                                put("gw", true)
                                put("payload", payloadJson)
                                put("p", payloadJson)
                            }.toString()
                            autoHotspotNegotiator.sendPacket(replyJson)
                            offGridBleEngine.broadcastPacketChunked(replyPkt)
                        }
                    }
                }
            }
        }
    }
    return true
}

/** Handles `"MAP_TILE_SYNC"`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleMapTileSync(c: IncomingPacketContext): Boolean {
    with(c) {
        runCatching {
            val obj = org.json.JSONObject(packet.payload)
            val z = obj.optInt("z", -1)
            val x = obj.optInt("x", -1)
            val y = obj.optInt("y", -1)
            val b64 = obj.optString("b64", "")
            if (z in 0..19 && x >= 0 && y >= 0 && b64.isNotBlank()) {
                viewModelScope.launch(Dispatchers.IO) {
                    val ok = com.kostadinosk.pulsemesh.util.NativeTileMapManager.importCachedTileChunk(
                        context = getApplication(),
                        z = z,
                        x = x,
                        y = y,
                        base64Png = b64
                    )
                    if (ok) {
                        _uiState.update {
                            it.copy(
                                p2pTileSyncStatus = "Received offline map tile z=$z/$x/$y from $effectiveCallsign"
                            )
                        }
                    }
                }
            }
        }
    }
    return true
}

/** Handles `"TRAIL_SYNC"`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleTrailSync(c: IncomingPacketContext): Boolean {
    with(c) {
        runCatching {
            val arr = org.json.JSONArray(packet.payload)
            val incomingPts = mutableListOf<BreadcrumbPoint>()
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val lat = item.optDouble("lat", Double.NaN)
                val lon = item.optDouble("lon", Double.NaN)
                if (!lat.isNaN() && !lon.isNaN()) {
                    incomingPts.add(
                        BreadcrumbPoint(
                            lat = lat,
                            lon = lon,
                            altM = item.optDouble("altM", 0.0),
                            timestamp = item.optLong("ts", System.currentTimeMillis())
                        )
                    )
                }
            }
            if (incomingPts.isNotEmpty()) {
                val merged = (_uiState.value.breadcrumbs + incomingPts).takeLast(500)
                prefs.saveBreadcrumbs(merged)
                _uiState.update { it.copy(breadcrumbs = merged) }
            }
        }
    }
    return true
}
