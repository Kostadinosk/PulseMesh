// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel.controllers

import com.kostadinosk.pulsemesh.model.KeyNotice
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
    data class Success(
        val wirePayload: String,
        val protocolVersion: Int = 3,
        val isLegacyNoPrekey: Boolean = false
    ) : DmEncryptResult
    data class MissingKeys(val reason: String) : DmEncryptResult
    data class SessionFailed(
        val exceptionClassName: String,
        val userMessage: String = "secure session could not be established"
    ) : DmEncryptResult
}

data class DmDecryptResult(
    val plaintext: String,
    val isLegacyStaticEcdh: Boolean,
    val isDecryptionFailure: Boolean,
    val isLegacyPmdr2: Boolean = false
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

    init {
        prefs.onPeerKeyReplaced = { resetPeerRatchetSession(it) }
        prefs.onPeerIdAdopted = { short, full -> moveRatchetSession(short, full) }
    }

    /** A session saved under a short ID goes on under the full ID it belongs to. */
    private fun moveRatchetSession(shortId: String, fullId: String) {
        val state = DoubleRatchetEngine.exportSessionStateJson(normalizePeer(shortId)) ?: return
        val full = normalizePeer(fullId)
        if (!DoubleRatchetEngine.hasSession(full) && DoubleRatchetEngine.importSessionStateJson(full, state)) {
            persistRatchetSession(full, state)
        }
        resetPeerRatchetSession(shortId)
    }

    private fun openedPrefs() = appContext.getSharedPreferences("pm_dr_opened", android.content.Context.MODE_PRIVATE)

    fun hydrateRatchetSessions() {
        DoubleRatchetEngine.restoreOpenedFirst(openedPrefs().getString("marks", "").orEmpty().split(','))
        DoubleRatchetEngine.onFirstMessageOpened = { marks ->
            openedPrefs().edit().putString("marks", marks.joinToString(",")).apply()
        }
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
     * True if [payload] decrypts with [offeredKey], which proves its sender holds that key.
     * The contact's own session is not touched.
     */
    fun decryptsWithKey(offeredKey: String, payload: String): Boolean {
        val probe = "PROBE-" + TacticalE2eeManager.derive64BitNodeId(offeredKey).removePrefix("0x")
        return try {
            !decryptDmResult(probe, offeredKey, payload).isDecryptionFailure
        } finally {
            resetPeerRatchetSession(probe)
        }
    }

    /**
     * Encrypts a 1-on-1 DM strictly via Double Ratchet (`PMDR3:` when peer has a signed prekey;
     * explicit-warning `PMDR2:` only when communicating with a pre-v2.1.5 peer that has not yet
     * advertised any signed prekey).
     * NEVER falls back to static ECDH (`E2EE_ECDH_V2:`) or downgrades on invalid prekey signatures.
     */
    fun encryptDmResult(peerId: String, peerPubKeyBase64: String, plaintext: String): DmEncryptResult {
        // Every path to a contact comes through here: nothing is encrypted while their changed key is unchecked.
        if (prefs.keyNotice(peerId) == KeyNotice.PAUSED) return DmEncryptResult.MissingKeys("Sending paused: security key changed")
        val cleanPeerKey = peerPubKeyBase64.trim()
        if (cleanPeerKey.isEmpty()) {
            return DmEncryptResult.MissingKeys("Peer public key pending")
        }
        if (!TacticalE2eeManager.isValidEcPrivateKeyBase64(prefs.ecPrivateKey) ||
            !TacticalE2eeManager.isValidEcPublicKeyBase64(cleanPeerKey)
        ) {
            Log.e(TAG, "Double Ratchet session failed: InvalidKeySpecException")
            return DmEncryptResult.SessionFailed(exceptionClassName = "InvalidKeySpecException")
        }
        val norm = normalizePeer(peerId)
        return try {
            val peerSpk = prefs.getPeerSignedPreKey(peerId)
                ?.takeIf { it.verifiedIdentityPubBase64.isBlank() || it.verifiedIdentityPubBase64 == cleanPeerKey }

            // Upgrade an existing PMDR2 session to PMDR3 immediately once the peer advertises a signed prekey
            if (DoubleRatchetEngine.hasSession(norm) &&
                DoubleRatchetEngine.getSessionProtocolVersion(norm) == 2 &&
                peerSpk != null
            ) {
                resetPeerRatchetSession(peerId)
            }

            if (!DoubleRatchetEngine.hasSession(norm)) {
                if (peerSpk != null) {
                    DoubleRatchetEngine.initSessionV3AsInitiator(
                        peerId = norm,
                        localIdentityPrivB64 = prefs.ecPrivateKey,
                        localIdentityPubB64 = prefs.ecPublicKey,
                        peerIdentityPubB64 = cleanPeerKey,
                        peerSpkId = peerSpk.spkId,
                        peerSpkPubB64 = peerSpk.publicKeyBase64,
                        peerSpkSigB64 = peerSpk.signatureBase64
                    )
                } else {
                    val root = TacticalE2eeManager.computeEcdhSharedSecret(prefs.ecPrivateKey, cleanPeerKey)
                    DoubleRatchetEngine.initSessionAsInitiator(norm, root, cleanPeerKey)
                }
            }
            val activeVersion = DoubleRatchetEngine.getSessionProtocolVersion(norm) ?: 2
            val payload = DoubleRatchetEngine.encrypt(norm, plaintext.toByteArray(Charsets.UTF_8))
            if (payload != null) {
                DmEncryptResult.Success(
                    wirePayload = payload,
                    protocolVersion = activeVersion,
                    isLegacyNoPrekey = activeVersion < 3
                )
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

    fun isAnsweredHandshake(peerId: String, payload: String): Boolean =
        DoubleRatchetEngine.isAnsweredHandshake(normalizePeer(peerId), payload)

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

        if (trimmed.startsWith(DoubleRatchetEngine.ENVELOPE_PREFIX_V3)) {
            if (!TacticalE2eeManager.isValidEcPrivateKeyBase64(prefs.ecPrivateKey)) {
                return DmDecryptResult(
                    plaintext = "[Key Exchange Pending / Decryption Failed]",
                    isLegacyStaticEcdh = false,
                    isDecryptionFailure = true
                )
            }
            val norm = normalizePeer(peerId)
            // A first message that waited while the keys changed was made for an earlier one.
            val plainV3 = try {
                (sequenceOf(prefs.ecPrivateKey) + sequence { yieldAll(prefs.previousPrivateKeys()) }).firstNotNullOfOrNull { key ->
                    DoubleRatchetEngine.decryptV3(
                        peerId = norm,
                        payload = trimmed,
                        localIdentityPrivB64 = key,
                        acceptedPeerIdentityPubs = candidateKeys,
                        resolveLocalSignedPreKey = { spkId -> prefs.resolveLocalSignedPreKeyPair(spkId) }
                    )
                }
            } catch (e: Throwable) {
                Log.w(TAG, "Double Ratchet PMDR3 decrypt failed: ${e.javaClass.name}")
                null
            }
            return if (plainV3 != null) {
                DmDecryptResult(
                    plaintext = String(plainV3, Charsets.UTF_8),
                    isLegacyStaticEcdh = false,
                    isDecryptionFailure = false,
                    isLegacyPmdr2 = false
                )
            } else {
                DmDecryptResult(
                    plaintext = "[Ratchet Key Desync / Decryption Failed]",
                    isLegacyStaticEcdh = false,
                    isDecryptionFailure = true
                )
            }
        }

        if (trimmed.startsWith(DoubleRatchetEngine.ENVELOPE_PREFIX)) {
            if (!TacticalE2eeManager.isValidEcPrivateKeyBase64(prefs.ecPrivateKey) ||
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

            // 1. Legacy PMDR2 Double Ratchet session decrypt
            val plain = try {
                if (!DoubleRatchetEngine.hasSession(norm)) {
                    val root = TacticalE2eeManager.computeEcdhSharedSecret(prefs.ecPrivateKey, primaryKey)
                    DoubleRatchetEngine.initSessionAsResponder(
                        peerId = norm,
                        rootSharedSecret = root,
                        localDhPrivateKeyBase64 = prefs.ecPrivateKey,
                        localDhPublicKeyBase64 = prefs.ecPublicKey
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
                    isDecryptionFailure = false,
                    isLegacyPmdr2 = true
                )
            }

            // 2. Cryptographically authenticated responder self-healing (dual-initiator glare or peer reinstall)
            for (candKey in candidateKeys) {
                val healed = try {
                    val root = TacticalE2eeManager.computeEcdhSharedSecret(prefs.ecPrivateKey, candKey)
                    DoubleRatchetEngine.tryHealResponderAndDecrypt(
                        peerId = norm,
                        payload = trimmed,
                        rootSharedSecret = root,
                        localDhPrivateKeyBase64 = prefs.ecPrivateKey,
                        localDhPublicKeyBase64 = prefs.ecPublicKey
                    )
                } catch (e: Throwable) {
                    Log.w(TAG, "Double Ratchet responder heal failed: ${e.javaClass.name}")
                    null
                }
                if (healed != null) {
                    return DmDecryptResult(
                        plaintext = String(healed, Charsets.UTF_8),
                        isLegacyStaticEcdh = false,
                        isDecryptionFailure = false,
                        isLegacyPmdr2 = true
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
                    myPrivateKeyBase64 = prefs.ecPrivateKey,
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
                myPrivateKeyBase64 = prefs.ecPrivateKey,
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

    /** For a wipe: the marks tell which first messages this phone opened. */
    fun forgetOpenedFirstMessages() {
        DoubleRatchetEngine.forgetOpenedFirst()
        openedPrefs().edit().clear().commit()
    }

    fun clearAllRatchetSessions() {
        // What was opened stays noted: a restore can bring the same keys back.
        DoubleRatchetEngine.clearAllSessions()
        runCatching { ratchetDao.deleteAll() }
    }
}
