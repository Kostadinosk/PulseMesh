// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.service.servers

import android.util.Base64
import com.kostadinosk.pulsemesh.crypto.DoubleRatchetEngine
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Where one contact leaves messages for another on one day, and the key they are closed with.
 *
 * Both come from the ECDH secret of the two identity keys, so only the two can find or make them. The sender's key
 * and the day are part of the derivation: the way back has other mailboxes, and so has the next day.
 */
internal class Mailbox private constructor(val tag: String, private val key: SecretKeySpec) {

    /** Base64 of nonce and ciphertext. Null if [plain] is longer than the largest step. */
    fun seal(plain: ByteArray, random: SecureRandom): String? {
        val size = STEPS.firstOrNull { it >= plain.size + LENGTH_BYTES } ?: return null
        val padded = ByteArray(size)
        for (i in 0 until LENGTH_BYTES) padded[i] = (plain.size ushr (8 * (LENGTH_BYTES - 1 - i))).toByte()
        System.arraycopy(plain, 0, padded, LENGTH_BYTES, plain.size)
        val nonce = ByteArray(NONCE_BYTES).also { random.nextBytes(it) }
        return Base64.encodeToString(nonce + cipher(Cipher.ENCRYPT_MODE, nonce).doFinal(padded), Base64.NO_WRAP)
    }

    /** Null if the other end of this mailbox did not make [content] for this day. */
    fun open(content: String): ByteArray? {
        if (content.length > MAX_CONTENT) return null
        return try {
            val raw = Base64.decode(content, Base64.NO_WRAP)
            if (raw.size - NONCE_BYTES - TAG_BYTES !in STEPS) return null
            // There is one way to write an envelope, so that a copy with other text around it is not another one.
            if (Base64.encodeToString(raw, Base64.NO_WRAP) != content) return null
            val padded = cipher(Cipher.DECRYPT_MODE, raw.copyOf(NONCE_BYTES)).doFinal(raw, NONCE_BYTES, raw.size - NONCE_BYTES)
            var length = 0
            for (i in 0 until LENGTH_BYTES) length = (length shl 8) or (padded[i].toInt() and 0xFF)
            if (length !in 1..padded.size - LENGTH_BYTES) null else padded.copyOfRange(LENGTH_BYTES, LENGTH_BYTES + length)
        } catch (e: IllegalArgumentException) {
            null
        } catch (e: GeneralSecurityException) {
            null
        }
    }

    private fun cipher(mode: Int, nonce: ByteArray): Cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, key, GCMParameterSpec(TAG_BYTES * 8, nonce))
        updateAAD(tag.toByteArray(Charsets.UTF_8))
    }

    companion object {
        const val DAY_MS = 86_400_000L
        private const val LENGTH_BYTES = 4
        private const val NONCE_BYTES = 12
        private const val TAG_BYTES = 16
        private val SALT = "PULSEMESH_SERVERS_V1".toByteArray(Charsets.UTF_8)

        /** A relay sees only which step a message fits in. The last one stays under the 64 KB that relays often allow. */
        val STEPS = listOf(1, 2, 4, 8, 16, 32, 44).map { it * 1024 }
        val MAX_CONTENT = (STEPS.last() + NONCE_BYTES + TAG_BYTES + 2) / 3 * 4

        fun dayOf(ms: Long): Long = Math.floorDiv(ms, DAY_MS)

        /** [senderPublicKey]: the identity key of whoever writes into this mailbox. */
        fun of(sharedSecret: ByteArray, senderPublicKey: String, day: Long): Mailbox {
            val sender = sha256(Base64.decode(senderPublicKey.trim(), Base64.DEFAULT)).toHex()
            fun derive(use: String, length: Int) = DoubleRatchetEngine.hkdfDeriveKey(
                sharedSecret, SALT, "$use|$sender|$day".toByteArray(Charsets.UTF_8), length
            )
            return Mailbox(derive("tag", 16).toHex(), SecretKeySpec(derive("key", 32), "AES"))
        }
    }
}
