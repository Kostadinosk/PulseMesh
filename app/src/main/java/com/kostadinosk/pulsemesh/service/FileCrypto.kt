// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.service

import android.util.Base64
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.json.JSONObject

/** Everything about one file of a private or group chat. It travels only inside an encrypted message. */
class FileOffer(
    val transferId: String,
    val name: String,
    val mime: String,
    val size: Long,
    val chunks: Int,
    val chunkSize: Int,
    val sha256: String,
    val key: ByteArray
)

/**
 * Encryption of files in private and group chats. Each file has its own random AES-256-GCM key. A chunk on air shows
 * the transfer ID, its number and the count, and all three are authenticated with its bytes.
 *
 * The offer is the text of an ordinary encrypted message: a sentence for versions that do not know it, followed by
 * the offer in Unicode tag characters, which screens do not draw.
 */
object FileCrypto {

    const val MAX_CHUNKS = 4096
    const val MAX_CHUNK_BYTES = 32 * 1024
    const val MAX_FILE_BYTES = MAX_CHUNKS.toLong() * MAX_CHUNK_BYTES

    private const val MARKER = "PMF1:"
    private const val TAG_BASE = 0xE0000
    private const val NONCE_BYTES = 12

    private val random = SecureRandom()

    private fun randomBytes(count: Int) = ByteArray(count).also { random.nextBytes(it) }

    fun newKey(): ByteArray = randomBytes(32)

    fun newTransferId(): String = "ft_" + randomBytes(8).joinToString("") { "%02x".format(it) }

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
            chunks.toLong() == maxOf(1L, (size + chunkSize - 1) / chunkSize)

    fun offerText(sentence: String, offer: FileOffer): String {
        val json = JSONObject()
            .put("t", offer.transferId)
            .put("n", offer.name)
            .put("m", offer.mime)
            .put("s", offer.size)
            .put("c", offer.chunks)
            .put("z", offer.chunkSize)
            .put("h", offer.sha256)
            .put("k", Base64.encodeToString(offer.key, Base64.NO_WRAP))
            .toString()
        val hidden = MARKER + Base64.encodeToString(json.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        return buildString {
            append(sentence)
            for (c in hidden) appendCodePoint(TAG_BASE + c.code)
        }
    }

    /** The offer in a decrypted message, or null if there is none that this version can take. */
    fun readOffer(text: String): FileOffer? {
        val hidden = StringBuilder()
        var i = 0
        while (i < text.length) {
            val codePoint = text.codePointAt(i)
            if (codePoint in TAG_BASE + 0x20..TAG_BASE + 0x7E) hidden.append((codePoint - TAG_BASE).toChar())
            i += Character.charCount(codePoint)
        }
        if (!hidden.startsWith(MARKER)) return null
        return runCatching {
            val json = JSONObject(String(Base64.decode(hidden.substring(MARKER.length), Base64.DEFAULT), Charsets.UTF_8))
            FileOffer(
                transferId = json.getString("t"),
                name = json.getString("n"),
                mime = json.getString("m"),
                size = json.getLong("s"),
                chunks = json.getInt("c"),
                chunkSize = json.getInt("z"),
                sha256 = json.getString("h"),
                key = Base64.decode(json.getString("k"), Base64.DEFAULT)
            )
        }.getOrNull()?.takeIf {
            it.transferId.isNotBlank() && it.transferId.length <= 64 && it.key.size == 32 &&
                isPlausible(it.size, it.chunks, it.chunkSize)
        }
    }
}
