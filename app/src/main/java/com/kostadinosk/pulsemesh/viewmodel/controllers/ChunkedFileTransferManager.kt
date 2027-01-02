// Copyright (c) 2027 Konstantinos Kourtis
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
    /** The chat entry of a file of a private or group chat: the one that waits for it, or that sent it. */
    val entryId: String = "",
    /** For a complete encrypted file, what tells its sender so. */
    val ackProof: String = "",
    /** The bytes of a complete voice note in chunks. It is not stored as a file. */
    val voiceBytes: ByteArray? = null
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

        /** The largest files that are sent, and over Bluetooth alone. A larger one is not taken either. */
        const val MAX_WIFI_BYTES = 32L * 1024 * 1024
        const val MAX_BLUETOOTH_BYTES = 2L * 1024 * 1024

        /** How far apart the sender puts its chunks. The receiver's allowance for chunks is above this pace. */
        const val WIFI_PAUSE_MS = 40L
        const val BLUETOOTH_PAUSE_MS = 75L

        /** What all unfinished incoming files together may hold in memory, on a phone with a large heap. */
        const val MAX_BUFFERED_BYTES = 3 * MAX_WIFI_BYTES

        /** Files up to this size are hashed and encrypted on the calling thread, larger ones are not. */
        const val INLINE_BYTES = 256 * 1024

        private const val MAX_FINISHED_SHOWN = 16
        private const val MAX_REMEMBERED_DONE = 64
        private const val MAX_NAME_CHARS = 120
        private const val MAX_TYPE_CHARS = 100
        const val EXPIRY_MS = 30 * 60_000L

        /** A transfer that got no new chunk for this long, or none at all, makes room for another of its rank. */
        const val STALL_MS = 60_000L

        /**
         * The same for a plain offer, which anyone can have written under another's ID. A real one gets chunks all the
         * time, so one chunk now and then does not hold a place.
         */
        const val PLAIN_STALL_MS = 5_000L
        const val VOICE_NOTE_MIME = "audio/pulsemesh-voicenote"

        /**
         * Chunks that came before their offer: this many at most, from one sender and in total. Enough for a whole
         * Bluetooth file, so that one whose offer is lost arrives with the offer's retry.
         */
        const val MAX_HELD_PER_SENDER = 1100
        const val MAX_HELD = 2200
        const val HELD_MS = 5 * 60_000L
        private const val MAX_HELD_CHARS = 48_000
        private val SHA256_HEX = Regex("[0-9a-fA-F]{64}")
    }

    private val blobStore = MediaBlobStore(context)

    /** Tests move time with this, for the expiry of unfinished transfers. */
    internal var clock: () -> Long = System::currentTimeMillis

    /** Bounded by the heap: the chunks are held in memory until the file is complete. Tests set this. */
    internal var maxBufferedBytes = minOf(MAX_BUFFERED_BYTES, Runtime.getRuntime().maxMemory() / 4)

    /** What the held chunks of everyone may take, in characters, and half of it those of one sender. */
    private val maxHeldTotalChars = minOf(8_000_000L, Runtime.getRuntime().maxMemory() / 32)

    /** Transfers that are complete here. Their chunks still arrive, over another radio or sent again. */
    private val done = LinkedHashSet<String>()

    private val _transfers = MutableStateFlow<Map<String, FileTransferProgress>>(emptyMap())
    val transfers: StateFlow<Map<String, FileTransferProgress>> = _transfers.asStateFlow()

    private class OutboundSession(val progress: FileTransferProgress, val key: ByteArray?)

    /** [key] is null for a plain offer: anyone can have written it. [isKnown]: the user has dealt with the sender. */
    private class InboundSession(
        val progress: FileTransferProgress,
        val sender: String,
        val chunkSize: Int,
        val key: ByteArray?,
        isKnown: Boolean,
        var lastChunkAt: Long,
        val chunks: Array<ByteArray?> = arrayOfNulls(progress.totalChunks)
    ) {
        /** How much the transfer is trusted. Each rank has its own limits, and a higher one may take from a lower one. */
        val rank = (if (key != null) 2 else 0) + (if (isKnown) 1 else 0)
        var bufferedBytes = 0L
        val fraction get() = chunks.count { it != null }.toFloat() / chunks.size

        fun chunkBytes(index: Int): Long =
            if (index < chunks.size - 1) chunkSize.toLong() else progress.totalBytes - chunkSize.toLong() * index
    }

    private val outboundMap = ConcurrentHashMap<String, OutboundSession>()
    private val inboundMap = ConcurrentHashMap<String, InboundSession>()

    private class HeldChunk(val transferId: String, val payload: String, val sender: String, val at: Long)

    /** Oldest first. */
    private val held = mutableListOf<HeldChunk>()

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
        key: ByteArray? = null,
        entryId: String = "",
        /** Where the file is stored already, and its hash, so that neither is done twice. */
        storedBlobPath: String = "",
        storedSha256: String = ""
    ): List<WireMeshPacket> {
        // Only a plain offer names a hash.
        val sha256 = if (key != null) "" else storedSha256.ifBlank { sha256Hex(rawBytes) }
        val blobPath = storedBlobPath.ifBlank { blobStore.storeEncryptedBlob(rawBytes).first }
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
            blobPath = blobPath,
            entryId = entryId
        )
        outboundMap[transferId] = OutboundSession(progress, key)
        updateUiTransfer(progress)

        fun packet(id: String, type: String, payload: String) = WireMeshPacket(
            packetId = id, srcNodeId = "", srcCallsign = "", dstNodeId = targetNodeId, type = type, payload = payload
        )
        val offers = if (key != null) 0 else 1
        // Each packet is made when it is asked for: a file is never in memory a second time as packets, and the
        // chunks are encrypted by whoever sends them.
        return object : AbstractList<WireMeshPacket>() {
            override val size = offers + totalChunks

            override fun get(index: Int): WireMeshPacket {
                if (index < offers) {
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
                    return packet("foff_$transferId", TYPE_FILE_OFFER, offerPayload)
                }
                val idx = index - offers
                val start = idx * effectiveChunkSize
                val plain = rawBytes.copyOfRange(start, minOf(rawBytes.size, start + effectiveChunkSize))
                val slice = if (key == null) plain else FileCrypto.seal(key, transferId, idx, totalChunks, plain)
                val chunkPayload = JSONObject().apply {
                    put("tid", transferId)
                    put("idx", idx)
                    put("total", totalChunks)
                    put("data", Base64.encodeToString(slice, Base64.NO_WRAP))
                }.toString()
                return packet("fchk_${transferId}_$idx", TYPE_FILE_CHUNK, chunkPayload)
            }
        }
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

    /**
     * A plain offer. The chat comes from the caller: the one that the offer names says nothing. Null if it is not taken,
     * and complete already if all its chunks came first.
     */
    fun handleIncomingOffer(
        payloadJson: String, threadId: String, sender: String = "", isKnown: Boolean = false
    ): FileTransferProgress? {
        val obj = runCatching { JSONObject(payloadJson) }.getOrNull() ?: return null
        val tid = obj.optString("tid")
        val totalBytes = obj.optLong("size", -1L)
        val totalChunks = obj.optInt("chunks", 0)
        val chunkSize = obj.optInt("chunkSize", 0)
        val sha256 = obj.optString("sha256")
        if (tid.isBlank() || !SHA256_HEX.matches(sha256) || totalBytes > MAX_WIFI_BYTES ||
            !FileCrypto.isPlausible(totalBytes, totalChunks, chunkSize)
        ) {
            return null
        }

        val progress = inboundProgress(
            tid, threadId, obj.optString("name", "file.bin"), obj.optString("mime", "application/octet-stream"),
            totalBytes, totalChunks, sha256
        )
        val session = InboundSession(progress, sender, chunkSize, null, isKnown, clock())
        if (!open(session)) return null
        return takeHeldChunks(tid) ?: progress
    }

    /**
     * An offer that arrived in an encrypted message. [entryId] is the chat entry that waits for the file. Returns the
     * file if it is complete already, because its chunks came first.
     */
    fun openEncryptedTransfer(
        offer: FileOffer, threadId: String, sender: String, entryId: String, isKnown: Boolean
    ): FileTransferProgress? {
        if (offer.size > MAX_WIFI_BYTES) return null
        // No hash: every chunk is authenticated with its number and the count, and its length is checked.
        val progress = inboundProgress(
            offer.transferId, threadId, offer.name, offer.mime, offer.size, offer.chunks, sha256 = ""
        ).copy(entryId = entryId)
        if (!open(InboundSession(progress, sender, offer.chunkSize, offer.key, isKnown, clock()))) return null
        return takeHeldChunks(offer.transferId)
    }

    private fun inboundProgress(
        tid: String, threadId: String, name: String, mime: String, totalBytes: Long, totalChunks: Int, sha256: String
    ) = FileTransferProgress(
        transferId = tid,
        threadId = threadId,
        fileName = cutName(name),
        mimeType = mime.take(MAX_TYPE_CHARS),
        totalBytes = totalBytes,
        totalChunks = totalChunks,
        completedChunks = 0,
        sha256 = sha256,
        direction = FileTransferDirection.INBOUND,
        state = FileTransferState.ACTIVE
    )

    /** A name of any length from a sender, cut to one that keeps its ending. */
    private fun cutName(name: String): String {
        if (name.length <= MAX_NAME_CHARS) return name
        val ending = name.substring(name.lastIndexOf('.').coerceAtLeast(0)).takeIf { it.length in 2..10 }.orEmpty()
        return name.take(MAX_NAME_CHARS - ending.length) + ending
    }

    private fun drop(session: InboundSession) {
        inboundMap.remove(session.progress.transferId)
        updateUiTransfer(session.progress.copy(state = FileTransferState.FAILED))
    }

    private fun dropExpired() {
        val oldest = clock() - EXPIRY_MS
        inboundMap.values.filter { it.lastChunkAt < oldest }.forEach { drop(it) }
        held.removeAll { it.at < clock() - HELD_MS }
    }

    /** A transfer that gets chunks. Without any yet, or none for a while, it is not one. */
    private fun isActive(session: InboundSession) = session.bufferedBytes > 0 &&
        clock() - session.lastChunkAt <= if (session.key == null) PLAIN_STALL_MS else STALL_MS

    /** The order in which transfers make room: the least trusted, then the least advanced, then the longest idle. */
    private val firstToGo = compareBy<InboundSession>({ it.rank }, { it.fraction }, { it.lastChunkAt })

    /**
     * Takes a new transfer. Each rank has its own limits, so nobody keeps out or pushes out who is trusted more. Within
     * a rank, stalled transfers make room, first of the same sender. One that is receiving chunks stays: without room
     * beside those, the new one is refused. A plain offer never replaces a transfer with its ID, an encrypted one only
     * one that is trusted less.
     */
    @Synchronized
    private fun open(session: InboundSession): Boolean {
        dropExpired()
        val tid = session.progress.transferId
        val current = inboundMap[tid]
        if (current != null && (session.key == null || current.rank >= session.rank)) return false

        // The same entry's file, offered again: what is left of the older try goes.
        val entryId = session.progress.entryId
        if (entryId.isNotBlank()) {
            val older = inboundMap.values.filter {
                it.progress.entryId == entryId && it.progress.threadId == session.progress.threadId &&
                    it.sender == session.sender && it.progress.transferId != tid
            }
            older.forEach { inboundMap.remove(it.progress.transferId) }
            _transfers.update { cur -> cur - older.map { it.progress.transferId }.toSet() }
        }

        // Only what has arrived takes memory, so what an offer declares keeps nobody out.
        fun peers() = inboundMap.values.filter { it.rank == session.rank && it.progress.transferId != tid }
        fun ofSender() = peers().filter { it.sender == session.sender }

        if (ofSender().count { isActive(it) } >= MAX_OPEN_PER_SENDER || peers().count { isActive(it) } >= MAX_OPEN_TOTAL) {
            return false
        }

        fun makeRoom(others: () -> List<InboundSession>, maxCount: Int) {
            while (others().size >= maxCount) {
                drop(others().filterNot { isActive(it) }.minWithOrNull(firstToGo) ?: return)
            }
        }
        makeRoom(::ofSender, MAX_OPEN_PER_SENDER)
        makeRoom(::peers, MAX_OPEN_TOTAL)

        inboundMap[tid] = session
        done.remove(tid)
        updateUiTransfer(session.progress)
        return true
    }

    /**
     * Makes room for [count] more bytes of [session], by dropping transfers that are trusted less, or as much and
     * stalled. False if that was not enough and it was dropped itself.
     */
    private fun makeMemory(session: InboundSession, count: Int): Boolean {
        while (inboundMap.values.sumOf { it.bufferedBytes } + count > maxBufferedBytes) {
            val victim = inboundMap.values
                .filter { it !== session && it.bufferedBytes > 0 }
                .filter { it.rank < session.rank || (it.rank == session.rank && !isActive(it)) }
                .minWithOrNull(firstToGo)
            drop(victim ?: session)
            if (victim == null) return false
        }
        return true
    }

    /** Keeps a chunk whose offer has not arrived. Anyone can send one, so only a few are kept, and not for long. */
    private fun hold(transferId: String, payloadJson: String, sender: String) {
        if (transferId.isBlank() || payloadJson.length > MAX_HELD_CHARS || held.any { it.payload == payloadJson }) return
        held.add(HeldChunk(transferId, payloadJson, sender, clock()))
        if (held.count { it.sender == sender } > MAX_HELD_PER_SENDER) {
            held.removeAt(held.indexOfFirst { it.sender == sender })
        }
        while (held.sumOf { if (it.sender == sender) it.payload.length else 0 } > maxHeldTotalChars / 2) {
            held.removeAt(held.indexOfFirst { it.sender == sender })
        }
        while (held.size > MAX_HELD || held.sumOf { it.payload.length } > maxHeldTotalChars) held.removeAt(0)
    }

    private fun takeHeldChunks(transferId: String): FileTransferProgress? {
        val early = synchronized(this) {
            held.filter { it.transferId == transferId }.also { held.removeAll(it.toSet()) }
        }
        var done: FileTransferProgress? = null
        early.forEach { chunk -> handleIncomingChunk(chunk.payload, chunk.sender)?.let { done = it } }
        return done
    }

    /** What a chunk is to this phone, before anything else looks at it. */
    enum class ChunkClaim {
        /** A chunk of a file that was offered, not here yet: it has its own allowance. */
        EXPECTED,
        /** A chunk that is here already. */
        REPEAT,
        /** A chunk whose offer is not here: lost or late. */
        UNMATCHED,
        OTHER
    }

    @Synchronized
    fun claim(payloadJson: String, normSender: String, normalize: (String) -> String): ChunkClaim {
        val obj = runCatching { JSONObject(payloadJson) }.getOrNull() ?: return ChunkClaim.OTHER
        val tid = obj.optString("tid")
        val idx = obj.optInt("idx", -1)
        if (tid in done) return ChunkClaim.REPEAT
        val session = inboundMap[tid] ?: return if (tid.isBlank()) ChunkClaim.OTHER else ChunkClaim.UNMATCHED
        if (session.key == null && normalize(session.sender) != normSender) return ChunkClaim.OTHER
        if (idx !in session.chunks.indices) return ChunkClaim.OTHER
        return if (session.chunks[idx] == null) ChunkClaim.EXPECTED else ChunkClaim.REPEAT
    }

    /** No chunk of this transfer is wanted any more: the file is here. */
    @Synchronized
    fun markDone(transferId: String) {
        done.add(transferId)
        while (done.size > MAX_REMEMBERED_DONE) done.remove(done.first())
    }

    /**
     * Stores an incoming chunk. When all chunks arrive and match, writes the reassembled payload encrypted to
     * [MediaBlobStore] and returns completed [FileTransferProgress]. [onRefused] is called for a chunk that is not
     * taken. With [mayHold], one without an offer is kept for a while. A large file is put together by [onLater], which
     * runs the work it is given off the calling thread; then this returns null.
     */
    fun handleIncomingChunk(
        payloadJson: String,
        sender: String = "",
        mayHold: Boolean = false,
        onLater: ((() -> FileTransferProgress) -> Unit)? = null,
        onRefused: () -> Unit = {}
    ): FileTransferProgress? {
        val complete = takeChunk(payloadJson, sender, mayHold, onRefused) ?: return null
        if (onLater != null && complete.progress.totalBytes > INLINE_BYTES) {
            onLater { assemble(complete) }
            return null
        }
        return assemble(complete)
    }

    /** The session of the file that this chunk completes, or null. */
    @Synchronized
    private fun takeChunk(payloadJson: String, sender: String, mayHold: Boolean, onRefused: () -> Unit): InboundSession? {
        dropExpired()
        val obj = runCatching { JSONObject(payloadJson) }.getOrNull() ?: return null
        val tid = obj.optString("tid")
        val idx = obj.optInt("idx", -1)
        val session = inboundMap[tid]
        val bytes = session?.let { chunkBytesOf(it, idx, obj, sender) }
        if (session == null || bytes == null) {
            if (session == null && mayHold) hold(tid, payloadJson, sender)
            onRefused()
            return null
        }
        if (session.chunks[idx] == null) {
            if (!makeMemory(session, bytes.size)) {
                onRefused()
                return null
            }
            session.chunks[idx] = bytes
            session.bufferedBytes += bytes.size
            session.lastChunkAt = clock()
        }
        val receivedCount = session.chunks.count { it != null }
        if (receivedCount < session.chunks.size) {
            updateUiTransfer(session.progress.copy(completedChunks = receivedCount, state = FileTransferState.ACTIVE))
            return null
        }
        inboundMap.remove(tid)
        markDone(tid)
        return session
    }

    private fun assemble(session: InboundSession): FileTransferProgress {
        val tid = session.progress.transferId
        // Each chunk goes as it is copied, so that the file is not in memory twice.
        val fullBytes = ByteArray(session.progress.totalBytes.toInt())
        var offset = 0
        for (i in session.chunks.indices) {
            val slice = session.chunks[i] ?: continue
            slice.copyInto(fullBytes, offset)
            offset += slice.size
            session.chunks[i] = null
        }
        val actualHash = sha256Hex(fullBytes)
        // Only a plain offer names a hash. Chunks with a key are authenticated one by one.
        if (session.key == null && !actualHash.equals(session.progress.sha256, ignoreCase = true)) {
            synchronized(this) { done.remove(tid) }
            val failed = session.progress.copy(state = FileTransferState.FAILED)
            updateUiTransfer(failed)
            return failed
        }

        // A voice note in chunks becomes a message. Blobs are named by their content, so storing it and deleting it
        // again could take the file of another entry with it.
        val isVoiceNote = session.key == null && session.progress.mimeType.equals(VOICE_NOTE_MIME, ignoreCase = true)
        val completed = session.progress.copy(
            completedChunks = session.chunks.size,
            // Of the bytes that arrived: what a sender wrote goes into no badge.
            sha256 = actualHash,
            state = FileTransferState.COMPLETED,
            blobPath = if (isVoiceNote) "" else blobStore.storeEncryptedBlob(fullBytes, actualHash).first,
            ackProof = session.key?.let { FileCrypto.ackProof(it, tid) }.orEmpty()
        )
        updateUiTransfer(completed)
        return if (isVoiceNote) completed.copy(voiceBytes = fullBytes) else completed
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

    /**
     * The transfer that a `FILE_ACK` confirms, or null. For an encrypted file it must prove that its writer has the key:
     * the transfer ID is on every chunk.
     */
    fun handleIncomingAck(payloadJson: String): FileTransferProgress? {
        val obj = runCatching { JSONObject(payloadJson) }.getOrNull() ?: return null
        val tid = obj.optString("tid")
        val out = outboundMap[tid] ?: return null
        if (out.key != null && obj.optString("p") != FileCrypto.ackProof(out.key, tid)) return null
        val done = out.progress.copy(
            completedChunks = out.progress.totalChunks,
            state = FileTransferState.COMPLETED
        )
        updateUiTransfer(done)
        return done
    }

    /**
     * Ends what is being sent or received for an entry that was unsent. [isTheirs] is asked about the chat of each
     * transfer and, for one that is being received, who is sending it.
     */
    @Synchronized
    fun cancelTransfers(entryId: String, isTheirs: (threadId: String, sender: String?) -> Boolean) {
        fun isOf(p: FileTransferProgress, sender: String?) =
            p.entryId.ifBlank { p.transferId } == entryId && isTheirs(p.threadId, sender)
        val out = outboundMap.values.filter { isOf(it.progress, null) }.map { it.progress.transferId }
        val into = inboundMap.values.filter { isOf(it.progress, it.sender) }.map { it.progress.transferId }
        out.forEach { outboundMap.remove(it) }
        into.forEach { inboundMap.remove(it) }
        _transfers.update { it - (out + into).toSet() }
    }

    fun deleteAttachment(blobPath: String) {
        blobStore.deleteBlob(blobPath)
    }

    fun readEncryptedAttachment(blobPath: String): ByteArray? = blobStore.readDecryptedBlob(blobPath)

    fun storeAttachment(bytes: ByteArray): String = blobStore.storeEncryptedBlob(bytes).first

    private fun updateUiTransfer(progress: FileTransferProgress) {
        _transfers.update { cur ->
            val next = cur + (progress.transferId to progress)
            val finished = next.values.filter {
                it.state == FileTransferState.COMPLETED || it.state == FileTransferState.FAILED
            }
            // The oldest of the finished ones go, so that the list does not grow with every file.
            if (finished.size <= MAX_FINISHED_SHOWN) next
            else next - finished.take(finished.size - MAX_FINISHED_SHOWN).map { it.transferId }.toSet()
        }
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }
}
