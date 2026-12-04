// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel

import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.model.*
import com.kostadinosk.pulsemesh.service.ConnectionDoctor
import com.kostadinosk.pulsemesh.viewmodel.controllers.*
import com.kostadinosk.pulsemesh.util.HardwareDetector
import kotlinx.coroutines.flow.update
import kotlin.random.Random

internal fun MeshViewModel.registerOrUpdatePeerInstantImpl(
    peerNodeId: String,
    callsign: String,
    lat: Double?,
    lng: Double?,
    altitude: Double?,
    battery: Int?,
    rssiDbm: Int,
    ipAddress: String,
    isHotspotHost: Boolean,
    sourceTransport: String,
    nowMs: Long,
    forceImmediateUiUpdate: Boolean,
    hopCount: Int?,
    isGateway: Boolean
) {
    val normSrc = normalizeId(peerNodeId)
    val normSelf = normalizeId(_uiState.value.localNodeId)
    if (normSrc.isBlank() || normSrc == normSelf) return
    if (isPeerNodeRetired(normSrc, nowMs)) return
    if (callsign.isNotBlank() && isBlockedFakeCallsign(callsign)) return

    val canonicalSrcId = "0x$normSrc"
    val current = _uiState.value
    val existingPeer = peersBackingMap[normSrc] ?: current.nodes.find { !it.isSelf && normalizeId(it.id) == normSrc }
    val isBrandNewPeer = existingPeer == null

    val resolvedCallsign = callsign.trim().takeIf { it.isNotBlank() && !isBlockedFakeCallsign(it) }
        ?: existingPeer?.callsign?.takeIf { !isBlockedFakeCallsign(it) }
        ?: "Node-$normSrc"

    val peerLat = lat?.takeIf { it != 0.0 } ?: existingPeer?.latitude ?: 0.0
    val peerLng = lng?.takeIf { it != 0.0 } ?: existingPeer?.longitude ?: 0.0
    val distance = if (current.userLatitude != null && current.userLongitude != null && peerLat != 0.0 && peerLng != 0.0) {
        com.kostadinosk.pulsemesh.service.LiveMeshNetworkService.calculateDistanceMeters(
            current.userLatitude, current.userLongitude, peerLat, peerLng
        )
    } else existingPeer?.distanceMeters

    val mergedTransports = (existingPeer?.transports ?: emptySet()) +
        listOfNotNull(sourceTransport.takeIf { it.isNotBlank() })

    val resolvedBlePhy = if (sourceTransport == "BLE CODED" || sourceTransport == "BLE 1M") {
        sourceTransport
    } else {
        existingPeer?.lastBlePhy ?: "BLE 1M"
    }

    if (prefs.isPeerKeyChanged(canonicalSrcId)) {
        prefs.acceptChangedPeerPublicKey(canonicalSrcId)
        securityController.resetPeerRatchetSession(canonicalSrcId)
    }
    val storedPeerKey = existingPeer?.publicKeyBase64?.ifBlank { null }
        ?: prefs.getPeerPublicKey(canonicalSrcId).orEmpty()
    val storedSafetyFp = if (storedPeerKey.isNotBlank()) {
        TacticalE2eeManager.computePairwiseSafetyFingerprint(prefs.ecPublicKey, storedPeerKey)
    } else {
        existingPeer?.safetyFingerprint.orEmpty()
    }
    val storedKeyWarning = false

    val resolvedHopCount = when {
        hopCount != null -> {
            val cleanHop = hopCount.coerceIn(1, com.kostadinosk.pulsemesh.mesh.MeshHops.MAX_TTL)
            // If we recently heard this peer directly (1 hop within 15s), prefer the shorter hop count
            if (existingPeer != null &&
                existingPeer.hopCount < cleanHop &&
                (nowMs - existingPeer.lastSeenMs) < 15_000L
            ) {
                existingPeer.hopCount
            } else {
                cleanHop
            }
        }
        else -> existingPeer?.hopCount ?: 1
    }

    val updatedPeer = MeshNode(
        id = existingPeer?.id ?: canonicalSrcId,
        callsign = resolvedCallsign,
        model = existingPeer?.model ?: "Discovered Mesh Peer",
        latitude = peerLat,
        longitude = peerLng,
        altitudeM = altitude ?: existingPeer?.altitudeM ?: 100.0,
        speedKmh = 0.0,
        batteryPercent = battery ?: existingPeer?.batteryPercent ?: 85,
        rssiDbm = if (rssiDbm != 0) rssiDbm else (existingPeer?.rssiDbm ?: -55),
        snrDb = existingPeer?.snrDb ?: 14.0,
        hopCount = resolvedHopCount,
        lastHeardAgoSec = 0,
        lastSeenMs = nowMs,
        isSelf = false,
        isGateway = isGateway || (existingPeer?.isGateway == true),
        distanceMeters = distance,
        ipAddress = ipAddress.ifBlank { existingPeer?.ipAddress.orEmpty() },
        isHotspotHost = isHotspotHost || (existingPeer?.isHotspotHost == true),
        hotspotSsid = existingPeer?.hotspotSsid.orEmpty(),
        hotspotPass = existingPeer?.hotspotPass.orEmpty(),
        lastBlePhy = resolvedBlePhy,
        transports = mergedTransports,
        publicKeyBase64 = storedPeerKey,
        safetyFingerprint = storedSafetyFp,
        isKeyChangedWarning = storedKeyWarning
    )

    // Retire any stale pre-login default host/node entry from the same physical device
    // (e.g. same P2P Group Owner IP 192.168.49.1 / 192.168.43.1 when hosting, or same E2EE public key)
    if (storedPeerKey.isNotBlank() || (updatedPeer.isHotspotHost && (updatedPeer.ipAddress == "192.168.49.1" || updatedPeer.ipAddress == "192.168.43.1"))) {
        val duplicateKeys = peersBackingMap.entries
            .filter { (k, v) ->
                k != normSrc && (
                    (storedPeerKey.isNotBlank() && v.publicKeyBase64 == storedPeerKey) ||
                        (updatedPeer.isHotspotHost && v.isHotspotHost && updatedPeer.ipAddress.isNotBlank() && v.ipAddress == updatedPeer.ipAddress)
                    )
            }
            .map { it.key }
        for (dupNorm in duplicateKeys) {
            peersBackingMap.remove(dupNorm)
            autoHotspotNegotiator.removeReplacedPeer("0x$dupNorm", canonicalSrcId)
            offGridBleEngine.peerIsHotspotHost.remove("0x$dupNorm")
        }
    }
    peersBackingMap[normSrc] = updatedPeer

    val isIdentityOrIpUpgrade = existingPeer != null && (
        (existingPeer.callsign.startsWith("Node-") && !resolvedCallsign.startsWith("Node-")) ||
        (existingPeer.ipAddress.isBlank() && updatedPeer.ipAddress.isNotBlank())
    )
    val shouldPushUi = isBrandNewPeer ||
        isIdentityOrIpUpgrade ||
        forceImmediateUiUpdate ||
        (nowMs - lastPeerUiSnapshotMs >= MeshViewModel.PEER_UI_THROTTLE_MS)

    if (shouldPushUi) {
        lastPeerUiSnapshotMs = nowMs
        _uiState.update { stateSnap ->
            val mergedNodes = buildMergedNodesList(stateSnap.nodes)
            stateSnap.copy(
                nodes = mergedNodes,
                activePeerCount = mergedNodes.count { !it.isSelf }
            )
        }
        refreshConversationsList()
    }
}

internal fun MeshViewModel.toggleSosBeaconImpl(
    
) {
    val nowActive = !_uiState.value.isSosActive
    _uiState.update { it.copy(isSosActive = nowActive, incomingSosAlert = if (!nowActive) "" else it.incomingSosAlert) }
    triggerHaptic(if (nowActive) 320 else 60)
    if (nowActive) {
        audioService.playSosAlarmPulse()
    }

    val state = _uiState.value
    val now = System.currentTimeMillis()
    val (outTransport, outRssi) = resolveActiveOutboundTransportAndRssi(null)
    val hasGps = state.userLatitude != null && state.userLongitude != null
    val coordLabel = if (hasGps) {
        String.format(java.util.Locale.US, "%.4f°, %.4f°", state.userLatitude, state.userLongitude)
    } else {
        "NO GPS LOCK"
    }

    if (nowActive) {
        val pktId = "PKT#SOS_${now and 0xFFFF}"
        val iceParts = buildList {
            if (state.iceBloodType.isNotBlank()) add("Blood: ${state.iceBloodType}")
            if (state.iceAllergies.isNotBlank()) add("Allergies: ${state.iceAllergies}")
            if (state.iceNotes.isNotBlank()) add("Med: ${state.iceNotes}")
            if (state.iceEmergencyContact.isNotBlank()) add("ICE: ${state.iceEmergencyContact}")
        }
        val iceSuffix = if (iceParts.isNotEmpty()) " | ICE [${iceParts.joinToString("; ")}]" else ""
        val sosMsg = "MAYDAY: EMERGENCY SOS BEACON TRIGGERED BY ${state.operatorCallsign} (${state.localNodeId}) @ $coordLabel$iceSuffix"
        val badge = "[$pktId | ${state.localNodeId}->ALL | PRIORITY: EMERGENCY | $outTransport]"
        val packet = MeshPacket(
            id = pktId,
            sourceId = state.localNodeId,
            destId = "ALL",
            sourceCallsign = "${state.operatorCallsign} (Self)",
            type = PacketType.SOS,
            content = sosMsg,
            hops = 0,
            rssiDbm = outRssi,
            transport = outTransport,
            rawHexBadge = badge,
            isIncoming = false,
            timestamp = now
        )
        persistentChatManager.savePacket("channel_primary", packet)
        val latVal = state.userLatitude
        val lngVal = state.userLongitude
        if (latVal != null && lngVal != null) {
            val sosWp = TacticalWaypoint(
                id = "SOS-${normalizeId(state.localNodeId)}",
                title = "SOS: ${state.operatorCallsign}",
                type = WaypointType.SOS,
                latitude = latVal,
                longitude = lngVal,
                creatorCallsign = "${state.operatorCallsign} (Self)",
                timestamp = now,
                payloadHex = "0xSOS"
            )
            _uiState.update { cur ->
                cur.copy(
                    waypoints = cur.waypoints.filterNot {
                        it.id == sosWp.id || it.id == "SOS-${state.localNodeId.takeLast(4)}"
                    } + sosWp,
                    packets = listOf(packet) + cur.packets
                )
            }
        } else {
            _uiState.update { it.copy(packets = listOf(packet) + it.packets) }
        }
        refreshConversationsList()

        val wirePacket = com.kostadinosk.pulsemesh.service.WireMeshPacket(
            packetId = pktId,
            srcNodeId = state.localNodeId,
            srcCallsign = state.operatorCallsign,
            dstNodeId = "ALL",
            type = "SOS",
            payload = sosMsg,
            ttl = com.kostadinosk.pulsemesh.mesh.MeshHops.DEFAULT_TTL,
            hops = 0,
            lat = state.userLatitude,
            lng = state.userLongitude,
            altitude = state.barometricAltitudeMeters,
            battery = state.realBatteryPercent,
            timestamp = now,
            sourceTransport = outTransport,
            rssiDbm = outRssi,
            srcUsername = state.claimedUsername
        )
        sendOmniPacket(wirePacket)
    } else {
        // Remove our own red SOS waypoint from the map immediately on cancel!
        val selfNorm = normalizeId(state.localNodeId)
        val clearId = "PKT#SOS_CLR_${now and 0xFFFF}"
        val clearMsg = "SOS CLEARED by ${state.operatorCallsign} (${state.localNodeId})"
        _uiState.update { cur ->
            cur.copy(
                isSosActive = false,
                incomingSosAlert = if (cur.incomingSosAlert.contains(state.operatorCallsign, ignoreCase = true)) "" else cur.incomingSosAlert,
                waypoints = cur.waypoints.filterNot { wp ->
                    wp.type == WaypointType.SOS && (
                        wp.id.equals("SOS-$selfNorm", ignoreCase = true) ||
                            wp.id.equals("SOS-${state.localNodeId.takeLast(4)}", ignoreCase = true) ||
                            wp.creatorCallsign.contains("(Self)", ignoreCase = true)
                        )
                }
            )
        }
        val clearChatPkt = MeshPacket(
            id = clearId,
            sourceId = state.localNodeId,
            destId = "ALL",
            sourceCallsign = "${state.operatorCallsign} (Self)",
            type = PacketType.TEXT,
            content = clearMsg,
            hops = 0,
            transport = outTransport,
            rawHexBadge = "[$clearId | SOS_CLEAR]",
            isIncoming = false,
            timestamp = now
        )
        persistentChatManager.savePacket("channel_primary", clearChatPkt)
        refreshConversationsList()

        val wireClear = com.kostadinosk.pulsemesh.service.WireMeshPacket(
            packetId = clearId,
            srcNodeId = state.localNodeId,
            srcCallsign = state.operatorCallsign,
            dstNodeId = "ALL",
            type = "SOS_CLEAR",
            payload = clearMsg,
            ttl = com.kostadinosk.pulsemesh.mesh.MeshHops.DEFAULT_TTL,
            hops = 0,
            lat = state.userLatitude,
            lng = state.userLongitude,
            battery = state.realBatteryPercent,
            timestamp = now,
            sourceTransport = outTransport,
            rssiDbm = outRssi,
            srcUsername = state.claimedUsername
        )
        sendOmniPacket(wireClear)
    }
}

internal fun MeshViewModel.saveDeviceProfileImpl(
    callsign: String,
    nodeId: String,
    profile: PhoneModelProfile,
    pureOffGrid: Boolean,
    internetBridge: Boolean
) {
    val previousNodeId = _uiState.value.localNodeId.ifBlank { prefs.nodeId }
    val enableInternet = internetBridge || !pureOffGrid
    val effectivePureOffGrid = !enableInternet

    prefs.operatorCallsign = callsign
    prefs.nodeId = nodeId
    prefs.selectedProfileId = profile.id
    prefs.deviceProfileName = profile.modelName
    prefs.isPureOffGrid = effectivePureOffGrid
    prefs.internetGatewayBridgeEnabled = enableInternet
    prefs.isInternetEnabled = enableInternet
    prefs.isFirstLaunchCompleted = true

    com.kostadinosk.pulsemesh.util.OfflineRegionDownloader.isInternetEnabled = enableInternet
    if (!enableInternet) {
        com.kostadinosk.pulsemesh.util.OfflineRegionDownloader.cancelDownload()
    }

    if (!TacticalE2eeManager.isValidEcPublicKeyBase64(prefs.ecPublicKey) ||
        !TacticalE2eeManager.isValidEcPrivateKeyBase64(prefs.ecPrivateKey)
    ) {
        val keyPair = TacticalE2eeManager.generateKeyPair(callsign)
        prefs.ecPublicKey = keyPair.publicKeyBase64
        prefs.ecPrivateKey = keyPair.privateKeyBase64
        prefs.fingerprint = keyPair.fingerprint
    }
    val activePub = prefs.ecPublicKey
    val activeFp = prefs.fingerprint.ifBlank { TacticalE2eeManager.deriveFingerprint(activePub) }

    val hw = _uiState.value.detectedHardware ?: HardwareDetector.detectHardware(getApplication())
    val mismatch = HardwareDetector.evaluateMismatch(hw, profile)

    _uiState.update { current ->
        val updatedNodes = current.nodes.map { node ->
            if (node.isSelf) {
                node.copy(
                    id = nodeId,
                    callsign = "$callsign (Self)",
                    model = profile.modelName
                )
            } else {
                node
            }
        }

        current.copy(
            localNodeId = nodeId,
            operatorCallsign = callsign,
            selectedPhoneProfile = profile,
            localDeviceModel = profile.modelName,
            isPureOffGrid = effectivePureOffGrid,
            internetGatewayBridgeEnabled = enableInternet,
            isInternetEnabled = enableInternet,
            isPureOffGridTransport = effectivePureOffGrid,
            ecFingerprint = activeFp,
            ecPublicKey = activePub,
            hardwareMismatchReport = mismatch,
            nodes = updatedNodes,
            showSetupWizard = false,
            showMismatchWarningDialog = false
        )
    }
    meshNetworkService.refreshInternetState()
    transitionLocalNodeIdentity(previousNodeId, nodeId, callsign)
    if (enableInternet) {
        checkForAppUpdateOnStartup()
    }
    triggerHaptic(60)
}

internal fun MeshViewModel.shareHotspotCredentialsWithPairedPeersImpl(
    ssid: String,
    passphrase: String,
    hostIp: String,
    targetPeerId: String?
) : Int {
    if (ssid.isBlank() || passphrase.isBlank()) {
        ConnectionDoctor.logEvent(ConnectionDoctor.Transport.WIFI, "WIFI_CRED_EMPTY", "Skipped HOTSPOT_CRED_V2 share: blank SSID or passphrase")
        return 0
    }
    val state = _uiState.value
    val normSelf = normalizeId(state.localNodeId)
    val expiresAtMs = System.currentTimeMillis() + 30L * 60_000L
    val credPayload = org.json.JSONObject().apply {
        put("pmType", "HOTSPOT_CRED_V2")
        put("ssid", ssid)
        put("passphrase", passphrase)
        put("hostIp", hostIp.ifBlank { "192.168.49.1" })
        put("expiresAtMs", expiresAtMs)
        val tok = pulseMeshWebServer.getCurrentSessionToken()
        if (tok.isNotBlank()) put("portalToken", tok)
        val fp = state.webPortalStatus.tlsCertFingerprintSha256
        if (fp.isNotBlank()) put("tlsFingerprint", fp)
    }.toString()

    val normTarget = targetPeerId?.let { normalizeId(it) }.orEmpty()
    val candidatePeerIds = linkedSetOf<String>()
    if (normTarget.isNotBlank()) {
        candidatePeerIds.add(targetPeerId!!)
    } else {
        peersBackingMap.values.forEach { candidatePeerIds.add(it.id) }
    }

    var sentCount = 0
    for (candidateId in candidatePeerIds) {
        val normPeer = normalizeId(candidateId)
        if (normPeer.isBlank() || normPeer == normSelf) continue
        val peerPub = prefs.getPeerPublicKey(candidateId)?.takeIf { it.isNotBlank() }
        if (peerPub == null) {
            ConnectionDoctor.logEvent(
                ConnectionDoctor.Transport.WIFI,
                "WIFI_CRED_SKIPPED_NO_KEY",
                "Cannot send HOTSPOT_CRED_V2 to ${ConnectionDoctor.redactId(candidateId)}: peer public key unknown"
            )
            continue
        }
        val enc = securityController.encryptDmResult(candidateId, peerPub, credPayload)
        if (enc is com.kostadinosk.pulsemesh.viewmodel.controllers.DmEncryptResult.Success) {
            val dmPkt = com.kostadinosk.pulsemesh.service.WireMeshPacket(
                packetId = "hscred_${normSelf}_${normPeer}_${System.currentTimeMillis() and 0xFFFFF}",
                srcNodeId = state.localNodeId,
                srcCallsign = state.operatorCallsign,
                dstNodeId = candidateId,
                type = "E2EE_DM",
                payload = enc.wirePayload,
                senderPubKey = state.ecPublicKey,
                srcUsername = state.claimedUsername
            )
            sendMeshPacket(dmPkt)
            sentCount++
            ConnectionDoctor.logEvent(
                ConnectionDoctor.Transport.WIFI,
                "WIFI_CRED_SENT",
                "Sent expiring E2EE HOTSPOT_CRED_V2 to ${ConnectionDoctor.redactId(candidateId)}"
            )
        } else {
            ConnectionDoctor.logEvent(
                ConnectionDoctor.Transport.WIFI,
                "WIFI_CRED_ENCRYPT_FAILED",
                "Failed encrypting HOTSPOT_CRED_V2 for ${ConnectionDoctor.redactId(candidateId)}"
            )
        }
    }
    return sentCount
}

internal fun MeshViewModel.dropWaypointImpl(
    title: String,
    type: WaypointType,
    lat: Double,
    lon: Double
) {
    val state = _uiState.value
    val wpId = "WP-${Random.nextInt(10, 99)}"
    val now = System.currentTimeMillis()
    val hexPayload = "0x${Random.nextLong(0x10000000000000L, 0xFFFFFFFFFFFFFFL).toString(16).uppercase()}"
    val cleanTitle = title.trim().ifBlank { type.label }
    val newWp = TacticalWaypoint(
        id = wpId,
        title = cleanTitle,
        type = type,
        latitude = lat,
        longitude = lon,
        creatorCallsign = "${state.operatorCallsign} (Self)",
        timestamp = now,
        payloadHex = hexPayload
    )

    val pktId = "PKT#${Random.nextInt(400, 899)}"
    val (outTransport, outRssi) = resolveActiveOutboundTransportAndRssi(null)
    val badge = "[$pktId | ${state.localNodeId}->ALL | Hops: 0/7 | WAYPOINT | $outTransport]"
    val packet = MeshPacket(
        id = pktId,
        sourceId = state.localNodeId,
        destId = "ALL",
        sourceCallsign = "${state.operatorCallsign} (Self)",
        type = PacketType.WAYPOINT,
        content = "WAYPOINT BROADCAST: ${newWp.title} (${newWp.type.label}) @ ${String.format("%.4f", lat)}°N, ${String.format("%.4f", lon)}°E",
        hops = 0,
        rssiDbm = outRssi,
        transport = outTransport,
        rawHexBadge = badge,
        isIncoming = false,
        waypointData = newWp
    )

    _uiState.update {
        it.copy(
            waypoints = it.waypoints + newWp,
            packets = listOf(packet) + it.packets
        )
    }

    val wpJson = org.json.JSONObject().apply {
        put("id", wpId)
        put("title", cleanTitle)
        put("type", type.name)
        put("lat", lat)
        put("lon", lon)
        put("creator", state.operatorCallsign)
        put("ts", now)
    }.toString()

    val wirePacket = com.kostadinosk.pulsemesh.service.WireMeshPacket(
        packetId = "wp_${wpId}_$now",
        srcNodeId = state.localNodeId,
        srcCallsign = state.operatorCallsign,
        dstNodeId = "ALL",
        type = "WAYPOINT",
        payload = wpJson,
        ttl = com.kostadinosk.pulsemesh.mesh.MeshHops.DEFAULT_TTL,
        hops = 0,
        lat = lat,
        lng = lon,
        altitude = state.barometricAltitudeMeters,
        battery = state.realBatteryPercent,
        timestamp = now
    )
    sendOmniPacket(wirePacket)
    if (state.isCotBridgeEnabled) {
        cotBridge?.sendCotXml(com.kostadinosk.pulsemesh.map.AtakCotInterop.encodeWaypointToCotXml(newWp))
    }
    triggerHaptic(60)
}
internal fun MeshViewModel.pruneStalePeersImpl(nowMs: Long = System.currentTimeMillis()) {
    val staleKeys = mutableListOf<String>()
    for ((key, peer) in peersBackingMap) {
        val elapsedMs = nowMs - peer.lastSeenMs
        if (elapsedMs > MeshViewModel.PEER_STALE_TIMEOUT_MS) {
            staleKeys.add(key)
        } else {
            peersBackingMap[key] = peer.copy(
                lastHeardAgoSec = (elapsedMs / 1000L).toInt().coerceAtLeast(0)
            )
        }
    }
    for (k in staleKeys) {
        peersBackingMap.remove(k)
        dtnFlushedPeers.remove(k)
        relayRateMap.remove(k)
    }
    // Prune pendingChatAcks if unbounded
    if (pendingChatAcks.size > 2000) {
        val acksIter = pendingChatAcks.keys.iterator()
        var ackPruned = 0
        while (acksIter.hasNext() && ackPruned < 500) {
            acksIter.next()
            acksIter.remove()
            ackPruned++
        }
    }
    lastPeerUiSnapshotMs = nowMs
    _uiState.update { current ->
        val kept = current.nodes.mapNotNull { node ->
            if (node.isSelf) {
                node.copy(lastHeardAgoSec = 0, lastSeenMs = nowMs)
            } else {
                val normId = normalizeId(node.id)
                val backing = peersBackingMap[normId]
                val elapsedMs = nowMs - (backing?.lastSeenMs ?: node.lastSeenMs)
                if (elapsedMs > MeshViewModel.PEER_STALE_TIMEOUT_MS) {
                    peersBackingMap.remove(normId)
                    dtnFlushedPeers.remove(normId)
                    null
                } else {
                    (backing ?: node).copy(lastHeardAgoSec = (elapsedMs / 1000L).toInt().coerceAtLeast(0))
                }
            }
        }
        current.copy(
            nodes = kept,
            activePeerCount = kept.count { !it.isSelf }
        )
    }
}

internal fun MeshViewModel.evictReplacedPeerNodeImpl(oldIdRaw: String, newNodeId: String) {
    val oldNorm = normalizeId(oldIdRaw)
    val newNorm = normalizeId(newNodeId)
    val normSelf = normalizeId(_uiState.value.localNodeId)
    if (oldNorm.isBlank() || oldNorm == normSelf || oldNorm == newNorm) return

    retiredPeerNormIds[oldNorm] = System.currentTimeMillis()
    if (newNorm.isNotBlank()) {
        retiredPeerNormIds.remove(newNorm)
    }
    val prevPeer = peersBackingMap.remove(oldNorm)
    dtnFlushedPeers.remove(oldNorm)
    autoHotspotNegotiator.removeReplacedPeer(oldIdRaw, newNodeId)
    offGridBleEngine.markPeerRetired(oldIdRaw)

    if (prevPeer != null && newNorm.isNotBlank()) {
        peersBackingMap[newNorm]?.let { curPeer ->
            val validPrevSsid = prevPeer.hotspotSsid.takeIf { !it.equals("DIRECT-PM-$oldNorm", ignoreCase = true) }.orEmpty()
            val validPrevPass = if (validPrevSsid.isNotBlank()) prevPeer.hotspotPass else ""
            peersBackingMap[newNorm] = curPeer.copy(
                ipAddress = curPeer.ipAddress.ifBlank { prevPeer.ipAddress },
                isHotspotHost = curPeer.isHotspotHost || prevPeer.isHotspotHost,
                hotspotSsid = curPeer.hotspotSsid.ifBlank { validPrevSsid },
                hotspotPass = curPeer.hotspotPass.ifBlank { validPrevPass }
            )
        }
    }

    // Clean up any empty DM thread that had auto-targeted the retired pre-login node ID
    for (tid in persistentChatManager.getAllThreadIds()) {
        if (tid.startsWith("dm_") && normalizeId(tid.removePrefix("dm_")) == oldNorm) {
            if (persistentChatManager.getPacketsForThread(tid).isEmpty()) {
                persistentChatManager.deleteThread(tid)
            }
        }
    }

    _uiState.update { cur ->
        val cleaned = buildMergedNodesList(
            cur.nodes.filterNot { !it.isSelf && normalizeId(it.id) == oldNorm }
        )
        val nextSelectedThread = if (
            cur.selectedThreadId != null &&
            cur.selectedThreadId.startsWith("dm_") &&
            normalizeId(cur.selectedThreadId.removePrefix("dm_")) == oldNorm &&
            newNorm.isNotBlank()
        ) {
            "dm_0x$newNorm"
        } else {
            cur.selectedThreadId
        }
        cur.copy(
            nodes = cleaned,
            activePeerCount = cleaned.count { !it.isSelf },
            selectedThreadId = nextSelectedThread
        )
    }
    refreshConversationsList()
}

