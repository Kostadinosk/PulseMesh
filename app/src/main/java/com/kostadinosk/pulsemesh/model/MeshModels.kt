// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.model

enum class WaypointType(val label: String, val icon: String, val colorHex: Long) {
    RALLY("Rally Point", "FLAG", 0xFF00E676),
    HAZARD("Hazard / Obstacle", "WARNING", 0xFFFF5252),
    SUPPLY("Supply Cache", "INVENTORY", 0xFFFFAB00),
    SOS("Emergency SOS Pin", "SOS", 0xFFFF1744),
    MEETUP("Meetup Point", "FLAG", 0xFF00E676),
    CAMP("Camp / Base", "HOME", 0xFF00B0FF),
    WATER("Water Source", "WATER", 0xFF00E5FF),
    CACHE("Supply Cache", "INVENTORY", 0xFFFF9100)
}

data class TacticalWaypoint(
    val id: String,
    val title: String,
    val type: WaypointType,
    val latitude: Double,
    val longitude: Double,
    val creatorCallsign: String,
    val timestamp: Long,
    val payloadHex: String
)

enum class PacketType {
    TEXT,
    GPS_BEACON,
    WAYPOINT,
    VOICE_BURST,
    SOS
}

enum class LocationShareMode(val label: String) {
    OFF("OFF"),
    COARSE("COARSE"),
    EXACT("EXACT")
}

data class MeshGroup(
    val groupId: String,
    val groupName: String,
    val memberIds: List<String>,
    val createdAt: Long = System.currentTimeMillis(),
    val groupKeyBase64: String = "",
    val adminIds: List<String> = emptyList(),
    val keyEpoch: Int = 1,
    /** When a member last changed the group. A change that is not newer is ignored. 0 for groups of 2.4.9. */
    val version: Long = 0L,
    /** The full IDs (16 hex) of the members, as far as they are known. Null until first recorded. */
    val fullMemberIds: List<String>? = null,
    val log: GroupLog = GroupLog()
)

/**
 * A member who is no longer in the group: their ID (16 hex, or 4 if only that is known), the number of the state
 * that dropped them and that state's mark.
 */
data class GroupRemoval(val id: String, val version: Long, val mark: String, val isLeave: Boolean = false) {
    override fun toString() = "$id:$version:$mark" + if (isLeave) ":l" else ""

    companion object {
        fun listOf(csv: String): List<GroupRemoval> = csv.split(",").mapNotNull {
            val p = it.trim().split(":")
            val version = p.getOrNull(1)?.toLongOrNull()
            if (p.size !in 3..4 || p[0].length !in intArrayOf(4, 16) || version == null) null
            else GroupRemoval(p[0], version, p[2], p.size == 4)
        }
    }
}

/** What a phone remembers about how its group came to be as it is (docs/PROTOCOL.md section 10). */
data class GroupLog(
    /** Names this state. Empty means: the mark of the current key. */
    val mark: String = "",
    /** The marks of the states before this one, newest first. */
    val history: List<String> = emptyList(),
    val removed: List<GroupRemoval> = emptyList(),
    /** A change of this phone that no other member has shown to know yet: who it added, its mark and its number. */
    val ownAdds: List<String> = emptyList(),
    val ownMark: String = "",
    val ownVersion: Long = 0L,
    /** Members who have not had the invitation, because this phone does not know their key. */
    val awaitingKey: List<String> = emptyList(),
    /** Members whose phone said, without proof, that they left. The user decides. */
    val seemsGone: List<String> = emptyList()
) {
    fun toJson(): org.json.JSONObject = org.json.JSONObject()
        .put("mark", mark)
        .put("history", history.joinToString(","))
        .put("removed", removed.joinToString(","))
        .put("ownAdds", ownAdds.joinToString(","))
        .put("ownMark", ownMark)
        .put("ownVersion", ownVersion)
        .put("awaitingKey", awaitingKey.joinToString(","))
        .put("seemsGone", seemsGone.joinToString(","))

    companion object {
        fun fromJson(o: org.json.JSONObject?): GroupLog {
            if (o == null) return GroupLog()
            fun list(name: String) = o.optString(name).split(",").filter { it.isNotBlank() }
            return GroupLog(
                o.optString("mark"), list("history"), GroupRemoval.listOf(o.optString("removed")),
                list("ownAdds"), o.optString("ownMark"), o.optLong("ownVersion"), list("awaitingKey"), list("seemsGone")
            )
        }
    }
}

/** An invitation that waits for the user's answer (see GroupOps). [senderId] is 16 hex characters. */
data class GroupRequest(
    val group: MeshGroup,
    val senderId: String,
    val senderName: String,
    val receivedAt: Long,
    /** The group was here before: the user left or deleted it. */
    val isAskedAgain: Boolean = false,
    /** An invitation without proof of its name and members (2.4.9). */
    val isUnconfirmed: Boolean = false,
    val isContact: Boolean = false
)

data class BreadcrumbPoint(
    val lat: Double,
    val lon: Double,
    val altM: Double = 0.0,
    val timestamp: Long = System.currentTimeMillis()
)

data class SharedMeshFile(
    val id: String,
    val name: String,
    val sizeBytes: Long,
    val sha256: String,
    val sender: String,
    val timestamp: Long = System.currentTimeMillis()
)

enum class QuickStatusCode(val code: String, val labelEn: String, val labelEl: String, val spokenEn: String, val spokenEl: String) {
    ALL_OK("ALL_OK", "ALL OK", "ΌΛΑ ΚΑΛΆ", "All okay", "Όλα καλά"),
    LOW_BATTERY("LOW_BATTERY", "LOW BATTERY", "ΧΑΜΗΛΉ ΜΠΑΤΑΡΊΑ", "Low battery", "Χαμηλή μπαταρία"),
    NEED_WATER("NEED_WATER", "NEED WATER", "ΧΡΕΙΆΖΟΜΑΙ ΝΕΡΌ", "Need water", "Χρειάζομαι νερό"),
    MOVING("MOVING", "MOVING TO RALLY", "ΣΕ ΚΊΝΗΣΗ", "Moving to rally point", "Σε κίνηση προς το σημείο"),
    NEED_HELP("NEED_HELP", "NEED HELP", "ΧΡΕΙΆΖΟΜΑΙ ΒΟΉΘΕΙΑ", "Need assistance", "Χρειάζομαι βοήθεια");

    companion object {
        fun fromCode(raw: String): QuickStatusCode? = entries.firstOrNull { it.code.equals(raw.trim(), ignoreCase = true) }
    }
}

data class MeshPacket(
    val id: String,
    val sourceId: String,
    val destId: String,
    val sourceCallsign: String,
    val type: PacketType,
    val content: String,
    val hops: Int,
    val maxHops: Int = 5,
    val rssiDbm: Int? = null,
    val transport: String = "BLE 1M",
    val timestamp: Long = System.currentTimeMillis(),
    val rawHexBadge: String,
    val isIncoming: Boolean,
    val waypointData: TacticalWaypoint? = null,
    val isDelivered: Boolean = false,
    val ackedByCallsign: String = "",
    val expiresAtMs: Long = 0L,
    val reactions: Map<String, List<String>> = emptyMap(),
    val isPinned: Boolean = false,
    val deliveryStatus: String = if (isDelivered) "DELIVERED" else "SENT",
    val replyToId: String = "",
    val replyToSender: String = "",
    val replyToPreview: String = "",
    val editedAtMs: Long = 0L,
    val isUnsent: Boolean = false,
    val attachmentPath: String = "",
    val attachmentMime: String = "",
    val attachmentName: String = "",
    val attachmentSizeBytes: Long = 0L,
    val voiceDurationMs: Long = 0L
) {
    val transportUsed: String
        get() = transport

    /**
     * True for an own file of a private or group chat that no recipient has confirmed as complete. Only a `FILE_ACK`
     * does: a receipt for the message says no more than that the offer arrived.
     */
    val awaitsFileAck: Boolean
        get() = !isIncoming && !isDelivered && attachmentSizeBytes > 0L && content.startsWith("[[PM_FILE]]:") &&
            listOf("ALL", "BROADCAST", "ENC_TACNET").none { destId.equals(it, ignoreCase = true) }
}

enum class ChipsetProfile(
    val title: String,
    val chipModel: String,
    val features: String,
    val mtuBytes: Int,
    val driverInfo: String,
    val maxTxPower: String,
    val usesDualPhyBridge: Boolean
) {
    QUALCOMM_SNAPDRAGON(
        title = "Qualcomm Snapdragon",
        chipModel = "FastConnect 7800 / Snapdragon 8 Elite (OnePlus 15)",
        features = "BLE Coded S=8 (125kbps FEC) + WCNSS Root Boost +25dBm",
        mtuBytes = 240,
        driverInfo = "qca_cld3 / WCNSS_qcom_cfg.ini",
        maxTxPower = "+25 dBm (316 mW)",
        usesDualPhyBridge = false
    ),
    MEDIATEK_DIMENSITY(
        title = "MediaTek Dimensity",
        chipModel = "Dimensity 9400 / 9300+ (Redmi / POCO / Vivo)",
        features = "BLE Coded / Ext 1M + wlan_gen4m Root Boost +23dBm",
        mtuBytes = 240,
        driverInfo = "wlan_gen4m / connac3x",
        maxTxPower = "+23 dBm (200 mW)",
        usesDualPhyBridge = false
    ),
    SAMSUNG_EXYNOS_TENSOR(
        title = "Samsung Exynos / Tensor",
        chipModel = "Google Tensor G4 / Exynos 2400 (Pixel / Galaxy)",
        features = "bcmdhd driver + OneUI Freecess / Pixel Standby bypass",
        mtuBytes = 240,
        driverInfo = "bcmdhd / brcmfmac",
        maxTxPower = "+20 dBm (100 mW)",
        usesDualPhyBridge = false
    ),
    LEGACY_BUDGET_BLE42(
        title = "Legacy Budget Phone",
        chipModel = "Legacy BLE 4.2 Generic (Dual-PHY Bridge Active)",
        features = "Dual-PHY Bridge Mode (20-byte packet chunking active)",
        mtuBytes = 20,
        driverInfo = "Standard AOSP HCI Driver",
        maxTxPower = "+10 dBm (10 mW)",
        usesDualPhyBridge = true
    )
}

data class OemBypassStatus(
    val colorOsHans: Boolean = true,
    val hyperOsMillet: Boolean = true,
    val oneUiFreecess: Boolean = true,
    val aospPhantomKiller: Boolean = true
)

enum class VoiceTransportMode(
    val title: String,
    val protocol: String,
    val bitrate: String,
    val latency: String,
    val minRssiRequired: Int
) {
    FULL_DUPLEX_OPUS(
        title = "Full-Duplex Live Call",
        protocol = "Wi-Fi Aware UDP (1-Hop)",
        bitrate = "16 kbps Opus VBR",
        latency = "< 45 ms",
        minRssiRequired = -75
    ),
    MULTI_HOP_BURST(
        title = "Multi-Hop PTT Burst",
        protocol = "BLE Coded S=8 / 0xDD Beacons",
        bitrate = "1200 bps Sub-Frame (150 B/s)",
        latency = "240 ms / hop",
        minRssiRequired = -98
    ),
    GHOST_VOICE(
        title = "Ghost Voice (Micro-Packet)",
        protocol = "Offline STT-to-TTS 40B Tokens",
        bitrate = "320 bps Micro-Frame",
        latency = "Extreme Range (-108 dBm)",
        minRssiRequired = -108
    )
}

data class ChatConversation(
    val threadId: String,
    val title: String,
    val isChannel: Boolean,
    val isEncrypted: Boolean,
    val peerNodeId: String? = null,
    val peerCallsign: String? = null,
    val lastMessageText: String = "",
    val lastTimestamp: Long = System.currentTimeMillis(),
    val unreadCount: Int = 0,
    val isPinned: Boolean = false,
    val isOnline: Boolean = true,
    val isGroup: Boolean = false,
    val groupId: String? = null,
    val memberIds: List<String> = emptyList(),
    val safetyFingerprint: String = "",
    val isKeyChangedWarning: Boolean = false
)

enum class MapRenderMode(val title: String) {
    VECTOR_LEAFLET("Vector Dark Map"),
    TACTICAL_RADAR("HUD Radar Grid"),
    SATELLITE_DARK("Satellite Dark")
}

data class MeshNode(
    val id: String,
    val callsign: String,
    val model: String = "Mesh Peer",
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    val altitudeM: Double = 0.0,
    val speedKmh: Double = 0.0,
    val batteryPercent: Int = 85,
    val rssiDbm: Int = -55,
    val snrDb: Double = 12.0,
    val hopCount: Int = 1,
    val lastHeardAgoSec: Int = 0,
    val isSelf: Boolean = false,
    val isRepeater: Boolean = false,
    val isGateway: Boolean = false,
    val chipsetProfile: ChipsetProfile = ChipsetProfile.QUALCOMM_SNAPDRAGON,
    val isTransmittingVoice: Boolean = false,
    val distanceMeters: Double? = null,
    val ipAddress: String = "",
    val isHotspotHost: Boolean = false,
    val hotspotSsid: String = "",
    val hotspotPass: String = "",
    val lastBlePhy: String = "BLE 1M",
    val lastSeenMs: Long = System.currentTimeMillis(),
    val transports: Set<String> = emptySet(),
    val publicKeyBase64: String = "",
    val safetyFingerprint: String = "",
    val isKeyChangedWarning: Boolean = false,
    val quickStatus: String = "",
    val quickStatusAtMs: Long = 0L,
    val relayedViaNodeId: String = ""
)
