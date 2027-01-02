// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.servers

import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.service.servers.Mailbox
import com.kostadinosk.pulsemesh.service.servers.NostrEvent
import com.kostadinosk.pulsemesh.service.servers.RelayMessage
import com.kostadinosk.pulsemesh.service.servers.ThrowawaySchnorr
import com.kostadinosk.pulsemesh.service.servers.toHex
import java.security.SecureRandom
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The signature, the event ID and the envelope of the independent servers. */
@RunWith(RobolectricTestRunner::class)
class ServersCryptoTest {
    private val random = SecureRandom()

    private fun bytes(hex: String) = ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    /** test-vectors.csv of BIP-340, as published in github.com/bitcoin/bips. */
    @Test
    fun `every official BIP-340 vector gives the published result`() {
        val rows = javaClass.getResourceAsStream("/bip340-test-vectors.csv")!!.bufferedReader().readLines()
            .drop(1).filter { it.isNotBlank() }.map { it.split(",", limit = 8) }
        assertEquals((0..18).map { it.toString() }, rows.map { it[0] })
        var signed = 0
        for (row in rows) {
            val (index, secret, public, aux, message) = row
            val signature = row[5]
            assertEquals("vector $index", row[6] == "TRUE", ThrowawaySchnorr.verify(bytes(message), bytes(public), bytes(signature)))
            if (secret.isEmpty()) continue
            signed++
            assertEquals("key $index", public.lowercase(), ThrowawaySchnorr.publicKey(bytes(secret)).toHex())
            assertEquals("signature $index", signature.lowercase(), ThrowawaySchnorr.sign(bytes(message), bytes(secret), bytes(aux)).toHex())
        }
        assertEquals(8, signed)
    }

    @Test
    fun `a changed message, key or signature does not verify`() {
        repeat(5) {
            val key = ThrowawaySchnorr.newKey(random)
            val message = ByteArray(32).also { random.nextBytes(it) }
            val public = ThrowawaySchnorr.publicKey(key)
            val sig = ThrowawaySchnorr.sign(message, key, ByteArray(32))
            assertTrue(ThrowawaySchnorr.verify(message, public, sig))
            fun ByteArray.flipped(at: Int) = copyOf().also { b -> b[at] = (b[at].toInt() xor 1).toByte() }
            assertFalse(ThrowawaySchnorr.verify(message.flipped(3), public, sig))
            assertFalse(ThrowawaySchnorr.verify(message, public, sig.flipped(5)))
            assertFalse(ThrowawaySchnorr.verify(message, public, sig.flipped(60)))
            assertFalse(ThrowawaySchnorr.verify(message, ThrowawaySchnorr.publicKey(ThrowawaySchnorr.newKey(random)), sig))
        }
    }

    /** The hash is of this very text, written by hand from the rules of NIP-01. */
    @Test
    fun `the event ID is the hash of the text that NIP-01 prescribes`() {
        val pubkey = "ab".repeat(32)
        val content = "a/b \"q\" \\ \n\r\t\b\u000C Ελλάδα 😀"
        val text = "[0,\"$pubkey\",1700000000,1,[[\"x\",\"1/2\"],[\"expiration\",\"5\"]]," +
            "\"a/b \\\"q\\\" \\\\ \\n\\r\\t\\b\\f Ελλάδα 😀\"]"
        val expected = java.security.MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        val found = NostrEvent.idOf(pubkey, 1700000000, 1, listOf(listOf("x", "1/2"), listOf("expiration", "5")), content)
        assertArrayEquals(expected, found)
    }

    @Test
    fun `an event survives the way over a relay and any change is seen`() {
        val event = NostrEvent.create(1700000000, 4477, listOf(listOf("x", "aa")), "abc/+=\"\n", random)
        val back = NostrEvent.parse(JSONObject(event.toJson()))!!
        assertTrue(back.isAuthentic())
        fun changed(edit: JSONObject.() -> Unit) = NostrEvent.parse(JSONObject(event.toJson()).apply(edit))
        assertFalse(changed { put("content", "x") }!!.isAuthentic())
        assertFalse(changed { put("created_at", 1700000001) }!!.isAuthentic())
        assertFalse(changed { put("id", "00".repeat(32)) }!!.isAuthentic())
        assertFalse(changed { put("sig", "00".repeat(64)) }!!.isAuthentic())
        assertFalse(changed { put("sig", "zz") }!!.isAuthentic())
        assertNull(changed { put("kind", "4477") })
        assertNull(changed { put("tags", "x") })
        assertNull(changed { remove("content") })
        val other = NostrEvent.create(1700000000, 4477, listOf(listOf("x", "aa")), "abc", random)
        assertNotEquals("every event has its own key", event.pubkey, other.pubkey)
    }

    @Test
    fun `text that is no message of a relay is refused without an error`() {
        for (bad in listOf("", "{}", "[", "[\"EVENT\"", "nonsense", "[".repeat(100_000), "[{\"a\":".repeat(50_000), "['".repeat(9), "[/*[[[[[[[*/1]")) {
            assertNull(bad.take(20), RelayMessage.parse(bad))
        }
        assertNotNull(RelayMessage.parse("[\"NOTICE\",\"[[[[[[[[[[ ' / \\\" [[[\"]"))
    }

    private class Two {
        val a = TacticalE2eeManager.generateKeyPair()
        val b = TacticalE2eeManager.generateKeyPair()
        val fromA = TacticalE2eeManager.computeEcdhSharedSecret(a.privateKeyBase64, b.publicKeyBase64)
        val fromB = TacticalE2eeManager.computeEcdhSharedSecret(b.privateKeyBase64, a.publicKeyBase64)
    }

    @Test
    fun `both ends find the same mailbox, and each day and direction has its own`() {
        val two = Two()
        val sent = Mailbox.of(two.fromA, two.a.publicKeyBase64, 20_000)
        val read = Mailbox.of(two.fromB, two.a.publicKeyBase64, 20_000)
        assertEquals(sent.tag, read.tag)
        assertTrue(sent.tag.matches(Regex("[0-9a-f]{32}")))
        val sealed = sent.seal("hello".toByteArray(), random)!!
        assertEquals("hello", String(read.open(sealed)!!))

        val wayBack = Mailbox.of(two.fromB, two.b.publicKeyBase64, 20_000)
        val nextDay = Mailbox.of(two.fromB, two.a.publicKeyBase64, 20_001)
        assertEquals(3, setOf(sent.tag, wayBack.tag, nextDay.tag).size)
        assertNull("a message sent back to its sender", wayBack.open(sealed))
        assertNull("a message moved to another day", nextDay.open(sealed))
        val stranger = Two()
        assertNull(Mailbox.of(stranger.fromA, two.a.publicKeyBase64, 20_000).open(sealed))
    }

    @Test
    fun `an envelope shows only its step, opens only unchanged and never the same way twice`() {
        val two = Two()
        val box = Mailbox.of(two.fromA, two.a.publicKeyBase64, 1)
        assertEquals(box.seal(ByteArray(1) { 1 }, random)!!.length, box.seal(ByteArray(1020) { 1 }, random)!!.length)
        assertTrue(box.seal(ByteArray(1021), random)!!.length > box.seal(ByteArray(1020), random)!!.length)
        val largest = Mailbox.STEPS.last() - 4
        assertEquals(largest, box.open(box.seal(ByteArray(largest) { 7 }, random)!!)!!.size)
        assertNull(box.seal(ByteArray(largest + 1), random))
        val sealed = box.seal("x".toByteArray(), random)!!
        assertNotEquals(sealed, box.seal("x".toByteArray(), random))
        for (at in listOf(0, 20, sealed.length / 2)) {
            val other = if (sealed[at] == 'A') 'B' else 'A'
            assertNull(box.open(sealed.replaceRange(at, at + 1, other.toString())))
        }
        for (bad in listOf("", "%%%", "$sealed\n", " $sealed", "AAAA", "A".repeat(Mailbox.MAX_CONTENT + 4))) assertNull(box.open(bad))
        val whole = NostrEvent.create(1, 4477, listOf(listOf("x", box.tag), listOf("expiration", "1")), box.seal(ByteArray(largest), random)!!, random)
        assertTrue("fits a relay that takes 64 KB", whole.toJson().length + 20 < 65_536)
    }
}
