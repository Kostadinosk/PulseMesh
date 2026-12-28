// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel.controllers

import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord
import com.kostadinosk.pulsemesh.model.GroupState
import com.kostadinosk.pulsemesh.model.KeyNotice
import com.kostadinosk.pulsemesh.model.MeshGroup
import com.kostadinosk.pulsemesh.service.NfcPairingPayloadStore
import com.kostadinosk.pulsemesh.service.PeerKeyPolicy
import com.kostadinosk.pulsemesh.util.AppStrings
import com.kostadinosk.pulsemesh.util.DevicePreferences
import com.kostadinosk.pulsemesh.util.QrPairingAction
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState
import com.kostadinosk.pulsemesh.viewmodel.safetyDigits
import com.kostadinosk.pulsemesh.viewmodel.unknownContactText
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Cohesive controller extracted from MeshViewModel handling QR & NFC Tap-to-Pair
 * URI generation, contact/prekey import, group invites, and PMCK3 channel key QR pairing.
 */
class QrPairingController(
    private val prefs: DevicePreferences,
    private val securityController: SecurityController,
    private val normalizeId: (String) -> String,
    private val onRegisterPeer: (peerNodeId: String, callsign: String, sourceTransport: String) -> Unit,
    /** The user checked this key of this contact. False if another one arrived meanwhile. */
    private val onAcceptChangedPeerKey: (peerNodeId: String, seenKey: String) -> Boolean,
    /** A code the user scanned brought this contact's key. */
    private val onKeyScanned: (peerNodeId: String, key: String) -> Unit,
    private val onUpdateGroups: (List<MeshGroup>) -> Unit,
    private val onSetMeshChannel: (String) -> Unit,
    private val onSetMeshPassphrase: (String) -> Unit,
    private val onRefreshConversations: () -> Unit,
    /** A group was joined by a code that [inviterId] showed: that phone is asked to add this one. */
    private val onJoinedByCode: (groupId: String, inviterId: String) -> Unit = { _, _ -> }
) {

    fun syncNfcPairingPayload(state: MeshUiState) {
        runCatching {
            NfcPairingPayloadStore.activePairingPayload = buildInstantJoinQrPayload(state, null)
        }
    }

    fun buildChannelKeyQrPayload(state: MeshUiState): String {
        val key = state.meshPassphrase.trim()
        if (!TacticalE2eeManager.isValidChannelSecret(key)) return ""
        return "pulsemesh://channel?ck=${URLEncoder.encode(key, "UTF-8")}&ch=${URLEncoder.encode(state.meshChannel, "UTF-8")}"
    }

    fun buildInstantJoinQrPayload(state: MeshUiState, groupId: String? = null): String {
        val activeSpk = prefs.getActiveSignedPreKey()
        val sb = StringBuilder("pulsemesh://join?")
        sb.append("id=").append(URLEncoder.encode(state.localNodeId, "UTF-8"))
        sb.append("&cs=").append(URLEncoder.encode(state.operatorCallsign, "UTF-8"))
        if (state.claimedUsername.isNotBlank()) {
            sb.append("&u=").append(URLEncoder.encode(state.claimedUsername, "UTF-8"))
        }
        val myIk = state.ecPublicKey.ifBlank { prefs.ecPublicKey }
        if (myIk.isNotBlank()) {
            sb.append("&pk=").append(URLEncoder.encode(myIk, "UTF-8"))
        }
        if (activeSpk != null) {
            sb.append("&spkid=").append(URLEncoder.encode(activeSpk.spkId, "UTF-8"))
            sb.append("&spk=").append(URLEncoder.encode(activeSpk.publicKeyBase64, "UTF-8"))
            sb.append("&spksig=").append(URLEncoder.encode(activeSpk.signatureBase64, "UTF-8"))
        }
        val pairSecret = prefs.getOrCreateLocalPairLinkSecret()
        if (pairSecret.isNotBlank()) {
            sb.append("&ws=").append(URLEncoder.encode(pairSecret, "UTF-8"))
        }
        val tlsFp = state.webPortalStatus.tlsCertFingerprintSha256
        if (tlsFp.isNotBlank()) {
            sb.append("&tlsfp=").append(URLEncoder.encode(tlsFp, "UTF-8"))
        }
        if (!groupId.isNullOrBlank()) {
            val grp = state.meshGroups.firstOrNull { it.groupId == groupId }
            if (grp != null) {
                sb.append("&gid=").append(URLEncoder.encode(grp.groupId, "UTF-8"))
                sb.append("&gn=").append(URLEncoder.encode(grp.groupName, "UTF-8"))
                if (grp.groupKeyBase64.isNotBlank()) {
                    sb.append("&gk=").append(URLEncoder.encode(grp.groupKeyBase64, "UTF-8"))
                }
            }
        }
        return sb.toString()
    }

    /** The members as far as the code says. Only this phone and the one that showed the code count with a full ID. */
    private fun codeState(self: String, members: List<String>, shownBy: String, shownByKey: String, key: String, name: String): GroupState {
        val full = listOf(PeerKeyPolicy.keyedHex(self, prefs.ecPublicKey)) +
            listOf(shownBy).filter { it.isNotBlank() }.map { PeerKeyPolicy.keyedHex(it, shownByKey) }
        val others = members.filter { it != self && it != shownBy }
        return GroupState.of(
            full + others.map { PeerKeyPolicy.idHex(it).takeLast(4) }.filter { m -> full.none { it.endsWith(m) } }, key, name
        )
    }

    fun importInstantJoinQrPayload(state: MeshUiState, rawUri: String): Pair<Boolean, String> {
        val trimmed = rawUri.trim()
        if (!trimmed.startsWith("pulsemesh://join?")) {
            return Pair(false, "Invalid PulseMesh QR link (must start with pulsemesh://join?)")
        }
        val query = trimmed.substringAfter("?")
        val params = LinkedHashMap<String, String>()
        for (pair in query.split("&")) {
            val eq = pair.indexOf('=')
            if (eq > 0) {
                val k = runCatching { URLDecoder.decode(pair.substring(0, eq), "UTF-8") }.getOrDefault(pair.substring(0, eq))
                val v = runCatching { URLDecoder.decode(pair.substring(eq + 1), "UTF-8") }.getOrDefault(pair.substring(eq + 1))
                params[k] = v
            }
        }
        val peerId = (params["id"].orEmpty().ifBlank { params["node"].orEmpty() }).trim()
        val peerCs = (params["cs"].orEmpty().ifBlank { params["name"].orEmpty() }).trim().ifBlank { peerId }
        val peerUser = TacticalE2eeManager.normalizeUsername(params["u"].orEmpty().ifBlank { params["user"].orEmpty() })
        val peerPk = (params["pk"].orEmpty().ifBlank { params["pub"].orEmpty() }).trim()
        val peerSpkId = (params["spkid"].orEmpty().ifBlank { params["spkId"].orEmpty() }).trim()
        val peerSpkPub = (params["spk"].orEmpty().ifBlank { params["spkPub"].orEmpty() }).trim()
        val peerSpkSig = (params["spksig"].orEmpty().ifBlank { params["spkSig"].orEmpty() }).trim()
        val peerLinkSecret = (params["ws"].orEmpty().ifBlank { params["linkSecret"].orEmpty() }).trim()
        if (peerId.isBlank() || normalizeId(peerId) == normalizeId(state.localNodeId)) {
            return Pair(false, "QR link does not contain a valid remote peer Node ID.")
        }
        if (prefs.peerIds.isUnknownContact(peerId)) return Pair(false, unknownContactText(state.appLanguage))
        if (!trustScannedKey(peerId, peerPk, peerLinkSecret, peerSpkId, peerSpkPub, peerSpkSig)) return keyMismatch(peerId)
        if (peerUser.length >= 3) {
            prefs.saveUsernameClaim(
                UsernameClaimRecord(
                    username = peerUser,
                    displayName = peerCs,
                    nodeId = peerId,
                    publicKeyBase64 = peerPk,
                    saltHex = "",
                    pinHash = "",
                    recoveryHash = "",
                    claimedAt = System.currentTimeMillis()
                )
            )
        }
        onRegisterPeer(peerId, peerCs, "QR TRUSTED")
        onKeyScanned(peerId, peerPk)
        val gid = params["gid"].orEmpty().trim()
        val gn = params["gn"].orEmpty().trim().ifBlank { "Group $gid" }
        val gk = params["gk"].orEmpty().trim()
        var joinedGroupNote = ""
        // A code never changes a group that is here: only its members can (see GroupOps).
        if (gid.isNotBlank() && prefs.loadMeshGroups().none { it.groupId == gid }) {
            val selfId = state.localNodeId
            val members = listOf(selfId, peerId).distinct()
            val merged = MeshGroup(
                groupId = gid,
                groupName = gn,
                memberIds = members,
                groupKeyBase64 = gk,
                state = codeState(selfId, members, peerId, peerPk, gk, gn)
            )
            prefs.forgetLeftGroup(gid)
            val updatedGroups = state.meshGroups.filterNot { it.groupId == gid } + merged
            prefs.saveMeshGroups(updatedGroups)
            onUpdateGroups(updatedGroups)
            onJoinedByCode(gid, peerId)
            joinedGroupNote = " + joined group \"$gn\""
        }
        onRefreshConversations()
        return Pair(true, "Verified & added $peerCs ($peerId)$joinedGroupNote.")
    }

    /**
     * Saves what a scanned code says about a contact. The user chose it, so it may replace a key, but not one
     * that matches the contact's ID. Then the code is wrong or forged, and nothing of it is saved.
     */
    private fun trustScannedKey(
        peerId: String,
        publicKey: String,
        linkSecret: String,
        spkId: String,
        spkPublicKey: String,
        spkSignature: String
    ): Boolean {
        val hasKey = TacticalE2eeManager.isValidEcPublicKeyBase64(publicKey)
        val wasPaused = prefs.keyNotice(prefs.peerIds.resolve(peerId)) == KeyNotice.PAUSED
        val before = prefs.getPeerPublicKey(peerId)
        if (hasKey && !prefs.trustAndUpdatePeerPublicKey(peerId, publicKey)) return false
        if (linkSecret.isNotBlank()) prefs.savePeerLinkSecret(peerId, linkSecret)
        // Scanning in person is a check. A mark of another key does not carry over to this one.
        if (hasKey && (linkSecret.isNotBlank() || wasPaused)) {
            prefs.markPeerExplicitlyVerified(peerId, true)
        } else if (hasKey && before != null && before != publicKey.trim()) {
            prefs.markPeerExplicitlyVerified(peerId, false)
        }
        if (hasKey && spkId.isNotBlank() && spkPublicKey.isNotBlank() && spkSignature.isNotBlank()) {
            prefs.savePeerSignedPreKey(
                nodeId = peerId,
                identityPubKeyBase64 = publicKey,
                spkId = spkId,
                spkPubKeyBase64 = spkPublicKey,
                spkSignatureBase64 = spkSignature
            )
        }
        return true
    }

    private fun keyMismatch(peerId: String) =
        Pair(false, "The key in this code does not match the ID $peerId. Nothing was changed.")

    fun handleQrPairingAction(state: MeshUiState, action: QrPairingAction): Pair<Boolean, String> {
        val selfNorm = normalizeId(state.localNodeId)
        return when (action) {
            is QrPairingAction.AddContact -> {
                val peerId = action.nodeId.trim()
                if (peerId.isBlank() || normalizeId(peerId) == selfNorm) {
                    Pair(false, "Pairing payload does not contain a valid remote peer Node ID.")
                } else {
                    val peerCs = action.callsign.trim().ifBlank { peerId }
                    val peerUser = TacticalE2eeManager.normalizeUsername(action.username)
                    if (prefs.peerIds.isUnknownContact(peerId)) return Pair(false, unknownContactText(state.appLanguage))
                    val trusted = trustScannedKey(
                        peerId, action.publicKeyBase64, action.pairLinkSecret,
                        action.spkId, action.spkPublicKeyBase64, action.spkSignatureBase64
                    )
                    if (!trusted) return keyMismatch(peerId)
                    if (peerUser.length >= 3) {
                        prefs.saveUsernameClaim(
                            UsernameClaimRecord(
                                username = peerUser,
                                displayName = peerCs,
                                nodeId = peerId,
                                publicKeyBase64 = action.publicKeyBase64,
                                saltHex = "",
                                pinHash = "",
                                recoveryHash = "",
                                claimedAt = System.currentTimeMillis()
                            )
                        )
                    }
                    onRegisterPeer(peerId, peerCs, "QR / NFC TRUSTED")
                    onKeyScanned(peerId, action.publicKeyBase64)
                    onRefreshConversations()
                    Pair(true, "Verified & paired peer $peerCs ($peerId)")
                }
            }
            is QrPairingAction.VerifySafetyNumber -> {
                val cleanExpected = action.expectedFingerprint.uppercase().replace(Regex("[^0-9A-F]"), "")
                val fullId = prefs.peerIds.resolve(action.nodeId)
                val storedKey = prefs.getPendingChangedPeerPublicKey(fullId)
                    ?: prefs.getPeerPublicKey(fullId)
                    .orEmpty()
                if (cleanExpected.isBlank() || storedKey.isBlank()) {
                    Pair(false, "No public key on record for ${action.nodeId} to verify.")
                } else {
                    val pairFp = TacticalE2eeManager.computePairwiseSafetyFingerprint(prefs.ecPublicKey, storedKey)
                        .uppercase().replace(Regex("[^0-9A-F]"), "")
                    val rawFp = TacticalE2eeManager.deriveFingerprint(storedKey)
                        .uppercase().replace(Regex("[^0-9A-F]"), "")
                    if ((cleanExpected == pairFp || cleanExpected == rawFp) &&
                        onAcceptChangedPeerKey(action.nodeId, storedKey)
                    ) {
                        Pair(true, "Safety number verified for ${action.nodeId}")
                    } else {
                        Pair(false, "Safety number mismatch for ${action.nodeId}!")
                    }
                }
            }
            is QrPairingAction.VerifySafetyNumberDigits -> {
                val fullId = prefs.peerIds.resolve(action.fromNodeId)
                val remoteKey = prefs.getPendingChangedPeerPublicKey(fullId)
                    ?: prefs.getPeerPublicKey(fullId).orEmpty()
                val myKey = state.ecPublicKey.ifBlank { prefs.ecPublicKey }
                if (action.peerNodeId.isNotBlank() && normalizeId(action.peerNodeId) != normalizeId(state.localNodeId)) {
                    Pair(false, "This safety number QR was made for a different phone.")
                } else if (remoteKey.isBlank()) {
                    Pair(false, "No public key on record for ${action.fromNodeId} yet. Add the contact first.")
                } else {
                    val mine = safetyDigits(state.localNodeId, myKey, fullId, remoteKey)?.replace(" ", "")
                    if (mine == action.safetyNumber && onAcceptChangedPeerKey(action.fromNodeId, remoteKey)) {
                        Pair(true, "Safety number matches ${action.fromNodeId}.")
                    } else {
                        Pair(false, "Safety number mismatch for ${action.fromNodeId}!")
                    }
                }
            }
            is QrPairingAction.JoinGroup -> {
                val gid = action.groupId.trim()
                if (gid.isBlank()) {
                    Pair(false, "Group invite QR missing group ID.")
                } else {
                    val inviterId = action.inviterNodeId.trim()
                    if (inviterId.isNotBlank() && normalizeId(inviterId) != selfNorm) {
                        val trusted = trustScannedKey(
                            inviterId, action.inviterPublicKeyBase64, "",
                            action.inviterSpkId, action.inviterSpkPublicKeyBase64, action.inviterSpkSignatureBase64
                        )
                        if (!trusted) return keyMismatch(inviterId)
                        onRegisterPeer(inviterId, action.inviterCallsign.ifBlank { inviterId }, "QR / NFC GROUP INVITE")
                        onKeyScanned(inviterId, action.inviterPublicKeyBase64)
                    }
                    if (prefs.loadMeshGroups().any { it.groupId == gid }) {
                        return Pair(
                            false,
                            AppStrings.tr(
                                state.appLanguage,
                                "You already have this group. Delete it first to join again from this code.",
                                "Έχετε ήδη αυτή την ομάδα. Διαγράψτε τη πρώτα για να μπείτε ξανά με αυτόν τον κωδικό."
                            )
                        )
                    }
                    val selfId = state.localNodeId
                    val mergedMembers = (action.memberIds + listOfNotNull(selfId, inviterId.takeIf { it.isNotBlank() })).distinct()
                    val mergedGroup = MeshGroup(
                        groupId = gid,
                        groupName = action.groupName.ifBlank { "Group $gid" },
                        memberIds = mergedMembers,
                        groupKeyBase64 = action.keyBase64,
                        keyEpoch = action.keyEpoch,
                        state = codeState(
                            selfId, mergedMembers, inviterId, action.inviterPublicKeyBase64, action.keyBase64,
                            action.groupName.ifBlank { "Group $gid" }
                        )
                    )
                    prefs.forgetLeftGroup(gid)
                    val updatedGroups = state.meshGroups.filterNot { it.groupId == gid } + mergedGroup
                    prefs.saveMeshGroups(updatedGroups)
                    onUpdateGroups(updatedGroups)
                    if (inviterId.isNotBlank()) onJoinedByCode(gid, inviterId)
                    onRefreshConversations()
                    Pair(true, "Joined E2EE group \"${mergedGroup.groupName}\"")
                }
            }
            is QrPairingAction.JoinWifiHotspot -> {
                val portalNote = if (action.portalUrl.isNotBlank()) " -> Portal ${action.portalUrl}" else ""
                Pair(true, "Hotspot QR decoded: SSID '${action.ssid}'$portalNote")
            }
            is QrPairingAction.JoinChannelKey -> {
                if (!TacticalE2eeManager.isValidChannelSecret(action.channelKey)) {
                    Pair(false, "Invalid channel key QR (must be 8+ chars or PMCK3: key).")
                } else {
                    if (action.channelName.isNotBlank()) {
                        onSetMeshChannel(action.channelName)
                    }
                    onSetMeshPassphrase(action.channelKey)
                    Pair(true, "Applied team channel key from QR.")
                }
            }
        }
    }
}
