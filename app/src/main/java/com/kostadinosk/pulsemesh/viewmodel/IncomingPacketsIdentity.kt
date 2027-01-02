// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel

import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.model.*
import com.kostadinosk.pulsemesh.viewmodel.controllers.*
import kotlinx.coroutines.flow.update

/** Handles `"KEY_ANNOUNCE"`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleKeyAnnounce(c: IncomingPacketContext): Boolean {
    with(c) {
        val parsedAnn = TacticalE2eeManager.parseKeyAnnouncePayload(packet.payload, packet.senderPubKey)
        val candidateKey = parsedAnn?.identityPublicKeyBase64
            ?: packet.senderPubKey.ifBlank { packet.payload }.trim()
        val hadKeyBefore = prefs.getPeerPublicKey(identityId) != null
        val decision = keyDecision?.takeIf { candidateKey == packet.senderPubKey.trim() }
            ?: prefs.offerPeerPublicKey(identityId, candidateKey)
        if (isKeyInUse(decision)) {
            if (parsedAnn != null &&
                parsedAnn.spkId.isNotBlank() &&
                parsedAnn.spkPublicKeyBase64.isNotBlank() &&
                parsedAnn.spkSignatureBase64.isNotBlank()
            ) {
                prefs.savePeerSignedPreKey(
                    nodeId = identityId,
                    identityPubKeyBase64 = candidateKey,
                    spkId = parsedAnn.spkId,
                    spkPubKeyBase64 = parsedAnn.spkPublicKeyBase64,
                    spkSignatureBase64 = parsedAnn.spkSignatureBase64
                )
            }
            if (!hadKeyBefore) {
                announcePublicKey(force = true)
            }
        }
        onPeerKeyDecided(identityId, decision)
    }
    return true
}

/** Handles `"KEY_REQ"`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleKeyReq(c: IncomingPacketContext): Boolean {
    with(c) {
        if (packet.dstNodeId == "ALL" || normalizeId(packet.dstNodeId) == normSelf) {
            announcePublicKey(force = true)
        }
    }
    return true
}

/** Handles `"KEY_RESYNC"`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleKeyResync(c: IncomingPacketContext): Boolean {
    with(c) {
        if (packet.dstNodeId == "ALL" || normalizeId(packet.dstNodeId) == normSelf) {
            announcePublicKey(force = true)
            // Someone with another key cannot read what is encrypted for the contact, and must not end its session.
            if (keyDecision != null && !isKeyInUse(keyDecision)) return true
            resetSessionOnRequest(identityId)
            resyncUndeliveredOutgoingDmsForPeer(
                peerNodeId = identityId,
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
        moveContactToNewId(this)
    }
    return true
}

/** Handles `"USERNAME_CLAIM"`. Returns false when the original code returned early (no web-state notify). */
internal fun MeshViewModel.handleUsernameClaim(c: IncomingPacketContext): Boolean {
    with(c) {
        runCatching {
            // A claim from the mesh never brings a vault: its signature does not cover one.
            val rec = com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord.fromJson(org.json.JSONObject(packet.payload))
                ?.copy(saltHex = "", pinHash = "", recoveryHash = "", pinVault = "", recoveryVault = "", authVerifierHash = "", unlockVerifierHash = "")
            if (rec != null) {
                // Phones sign their own claim, and others pass it on with that signature. It covers name, ID and key.
                if (TacticalE2eeManager.verifyUsernameClaimSignature(rec)) {
                    val existing = prefs.getUsernameClaim(rec.username)
                    val isOlder = existing != null && existing.signatureBase64.isNotBlank() && existing.claimedAt > rec.claimedAt
                    val sameOwner = existing == null || existing.publicKeyBase64.isBlank() ||
                        (existing.publicKeyBase64.trim() == rec.publicKeyBase64.trim() && !isOlder)
                    val isMine = rec.username == TacticalE2eeManager.normalizeUsername(state.claimedUsername)
                    if (sameOwner && !isMine && prefs.saveUsernameClaim(rec)) {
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
            rowOf(identityId)?.let { existing ->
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
