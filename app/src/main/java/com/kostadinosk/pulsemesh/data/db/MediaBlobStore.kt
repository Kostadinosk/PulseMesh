// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.data.db

import android.content.Context
import com.kostadinosk.pulsemesh.crypto.GcmInputStream
import com.kostadinosk.pulsemesh.crypto.GcmOutputStream
import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

private const val IV_BYTES = 12

/**
 * Encrypts binary media attachments (HD photos, voice notes, shared PDF/GPX/APK/ZIP files)
 * into `filesDir/media_blobs/<sha256>.enc` using the AndroidKeyStore-wrapped database passphrase
 * so large attachments stay out of SQLite rows AND remain encrypted at rest on both Lite and Full.
 */
class MediaBlobStore(context: Context) {

    private val appContext = context.applicationContext
    private val blobDir: File = File(appContext.filesDir, "media_blobs").apply {
        if (!exists()) mkdirs()
    }
    private val secureRandom = SecureRandom()

    private fun deriveMediaAesKey(): SecretKey {
        val dbSecret = com.kostadinosk.pulsemesh.crypto.KeystoreMasterKeyManager
            .getOrCreateDatabasePassphrase(appContext)
        val derived = MessageDigest.getInstance("SHA-256").digest(
            dbSecret + "PM_MEDIA_BLOB_V15".toByteArray(Charsets.UTF_8)
        )
        return SecretKeySpec(derived, "AES")
    }

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    /**
     * Encrypts and stores `plainBytes` under its SHA-256 digest name; returns Pair(relativePath, sha256).
     */
    fun storeEncryptedBlob(plainBytes: ByteArray, digestHex: String = sha256Hex(plainBytes)): Pair<String, String> {
        val relPath = "media_blobs/$digestHex.enc"
        val outFile = File(appContext.filesDir, relPath)
        outFile.parentFile?.mkdirs()

        val key = deriveMediaAesKey()
        val iv = ByteArray(12).also { secureRandom.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        cipher.updateAAD(digestHex.toByteArray(Charsets.UTF_8))
        val ct = cipher.doFinal(plainBytes)

        // Written one after the other: a joined copy of a large file is not needed.
        outFile.outputStream().use {
            it.write(iv)
            it.write(ct)
        }
        return relPath to digestHex
    }

    fun readDecryptedBlob(relativePath: String): ByteArray? {
        if (relativePath.isBlank()) return null
        val file = File(appContext.filesDir, relativePath)
        if (!file.exists()) return null
        val expectedHash = file.nameWithoutExtension
        return runCatching {
            val combined = file.readBytes()
            if (combined.size <= 12) return@runCatching null
            val iv = combined.copyOfRange(0, 12)
            val key = deriveMediaAesKey()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            cipher.updateAAD(expectedHash.toByteArray(Charsets.UTF_8))
            cipher.doFinal(combined, 12, combined.size - 12)
        }.getOrNull()
    }

    /** The content of a blob in small pieces, or null if it is not here. See [GcmInputStream] for when it is checked. */
    fun openBlob(relativePath: String): InputStream? {
        val file = File(appContext.filesDir, relativePath)
        if (relativePath.isBlank() || !file.isFile || file.length() <= IV_BYTES) return null
        val source = file.inputStream()
        val iv = ByteArray(IV_BYTES)
        DataInputStream(source).readFully(iv)
        return GcmInputStream(source, deriveMediaAesKey(), iv, file.nameWithoutExtension.toByteArray(Charsets.UTF_8))
    }

    /** Encrypts the pieces that [next] gives into a file that is no blob yet, see [keep]. Null if their hash is not [digestHex]. */
    fun receive(digestHex: String, next: () -> ByteArray?): File? {
        val file = File.createTempFile("restore", ".tmp", blobDir.apply { mkdirs() })
        var isWhole = false
        try {
            val iv = ByteArray(IV_BYTES).also { secureRandom.nextBytes(it) }
            val digest = MessageDigest.getInstance("SHA-256")
            file.outputStream().use { out ->
                out.write(iv)
                val gcm = GcmOutputStream(out, deriveMediaAesKey(), iv, digestHex.toByteArray(Charsets.UTF_8))
                while (true) {
                    val piece = next() ?: break
                    digest.update(piece)
                    gcm.write(piece)
                }
                gcm.finish()
                out.fd.sync()
            }
            isWhole = digest.digest().joinToString("") { "%02x".format(it) } == digestHex
        } finally {
            if (!isWhole) file.delete()
        }
        return file.takeIf { isWhole }
    }

    /** Makes [received] the blob [digestHex] and returns its path. */
    fun keep(received: File, digestHex: String): String? {
        val relPath = "media_blobs/$digestHex.enc"
        return relPath.takeIf { received.renameTo(File(appContext.filesDir, relPath)) }
    }

    fun deleteBlob(relativePath: String): Boolean {
        if (relativePath.isBlank()) return false
        return runCatching { File(appContext.filesDir, relativePath).delete() }.getOrDefault(false)
    }

    fun wipeAllBlobs() {
        runCatching {
            blobDir.listFiles()?.forEach { it.delete() }
        }
    }
}
