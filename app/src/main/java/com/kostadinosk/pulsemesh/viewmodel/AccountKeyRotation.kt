// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel

import androidx.lifecycle.viewModelScope
import com.kostadinosk.pulsemesh.crypto.AccountVaultPayload
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord
import com.kostadinosk.pulsemesh.service.PeerKeyPolicy
import com.kostadinosk.pulsemesh.util.NetworkGuard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

/*
 * A registered account's key is on the relay too: in its public record and inside the two vaults. A new key is kept as
 * pending until the relay has it, so the phone and the relay do not end up with different keys.
 *
 * The relay's record is read before every write. If it has another key than this phone, another phone changed it:
 * this one writes nothing and asks to sign in again. The one exception is a key that this phone changed itself and
 * never published (before 2.5.0): then the saved vault still holds the relay's key.
 */

sealed interface KeyRotationResult {
    object Done : KeyRotationResult
    object WrongPassphrase : KeyRotationResult
    object Offline : KeyRotationResult
    /** Another phone changed the account's key: sign in again. */
    object RotatedElsewhere : KeyRotationResult
    /** The relay cannot store a new ID or salt yet. */
    object RelayTooOld : KeyRotationResult
    data class RelayRefused(val code: Int) : KeyRotationResult
}

/** The relay's public record of an account. [code] 0: the relay did not answer. */
internal class RelayRecord(val code: Int, val nodeId: String = "", val publicKey: String = "", val displayName: String = "", val claimedAt: Long = 0L)

/** Reads the record as it is. Its signature can be wrong: that is one of the things to repair. */
internal suspend fun MeshViewModel.fetchRelayRecord(username: String): RelayRecord = withContext(Dispatchers.IO) {
    val base = prefs.usernameRelayUrl.trimEnd('/')
    if (!base.startsWith("http")) return@withContext RelayRecord(0)
    runCatching {
        val conn = NetworkGuard.openHttp(java.net.URL("$base/v1/users/$username")).apply {
            connectTimeout = 6_000
            readTimeout = 6_000
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) return@runCatching RelayRecord(code)
            val o = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            RelayRecord(
                code, o.optString("nodeId"), o.optString("publicKeyBase64", o.optString("publicKeyB64")),
                o.optString("displayName"), o.optLong("claimedAt")
            )
        } finally {
            conn.disconnect()
        }
    }.getOrDefault(RelayRecord(0))
}

/** The HTTP code of a PUT of the account record, or 0 if it is not known whether the relay got it. */
internal suspend fun MeshViewModel.putRelayRecord(username: String, body: JSONObject): Int = withContext(Dispatchers.IO) {
    runCatching {
        val url = java.net.URL("${prefs.usernameRelayUrl.trimEnd('/')}/v1/users/$username")
        val conn = NetworkGuard.openHttp(url).apply {
            requestMethod = "PUT"
            connectTimeout = 6_000
            readTimeout = 6_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("X-PulseMesh-Auth", prefs.accountAuthToken)
        }
        try {
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            conn.responseCode
        } finally {
            conn.disconnect()
        }
    }.getOrDefault(0)
}

/** Whether there is a relay to talk to now. */
internal fun MeshViewModel.canReachRelay(): Boolean =
    prefs.usernameRelayUrl.startsWith("http") && (_uiState.value.isInternetEnabled || hasValidatedOsInternet())

internal fun claimSignature(privateKey: String, username: String, nodeId: String, publicKey: String, claimedAt: Long): String =
    TacticalE2eeManager.signMessageWithEcKey(privateKey, "PM_CLAIM_V2|$username|$nodeId|$publicKey|$claimedAt")

/** The account's vaults as the relay has them now. [code] 0: the relay did not answer. */
internal class RelayVault(val code: Int, val salt: String = "", val pinVault: String = "", val recoveryVault: String = "")

internal suspend fun MeshViewModel.fetchRelayVault(username: String): RelayVault = withContext(Dispatchers.IO) {
    runCatching {
        val url = java.net.URL("${prefs.usernameRelayUrl.trimEnd('/')}/v1/users/$username/vault")
        val conn = NetworkGuard.openHttp(url).apply {
            requestMethod = "POST"
            connectTimeout = 6_000
            readTimeout = 6_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("X-PulseMesh-Auth", prefs.accountAuthToken)
        }
        try {
            conn.outputStream.use { it.write("{}".toByteArray()) }
            val code = conn.responseCode
            if (code !in 200..299) return@runCatching RelayVault(code)
            val o = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            RelayVault(code, o.optString("saltHex"), o.optString("pinVault"), o.optString("recoveryVault"))
        } finally {
            conn.disconnect()
        }
    }.getOrDefault(RelayVault(0))
}

/**
 * Whether an update stores the node ID and the salt. The released relay keeps the old ones, so a record signed over a
 * new ID would not verify and vaults under a new salt would not open. Asked with a request that changes nothing on
 * either relay. Null: no answer.
 */
internal suspend fun MeshViewModel.relayStoresNodeId(username: String): Boolean? = withContext(Dispatchers.IO) {
    runCatching {
        val url = java.net.URL("${prefs.usernameRelayUrl.trimEnd('/')}/v1/users/$username")
        val conn = NetworkGuard.openHttp(url).apply {
            requestMethod = "PUT"
            connectTimeout = 6_000
            readTimeout = 6_000
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("X-PulseMesh-Auth", prefs.accountAuthToken)
        }
        try {
            val body = JSONObject().put("nodeId", "").put("publicKeyBase64", prefs.ecPublicKey).put("sig", "")
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
            when (conn.responseCode) {
                400 -> JSONObject(conn.errorStream.bufferedReader().use { it.readText() }).optString("error") == "Missing nodeId"
                else -> null
            }
        } finally {
            conn.disconnect()
        }
    }.getOrNull()
}

/** True if the relay's key is this phone's, or one that only this phone has moved away from. */
internal fun MeshViewModel.isOwnRelayKey(username: String, relayKey: String): Boolean = relayKey == prefs.ecPublicKey ||
    prefs.getUsernameClaim(username)?.takeIf { it.pinVault.isNotBlank() }?.publicKeyBase64 == relayKey

/** Null: the relay could not be asked. */
internal suspend fun MeshViewModel.isRelayKeyReplaced(): Boolean? {
    val record = fetchRelayRecord(TacticalE2eeManager.normalizeUsername(prefs.claimedUsername))
    return when (record.code) {
        404 -> false
        in 200..299 -> (record.publicKey != prefs.ecPublicKey).also {
            if (it && !isOwnRelayKey(prefs.claimedUsername, record.publicKey)) askToSignInAgain()
        }
        else -> null
    }
}

/**
 * Asked before every backup upload: a phone with a replaced key must not overwrite the account's backup. False also
 * if the relay cannot say.
 */
internal suspend fun MeshViewModel.mayUploadBackup(username: String): Boolean {
    val record = fetchRelayRecord(TacticalE2eeManager.normalizeUsername(username))
    if (record.code == 404) return true
    if (record.code !in 200..299 || record.publicKey.isBlank()) return false
    if (record.publicKey == prefs.ecPublicKey) {
        prefs.isAccountKeyStale = false
        return true
    }
    if (!isOwnRelayKey(username, record.publicKey) && !prefs.isAccountKeyStale) askToSignInAgain()
    return false
}

internal fun MeshViewModel.askToSignInAgain() {
    prefs.isAccountKeyStale = true
    _uiState.update { it.copy(needsSignInAgain = true) }
}

internal suspend fun MeshViewModel.rotateAccountKeys(passphrase: String): KeyRotationResult {
    val username = TacticalE2eeManager.normalizeUsername(prefs.claimedUsername)
    // A name on hold is not on the relay.
    if (username.isBlank() || prefs.isUsernameOnHold) {
        rotateEncryptionKeys()
        return KeyRotationResult.Done
    }
    val secret = passphrase.trim()
    return keyRotationLock.withLock {
        // An earlier change whose result is not known is finished or dropped first.
        if (hasPendingAccountChange()) {
            val earlier = prefs.pendingKeyPair()?.publicKeyBase64
            reconcileLocked()
            if (hasPendingAccountChange()) return@withLock KeyRotationResult.Offline
            if (prefs.ecPublicKey == earlier) return@withLock KeyRotationResult.Done
        }
        if (!canReachRelay()) return@withLock KeyRotationResult.Offline
        val record = fetchRelayRecord(username)
        if (record.code == 0) return@withLock KeyRotationResult.Offline
        if (record.code !in 200..299) return@withLock KeyRotationResult.RelayRefused(record.code)
        if (!isOwnRelayKey(username, record.publicKey)) {
            askToSignInAgain()
            return@withLock KeyRotationResult.RotatedElsewhere
        }
        // The passphrase has to open the vault the relay has now, not one that this phone saved earlier.
        val vault = fetchRelayVault(username)
        if (vault.code == 0) return@withLock KeyRotationResult.Offline
        if (vault.code !in 200..299) return@withLock KeyRotationResult.RelayRefused(vault.code)
        if (TacticalE2eeManager.decryptAccountVault(username, vault.salt, secret, vault.pinVault) == null) {
            return@withLock KeyRotationResult.WrongPassphrase
        }
        when (relayStoresNodeId(username)) {
            null -> return@withLock KeyRotationResult.Offline
            false -> return@withLock KeyRotationResult.RelayTooOld
            true -> Unit
        }

        val kp = TacticalE2eeManager.generateKeyPair()
        val nodeId = TacticalE2eeManager.derive64BitNodeId(kp.publicKeyBase64)
        // The old recovery vault holds the old key, and the Recovery Key is not stored: the account gets a new one.
        val recoveryKey = TacticalE2eeManager.generateRecoveryKey()
        val displayName = record.displayName.ifBlank { prefs.operatorCallsign.ifBlank { "@$username" } }
        val salt = vault.salt
        val payload = AccountVaultPayload(
            privateKeyBase64 = kp.privateKeyBase64,
            publicKeyBase64 = kp.publicKeyBase64,
            nodeId = nodeId,
            displayName = displayName,
            authToken = prefs.accountAuthToken,
            recoveryKey = "",
            encryptionKeyEpoch = prefs.encryptionKeyEpoch + 1
        )
        val base = prefs.getUsernameClaim(username)
            ?: UsernameClaimRecord(username, displayName, nodeId, kp.publicKeyBase64, salt, claimedAt = record.claimedAt)
        val next = base.copy(
            displayName = displayName,
            nodeId = nodeId,
            publicKeyBase64 = kp.publicKeyBase64,
            saltHex = salt,
            claimedAt = record.claimedAt,
            claimVersion = 3,
            pinVault = TacticalE2eeManager.encryptAccountVault(username, salt, secret, payload),
            recoveryVault = TacticalE2eeManager.encryptAccountVault(
                username, salt, TacticalE2eeManager.normalizeRecoveryKey(recoveryKey), payload
            ),
            pinHash = "",
            recoveryHash = TacticalE2eeManager.hashRecoveryKey(username, recoveryKey),
            unlockVerifierHash = unlockVerifierOf(username, secret),
            recoveryVerifierHash = unlockVerifierOf(username, TacticalE2eeManager.normalizeRecoveryKey(recoveryKey)),
            signatureBase64 = claimSignature(kp.privateKeyBase64, username, nodeId, kp.publicKeyBase64, record.claimedAt),
            // The signed prekey belongs to the old key. A new one is made at commit.
            spkId = "", spkPublicKeyBase64 = "", spkSignatureBase64 = ""
        )
        prefs.stagePendingClaim(next, recoveryKey)
        prefs.stagePendingKeyPair(kp)
        val body = JSONObject()
            .put("nodeId", nodeId)
            .put("displayName", displayName)
            .put("publicKeyBase64", kp.publicKeyBase64)
            .put("saltHex", salt)
            .put("pinVault", next.pinVault)
            .put("recoveryVault", next.recoveryVault)
            .put("unlockVerifierHash", next.unlockVerifierHash)
            .put("recoveryVerifierHash", next.recoveryVerifierHash)
            .put("sig", next.signatureBase64)
        when (val code = putRelayRecord(username, body)) {
            in 200..299 -> {
                commitRotation()
                KeyRotationResult.Done
            }
            0 -> KeyRotationResult.Offline
            else -> {
                // A server error can come after the change was stored: the next look decides.
                if (code < 500) prefs.discardPendingKeyPair()
                KeyRotationResult.RelayRefused(code)
            }
        }
    }
}

internal fun unlockVerifierOf(username: String, secret: String): String =
    TacticalE2eeManager.hashVaultUnlockProof(TacticalE2eeManager.deriveVaultUnlockProof(username, secret))

internal fun MeshViewModel.hasPendingAccountChange(): Boolean = prefs.pendingKeyPair() != null || prefs.pendingClaim() != null

/** A new Recovery Key is kept, and shown again after a restart, until the user says it is saved. */
internal fun MeshViewModel.showNewRecoveryKey(recoveryKey: String) {
    if (recoveryKey.isBlank()) return
    prefs.unsavedRecoveryKey = recoveryKey
    _uiState.update { it.copy(accountRecoveryKey = recoveryKey, unsavedRecoveryKey = recoveryKey) }
}

/** The relay has the pending key: it becomes this phone's key, and the backup is uploaded again under it. */
private suspend fun MeshViewModel.commitRotation() {
    val recoveryKey = prefs.pendingClaim()?.second.orEmpty()
    rotateEncryptionKeys { prefs.commitPendingKeyPair() }
    val username = prefs.claimedUsername
    _uiState.update { it.copy(needsKeyRotationFinish = false, needsSignInAgain = false) }
    showNewRecoveryKey(recoveryKey)
    prefs.getUsernameClaim(username)?.let { broadcastUsernameClaimOnMesh(it) }
    meshNetworkService.refreshUsernameInboxListener()
    syncAccountBackupNowInternal()
}

/** A password change that the relay has: the phone takes it over. */
internal fun MeshViewModel.applyPasswordChange(claim: UsernameClaimRecord, newRecoveryKey: String) {
    prefs.accountSaltHex = claim.saltHex
    prefs.accountPinHash = ""
    if (newRecoveryKey.isNotBlank()) prefs.accountRecoveryHash = claim.recoveryHash
    prefs.saveUsernameClaim(claim)
    prefs.discardPendingKeyPair()
    prefs.vaultPassphraseV3Upgraded = true
    _uiState.update { it.copy(showVaultPassphraseUpgradePrompt = false) }
    showNewRecoveryKey(newRecoveryKey)
}

/** Makes this phone and the relay agree about the account. False if the relay could not be asked. */
internal suspend fun MeshViewModel.reconcileRelayIdentity(): Boolean = keyRotationLock.withLock { reconcileLocked() }

internal suspend fun MeshViewModel.reconcileLocked(): Boolean {
    val username = TacticalE2eeManager.normalizeUsername(prefs.claimedUsername)
    if (username.isBlank() || prefs.isUsernameOnHold || !canReachRelay()) return false
    val record = fetchRelayRecord(username)
    if (record.code == 404) prefs.discardPendingKeyPair()
    if (record.code == 404) return true
    if (record.code !in 200..299 || record.publicKey.isBlank()) return false
    val pendingKey = prefs.pendingKeyPair()
    if (pendingKey != null) {
        if (record.publicKey == pendingKey.publicKeyBase64) {
            commitRotation()
            return true
        }
        prefs.discardPendingKeyPair()
    } else prefs.pendingClaim()?.let { (claim, recoveryKey) ->
        val vault = fetchRelayVault(username)
        if (vault.code !in 200..299) return false
        if (vault.pinVault == claim.pinVault) applyPasswordChange(claim, recoveryKey) else prefs.discardPendingKeyPair()
    }
    if (record.publicKey != prefs.ecPublicKey) {
        if (isOwnRelayKey(username, record.publicKey)) _uiState.update { it.copy(needsKeyRotationFinish = true) }
        else askToSignInAgain()
        return true
    }
    prefs.isAccountKeyStale = false
    _uiState.update { it.copy(needsSignInAgain = false) }
    val nodeId = TacticalE2eeManager.derive64BitNodeId(prefs.ecPublicKey)
    if (PeerKeyPolicy.idHex(record.nodeId) == PeerKeyPolicy.idHex(nodeId)) return true
    when (relayStoresNodeId(username)) {
        null -> return false
        false -> return true
        true -> Unit
    }
    val signature = claimSignature(prefs.ecPrivateKey, username, nodeId, prefs.ecPublicKey, record.claimedAt)
    val body = JSONObject()
        .put("nodeId", nodeId)
        .put("displayName", record.displayName.ifBlank { "@$username" })
        .put("publicKeyBase64", prefs.ecPublicKey)
        .put("sig", signature)
    if (putRelayRecord(username, body) !in 200..299) return false
    prefs.getUsernameClaim(username)?.let {
        prefs.saveUsernameClaim(it.copy(nodeId = nodeId, claimedAt = record.claimedAt, signatureBase64 = signature))
    }
    return true
}

/** Once per start, tried again until the relay was reached, and whenever a change waits for its answer. */
internal fun MeshViewModel.reconcileRelayIdentityWhenOnline() {
    if (relayIdentityCheck?.isActive == true || (isRelayIdentityChecked && !hasPendingAccountChange())) return
    relayIdentityCheck = viewModelScope.launch {
        var wait = 30_000L
        while (!reconcileRelayIdentity()) {
            if (prefs.claimedUsername.isBlank() || wait > 600_000L) return@launch
            delay(wait)
            wait *= 2
        }
        isRelayIdentityChecked = true
    }
}
