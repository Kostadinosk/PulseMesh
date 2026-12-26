// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel.controllers

import com.kostadinosk.pulsemesh.crypto.SafetyNumberUtil
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.service.EncryptedBackupManager
import com.kostadinosk.pulsemesh.service.PulseMeshBackupPayload
import com.kostadinosk.pulsemesh.util.DevicePreferences
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState
import java.security.MessageDigest

/**
 * Cohesive controller extracted from MeshViewModel handling encrypted offline `.pmbackup`
 * export/import, 60-digit Safety Number computation, and Decoy PIN / Burn TTL preferences.
 */
class OfflineBackupController(
    private val prefs: DevicePreferences,
    private val securityController: SecurityController
) {

    fun computePeerSafetyNumber(state: MeshUiState, peerNodeId: String): String {
        val peerPub = state.conversations.firstOrNull { it.peerNodeId == peerNodeId }?.safetyFingerprint?.takeIf { it.isNotBlank() }
            ?: peerNodeId
        return SafetyNumberUtil.compute60DigitSafetyNumber(
            localNodeId = state.localNodeId,
            localPublicKey = state.ecPublicKey.ifBlank { state.localNodeId },
            peerNodeId = peerNodeId,
            peerPublicKey = peerPub
        )
    }

    fun exportEncryptedBackupEnvelope(state: MeshUiState, passphrase: String): Result<String> {
        return runCatching {
            val payload = PulseMeshBackupPayload(
                operatorCallsign = state.operatorCallsign,
                nodeId = state.localNodeId,
                claimedUsername = state.claimedUsername,
                ecPublicKey = prefs.ecPublicKey,
                ecPrivateKey = prefs.ecPrivateKey,
                iceMedicalInfo = listOf(
                    state.iceBloodType,
                    state.iceAllergies,
                    state.iceNotes,
                    state.iceEmergencyContact,
                    state.iceMedicalInfo
                ).filter { it.isNotBlank() }.joinToString(" • "),
                meshChannel = state.meshChannel
            )
            EncryptedBackupManager.exportEncryptedBackup(payload, passphrase)
        }
    }

    fun importEncryptedBackupPayload(envelope: String, passphrase: String): Result<PulseMeshBackupPayload> {
        return EncryptedBackupManager.importEncryptedBackup(envelope, passphrase).onSuccess { payload ->
            if (payload.operatorCallsign.isNotBlank()) prefs.operatorCallsign = payload.operatorCallsign
            if (payload.nodeId.isNotBlank()) prefs.nodeId = payload.nodeId
            // Until everything is set, the new key must not count as one of the account that was here before.
            val username = payload.claimedUsername.ifBlank { prefs.claimedUsername }
            prefs.claimedUsername = ""
            if (payload.ecPublicKey.isNotBlank() && payload.ecPrivateKey.isNotBlank()) {
                prefs.ecPublicKey = payload.ecPublicKey
                prefs.ecPrivateKey = payload.ecPrivateKey
                prefs.fingerprint = TacticalE2eeManager.deriveFingerprint(payload.ecPublicKey)
                prefs.rotateSignedPreKey()
                securityController.clearAllRatchetSessions()
            }
            prefs.claimedUsername = username
            prefs.noteLocalAccount()
            if (payload.iceMedicalInfo.isNotBlank()) prefs.iceNotes = payload.iceMedicalInfo
            if (payload.meshChannel.isNotBlank()) prefs.meshChannel = payload.meshChannel
        }
    }

    fun hashDecoyPin(cleanPin: String): String {
        val bytes = MessageDigest.getInstance("SHA-256")
            .digest("PULSEMESH_DECOY_V13:$cleanPin".toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun setDecoyPin(pin: String): Pair<Boolean, Boolean> {
        val clean = pin.trim()
        if (clean.isEmpty()) {
            prefs.decoyPinHash = ""
            return true to false
        }
        if (clean.length < 4) return false to (prefs.decoyPinHash.isNotBlank())
        prefs.decoyPinHash = hashDecoyPin(clean)
        return true to true
    }

    fun verifyDecoyPin(enteredPin: String): Boolean {
        val clean = enteredPin.trim()
        val stored = prefs.decoyPinHash
        if (clean.length < 4 || stored.isBlank()) return false
        return hashDecoyPin(clean) == stored
    }
}
