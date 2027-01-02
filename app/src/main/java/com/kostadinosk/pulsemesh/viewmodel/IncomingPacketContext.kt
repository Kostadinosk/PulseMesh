// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel

import com.kostadinosk.pulsemesh.service.RelayLocationPolicy
import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.kostadinosk.pulsemesh.crypto.AppLockManager
import com.kostadinosk.pulsemesh.crypto.AppLockTimeout
import com.kostadinosk.pulsemesh.crypto.DoubleRatchetEngine
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.model.*
import com.kostadinosk.pulsemesh.service.CompactMeshProtocol
import com.kostadinosk.pulsemesh.service.ConnectionDoctor
import com.kostadinosk.pulsemesh.service.DtnCourierEngine
import com.kostadinosk.pulsemesh.service.PeerKeyPolicy
import com.kostadinosk.pulsemesh.service.SignedMeshPacketGuard
import com.kostadinosk.pulsemesh.service.packetCopyKey
import com.kostadinosk.pulsemesh.util.PersistentChatManager
import com.kostadinosk.pulsemesh.viewmodel.controllers.*
import com.kostadinosk.pulsemesh.service.TacticalAudioService
import com.kostadinosk.pulsemesh.service.BleTxDiagnosticState
import com.kostadinosk.pulsemesh.service.LiveBleRadioService
import com.kostadinosk.pulsemesh.service.RawBleDeviceRecord
import com.kostadinosk.pulsemesh.util.DetectedHardwareInfo
import com.kostadinosk.pulsemesh.util.DevicePreferences
import com.kostadinosk.pulsemesh.util.HardwareDetector
import com.kostadinosk.pulsemesh.util.HardwareMismatchReport
import com.kostadinosk.pulsemesh.util.RootDetector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random

/** Per-packet values computed once by [MeshViewModel.buildIncomingContext] and shared by the type handlers. */
internal class IncomingPacketContext(
    val packet: com.kostadinosk.pulsemesh.service.WireMeshPacket,
    val state: MeshUiState,
    val normSrc: String,
    val normSelf: String,
    /** The sender as the app shows it: names the chat and the row in the people list. */
    val canonicalSrcId: String,
    /** The sender as keys, sessions and SOS owners know it (see [com.kostadinosk.pulsemesh.util.PeerIdBook]). */
    val identityId: String,
    /** What [com.kostadinosk.pulsemesh.service.PeerKeyPolicy] said about the attached key. Null if there is none. */
    val keyDecision: PeerKeyPolicy.Decision?,
    /** The key known for the sender before this packet. One that the packet brought is not in it. */
    /** The text of a message that was already decrypted, see [claimSavedContact]. */
    val openedDm: DmDecryptResult?,
    /** Set for SOS and SOS_CLEAR. */
    val sosSigner: SosSigner?,
    val resolvedTransport: String,
    val resolvedRssiDbm: Int?,
    val receivedHops: Int,
    val peerNode: MeshNode?,
    val updatedNodes: List<MeshNode>,
    val peerCount: Int,
    val effectiveCallsign: String,
    val fallbackCallNode: MeshNode,
)

/** A peer's presence beacon as a gateway phone passes it on, under a new packet ID. */
internal fun bridgedPresenceCopy(
    packet: com.kostadinosk.pulsemesh.service.WireMeshPacket,
    isFromInternet: Boolean,
    normSrc: String,
    nowMs: Long
): com.kostadinosk.pulsemesh.service.WireMeshPacket = packet.copy(
    packetId = "gw_${if (isFromInternet) "dl" else "ul"}_${normSrc}_${nowMs and 0xFFFFF}",
    ttl = (packet.ttl - 1).coerceAtLeast(1),
    hops = packet.hops + 1,
    // The signature covers the packet ID, so it cannot verify under the new one. Only presence beacons
    // are bridged, and those are accepted unsigned.
    headerSig = "",
    srcEphemeralId = ""
)

internal fun isUnsignedGroupInvite(packet: com.kostadinosk.pulsemesh.service.WireMeshPacket): Boolean =
    packet.type == "GROUP_CALL_INVITE" && packet.headerSig.isBlank()

/** Guards, signature checks and peer registration for an incoming packet. Null means the packet was dropped. */
internal fun MeshViewModel.buildIncomingContext(received: com.kostadinosk.pulsemesh.service.WireMeshPacket): IncomingPacketContext? {
        val state = _uiState.value
        val normSrc = normalizeId(received.srcNodeId)
        val normSelf = normalizeId(state.localNodeId)
        // Strictly ignore our own packets, retired pre-login ghost nodes, blank node IDs, and blocked fake/server callsigns
        if (normSrc.isBlank() || PeerKeyPolicy.isOwnPacket(received.srcNodeId, state.localNodeId, received.type)) return null
        if (PeerKeyPolicy.idHex(received.srcNodeId) in peerIdentity.formerOwnIds) return null
        val isSosFamily = PeerKeyPolicy.isSosFamily(received.type)
        // A signed SOS always alarms. Nothing else can come from the placeholder for a contact nobody can name.
        if (!isSosFamily && prefs.peerIds.isUnknownContact(received.srcNodeId)) return null
        if (isPeerNodeRetired(received.srcNodeId)) {
            if (isSignedByItsSource(received)) {
                endRetirement(received.srcNodeId)
            } else if (!isSosFamily && received.type != "NODE_REPLACED" && received.type != "USERNAME_CLAIM") {
                return null
            }
        }
        if (received.srcCallsign.isNotBlank() && isBlockedFakeCallsign(received.srcCallsign)) return null

        // Task 4: Per-source flood rate limiting and cryptographic header verification for SOS, location & call signaling.
        // Anyone can use up the allowance of a source ID, so an SOS is limited by who signed it instead (below).
        if (!isSosFamily && received.type != "VOICE" && received.type != "CALL_AUDIO" && received.type != "VOICE_STREAM") {
            val isCall = SignedMeshPacketGuard.isCallSignal(received.type)
            val claim = if (received.type != ChunkedFileTransferManager.TYPE_FILE_CHUNK) null
            else chunkedFileTransferManager.claim(received.payload, normSrc, ::normalizeId)
            if (claim == ChunkedFileTransferManager.ChunkClaim.REPEAT) return null
            val allowance = when (claim) {
                ChunkedFileTransferManager.ChunkClaim.EXPECTED -> fileLink.chunkAllowance
                ChunkedFileTransferManager.ChunkClaim.UNMATCHED -> fileLink.unmatchedAllowance
                else -> floodController
            }
            val isAllowed = if (isCall) callFloodController.allowFromSource(normSrc)
            else allowance.allowFromSource(normSrc, fileLink.floodClock())
            if (!isAllowed) return null
        }
        val isUnsignedInvite = isUnsignedGroupInvite(received)
        if (received.headerSig.isBlank() && SignedMeshPacketGuard.refusedWhenUnsigned(received.type)) {
            if (SignedMeshPacketGuard.requiresCallSignature(received.type)) {
                // An unsigned ring, accept, hang-up or WebRTC signal could be forged by anyone who can reach us.
                // 2.4.9 does not sign its group invitations. Whether one may ring is decided by its handler.
                if (enforceCallSignatures && !isUnsignedInvite) {
                    ConnectionDoctor.logEvent(
                        ConnectionDoctor.Transport.CALL,
                        "CALL_SIG_MISSING",
                        "Dropped unsigned ${received.type} from ${ConnectionDoctor.redactId(received.srcNodeId)}"
                    )
                    return null
                }
            } else {
                // Unsigned SOS must NEVER trigger alarms, banners, or SOS map pins, and an unsigned clear
                // must never silence one.
                ConnectionDoctor.logEvent(
                    ConnectionDoctor.Transport.DM,
                    if (received.type.equals("SOS", ignoreCase = true)) "SOS_UNSIGNED_REJECTED" else "SOS_CLEAR_UNSIGNED_REJECTED",
                    "Blocked unsigned ${received.type} from ${ConnectionDoctor.redactId(received.srcNodeId)}"
                )
                return null
            }
        }

        if (!isCallSignalWorthChecking(received)) return null

        // Who this is. From here on keys, sessions and SOS alarms use [who], never the short form in the packet.
        val openedDm = claimSavedContact(received)
        val who = prefs.peerIds.identify(received.srcNodeId)
        val sosSigner = if (isSosFamily) identifySosSigner(received, who) else null
        val isSignatureAccepted = when {
            isSosFamily -> sosSigner != null
            received.headerSig.isNotBlank() && SignedMeshPacketGuard.isCriticalSignedType(received.type) -> acceptsSignature(received, who)
            else -> true
        }
        if (!isSignatureAccepted) {
            ConnectionDoctor.logEvent(
                ConnectionDoctor.Transport.DM,
                "CRITICAL_SIG_INVALID",
                "Dropped ${received.type} from ${ConnectionDoctor.redactId(received.srcNodeId)}: invalid signature or missing key"
            )
            return null // Drop forged/tampered SOS, location, or call-signaling packet before UI or rebroadcast
        }
        if (sosSigner != null && !floodController.allowFromSource("SOS_${sosSigner.owner}_${sosSigner.key}")) return null
        if (isLookAlikeOfCallPeer(received, who)) return null
        val isConfirmedSource = sosSigner?.confirmed != false
        // The key of an SOS was decided with its signature: a relaying phone can change the attached one.
        val keyDecision = when {
            sosSigner == null -> if (isUnsignedInvite) null else offerAttachedKey(received, who)
            isConfirmedSource -> prefs.offerPeerPublicKey(who.id, sosSigner.key)
            else -> null
        }
        val isKeyRefused = keyDecision == PeerKeyPolicy.Decision.REJECT || keyDecision == PeerKeyPolicy.Decision.HOLD_PENDING
        if (isKeyRefused && PeerKeyPolicy.certifies(who.id, prefs.getPeerPublicKey(who.id))) {
            // Only one key can match this ID, and the packet brought another.
            logKeyRefused(received)
            return null
        }

        // The signature covers an SOS's text but not its lat/lng, which any relaying phone can change.
        // From here on (pin, sender position, geofence, rebroadcast) only the signed position exists.
        val packet = if (received.type.equals("SOS", ignoreCase = true)) {
            com.kostadinosk.pulsemesh.service.SosLocation.withSignedPosition(received)
        } else {
            received
        }

        // Update Link-Cost Router peer health & PMB2 capability auto-negotiation
        linkCostRouter.recordPeerObserved(
            peerNodeId = packet.srcNodeId,
            tier = mapTransportToTier(packet.sourceTransport),
            supportsPmb2 = packet.sourceTransport.contains("PMB2", ignoreCase = true),
            rssiDbm = packet.rssiDbm
        )

        // Global 4000-ID deduplication across all radios to prevent multi-hop infinite loops
        var isRepeat = false
        val copyKey = packetCopyKey(packet)
        if (packet.type != "HEARTBEAT" && packet.type != "GPS_BEACON") {
            isRepeat = !recordPacketIdIfNew(copyKey)
            if (packet.type == "CHAT") {
                // The room has the same message without coordinates. That copy is not passed on again.
                val plain = RelayLocationPolicy.publicText(packet.payload)
                val isSeen = !recordPacketIdIfNew("public|" + packetCopyKey(packet.copy(payload = plain)))
                if (isSeen && plain == packet.payload && plain.contains(RelayLocationPolicy.NOT_SHARED)) isRepeat = true
            }
            // An invitation that was not taken is looked at again, but not passed on again.
            // So is a group message that could not be read: the key may have come meanwhile.
            val isLookedAtAgain = (packet.type == "GROUP_INVITE" && packet.packetId in peerIdentity.refusedInvites) ||
                (packet.type == "GROUP_CHAT" && peerIdentity.droppedGroupPackets[packet.groupId.ifBlank { packet.dstNodeId }.trim()]
                    ?.contains(packet.packetId) == true)
            if (isRepeat && !isLookedAtAgain) {
                // A message that was confirmed is confirmed again, so that its sender does not go on sending it. One
                // that was not, because it did not open, is not.
                val confirmed = peerIdentity.confirmedCopies[copyKey]
                if (confirmed != null) {
                    val isBroadcastMsg = packet.dstNodeId == "ALL" || packet.dstNodeId == "BROADCAST" || packet.dstNodeId == "ENC_TACNET"
                    val isDmForMe = normalizeId(packet.dstNodeId) == normSelf
                    val grpId = if (packet.type.startsWith("GROUP_")) packet.groupId.ifBlank { packet.dstNodeId }.trim() else ""
                    if (isBroadcastMsg || isDmForMe || (grpId.isNotBlank() && myGroup(grpId) != null)) {
                        val nowAck = System.currentTimeMillis()
                        val lastSent = lastDuplicateAckSentMs[packet.packetId] ?: 0L
                        if (nowAck - lastSent >= 800L) {
                            lastDuplicateAckSentMs[packet.packetId] = nowAck
                            val ackPkt = com.kostadinosk.pulsemesh.service.WireMeshPacket(
                                packetId = receiptPacketId(
                                    "CHAT_ACK", packet.packetId, packet.srcNodeId, confirmed.opened, grpId, packet.senderPubKey
                                ),
                                srcNodeId = state.localNodeId,
                                srcCallsign = state.operatorCallsign,
                                dstNodeId = packet.srcNodeId,
                                type = "CHAT_ACK",
                                payload = packet.packetId,
                                ttl = 5,
                                hops = 0,
                                srcUsername = state.claimedUsername,
                                dstUsername = packet.srcUsername
                            )
                            sendMeshPacket(ackPkt)
                            if (packet.srcUsername.isNotBlank() && (state.isInternetEnabled || hasValidatedOsInternet())) {
                                meshNetworkService.sendDirectPacketToUsername(packet.srcUsername, ackPkt, allowDirectSend = true)
                            }
                        }
                    }
                }
                return null
            }
        }

        // Universal Multi-Hop Flood Relay Rule (TTL = 7) for eligible user packets only
        // From the relay channel or from this phone's relay inbox: it is never posted back.
        val isFromInternet = packet.sourceTransport in setOf("HYBRID CELL", "HYBRID USERNAME", com.kostadinosk.pulsemesh.service.servers.SERVERS_TRANSPORT)
        val isActiveGateway = state.isInternetEnabled && hasValidatedOsInternet()
        (if (isRepeat) null else buildRelayedPacketIfEligible(packet, state.localNodeId))?.let { relayed ->
            viewModelScope.launch(Dispatchers.IO) {
                // Weak signal repeats first; a strong-signal phone waits and skips if another phone already repeated it.
                delay(com.kostadinosk.pulsemesh.mesh.RelayDelayPolicy.delayMs(packet.type, packet.rssiDbm, Random.nextDouble()))
                if (com.kostadinosk.pulsemesh.mesh.RelayDelayPolicy.shouldSkipRepeat(
                        packet.type, packet.dstNodeId, packet.hops,
                        com.kostadinosk.pulsemesh.service.RelayHeardTracker.heardHops(copyKey)
                    )
                ) {
                    ConnectionDoctor.record("MESH", "RELAY_SKIPPED_ALREADY_REPEATED", "Heard another relay of ${packet.type}")
                    return@launch
                }
                sendMeshPacket(relayed)
                // If an offline neighbor sent a DM targeting a remote @username, bridge it to their direct internet inbox!
                if (isActiveGateway && !isFromInternet && relayed.dstUsername.isNotBlank()) {
                    meshNetworkService.sendDirectPacketToUsername(
                        relayed.dstUsername,
                        relayed,
                        allowDirectSend = true
                    )
                }
            }
        }
        buildTwoHopVoiceRelayPacketIfEligible(packet, state.localNodeId)?.let { relayedVoice ->
            viewModelScope.launch(Dispatchers.IO) {
                sendVoiceAudioPacket(relayedVoice)
            }
        }

        // Bidirectional Offline-to-Internet Presence Gateway Bridge:
        // Periodically bridge HEARTBEAT/GPS_BEACON (max 1 per 20s per peer) between local BLE/Wi-Fi and Internet
        // so offline users discover distant internet peers and distant internet peers discover offline users.
        if (isActiveGateway && (packet.type == "HEARTBEAT" || packet.type == "GPS_BEACON") && packet.ttl > 1) {
            val nowBridge = System.currentTimeMillis()
            val bridgeKey = "${if (isFromInternet) "in" else "out"}_$normSrc"
            val lastBridge = lastGatewayHeartbeatBridgeMs[bridgeKey] ?: 0L
            if (nowBridge - lastBridge >= 20_000L) {
                lastGatewayHeartbeatBridgeMs[bridgeKey] = nowBridge
                val bridgedPresence = bridgedPresenceCopy(packet, isFromInternet, normSrc, nowBridge)
                viewModelScope.launch(Dispatchers.IO) {
                    if (!isFromInternet) {
                        // Offline local peer -> Internet mesh
                        meshNetworkService.broadcastPacket(bridgedPresence)
                    } else if (peersBackingMap.values.any { !it.transports.contains("HYBRID CELL") } ||
                        autoHotspotNegotiator.hasHighSpeedLink() ||
                        pulseMeshWebServer.isRunning()
                    ) {
                        // Distant internet peer -> Local BLE/Wi-Fi Direct mesh
                        offGridBleEngine.broadcastPacketChunked(bridgedPresence)
                        val bridgeJson = org.json.JSONObject().apply {
                            put("id", bridgedPresence.packetId)
                            put("packetId", bridgedPresence.packetId)
                            put("type", bridgedPresence.type)
                            put("t", bridgedPresence.type)
                            put("srcId", bridgedPresence.srcNodeId)
                            put("src", bridgedPresence.srcNodeId)
                            put("srcName", bridgedPresence.srcCallsign)
                            put("cs", bridgedPresence.srcCallsign)
                            put("dstId", bridgedPresence.dstNodeId)
                            put("dst", bridgedPresence.dstNodeId)
                            put("ttl", bridgedPresence.ttl)
                            put("hops", bridgedPresence.hops)
                            put("payload", bridgedPresence.payload)
                            put("p", bridgedPresence.payload)
                            bridgedPresence.lat?.let { put("lat", it) }
                            bridgedPresence.lng?.let { put("lng", it) }
                            bridgedPresence.battery?.let { put("bat", it) }
                            if (bridgedPresence.senderPubKey.isNotBlank()) put("pk", bridgedPresence.senderPubKey)
                            if (bridgedPresence.isGateway) put("gw", true)
                            put("ts", bridgedPresence.timestamp)
                        }.toString()
                        autoHotspotNegotiator.sendPacket(bridgeJson)
                    }
                }
            }
        }

        val canonicalSrcId = if (isConfirmedSource) {
            // Asked again: the key in this packet may just have given the contact its short ID.
            prefs.peerIds.uiIdOf(who.id)
        } else {
            TacticalE2eeManager.derive64BitNodeId(sosSigner?.key.orEmpty())
        }
        val peerReportsHost = packet.type == "HOTSPOT_INFO" ||
            packet.type == "HOTSPOT_AUTO_JOIN" ||
            packet.payload == "HOTSPOT_HOST_ACTIVE"

        // If HEARTBEAT, HOTSPOT_INFO, or HOTSPOT_AUTO_JOIN contains a peer IP, register it on the peer node
        val extractedIp = when {
            packet.type == "HOTSPOT_INFO" || packet.type == "HOTSPOT_AUTO_JOIN" -> {
                runCatching {
                    org.json.JSONObject(packet.payload).optString("hostIp", "192.168.49.1")
                }.getOrDefault("192.168.49.1")
            }
            packet.payload.trim().matches(Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")) && !packet.payload.trim().startsWith("127.") -> {
                packet.payload.trim()
            }
            else -> null
        }
        if (!extractedIp.isNullOrBlank()) {
            autoHotspotNegotiator.registerPeerIp(canonicalSrcId, extractedIp)
        }

        val isHighPriorityUserEvent = packet.type != "HEARTBEAT" &&
            packet.type != "GPS_BEACON" &&
            packet.type != "MUTUAL_PING"

        val existingPeer = rowOf(who.id) ?: state.nodes.find { !it.isSelf && isSameContact(it.id, who.id) }
        val isNewPeer = existingPeer == null

        val srcUpper = packet.sourceTransport.uppercase()
        val resolvedTransport = when {
            srcUpper.contains("HYBRID") || srcUpper.contains("INTERNET") || srcUpper.contains("NTFY") || srcUpper.contains("INBOX") -> "HYBRID CELL"
            srcUpper.contains("WEB") -> "WEB PORTAL"
            srcUpper.contains("HOTSPOT") || srcUpper.contains("WIFI") || srcUpper.contains("WI-FI") ||
                srcUpper.contains("NAN") || srcUpper.contains("TCP") || srcUpper.contains("UDP") || srcUpper.contains("MDNS") -> "HOTSPOT WIFI"
            srcUpper.contains("L2CAP") -> "BLE L2CAP"
            srcUpper.contains("CODED") -> "BLE CODED"
            srcUpper.contains("GATT") -> "BLE GATT"
            srcUpper.contains("BLE 1M") || srcUpper.startsWith("BLE") -> "BLE 1M"
            srcUpper.contains("LORA") -> "LORA"
            packet.packetId.startsWith("udp_hb_") || !extractedIp.isNullOrBlank() -> "HOTSPOT WIFI"
            packet.packetId.startsWith("ble_") -> existingPeer?.lastBlePhy?.ifBlank { "BLE 1M" } ?: "BLE 1M"
            offGridBleEngine.hasActiveL2capChannel() -> "BLE L2CAP"
            offGridBleEngine.connectedGattClients.isNotEmpty() || offGridBleEngine.connectedServerDevices.isNotEmpty() -> "BLE GATT"
            autoHotspotNegotiator.hasHighSpeedLink() -> "HOTSPOT WIFI"
            state.isInternetEnabled -> "HYBRID CELL"
            else -> existingPeer?.lastBlePhy?.ifBlank { "BLE 1M" } ?: "BLE 1M"
        }

        val resolvedRssiDbm: Int? = if (resolvedTransport == "HYBRID CELL") {
            null
        } else {
            packet.rssiDbm
                ?: offGridBleEngine.peerLastRssi[normSrc]
                ?: existingPeer?.rssiDbm?.takeIf { it != 0 && it != -42 }
                ?: if (resolvedTransport == "HOTSPOT WIFI") autoHotspotNegotiator.getRealWifiRssiDbm() else null
        }

        // True hop count: direct neighbor sends hops=0 on wire -> 1 hop away; each relay adds +1 hop.
        val receivedHops = (packet.hops + 1).coerceIn(1, com.kostadinosk.pulsemesh.mesh.MeshHops.MAX_TTL)

        // Nor does an older SOS move anyone: it says where the sender was.
        // Nor one that a phone sends for a browser, or sends again with the position it had then.
        val isNotWhereSenderIs = packet.type == "SOS" && sosSigner != null && (
            isOlderThanActiveSos(sosSigner, packet.timestamp) ||
                com.kostadinosk.pulsemesh.service.SosLocation.isViaAnother(packet.payload) ||
                com.kostadinosk.pulsemesh.service.SosLocation.lastKnownMark(packet.payload) != null
            )

        // An SOS signed with another key says nothing about the contact, so its row stays as it is.
        // Anyone can write an unsigned invitation, so it changes nothing about a contact.
        if (isConfirmedSource && !isUnsignedInvite) {
            // An SOS proves itself above.
            val isBelieved = isSosFamily || takesPositionOf(received, who.id)
            registerOrUpdatePeerInstant(
                peerNodeId = who.id,
                callsign = packet.srcCallsign,
                lat = packet.lat.takeUnless { isKeyRefused || isNotWhereSenderIs || !isBelieved },
                lng = packet.lng.takeUnless { isKeyRefused || isNotWhereSenderIs || !isBelieved },
                altitude = packet.altitude,
                battery = packet.battery,
                rssiDbm = resolvedRssiDbm ?: existingPeer?.rssiDbm ?: -55,
                ipAddress = extractedIp.orEmpty(),
                isHotspotHost = peerReportsHost,
                sourceTransport = resolvedTransport,
                nowMs = seenAtMs(packet, existingPeer?.lastSeenMs ?: 0L),
                forceImmediateUiUpdate = isNewPeer || isHighPriorityUserEvent,
                hopCount = receivedHops,
                isGateway = packet.isGateway || resolvedTransport == "HYBRID CELL"
            )
        }

        val peerNode = if (isConfirmedSource) rowOf(who.id) else null
        val updatedNodes = buildMergedNodesList(_uiState.value.nodes)
        val peerCount = updatedNodes.count { !it.isSelf }

        // Evaluate Geofence perimeter breach if enabled and peer reported real GPS
        val curGeo = _uiState.value
        if (curGeo.geofenceEnabled && (curGeo.geofenceLat != 0.0 || curGeo.geofenceLng != 0.0) &&
            !isNotWhereSenderIs && packet.lat != null && packet.lng != null && (packet.lat != 0.0 || packet.lng != 0.0)
        ) {
            val distFromFence = com.kostadinosk.pulsemesh.service.LiveMeshNetworkService.calculateDistanceMeters(
                curGeo.geofenceLat, curGeo.geofenceLng, packet.lat!!, packet.lng!!
            )
            if (distFromFence > curGeo.geofenceRadiusMeters.toDouble()) {
                val peerLabel = peerNode?.callsign ?: packet.srcCallsign.ifBlank { canonicalSrcId }
                val breachMsg = say("PERIMETER ALERT: $peerLabel is ${distFromFence.toInt()}m from rally (limit ${curGeo.geofenceRadiusMeters}m)", "ΠΡΟΕΙΔΟΠΟΙΗΣΗ ΠΕΡΙΜΕΤΡΟΥ: ο $peerLabel απέχει ${distFromFence.toInt()}m από το σημείο συνάντησης (όριο ${curGeo.geofenceRadiusMeters}m)")
                if (curGeo.geofenceAlertMessage != breachMsg) {
                    _uiState.update { it.copy(geofenceAlertMessage = breachMsg) }
                    triggerHaptic(90)
                }
            }
        }

        if (peerNode != null) {
            val allKnownIds = peersBackingMap.values.map { it.id }
            autoHotspotNegotiator.onPeerDiscovered(peerNode.id, peerNode.isHotspotHost, allKnownIds)
            if (isNewPeer) {
                flushPendingDtnPacketsToPeer(peerNode.id)
            }
        }

        // Without a name the ID is shown, and the sender chooses that too. The clean-up removes messages under such names.
        val effectiveCallsign = listOf(peerNode?.callsign.orEmpty(), packet.srcCallsign, canonicalSrcId)
            .firstOrNull { !isBlockedFakeCallsign(it) } ?: com.kostadinosk.pulsemesh.util.AppStrings.tr(state.appLanguage, "Unknown contact", "Άγνωστη επαφή")
        val fallbackCallNode = peerNode ?: MeshNode(
            id = canonicalSrcId,
            callsign = effectiveCallsign,
            isSelf = false
        )

        // An announcement also brings a prekey, so its handler does this after saving it.
        if (keyDecision != null && packet.type != "KEY_ANNOUNCE") onPeerKeyDecided(who.id, keyDecision)

        // 2. Handle specific packet types
    return IncomingPacketContext(packet = packet, state = state, normSrc = normSrc, normSelf = normSelf, canonicalSrcId = canonicalSrcId, identityId = who.id, keyDecision = keyDecision, openedDm = openedDm, sosSigner = sosSigner, resolvedTransport = resolvedTransport, resolvedRssiDbm = resolvedRssiDbm, receivedHops = receivedHops, peerNode = peerNode, updatedNodes = updatedNodes, peerCount = peerCount, effectiveCallsign = effectiveCallsign, fallbackCallNode = fallbackCallNode)
}
