// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel.controllers

import android.content.Context
import android.util.Log
import com.kostadinosk.pulsemesh.crypto.DoubleRatchetEngine
import com.kostadinosk.pulsemesh.crypto.KeystoreMasterKeyManager
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.data.db.DatabaseFactory
import com.kostadinosk.pulsemesh.data.db.PulseMeshDatabase
import com.kostadinosk.pulsemesh.data.db.RatchetSessionEntity
import com.kostadinosk.pulsemesh.util.DevicePreferences

sealed interface DmEncryptResult {
    data class Success(val wirePayload: String) : DmEncryptResult
    data class MissingKeys(val reason: String) : DmEncryptResult
    data class SessionFailed(
        val exceptionClassName: String,
        val userMessage: String = "secure session could not be established"
    ) : DmEncryptResult
}

data class DmDecryptResult(
    val plaintext: String,
    val isLegacyStaticEcdh: Boolean,
    val isDecryptionFailure: Boolean
)

/**
 * Manages Double Ratchet session hydration/persistence in Room (`ratchet_sessions`),
 * 1-to-1 Forward Secret E2EE, and zero-plaintext security policy.
 */
class SecurityController(
    context: Context,
    private val prefs: DevicePreferences
) {
    private val appContext = context.applicationContext
    private val db: PulseMeshDatabase = DatabaseFactory.getDatabase(appContext)
    private val ratchetDao = db.ratchetSessionDao()

    fun hydrateRatchetSessions() {
        runCatching {
            val all = ratchetDao.getAllSessions()
            for (row in all) {
                val json = if (KeystoreMasterKeyManager.isWrapped(row.encryptedStateBlob)) {
                    KeystoreMasterKeyManager.unwrapString(appContext, row.encryptedStateBlob)
                } else {
                    row.encryptedStateBlob
                }
                if (!json.isNullOrBlank()) {
                    DoubleRatchetEngine.importSessionStateJson(row.peerId, json)
                }
            }
            DoubleRatchetEngine.onSessionUpdated = { peerId, stateJson ->
                persistRatchetSession(peerId, stateJson)
            }
        }
    }

    private fun persistRatchetSession(peerId: String, stateJson: String) {
        runCatching {
            val stored = if (DatabaseFactory.requiresFieldEncryption()) {
                KeystoreMasterKeyManager.wrapString(appContext, stateJson)
            } else {
                stateJson
            }
            ratchetDao.upsert(
                RatchetSessionEntity(
                    peerId = peerId,
                    encryptedStateBlob = stored,
                    updatedAtMs = System.currentTimeMillis()
                )
            )
        }
    }

    private fun normalizePeer(peerId: String): String =
        peerId.trim().uppercase().removePrefix("0X").removePrefix("NODE-").removePrefix("PEER-")

    companion object {
        private const val TAG = "SecurityController"
    }

    fun resetPeerRatchetSession(peerId: String) {
        val norm = normalizePeer(peerId)
        DoubleRatchetEngine.removeSession(norm)
        runCatching { ratchetDao.deleteSession(norm) }
    }

    /**
     * Encrypts a 1-on-1 DM strictly via Double Ratchet.
     * NEVER falls back to static ECDH (`E2EE_ECDH_V2:`): if a forward-secret ratchet session cannot
     * be initialized or stepped, logs the exception class name (never message content) and returns
     * a typed [DmEncryptResult.SessionFailed] so the UI surfaces "secure session could not be established".
     */
    fun encryptDmResult(peerId: String, peerPubKeyBase64: String, plaintext: String): DmEncryptResult {
        val cleanPeerKey = peerPubKeyBase64.trim()
        if (cleanPeerKey.isEmpty()) {
            return DmEncryptResult.MissingKeys("Peer public key pending")
        }
        if (!TacticalE2eeManager.isValidEcPrivateKeyBase64(prefs.x25519PrivateKey) ||
            !TacticalE2eeManager.isValidEcPublicKeyBase64(cleanPeerKey)
        ) {
            Log.e(TAG, "Double Ratchet session failed: InvalidKeySpecException")
            return DmEncryptResult.SessionFailed(exceptionClassName = "InvalidKeySpecException")
        }
        val norm = normalizePeer(peerId)
        return try {
            if (!DoubleRatchetEngine.hasSession(norm)) {
                val root = TacticalE2eeManager.computeEcdhSharedSecret(prefs.x25519PrivateKey, cleanPeerKey)
                DoubleRatchetEngine.initSessionAsInitiator(norm, root, cleanPeerKey)
            }
            val payload = DoubleRatchetEngine.encrypt(norm, plaintext.toByteArray(Charsets.UTF_8))
            if (payload != null) {
                DmEncryptResult.Success(payload)
            } else {
                Log.e(TAG, "Double Ratchet encrypt returned null: IllegalStateException")
                DmEncryptResult.SessionFailed(exceptionClassName = "IllegalStateException")
            }
        } catch (e: Throwable) {
            val excClass = e.javaClass.simpleName.ifBlank { e.javaClass.name }
            Log.e(TAG, "Double Ratchet encrypt failed: ${e.javaClass.name}")
            DmEncryptResult.SessionFailed(exceptionClassName = excClass)
        }
    }

    fun encryptDm(peerId: String, peerPubKeyBase64: String, plaintext: String): String? {
        return (encryptDmResult(peerId, peerPubKeyBase64, plaintext) as? DmEncryptResult.Success)?.wirePayload
    }

    fun decryptDmResult(
        peerId: String,
        peerPubKeyBase64: String,
        payload: String,
        fallbackSenderPubKeyBase64: String = ""
    ): DmDecryptResult {
        val trimmed = payload.trim()
        val candidateKeys = listOf(peerPubKeyBase64.trim(), fallbackSenderPubKeyBase64.trim())
            .filter { TacticalE2eeManager.isValidEcPublicKeyBase64(it) }
            .distinct()

        if (trimmed.startsWith(DoubleRatchetEngine.ENVELOPE_PREFIX)) {
            if (!TacticalE2eeManager.isValidEcPrivateKeyBase64(prefs.x25519PrivateKey) ||
                candidateKeys.isEmpty()
            ) {
                return DmDecryptResult(
                    plaintext = "[Key Exchange Pending / Decryption Failed]",
                    isLegacyStaticEcdh = false,
                    isDecryptionFailure = true
                )
            }
            val norm = normalizePeer(peerId)
            val primaryKey = candidateKeys.first()

            // 1. Standard Double Ratchet session decrypt
            val plain = try {
                if (!DoubleRatchetEngine.hasSession(norm)) {
                    val root = TacticalE2eeManager.computeEcdhSharedSecret(prefs.x25519PrivateKey, primaryKey)
                    DoubleRatchetEngine.initSessionAsResponder(
                        peerId = norm,
                        rootSharedSecret = root,
                        localDhPrivateKeyBase64 = prefs.x25519PrivateKey,
                        localDhPublicKeyBase64 = prefs.x25519PublicKey
                    )
                }
                DoubleRatchetEngine.decrypt(norm, trimmed)
            } catch (e: Throwable) {
                Log.w(TAG, "Double Ratchet primary decrypt failed: ${e.javaClass.name}")
                null
            }
            if (plain != null) {
                return DmDecryptResult(
                    plaintext = String(plain, Charsets.UTF_8),
                    isLegacyStaticEcdh = false,
                    isDecryptionFailure = false
                )
            }

            // 2. Cryptographically authenticated responder self-healing (dual-initiator glare or peer reinstall)
            for (candKey in candidateKeys) {
                val healed = try {
                    val root = TacticalE2eeManager.computeEcdhSharedSecret(prefs.x25519PrivateKey, candKey)
                    DoubleRatchetEngine.tryHealResponderAndDecrypt(
                        peerId = norm,
                        payload = trimmed,
                        rootSharedSecret = root,
                        localDhPrivateKeyBase64 = prefs.x25519PrivateKey,
                        localDhPublicKeyBase64 = prefs.x25519PublicKey
                    )
                } catch (e: Throwable) {
                    Log.w(TAG, "Double Ratchet responder heal failed: ${e.javaClass.name}")
                    null
                }
                if (healed != null) {
                    return DmDecryptResult(
                        plaintext = String(healed, Charsets.UTF_8),
                        isLegacyStaticEcdh = false,
                        isDecryptionFailure = false
                    )
                }
            }
            return DmDecryptResult(
                plaintext = "[Ratchet Key Desync / Decryption Failed]",
                isLegacyStaticEcdh = false,
                isDecryptionFailure = true
            )
        }

        // Legacy static-ECDH decrypt path kept strictly for incoming legacy E2EE_ECDH_V2: messages;
        // flagged explicitly so the UI marks the message as "legacy, no forward secrecy".
        if (trimmed.startsWith("E2EE_ECDH_V2:")) {
            for (candKey in candidateKeys) {
                val dec = TacticalE2eeManager.decryptDmWithEcdh(
                    payload = trimmed,
                    myPrivateKeyBase64 = prefs.x25519PrivateKey,
                    peerPublicKeyBase64 = candKey
                )
                if (!dec.startsWith("[") || !dec.contains("Failed", ignoreCase = true)) {
                    return DmDecryptResult(
                        plaintext = dec,
                        isLegacyStaticEcdh = true,
                        isDecryptionFailure = false
                    )
                }
            }
            val fallbackDec = TacticalE2eeManager.decryptDmWithEcdh(
                payload = trimmed,
                myPrivateKeyBase64 = prefs.x25519PrivateKey,
                peerPublicKeyBase64 = peerPubKeyBase64
            )
            val failed = fallbackDec.startsWith("[") && fallbackDec.contains("Failed", ignoreCase = true)
            return DmDecryptResult(
                plaintext = fallbackDec,
                isLegacyStaticEcdh = !failed,
                isDecryptionFailure = failed
            )
        }

        return DmDecryptResult(
            plaintext = "[Encrypted / Key Verification Failed]",
            isLegacyStaticEcdh = false,
            isDecryptionFailure = true
        )
    }

    fun decryptDm(
        peerId: String,
        peerPubKeyBase64: String,
        payload: String,
        fallbackSenderPubKeyBase64: String = ""
    ): String = decryptDmResult(peerId, peerPubKeyBase64, payload, fallbackSenderPubKeyBase64).plaintext

    fun clearAllRatchetSessions() {
        DoubleRatchetEngine.clearAllSessions()
        runCatching { ratchetDao.deleteAll() }
    }
}
