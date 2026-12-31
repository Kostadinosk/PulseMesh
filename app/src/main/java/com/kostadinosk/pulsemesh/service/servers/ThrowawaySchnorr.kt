// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.service.servers

import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * BIP-340 signatures on secp256k1, which Nostr relays ask of every event.
 *
 * ONLY for keys that sign one event and are then thrown away. The arithmetic is not constant time, so a program that
 * measures it could learn the key. For a key that never signs again and names nobody that gives nothing away. No
 * message and no identity is protected by this code: that is the job of the envelope and of the ratchet inside it.
 */
internal object ThrowawaySchnorr {
    private val TWO = BigInteger.valueOf(2)
    private val THREE = BigInteger.valueOf(3)
    private val SEVEN = BigInteger.valueOf(7)
    private val P = BigInteger("FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFEFFFFFC2F", 16)
    private val N = BigInteger("FFFFFFFFFFFFFFFFFFFFFFFFFFFFFFFEBAAEDCE6AF48A03BBFD25E8CD0364141", 16)
    private val SQRT_EXPONENT = P.add(BigInteger.ONE).shiftRight(2)
    private val G = Point(
        BigInteger("79BE667EF9DCBBAC55A06295CE870B07029BFCDB2DCE28D959F2815B16F81798", 16),
        BigInteger("483ADA7726A3C4655DA4FBFC0E1108A8FD17B448A68554199C47D08FFB10D4B8", 16),
        BigInteger.ONE
    )
    private val INFINITY = Point(BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO)

    /** Jacobian coordinates: x = X/Z^2, y = Y/Z^3. Z = 0 is the point at infinity. */
    private class Point(val x: BigInteger, val y: BigInteger, val z: BigInteger) {
        val isInfinity get() = z.signum() == 0

        fun affine(): Point {
            if (isInfinity || z == BigInteger.ONE) return this
            val inverse = z.modInverse(P)
            val square = inverse.multiply(inverse).mod(P)
            return Point(x.multiply(square).mod(P), y.multiply(square).multiply(inverse).mod(P), BigInteger.ONE)
        }
    }

    private fun double(p: Point): Point {
        if (p.isInfinity || p.y.signum() == 0) return INFINITY
        val yy = p.y.multiply(p.y).mod(P)
        val s = p.x.multiply(yy).shiftLeft(2).mod(P)
        val m = p.x.multiply(p.x).multiply(THREE).mod(P)
        val x = m.multiply(m).subtract(s.shiftLeft(1)).mod(P)
        val y = m.multiply(s.subtract(x)).subtract(yy.multiply(yy).shiftLeft(3)).mod(P)
        return Point(x, y, p.y.multiply(p.z).shiftLeft(1).mod(P))
    }

    private fun add(a: Point, b: Point): Point {
        if (a.isInfinity) return b
        if (b.isInfinity) return a
        val za = a.z.multiply(a.z).mod(P)
        val zb = b.z.multiply(b.z).mod(P)
        val ua = a.x.multiply(zb).mod(P)
        val ub = b.x.multiply(za).mod(P)
        val sa = a.y.multiply(zb).multiply(b.z).mod(P)
        val sb = b.y.multiply(za).multiply(a.z).mod(P)
        if (ua == ub) return if (sa == sb) double(a) else INFINITY
        val h = ub.subtract(ua).mod(P)
        val r = sb.subtract(sa).mod(P)
        val hh = h.multiply(h).mod(P)
        val hhh = hh.multiply(h).mod(P)
        val v = ua.multiply(hh).mod(P)
        val x = r.multiply(r).subtract(hhh).subtract(v.shiftLeft(1)).mod(P)
        val y = r.multiply(v.subtract(x)).subtract(sa.multiply(hhh)).mod(P)
        return Point(x, y, h.multiply(a.z).multiply(b.z).mod(P))
    }

    /** a*G + b*[q], with one run of doublings for both. */
    private fun multiply(a: BigInteger, b: BigInteger = BigInteger.ZERO, q: Point = INFINITY): Point {
        val both = add(G, q)
        var result = INFINITY
        for (bit in maxOf(a.bitLength(), b.bitLength()) - 1 downTo 0) {
            result = double(result)
            val useG = a.testBit(bit)
            val useQ = b.testBit(bit)
            if (useG && useQ) result = add(result, both)
            else if (useG) result = add(result, G)
            else if (useQ) result = add(result, q)
        }
        return result.affine()
    }

    /** The point with this x and an even y, or null if there is none. */
    private fun liftX(x: BigInteger): Point? {
        if (x >= P) return null
        val c = x.modPow(THREE, P).add(SEVEN).mod(P)
        val y = c.modPow(SQRT_EXPONENT, P)
        if (y.multiply(y).mod(P) != c) return null
        return Point(x, if (y.testBit(0)) P.subtract(y) else y, BigInteger.ONE)
    }

    private fun number(bytes: ByteArray) = BigInteger(1, bytes)

    private fun bytes32(value: BigInteger): ByteArray {
        val raw = value.toByteArray()
        val out = ByteArray(32)
        val length = minOf(raw.size, 32)
        System.arraycopy(raw, raw.size - length, out, 32 - length, length)
        return out
    }

    private fun taggedHash(tag: String, vararg parts: ByteArray): ByteArray {
        val sha = MessageDigest.getInstance("SHA-256")
        val tagHash = sha.digest(tag.toByteArray(Charsets.UTF_8))
        sha.update(tagHash)
        sha.update(tagHash)
        parts.forEach { sha.update(it) }
        return sha.digest()
    }

    private fun challenge(r: ByteArray, publicKey: ByteArray, message: ByteArray) =
        number(taggedHash("BIP0340/challenge", r, publicKey, message)).mod(N)

    fun newKey(random: SecureRandom): ByteArray {
        while (true) {
            val key = ByteArray(32).also { random.nextBytes(it) }
            val d = number(key)
            if (d.signum() > 0 && d < N) return key
        }
    }

    fun publicKey(secretKey: ByteArray): ByteArray {
        val d = number(secretKey)
        require(secretKey.size == 32 && d.signum() > 0 && d < N) { "Not a secp256k1 key" }
        return bytes32(multiply(d).x)
    }

    fun sign(message: ByteArray, secretKey: ByteArray, auxRandom: ByteArray): ByteArray {
        val given = number(secretKey)
        require(secretKey.size == 32 && given.signum() > 0 && given < N) { "Not a secp256k1 key" }
        require(auxRandom.size == 32) { "32 random bytes are needed" }
        val point = multiply(given)
        val publicKey = bytes32(point.x)
        val d = if (point.y.testBit(0)) N.subtract(given) else given
        val mask = taggedHash("BIP0340/aux", auxRandom)
        val hidden = bytes32(d).also { for (i in it.indices) it[i] = (it[i].toInt() xor mask[i].toInt()).toByte() }
        val chosen = number(taggedHash("BIP0340/nonce", hidden, publicKey, message)).mod(N)
        check(chosen.signum() != 0) { "No nonce" }
        val nonce = multiply(chosen)
        val k = if (nonce.y.testBit(0)) N.subtract(chosen) else chosen
        val r = bytes32(nonce.x)
        val signature = r + bytes32(k.add(challenge(r, publicKey, message).multiply(d)).mod(N))
        check(verify(message, publicKey, signature)) { "The signature does not verify" }
        return signature
    }

    fun verify(message: ByteArray, publicKey: ByteArray, signature: ByteArray): Boolean {
        if (publicKey.size != 32 || signature.size != 64) return false
        val point = liftX(number(publicKey)) ?: return false
        val rBytes = signature.copyOfRange(0, 32)
        val r = number(rBytes)
        val s = number(signature.copyOfRange(32, 64))
        if (r >= P || s >= N) return false
        val e = challenge(rBytes, publicKey, message)
        val found = multiply(s, N.subtract(e).mod(N), point)
        return !found.isInfinity && !found.y.testBit(0) && found.x == r
    }
}
