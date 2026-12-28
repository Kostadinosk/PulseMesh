// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel

import androidx.lifecycle.viewModelScope
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.model.*
import com.kostadinosk.pulsemesh.service.ConnectionDoctor
import com.kostadinosk.pulsemesh.viewmodel.controllers.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal fun MeshViewModel.claimOrRecoverUsernameImpl(
    rawUsername: String,
    pin: String,
    recoveryKeyInput: String,
    isRecoveryMode: Boolean,
    onResult: ((Boolean, String) -> Unit)?
) {
    val norm = TacticalE2eeManager.normalizeUsername(rawUsername)
    if (!TacticalE2eeManager.isValidUsername(norm)) {
        val err = say("Username must be 3–24 characters (letters, numbers, _ or -).", "Το username πρέπει να έχει 3 έως 24 χαρακτήρες (γράμματα, αριθμοί, _ ή -).")
        _uiState.update { it.copy(usernameAuthStatus = err, isReservingUsername = false) }
        onResult?.invoke(false, err)
        return
    }

    val cleanPin = pin.trim()
    val cleanRecovery = recoveryKeyInput.trim()

    // Sign Up strictly requires a strong passphrase (>= 12 chars, non-numeric; short PINs are restricted to local App Lock).
    // Log In allows legacy account secrets (for pre-PV3 migration) or a 128-bit PMRK-... Recovery Key.
    val hasValidSecret = if (isRecoveryMode) {
        TacticalE2eeManager.isValidLegacyAccountSecret(cleanPin)
    } else {
        TacticalE2eeManager.isValidVaultPassphrase(cleanPin)
    }
    val hasRecoveryKey = isRecoveryMode && cleanRecovery.isNotBlank()
    if (!hasValidSecret && !hasRecoveryKey) {
        val err = if (isRecoveryMode) {
            say("Enter your account passphrase (or legacy PIN / PMRK-... Recovery Key) to log in to @$norm.", "Εισαγάγετε τη φράση πρόσβασης (ή παλιό PIN / Κλειδί Ανάκτησης PMRK-...) για σύνδεση στο @$norm.")
        } else {
            say("Vault security requires a strong passphrase of at least 12 characters (short numeric PINs are only allowed for local App Lock).", "Για την ασφάλεια του θησαυροφυλακίου απαιτείται ισχυρή φράση πρόσβασης τουλάχιστον 12 χαρακτήρων (σύντομα αριθμητικά PIN μόνο για το κλείδωμα εφαρμογής).")
        }
        _uiState.update { it.copy(usernameAuthStatus = err, isReservingUsername = false) }
        onResult?.invoke(false, err)
        return
    }

    fun applyOfflineHold(record: com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord, recoveryKey: String) {
        val previousNodeId = _uiState.value.localNodeId.ifBlank { prefs.nodeId }
        prefs.claimedUsername = norm
        prefs.nodeId = record.nodeId
        prefs.noteLocalAccount()
        prefs.operatorCallsign = record.displayName
        prefs.accountSaltHex = record.saltHex
        prefs.accountPinHash = record.pinHash
        prefs.accountRecoveryKey = ""
        prefs.accountRecoveryHash = record.recoveryHash
        prefs.pendingUsernameHold = norm
        prefs.isUsernameOnHold = true
        prefs.saveUsernameClaim(record)

        val holdMsg = say("@$norm is on hold while you are offline. If it isn't taken when you get back online again, it's yours!", "Το @$norm κρατείται όσο είστε εκτός σύνδεσης. Αν δεν το έχει πάρει άλλος όταν συνδεθείτε, είναι δικό σας!")
        val prevNorm = normalizeId(previousNodeId)
        val newNorm = normalizeId(record.nodeId)
        if (prevNorm.isNotBlank() && prevNorm != newNorm) {
            peersBackingMap.remove(prevNorm)
        }
        _uiState.update { cur ->
            val updatedNodes = cur.nodes
                .filterNot { !it.isSelf && prevNorm.isNotBlank() && prevNorm != newNorm && normalizeId(it.id) == prevNorm }
                .map { n ->
                    if (n.isSelf) n.copy(id = record.nodeId, callsign = "${record.displayName} (Self)") else n
                }
            cur.copy(
                claimedUsername = norm,
                localNodeId = record.nodeId,
                operatorCallsign = record.displayName,
                hasAccountPin = true,
                accountRecoveryKey = recoveryKey,
                isUsernameOnHold = true,
                pendingUsernameHold = norm,
                nodes = updatedNodes,
                activePeerCount = updatedNodes.count { !it.isSelf },
                usernameAuthStatus = holdMsg,
                isReservingUsername = false,
                usernamePopupTitle = "USERNAME ON HOLD",
                usernamePopupMessage = say("$holdMsg Save your one-time Recovery Key: $recoveryKey", "$holdMsg Φυλάξτε το Κλειδί Ανάκτησης, εμφανίζεται μόνο μία φορά: $recoveryKey"),
                showUsernamePopup = true
            )
        }
        transitionLocalNodeIdentity(previousNodeId, record.nodeId, record.displayName)
        broadcastUsernameClaimOnMesh(record)
        refreshConversationsList()
        onResult?.invoke(true, holdMsg)
    }

    fun completeWithResolvedClaim(
        remoteClaim: com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord?,
        isOnlineReachable: Boolean
    ) {
        val localClaim = prefs.getUsernameClaim(norm)
        val existingClaim = when {
            localClaim != null && remoteClaim != null ->
                if (localClaim.claimedAt in 1 until remoteClaim.claimedAt) localClaim else remoteClaim
            else -> remoteClaim ?: localClaim
        }
        if (remoteClaim != null) {
            prefs.saveUsernameClaim(remoteClaim)
        }

        if (existingClaim != null && existingClaim.claimedAt > 0L) {
            if (!isRecoveryMode) {
                val err = say("Username @$norm is already reserved. Switch to Log In if this is your account, or choose another username.", "Το username @$norm είναι ήδη δεσμευμένο. Αν είναι δικός σας λογαριασμός επιλέξτε Σύνδεση, αλλιώς διαλέξτε άλλο.")
                _uiState.update { it.copy(usernameAuthStatus = err, isReservingUsername = false) }
                onResult?.invoke(false, err)
                return
            }

            val pinVaultDecrypted = if (existingClaim.pinVault.isNotBlank() && TacticalE2eeManager.isValidLegacyAccountSecret(cleanPin)) {
                TacticalE2eeManager.decryptAccountVault(norm, existingClaim.saltHex, cleanPin, existingClaim.pinVault)
            } else null
            val recoveryVaultDecrypted = if (existingClaim.recoveryVault.isNotBlank() && cleanRecovery.isNotBlank()) {
                TacticalE2eeManager.decryptAccountVault(
                    norm,
                    existingClaim.saltHex,
                    TacticalE2eeManager.normalizeRecoveryKey(cleanRecovery),
                    existingClaim.recoveryVault
                ) ?: TacticalE2eeManager.decryptAccountVault(
                    norm,
                    existingClaim.saltHex,
                    cleanRecovery.uppercase(),
                    existingClaim.recoveryVault
                )
            } else null

            val unlockedVault = pinVaultDecrypted ?: recoveryVaultDecrypted
            val pinMatches = pinVaultDecrypted != null || (
                existingClaim.pinHash.isNotBlank() &&
                    TacticalE2eeManager.isValidLegacyAccountSecret(cleanPin) &&
                    TacticalE2eeManager.hashAccountPin(norm, existingClaim.saltHex, cleanPin) == existingClaim.pinHash
                )
            val recoveryMatches = recoveryVaultDecrypted != null || (
                existingClaim.recoveryHash.isNotBlank() &&
                    cleanRecovery.isNotBlank() &&
                    TacticalE2eeManager.hashRecoveryKey(norm, cleanRecovery) == existingClaim.recoveryHash
                )

            if (!pinMatches && !recoveryMatches) {
                val err = say("Invalid password, PIN, or Recovery Key for @$norm.", "Λάθος κωδικός, PIN ή Κλειδί Ανάκτησης για το @$norm.")
                _uiState.update { it.copy(usernameAuthStatus = err, isReservingUsername = false) }
                onResult?.invoke(false, err)
                return
            }

            // Restore full E2EE EC keypair from decrypted vault if recovering on another device!
            if (unlockedVault != null) {
                val keypairChanged = unlockedVault.privateKeyBase64 != prefs.ecPrivateKey ||
                    unlockedVault.publicKeyBase64 != prefs.ecPublicKey
                // Until everything is set, the new key must not count as one of the account that was here before.
                prefs.claimedUsername = ""
                prefs.ecPrivateKey = unlockedVault.privateKeyBase64
                prefs.ecPublicKey = unlockedVault.publicKeyBase64
                prefs.fingerprint = TacticalE2eeManager.deriveFingerprint(unlockedVault.publicKeyBase64)
                if (keypairChanged) {
                    securityController.clearAllRatchetSessions()
                    prefs.rotateSignedPreKey()
                }
                if (unlockedVault.authToken.isNotBlank()) {
                    prefs.accountAuthToken = unlockedVault.authToken
                }
                if (unlockedVault.encryptionKeyEpoch > prefs.encryptionKeyEpoch) {
                    prefs.encryptionKeyEpoch = unlockedVault.encryptionKeyEpoch
                }
            }

            // Valid PIN or Recovery Key — recover account on this device!
            val previousNodeId = _uiState.value.localNodeId.ifBlank { prefs.nodeId }
            val displayCallsign = unlockedVault?.displayName?.ifBlank { existingClaim.displayName }
                ?: existingClaim.displayName.ifBlank { "@$norm" }
            prefs.claimedUsername = norm
            prefs.nodeId = existingClaim.nodeId
            prefs.noteLocalAccount()
            prefs.operatorCallsign = displayCallsign
            prefs.accountSaltHex = existingClaim.saltHex
            prefs.accountRecoveryKey = ""
            if (existingClaim.pinHash.isNotBlank()) prefs.accountPinHash = existingClaim.pinHash
            if (existingClaim.recoveryHash.isNotBlank()) prefs.accountRecoveryHash = existingClaim.recoveryHash
            val isStillHeld = !isOnlineReachable &&
                prefs.isUsernameOnHold &&
                prefs.pendingUsernameHold == norm
            if (isOnlineReachable) {
                prefs.isUsernameOnHold = false
                prefs.pendingUsernameHold = ""
            }
            val activePubKey = unlockedVault?.publicKeyBase64 ?: prefs.ecPublicKey
            val activeSpk = prefs.getActiveSignedPreKey()
            val signedUpdate = TacticalE2eeManager.signUsernameClaim(
                existingClaim.copy(
                    displayName = displayCallsign,
                    publicKeyBase64 = activePubKey,
                    spkId = activeSpk?.spkId.orEmpty(),
                    spkPublicKeyBase64 = activeSpk?.publicKeyBase64.orEmpty(),
                    spkSignatureBase64 = activeSpk?.signatureBase64.orEmpty()
                ),
                prefs.ecPrivateKey
            )
            prefs.saveUsernameClaim(signedUpdate)

            fun finalizeRecoveryUi(summary: MeshViewModel.RestoredBackupSummary?) {
                val migratedDetail = if (summary != null &&
                    (summary.restoredMessages > 0 || summary.restoredContacts > 0 || summary.restoredGroups > 0 || summary.restoredThreads > 0)
                ) {
                    say(" • Moved ${summary.restoredMessages} msgs, ${summary.restoredContacts} contacts, ${summary.restoredGroups} groups & settings", " • Μεταφέρθηκαν ${summary.restoredMessages} μηνύματα, ${summary.restoredContacts} επαφές, ${summary.restoredGroups} ομάδες και ρυθμίσεις")
                } else {
                    say(" • E2EE Keys & Settings Restored", " • Τα κλειδιά E2EE και οι ρυθμίσεις επαναφέρθηκαν")
                }
                val okMsg = say("Logged in as @$norm (${existingClaim.nodeId})$migratedDetail", "Συνδεθήκατε ως @$norm (${existingClaim.nodeId})$migratedDetail")
                val prevNorm = normalizeId(previousNodeId)
                val newNorm = normalizeId(existingClaim.nodeId)
                if (prevNorm.isNotBlank() && prevNorm != newNorm) {
                    peersBackingMap.remove(prevNorm)
                }
                _uiState.update { cur ->
                    val updatedNodes = cur.nodes
                        .filterNot { !it.isSelf && prevNorm.isNotBlank() && prevNorm != newNorm && normalizeId(it.id) == prevNorm }
                        .map { n ->
                            if (n.isSelf) n.copy(id = existingClaim.nodeId, callsign = "$displayCallsign (Self)") else n
                        }
                    cur.copy(
                        claimedUsername = norm,
                        localNodeId = existingClaim.nodeId,
                        operatorCallsign = displayCallsign,
                        ecPublicKey = prefs.ecPublicKey,
                        ecFingerprint = prefs.fingerprint,
                        encryptionKeyEpoch = prefs.encryptionKeyEpoch,
                        hasAccountPin = existingClaim.pinVault.isNotBlank() || existingClaim.pinHash.isNotBlank(),
                        accountRecoveryKey = "",
                        isUsernameOnHold = isStillHeld,
                        pendingUsernameHold = if (isStillHeld) norm else "",
                        nodes = updatedNodes,
                        activePeerCount = updatedNodes.count { !it.isSelf },
                        usernameAuthStatus = okMsg,
                        isReservingUsername = false,
                        usernamePopupTitle = "DEVICE MIGRATION COMPLETE",
                        usernamePopupMessage = okMsg,
                        showUsernamePopup = summary != null
                    )
                }
                transitionLocalNodeIdentity(previousNodeId, existingClaim.nodeId, displayCallsign)
                meshNetworkService.refreshUsernameInboxListener()
                broadcastUsernameClaimOnMesh(signedUpdate)
                refreshConversationsList()
                onResult?.invoke(true, okMsg)
            }

            if (isOnlineReachable) {
                if (!_uiState.value.isInternetEnabled) {
                    toggleInternetEnabled(true)
                }
                viewModelScope.launch {
                    val encryptedBackup = meshNetworkService.fetchAccountBackup(
                        username = norm,
                        authToken = prefs.accountAuthToken,
                        authVerifierHash = existingClaim.authVerifierHash,
                        publicKeyBase64 = activePubKey,
                        allowDirectLookup = true
                    )
                    val restoredSummary = if (!encryptedBackup.isNullOrBlank()) {
                        val decryptedJson = TacticalE2eeManager.decryptAccountBackup(
                            encryptedBackup = encryptedBackup,
                            privateKeyBase64 = prefs.ecPrivateKey,
                            saltHex = existingClaim.saltHex
                        )
                        if (!decryptedJson.isNullOrBlank()) {
                            restoreAccountSnapshotFromJson(decryptedJson)
                        } else null
                    } else null
                    meshNetworkService.publishUsernameClaimWithStatus(
                        signedUpdate,
                        isUpdate = true,
                        allowDirectLookup = true
                    )
                    finalizeRecoveryUi(restoredSummary)
                }
            } else {
                finalizeRecoveryUi(null)
            }
            return
        }

        // No existing claim found
        if (isRecoveryMode) {
            val err = if (isOnlineReachable) {
                say("No account found for @$norm. Switch to Sign Up to create it.", "Δεν βρέθηκε λογαριασμός @$norm. Επιλέξτε Εγγραφή για να τον δημιουργήσετε.")
            } else {
                say("Offline: No local account found for @$norm. Connect to internet to Log In, or switch to Sign Up to create it.", "Εκτός σύνδεσης: δεν υπάρχει τοπικός λογαριασμός @$norm. Συνδεθείτε στο internet για είσοδο ή επιλέξτε Εγγραφή.")
            }
            _uiState.update { it.copy(usernameAuthStatus = err, isReservingUsername = false) }
            onResult?.invoke(false, err)
            return
        }

        if (!TacticalE2eeManager.isValidVaultPassphrase(cleanPin)) {
            val err = say("Enter a strong passphrase of at least 12 characters (non-numeric) to protect @$norm.", "Εισαγάγετε ισχυρή φράση πρόσβασης τουλάχιστον 12 χαρακτήρων (όχι μόνο αριθμούς) για να προστατεύσετε το @$norm.")
            _uiState.update { it.copy(usernameAuthStatus = err, isReservingUsername = false) }
            onResult?.invoke(false, err)
            return
        }

        val saltHex = TacticalE2eeManager.generateAccountSaltHex()
        val pinHash = TacticalE2eeManager.hashAccountPin(norm, saltHex, cleanPin)
        val recoveryKey = TacticalE2eeManager.generateRecoveryKey()
        val recoveryHash = TacticalE2eeManager.hashRecoveryKey(norm, recoveryKey)
        val authToken = TacticalE2eeManager.generateAuthToken()
        val authVerifierHash = TacticalE2eeManager.hashAuthToken(authToken)
        val unlockProof = TacticalE2eeManager.deriveVaultUnlockProof(norm, cleanPin)
        val unlockVerifierHash = TacticalE2eeManager.hashVaultUnlockProof(unlockProof)
        val assignedNodeId = TacticalE2eeManager.deriveNodeIdFromCallsign(norm)
        val displayCallsign = _uiState.value.operatorCallsign
            .takeIf { it.isNotBlank() && !it.startsWith("User-") }
            ?: "@$norm"

        val vaultPayload = com.kostadinosk.pulsemesh.crypto.AccountVaultPayload(
            privateKeyBase64 = prefs.ecPrivateKey,
            publicKeyBase64 = prefs.ecPublicKey,
            nodeId = assignedNodeId,
            displayName = displayCallsign,
            authToken = authToken,
            recoveryKey = "",
            encryptionKeyEpoch = prefs.encryptionKeyEpoch
        )
        val pinVault = TacticalE2eeManager.encryptAccountVault(norm, saltHex, cleanPin, vaultPayload)
        val recoveryVault = TacticalE2eeManager.encryptAccountVault(
            norm,
            saltHex,
            TacticalE2eeManager.normalizeRecoveryKey(recoveryKey),
            vaultPayload
        )

        val activeSpk = prefs.getActiveSignedPreKey()
        val newClaim = TacticalE2eeManager.signUsernameClaim(
            com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord(
                username = norm,
                displayName = displayCallsign,
                nodeId = assignedNodeId,
                publicKeyBase64 = prefs.ecPublicKey,
                saltHex = saltHex,
                pinHash = pinHash,
                recoveryHash = recoveryHash,
                claimedAt = System.currentTimeMillis(),
                claimVersion = 3,
                pinVault = pinVault,
                recoveryVault = recoveryVault,
                authVerifierHash = authVerifierHash,
                unlockVerifierHash = unlockVerifierHash,
                spkId = activeSpk?.spkId.orEmpty(),
                spkPublicKeyBase64 = activeSpk?.publicKeyBase64.orEmpty(),
                spkSignatureBase64 = activeSpk?.signatureBase64.orEmpty()
            ),
            prefs.ecPrivateKey
        )
        val previousAuthToken = prefs.accountAuthToken

        // Nothing is kept on the phone when there is no connection: the name is only claimed on the relay.
        val refuseOffline = {
            prefs.accountAuthToken = previousAuthToken
            val msg = say("Offline. Try again later.", "Εκτός σύνδεσης. Δοκιμάστε αργότερα.")
            _uiState.update { it.copy(usernameAuthStatus = msg, isReservingUsername = false) }
            onResult?.invoke(false, msg)
        }
        if (!isOnlineReachable) {
            refuseOffline()
            return
        }
        prefs.accountAuthToken = authToken

        viewModelScope.launch {
            val publishRes = meshNetworkService.publishUsernameClaimWithStatus(
                newClaim,
                isUpdate = false,
                allowDirectLookup = true
            )
            if (publishRes.conflict) {
                val err = say("Username @$norm was just claimed by someone else. Enter PIN/Recovery Key or pick another.", "Το username @$norm μόλις το πήρε άλλος. Δώστε PIN ή Κλειδί Ανάκτησης, ή διαλέξτε άλλο.")
                _uiState.update { it.copy(usernameAuthStatus = err, isReservingUsername = false) }
                onResult?.invoke(false, err)
                return@launch
            }
            if (!publishRes.success) {
                refuseOffline()
                return@launch
            }

            val previousNodeId = _uiState.value.localNodeId.ifBlank { prefs.nodeId }
            prefs.claimedUsername = norm
            prefs.nodeId = assignedNodeId
            prefs.noteLocalAccount()
            prefs.operatorCallsign = displayCallsign
            prefs.accountSaltHex = saltHex
            prefs.accountPinHash = pinHash
            prefs.accountRecoveryKey = ""
            prefs.accountRecoveryHash = recoveryHash
            prefs.isUsernameOnHold = false
            prefs.pendingUsernameHold = ""
            prefs.lastUsernameClaimRefreshAt = System.currentTimeMillis()
            prefs.saveUsernameClaim(newClaim)
            if (!_uiState.value.isInternetEnabled) {
                toggleInternetEnabled(true)
            }

            val okMsg = say("Reserved @$norm ($assignedNodeId) with E2EE Vault. Save your Recovery Key!", "Δεσμεύτηκε το @$norm ($assignedNodeId) με θησαυροφυλάκιο E2EE. Φυλάξτε το Κλειδί Ανάκτησης!")
            val prevNorm = normalizeId(previousNodeId)
            val newNorm = normalizeId(assignedNodeId)
            if (prevNorm.isNotBlank() && prevNorm != newNorm) {
                peersBackingMap.remove(prevNorm)
            }
            _uiState.update { cur ->
                val updatedNodes = cur.nodes
                    .filterNot { !it.isSelf && prevNorm.isNotBlank() && prevNorm != newNorm && normalizeId(it.id) == prevNorm }
                    .map { n ->
                        if (n.isSelf) n.copy(id = assignedNodeId, callsign = "$displayCallsign (Self)") else n
                    }
                cur.copy(
                    claimedUsername = norm,
                    localNodeId = assignedNodeId,
                    operatorCallsign = displayCallsign,
                    hasAccountPin = true,
                    accountRecoveryKey = recoveryKey,
                    isUsernameOnHold = false,
                    pendingUsernameHold = "",
                    nodes = updatedNodes,
                    activePeerCount = updatedNodes.count { !it.isSelf },
                    usernameAuthStatus = okMsg,
                    isReservingUsername = false,
                    usernamePopupTitle = "USERNAME RESERVED!",
                    usernamePopupMessage = say("@$norm is now officially yours (ECDSA signed & PBKDF2-encrypted)! Save your Recovery Key: $recoveryKey", "Το @$norm είναι πλέον επίσημα δικό σας (υπογραφή ECDSA και κρυπτογράφηση PBKDF2)! Φυλάξτε το Κλειδί Ανάκτησης: $recoveryKey"),
                    showUsernamePopup = true
                )
            }
            transitionLocalNodeIdentity(previousNodeId, assignedNodeId, displayCallsign)
            meshNetworkService.refreshUsernameInboxListener()
            broadcastUsernameClaimOnMesh(newClaim)
            refreshConversationsList()
            scheduleAccountBackupSync(immediate = true)
            onResult?.invoke(true, okMsg)
        }
    }

    val canQueryOnline = _uiState.value.isInternetEnabled || hasValidatedOsInternet()
    if (!canQueryOnline) {
        completeWithResolvedClaim(remoteClaim = null, isOnlineReachable = false)
    } else {
        _uiState.update { it.copy(isReservingUsername = true, usernameAuthStatus = "Checking @$norm...") }
        viewModelScope.launch {
            val lookup = meshNetworkService.pollUsernameClaimWithStatus(norm, allowDirectLookup = true)
            val resolvedClaim = if (
                isRecoveryMode &&
                lookup.claim != null &&
                lookup.claim.pinVault.isBlank() &&
                lookup.claim.recoveryVault.isBlank()
            ) {
                val unlockSecret = if (cleanRecovery.isNotBlank()) {
                    TacticalE2eeManager.normalizeRecoveryKey(cleanRecovery)
                } else {
                    cleanPin
                }
                val proof = TacticalE2eeManager.deriveVaultUnlockProof(norm, unlockSecret)
                val legacyProof = TacticalE2eeManager.deriveLegacy100kVaultUnlockProof(norm, unlockSecret)
                meshNetworkService.fetchVaultWithUnlockProof(norm, unlockProof = proof, legacyUnlockProof = legacyProof) ?: lookup.claim
            } else {
                lookup.claim
            }
            completeWithResolvedClaim(remoteClaim = resolvedClaim, isOnlineReachable = lookup.reachable)
        }
    }
}

internal fun MeshViewModel.restoreAccountSnapshotFromJsonImpl(
    snapshotJson: String
) : MeshViewModel.RestoredBackupSummary {
    var restoredMsgs = 0
    var restoredThreads = 0
    var restoredContacts = 0
    var restoredGroups = 0

    runCatching {
        val root = org.json.JSONObject(snapshotJson)
        val backupIds = BackupIds(this, root)

        // 1. Settings & Preferences
        val settings = root.optJSONObject("settings")
        if (settings != null) {
            val restoredTheme = runCatching {
                com.kostadinosk.pulsemesh.util.AppTheme.valueOf(settings.optString("appTheme", prefs.appTheme.name))
            }.getOrDefault(prefs.appTheme)
            val restoredChannel = settings.optString("meshChannel", prefs.meshChannel)
                .ifBlank { prefs.meshChannel }
            val restoredPass = settings.optString("meshPassphrase", prefs.meshPassphrase)
                .ifBlank { prefs.meshPassphrase }
            val restoredSimple = settings.optBoolean("isSimpleMode", prefs.isSimpleMode)
            val restoredHotspotPopup = settings.optBoolean("isHotspotAutoPopupEnabled", prefs.isHotspotAutoPopupEnabled)
            val restoredCheckIn = settings.optInt("autoCheckInIntervalMin", prefs.autoCheckInIntervalMin)
            val restoredSpokenId = settings.optBoolean("isSpokenCallerIdEnabled", prefs.isSpokenCallerIdEnabled)
            val restoredLocMode = runCatching {
                LocationShareMode.valueOf(settings.optString("locationShareMode", prefs.locationShareMode.name))
            }.getOrDefault(prefs.locationShareMode)
            val restoredCoarse = settings.optBoolean("broadcastCoarseLocationInBle", prefs.broadcastCoarseLocationInBle)
            val restoredRelayUrl = settings.optString("usernameRelayUrl", "").trim()
            val restoredCursor = settings.optLong("lastUsernameInboxCursor", prefs.lastUsernameInboxCursor)
            val restoredEpoch = settings.optInt("encryptionKeyEpoch", prefs.encryptionKeyEpoch).coerceAtLeast(1)

            prefs.appTheme = restoredTheme
            prefs.meshChannel = restoredChannel
            prefs.meshPassphrase = restoredPass
            prefs.isSimpleMode = restoredSimple
            prefs.isHotspotAutoPopupEnabled = restoredHotspotPopup
            prefs.autoCheckInIntervalMin = restoredCheckIn
            prefs.isSpokenCallerIdEnabled = restoredSpokenId
            prefs.locationShareMode = restoredLocMode
            prefs.broadcastCoarseLocationInBle = restoredCoarse
            if (restoredRelayUrl.isNotBlank() && prefs.usernameRelayUrl.isBlank()) {
                prefs.usernameRelayUrl = restoredRelayUrl
            }
            if (restoredCursor > prefs.lastUsernameInboxCursor) {
                prefs.lastUsernameInboxCursor = restoredCursor
            }
            if (restoredEpoch > prefs.encryptionKeyEpoch) {
                prefs.encryptionKeyEpoch = restoredEpoch
            }

            _uiState.update { cur ->
                cur.copy(
                    appTheme = restoredTheme,
                    meshChannel = restoredChannel,
                    meshPassphrase = restoredPass,
                    isSimpleMode = restoredSimple,
                    isHotspotAutoPopupEnabled = restoredHotspotPopup,
                    autoCheckInIntervalMin = restoredCheckIn,
                    isSpokenCallerIdEnabled = restoredSpokenId,
                    locationShareMode = restoredLocMode,
                    broadcastCoarseLocationInBle = restoredLocMode == LocationShareMode.COARSE || restoredCoarse,
                    encryptionKeyEpoch = prefs.encryptionKeyEpoch,
                    usernameRelayUrl = prefs.usernameRelayUrl
                )
            }
        }

        // 2. Trusted Peer Public Keys (TOFU)
        backupIds.restoreContacts()

        // 3. Known @Username Contacts
        val claimsArr = root.optJSONArray("knownClaims")
        if (claimsArr != null) {
            for (i in 0 until claimsArr.length()) {
                val obj = claimsArr.optJSONObject(i) ?: continue
                val rec = com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord.fromJson(obj) ?: continue
                prefs.saveUsernameClaim(backupIds.claimHere(rec))
                if (rec.username != prefs.claimedUsername) {
                    restoredContacts++
                }
            }
        }

        // 4. Mesh Groups & AES-256 Keys
        val groupsArr = root.optJSONArray("groups")
        if (groupsArr != null) {
            val restoredList = mutableListOf<MeshGroup>()
            for (i in 0 until groupsArr.length()) {
                val obj = groupsArr.optJSONObject(i) ?: continue
                val gid = obj.optString("groupId").trim()
                val gname = obj.optString("groupName").trim()
                val members = obj.optString("memberIdsCsv")
                    .split(",")
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                    .map { backupIds.memberHere(it) }
                    .distinct()
                val gKey = obj.optString("groupKeyBase64", "").trim()
                if (gid.isNotBlank() && gname.isNotBlank()) {
                    restoredList.add(
                        MeshGroup(
                            groupId = gid,
                            groupName = gname,
                            memberIds = members,
                            createdAt = obj.optLong("createdAt", System.currentTimeMillis()),
                            groupKeyBase64 = gKey,
                            state = com.kostadinosk.pulsemesh.model.GroupState.fromJson(obj.optString("state")),
                            log = com.kostadinosk.pulsemesh.model.GroupLog.fromJson(obj.optJSONObject("log"))
                        )
                    )
                }
            }
            if (restoredList.isNotEmpty()) {
                restoreGroups(restoredList)
                restoredGroups = restoredList.size
            }
        }

        // 5. All Chat Threads & Messages
        val threadsObj = root.optJSONObject("threads")
        if (threadsObj != null) {
            val threadsMap = LinkedHashMap<String, List<MeshPacket>>()
            val tKeys = threadsObj.keys()
            while (tKeys.hasNext()) {
                val tid = tKeys.next()
                val list = entriesInBackup(root, tid)
                if (list.isNotEmpty()) {
                    threadsMap.merge(backupIds.threadHere(tid), list) { a, b -> a + b }
                    restoredThreads++
                }
            }
            if (threadsMap.isNotEmpty()) {
                restoredMsgs = persistentChatManager.importThreadsMap(threadsMap) { threadId, entry ->
                    entry.showsChatIsWithSomeone(threadId.removePrefix("dm_"))
                }
            }
        }
    }

    bindSavedContacts()
    refreshConversationsList()
    return MeshViewModel.RestoredBackupSummary(
        restoredMessages = restoredMsgs,
        restoredThreads = restoredThreads,
        restoredContacts = restoredContacts,
        restoredGroups = restoredGroups
    )
}

internal fun MeshViewModel.syncPendingUsernameHoldIfOnlineImpl(
    onComplete: ((Boolean, String) -> Unit)?
) {
    val heldName = prefs.pendingUsernameHold
    if (!prefs.isUsernameOnHold || heldName.isBlank() || !_uiState.value.isInternetEnabled) return
    if (isSyncingUsernameHold) return
    isSyncingUsernameHold = true

    viewModelScope.launch {
        try {
            val lookup = meshNetworkService.pollUsernameClaimWithStatus(heldName)
            if (!lookup.reachable) {
                return@launch
            }

            val remoteClaim = lookup.claim
            val myAuthHash = prefs.accountAuthToken.takeIf { it.isNotBlank() }?.let {
                TacticalE2eeManager.hashAuthToken(it)
            }.orEmpty()
            val takenBySomeoneElse = remoteClaim != null &&
                remoteClaim.publicKeyBase64 != prefs.ecPublicKey &&
                (myAuthHash.isBlank() || remoteClaim.authVerifierHash != myAuthHash) &&
                (prefs.accountPinHash.isBlank() || remoteClaim.pinHash != prefs.accountPinHash) &&
                (prefs.accountRecoveryHash.isBlank() || remoteClaim.recoveryHash != prefs.accountRecoveryHash)

            fun releaseTakenHold(ownerRecord: com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord?) {
                if (ownerRecord != null) prefs.saveUsernameClaim(ownerRecord)
                prefs.isUsernameOnHold = false
                prefs.pendingUsernameHold = ""
                prefs.claimedUsername = ""
                prefs.forgetLocalAccount(heldName)
                prefs.accountSaltHex = ""
                prefs.accountPinHash = ""
                prefs.accountRecoveryKey = ""
                prefs.accountRecoveryHash = ""
                prefs.accountAuthToken = ""

                val takenMsg = say("@$heldName was already taken by another user while you were offline. Please choose a different username.", "Το @$heldName το πήρε άλλος χρήστης όσο ήσασταν εκτός σύνδεσης. Διαλέξτε άλλο username.")
                _uiState.update {
                    it.copy(
                        claimedUsername = "",
                        accountRecoveryKey = "",
                        hasAccountPin = false,
                        isUsernameOnHold = false,
                        pendingUsernameHold = "",
                        usernameAuthStatus = takenMsg,
                        usernamePopupTitle = "USERNAME ALREADY TAKEN",
                        usernamePopupMessage = takenMsg,
                        showUsernamePopup = true
                    )
                }
                refreshConversationsList()
                onComplete?.invoke(false, takenMsg)
            }

            if (takenBySomeoneElse) {
                releaseTakenHold(remoteClaim)
                return@launch
            }

            val heldRecord = prefs.getUsernameClaim(heldName) ?: run {
                val authTok = prefs.accountAuthToken.ifBlank { TacticalE2eeManager.generateAuthToken() }
                prefs.accountAuthToken = authTok
                TacticalE2eeManager.signUsernameClaim(
                    com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord(
                        username = heldName,
                        displayName = _uiState.value.operatorCallsign.ifBlank { "@$heldName" },
                        nodeId = _uiState.value.localNodeId,
                        publicKeyBase64 = prefs.ecPublicKey,
                        saltHex = prefs.accountSaltHex,
                        pinHash = prefs.accountPinHash,
                        recoveryHash = prefs.accountRecoveryHash,
                        claimedAt = System.currentTimeMillis(),
                        claimVersion = 2,
                        authVerifierHash = TacticalE2eeManager.hashAuthToken(authTok)
                    ),
                    prefs.ecPrivateKey
                )
            }
            val publishRes = meshNetworkService.publishUsernameClaimWithStatus(heldRecord, isUpdate = false)
            if (publishRes.conflict) {
                val winner = meshNetworkService.pollUsernameClaimWithStatus(heldName).claim
                releaseTakenHold(winner)
                return@launch
            }
            if (publishRes.success) {
                prefs.isUsernameOnHold = false
                prefs.pendingUsernameHold = ""
                prefs.lastUsernameClaimRefreshAt = System.currentTimeMillis()
                prefs.saveUsernameClaim(heldRecord)
                val okMsg = say("@$heldName was not taken and is now officially yours!", "Το @$heldName δεν το πήρε κανείς και είναι πλέον επίσημα δικό σας!")
                _uiState.update {
                    it.copy(
                        isUsernameOnHold = false,
                        pendingUsernameHold = "",
                        usernameAuthStatus = okMsg,
                        usernamePopupTitle = "USERNAME CONFIRMED!",
                        usernamePopupMessage = okMsg,
                        showUsernamePopup = true
                    )
                }
                meshNetworkService.refreshUsernameInboxListener()
                broadcastUsernameClaimOnMesh(heldRecord)
                refreshConversationsList()
                scheduleAccountBackupSync(immediate = true)
                onComplete?.invoke(true, okMsg)
            }
        } finally {
            isSyncingUsernameHold = false
        }
    }
}

internal fun MeshViewModel.connectByUsernameImpl(
    rawFriendUsername: String,
    onResult: ((Boolean, String) -> Unit)?
) {
    val normFriend = TacticalE2eeManager.normalizeUsername(rawFriendUsername)
    if (!TacticalE2eeManager.isValidUsername(normFriend)) {
        val err = say("Enter a valid username (3–24 characters).", "Εισαγάγετε έγκυρο username (3 έως 24 χαρακτήρες).")
        _uiState.update { it.copy(usernameConnectStatus = err, isConnectingByUsername = false) }
        onResult?.invoke(false, err)
        return
    }
    val selfNorm = TacticalE2eeManager.normalizeUsername(_uiState.value.claimedUsername)
    if (selfNorm.isNotBlank() && normFriend == selfNorm) {
        val err = say("That is your own username.", "Αυτό είναι το δικό σας username.")
        _uiState.update { it.copy(usernameConnectStatus = err, isConnectingByUsername = false) }
        onResult?.invoke(false, err)
        return
    }

    val canQueryOnline = _uiState.value.isInternetEnabled || hasValidatedOsInternet()
    // Broadcast USERNAME_LOOKUP over BLE/Wi-Fi mesh so nearby/multi-hop peers can reply off-grid
    val lookupPkt = com.kostadinosk.pulsemesh.service.WireMeshPacket(
        packetId = "ulook_${normFriend}_${System.currentTimeMillis() and 0xFFFF}",
        srcNodeId = _uiState.value.localNodeId,
        srcCallsign = _uiState.value.operatorCallsign,
        dstNodeId = "BROADCAST",
        type = "USERNAME_LOOKUP",
        payload = normFriend,
        ttl = 5,
        hops = 0,
        senderPubKey = prefs.ecPublicKey,
        srcUsername = _uiState.value.claimedUsername
    )
    sendMeshPacket(lookupPkt)

    fun finishConnect(remoteClaim: com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord?) {
        val localClaim = prefs.getUsernameClaim(normFriend)
            ?: prefs.getAllKnownUsernameClaims().firstOrNull {
                TacticalE2eeManager.normalizeUsername(it.username) == normFriend
            }
        val resolvedClaim = remoteClaim ?: localClaim
        val matchedPeer = peersBackingMap.values.firstOrNull {
            TacticalE2eeManager.normalizeUsername(it.callsign) == normFriend
        }
        val friendNodeId = resolvedClaim?.nodeId
            ?: matchedPeer?.id?.let { fullIdOf(it) }
            ?: TacticalE2eeManager.deriveNodeIdFromCallsign(normFriend)
        val friendDisplay = resolvedClaim?.displayName?.ifBlank { "@$normFriend" }
            ?: matchedPeer?.callsign
            ?: "@$normFriend"
        val friendPubKey = resolvedClaim?.publicKeyBase64?.ifBlank { null }
            ?: matchedPeer?.publicKeyBase64.orEmpty()

        val isSaved = if (resolvedClaim != null) {
            prefs.saveUsernameClaim(resolvedClaim)
        } else {
            prefs.saveUsernameClaim(
                com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord(
                    username = normFriend,
                    displayName = friendDisplay,
                    nodeId = friendNodeId,
                    publicKeyBase64 = friendPubKey,
                    saltHex = "",
                    pinHash = "",
                    recoveryHash = "",
                    claimedAt = 0L
                )
            )
        }
        if (!isSaved) {
            val err = say("The key registered for @$normFriend is not the one saved for this contact. Nothing was changed.", "Το κλειδί που είναι καταχωρισμένο για το @$normFriend δεν είναι αυτό που έχετε αποθηκεύσει για αυτή την επαφή. Δεν άλλαξε τίποτα.")
            _uiState.update { it.copy(usernameConnectStatus = err, isConnectingByUsername = false) }
            refreshConversationsList()
            onResult?.invoke(false, err)
            return
        }
        if (resolvedClaim != null && canQueryOnline && !_uiState.value.isInternetEnabled) {
            toggleInternetEnabled(true)
        }

        val threadId = "dm_" + prefs.peerIds.uiIdOf(friendNodeId)
        val statusMsg = if (_uiState.value.isInternetEnabled || canQueryOnline) {
            if (resolvedClaim != null) {
                say("Connected to @$normFriend ($friendNodeId) via Global Relay.", "Συνδεθήκατε με @$normFriend ($friendNodeId) μέσω του παγκόσμιου αναμεταδότη.")
            } else {
                say("DM thread ready for @$normFriend ($friendNodeId). Messages route via their personal inbox.", "Η συνομιλία με @$normFriend ($friendNodeId) είναι έτοιμη. Τα μηνύματα περνούν από τα προσωπικά του εισερχόμενα.")
            }
        } else if (matchedPeer != null) {
            say("Connected to @$normFriend ($friendNodeId) over local mesh.", "Συνδεθήκατε με @$normFriend ($friendNodeId) μέσω του τοπικού mesh.")
        } else {
            say("DM thread ready for @$normFriend ($friendNodeId). Enable Hybrid Internet to reach distant friends outside BLE range.", "Η συνομιλία με @$normFriend ($friendNodeId) είναι έτοιμη. Ενεργοποιήστε το Hybrid Internet για φίλους εκτός εμβέλειας BLE.")
        }

        _uiState.update {
            it.copy(
                isConnectingByUsername = false,
                usernameConnectStatus = statusMsg,
                selectedTabIndex = 1
            )
        }
        refreshConversationsList()
        selectThread(threadId)
        scheduleAccountBackupSync()
        triggerHaptic(45)
        onResult?.invoke(true, statusMsg)
    }

    if (!canQueryOnline) {
        finishConnect(null)
    } else {
        _uiState.update { it.copy(isConnectingByUsername = true, usernameConnectStatus = say("Looking up @$normFriend...", "Αναζήτηση @$normFriend...")) }
        viewModelScope.launch {
            val remote = meshNetworkService.pollUsernameClaim(normFriend, allowDirectLookup = true)
            finishConnect(remote)
        }
    }
}

/** Builds the backup in at most [maxJsonChars] characters, if contacts, groups and settings leave room for that. */
internal fun MeshViewModel.buildAccountSnapshot(maxJsonChars: Int): AccountSnapshot {
    val state = _uiState.value
    val root = org.json.JSONObject()
    root.put("v", 1)
    root.put("exportedAt", System.currentTimeMillis())

    val settingsObj = org.json.JSONObject().apply {
        put("appTheme", prefs.appTheme.name)
        put("meshChannel", prefs.meshChannel)
        put("meshPassphrase", prefs.meshPassphrase)
        put("isSimpleMode", prefs.isSimpleMode)
        put("isHotspotAutoPopupEnabled", prefs.isHotspotAutoPopupEnabled)
        put("autoCheckInIntervalMin", prefs.autoCheckInIntervalMin)
        put("isSpokenCallerIdEnabled", prefs.isSpokenCallerIdEnabled)
        put("locationShareMode", prefs.locationShareMode.name)
        put("broadcastCoarseLocationInBle", prefs.broadcastCoarseLocationInBle)
        put("internetGatewayBridgeEnabled", prefs.internetGatewayBridgeEnabled)
        put("usernameRelayUrl", prefs.usernameRelayUrl)
        put("lastUsernameInboxCursor", prefs.lastUsernameInboxCursor)
        put("encryptionKeyEpoch", prefs.encryptionKeyEpoch)
        put("operatorCallsign", state.operatorCallsign)
    }
    root.put("settings", settingsObj)

    val claimsArr = org.json.JSONArray()
    for (claim in prefs.getAllKnownUsernameClaims()) {
        claimsArr.put(claim.toPublicWireJson())
    }
    root.put("knownClaims", claimsArr)

    val peerKeysObj = org.json.JSONObject()
    for ((id, pubKey) in prefs.getAllPeerPublicKeys()) {
        peerKeysObj.put(id, pubKey)
    }
    root.put("peerPublicKeys", peerKeysObj)
    root.put("shortIdOwners", org.json.JSONObject(prefs.peerIds.owners()))

    val groupsArr = org.json.JSONArray()
    for (grp in prefs.loadMeshGroups()) {
        groupsArr.put(
            org.json.JSONObject().apply {
                put("groupId", grp.groupId)
                put("groupName", grp.groupName)
                put("memberIdsCsv", grp.memberIds.joinToString(","))
                put("createdAt", grp.createdAt)
                if (grp.groupKeyBase64.isNotBlank()) put("groupKeyBase64", grp.groupKeyBase64)
                grp.state?.let { put("state", it.toJson().toString()) }
                put("log", grp.log.toJson())
            }
        )
    }
    root.put("groups", groupsArr)

    root.put("threads", org.json.JSONObject())
    val threads = threadsForBackup(maxJsonChars - root.toString().length)
    root.put("threads", threads.json)
    return AccountSnapshot(root.toString(), threads.leftOut, threads.mediaLeftOut)
}

internal fun MeshViewModel.deleteAllAccountInformationImpl(
    targetUsername: String,
    pinInput: String,
    recoveryKeyInput: String
) : Pair<Boolean, String> {
    val state = _uiState.value
    val activeUser = TacticalE2eeManager.normalizeUsername(state.claimedUsername)
    val normTarget = TacticalE2eeManager.normalizeUsername(targetUsername)
    val effectiveUser = normTarget.ifBlank { activeUser }

    val isLoggedInToTarget = activeUser.isNotBlank() && (normTarget.isBlank() || normTarget == activeUser)

    val matchingClaim = if (effectiveUser.isNotBlank()) {
        prefs.getAllKnownUsernameClaims().firstOrNull {
            TacticalE2eeManager.normalizeUsername(it.username) == effectiveUser
        }
    } else null

    if (!isLoggedInToTarget) {
        if (effectiveUser.isBlank()) {
            return Pair(false, say("Sign in to an account first, or enter a @username with BOTH its PIN and Recovery Key.", "Συνδεθείτε πρώτα σε λογαριασμό ή δώστε @username ΚΑΙ με το PIN ΚΑΙ με το Κλειδί Ανάκτησης."))
        }
        val cleanPin = pinInput.trim()
        val cleanRecovery = recoveryKeyInput.trim()
        if (cleanPin.isBlank() || cleanRecovery.isBlank()) {
            return Pair(false, say("Authentication required: provide BOTH the PIN and Recovery Key for @$effectiveUser (or sign in first).", "Απαιτείται πιστοποίηση: δώστε ΚΑΙ το PIN ΚΑΙ το Κλειδί Ανάκτησης του @$effectiveUser (ή συνδεθείτε πρώτα)."))
        }
        if (matchingClaim == null) {
            return Pair(false, say("No local credentials found for @$effectiveUser to verify PIN + Recovery Key.", "Δεν υπάρχουν τοπικά στοιχεία του @$effectiveUser για έλεγχο PIN και Κλειδιού Ανάκτησης."))
        }
        val salt = matchingClaim.saltHex.ifBlank { prefs.accountSaltHex }
        val pinVaultOk = matchingClaim.pinVault.isNotBlank() &&
            TacticalE2eeManager.decryptAccountVault(effectiveUser, salt, cleanPin, matchingClaim.pinVault) != null
        val pinHashOk = matchingClaim.pinHash.isNotBlank() &&
            TacticalE2eeManager.isValidLegacyAccountSecret(cleanPin) &&
            TacticalE2eeManager.hashAccountPin(effectiveUser, salt, cleanPin) == matchingClaim.pinHash
        val pinValid = pinVaultOk || pinHashOk

        val recoveryVaultOk = matchingClaim.recoveryVault.isNotBlank() && (
            TacticalE2eeManager.decryptAccountVault(
                effectiveUser,
                salt,
                TacticalE2eeManager.normalizeRecoveryKey(cleanRecovery),
                matchingClaim.recoveryVault
            ) != null ||
                TacticalE2eeManager.decryptAccountVault(
                    effectiveUser,
                    salt,
                    cleanRecovery.uppercase(),
                    matchingClaim.recoveryVault
                ) != null
            )
        val recoveryHashOk = matchingClaim.recoveryHash.isNotBlank() &&
            TacticalE2eeManager.hashRecoveryKey(effectiveUser, cleanRecovery) == matchingClaim.recoveryHash
        val recoveryValid = recoveryVaultOk || recoveryHashOk

        if (!pinValid || !recoveryValid) {
            val reason = when {
                !pinValid && !recoveryValid -> say("Both PIN and Recovery Key are invalid for @$effectiveUser.", "Το PIN και το Κλειδί Ανάκτησης του @$effectiveUser είναι και τα δύο λάθος.")
                !pinValid -> say("Invalid PIN for @$effectiveUser (BOTH PIN and Recovery Key must match).", "Λάθος PIN για το @$effectiveUser (πρέπει να ταιριάζουν ΚΑΙ το PIN ΚΑΙ το Κλειδί Ανάκτησης).")
                else -> say("Invalid Recovery Key for @$effectiveUser (BOTH PIN and Recovery Key must match).", "Λάθος Κλειδί Ανάκτησης για το @$effectiveUser (πρέπει να ταιριάζουν ΚΑΙ το PIN ΚΑΙ το Κλειδί Ανάκτησης).")
            }
            return Pair(false, say("Deletion denied: $reason", "Η διαγραφή απορρίφθηκε: $reason"))
        }
    }

    // Who is not logged in has shown the PIN and the recovery key, so this claim and its vault are the account's.
    val claimIds = if (isLoggedInToTarget || matchingClaim == null) emptySet() else {
        val vault = TacticalE2eeManager.decryptAccountVault(
            effectiveUser, matchingClaim.saltHex.ifBlank { prefs.accountSaltHex }, pinInput.trim(), matchingClaim.pinVault
        )
        val keys = listOfNotNull(matchingClaim.publicKeyBase64, vault?.publicKeyBase64).filter { TacticalE2eeManager.isValidEcPublicKeyBase64(it) }
        setOfNotNull(matchingClaim.nodeId, vault?.nodeId) + keys.map { TacticalE2eeManager.derive64BitNodeId(it) }
    }

    val authTokenBeforeDelete = prefs.accountAuthToken
    val privKeyBeforeDelete = prefs.ecPrivateKey
    val erased = deleteMessagesOfAccount(effectiveUser, claimIds, isOwn = isLoggedInToTarget)
    val deletedActive = prefs.deleteAccountInformation(effectiveUser)

    // Also delete from our Cloudflare Workers + D1 username registry when online
    if (effectiveUser.isNotBlank() && (authTokenBeforeDelete.isNotBlank() || privKeyBeforeDelete.isNotBlank())) {
        viewModelScope.launch(Dispatchers.IO) {
            meshNetworkService.deleteUsernameFromRelay(
                username = effectiveUser,
                authToken = authTokenBeforeDelete,
                privateKeyBase64 = privKeyBeforeDelete,
                allowDirectLookup = true
            )
        }
    }

    if (deletedActive) {
        dtnController.wipeAll()
        securityController.clearAllRatchetSessions()
        securityController.forgetOpenedFirstMessages()
        pulseMeshWebServer.forgetGuests()
        peerIdentity.clearGroups()
        peersBackingMap.entries.removeIf { (_, node) ->
            erased.isContact(node.id) || namesAccount(node.callsign, effectiveUser)
        }
        _uiState.update { cur ->
            cur.copy(
                localNodeId = prefs.nodeId,
                operatorCallsign = prefs.operatorCallsign,
                ecPublicKey = prefs.ecPublicKey,
                ecFingerprint = prefs.fingerprint,
                claimedUsername = "",
                accountRecoveryKey = "",
                hasAccountPin = false,
                isUsernameOnHold = false,
                pendingUsernameHold = "",
                usernameAuthStatus = say("Account data permanently erased", "Τα δεδομένα του λογαριασμού διαγράφηκαν οριστικά"),
                pendingDtnCount = 0,
                breadcrumbs = emptyList(),
                meshGroups = emptyList(),
                groupRequests = emptyList(),
                selectedThreadId = null
            )
        }
    } else {
        peersBackingMap.entries.removeIf { (_, node) ->
            erased.isContact(node.id) || namesAccount(node.callsign, effectiveUser)
        }
    }
    refreshConversationsList()
    triggerHaptic(80)
    return erased.result(state.appLanguage, effectiveUser).also { (_, message) ->
        if (deletedActive && erased.isOtherUserKnown) _uiState.update { it.copy(usernameAuthStatus = message) }
    }
}

internal fun MeshViewModel.upgradeAccountVaultPassphraseImpl(
    newPassphrase: String,
    onResult: (Boolean, String) -> Unit
) {
    val cleanPass = newPassphrase.trim()
    if (!TacticalE2eeManager.isValidVaultPassphrase(cleanPass)) {
        onResult(false, say("Passphrase must be at least 12 characters, non-numeric, and not a common password.", "Η φράση πρόσβασης πρέπει να έχει τουλάχιστον 12 χαρακτήρες, όχι μόνο αριθμούς, και να μην είναι συνηθισμένος κωδικός."))
        return
    }
    val username = TacticalE2eeManager.normalizeUsername(prefs.claimedUsername)
    if (username.length < 3) {
        onResult(false, say("No claimed @username found on this device.", "Δεν υπάρχει δεσμευμένο @username σε αυτή τη συσκευή."))
        return
    }
    val privKey = prefs.ecPrivateKey
    val pubKey = prefs.ecPublicKey
    if (!TacticalE2eeManager.isValidEcPrivateKeyBase64(privKey) || !TacticalE2eeManager.isValidEcPublicKeyBase64(pubKey)) {
        onResult(false, say("Local EC identity keypair unavailable.", "Το τοπικό ζεύγος κλειδιών ταυτότητας EC δεν είναι διαθέσιμο."))
        return
    }
    val existingClaim = prefs.getUsernameClaim(username)
    val saltHex = existingClaim?.saltHex?.takeIf { it.length >= 16 } ?: TacticalE2eeManager.generateAccountSaltHex()
    val authToken = prefs.accountAuthToken
    val recoveryKey = prefs.accountRecoveryKey.ifBlank { TacticalE2eeManager.generateRecoveryKey() }
    val nodeId = prefs.nodeId
    val displayName = prefs.operatorCallsign.ifBlank { "@$username" }
    val claimedAt = existingClaim?.claimedAt?.takeIf { it > 0L } ?: System.currentTimeMillis()

    val payload = com.kostadinosk.pulsemesh.crypto.AccountVaultPayload(
        privateKeyBase64 = privKey,
        publicKeyBase64 = pubKey,
        nodeId = nodeId,
        displayName = displayName,
        authToken = authToken,
        recoveryKey = recoveryKey,
        encryptionKeyEpoch = prefs.encryptionKeyEpoch
    )
    val newPinVault = TacticalE2eeManager.encryptAccountVault(username, saltHex, cleanPass, payload)
    val newRecoveryVault = TacticalE2eeManager.encryptAccountVault(
        username,
        saltHex,
        TacticalE2eeManager.normalizeRecoveryKey(recoveryKey),
        payload
    )
    val newUnlockProof = TacticalE2eeManager.deriveVaultUnlockProof(username, cleanPass)
    val newUnlockVerifierHash = TacticalE2eeManager.hashVaultUnlockProof(newUnlockProof)
    val claimSig = TacticalE2eeManager.signMessageWithEcKey(
        privKey,
        "PM_CLAIM_V2|$username|$nodeId|$pubKey|$claimedAt"
    )

    viewModelScope.launch(Dispatchers.IO) {
        var relayMsg = ""
        if (authToken.isNotBlank() && prefs.usernameRelayUrl.startsWith("http")) {
            runCatching {
                val endpoint = "${prefs.usernameRelayUrl.trimEnd('/')}/v1/users/$username"
                val conn = com.kostadinosk.pulsemesh.util.NetworkGuard.openHttp(java.net.URL(endpoint)).apply {
                    requestMethod = "PUT"
                    connectTimeout = 6_000
                    readTimeout = 6_000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("X-PulseMesh-Auth", authToken)
                }
                val bodyJson = org.json.JSONObject().apply {
                    put("nodeId", nodeId)
                    put("displayName", displayName)
                    put("publicKeyBase64", pubKey)
                    put("pinVault", newPinVault)
                    put("recoveryVault", newRecoveryVault)
                    put("unlockVerifierHash", newUnlockVerifierHash)
                    put("sig", claimSig)
                }.toString()
                conn.outputStream.use { it.write(bodyJson.toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                conn.disconnect()
                if (code !in 200..299) {
                    relayMsg = say(" (relay returned HTTP $code; saved locally)", " (ο αναμεταδότης απάντησε HTTP $code, αποθηκεύτηκε τοπικά)")
                }
            }.onFailure {
                relayMsg = say(" (offline; saved locally)", " (εκτός σύνδεσης, αποθηκεύτηκε τοπικά)")
            }
        }

        prefs.saveUsernameClaim(
            com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord(
                username = username,
                displayName = displayName,
                nodeId = nodeId,
                publicKeyBase64 = pubKey,
                saltHex = saltHex,
                claimedAt = claimedAt,
                claimVersion = 3,
                pinVault = newPinVault,
                recoveryVault = newRecoveryVault,
                authVerifierHash = existingClaim?.authVerifierHash.orEmpty(),
                unlockVerifierHash = newUnlockVerifierHash,
                signatureBase64 = claimSig
            )
        )
        prefs.vaultPassphraseV3Upgraded = true
        _uiState.update { it.copy(showVaultPassphraseUpgradePrompt = false) }
        withContext(Dispatchers.Main) {
            onResult(true, say("Account vault upgraded to 12+ char PV3 passphrase$relayMsg.", "Το θησαυροφυλάκιο αναβαθμίστηκε σε φράση PV3 12+ χαρακτήρων$relayMsg."))
        }
    }
}

internal fun MeshViewModel.setUsernameRelayUrlImpl(
    rawUrl: String,
    onResult: ((Boolean, String) -> Unit)?
) {
    val clean = rawUrl.trim().trimEnd('/')
    if (clean.isNotBlank() && !com.kostadinosk.pulsemesh.util.DevicePreferences.isDefaultRelayUrl(clean)) {
        val err = say("Only the PulseMesh relay is supported. Self-hosted relays were removed in 2.3.0.", "Υποστηρίζεται μόνο ο αναμεταδότης PulseMesh. Οι δικοί σας αναμεταδότες καταργήθηκαν στην 2.3.0.")
        _uiState.update { it.copy(usernameRelayTestStatus = err) }
        onResult?.invoke(false, err)
        return
    }
    prefs.usernameRelayUrl = clean
    prefs.lastUsernameInboxCursor = 0L
    ConnectionDoctor.updateRelayState(
        internetEnabled = _uiState.value.isInternetEnabled,
        relayConfigured = clean.isNotBlank(),
        relayHost = if (clean.isNotBlank()) runCatching { java.net.URI(clean).host ?: clean }.getOrDefault(clean) else ""
    )
    _uiState.update {
        it.copy(
            usernameRelayUrl = clean,
            usernameRelayTestStatus = if (clean.isBlank()) {
                say("Internet relay: not configured (off-grid BLE/Wi-Fi mesh remains active)", "Αναμεταδότης internet: δεν έχει ρυθμιστεί (το mesh BLE/Wi-Fi συνεχίζει να λειτουργεί)")
            } else {
                "Testing $clean..."
            }
        )
    }
    meshNetworkService.refreshInternetState()
    if (clean.isBlank()) {
        onResult?.invoke(true, say("Internet relay cleared (not configured)", "Ο αναμεταδότης internet αφαιρέθηκε (δεν έχει ρυθμιστεί)"))
        return
    }
    if (!_uiState.value.isInternetEnabled) {
        val msg = say("Saved Cloudflare Relay URL. Enable Hybrid Internet to connect.", "Η διεύθυνση του αναμεταδότη Cloudflare αποθηκεύτηκε. Ενεργοποιήστε το Hybrid Internet για σύνδεση.")
        _uiState.update { it.copy(usernameRelayTestStatus = msg) }
        onResult?.invoke(true, msg)
        return
    }
    viewModelScope.launch {
        val (ok, msg) = meshNetworkService.testUsernameRelayHealth(clean)
        _uiState.update { it.copy(usernameRelayTestStatus = msg) }
        if (ok) {
            if (prefs.isUsernameOnHold) {
                syncPendingUsernameHoldIfOnline()
            } else {
                val currentName = prefs.claimedUsername
                val localClaim = prefs.getUsernameClaim(currentName)
                if (currentName.isNotBlank() && localClaim != null) {
                    val lookup = meshNetworkService.pollUsernameClaimWithStatus(currentName)
                    if (lookup.reachable && lookup.claim == null) {
                        meshNetworkService.publishUsernameClaimWithStatus(localClaim, isUpdate = false)
                    }
                }
            }
        }
        onResult?.invoke(ok, msg)
    }
}

/**
 * Whether [rawUsername] is free on the PulseMesh relay: true = free, false = taken, null = could not
 * tell (offline, relay unreachable, or the name is not valid yet).
 */
internal suspend fun MeshViewModel.checkUsernameAvailabilityImpl(rawUsername: String): Boolean? {
    val name = com.kostadinosk.pulsemesh.mesh.UsernameRules.normalize(rawUsername)
    if (com.kostadinosk.pulsemesh.mesh.UsernameRules.problem(name) != null) return null
    val res = meshNetworkService.pollUsernameClaimWithStatus(name, allowDirectLookup = true)
    return when {
        !res.reachable -> null
        res.claim == null -> true
        else -> false
    }
}

/**
 * Changes the account password: checks the current one against the stored vault, then re-wraps the
 * vault and recovery vault with the new one and updates the relay (see [upgradeAccountVaultPassphraseImpl]).
 * The recovery key stays the same. Other devices must use the new password afterwards.
 */
internal fun MeshViewModel.changeAccountPasswordImpl(
    currentPassword: String,
    newPassword: String,
    onResult: (Boolean, String) -> Unit
) {
    val username = TacticalE2eeManager.normalizeUsername(prefs.claimedUsername)
    if (username.length < 3) {
        onResult(false, say("No @username account on this device.", "Δεν υπάρχει λογαριασμός @username σε αυτή τη συσκευή."))
        return
    }
    val claim = prefs.getUsernameClaim(username)
    val current = currentPassword.trim()
    val next = newPassword.trim()
    val currentOk = claim != null && claim.pinVault.isNotBlank() && claim.saltHex.isNotBlank() &&
        TacticalE2eeManager.decryptAccountVault(username, claim.saltHex, current, claim.pinVault) != null
    if (!currentOk) {
        onResult(false, say("Current password is not correct.", "Ο τρέχων κωδικός δεν είναι σωστός."))
        return
    }
    if (next == current) {
        onResult(false, say("The new password must be different from the current one.", "Ο νέος κωδικός πρέπει να διαφέρει από τον τρέχοντα."))
        return
    }
    upgradeAccountVaultPassphraseImpl(next) { ok, msg ->
        val relayNote = Regex("\\(([^)]*)\\)").find(msg)?.value?.let { " $it" }.orEmpty()
        onResult(ok, if (ok) say("Password changed. Use the new password on your other devices.$relayNote", "Ο κωδικός άλλαξε. Χρησιμοποιήστε τον νέο και στις άλλες συσκευές σας.$relayNote") else msg)
    }
}
internal fun MeshViewModel.syncAccountBackupNowImpl(onResult: ((Boolean, String) -> Unit)? = null) {
    val uname = prefs.claimedUsername
    if (uname.isBlank()) {
        val msg = say("Claim or log into a @username first to sync encrypted backups.", "Δεσμεύστε ή συνδεθείτε πρώτα σε @username για συγχρονισμό κρυπτογραφημένων αντιγράφων.")
        _uiState.update { it.copy(lastAccountBackupSyncStatus = msg) }
        onResult?.invoke(false, msg)
        return
    }
    val canSync = _uiState.value.isInternetEnabled || hasValidatedOsInternet()
    if (!canSync) {
        val msg = say("Enable Hybrid Internet to upload your encrypted backup.", "Ενεργοποιήστε το Hybrid Internet για να ανεβάσετε το κρυπτογραφημένο αντίγραφο.")
        _uiState.update { it.copy(lastAccountBackupSyncStatus = msg) }
        onResult?.invoke(false, msg)
        return
    }
    if (!_uiState.value.isInternetEnabled) {
        toggleInternetEnabled(true)
    }
    _uiState.update { it.copy(lastAccountBackupSyncStatus = say("Encrypting & syncing all device data...", "Κρυπτογράφηση και συγχρονισμός όλων των δεδομένων...")) }
    viewModelScope.launch(Dispatchers.IO) {
        val ok = syncAccountBackupNowInternal()
        val msg = if (ok) {
            _uiState.value.lastAccountBackupSyncStatus
        } else {
            say("Backup sync failed — will retry automatically.", "Ο συγχρονισμός απέτυχε. Θα ξαναδοκιμάσει αυτόματα.")
        }
        _uiState.update { it.copy(lastAccountBackupSyncStatus = msg) }
        onResult?.invoke(ok, msg)
    }
}

