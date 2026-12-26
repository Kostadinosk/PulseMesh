// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel.controllers

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import com.kostadinosk.pulsemesh.data.db.MediaBlobStore
import com.kostadinosk.pulsemesh.service.FileCrypto
import com.kostadinosk.pulsemesh.service.FileOffer
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.BitSet
import java.util.concurrent.ConcurrentHashMap

enum class FileTransferDirection { OUTBOUND, INBOUND }
enum class FileTransferState { QUEUED, ACTIVE, PAUSED, COMPLETED, FAILED }

data class FileTransferProgress(
    val transferId: String,
    val threadId: String,
    val fileName: String,
    val mimeType: String,
    val totalBytes: Long,
    val totalChunks: Int,
    val completedChunks: Int,
    val sha256: String,
    val direction: FileTransferDirection,
    val state: FileTransferState,
    val blobPath: String = "",
    /** The chat entry that an incoming file of a private or group chat belongs to. */
    val entryId: String = ""
) {
    val fraction: Float
        get() = if (totalChunks <= 0) 0f else (completedChunks.toFloat() / totalChunks.toFloat()).coerceIn(0f, 1f)
}

/**
 * Chunked Resumable File & Adaptive HD Photo Transfer Manager (PulseMesh v1.5.0).
 *
 * - Adaptive photo compression: up to 1600px JPEG q82 on high-speed links (Wi-Fi / L2CAP / WebRTC),
 *   auto-downscaled to 320px JPEG q55 when constrained to BLE GATT.
 * - Splits arbitrary binary files (PDF, GPX, APK, ZIP, voice notes) into SHA-256 verified 32 KB chunks
 *   with pause/resume, missing-chunk resume requests (`FILE_RESUME`), and encrypted at-rest storage
 *   inside [MediaBlobStore].
 * - In private and group chats each chunk is encrypted with the key of its file ([FileCrypto]). Plain offers are
 *   for public channels, voice notes (which are encrypted already) and phones with 2.4.9.
 */
class ChunkedFileTransferManager(context: Context) {

    companion object {
        const val CHUNK_SIZE_BYTES = 32 * 1024
        const val TYPE_FILE_OFFER = "FILE_OFFER"
        const val TYPE_FILE_CHUNK = "FILE_CHUNK"
        const val TYPE_FILE_ACK = "FILE_ACK"
        const val TYPE_FILE_RESUME = "FILE_RESUME"

        const val MAX_OPEN_PER_SENDER = 4
        const val MAX_OPEN_TOTAL = 16
        const val EXPIRY_MS = 30 * 60_000L
    }

    private val blobStore = MediaBlobStore(context)

    /** Tests move time with this, for the expiry of unfinished transfers. */
    internal var clock: () -> Long = System::currentTimeMillis

    private val _transfers = MutableStateFlow<Map<String, FileTransferProgress>>(emptyMap())
    val transfers: StateFlow<Map<String, FileTransferProgress>> = _transfers.asStateFlow()

    private class OutboundSession(
        val progress: FileTransferProgress,
        val rawBytes: ByteArray,
        val targetNodeId: String,
        val acked: BitSet = BitSet(progress.totalChunks)
    )

    /** [key] is null for a plain offer: anyone can have written it. */
    private class InboundSession(
        val progress: FileTransferProgress,
        val sender: String,
        val chunkSize: Int,
        val key: ByteArray?,
        var lastChunkAt: Long,
        val chunks: Array<ByteArray?> = arrayOfNulls(progress.totalChunks)
    ) {
        fun chunkBytes(index: Int): Long =
            if (index < chunks.size - 1) chunkSize.toLong() else progress.totalBytes - chunkSize.toLong() * index
    }

    private val outboundMap = ConcurrentHashMap<String, OutboundSession>()
    private val inboundMap = ConcurrentHashMap<String, InboundSession>()

    fun prepareAdaptivePhotoBytes(rawJpegOrPng: ByteArray, isHighSpeedLink: Boolean): ByteArray {
        val maxDim = if (isHighSpeedLink) 1600 else 320
        val quality = if (isHighSpeedLink) 82 else 55
        val decoded = runCatching {
            BitmapFactory.decodeByteArray(rawJpegOrPng, 0, rawJpegOrPng.size)
        }.getOrNull() ?: return rawJpegOrPng

        return try {
            val scale = minOf(1.0f, maxDim.toFloat() / maxOf(decoded.width, decoded.height).coerceAtLeast(1))
            val targetW = (decoded.width * scale).toInt().coerceAtLeast(1)
            val targetH = (decoded.height * scale).toInt().coerceAtLeast(1)
            val scaled = if (scale < 0.99f) Bitmap.createScaledBitmap(decoded, targetW, targetH, true) else decoded
            val baos = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, quality, baos)
            if (scaled !== decoded) scaled.recycle()
            decoded.recycle()
            baos.toByteArray()
        } catch (_: Exception) {
            rawJpegOrPng
        }
    }

    fun startOutboundTransfer(
        transferId: String,
        threadId: String,
        targetNodeId: String,
        fileName: String,
        mimeType: String,
        rawBytes: ByteArray,
        chunkSize: Int = CHUNK_SIZE_BYTES,
        /** With a key the chunks are encrypted and there is no plain offer: it goes in an encrypted message. */
        key: ByteArray? = null
    ): List<WireMeshPacket> {
        val sha256 = sha256Hex(rawBytes)
        val (blobPath, _) = blobStore.storeEncryptedBlob(rawBytes)
        val effectiveChunkSize = chunkSize.coerceIn(512, CHUNK_SIZE_BYTES)
        val totalChunks = ((rawBytes.size + effectiveChunkSize - 1) / effectiveChunkSize).coerceAtLeast(1)

        val progress = FileTransferProgress(
            transferId = transferId,
            threadId = threadId,
            fileName = fileName,
            mimeType = mimeType,
            totalBytes = rawBytes.size.toLong(),
            totalChunks = totalChunks,
            completedChunks = 0,
            sha256 = sha256,
            direction = FileTransferDirection.OUTBOUND,
            state = FileTransferState.ACTIVE,
            blobPath = blobPath
        )
        outboundMap[transferId] = OutboundSession(progress, rawBytes, targetNodeId)
        updateUiTransfer(progress)

        val packets = mutableListOf<WireMeshPacket>()
        val offerPayload = JSONObject().apply {
            put("tid", transferId)
            put("threadId", threadId)
            put("name", fileName)
            put("mime", mimeType)
            put("size", rawBytes.size.toLong())
            put("chunks", totalChunks)
            put("chunkSize", effectiveChunkSize)
            put("sha256", sha256)
        }.toString()
        if (key == null) packets.add(
            WireMeshPacket(
                packetId = "foff_${transferId}",
                srcNodeId = "",
                srcCallsign = "",
                dstNodeId = targetNodeId,
                type = TYPE_FILE_OFFER,
                payload = offerPayload
            )
        )
        for (idx in 0 until totalChunks) {
            val start = idx * effectiveChunkSize
            val end = minOf(rawBytes.size, start + effectiveChunkSize)
            val plain = rawBytes.copyOfRange(start, end)
            val slice = if (key == null) plain else FileCrypto.seal(key, transferId, idx, totalChunks, plain)
            val chunkPayload = JSONObject().apply {
                put("tid", transferId)
                put("idx", idx)
                put("total", totalChunks)
                put("data", Base64.encodeToString(slice, Base64.NO_WRAP))
            }.toString()
            packets.add(
                WireMeshPacket(
                    packetId = "fchk_${transferId}_$idx",
                    srcNodeId = "",
                    srcCallsign = "",
                    dstNodeId = targetNodeId,
                    type = TYPE_FILE_CHUNK,
                    payload = chunkPayload
                )
            )
        }
        return packets
    }

    fun pauseTransfer(transferId: String) {
        val current = _transfers.value[transferId] ?: return
        if (current.state == FileTransferState.COMPLETED) return
        updateUiTransfer(current.copy(state = FileTransferState.PAUSED))
    }

    fun buildResumeMissingChunks(transferId: String): List<WireMeshPacket> {
        val inbound = inboundMap[transferId] ?: return emptyList()
        val missing = mutableListOf<Int>()
        for (i in inbound.chunks.indices) {
            if (inbound.chunks[i] == null) missing.add(i)
        }
        if (missing.isEmpty()) return emptyList()
        val resumeJson = JSONObject().apply {
            put("tid", transferId)
            put("missingCsv", missing.joinToString(","))
        }.toString()
        return listOf(
            WireMeshPacket(
                packetId = "fres_${transferId}_${System.currentTimeMillis()}",
                srcNodeId = "",
                srcCallsign = "",
                dstNodeId = inbound.sender.ifBlank { "ALL" },
                type = TYPE_FILE_RESUME,
                payload = resumeJson
            )
        )
    }

    /** A plain offer. The chat comes from the caller: the one that the offer names says nothing. */
    fun handleIncomingOffer(payloadJson: String, threadId: String, sender: String = ""): FileTransferProgress? {
        val obj = runCatching { JSONObject(payloadJson) }.getOrNull() ?: return null
        val tid = obj.optString("tid")
        val totalBytes = obj.optLong("size", -1L)
        val totalChunks = obj.optInt("chunks", 0)
        val chunkSize = obj.optInt("chunkSize", 0)
        if (tid.isBlank() || !FileCrypto.isPlausible(totalBytes, totalChunks, chunkSize)) return null

        val progress = inboundProgress(
            tid, threadId, obj.optString("name", "file.bin"), obj.optString("mime", "application/octet-stream"),
            totalBytes, totalChunks, obj.optString("sha256")
        )
        return progress.takeIf { open(InboundSession(progress, sender, chunkSize, null, clock())) }
    }

    /** An offer that arrived in an encrypted message. [entryId] is the chat entry that waits for the file. */
    fun openEncryptedTransfer(offer: FileOffer, threadId: String, sender: String, entryId: String): Boolean {
        val progress = inboundProgress(
            offer.transferId, threadId, offer.name, offer.mime, offer.size, offer.chunks, offer.sha256
        ).copy(entryId = entryId)
        return open(InboundSession(progress, sender, offer.chunkSize, offer.key, clock()))
    }

    private fun inboundProgress(
        tid: String, threadId: String, name: String, mime: String, totalBytes: Long, totalChunks: Int, sha256: String
    ) = FileTransferProgress(
        transferId = tid,
        threadId = threadId,
        fileName = name,
        mimeType = mime,
        totalBytes = totalBytes,
        totalChunks = totalChunks,
        completedChunks = 0,
        sha256 = sha256,
        direction = FileTransferDirection.INBOUND,
        state = FileTransferState.ACTIVE
    )

    private fun dropExpired() {
        val oldest = clock() - EXPIRY_MS
        for ((tid, session) in inboundMap) {
            if (session.lastChunkAt < oldest) {
                inboundMap.remove(tid)
                updateUiTransfer(session.progress.copy(state = FileTransferState.FAILED))
            }
        }
    }

    /**
     * Encrypted and plain transfers have their own limits, so that plain offers, which anyone can send, do not keep
     * encrypted files out. A plain offer never replaces a transfer, an encrypted one replaces a plain one.
     */
    private fun open(session: InboundSession): Boolean {
        dropExpired()
        val tid = session.progress.transferId
        val current = inboundMap[tid]
        if (current != null && (current.key != null || session.key == null)) return false
        val others = inboundMap.values.filter { (it.key != null) == (session.key != null) && it.progress.transferId != tid }
        val isFull = others.size >= MAX_OPEN_TOTAL ||
            others.count { it.sender == session.sender } >= MAX_OPEN_PER_SENDER ||
            others.sumOf { it.progress.totalBytes } + session.progress.totalBytes > FileCrypto.MAX_FILE_BYTES
        if (isFull) return false
        inboundMap[tid] = session
        updateUiTransfer(session.progress)
        return true
    }

    /**
     * Stores an incoming chunk. When all chunks arrive and match SHA-256, writes the reassembled
     * payload encrypted to [MediaBlobStore] and returns completed [FileTransferProgress].
     * [onRefused] is called for a chunk that is not taken.
     */
    fun handleIncomingChunk(payloadJson: String, sender: String = "", onRefused: () -> Unit = {}): FileTransferProgress? {
        dropExpired()
        val obj = runCatching { JSONObject(payloadJson) }.getOrNull() ?: return null
        val tid = obj.optString("tid")
        val idx = obj.optInt("idx", -1)
        val session = inboundMap[tid]
        val bytes = session?.let { chunkBytesOf(it, idx, obj, sender) }
        if (session == null || bytes == null) {
            onRefused()
            return null
        }
        if (session.chunks[idx] == null) {
            session.chunks[idx] = bytes
            session.lastChunkAt = clock()
        }
        val receivedCount = session.chunks.count { it != null }
        if (receivedCount < session.chunks.size) {
            val updated = session.progress.copy(completedChunks = receivedCount, state = FileTransferState.ACTIVE)
            updateUiTransfer(updated)
            return null
        }

        val baos = ByteArrayOutputStream()
        for (slice in session.chunks) {
            if (slice == null) return null
            baos.write(slice)
        }
        inboundMap.remove(tid)
        val fullBytes = baos.toByteArray()
        val actualHash = sha256Hex(fullBytes)
        if (session.progress.sha256.isNotBlank() && !actualHash.equals(session.progress.sha256, ignoreCase = true)) {
            val failed = session.progress.copy(state = FileTransferState.FAILED)
            updateUiTransfer(failed)
            return failed
        }

        val (blobPath, _) = blobStore.storeEncryptedBlob(fullBytes)
        val completed = session.progress.copy(
            completedChunks = session.chunks.size,
            state = FileTransferState.COMPLETED,
            blobPath = blobPath
        )
        updateUiTransfer(completed)
        return completed
    }

    /** The bytes of a chunk, decrypted. Null if it does not belong to [session]. */
    private fun chunkBytesOf(session: InboundSession, idx: Int, obj: JSONObject, sender: String): ByteArray? {
        val b64 = obj.optString("data")
        if (idx !in session.chunks.indices || b64.isBlank()) return null
        // Only the key proves who wrote an encrypted chunk. A plain one must at least name the sender of its offer.
        if (session.key == null && sender != session.sender) return null
        val data = runCatching { Base64.decode(b64, Base64.DEFAULT) }.getOrNull() ?: return null
        val plain = if (session.key == null) data else {
            if (obj.optInt("total", -1) != session.chunks.size) return null
            FileCrypto.open(session.key, session.progress.transferId, idx, session.chunks.size, data) ?: return null
        }
        return plain.takeIf { it.size.toLong() == session.chunkBytes(idx) }
    }

    fun handleIncomingAck(payloadJson: String) {
        val obj = runCatching { JSONObject(payloadJson) }.getOrNull() ?: return
        val tid = obj.optString("tid")
        val out = outboundMap[tid] ?: return
        val done = out.progress.copy(
            completedChunks = out.progress.totalChunks,
            state = FileTransferState.COMPLETED
        )
        updateUiTransfer(done)
    }

    fun readEncryptedAttachment(blobPath: String): ByteArray? = blobStore.readDecryptedBlob(blobPath)

    fun storeAttachment(bytes: ByteArray): String = blobStore.storeEncryptedBlob(bytes).first

    fun deleteAttachment(blobPath: String) {
        blobStore.deleteBlob(blobPath)
    }

    private fun updateUiTransfer(progress: FileTransferProgress) {
        _transfers.update { cur -> cur + (progress.transferId to progress) }
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }
}
