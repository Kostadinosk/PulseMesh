// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel

import androidx.lifecycle.viewModelScope
import com.kostadinosk.pulsemesh.crypto.DoubleRatchetEngine
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.model.*
import com.kostadinosk.pulsemesh.service.FileCrypto
import com.kostadinosk.pulsemesh.service.FileOffer
import com.kostadinosk.pulsemesh.service.PeerKeyPolicy
import com.kostadinosk.pulsemesh.viewmodel.controllers.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Handles `DtnController.TYPE_DTN_BLOOM_SYNC`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleDtnBloomSync(c: IncomingPacketContext): Boolean {
    with(c) {
        val missing = missingFor(packet.srcNodeId, packet.payload)
        if (missing.isNotEmpty()) {
            viewModelScope.launch(Dispatchers.IO) {
                for (bundle in missing) {
                    if (isHandedTo(bundle, packet.srcNodeId)) sendOmniPacket(bundle)
                    delay(80L)
                }
            }
        }
    }
    return true
}

private const val VOICE_NOTE_MIME = ChunkedFileTransferManager.VOICE_NOTE_MIME

/** A file that is offered again goes in a message with the entry's ID, this mark and something new. */
internal const val RETRY_MARK = "~r"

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
 * True if the user has dealt with this chat: files in it are trusted more. For a contact, the user has written to them
 * or verified them. Anyone can add this phone to a group, so a group counts only if the user created it or wrote in it.
 */
internal fun MeshViewModel.isKnownChat(thread: String): Boolean {
    if (thread.startsWith("group_")) return persistentChatManager.hasPacket(thread) { !it.isIncoming }
    if (!thread.startsWith("dm_")) return false
    val id = thread.removePrefix("dm_")
    return prefs.isPeerExplicitlyVerified(id) ||
        persistentChatManager.hasPacket(thread) { !it.isIncoming && it.showsChatIsWithSomeone(id) }
}

/**
 * Takes a file offer that arrived in an encrypted message of [c]'s sender. True if the file is new: then its entry is
 * saved in place of [message]. A file that was offered before gets no second entry.
 */
internal fun MeshViewModel.takeFileOffer(c: IncomingPacketContext, offer: FileOffer, thread: String, message: MeshPacket): Boolean {
    // An offer that is sent again names the message that offered the file first. Only its sender can use that name.
    val ref = offer.ref.ifEmpty { FileCrypto.refOf(message.id) }
    val mark = "E2EE FILE ${sha256Start("${c.canonicalSrcId}|$ref")}]"
    val known = persistentChatManager.findPackets(thread) { it.isIncoming && it.rawHexBadge.endsWith(mark) }.firstOrNull()
    if (known != null) {
        // The same file, offered again: only its chunks can be missing.
        val isSameFile = offer.size == known.attachmentSizeBytes && offer.name == known.attachmentName
        when {
            known.isUnsent || !isSameFile -> Unit
            known.attachmentPath.isNotBlank() -> {
                chunkedFileTransferManager.markDone(offer.transferId)
                sendFileAck(c, offer.transferId, FileCrypto.ackProof(offer.key, offer.transferId))
            }
            else -> openFile(c, offer, thread, known.id)
        }
        return false
    }
    // The same key under another name: an offer of a group, passed off as someone else's.
    val key = sha256Start(android.util.Base64.encodeToString(offer.key, android.util.Base64.NO_WRAP))
    val sameKey = Regex(""" \| KEY $key \| E2EE FILE [0-9a-f]{16}]$""")
    if (persistentChatManager.hasPacket(thread) { sameKey.containsMatchIn(it.rawHexBadge) }) return false

    val id = freeEntryId(thread, message.id.substringBeforeLast(RETRY_MARK), key)
    persistentChatManager.savePacket(
        thread,
        message.copy(
            id = id,
            content = "[[PM_FILE]]:${offer.name} (${offer.size}B)",
            rawHexBadge = "[${badgeId(id)} | ${badgeText(c.canonicalSrcId)}->${badgeText(message.destId)}${writerNote(c.identityId)}" +
                "${packetNote(c.packet.payload)} | KEY $key | $mark",
            attachmentMime = offer.mime,
            attachmentName = offer.name,
            attachmentSizeBytes = offer.size
        )
    )
    if (applyHeldChanges(c, thread, id)?.isUnsent == true) return false
    openFile(c, offer, thread, id)
    return true
}

private fun MeshViewModel.openFile(c: IncomingPacketContext, offer: FileOffer, thread: String, entryId: String) {
    chunkedFileTransferManager
        .openEncryptedTransfer(offer, thread, c.canonicalSrcId, entryId, isKnownChat(thread))
        ?.let { finishFile(c, it) }
}

/**
 * The chat for a file whose offer came in the clear, or null if it is not taken. The chat that the offer names says
 * nothing, except which of the two public channels is meant.
 */
private fun MeshViewModel.plainOfferThread(c: IncomingPacketContext, offer: org.json.JSONObject): String? = with(c) {
    val dst = packet.dstNodeId.trim()
    val isVoiceNote = offer.optString("mime").equals(VOICE_NOTE_MIME, ignoreCase = true)
    val isMyGroup = isMyGroup(c, dst)
    when {
        dst.equals("ALL", ignoreCase = true) || dst.equals("BROADCAST", ignoreCase = true) ->
            if (offer.optString("threadId") == "channel_encrypted") "channel_encrypted" else "channel_primary"
        // A voice note in chunks is encrypted already. It is stored only if it opens.
        isVoiceNote && dst == "ENC_TACNET" -> "channel_encrypted"
        isVoiceNote && isMyGroup -> "group_$dst"
        isVoiceNote && normalizeId(dst) == normSelf -> "dm_$canonicalSrcId"
        // A file of 2.4.9, not encrypted. It names this phone's ID in full, or by the last four characters.
        PeerKeyPolicy.idHex(dst) == PeerKeyPolicy.idHex(state.localNodeId) -> "dm_$canonicalSrcId"
        PeerKeyPolicy.isShort(dst) && normalizeId(dst) == normSelf -> "dm_$canonicalSrcId"
        else -> null
    }
}

/** Handles `ChunkedFileTransferManager.TYPE_FILE_OFFER`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleFileOffer(c: IncomingPacketContext): Boolean {
    with(c) {
        val offer = runCatching { org.json.JSONObject(packet.payload) }.getOrNull() ?: return true
        val thread = plainOfferThread(c, offer) ?: return true
        // Anyone can send a plain offer for a group, so only the contact's chat says something about it.
        val isKnown = thread.startsWith("dm_") && isKnownChat(thread)
        chunkedFileTransferManager
            .handleIncomingOffer(packet.payload, thread, canonicalSrcId, isKnown)
            ?.let { finishFile(c, it) }
    }
    return true
}

private fun MeshViewModel.isMyGroup(c: IncomingPacketContext, groupId: String): Boolean =
    (c.state.meshGroups + prefs.loadMeshGroups())
        .any { group -> group.groupId == groupId && group.memberIds.any { normalizeId(it) == c.normSelf } }

/** Handles `ChunkedFileTransferManager.TYPE_FILE_CHUNK`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleFileChunk(c: IncomingPacketContext): Boolean {
    with(c) {
        val dst = packet.dstNodeId.trim()
        val isForMe = normalizeId(dst) == normSelf || dst.equals("ALL", ignoreCase = true) ||
            dst.equals("BROADCAST", ignoreCase = true) || isMyGroup(c, dst)
        // A refused chunk must not use up the packet ID of the real one.
        val later: (((() -> FileTransferProgress)) -> Unit) = { assemble ->
            viewModelScope.launch(Dispatchers.IO) {
                val file = assemble()
                withContext(Dispatchers.Main) { finishLargeFile(c, file) }
            }
        }
        val done = chunkedFileTransferManager.handleIncomingChunk(
            packet.payload, canonicalSrcId, mayHold = isForMe, onLater = later
        ) { forgetSeenPacketId(packet.packetId) } ?: return true
        finishFile(c, done)
    }
    return true
}

/** As [finishFile], some time after the last chunk: the message can have been unsent meanwhile. */
private fun MeshViewModel.finishLargeFile(c: IncomingPacketContext, done: FileTransferProgress) {
    if (done.entryId.isNotBlank() && persistentChatManager.getPacket(done.threadId, done.entryId)?.isUnsent != false) {
        if (done.blobPath.isNotBlank() && !persistentChatManager.isAttachmentInUse(done.blobPath)) {
            chunkedFileTransferManager.deleteAttachment(done.blobPath)
        }
        return
    }
    finishFile(c, done)
    pulseMeshWebServer.notifyStateChanged()
}

/** Puts a complete file into its chat and tells its sender. */
private fun MeshViewModel.finishFile(c: IncomingPacketContext, done: FileTransferProgress) {
    if (done.state != FileTransferState.COMPLETED) return
    val voice = done.voiceBytes
    when {
        done.entryId.isNotBlank() -> persistentChatManager.setAttachment(done.threadId, done.entryId, done.blobPath)
        voice != null -> if (!storeChunkedVoiceNote(c, done, voice)) return
        else -> storePlainFile(c, done)
    }
    refreshConversationsList()
    sendFileAck(c, done.transferId, done.ackProof)
}

private fun MeshViewModel.sendFileAck(c: IncomingPacketContext, transferId: String, proof: String) {
    val payload = org.json.JSONObject().put("tid", transferId)
    if (proof.isNotBlank()) payload.put("p", proof)
    sendMeshPacket(
        com.kostadinosk.pulsemesh.service.WireMeshPacket(
            // Every chunk shows the transfer ID. With part of the proof, nobody else can use up this packet's ID first.
            packetId = "fack_$transferId" + if (proof.isBlank()) "" else "_${proof.take(8)}",
            srcNodeId = c.state.localNodeId,
            srcCallsign = c.state.operatorCallsign,
            dstNodeId = c.canonicalSrcId,
            type = ChunkedFileTransferManager.TYPE_FILE_ACK,
            payload = payload.toString()
        )
    )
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
    val mark = (if (done.threadId == "channel_primary") "" else "NOT ENCRYPTED | ") + "FILE ${done.sha256.take(8)}]"
    val seed = sha256Start("${done.transferId}|${c.canonicalSrcId}")
    val isHere = persistentChatManager.hasPacket(done.threadId) {
        (it.id == done.transferId || it.id == "file_$seed") && it.isIncoming && it.rawHexBadge.endsWith(mark)
    }
    if (isHere) return
    val id = freeEntryId(done.threadId, done.transferId, seed)
    val entry = c.entryOfTransfer(
        id, "[[PM_FILE]]:${done.fileName} (${done.totalBytes}B)", "[${badgeId(id)} | ${badgeText(c.canonicalSrcId)}${writerNote(c.identityId)} | $mark"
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
    applyHeldChanges(c, done.threadId, id)
}

/** The text of a voice note that arrived in chunks, or null if it does not open with the chat's key. */
private fun MeshViewModel.openVoiceNote(c: IncomingPacketContext, thread: String, raw: String): String? = when {
    thread.startsWith("dm_") -> raw.takeIf { isDmCiphertext(it) }
        ?.let { decryptFromContact(c, it) }?.takeIf { !it.isDecryptionFailure }?.plaintext
    thread.startsWith("group_") -> myGroup(thread.removePrefix("group_"))?.let { openGroupText(raw, it) }
    thread == "channel_encrypted" -> raw.split(":").takeIf { raw.startsWith("ENC:") && it.size >= 5 }?.let {
        TacticalE2eeManager.decrypt(
            com.kostadinosk.pulsemesh.crypto.EncryptedPayload(it[1], it[2], it[3], it[4]), "TACNET_SHARED_SECRET_KEY_001"
        )
    }
    else -> raw
}

/** Stores a voice note that arrived in chunks, as older versions and this one send them. False if it is not stored. */
private fun MeshViewModel.storeChunkedVoiceNote(c: IncomingPacketContext, done: FileTransferProgress, bytes: ByteArray): Boolean {
    val raw = String(bytes, Charsets.UTF_8).trim()
    // The transfer has the ID of the message itself, which can have arrived already or still arrive.
    if (raw.isBlank() || entriesFrom(c, done.threadId, done.transferId).any()) return false
    // Senders choose IDs: another's entry under this one is not this message, and saving keeps both.
    val isTaken = persistentChatManager.hasPacket(done.threadId) { it.id == done.transferId }
    val seenId = if (isTaken) "${done.transferId}|${c.canonicalSrcId}" else done.transferId
    if (!recordPacketIdIfNew(seenId)) return false
    val text = openVoiceNote(c, done.threadId, raw)
    // Only a voice note: what opens here could as well be a captured message with something secret in it.
    val note = text?.let { com.kostadinosk.pulsemesh.voice.VoiceNoteEngine.parsePayload(it) }
    if (text == null || note == null) {
        forgetSeenPacketId(seenId)
        return false
    }
    val mark = if (done.threadId.startsWith("channel_")) "VOICENOTE ${done.sha256.take(8)}" else "E2EE VOICENOTE"
    // With the note, the packet of the same message is known again without being opened: its key is used up.
    val badge = "[${badgeId(done.transferId)} | ${badgeText(c.canonicalSrcId)}${writerNote(c.identityId)}" +
        "${packetNote(raw)} | $mark]"
    // "id~1" is how a second message under a taken ID is kept: edits and unsends of its author still find it.
    val entryId = if (!isTaken) done.transferId else generateSequence(1) { it + 1 }.map { "${done.transferId}~$it" }
        .first { free -> !persistentChatManager.hasPacket(done.threadId) { it.id == free } }
    val entry = c.entryOfTransfer(entryId, text, badge)
    persistentChatManager.savePacket(
        done.threadId,
        entry.copy(
            attachmentMime = done.mimeType,
            attachmentSizeBytes = done.totalBytes,
            voiceDurationMs = note.durationMs
        )
    )
    applyHeldChanges(c, done.threadId, done.transferId)
    return true
}

/** Handles `ChunkedFileTransferManager.TYPE_FILE_ACK`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleFileAck(c: IncomingPacketContext): Boolean {
    with(c) {
        val done = chunkedFileTransferManager.handleIncomingAck(packet.payload)
        if (done == null) {
            // A refused confirmation must not use up the packet ID of a real one.
            forgetSeenPacketId(packet.packetId)
            return true
        }
        // A file of a group is delivered when every member has it, not when one does.
        if (done.threadId.startsWith("group_")) {
            val confirmed = fileLink.groupConfirmations.merge(done.entryId, setOf(identityId)) { a, b -> a + b }.orEmpty()
            val others = myGroup(done.threadId.removePrefix("group_"))?.memberIds.orEmpty()
                .filter { normalizeId(it) != normSelf }
            if (others.any { member -> confirmed.none { isSameContact(it, member) } }) return true
        }
        if (done.entryId.isBlank() ||
            !persistentChatManager.markPacketDelivered(done.entryId, effectiveCallsign, isFileAck = true)
        ) return true
        fun MeshPacket.delivered() = if (id != done.entryId || isIncoming) this else copy(
            isDelivered = true,
            deliveryStatus = if (deliveryStatus == "READ") "READ" else "RECEIVED",
            ackedByCallsign = effectiveCallsign.ifBlank { ackedByCallsign }
        )
        _uiState.update { cur ->
            cur.copy(
                packets = cur.packets.map { it.delivered() },
                activeThreadPackets = cur.activeThreadPackets.map { it.delivered() }
            )
        }
        refreshConversationsList()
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
                                p2pTileSyncStatus = say("Received offline map tile z=$z/$x/$y from $effectiveCallsign", "Λήφθηκε πλακίδιο χάρτη z=$z/$x/$y από $effectiveCallsign")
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
