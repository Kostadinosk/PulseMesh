// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel

import androidx.lifecycle.viewModelScope
import com.kostadinosk.pulsemesh.crypto.DoubleRatchetEngine
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.model.*
import com.kostadinosk.pulsemesh.service.FileOffer
import com.kostadinosk.pulsemesh.service.PeerKeyPolicy
import com.kostadinosk.pulsemesh.viewmodel.controllers.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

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
        markOutgoingRelayed(packet.payload.trim())
        val remaining = dtnController.onCustodyAckReceived(packet.payload.trim())
        _uiState.update { it.copy(pendingDtnCount = remaining) }
    }
    return true
}

private const val VOICE_NOTE_MIME = "audio/pulsemesh-voicenote"

/** True if [payload] is a direct message's ciphertext. */
internal fun isDmCiphertext(payload: String): Boolean =
    payload.startsWith(DoubleRatchetEngine.ENVELOPE_PREFIX_V3) ||
        payload.startsWith(DoubleRatchetEngine.ENVELOPE_PREFIX) ||
        payload.startsWith("E2EE_ECDH_V2:")

private fun sha256Start(text: String): String = java.security.MessageDigest.getInstance("SHA-256")
    .digest(text.toByteArray(Charsets.UTF_8)).take(8).joinToString("") { "%02x".format(it) }

/** [wanted] unless the chat has it: senders choose IDs, and a file must not replace another entry. */
private fun MeshViewModel.freeEntryId(thread: String, wanted: String, seed: String): String =
    if (wanted.isNotBlank() && !persistentChatManager.hasPacket(thread) { it.id == wanted }) wanted else "file_$seed"

/**
 * The entry for a file whose offer arrived in an encrypted message of [c]'s sender, in place of that [message].
 * Its chunks can follow. Null if this file is in the chat already.
 */
internal fun MeshViewModel.fileEntry(c: IncomingPacketContext, offer: FileOffer, thread: String, message: MeshPacket): MeshPacket? {
    val fingerprint = sha256Start(android.util.Base64.encodeToString(offer.key, android.util.Base64.NO_WRAP))
    val mark = "E2EE FILE $fingerprint]"
    if (persistentChatManager.hasPacket(thread) { it.rawHexBadge.endsWith(mark) }) return null
    val id = freeEntryId(thread, message.id, fingerprint)
    return message.copy(
        id = id,
        content = "[[PM_FILE]]:${offer.name} (${offer.size}B)",
        rawHexBadge = "[$id | ${c.canonicalSrcId}->${message.destId} | $mark",
        attachmentMime = offer.mime,
        attachmentName = offer.name,
        attachmentSizeBytes = offer.size
    )
}

/**
 * The chat for a file whose offer came in the clear, or null if it is not taken. The chat that the offer names says
 * nothing, except which of the two public channels is meant.
 */
private fun MeshViewModel.plainOfferThread(c: IncomingPacketContext, offer: org.json.JSONObject): String? = with(c) {
    val dst = packet.dstNodeId.trim()
    val isVoiceNote = offer.optString("mime").equals(VOICE_NOTE_MIME, ignoreCase = true)
    val isMyGroup = (state.meshGroups + prefs.loadMeshGroups())
        .any { group -> group.groupId == dst && group.memberIds.any { normalizeId(it) == normSelf } }
    when {
        dst.equals("ALL", ignoreCase = true) || dst.equals("BROADCAST", ignoreCase = true) ->
            if (offer.optString("threadId") == "channel_encrypted") "channel_encrypted" else "channel_primary"
        // A voice note in chunks is encrypted already. It is stored only if it opens.
        isVoiceNote && dst == "ENC_TACNET" -> "channel_encrypted"
        isVoiceNote && isMyGroup -> "group_$dst"
        isVoiceNote && normalizeId(dst) == normSelf -> "dm_$canonicalSrcId"
        // A file of 2.4.9, not encrypted: only one that names this phone's full ID.
        PeerKeyPolicy.idHex(dst) == PeerKeyPolicy.idHex(state.localNodeId) -> "dm_$canonicalSrcId"
        else -> null
    }
}

/** Handles `ChunkedFileTransferManager.TYPE_FILE_OFFER`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleFileOffer(c: IncomingPacketContext): Boolean {
    with(c) {
        val offer = runCatching { org.json.JSONObject(packet.payload) }.getOrNull() ?: return true
        val thread = plainOfferThread(c, offer) ?: return true
        chunkedFileTransferManager.handleIncomingOffer(packet.payload, thread, canonicalSrcId)
    }
    return true
}

/** Handles `ChunkedFileTransferManager.TYPE_FILE_CHUNK`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleFileChunk(c: IncomingPacketContext): Boolean {
    with(c) {
        // A refused chunk must not use up the packet ID of the real one.
        val done = chunkedFileTransferManager.handleIncomingChunk(packet.payload, canonicalSrcId) {
            forgetSeenPacketId(packet.packetId)
        } ?: return true
        if (done.state != FileTransferState.COMPLETED) return true
        when {
            done.entryId.isNotBlank() -> persistentChatManager.setAttachment(done.threadId, done.entryId, done.blobPath)
            done.mimeType.equals(VOICE_NOTE_MIME, ignoreCase = true) -> if (!storeChunkedVoiceNote(c, done)) return true
            else -> storePlainFile(c, done)
        }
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
    return true
}

private fun IncomingPacketContext.entryOfTransfer(id: String, content: String, badge: String) = MeshPacket(
    id = id,
    sourceId = canonicalSrcId,
    destId = packet.dstNodeId,
    sourceCallsign = effectiveCallsign,
    type = PacketType.TEXT,
    content = content,
    hops = receivedHops,
    rssiDbm = resolvedRssiDbm,
    transport = resolvedTransport,
    rawHexBadge = badge,
    isIncoming = true,
    timestamp = packet.timestamp
)

/** A file that came in the clear: of a public channel, or of a phone with 2.4.9. */
private fun MeshViewModel.storePlainFile(c: IncomingPacketContext, done: FileTransferProgress) {
    // "NOT ENCRYPTED" is what the chat shows. Such a file proves nothing about who sent it.
    val mark = (if (done.threadId.startsWith("channel_")) "" else "NOT ENCRYPTED | ") + "FILE ${done.sha256.take(8)}]"
    val seed = sha256Start("${done.transferId}|${c.canonicalSrcId}")
    val isHere = persistentChatManager.hasPacket(done.threadId) {
        (it.id == done.transferId || it.id == "file_$seed") && it.isIncoming && it.rawHexBadge.endsWith(mark)
    }
    if (isHere) return
    val id = freeEntryId(done.threadId, done.transferId, seed)
    val entry = c.entryOfTransfer(
        id, "[[PM_FILE]]:${done.fileName} (${done.totalBytes}B)", "[$id | ${c.canonicalSrcId} | $mark"
    )
    persistentChatManager.savePacket(
        done.threadId,
        entry.copy(
            attachmentPath = done.blobPath,
            attachmentMime = done.mimeType,
            attachmentName = done.fileName,
            attachmentSizeBytes = done.totalBytes
        )
    )
}

/** The text of a voice note that arrived in chunks, or null if it does not open with the chat's key. */
private fun MeshViewModel.openVoiceNote(c: IncomingPacketContext, thread: String, raw: String): String? = when {
    thread.startsWith("dm_") -> raw.takeIf { isDmCiphertext(it) }
        ?.let { decryptFromContact(c, it) }?.takeIf { !it.isDecryptionFailure }?.plaintext
    thread.startsWith("group_") -> prefs.getGroupAesKey(thread.removePrefix("group_"))
        ?.let { TacticalE2eeManager.decryptWithGroupKey(raw, it) }?.takeUnless { it.startsWith("[Group ") }
    thread == "channel_encrypted" -> raw.split(":").takeIf { raw.startsWith("ENC:") && it.size >= 5 }?.let {
        TacticalE2eeManager.decrypt(
            com.kostadinosk.pulsemesh.crypto.EncryptedPayload(it[1], it[2], it[3], it[4]), "TACNET_SHARED_SECRET_KEY_001"
        )
    }
    else -> raw
}

/** Stores a voice note that arrived in chunks, as older versions and this one send them. False if it is not stored. */
private fun MeshViewModel.storeChunkedVoiceNote(c: IncomingPacketContext, done: FileTransferProgress): Boolean {
    val raw = chunkedFileTransferManager.readEncryptedAttachment(done.blobPath)?.let { String(it, Charsets.UTF_8).trim() }
    chunkedFileTransferManager.deleteAttachment(done.blobPath)
    // The transfer has the ID of the message itself, which can have arrived already or still arrive.
    if (raw.isNullOrBlank() || persistentChatManager.hasPacket(done.threadId) { it.id == done.transferId && it.isIncoming }) {
        return false
    }
    if (!recordPacketIdIfNew(done.transferId)) return false
    val text = openVoiceNote(c, done.threadId, raw)
    if (text.isNullOrBlank()) {
        forgetSeenPacketId(done.transferId)
        return false
    }
    val mark = if (done.threadId.startsWith("channel_")) "VOICENOTE ${done.sha256.take(8)}" else "E2EE VOICENOTE"
    val entry = c.entryOfTransfer(done.transferId, text, "[${done.transferId} | ${c.canonicalSrcId} | $mark]")
    persistentChatManager.savePacket(
        done.threadId,
        entry.copy(
            attachmentMime = done.mimeType,
            attachmentSizeBytes = done.totalBytes,
            voiceDurationMs = com.kostadinosk.pulsemesh.voice.VoiceNoteEngine.parsePayload(text)?.durationMs ?: 0L
        )
    )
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
        if (state.isInternetEnabled && hasValidatedOsInternet()) {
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
