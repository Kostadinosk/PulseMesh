// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.service

import android.util.Base64
import android.util.Base64InputStream
import android.util.Base64OutputStream
import com.kostadinosk.pulsemesh.crypto.GcmInputStream
import com.kostadinosk.pulsemesh.crypto.GcmOutputStream
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import java.io.EOFException
import java.io.FilterInputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.Writer
import java.security.SecureRandom
import javax.crypto.spec.SecretKeySpec
import org.json.JSONObject

/** Who a backup is from: all that a file of 2.4.9 and older holds. The chats are in a field of their own. */
data class PulseMeshBackupPayload(
    val formatVersion: Int = 2,
    val exportedAtEpochMs: Long = System.currentTimeMillis(),
    val operatorCallsign: String,
    val nodeId: String,
    val claimedUsername: String,
    val ecPublicKey: String,
    val ecPrivateKey: String,
    val iceMedicalInfo: String,
    val meshChannel: String
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("v", formatVersion)
        put("exportedAt", exportedAtEpochMs)
        put("callsign", operatorCallsign)
        put("nodeId", nodeId)
        put("username", claimedUsername)
        put("pub", ecPublicKey)
        put("priv", ecPrivateKey)
        put("ice", iceMedicalInfo)
        put("channel", meshChannel)
    }

    companion object {
        fun fromJson(obj: JSONObject) = PulseMeshBackupPayload(
            formatVersion = obj.optInt("v", 2),
            exportedAtEpochMs = obj.optLong("exportedAt", System.currentTimeMillis()),
            operatorCallsign = obj.optString("callsign", "Operator"),
            nodeId = obj.optString("nodeId", ""),
            claimedUsername = obj.optString("username", ""),
            ecPublicKey = obj.optString("pub", obj.optString("ecPublicKey", obj.optString("x25519PublicKey", ""))),
            ecPrivateKey = obj.optString("priv", obj.optString("ecPrivateKey", obj.optString("x25519PrivateKey", ""))),
            iceMedicalInfo = obj.optString("ice", ""),
            meshChannel = obj.optString("channel", "pulsemesh_live_primary")
        )
    }
}

/** [Base64InputStream] takes a read of one to three characters for the end of the file. A slow source can cause that. */
private class FullReads(input: InputStream) : FilterInputStream(input) {
    override fun read(b: ByteArray, off: Int, len: Int): Int {
        var n = 0
        while (n < len) {
            val read = super.read(b, off + n, len - n)
            if (read < 0) return if (n == 0) -1 else n
            n += read
        }
        return n
    }
}

/** The file does not start as a backup does. */
class NotABackupException : IllegalArgumentException("Invalid .pmbackup header (expected PMBK2:).")

/**
 * The encryption of an offline backup (.pmbackup):
 * - PBKDF2-HMAC-SHA256 (600,000 iterations) + AES-256-GCM with AAD "PM_BACKUP_V2"
 * - Envelope: PMBK2:<base64(salt16 || iv12 || ciphertext+tag)>, the same as in 2.4.9 and in the web app
 *
 * It is written and read in small pieces, because the chats of years with their photos do not fit in memory.
 */
object EncryptedBackupManager {
    const val MAGIC_PREFIX = "PMBK2:"
    const val MIN_PASSPHRASE = 8
    private const val PBKDF2_ITERATIONS = 600_000
    private const val SALT_LEN = 16
    private const val IV_LEN = 12
    private const val PIECE = 32 * 1024
    private val AAD_BYTES = "PM_BACKUP_V2".toByteArray(Charsets.UTF_8)

    /** Encrypts what [body] writes. The caller closes [out]. */
    fun write(out: OutputStream, passphrase: String, iterations: Int = PBKDF2_ITERATIONS, body: (Writer) -> Unit) {
        require(passphrase.length >= MIN_PASSPHRASE) { "Backup passphrase must be at least 8 characters." }
        val rng = SecureRandom()
        val salt = ByteArray(SALT_LEN).also { rng.nextBytes(it) }
        val iv = ByteArray(IV_LEN).also { rng.nextBytes(it) }
        val buffered = out.buffered(PIECE)
        buffered.write(MAGIC_PREFIX.toByteArray())
        val base64 = Base64OutputStream(buffered, Base64.NO_WRAP or Base64.NO_CLOSE)
        base64.write(salt)
        base64.write(iv)
        val gcm = GcmOutputStream(base64, deriveAesKey(passphrase, salt, iterations), iv, AAD_BYTES)
        gcm.buffered(PIECE).writer(Charsets.UTF_8).apply(body).flush()
        gcm.finish()
        base64.close()
        buffered.flush()
    }

    /**
     * The decrypted text of a backup. See [GcmInputStream]: only at the end is it known that the passphrase is right
     * and the file is whole.
     */
    fun open(source: InputStream, passphrase: String, iterations: Int = PBKDF2_ITERATIONS): InputStream {
        val input = source.buffered(PIECE)
        var c = input.read()
        while (c == ' '.code || c in 9..13) c = input.read()
        for (expected in MAGIC_PREFIX) {
            if (c != expected.code) throw NotABackupException()
            input.mark(1)
            c = input.read()
        }
        if (c >= 0) input.reset()
        val base64 = Base64InputStream(FullReads(input), Base64.DEFAULT)
        fun take(size: Int) = ByteArray(size).also { bytes ->
            var n = 0
            while (n < size) {
                val read = base64.read(bytes, n, size - n)
                if (read < 0) throw EOFException("Truncated .pmbackup payload.")
                n += read
            }
        }
        val salt = take(SALT_LEN)
        val iv = take(IV_LEN)
        return GcmInputStream(base64, deriveAesKey(passphrase, salt, iterations), iv, AAD_BYTES)
    }

    private fun deriveAesKey(passphrase: String, salt: ByteArray, iterations: Int) =
        SecretKeySpec(TacticalE2eeManager.derivePbkdf2HmacSha256Bytes(passphrase, salt, iterations, 32), "AES")
}
