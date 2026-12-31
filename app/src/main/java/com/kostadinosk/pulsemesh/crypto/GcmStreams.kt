// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.crypto

import java.io.FilterOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.IvParameterSpec

private const val BLOCK = 16
private const val BUFFER = 32 * 1024

/**
 * AES-GCM in small pieces. Android's own "AES/GCM/NoPadding" keeps the whole text in memory until the end, which a
 * large backup or file does not survive. The result is the same, byte for byte: AES-CTR is the platform's, and only
 * the check value (GHASH, NIST SP 800-38D) is computed here.
 */
private class GcmParts(key: SecretKey, iv: ByteArray, aad: ByteArray) {
    val ctr: Cipher
    private val tagMask: ByteArray
    private val hash: Ghash

    init {
        require(iv.size == 12)
        fun cipherAt(counterBlock: ByteArray) = Cipher.getInstance("AES/CTR/NoPadding").apply {
            init(Cipher.ENCRYPT_MODE, key, IvParameterSpec(counterBlock))
        }
        // The first key stream block of a zero counter is AES(0), the hash key.
        hash = Ghash(cipherAt(ByteArray(BLOCK)).doFinal(ByteArray(BLOCK)))
        val first = iv.copyOf(BLOCK)
        first[BLOCK - 1] = 1
        tagMask = cipherAt(first).doFinal(ByteArray(BLOCK))
        first[BLOCK - 1] = 2
        ctr = cipherAt(first)
        hash.update(aad, 0, aad.size)
        hash.pad()
    }

    private val aadBytes = aad.size.toLong()
    private var textBytes = 0L

    fun hashCiphertext(bytes: ByteArray, offset: Int, length: Int) {
        hash.update(bytes, offset, length)
        textBytes += length
    }

    fun tag(): ByteArray {
        val sum = hash.finish(aadBytes * 8, textBytes * 8)
        return ByteArray(BLOCK) { (sum[it].toInt() xor tagMask[it].toInt()).toByte() }
    }
}

/** GHASH with a table for each byte value (Shoup). */
private class Ghash(key: ByteArray) {
    private val high = LongArray(256)
    private val low = LongArray(256)
    private var yHigh = 0L
    private var yLow = 0L
    private val rest = ByteArray(BLOCK)
    private var restSize = 0

    init {
        high[128] = longAt(key, 0)
        low[128] = longAt(key, 8)
        var i = 64
        while (i > 0) {
            val h = high[2 * i]
            val l = low[2 * i]
            low[i] = (l ushr 1) or (h shl 63)
            high[i] = (h ushr 1) xor (if (l and 1L != 0L) POLYNOMIAL else 0L)
            i = i shr 1
        }
        i = 2
        while (i < 256) {
            for (j in 1 until i) {
                high[i + j] = high[i] xor high[j]
                low[i + j] = low[i] xor low[j]
            }
            i *= 2
        }
    }

    private fun longAt(b: ByteArray, at: Int): Long {
        var v = 0L
        for (i in at until at + 8) v = (v shl 8) or (b[i].toLong() and 0xFF)
        return v
    }

    private fun block(b: ByteArray, at: Int) {
        yHigh = yHigh xor longAt(b, at)
        yLow = yLow xor longAt(b, at + 8)
        var zh = 0L
        var zl = 0L
        for (i in 0 until BLOCK) {
            if (i > 0) {
                val out = (zl and 0xFF).toInt()
                zl = (zl ushr 8) or (zh shl 56)
                zh = (zh ushr 8) xor REDUCE[out]
            }
            val y = ((if (i < 8) yLow ushr (8 * i) else yHigh ushr (8 * (i - 8))) and 0xFF).toInt()
            zh = zh xor high[y]
            zl = zl xor low[y]
        }
        yHigh = zh
        yLow = zl
    }

    fun update(b: ByteArray, offset: Int, length: Int) {
        var at = offset
        val end = offset + length
        while (restSize > 0 && at < end) {
            rest[restSize++] = b[at++]
            if (restSize == BLOCK) {
                block(rest, 0)
                restSize = 0
            }
        }
        while (end - at >= BLOCK) {
            block(b, at)
            at += BLOCK
        }
        while (at < end) rest[restSize++] = b[at++]
    }

    fun pad() {
        if (restSize == 0) return
        rest.fill(0, restSize)
        block(rest, 0)
        restSize = 0
    }

    fun finish(aadBits: Long, textBits: Long): ByteArray {
        pad()
        fun bytes(a: Long, b: Long) = ByteArray(BLOCK) { i -> ((if (i < 8) a else b) ushr (56 - 8 * (i % 8))).toByte() }
        block(bytes(aadBits, textBits), 0)
        return bytes(yHigh, yLow)
    }

    private companion object {
        val POLYNOMIAL = 0xE1L shl 56

        /** What the eight bits that fall out of a block add at its start. */
        val REDUCE = LongArray(256) { byte ->
            var h = 0L
            var l = byte.toLong()
            repeat(8) {
                val carry = l and 1L
                l = (l ushr 1) or (h shl 63)
                h = (h ushr 1) xor (if (carry != 0L) POLYNOMIAL else 0L)
            }
            h
        }
    }
}

/** Encrypts to [out]. [finish] adds the check value; without it the result cannot be opened. Does not close [out]. */
class GcmOutputStream(out: OutputStream, key: SecretKey, iv: ByteArray, aad: ByteArray) : FilterOutputStream(out) {
    private val gcm = GcmParts(key, iv, aad)

    override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

    override fun write(b: ByteArray, off: Int, len: Int) {
        var at = off
        while (at < off + len) {
            val n = minOf(BUFFER, off + len - at)
            put(gcm.ctr.update(b, at, n))
            at += n
        }
    }

    private fun put(encrypted: ByteArray?) {
        if (encrypted == null) return
        gcm.hashCiphertext(encrypted, 0, encrypted.size)
        out.write(encrypted)
    }

    fun finish() {
        put(gcm.ctr.doFinal())
        out.write(gcm.tag())
        out.flush()
    }

    override fun close() = out.flush()
}

/**
 * Decrypts [source]. What it returns is not checked until the end is reached: a wrong key or a changed byte throws
 * [AEADBadTagException] there. Read it to the end once, see [drain], before anything in it is used.
 */
class GcmInputStream(private val source: InputStream, key: SecretKey, iv: ByteArray, aad: ByteArray) : InputStream() {
    private val gcm = GcmParts(key, iv, aad)

    /** The last 16 bytes read may be the check value. */
    private val held = ByteArray(BUFFER + BLOCK)
    private var heldSize = 0
    private var plain = ByteArray(0)
    private var plainAt = 0
    private var isDone = false

    private fun fill(): Boolean {
        while (plainAt == plain.size) {
            if (isDone) return false
            val n = source.read(held, heldSize, held.size - heldSize)
            if (n < 0) {
                isDone = true
                val isRight = heldSize == BLOCK && MessageDigest.isEqual(gcm.tag(), held.copyOf(BLOCK))
                if (!isRight) throw AEADBadTagException()
                return false
            }
            heldSize += n
            val ready = heldSize - BLOCK
            if (ready <= 0) continue
            gcm.hashCiphertext(held, 0, ready)
            plain = gcm.ctr.update(held, 0, ready) ?: ByteArray(0)
            plainAt = 0
            held.copyInto(held, 0, ready, heldSize)
            heldSize = BLOCK
        }
        return true
    }

    override fun read(): Int = if (fill()) plain[plainAt++].toInt() and 0xFF else -1

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (!fill()) return -1
        val n = minOf(len, plain.size - plainAt)
        plain.copyInto(b, off, plainAt, plainAt + n)
        plainAt += n
        return n
    }

    override fun close() = source.close()
}

/** Reads to the end. [onStep] is called often, so that it can stop the work with an exception. */
fun InputStream.drain(onStep: () -> Unit = {}) {
    val buffer = ByteArray(BUFFER)
    while (read(buffer) >= 0) onStep()
}
