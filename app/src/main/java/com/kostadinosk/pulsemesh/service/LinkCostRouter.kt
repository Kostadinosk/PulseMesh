// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.service

import android.os.Build
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Capability-Based 8-Tier Link-Cost Router with Graceful Wi-Fi Aware Fallback (v2.1.8 Task 5).
 *
 * Fallback order:
 *   WIFI_AWARE(10) -> USB_ETH(12) -> WIFI_DIRECT_OR_HOTSPOT(15) -> BLE_L2CAP(25) ->
 *   BLE_GATT(55) -> LORA(70) -> RELAY(80) -> ACOUSTIC(95)
 *
 * - Wi-Fi Aware is preferred when available, never mandatory.
 * - Never defaults silently to BLE_GATT when no transport is available.
 * - Degrades by feature: queues large files / map packs / APK beams until Wi-Fi is available,
 *   uses low-bitrate voice on BLE_L2CAP (blocking voice on GATT/LoRa/Acoustic), and keeps text,
 *   location, and verified SOS working across every active tier.
 * - Keeps all-radio fan-out strictly for verified SOS and call setup.
 */
class LinkCostRouter {

    enum class TransportTier(
        val baseCost: Int,
        val label: String,
        val maxPayloadBytes: Int,
        val capabilityBit: Int
    ) {
        WIFI_AWARE(10, "Wi-Fi Aware (NAN)", 5_242_880, 1 shl 0),
        USB_ETH(12, "USB / Ethernet LAN", 5_242_880, 1 shl 2),
        WIFI_DIRECT_OR_HOTSPOT(15, "Wi-Fi Direct / Hotspot", 5_242_880, 1 shl 1),
        BLE_L2CAP(25, "BLE L2CAP CoC", 65_536, 1 shl 3),
        BLE_GATT(55, "BLE GATT Legacy", 2_048, 1 shl 4),
        LORA(70, "LoRa Narrowband", 200, 1 shl 5),
        RELAY(80, "Open E2EE Relay", 65_536, 1 shl 6),
        ACOUSTIC(95, "Acoustic 50-baud FSK", 72, 1 shl 7)
    }

    enum class VoiceCodecMode {
        FULL_BANDWIDTH,
        LOW_BITRATE_BLE,
        UNAVAILABLE
    }

    data class RoutePlan(
        val orderedTiers: List<TransportTier>,
        val fanOutAll: Boolean,
        val useCompactBinary: Boolean,
        val reason: String,
        val queuedForWifi: Boolean = false,
        val voiceCodecMode: VoiceCodecMode = VoiceCodecMode.FULL_BANDWIDTH
    )

    data class PeerLinkHealth(
        val normalizedPeerId: String,
        val supportsPmb2: Boolean = false,
        val seenTiers: Map<TransportTier, Long> = emptyMap(),
        val failurePenalties: Map<TransportTier, Int> = emptyMap(),
        val advertisedCapabilitiesMask: Int = 0,
        val rssiDbm: Int = -65
    )

    data class RouterStats(
        val totalRoutedPackets: Int = 0,
        val failoverEscalations: Int = 0,
        val binaryBytesSaved: Long = 0L,
        val pmb2PeerCount: Int = 0
    )

    companion object {
        private const val TIER_FRESHNESS_MS = 90_000L

        val HIGH_BANDWIDTH_TIERS: Set<TransportTier> = setOf(
            TransportTier.WIFI_AWARE,
            TransportTier.WIFI_DIRECT_OR_HOTSPOT,
            TransportTier.USB_ETH
        )

        private val BULK_TRANSFER_TYPES = setOf(
            "FILE_CHUNK", "FILE_META", "MAP_TILE", "MAP_PACK", "APK_BEAM"
        )

        private val VOICE_TYPES = setOf(
            "VOICE", "VOICE_PTT", "CALL_AUDIO", "VOICE_STREAM"
        )

        private val VERIFIED_FANOUT_TYPES = setOf(
            "SOS", "SOS_CLEAR",
            "CALL_RING", "CALL_RINGING", "CALL_INVITE", "GROUP_CALL_INVITE",
            "CALL_ACCEPT", "CALL_ACCEPT_ACK", "CALL_DECLINE", "CALL_END",
            "WEBRTC_SIGNAL", "WEBRTC_OFFER", "WEBRTC_ANSWER", "WEBRTC_ICE"
        )

        fun encodeCapabilitiesMask(tiers: Set<TransportTier>): Int {
            var mask = 0
            for (t in tiers) mask = mask or t.capabilityBit
            return mask
        }

        fun decodeCapabilitiesMask(mask: Int): Set<TransportTier> {
            val out = LinkedHashSet<TransportTier>()
            for (t in TransportTier.entries) {
                if ((mask and t.capabilityBit) != 0) out.add(t)
            }
            return out
        }

        /**
         * Negotiates the highest-priority common transport between two peers (e.g., Aware phone + non-Aware phone).
         */
        fun selectBestCommonTier(
            localCaps: Set<TransportTier>,
            peerCaps: Set<TransportTier>
        ): TransportTier? {
            val common = localCaps.intersect(peerCaps)
            return common.minByOrNull { it.baseCost }
        }

        /**
         * Produces an explicit, non-silent UI status string describing the active link and fallback reason.
         */
        fun describeActiveTransportStatus(
            availableTiers: Set<TransportTier>,
            supportsWifiAware: Boolean,
            isWifiAwareAvailable: Boolean,
            isWifiEnabled: Boolean,
            sdkInt: Int = Build.VERSION.SDK_INT
        ): String {
            return when {
                TransportTier.WIFI_AWARE in availableTiers ->
                    "Wi-Fi Aware active"
                TransportTier.WIFI_DIRECT_OR_HOTSPOT in availableTiers -> {
                    val reason = when {
                        !supportsWifiAware -> "Wi-Fi Aware unsupported on this device"
                        !isWifiAwareAvailable -> "Wi-Fi Aware currently unavailable"
                        else -> "Hotspot / Wi-Fi Direct preferred"
                    }
                    "Wi-Fi Direct / Hotspot mode: $reason"
                }
                TransportTier.USB_ETH in availableTiers ->
                    "USB / Ethernet LAN mode active"
                TransportTier.BLE_L2CAP in availableTiers -> {
                    val reason = when {
                        !isWifiEnabled -> "Wi-Fi off"
                        !supportsWifiAware -> "Wi-Fi Aware unavailable"
                        else -> "No active Wi-Fi peer link"
                    }
                    "BLE L2CAP mode: $reason"
                }
                TransportTier.BLE_GATT in availableTiers -> {
                    val reason = if (sdkInt <= Build.VERSION_CODES.P) {
                        "Android ${sdkInt} (API $sdkInt) legacy BLE"
                    } else {
                        "Wi-Fi and BLE L2CAP unavailable"
                    }
                    "BLE GATT fallback: $reason"
                }
                TransportTier.LORA in availableTiers ->
                    "LoRa narrowband mode: short text, GPS & SOS only"
                TransportTier.RELAY in availableTiers ->
                    "Open Relay mode: no local radio link"
                TransportTier.ACOUSTIC in availableTiers ->
                    "Acoustic 50-baud mode (experimental): pairing & SOS only"
                else ->
                    "Offline DTN queue: no active transport"
            }
        }
    }

    private val peerHealthMap = ConcurrentHashMap<String, PeerLinkHealth>()
    private val totalRouted = AtomicInteger(0)
    private val failoverCount = AtomicInteger(0)
    private val bytesSaved = AtomicLong(0L)

    private fun norm(id: String): String {
        val clean = id.trim().uppercase().removePrefix("0X").removePrefix("NODE-").removePrefix("PEER-")
        return if (clean.length > 4) clean.takeLast(16) else clean
    }

    fun recordPeerCapabilities(peerNodeId: String, capabilitiesMask: Int) {
        val key = norm(peerNodeId)
        if (key.isBlank()) return
        peerHealthMap.compute(key) { _, prev ->
            (prev ?: PeerLinkHealth(normalizedPeerId = key)).copy(advertisedCapabilitiesMask = capabilitiesMask)
        }
    }

    fun recordPeerObserved(
        peerNodeId: String,
        tier: TransportTier,
        supportsPmb2: Boolean = false,
        rssiDbm: Int? = null
    ) {
        val key = norm(peerNodeId)
        if (key.isBlank()) return
        val now = System.currentTimeMillis()
        peerHealthMap.compute(key) { _, prev ->
            val base = prev ?: PeerLinkHealth(normalizedPeerId = key)
            val nextSeen = base.seenTiers.toMutableMap().apply { put(tier, now) }
            val nextPenalties = base.failurePenalties.toMutableMap().apply {
                val cur = get(tier) ?: 0
                if (cur > 0) put(tier, (cur - 10).coerceAtLeast(0))
            }
            base.copy(
                supportsPmb2 = base.supportsPmb2 || supportsPmb2,
                seenTiers = nextSeen,
                failurePenalties = nextPenalties,
                rssiDbm = rssiDbm ?: base.rssiDbm
            )
        }
    }

    fun recordAckSuccess(peerNodeId: String, tier: TransportTier) {
        val key = norm(peerNodeId)
        if (key.isBlank()) return
        val now = System.currentTimeMillis()
        peerHealthMap.compute(key) { _, prev ->
            val base = prev ?: PeerLinkHealth(normalizedPeerId = key)
            val nextSeen = base.seenTiers.toMutableMap().apply { put(tier, now) }
            val nextPenalties = base.failurePenalties.toMutableMap().apply { put(tier, 0) }
            base.copy(seenTiers = nextSeen, failurePenalties = nextPenalties)
        }
    }

    fun recordDeliveryTimeout(peerNodeId: String, tier: TransportTier) {
        failoverCount.incrementAndGet()
        val key = norm(peerNodeId)
        if (key.isBlank()) return
        peerHealthMap.compute(key) { _, prev ->
            val base = prev ?: PeerLinkHealth(normalizedPeerId = key)
            val nextPenalties = base.failurePenalties.toMutableMap().apply {
                put(tier, ((get(tier) ?: 0) + 35).coerceAtMost(140))
            }
            base.copy(failurePenalties = nextPenalties)
        }
    }

    fun recordBinarySavings(jsonBytes: Int, binaryBytes: Int) {
        val saved = (jsonBytes - binaryBytes).coerceAtLeast(0)
        if (saved > 0) bytesSaved.addAndGet(saved.toLong())
    }

    fun peerSupportsPmb2(peerNodeId: String): Boolean {
        val key = norm(peerNodeId)
        return peerHealthMap[key]?.supportsPmb2 == true
    }

    /**
     * Capability-set route planner (v2.1.8 Task 5).
     * Never silently falls back to BLE_GATT when `availableTiers` is empty.
     */
    fun planRoute(
        packet: WireMeshPacket,
        availableTiers: Set<TransportTier>,
        payloadBytes: Int = packet.payload.toByteArray(Charsets.UTF_8).size
    ): RoutePlan {
        totalRouted.incrementAndGet()
        val typeUpper = packet.type.uppercase()
        val dstUpper = packet.dstNodeId.trim().uppercase()
        val isBroadcast = dstUpper.isBlank() || dstUpper == "ALL" || dstUpper == "BROADCAST" || dstUpper == "ENC_TACNET"

        if (availableTiers.isEmpty()) {
            return RoutePlan(
                orderedTiers = emptyList(),
                fanOutAll = false,
                useCompactBinary = false,
                reason = "No active transport; queued for DTN",
                queuedForWifi = typeUpper in BULK_TRANSFER_TYPES || payloadBytes > 65_536,
                voiceCodecMode = VoiceCodecMode.UNAVAILABLE
            )
        }

        // Feature degradation 1: large files, map packs, and APK beaming wait for a Wi-Fi/USB link
        val isBulk = typeUpper in BULK_TRANSFER_TYPES || payloadBytes > 65_536
        if (isBulk) {
            val wifiTiers = availableTiers.filter { it in HIGH_BANDWIDTH_TIERS }.sortedBy { it.baseCost }
            if (wifiTiers.isEmpty()) {
                return RoutePlan(
                    orderedTiers = emptyList(),
                    fanOutAll = false,
                    useCompactBinary = false,
                    reason = "Queued until Wi-Fi link available (${payloadBytes}B $typeUpper)",
                    queuedForWifi = true,
                    voiceCodecMode = VoiceCodecMode.UNAVAILABLE
                )
            }
            return RoutePlan(
                orderedTiers = wifiTiers,
                fanOutAll = false,
                useCompactBinary = true,
                reason = "High-bandwidth bulk transfer via ${wifiTiers.first().label}",
                queuedForWifi = false
            )
        }

        // Feature degradation 2: voice uses full codec on Wi-Fi/Relay, low-bitrate on BLE_L2CAP, blocked on GATT/LoRa/Acoustic
        if (typeUpper in VOICE_TYPES) {
            val voiceTiers = availableTiers.filter {
                it in HIGH_BANDWIDTH_TIERS || it == TransportTier.BLE_L2CAP || it == TransportTier.RELAY
            }.sortedBy { it.baseCost }
            if (voiceTiers.isEmpty()) {
                return RoutePlan(
                    orderedTiers = emptyList(),
                    fanOutAll = false,
                    useCompactBinary = false,
                    reason = "Voice unavailable on narrowband/GATT link",
                    voiceCodecMode = VoiceCodecMode.UNAVAILABLE
                )
            }
            val codecMode = if (voiceTiers.first() == TransportTier.BLE_L2CAP) {
                VoiceCodecMode.LOW_BITRATE_BLE
            } else {
                VoiceCodecMode.FULL_BANDWIDTH
            }
            return RoutePlan(
                orderedTiers = voiceTiers,
                fanOutAll = false,
                useCompactBinary = true,
                reason = "Voice via ${voiceTiers.first().label} ($codecMode)",
                voiceCodecMode = codecMode
            )
        }

        // Filter tiers by payload size limit (e.g., LoRa <= 200B, Acoustic <= 72B, GATT <= 2048B)
        val eligible = availableTiers.filter { payloadBytes <= it.maxPayloadBytes }.sortedBy { it.baseCost }
        if (eligible.isEmpty()) {
            return RoutePlan(
                orderedTiers = emptyList(),
                fanOutAll = false,
                useCompactBinary = false,
                reason = "Payload (${payloadBytes}B) exceeds active link limits; queued for Wi-Fi",
                queuedForWifi = true,
                voiceCodecMode = VoiceCodecMode.UNAVAILABLE
            )
        }

        // 1. All-radio fan-out ONLY for verified SOS and call setup
        if (typeUpper in VERIFIED_FANOUT_TYPES) {
            return RoutePlan(
                orderedTiers = eligible,
                fanOutAll = true,
                useCompactBinary = !isBroadcast && peerSupportsPmb2(packet.dstNodeId),
                reason = "Verified $typeUpper all-radio fan-out"
            )
        }

        // 2. General broadcasts route over eligible tiers without forcing blind fan-out on narrowband
        if (isBroadcast) {
            return RoutePlan(
                orderedTiers = eligible,
                fanOutAll = false,
                useCompactBinary = peerHealthMap.values.any { it.supportsPmb2 },
                reason = "Broadcast via ${eligible.first().label}"
            )
        }

        // 3. Directed peer DM: intersect with advertised peer capabilities when known, then score dynamically
        val peer = peerHealthMap[norm(packet.dstNodeId)]
        val peerCaps = if (peer != null && peer.advertisedCapabilitiesMask != 0) {
            decodeCapabilitiesMask(peer.advertisedCapabilitiesMask)
        } else {
            emptySet()
        }
        val candidates = if (peerCaps.isNotEmpty()) {
            eligible.filter { it in peerCaps }.ifEmpty { eligible }
        } else {
            eligible
        }

        val now = System.currentTimeMillis()
        val scored = candidates.map { tier ->
            var score = tier.baseCost
            val lastSeen = peer?.seenTiers?.get(tier)
            if (lastSeen != null && (now - lastSeen) <= TIER_FRESHNESS_MS) {
                score -= 12
            } else if (peer != null && peer.seenTiers.isNotEmpty()) {
                score += 22
            }
            score += peer?.failurePenalties?.get(tier) ?: 0
            if (tier == TransportTier.BLE_GATT && (peer?.rssiDbm ?: -65) < -85) {
                score += 12
            }
            tier to score
        }.sortedBy { it.second }.map { it.first }

        return RoutePlan(
            orderedTiers = scored,
            fanOutAll = false,
            useCompactBinary = peer?.supportsPmb2 == true,
            reason = "Best link: ${scored.first().label} (failover: ${scored.joinToString(" -> ") { it.name }})"
        )
    }

    fun getStats(): RouterStats {
        return RouterStats(
            totalRoutedPackets = totalRouted.get(),
            failoverEscalations = failoverCount.get(),
            binaryBytesSaved = bytesSaved.get(),
            pmb2PeerCount = peerHealthMap.values.count { it.supportsPmb2 }
        )
    }
}
