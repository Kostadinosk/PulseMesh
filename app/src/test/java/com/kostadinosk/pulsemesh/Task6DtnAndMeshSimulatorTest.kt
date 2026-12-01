// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.service.BoundedPacketDedupCache
import com.kostadinosk.pulsemesh.service.DtnWindowedSummary
import com.kostadinosk.pulsemesh.service.LinkCostRouter
import com.kostadinosk.pulsemesh.service.LinkCostRouter.TransportTier
import com.kostadinosk.pulsemesh.service.MeshFloodController
import com.kostadinosk.pulsemesh.service.SignedMeshPacketGuard
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Multi-Node Mesh Simulator (6 virtual nodes, lossy links, multi-hop, mixed capabilities) +
 * Task 6 Large-Scale DTN Convergence Test (3,000 vs 4,000 bundles -> 100% convergence).
 */
@RunWith(RobolectricTestRunner::class)
class Task6DtnAndMeshSimulatorTest {

    @Test
    fun `verify DTN windowed summaries converge 100 percent with 3000 and 4000 bundles`() {
        val baseTs = 1_764_500_000_000L
        val nodeA = LinkedHashMap<String, DtnWindowedSummary.BundleSummaryItem>()
        val nodeB = LinkedHashMap<String, DtnWindowedSummary.BundleSummaryItem>()

        // 1,500 shared bundles + 1,500 unique to A (total 3,000) + 2,500 unique to B (total 4,000) = 5,500 union
        for (i in 0 until 1500) {
            val item = DtnWindowedSummary.BundleSummaryItem("shared_$i", baseTs + i * 30_000L)
            nodeA[item.packetId] = item
            nodeB[item.packetId] = item
        }
        for (i in 0 until 1500) {
            val item = DtnWindowedSummary.BundleSummaryItem("onlyA_$i", baseTs + (i % 60) * 60_000L)
            nodeA[item.packetId] = item
        }
        for (i in 0 until 2500) {
            val item = DtnWindowedSummary.BundleSummaryItem("onlyB_$i", baseTs + (i % 80) * 60_000L)
            nodeB[item.packetId] = item
        }

        assertEquals(3000, nodeA.size)
        assertEquals(4000, nodeB.size)

        // Exchange compact windowed bucket digests over wire JSON
        val wireA = DtnWindowedSummary.toWireJson(DtnWindowedSummary.computeBucketDigests(nodeA.values))
        val wireB = DtnWindowedSummary.toWireJson(DtnWindowedSummary.computeBucketDigests(nodeB.values))
        val parsedA = DtnWindowedSummary.fromWireJson(wireA)!!
        val parsedB = DtnWindowedSummary.fromWireJson(wireB)!!

        // A -> B sync
        val diffForB = DtnWindowedSummary.findMismatchedBuckets(parsedA, parsedB)
        val bIdsInDiff = nodeB.values
            .filter { DtnWindowedSummary.bucketForTimestamp(it.createdAtMs) in diffForB }
            .map { it.packetId }.toSet()
        val missingOnB = DtnWindowedSummary.computeMissingIds(nodeA.values, diffForB, bIdsInDiff)
        for (id in missingOnB) nodeB[id] = nodeA[id]!!

        // B -> A sync
        val diffForA = DtnWindowedSummary.findMismatchedBuckets(parsedB, parsedA)
        val aIdsInDiff = nodeA.values
            .filter { DtnWindowedSummary.bucketForTimestamp(it.createdAtMs) in diffForA }
            .map { it.packetId }.toSet()
        val missingOnA = DtnWindowedSummary.computeMissingIds(nodeB.values, diffForA, aIdsInDiff)
        for (id in missingOnA) nodeA[id] = nodeB[id]!!

        // Verify 100% convergence (5,500 bundles on both nodes, identical bucket digests!)
        assertEquals(5500, nodeA.size)
        assertEquals(5500, nodeB.size)
        assertEquals(nodeA.keys, nodeB.keys)

        val finalDigestsA = DtnWindowedSummary.computeBucketDigests(nodeA.values)
        val finalDigestsB = DtnWindowedSummary.computeBucketDigests(nodeB.values)
        assertTrue(DtnWindowedSummary.findMismatchedBuckets(finalDigestsA, finalDigestsB).isEmpty())
        assertTrue(DtnWindowedSummary.findMismatchedBuckets(finalDigestsB, finalDigestsA).isEmpty())
    }

    private class SimNode(
        val id: String,
        val capabilities: Set<TransportTier>,
        val keyPair: com.kostadinosk.pulsemesh.crypto.E2eeKeyPair = TacticalE2eeManager.generateKeyPair()
    ) {
        val dedup = BoundedPacketDedupCache(maxEntries = 1024, ttlMs = 60_000L)
        val flood = MeshFloodController(maxPacketsPerWindow = 8, windowMs = 10_000L, rng = java.util.Random(7L))
        val router = LinkCostRouter()
        val receivedIds = LinkedHashSet<String>()
        val acceptedSosIds = LinkedHashSet<String>()
        val trustedKeys = HashMap<String, String>()
    }

    @Test
    fun `verify 6-node mesh simulator covers dedup, TTL, rate limits, forged SOS rejection, link loss recovery, and Aware degradation`() {
        // 6-node mixed-capability chain/mesh: N0(Aware) -- N1(Direct) -- N2(BLE_L2CAP) -- N3(BLE_GATT) -- N4(LoRa) -- N5(Aware)
        val nodes = listOf(
            SimNode("0xN000", setOf(TransportTier.WIFI_AWARE, TransportTier.WIFI_DIRECT_OR_HOTSPOT, TransportTier.BLE_L2CAP)),
            SimNode("0xN001", setOf(TransportTier.WIFI_DIRECT_OR_HOTSPOT, TransportTier.BLE_L2CAP, TransportTier.BLE_GATT)),
            SimNode("0xN002", setOf(TransportTier.BLE_L2CAP, TransportTier.BLE_GATT)),
            SimNode("0xN003", setOf(TransportTier.BLE_GATT, TransportTier.LORA)),
            SimNode("0xN004", setOf(TransportTier.LORA, TransportTier.BLE_L2CAP)),
            SimNode("0xN005", setOf(TransportTier.WIFI_AWARE, TransportTier.BLE_L2CAP))
        )
        // Distribute trusted public keys
        for (a in nodes) {
            for (b in nodes) a.trustedKeys[b.id] = b.keyPair.publicKeyBase64
        }
        val edges = mapOf(
            0 to listOf(1),
            1 to listOf(0, 2),
            2 to listOf(1, 3),
            3 to listOf(2, 4),
            4 to listOf(3, 5),
            5 to listOf(4)
        )

        // 1. Mixed capability negotiation: N0 (Aware) + N1 (non-Aware) pick WIFI_DIRECT_OR_HOTSPOT
        assertEquals(
            TransportTier.WIFI_DIRECT_OR_HOTSPOT,
            LinkCostRouter.selectBestCommonTier(nodes[0].capabilities, nodes[1].capabilities)
        )
        // Feature degradation on N2 (no Wi-Fi): large file queued until Wi-Fi appears
        val bigFile = WireMeshPacket("file_1", "0xN002", "N2", "0xN001", "FILE_CHUNK", "x")
        assertTrue(nodes[2].router.planRoute(bigFile, nodes[2].capabilities, payloadBytes = 128_000).queuedForWifi)

        // 2. Multi-hop verified SOS propagation with TTL=6 reaches all 6 nodes, deduplicated, surviving hop/TTL mutation
        val sosRaw = WireMeshPacket("sos_sim_1", "0xN000", "N0", "ALL", "SOS", "Medical SOS", ttl = 6, hops = 0, timestamp = 100_000L)
        val sosSigned = SignedMeshPacketGuard.signPacketHeader(sosRaw, nodes[0].keyPair.privateKeyBase64)

        val queue = ArrayDeque<Pair<Int, WireMeshPacket>>()
        queue.add(0 to sosSigned)
        while (queue.isNotEmpty()) {
            val (idx, pkt) = queue.removeFirst()
            val node = nodes[idx]
            if (!node.dedup.markIfNew(pkt.packetId, 100_000L)) continue
            if (!node.flood.allowFromSource(pkt.srcNodeId, 100_000L)) continue
            val pub = node.trustedKeys[pkt.srcNodeId].orEmpty()
            if (!SignedMeshPacketGuard.verifyPacketHeader(pkt, pub)) continue
            node.receivedIds.add(pkt.packetId)
            node.acceptedSosIds.add(pkt.packetId)
            if (pkt.ttl > 1) {
                val nextPkt = pkt.copy(ttl = pkt.ttl - 1, hops = pkt.hops + 1)
                for (nbr in edges[idx].orEmpty()) {
                    queue.add(nbr to nextPkt)
                }
            }
        }
        assertTrue("Verified SOS must reach all 6 nodes across mixed radios", nodes.all { "sos_sim_1" in it.acceptedSosIds })

        // 3. Forged SOS (tampered payload) must be rejected by every receiving node
        val forgedSos = sosSigned.copy(packetId = "sos_forged_1", payload = "FAKE EVACUATE")
        val pub0 = nodes[1].trustedKeys["0xN000"].orEmpty()
        assertFalse(SignedMeshPacketGuard.verifyPacketHeader(forgedSos, pub0))

        // 4. TTL=2 stops before reaching distant node 5
        val shortTtl = SignedMeshPacketGuard.signPacketHeader(
            WireMeshPacket("sos_short_ttl", "0xN000", "N0", "ALL", "SOS", "Local only", ttl = 2, hops = 0, timestamp = 101_000L),
            nodes[0].keyPair.privateKeyBase64
        )
        queue.add(0 to shortTtl)
        while (queue.isNotEmpty()) {
            val (idx, pkt) = queue.removeFirst()
            val node = nodes[idx]
            if (!node.dedup.markIfNew(pkt.packetId, 101_000L)) continue
            node.receivedIds.add(pkt.packetId)
            if (pkt.ttl > 1) {
                val nextPkt = pkt.copy(ttl = pkt.ttl - 1, hops = pkt.hops + 1)
                for (nbr in edges[idx].orEmpty()) queue.add(nbr to nextPkt)
            }
        }
        assertTrue("Node 1 should receive TTL=2 packet", "sos_short_ttl" in nodes[1].receivedIds)
        assertFalse("Node 5 must NOT receive TTL=2 packet", "sos_short_ttl" in nodes[5].receivedIds)

        // 5. Link loss & recovery mid-transfer: N0 loses WIFI_DIRECT_OR_HOTSPOT, fails over to BLE_L2CAP, then recovers
        val dm = WireMeshPacket("dm_recover", "0xN000", "N0", "0xN001", "E2EE_DM", "msg")
        nodes[0].router.recordDeliveryTimeout("0xN001", TransportTier.WIFI_DIRECT_OR_HOTSPOT)
        nodes[0].router.recordDeliveryTimeout("0xN001", TransportTier.WIFI_DIRECT_OR_HOTSPOT)
        val afterLoss = nodes[0].router.planRoute(dm, setOf(TransportTier.WIFI_DIRECT_OR_HOTSPOT, TransportTier.BLE_L2CAP))
        assertEquals(TransportTier.BLE_L2CAP, afterLoss.orderedTiers.first())
        nodes[0].router.recordAckSuccess("0xN001", TransportTier.WIFI_DIRECT_OR_HOTSPOT)
        val afterRecovery = nodes[0].router.planRoute(dm, setOf(TransportTier.WIFI_DIRECT_OR_HOTSPOT, TransportTier.BLE_L2CAP))
        assertEquals(TransportTier.WIFI_DIRECT_OR_HOTSPOT, afterRecovery.orderedTiers.first())

        // 6. Per-source rate limit blocks spam flood on node 1
        var allowedCount = 0
        for (i in 0 until 20) {
            if (nodes[1].flood.allowFromSource("0xSPAM", 200_000L + i * 10L)) allowedCount++
        }
        assertEquals("Rate limiter must cap burst at 8 packets per window", 8, allowedCount)
    }
}
