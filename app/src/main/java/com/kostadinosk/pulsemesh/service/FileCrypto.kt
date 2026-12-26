// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.service

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Everything about one file of a private or group chat. It travels only inside an encrypted message. */
class FileOffer(
    val name: String,
    val mime: String,
    val size: Long,
    val chunkSize: Int,
    val key: ByteArray,
    /** Set when the file is offered again: [FileCrypto.refOf] the message that offered it first. */
    val ref: String = ""
) {
    val chunks: Int get() = FileCrypto.chunkCount(size, chunkSize)

    /** Every sending of a file has its own key, and with it its own transfer ID. */
    val transferId: String get() = FileCrypto.transferIdOf(key)
}

/**
 * Encryption of files in private and group chats. Each file has its own random AES-256-GCM key. A chunk on air shows
 * the transfer ID, its number and the count, and all three are authenticated with its bytes.
 *
 * The offer is the text of an ordinary encrypted message: a sentence for versions that do not know it, followed by
 * the offer as variation selectors, one for each byte, which screens do not draw.
 *
 * The whole packet of that message has to stay under 2048 bytes: a phone with 2.4.9 and only Bluetooth crashes when
 * it passes on a longer one. So the offer is small, and long names and types are cut.
 */
object FileCrypto {

    const val MAX_CHUNKS = 4096
    const val MAX_CHUNK_BYTES = 32 * 1024
    const val MAX_FILE_BYTES = MAX_CHUNKS.toLong() * MAX_CHUNK_BYTES

    /** The name and, if it is not one of [TYPES], the type of a file take this much of an offer at most. */
    private const val MAX_TEXT_BYTES = 48
    private const val MAX_TYPE_BYTES = 32
    private const val NONCE_BYTES = 12
    private const val KEY_BYTES = 32
    private const val REF_BYTES = 6

    /** Before the fields: "PF" and the version of the format. */
    private val MAGIC = byteArrayOf('P'.code.toByte(), 'F'.code.toByte(), 1)

    /** Common types, sent as their place in this list, counted from 1. Add new ones at the end only. */
    private val TYPES = listOf(
        "image/jpeg", "image/png", "image/gif", "image/webp", "application/pdf", "application/octet-stream",
        "text/plain", "video/mp4", "audio/mpeg", "audio/mp4", "application/zip",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "application/msword", "application/vnd.android.package-archive", "application/gpx+xml", "image/heic"
    )

    private val random = SecureRandom()

    private fun randomBytes(count: Int) = ByteArray(count).also { random.nextBytes(it) }

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)

    fun newKey(): ByteArray = randomBytes(KEY_BYTES)

    fun chunkCount(size: Long, chunkSize: Int): Int = maxOf(1L, (size + chunkSize - 1) / chunkSize).toInt()

    /** The ID that the chunks of a file show. It says nothing about the key. */
    fun transferIdOf(key: ByteArray): String = "ft_" + hex(sha256("PMF1 id".toByteArray() + key).copyOf(8))

    /** The short name of a message, for an offer that repeats it. */
    fun refOf(messageId: String): String = hex(sha256(messageId.toByteArray(Charsets.UTF_8)).copyOf(REF_BYTES))

    /** What the recipient sends back when a file is complete. Only who has the key can make it. */
    fun ackProof(key: ByteArray, transferId: String): String {
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }
        return hex(mac.doFinal("PMF1 ack|$transferId".toByteArray(Charsets.UTF_8)).copyOf(16))
    }

    private fun cipher(mode: Int, key: ByteArray, nonce: ByteArray, transferId: String, index: Int, total: Int) =
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            updateAAD("PMF1|$transferId|$index|$total".toByteArray(Charsets.UTF_8))
        }

    /** One chunk as it goes on air: a fresh nonce, then ciphertext and tag. */
    fun seal(key: ByteArray, transferId: String, index: Int, total: Int, plain: ByteArray): ByteArray {
        val nonce = randomBytes(NONCE_BYTES)
        return nonce + cipher(Cipher.ENCRYPT_MODE, key, nonce, transferId, index, total).doFinal(plain)
    }

    /** Null if the bytes, the number, the count, the transfer or the key are not those of [seal]. */
    fun open(key: ByteArray, transferId: String, index: Int, total: Int, sealed: ByteArray): ByteArray? = runCatching {
        cipher(Cipher.DECRYPT_MODE, key, sealed.copyOfRange(0, NONCE_BYTES), transferId, index, total)
            .doFinal(sealed, NONCE_BYTES, sealed.size - NONCE_BYTES)
    }.getOrNull()

    /** True if the numbers of a file fit each other and the limits. */
    fun isPlausible(size: Long, chunks: Int, chunkSize: Int): Boolean =
        size in 0..MAX_FILE_BYTES && chunkSize in 1..MAX_CHUNK_BYTES && chunks in 1..MAX_CHUNKS &&
            chunks == chunkCount(size, chunkSize)

    private fun utf8Size(text: String) = text.toByteArray(Charsets.UTF_8).size

    private fun cut(text: String, maxBytes: Int): String {
        var end = 0
        var bytes = 0
        while (end < text.length) {
            val next = end + Character.charCount(text.codePointAt(end))
            bytes += utf8Size(text.substring(end, next))
            if (bytes > maxBytes) break
            end = next
        }
        return text.substring(0, end)
    }

    /** A shorter name keeps its ending, which says what kind of file it is. */
    private fun shortName(name: String, maxBytes: Int): String {
        if (utf8Size(name) <= maxBytes) return name
        val dot = name.lastIndexOf('.')
        val ending = if (dot > 0) name.substring(dot).takeIf { utf8Size(it) <= 10 }.orEmpty() else ""
        return cut(name.removeSuffix(ending), maxBytes - utf8Size(ending)) + ending
    }

    private fun selectorOf(byte: Int) = if (byte < 16) 0xFE00 + byte else 0xE0100 + byte - 16

    private fun byteOf(codePoint: Int): Int? = when (codePoint) {
        in 0xFE00..0xFE0F -> codePoint - 0xFE00
        in 0xE0100..0xE01EF -> codePoint - 0xE0100 + 16
        else -> null
    }

    fun offerText(sentence: String, offer: FileOffer): String {
        var typeCode = TYPES.indexOf(offer.mime) + 1
        var type = ByteArray(0)
        if (typeCode == 0) {
            type = offer.mime.toByteArray(Charsets.UTF_8)
            if (type.size > MAX_TYPE_BYTES) {
                type = ByteArray(0)
                typeCode = TYPES.indexOf("application/octet-stream") + 1
            }
        }
        val name = shortName(offer.name, MAX_TEXT_BYTES - type.size).toByteArray(Charsets.UTF_8)
        val ref = offer.ref.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

        val fields = ByteBuffer.allocate(MAGIC.size + 1 + KEY_BYTES + 4 + 2 + ref.size + 2 + type.size + name.size)
        fields.put(MAGIC)
        fields.put((if (ref.isEmpty()) 0 else 1).toByte())
        fields.put(offer.key)
        fields.putInt(offer.size.toInt())
        fields.putShort(offer.chunkSize.toShort())
        fields.put(ref)
        fields.put(typeCode.toByte())
        if (typeCode == 0) fields.put(type.size.toByte()).put(type)
        fields.put(name)

        return buildString {
            append(sentence)
            for (i in 0 until fields.position()) appendCodePoint(selectorOf(fields.get(i).toInt() and 0xFF))
        }
    }

    /** The offer at the end of a decrypted message, or null if there is none that this version can take. */
    fun readOffer(text: String): FileOffer? {
        val reversed = java.io.ByteArrayOutputStream()
        var end = text.length
        while (end > 0) {
            val codePoint = text.codePointBefore(end)
            reversed.write(byteOf(codePoint) ?: break)
            end -= Character.charCount(codePoint)
        }
        val bytes = reversed.toByteArray().apply { reverse() }
        if (bytes.size <= MAGIC.size || !bytes.copyOf(MAGIC.size).contentEquals(MAGIC)) return null
        return runCatching {
            val fields = ByteBuffer.wrap(bytes, MAGIC.size, bytes.size - MAGIC.size)
            fun take(count: Int) = ByteArray(count).also { fields.get(it) }
            val hasRef = fields.get().toInt() and 1 != 0
            val key = take(KEY_BYTES)
            val size = fields.int.toLong()
            val chunkSize = fields.short.toInt() and 0xFFFF
            val ref = if (hasRef) hex(take(REF_BYTES)) else ""
            val typeCode = fields.get().toInt() and 0xFF
            val mime = if (typeCode == 0) {
                String(take(fields.get().toInt() and 0xFF), Charsets.UTF_8)
            } else {
                TYPES.getOrElse(typeCode - 1) { "application/octet-stream" }
            }
            FileOffer(String(take(fields.remaining()), Charsets.UTF_8), mime, size, chunkSize, key, ref)
        }.getOrNull()?.takeIf { it.size >= 0 && it.chunkSize > 0 && isPlausible(it.size, it.chunks, it.chunkSize) }
    }
}
