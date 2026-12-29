// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel.controllers

import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.service.EncryptedBackupManager
import com.kostadinosk.pulsemesh.service.PulseMeshBackupPayload
import com.kostadinosk.pulsemesh.util.DevicePreferences
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState

/**
 * Cohesive controller extracted from MeshViewModel handling encrypted offline `.pmbackup`
 * export/import and Burn TTL preferences.
 */
class OfflineBackupController(
    private val prefs: DevicePreferences,
    private val securityController: SecurityController
) {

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
}
