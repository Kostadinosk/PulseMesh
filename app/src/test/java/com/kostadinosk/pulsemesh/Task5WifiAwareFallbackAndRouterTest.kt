// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh

import com.kostadinosk.pulsemesh.service.LinkCostRouter
import com.kostadinosk.pulsemesh.service.LinkCostRouter.TransportTier
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class Task5WifiAwareFallbackAndRouterTest {

    @Test
    fun `verify 8-tier capability router never defaults silently to BLE_GATT and degrades cleanly without Wi-Fi Aware`() {
        val router = LinkCostRouter()
        assertEquals(8, TransportTier.entries.size)

        val dm = WireMeshPacket("m1", "0x1111", "A", "0x2222", "E2EE_DM", "hello")
        // Empty capability set must NOT default to BLE_GATT
        val emptyPlan = router.planRoute(dm, emptySet())
        assertTrue(emptyPlan.orderedTiers.isEmpty())

        // Mixed mesh: Aware phone + non-Aware phone negotiate WIFI_DIRECT_OR_HOTSPOT or BLE_L2CAP
        val awarePhone = setOf(TransportTier.WIFI_AWARE, TransportTier.WIFI_DIRECT_OR_HOTSPOT, TransportTier.BLE_L2CAP)
        val nonAwarePhone = setOf(TransportTier.WIFI_DIRECT_OR_HOTSPOT, TransportTier.BLE_L2CAP, TransportTier.LORA)
        assertEquals(TransportTier.WIFI_DIRECT_OR_HOTSPOT, LinkCostRouter.selectBestCommonTier(awarePhone, nonAwarePhone))

        // Capability bitmask round-trip
        val mask = LinkCostRouter.encodeCapabilitiesMask(nonAwarePhone)
        assertEquals(nonAwarePhone, LinkCostRouter.decodeCapabilitiesMask(mask))

        // Feature degradation: bulk file queued when only BLE/LoRa available, sent when Wi-Fi Direct appears
        val mapPack = WireMeshPacket("mp1", "0x1111", "A", "0x2222", "MAP_PACK", "data")
        val bleOnly = setOf(TransportTier.BLE_L2CAP, TransportTier.BLE_GATT, TransportTier.LORA)
        val queuedPlan = router.planRoute(mapPack, bleOnly, payloadBytes = 250_000)
        assertTrue(queuedPlan.queuedForWifi)
        assertTrue(queuedPlan.orderedTiers.isEmpty())

        val wifiPlan = router.planRoute(mapPack, bleOnly + TransportTier.WIFI_DIRECT_OR_HOTSPOT, payloadBytes = 250_000)
        assertFalse(wifiPlan.queuedForWifi)
        assertEquals(TransportTier.WIFI_DIRECT_OR_HOTSPOT, wifiPlan.orderedTiers.first())

        // Voice uses LOW_BITRATE_BLE on BLE_L2CAP and is unavailable on LoRa/GATT
        val voicePkt = WireMeshPacket("v1", "0x1111", "A", "0x2222", "VOICE_PTT", "frame")
        val bleVoicePlan = router.planRoute(voicePkt, setOf(TransportTier.BLE_L2CAP, TransportTier.LORA))
        assertEquals(LinkCostRouter.VoiceCodecMode.LOW_BITRATE_BLE, bleVoicePlan.voiceCodecMode)
        val loraVoicePlan = router.planRoute(voicePkt, setOf(TransportTier.LORA, TransportTier.BLE_GATT))
        assertEquals(LinkCostRouter.VoiceCodecMode.UNAVAILABLE, loraVoicePlan.voiceCodecMode)

        // Explicit UI status string explains fallback reason
        val bleStatus = LinkCostRouter.describeActiveTransportStatus(
            availableTiers = setOf(TransportTier.BLE_L2CAP),
            supportsWifiAware = false,
            isWifiAwareAvailable = false,
            isWifiEnabled = true
        )
        assertTrue(bleStatus.contains("BLE L2CAP") && bleStatus.contains("Wi-Fi Aware unavailable"))
    }
}
