// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel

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

/** Handles `"KEY_ANNOUNCE"`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleKeyAnnounce(c: IncomingPacketContext): Boolean {
    with(c) {
        val parsedAnn = TacticalE2eeManager.parseKeyAnnouncePayload(packet.payload, packet.senderPubKey)
        val candidateKey = parsedAnn?.identityPublicKeyBase64
            ?: packet.senderPubKey.ifBlank { packet.payload }.trim()
        if (TacticalE2eeManager.isValidEcPublicKeyBase64(candidateKey)) {
            val hadKeyBefore = prefs.getPeerPublicKey(canonicalSrcId) != null
            if (parsedAnn != null &&
                parsedAnn.spkId.isNotBlank() &&
                parsedAnn.spkPublicKeyBase64.isNotBlank() &&
                parsedAnn.spkSignatureBase64.isNotBlank()
            ) {
                prefs.savePeerSignedPreKey(
                    nodeId = canonicalSrcId,
                    identityPubKeyBase64 = candidateKey,
                    spkId = parsedAnn.spkId,
                    spkPubKeyBase64 = parsedAnn.spkPublicKeyBase64,
                    spkSignatureBase64 = parsedAnn.spkSignatureBase64
                )
            }
            processIncomingPeerPublicKey(canonicalSrcId, candidateKey)
            if (!hadKeyBefore) {
                announcePublicKey(force = true)
            }
        }
    }
    return true
}

/** Handles `"KEY_REQ"`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleKeyReq(c: IncomingPacketContext): Boolean {
    with(c) {
        if (packet.dstNodeId == "ALL" || normalizeId(packet.dstNodeId) == normSelf) {
            if (TacticalE2eeManager.isValidEcPublicKeyBase64(packet.senderPubKey)) {
                processIncomingPeerPublicKey(canonicalSrcId, packet.senderPubKey)
            }
            announcePublicKey(force = true)
        }
    }
    return true
}

/** Handles `"KEY_RESYNC"`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleKeyResync(c: IncomingPacketContext): Boolean {
    with(c) {
        if (packet.dstNodeId == "ALL" || normalizeId(packet.dstNodeId) == normSelf) {
            if (TacticalE2eeManager.isValidEcPublicKeyBase64(packet.senderPubKey)) {
                processIncomingPeerPublicKey(canonicalSrcId, packet.senderPubKey)
            }
            securityController.resetPeerRatchetSession(canonicalSrcId)
            announcePublicKey(force = true)
            resyncUndeliveredOutgoingDmsForPeer(
                peerNodeId = canonicalSrcId,
                targetPacketId = packet.payload.trim()
            )
        }
    }
    return true
}

/** Handles `"USERNAME_LOOKUP"`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleUsernameLookup(c: IncomingPacketContext): Boolean {
    with(c) {
        val queriedNorm = TacticalE2eeManager.normalizeUsername(packet.payload)
        if (TacticalE2eeManager.isValidUsername(queriedNorm)) {
            val myClaimNorm = TacticalE2eeManager.normalizeUsername(state.claimedUsername)
            val matchingClaim = when {
                myClaimNorm == queriedNorm -> prefs.getUsernameClaim(myClaimNorm)
                else -> prefs.getUsernameClaim(queriedNorm)
                    ?.takeIf { it.claimedAt > 0L && it.publicKeyBase64.isNotBlank() }
            }
            if (matchingClaim != null) {
                broadcastUsernameClaimOnMesh(matchingClaim)
            }
        }
    }
    return true
}

/** Handles `"NODE_REPLACED"`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleNodeReplaced(c: IncomingPacketContext): Boolean {
    with(c) {
        val oldIdRaw = packet.payload.trim()
        evictReplacedPeerNode(oldIdRaw, canonicalSrcId)
    }
    return true
}

/** Handles `"USERNAME_CLAIM"`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleUsernameClaim(c: IncomingPacketContext): Boolean {
    with(c) {
        runCatching {
            val rec = com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord.fromJson(org.json.JSONObject(packet.payload))
            if (rec != null) {
                val sigValid = rec.claimVersion < 2 || rec.signatureBase64.isBlank() ||
                    TacticalE2eeManager.verifyUsernameClaimSignature(rec)
                if (sigValid) {
                    val existing = prefs.getUsernameClaim(rec.username)
                    val sameOwner = existing == null ||
                        existing.claimedAt == 0L ||
                        (existing.publicKeyBase64.isNotBlank() && existing.publicKeyBase64 == rec.publicKeyBase64) ||
                        (existing.authVerifierHash.isNotBlank() && existing.authVerifierHash == rec.authVerifierHash) ||
                        (existing.pinHash.isNotBlank() && existing.pinHash == rec.pinHash) ||
                        (existing.recoveryHash.isNotBlank() && existing.recoveryHash == rec.recoveryHash)
                    if (sameOwner) {
                        prefs.saveUsernameClaim(rec)
                        if (rec.spkId.isNotBlank() &&
                            rec.spkPublicKeyBase64.isNotBlank() &&
                            rec.spkSignatureBase64.isNotBlank() &&
                            rec.publicKeyBase64.isNotBlank()
                        ) {
                            prefs.savePeerSignedPreKey(
                                nodeId = rec.nodeId,
                                identityPubKeyBase64 = rec.publicKeyBase64,
                                spkId = rec.spkId,
                                spkPubKeyBase64 = rec.spkPublicKeyBase64,
                                spkSignatureBase64 = rec.spkSignatureBase64
                            )
                        }
                        refreshConversationsList()
                    }
                }
            }
        }
    }
    return true
}

/** Handles `"HOTSPOT_INFO", "HOTSPOT_AUTO_JOIN", "HOTSPOT_CREDENTIALS"`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleHotspotInfo(c: IncomingPacketContext): Boolean {
    with(c) {
        val inner = runCatching { org.json.JSONObject(packet.payload) }.getOrNull()
        if (inner != null) {
            val hostIp = inner.optString("hostIp").ifBlank { inner.optString("ip", "192.168.49.1") }
            val allowLegacyCleartext = prefs.legacyAcceptCleartextHotspotJoin
            val ssid = if (allowLegacyCleartext) inner.optString("ssid") else ""
            val pass = if (allowLegacyCleartext) {
                inner.optString("passphrase").ifBlank { inner.optString("pass") }
            } else ""
            peersBackingMap[normSrc]?.let { existing ->
                peersBackingMap[normSrc] = existing.copy(
                    hotspotSsid = if (allowLegacyCleartext && ssid.isNotBlank()) ssid else existing.hotspotSsid,
                    hotspotPass = if (allowLegacyCleartext && pass.isNotBlank()) pass else existing.hotspotPass,
                    ipAddress = hostIp.ifBlank { existing.ipAddress },
                    isHotspotHost = true
                )
            }
            _uiState.update { cur ->
                cur.copy(nodes = buildMergedNodesList(cur.nodes))
            }
            if (allowLegacyCleartext && ssid.isNotBlank() && pass.isNotBlank()) {
                autoHotspotNegotiator.handleHotspotAutoJoin(canonicalSrcId, ssid, pass, hostIp)
            }
        }
    }
    return true
}
