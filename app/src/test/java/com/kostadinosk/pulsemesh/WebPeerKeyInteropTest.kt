// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.service.NodeReplacementProof
import com.kostadinosk.pulsemesh.service.SignedMeshPacketGuard
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** IDs, header signatures and the NODE_REPLACED proof made by the web app's own code, checked by the phone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WebPeerKeyInteropTest {

    private val oldKey = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEW/UFLTlRVjOBMWWeWJgfytGUtNAGsSCiGsqonRmMnpeoq7k5UAs28NY3UQHSIlyZsk7zUC/xt012bPUJ9Vo8uQ=="
    private val oldId = "0x5EC9A8FA7652CA1E"
    private val newKey = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEskF0+R7LuviZ11oU+qDQDIu5MNC9uYlgpIT5u/0YP8Xf7zCnrVX9VTTYf2zMEGZOF+Sq9A09Nf8brcBvmRu7ZQ=="
    private val newId = "0xCECDAB68B7867D05"
    private val proofJson = "{\"v\":1,\"opk\":\"MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEW/UFLTlRVjOBMWWeWJgfytGUtNAGsSCiGsqonRmMnpeoq7k5UAs28NY3UQHSIlyZsk7zUC/xt012bPUJ9Vo8uQ==\",\"ts\":1766600000000,\"sig\":\"2GZmsFArqFrjbMuEaCt/ScHcFlILywLjfgO50FaxruP8maAhjb8QCCI/8mtBYeFlUQsJfg2dDTAtO2IISkDCVw==\"}"

    private fun packet(type: String, packetId: String, payload: String, sig: String) = WireMeshPacket(
        packetId = packetId,
        srcNodeId = newId,
        srcCallsign = "w",
        dstNodeId = "ALL",
        type = type,
        payload = payload,
        timestamp = 1766600000000L,
        senderPubKey = newKey,
        headerSig = sig
    )

    private val packets = listOf(
        packet(
            "CHAT", "web_chat", "PM3:fixture",
            "3pXy5g3Fp5S0aRJ5EPgLxgSFTCKqUSVqTdBn43vCIsziBGs5nHLL0JglruyUJxNuTV2awxIBQvCTgv+WX91pzA=="
        ),
        packet(
            "E2EE_DM", "web_e2ee_dm", "PMDR3:fixture",
            "/bwbyGqeqZhEPwwIhNvklxi8vQddnm0gAXGjPtWkjp7YCJv9J4oBuftxsgWEnwOc/MwDmFKvyV5slgYlB/hgaA=="
        ),
        packet(
            "HEARTBEAT", "web_heartbeat", "MESH_HEARTBEAT",
            "ySDZTcnp0rJ/7VWvWqM5wKcP7IwE0e0h9TWtPRCSZyFiZD+e6c8w73Q6VnttyCJYk/NWLkV4Hd86c8ctPP1SUg=="
        ),
        packet(
            "SOS", "web_sos", "EMERGENCY SOS from web",
            "/qr7aC7HqRyzNOVM58PlQgzAsTmRr5a1MS2jYU9Tb31VmDeast+QD8bndi9hPET8sWCzcGFQuc4/jujpGyszqg=="
        ),
        packet(
            "NODE_REPLACED", "web_nrep", "0x5EC9A8FA7652CA1E",
            "SMuhHEvx/9sVJn3BZfBzYZNVwJzFIlRcUBy+SDUK21DvOdyCSh1ZlbSQ3zjEaYBzs1cK2bbGQ0Hnl9UHS8BhHw=="
        )
    )

    @Test
    fun webIdsAreTheSameAsThePhones() {
        assertEquals(oldId, TacticalE2eeManager.derive64BitNodeId(oldKey))
        assertEquals(newId, TacticalE2eeManager.derive64BitNodeId(newKey))
        // The vector of web-pwa/scripts/test-peer-keys.mjs.
        assertEquals(
            "0x5CD252FB0CE89324",
            TacticalE2eeManager.derive64BitNodeId(
                "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEaxfR8uEsQkf4vOblY6RA8ncDfYEt6zOg9KE5RdiYwpZP40Li/hp/m47n60p8D54WK84zV2sxXs7LtkBoN79R9Q=="
            )
        )
    }

    @Test
    fun phoneAcceptsTheWebHeaderSignature() {
        for (p in packets) assertTrue(p.type, SignedMeshPacketGuard.verifyPacketHeader(p, newKey))
    }

    @Test
    fun aChangedSourceIdFails() {
        for (p in packets) assertFalse(p.type, SignedMeshPacketGuard.verifyPacketHeader(p.copy(srcNodeId = oldId), newKey))
    }

    @Test
    fun phoneAcceptsTheWebReplacementProof() {
        val proof = NodeReplacementProof.fromJson(proofJson)
        assertNotNull(proof)
        assertEquals(oldKey, proof!!.oldPublicKey)
        assertTrue(proof.isValid(oldId, newId))
        assertFalse(proof.isValid(newId, oldId))
    }
}
