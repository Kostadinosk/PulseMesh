// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel

import androidx.lifecycle.viewModelScope
import com.kostadinosk.pulsemesh.crypto.AccountVaultPayload
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord
import com.kostadinosk.pulsemesh.service.PeerKeyPolicy
import com.kostadinosk.pulsemesh.util.AppStrings
import com.kostadinosk.pulsemesh.util.NetworkGuard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

/*
 * A registered account's key is on the relay too: in its public record and inside the two vaults. A new key is kept as
 * pending until the relay has it, so the phone and the relay do not end up with different keys.
 */

sealed interface KeyRotationResult {
    object Done : KeyRotationResult
    object WrongPassphrase : KeyRotationResult
    object Offline : KeyRotationResult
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

/** The saved claim with its vault. If the phone lost the vault, the relay's copy is asked for with the passphrase. */
private suspend fun MeshViewModel.vaultClaim(username: String, passphrase: String): UsernameClaimRecord? {
    prefs.getUsernameClaim(username)?.takeIf { it.pinVault.isNotBlank() }?.let { return it }
    return meshNetworkService.fetchVaultWithUnlockProof(
        username, unlockProof = TacticalE2eeManager.deriveVaultUnlockProof(username, passphrase)
    )?.takeIf { it.pinVault.isNotBlank() }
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
        // An earlier rotation whose result is not known is finished or dropped first.
        val earlier = prefs.pendingKeyPair()?.publicKeyBase64
        if (earlier != null) {
            reconcileLocked()
            if (prefs.ecPublicKey == earlier) return@withLock KeyRotationResult.Done
            if (prefs.pendingKeyPair() != null) return@withLock KeyRotationResult.Offline
        }
        val saved = prefs.getUsernameClaim(username)
        if (saved?.pinVault.isNullOrBlank() && !canReachRelay()) return@withLock KeyRotationResult.Offline
        val claim = vaultClaim(username, secret)
        val salt = claim?.saltHex.orEmpty().ifBlank { prefs.accountSaltHex }
        val opened = claim?.let { TacticalE2eeManager.decryptAccountVault(username, salt, secret, it.pinVault) }
        if (claim == null || opened == null) return@withLock KeyRotationResult.WrongPassphrase
        if (!canReachRelay()) return@withLock KeyRotationResult.Offline
        val record = fetchRelayRecord(username)
        if (record.code == 0) return@withLock KeyRotationResult.Offline
        if (record.code !in 200..299) return@withLock KeyRotationResult.RelayRefused(record.code)

        val kp = TacticalE2eeManager.generateKeyPair()
        val nodeId = TacticalE2eeManager.derive64BitNodeId(kp.publicKeyBase64)
        // The old recovery vault holds the old key, and the Recovery Key is not stored: the account gets a new one.
        val recoveryKey = TacticalE2eeManager.generateRecoveryKey()
        val displayName = record.displayName.ifBlank { prefs.operatorCallsign.ifBlank { "@$username" } }
        val payload = AccountVaultPayload(
            privateKeyBase64 = kp.privateKeyBase64,
            publicKeyBase64 = kp.publicKeyBase64,
            nodeId = nodeId,
            displayName = displayName,
            authToken = prefs.accountAuthToken,
            recoveryKey = "",
            encryptionKeyEpoch = prefs.encryptionKeyEpoch + 1
        )
        val next = claim.copy(
            username = username,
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
            recoveryHash = TacticalE2eeManager.hashRecoveryKey(username, recoveryKey),
            unlockVerifierHash = TacticalE2eeManager.hashVaultUnlockProof(TacticalE2eeManager.deriveVaultUnlockProof(username, secret)),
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
            .put("sig", next.signatureBase64)
        when (val code = putRelayRecord(username, body)) {
            in 200..299 -> {
                commitRotation()
                KeyRotationResult.Done
            }
            0 -> KeyRotationResult.Offline
            else -> {
                // A server error can come after the change was stored: the next start looks.
                if (code < 500) prefs.discardPendingKeyPair()
                KeyRotationResult.RelayRefused(code)
            }
        }
    }
}

/** The relay has the pending key: it becomes this phone's key, and the backup is uploaded again under it. */
private suspend fun MeshViewModel.commitRotation() {
    val recoveryKey = prefs.pendingClaim()?.second.orEmpty()
    rotateEncryptionKeys { prefs.commitPendingKeyPair() }
    val username = prefs.claimedUsername
    val message = AppStrings.tr(
        _uiState.value.appLanguage,
        "Your encryption keys were changed. Save your new Recovery Key, the old one no longer works: $recoveryKey",
        "Τα κλειδιά κρυπτογράφησης άλλαξαν. Αποθηκεύστε το νέο κλειδί ανάκτησης, το παλιό δεν ισχύει πια: $recoveryKey"
    )
    _uiState.update {
        it.copy(
            needsKeyRotationFinish = false,
            accountRecoveryKey = recoveryKey,
            usernamePopupTitle = AppStrings.tr(it.appLanguage, "NEW RECOVERY KEY", "ΝΕΟ ΚΛΕΙΔΙ ΑΝΑΚΤΗΣΗΣ"),
            usernamePopupMessage = message,
            showUsernamePopup = true
        )
    }
    prefs.getUsernameClaim(username)?.let { broadcastUsernameClaimOnMesh(it) }
    meshNetworkService.refreshUsernameInboxListener()
    syncAccountBackupNowInternal()
}

/** Makes this phone and the relay agree about the account's key and ID. */
internal suspend fun MeshViewModel.reconcileRelayIdentity() = keyRotationLock.withLock { reconcileLocked() }

private suspend fun MeshViewModel.reconcileLocked() {
    val username = TacticalE2eeManager.normalizeUsername(prefs.claimedUsername)
    if (username.isBlank() || prefs.isUsernameOnHold || !canReachRelay()) return
    val record = fetchRelayRecord(username)
    if (record.code == 404) prefs.discardPendingKeyPair()
    if (record.code !in 200..299 || record.publicKey.isBlank()) return
    if (record.publicKey == prefs.pendingKeyPair()?.publicKeyBase64) {
        commitRotation()
        return
    }
    prefs.discardPendingKeyPair()
    if (record.publicKey != prefs.ecPublicKey) {
        _uiState.update { it.copy(needsKeyRotationFinish = true) }
        return
    }
    val nodeId = TacticalE2eeManager.derive64BitNodeId(prefs.ecPublicKey)
    if (PeerKeyPolicy.idHex(record.nodeId) == PeerKeyPolicy.idHex(nodeId)) return
    val signature = claimSignature(prefs.ecPrivateKey, username, nodeId, prefs.ecPublicKey, record.claimedAt)
    val body = JSONObject()
        .put("nodeId", nodeId)
        .put("displayName", record.displayName.ifBlank { "@$username" })
        .put("publicKeyBase64", prefs.ecPublicKey)
        .put("sig", signature)
    if (putRelayRecord(username, body) !in 200..299) return
    prefs.getUsernameClaim(username)?.let {
        prefs.saveUsernameClaim(it.copy(nodeId = nodeId, claimedAt = record.claimedAt, signatureBase64 = signature))
    }
}

/** Once per start, and again while a rotation waits for its answer. */
internal fun MeshViewModel.reconcileRelayIdentityWhenOnline() {
    if (isRelayIdentityChecked && prefs.pendingKeyPair() == null) return
    isRelayIdentityChecked = true
    viewModelScope.launch { reconcileRelayIdentity() }
}
