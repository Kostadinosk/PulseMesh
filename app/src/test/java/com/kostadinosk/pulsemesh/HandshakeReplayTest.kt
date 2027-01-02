// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.crypto.DoubleRatchetEngine
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A first message recorded off the air must not start a session over, however long after. */
@RunWith(RobolectricTestRunner::class)
class HandshakeReplayTest {

    private val alice = TacticalE2eeManager.generateKeyPair()
    private val bob = TacticalE2eeManager.generateKeyPair()
    private val root by lazy { TacticalE2eeManager.computeEcdhSharedSecret(bob.privateKeyBase64, alice.publicKeyBase64) }

    @Before
    fun setUp() = DoubleRatchetEngine.clearAllSessions()

    private fun send(from: String, text: String) = DoubleRatchetEngine.encrypt(from, text.toByteArray())!!

    private fun heal(payload: String) = DoubleRatchetEngine.tryHealResponderAndDecrypt(
        "A", payload, root, bob.privateKeyBase64, bob.publicKeyBase64
    )?.let { String(it) }

    private fun openFresh(payload: String): String? {
        DoubleRatchetEngine.initSessionAsResponder("A", root, bob.privateKeyBase64, bob.publicKeyBase64)
        return DoubleRatchetEngine.decrypt("A", payload)?.let { String(it) }
    }

    @Test
    fun `a replayed old first message does not restart a PMDR2 session`() {
        DoubleRatchetEngine.initSessionAsInitiator("B", root, bob.publicKeyBase64)
        val first = send("B", "one")
        val second = send("B", "two")
        assertEquals("one", openFresh(first))
        val reply = send("A", "reply")
        assertNotNull(DoubleRatchetEngine.decrypt("B", reply))
        assertNotNull(DoubleRatchetEngine.decrypt("A", send("B", "three")))

        val before = DoubleRatchetEngine.exportSessionStateJson("A")
        assertNull(heal(first))
        assertEquals(before, DoubleRatchetEngine.exportSessionStateJson("A"))
        // Also after the session was thrown away on request.
        DoubleRatchetEngine.removeSession("A")
        assertNull(openFresh(first))
        assertNull(heal(first))
        // One that was lost on the way is not a replay.
        assertEquals("two", heal(second))
    }

    @Test
    fun `a healed message is not healed twice`() {
        DoubleRatchetEngine.initSessionAsInitiator("B", root, bob.publicKeyBase64)
        val first = send("B", "one")
        assertEquals("one", heal(first))
        assertNotNull(send("A", "reply"))
        assertNull(heal(first))
    }

    @Test
    fun `an answered PMDR3 handshake stays answered after the session is dropped`() {
        val spk = TacticalE2eeManager.generateSignedPreKey(bob.privateKeyBase64, "spk_1")!!
        DoubleRatchetEngine.initSessionV3AsInitiator(
            peerId = "B", localIdentityPrivB64 = alice.privateKeyBase64, localIdentityPubB64 = alice.publicKeyBase64,
            peerIdentityPubB64 = bob.publicKeyBase64, peerSpkId = spk.spkId, peerSpkPubB64 = spk.publicKeyBase64,
            peerSpkSigB64 = spk.signatureBase64
        )
        val first = send("B", "one")
        fun open() = DoubleRatchetEngine.decryptV3(
            "A", first, bob.privateKeyBase64, listOf(alice.publicKeyBase64), { spk.privateKeyBase64 to spk.publicKeyBase64 }
        )?.let { String(it) }
        assertEquals("one", open())
        DoubleRatchetEngine.removeSession("A")
        assertNull(open())
        assertEquals(true, DoubleRatchetEngine.isAnsweredHandshake("A", first))
    }
}
