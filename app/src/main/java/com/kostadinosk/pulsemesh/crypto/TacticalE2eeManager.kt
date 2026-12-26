// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.crypto

import android.util.Base64
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

data class E2eeKeyPair(
    val privateKeyHex: String,
    val publicKeyHex: String,
    val fingerprint: String
) {
    val publicKeyBase64: String get() = publicKeyHex
    val privateKeyBase64: String get() = privateKeyHex
}

data class EncryptedPayload(
    val ciphertextHex: String,
    val nonceHex: String,
    val macTagHex: String,
    val senderFingerprint: String
)

data class AccountVaultPayload(
    val privateKeyBase64: String,
    val publicKeyBase64: String,
    val nodeId: String,
    val displayName: String,
    val authToken: String,
    val recoveryKey: String = "",
    val encryptionKeyEpoch: Int = 1
)

data class SignedPreKeyRecord(
    val spkId: String,
    val publicKeyBase64: String,
    val privateKeyBase64: String,
    val signatureBase64: String,
    val createdAtMs: Long
)

data class PeerSignedPreKey(
    val spkId: String,
    val publicKeyBase64: String,
    val signatureBase64: String,
    val verifiedIdentityPubBase64: String,
    val updatedAtMs: Long = System.currentTimeMillis()
)

data class ParsedKeyAnnounce(
    val identityPublicKeyBase64: String,
    val spkId: String = "",
    val spkPublicKeyBase64: String = "",
    val spkSignatureBase64: String = ""
)

data class UsernameClaimRecord(
    val username: String,
    val displayName: String,
    val nodeId: String,
    val publicKeyBase64: String,
    val saltHex: String,
    val pinHash: String = "",
    val recoveryHash: String = "",
    val claimedAt: Long,
    val claimVersion: Int = 2,
    val pinVault: String = "",
    val recoveryVault: String = "",
    val authVerifierHash: String = "",
    val unlockVerifierHash: String = "",
    val signatureBase64: String = "",
    val spkId: String = "",
    val spkPublicKeyBase64: String = "",
    val spkSignatureBase64: String = ""
) {
    fun toJson(): org.json.JSONObject = org.json.JSONObject().apply {
        put("username", username)
        put("displayName", displayName)
        put("nodeId", nodeId)
        put("publicKeyBase64", publicKeyBase64)
        put("saltHex", saltHex)
        if (pinHash.isNotBlank()) put("pinHash", pinHash)
        if (recoveryHash.isNotBlank()) put("recoveryHash", recoveryHash)
        put("claimedAt", claimedAt)
        put("v", claimVersion)
        if (pinVault.isNotBlank()) put("pinVault", pinVault)
        if (recoveryVault.isNotBlank()) put("recoveryVault", recoveryVault)
        if (authVerifierHash.isNotBlank()) put("authVerifierHash", authVerifierHash)
        if (unlockVerifierHash.isNotBlank()) put("unlockVerifierHash", unlockVerifierHash)
        if (signatureBase64.isNotBlank()) put("sig", signatureBase64)
        if (spkId.isNotBlank()) put("spkId", spkId)
        if (spkPublicKeyBase64.isNotBlank()) put("spkPub", spkPublicKeyBase64)
        if (spkSignatureBase64.isNotBlank()) put("spkSig", spkSignatureBase64)
    }

    /**
     * Public wire representation for mesh broadcasts, Web Portal state, and public topics.
     * NEVER transmits pinVault, recoveryVault, saltHex, authVerifierHash, unlockVerifierHash, pinHash, or recoveryHash.
     */
    fun toPublicWireJson(): org.json.JSONObject = org.json.JSONObject().apply {
        put("username", username)
        put("displayName", displayName)
        put("nodeId", nodeId)
        put("publicKeyBase64", publicKeyBase64)
        put("claimedAt", claimedAt)
        put("v", claimVersion.coerceAtLeast(3))
        if (signatureBase64.isNotBlank()) put("sig", signatureBase64)
        if (spkId.isNotBlank()) put("spkId", spkId)
        if (spkPublicKeyBase64.isNotBlank()) put("spkPub", spkPublicKeyBase64)
        if (spkSignatureBase64.isNotBlank()) put("spkSig", spkSignatureBase64)
    }

    /**
     * Relay registration/update representation transmitted ONLY over HTTPS to the lockout-protected
     * Cloudflare Worker (/v1/users/claim and authenticated PUT /v1/users/:username).
     * Never exposes raw local pinHash or recoveryHash.
     */
    fun toRelayClaimJson(): org.json.JSONObject = org.json.JSONObject().apply {
        put("username", username)
        put("displayName", displayName)
        put("nodeId", nodeId)
        put("publicKeyBase64", publicKeyBase64)
        put("saltHex", saltHex)
        put("claimedAt", claimedAt)
        put("v", claimVersion.coerceAtLeast(3))
        if (pinVault.isNotBlank()) put("pinVault", pinVault)
        if (recoveryVault.isNotBlank()) put("recoveryVault", recoveryVault)
        if (authVerifierHash.isNotBlank()) put("authVerifierHash", authVerifierHash)
        if (unlockVerifierHash.isNotBlank()) put("unlockVerifierHash", unlockVerifierHash)
        if (signatureBase64.isNotBlank()) put("sig", signatureBase64)
        if (spkId.isNotBlank()) put("spkId", spkId)
        if (spkPublicKeyBase64.isNotBlank()) put("spkPub", spkPublicKeyBase64)
        if (spkSignatureBase64.isNotBlank()) put("spkSig", spkSignatureBase64)
    }

    companion object {
        fun fromJson(obj: org.json.JSONObject): UsernameClaimRecord? {
            val uname = TacticalE2eeManager.normalizeUsername(obj.optString("username"))
            val nid = obj.optString("nodeId").trim()
            if (uname.length < 3 || nid.isBlank()) return null
            return UsernameClaimRecord(
                username = uname,
                displayName = obj.optString("displayName").ifBlank { "@$uname" },
                nodeId = nid,
                publicKeyBase64 = obj.optString("publicKeyBase64", obj.optString("publicKeyB64", "")),
                saltHex = obj.optString("saltHex", ""),
                pinHash = obj.optString("pinHash", ""),
                recoveryHash = obj.optString("recoveryHash", ""),
                claimedAt = obj.optLong("claimedAt", 0L),
                claimVersion = obj.optInt("v", if (obj.has("pinVault") || obj.has("sig")) 2 else 1),
                pinVault = obj.optString("pinVault", ""),
                recoveryVault = obj.optString("recoveryVault", ""),
                authVerifierHash = obj.optString("authVerifierHash", ""),
                unlockVerifierHash = obj.optString("unlockVerifierHash", ""),
                signatureBase64 = obj.optString("sig", obj.optString("signatureB64", "")),
                spkId = obj.optString("spkId", ""),
                spkPublicKeyBase64 = obj.optString("spkPub", obj.optString("spkPublicKeyBase64", "")),
                spkSignatureBase64 = obj.optString("spkSig", obj.optString("spkSignatureBase64", ""))
            )
        }
    }
}

object TacticalE2eeManager {

    private val secureRandom = SecureRandom()
    private const val EC_CURVE_NAME = "secp256r1"
    private const val ECDH_KDF_INFO = "PULSEMESH_ECDH_HKDF_V2"
    private const val VOICE_KDF_INFO = "PULSEMESH_VOICE_SRTP_V2"
    private const val CHANNEL_TOPIC_SALT = "PULSEMESH_TOPIC_V2:"
    private const val CHANNEL_AES_SALT = "PULSEMESH_CHANNEL_AES_V2:"
    private const val CHANNEL_KEY_KDF_SALT_V3 = "PULSEMESH_CHANNEL_ENC_KEY_V3"
    private const val CHANNEL_TOPIC_KDF_SALT_V3 = "PULSEMESH_CHANNEL_TOPIC_KDF_V3"
    private const val CHANNEL_KDF_ITERATIONS = 210_000
    private const val LEGACY_DEFAULT_CHANNEL_PASSPHRASE = "pulsemesh-tactical"
    private const val USER_CLAIM_TOPIC_SALT = "PULSEMESH_USER_CLAIM_V1:"

    private const val DM_PREFIX_ECDH = "E2EE_ECDH_V2:"
    private const val GROUP_WRAP_PREFIX = "GW2:"
    private const val GROUP_MSG_PREFIX = "GRP_AES_V2:"
    const val CHANNEL_PREFIX_V3 = "PM3:"
    const val CHANNEL_KEY_PREFIX = "PMCK3:"

    /**
     * The one channel key every PulseMesh phone uses unless a team key was scanned from a QR code.
     * It is public (it ships in the open-source app), so it only lets phones find each other on the relay
     * channel. It does not protect that channel's content (presence, shared location) from anyone running
     * PulseMesh or from the relay. Direct chats use their own end-to-end keys and are not affected.
     */
    const val APP_WIDE_CHANNEL_KEY = "PMCK3:vrlL4A+QwIBtJRup+JhN4eg6qWY0Cl6Qmx6AwlTYaR8="
    private const val CHANNEL_PREFIX = "PM2:"
    private const val USER_INBOX_ECDH_PREFIX = "PMU2:"
    private const val VAULT_PREFIX_V3 = "PV3:"
    private const val VAULT_PREFIX_V2 = "PV2:"
    private const val VAULT_PREFIX_LEGACY = "PV1:"
    private const val BACKUP_PREFIX = "PMB1:"
    private const val BACKUP_CHUNK_PREFIX = "PMB1C:"

    const val MIN_VAULT_PASSPHRASE_LENGTH = 12
    const val PBKDF2_ITERATIONS = 600_000
    private const val PBKDF2_LEGACY_ITERATIONS = 65_536

    private val DEFAULT_DM_AAD = "PM_DM_V2".toByteArray(Charsets.UTF_8)
    private val DEFAULT_GROUP_AAD = "PM_GROUP_V2".toByteArray(Charsets.UTF_8)
    private val DEFAULT_CHANNEL_AAD = "PM_CHAN_V2".toByteArray(Charsets.UTF_8)

    /**
     * Generates a real Elliptic Curve Diffie-Hellman (ECDH P-256 / secp256r1) KeyPair
     * using standard Android java.security APIs. Keys are Base64 encoded X.509 / PKCS#8.
     */
    fun generateKeyPair(seed: String? = null): E2eeKeyPair {
        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(ECGenParameterSpec(EC_CURVE_NAME), secureRandom)
        val kp = kpg.generateKeyPair()

        val pubB64 = Base64.encodeToString(kp.public.encoded, Base64.NO_WRAP)
        val privB64 = Base64.encodeToString(kp.private.encoded, Base64.NO_WRAP)
        val fp = deriveFingerprint(pubB64)

        return E2eeKeyPair(
            privateKeyHex = privB64,
            publicKeyHex = pubB64,
            fingerprint = fp
        )
    }

    fun isValidEcPublicKeyBase64(pubKeyBase64: String): Boolean {
        if (pubKeyBase64.isBlank()) return false
        return runCatching {
            val bytes = Base64.decode(pubKeyBase64.trim(), Base64.DEFAULT)
            KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(bytes))
            true
        }.getOrDefault(false)
    }

    fun isValidEcPrivateKeyBase64(privKeyBase64: String): Boolean {
        if (privKeyBase64.isBlank()) return false
        return runCatching {
            val bytes = Base64.decode(privKeyBase64.trim(), Base64.DEFAULT)
            KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(bytes))
            true
        }.getOrDefault(false)
    }

    /**
     * Derives a collision-resistant 64-bit Node ID (`0x` + 16 uppercase hex chars) from the
     * SHA-256 digest of the device's X.509 EC public key.
     */
    fun derive64BitNodeId(publicKeyBase64: String): String {
        val rawBytes = runCatching { Base64.decode(publicKeyBase64.trim(), Base64.DEFAULT) }
            .getOrElse { publicKeyBase64.trim().toByteArray(Charsets.UTF_8) }
        val hash = MessageDigest.getInstance("SHA-256").digest(rawBytes)
        return "0x" + bytesToHex(hash.copyOfRange(0, 8))
    }

    /**
     * Formats 64-bit (`0x16HEX`) or legacy 16-bit (`0x4HEX`) Node IDs into compact badges for tight UI chips.
     */
    fun shortNodeTag(nodeId: String): String {
        val hex = nodeId.trim().uppercase().removePrefix("0X")
        return when {
            hex.length >= 12 -> "${hex.take(4)}·${hex.takeLast(4)}"
            hex.isNotBlank() -> hex
            else -> "0000"
        }
    }

    fun deriveFingerprint(publicKeyBase64: String): String {
        val rawBytes = runCatching { Base64.decode(publicKeyBase64.trim(), Base64.DEFAULT) }
            .getOrElse { publicKeyBase64.toByteArray(Charsets.UTF_8) }
        val hash = MessageDigest.getInstance("SHA-256").digest(rawBytes)
        return format12HexFingerprint(hash)
    }

    fun computePairwiseSafetyFingerprint(pubKeyABase64: String, pubKeyBBase64: String): String {
        if (pubKeyABase64.isBlank() || pubKeyBBase64.isBlank()) return ""
        val bytesA = runCatching { Base64.decode(pubKeyABase64.trim(), Base64.DEFAULT) }
            .getOrElse { pubKeyABase64.toByteArray(Charsets.UTF_8) }
        val bytesB = runCatching { Base64.decode(pubKeyBBase64.trim(), Base64.DEFAULT) }
            .getOrElse { pubKeyBBase64.toByteArray(Charsets.UTF_8) }

        val cmp = compareByteArraysUnsigned(bytesA, bytesB)
        val first = if (cmp <= 0) bytesA else bytesB
        val second = if (cmp <= 0) bytesB else bytesA

        val md = MessageDigest.getInstance("SHA-256")
        md.update(first)
        md.update(second)
        return format12HexFingerprint(md.digest())
    }

    private fun format12HexFingerprint(hash: ByteArray): String {
        val hex = StringBuilder(12)
        for (i in 0 until 6) {
            hex.append(String.format("%02X", hash[i]))
        }
        val raw = hex.toString()
        return "${raw.substring(0, 4)}-${raw.substring(4, 8)}-${raw.substring(8, 12)}"
    }

    private fun compareByteArraysUnsigned(a: ByteArray, b: ByteArray): Int {
        val minLen = minOf(a.size, b.size)
        for (i in 0 until minLen) {
            val ua = a[i].toInt() and 0xFF
            val ub = b[i].toInt() and 0xFF
            if (ua != ub) return ua.compareTo(ub)
        }
        return a.size.compareTo(b.size)
    }

    fun deriveNodeIdFromCallsign(callsign: String): String {
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(callsign.trim().uppercase().toByteArray(Charsets.UTF_8))
        return "0x" + bytesToHex(hash.copyOfRange(0, 8))
    }

    /**
     * Computes ECDH P-256 raw shared secret bytes between my private key and peer public key.
     */
    fun computeEcdhSharedSecret(myPrivateKeyBase64: String, peerPublicKeyBase64: String): ByteArray {
        val kf = KeyFactory.getInstance("EC")
        val privBytes = Base64.decode(myPrivateKeyBase64.trim(), Base64.DEFAULT)
        val pubBytes = Base64.decode(peerPublicKeyBase64.trim(), Base64.DEFAULT)
        val privKey = kf.generatePrivate(PKCS8EncodedKeySpec(privBytes))
        val pubKey = kf.generatePublic(X509EncodedKeySpec(pubBytes))

        val ka = KeyAgreement.getInstance("ECDH")
        ka.init(privKey)
        ka.doPhase(pubKey, true)
        return ka.generateSecret()
    }

    /**
     * Derives a 256-bit AES SecretKey via real ECDH P-256 KeyAgreement + RFC 5869 HKDF-SHA256.
     */
    fun deriveEcdhAesKey(myPrivateKeyBase64: String, peerPublicKeyBase64: String): SecretKey {
        val sharedSecret = computeEcdhSharedSecret(myPrivateKeyBase64, peerPublicKeyBase64)
        val derivedKey = DoubleRatchetEngine.hkdfDeriveKey(
            ikm = sharedSecret,
            info = ECDH_KDF_INFO.toByteArray(Charsets.UTF_8),
            length = 32
        )
        return SecretKeySpec(derivedKey, "AES")
    }

    /**
     * Encrypts a 1-on-1 DM using ECDH P-256 + HKDF-SHA256 + AES-256-GCM with AAD binding.
     * Fails closed (returns null) if keys are missing/invalid; never downgrades to plaintext.
     */
    fun encryptDmWithEcdh(
        plaintext: String,
        myPrivateKeyBase64: String,
        peerPublicKeyBase64: String,
        aad: ByteArray = DEFAULT_DM_AAD
    ): String? {
        if (!isValidEcPrivateKeyBase64(myPrivateKeyBase64) || !isValidEcPublicKeyBase64(peerPublicKeyBase64)) {
            return null
        }
        return runCatching {
            val secretKey = deriveEcdhAesKey(myPrivateKeyBase64, peerPublicKeyBase64)
            DM_PREFIX_ECDH + encryptAesGcmBase64(plaintext.toByteArray(Charsets.UTF_8), secretKey, aad)
        }.getOrNull()
    }

    /**
     * Decrypts a 1-on-1 DM encrypted with ECDH P-256 + AES-256-GCM or Double Ratchet (`PMDR2:`).
     * Strictly rejects unencrypted payloads (zero downgrade policy).
     */
    fun decryptDmWithEcdh(
        payload: String,
        myPrivateKeyBase64: String,
        peerPublicKeyBase64: String,
        aad: ByteArray = DEFAULT_DM_AAD
    ): String {
        val trimmed = payload.trim()
        if (trimmed.isBlank()) return ""
        if (!trimmed.startsWith(DM_PREFIX_ECDH)) {
            return "[Encrypted / Key Verification Failed]"
        }
        if (!isValidEcPrivateKeyBase64(myPrivateKeyBase64) || !isValidEcPublicKeyBase64(peerPublicKeyBase64)) {
            return "[Key Exchange Pending / Decryption Failed]"
        }
        return runCatching {
            val secretKey = deriveEcdhAesKey(myPrivateKeyBase64, peerPublicKeyBase64)
            val b64 = trimmed.removePrefix(DM_PREFIX_ECDH)
            val plainBytes = decryptAesGcmBase64(b64, secretKey, aad)
            String(plainBytes, Charsets.UTF_8)
        }.getOrDefault("[Key Exchange Pending / Decryption Failed]")
    }

    // =========================================================================
    // RANDOM PER-GROUP SYMMETRIC KEY + SENDER-KEY ROTATION
    // =========================================================================

    fun generateGroupAesKeyBase64(): String {
        val keyBytes = ByteArray(32)
        secureRandom.nextBytes(keyBytes)
        return Base64.encodeToString(keyBytes, Base64.NO_WRAP)
    }

    fun rotateGroupKey(currentEpoch: Int): Pair<Int, String> {
        val nextEpoch = currentEpoch.coerceAtLeast(1) + 1
        return nextEpoch to generateMarkedGroupKeyBase64()
    }

    private fun groupKeyMark(random: ByteArray): ByteArray = java.security.MessageDigest.getInstance("SHA-256")
        .apply { update("PM_GROUP_KEY_V3".toByteArray()) }.digest(random).copyOf(8)

    /**
     * A group key of 2.5.0: 24 random bytes and 8 that mark them. The mark is inside the wrapped key, so an
     * invitation whose proof was stripped still shows that it was made with one. 2.4.9 sees an ordinary AES key.
     */
    fun generateMarkedGroupKeyBase64(): String {
        val random = ByteArray(24)
        secureRandom.nextBytes(random)
        return Base64.encodeToString(random + groupKeyMark(random), Base64.NO_WRAP)
    }

    fun isMarkedGroupKey(groupKeyBase64: String): Boolean = runCatching {
        val bytes = Base64.decode(groupKeyBase64.trim(), Base64.DEFAULT)
        bytes.size == 32 && java.security.MessageDigest.isEqual(groupKeyMark(bytes.copyOf(24)), bytes.copyOfRange(24, 32))
    }.getOrDefault(false)

    fun isValidGroupAesKeyBase64(groupKeyBase64: String): Boolean {
        if (groupKeyBase64.isBlank()) return false
        return runCatching {
            Base64.decode(groupKeyBase64.trim(), Base64.DEFAULT).size == 32
        }.getOrDefault(false)
    }

    fun wrapGroupKeyForMember(
        groupKeyBase64: String,
        myPrivateKeyBase64: String,
        memberPublicKeyBase64: String
    ): String? {
        if (!isValidGroupAesKeyBase64(groupKeyBase64)) return null
        if (!isValidEcPrivateKeyBase64(myPrivateKeyBase64) || !isValidEcPublicKeyBase64(memberPublicKeyBase64)) {
            return null
        }
        return runCatching {
            val groupRaw = Base64.decode(groupKeyBase64.trim(), Base64.DEFAULT)
            val kek = deriveEcdhAesKey(myPrivateKeyBase64, memberPublicKeyBase64)
            GROUP_WRAP_PREFIX + encryptAesGcmBase64(groupRaw, kek, DEFAULT_GROUP_AAD)
        }.getOrNull()
    }

    fun unwrapGroupKeyFromMember(
        wrappedPayload: String,
        myPrivateKeyBase64: String,
        senderPublicKeyBase64: String
    ): String? {
        val trimmed = wrappedPayload.trim()
        if (!trimmed.startsWith(GROUP_WRAP_PREFIX)) return null
        if (!isValidEcPrivateKeyBase64(myPrivateKeyBase64) || !isValidEcPublicKeyBase64(senderPublicKeyBase64)) {
            return null
        }
        return runCatching {
            val kek = deriveEcdhAesKey(myPrivateKeyBase64, senderPublicKeyBase64)
            val rawGroupKey = decryptAesGcmBase64(trimmed.removePrefix(GROUP_WRAP_PREFIX), kek, DEFAULT_GROUP_AAD)
            if (rawGroupKey.size != 32) return null
            Base64.encodeToString(rawGroupKey, Base64.NO_WRAP)
        }.getOrNull()
    }

    fun encryptWithGroupKey(
        plaintext: String,
        groupKeyBase64: String,
        aad: ByteArray = DEFAULT_GROUP_AAD
    ): String? {
        if (!isValidGroupAesKeyBase64(groupKeyBase64)) return null
        return runCatching {
            val keyBytes = Base64.decode(groupKeyBase64.trim(), Base64.DEFAULT)
            val key = SecretKeySpec(keyBytes, "AES")
            GROUP_MSG_PREFIX + encryptAesGcmBase64(plaintext.toByteArray(Charsets.UTF_8), key, aad)
        }.getOrNull()
    }

    fun decryptWithGroupKey(
        payload: String,
        groupKeyBase64: String,
        aad: ByteArray = DEFAULT_GROUP_AAD
    ): String {
        val trimmed = payload.trim()
        if (!trimmed.startsWith(GROUP_MSG_PREFIX)) {
            return "[Group Decryption Failed]"
        }
        if (!isValidGroupAesKeyBase64(groupKeyBase64)) return "[Group Key Missing / Decryption Failed]"
        return runCatching {
            val keyBytes = Base64.decode(groupKeyBase64.trim(), Base64.DEFAULT)
            val key = SecretKeySpec(keyBytes, "AES")
            val decrypted = decryptAesGcmBase64(trimmed.removePrefix(GROUP_MSG_PREFIX), key, aad)
            String(decrypted, Charsets.UTF_8)
        }.getOrDefault("[Group Decryption Failed]")
    }

    // =========================================================================
    // END-TO-END VOICE FRAME ENCRYPTION (SRTP-STYLE AES-256-GCM)
    // =========================================================================

    fun deriveVoiceSessionKey(
        callId: String,
        myPrivateKeyBase64: String,
        peerPublicKeyBase64: String
    ): SecretKey? {
        if (!isValidEcPrivateKeyBase64(myPrivateKeyBase64) || !isValidEcPublicKeyBase64(peerPublicKeyBase64)) {
            return null
        }
        return runCatching {
            val sharedSecret = computeEcdhSharedSecret(myPrivateKeyBase64, peerPublicKeyBase64)
            val info = "$VOICE_KDF_INFO:${callId.trim()}".toByteArray(Charsets.UTF_8)
            val keyBytes = DoubleRatchetEngine.hkdfDeriveKey(sharedSecret, info = info, length = 32)
            SecretKeySpec(keyBytes, "AES")
        }.getOrNull()
    }

    fun deriveGroupVoiceSessionKey(callId: String, groupKeyBase64: String): SecretKey? {
        if (!isValidGroupAesKeyBase64(groupKeyBase64)) return null
        return runCatching {
            val rawGroupKey = Base64.decode(groupKeyBase64.trim(), Base64.DEFAULT)
            val info = "$VOICE_KDF_INFO:GROUP:${callId.trim()}".toByteArray(Charsets.UTF_8)
            val keyBytes = DoubleRatchetEngine.hkdfDeriveKey(rawGroupKey, info = info, length = 32)
            SecretKeySpec(keyBytes, "AES")
        }.getOrNull()
    }

    private fun buildVoiceCounterNonce(callId: String, srcNodeId: String, seqNum: Int): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("${callId.trim()}|${srcNodeId.trim().uppercase()}".toByteArray(Charsets.UTF_8))
        val nonce = ByteArray(12)
        // First 4B deterministic call+sender salt, next 4B big-endian sequence counter, last 4B domain tag
        System.arraycopy(digest, 0, nonce, 0, 4)
        ByteBuffer.wrap(nonce, 4, 4).putInt(seqNum)
        System.arraycopy(digest, 4, nonce, 8, 4)
        return nonce
    }

    private fun buildVoiceAad(callId: String, srcNodeId: String, seqNum: Int): ByteArray {
        return "PMV2|${callId.trim()}|${srcNodeId.trim().uppercase()}|$seqNum".toByteArray(Charsets.UTF_8)
    }

    fun encryptVoiceFrame(
        sessionKey: SecretKey,
        callId: String,
        srcNodeId: String,
        seqNum: Int,
        audioBytes: ByteArray
    ): ByteArray {
        val nonce = buildVoiceCounterNonce(callId, srcNodeId, seqNum)
        val aad = buildVoiceAad(callId, srcNodeId, seqNum)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, sessionKey, GCMParameterSpec(128, nonce))
        cipher.updateAAD(aad)
        val ct = cipher.doFinal(audioBytes)
        val out = ByteArray(nonce.size + ct.size)
        System.arraycopy(nonce, 0, out, 0, nonce.size)
        System.arraycopy(ct, 0, out, nonce.size, ct.size)
        return out
    }

    fun decryptVoiceFrame(
        sessionKey: SecretKey,
        callId: String,
        srcNodeId: String,
        seqNum: Int,
        encryptedPacket: ByteArray
    ): ByteArray? {
        if (encryptedPacket.size <= 12) return null
        return runCatching {
            val nonce = encryptedPacket.copyOfRange(0, 12)
            val ct = encryptedPacket.copyOfRange(12, encryptedPacket.size)
            val aad = buildVoiceAad(callId, srcNodeId, seqNum)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, sessionKey, GCMParameterSpec(128, nonce))
            cipher.updateAAD(aad)
            cipher.doFinal(ct)
        }.getOrNull()
    }

    // =========================================================================
    // ENCRYPTED HYBRID CHANNEL (PM3: STRETCHED KDF + DOMAIN-SEPARATED TOPIC)
    // =========================================================================

    private val DEFAULT_CHANNEL_AAD_V3 = "PM_CHANNEL_V3".toByteArray(Charsets.UTF_8)
    private val channelKeyCache = java.util.concurrent.ConcurrentHashMap<String, ByteArray>()
    private val channelTopicCache = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun generateRandomChannelKey(): String {
        val raw = ByteArray(32)
        secureRandom.nextBytes(raw)
        return CHANNEL_KEY_PREFIX + Base64.encodeToString(raw, Base64.NO_WRAP)
    }

    fun isRandomChannelKey(secret: String): Boolean {
        val trimmed = secret.trim()
        if (!trimmed.startsWith(CHANNEL_KEY_PREFIX)) return false
        return runCatching {
            Base64.decode(trimmed.removePrefix(CHANNEL_KEY_PREFIX), Base64.DEFAULT).size == 32
        }.getOrDefault(false)
    }

    fun isValidChannelSecret(secret: String): Boolean {
        val trimmed = secret.trim()
        if (trimmed.isEmpty()) return false
        if (trimmed.equals(LEGACY_DEFAULT_CHANNEL_PASSPHRASE, ignoreCase = true)) return false
        if (isRandomChannelKey(trimmed)) return true
        return trimmed.length in 8..128
    }

    private fun deriveChannelKdfBytes(secret: String, saltLabel: String, outputBytes: Int, iterations: Int = CHANNEL_KDF_ITERATIONS): ByteArray {
        val clean = secret.trim()
        require(isValidChannelSecret(clean)) {
            "Channel key/passphrase must be configured (8+ chars or generated PMCK3: key; default passphrase is forbidden)"
        }
        if (isRandomChannelKey(clean)) {
            val raw32 = Base64.decode(clean.removePrefix(CHANNEL_KEY_PREFIX), Base64.DEFAULT)
            return DoubleRatchetEngine.hkdfDeriveKey(
                ikm = raw32,
                salt = saltLabel.toByteArray(Charsets.UTF_8),
                info = "PM_CHANNEL_RAW_V3:$saltLabel".toByteArray(Charsets.UTF_8),
                length = outputBytes
            )
        }
        val saltBytes = saltLabel.toByteArray(Charsets.UTF_8)
        return derivePbkdf2HmacSha256Bytes(clean, saltBytes, iterations, outputBytes)
    }

    /**
     * Derives an ntfy.sh relay topic using a slow KDF and a domain-separated salt independent of
     * the channel AES-256-GCM encryption key. Returns "" if no valid channel passphrase/key is set.
     */
    fun deriveHashedNtfyTopic(meshPassphrase: String): String {
        val clean = meshPassphrase.trim()
        if (!isValidChannelSecret(clean)) return ""
        return channelTopicCache.getOrPut(clean) {
            val topicBytes = deriveChannelKdfBytes(clean, CHANNEL_TOPIC_KDF_SALT_V3, 16)
            "pm3_" + bytesToLowerHex(topicBytes).take(24)
        }
    }

    fun deriveChannelAesKey(meshPassphrase: String): SecretKey {
        val clean = meshPassphrase.trim()
        require(isValidChannelSecret(clean)) {
            "Channel passphrase or random PMCK3: key required"
        }
        val keyBytes = channelKeyCache.getOrPut(clean) {
            deriveChannelKdfBytes(clean, CHANNEL_KEY_KDF_SALT_V3, 32)
        }
        return SecretKeySpec(keyBytes, "AES")
    }

    private fun deriveLegacyV2ChannelAesKey(meshPassphrase: String): SecretKey {
        val clean = meshPassphrase.trim()
        require(clean.isNotEmpty() && !clean.equals(LEGACY_DEFAULT_CHANNEL_PASSPHRASE, ignoreCase = true)) {
            "Legacy channel passphrase required"
        }
        val keyBytes = MessageDigest.getInstance("SHA-256")
            .digest((CHANNEL_AES_SALT + clean).toByteArray(Charsets.UTF_8))
        return SecretKeySpec(keyBytes, "AES")
    }

    fun encryptChannelPayload(jsonString: String, meshPassphrase: String): String {
        val clean = meshPassphrase.trim()
        if (!isValidChannelSecret(clean)) return ""
        val key = deriveChannelAesKey(clean)
        return CHANNEL_PREFIX_V3 + encryptAesGcmBase64(jsonString.toByteArray(Charsets.UTF_8), key, DEFAULT_CHANNEL_AAD_V3)
    }

    internal fun encryptLegacyV2ChannelForMigrationTest(jsonString: String, meshPassphrase: String): String {
        val key = deriveLegacyV2ChannelAesKey(meshPassphrase)
        return CHANNEL_PREFIX + encryptAesGcmBase64(jsonString.toByteArray(Charsets.UTF_8), key, DEFAULT_CHANNEL_AAD)
    }

    fun decryptChannelPayload(encryptedPayload: String, meshPassphrase: String): String? {
        val trimmed = encryptedPayload.trim()
        val clean = meshPassphrase.trim()
        if (clean.isEmpty() || clean.equals(LEGACY_DEFAULT_CHANNEL_PASSPHRASE, ignoreCase = true)) return null
        if (trimmed.startsWith(CHANNEL_PREFIX_V3)) {
            if (!isValidChannelSecret(clean)) return null
            return runCatching {
                val key = deriveChannelAesKey(clean)
                val plainBytes = decryptAesGcmBase64(trimmed.removePrefix(CHANNEL_PREFIX_V3), key, DEFAULT_CHANNEL_AAD_V3)
                String(plainBytes, Charsets.UTF_8)
            }.getOrNull()
        }
        if (trimmed.startsWith(CHANNEL_PREFIX)) {
            return runCatching {
                val key = deriveLegacyV2ChannelAesKey(clean)
                val plainBytes = decryptAesGcmBase64(trimmed.removePrefix(CHANNEL_PREFIX), key, DEFAULT_CHANNEL_AAD)
                String(plainBytes, Charsets.UTF_8)
            }.getOrNull()
        }
        return null
    }

    // =========================================================================
    // UNIQUE USERNAME RESERVATION, STRONG VAULT & 128-BIT RECOVERY KEYS
    // =========================================================================

    fun normalizeUsername(raw: String): String {
        return raw.trim()
            .removePrefix("@")
            .lowercase()
            .replace(Regex("[^a-z0-9_-]"), "")
            .take(24)
    }

    fun isValidUsername(raw: String): Boolean {
        val norm = normalizeUsername(raw)
        return norm.length in 3..24
    }

    private val WEAK_COMMON_PASSPHRASES = setOf(
        "password1234", "password12345", "1234567890ab", "qwertyuiop12",
        "pulsemesh123", "letmein12345", "changeme1234", "admin1234567"
    )

    /**
     * Strong vault passphrase check required whenever deriving a key that protects an identity private key:
     * - Minimum 12 characters (up to 128)
     * - Never purely numeric (numeric PINs are restricted strictly to local device AppLockManager)
     * - At least 4 distinct characters and not a trivial common passphrase
     */
    fun isValidVaultPassphrase(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.length !in MIN_VAULT_PASSPHRASE_LENGTH..128) return false
        if (trimmed.all { it.isDigit() }) return false
        if (trimmed.toSet().size < 4) return false
        if (WEAK_COMMON_PASSPHRASES.contains(trimmed.lowercase())) return false
        return true
    }

    fun isValidRecoveryKey(raw: String): Boolean {
        val norm = normalizeRecoveryKey(raw)
        return norm.startsWith("PMRK") && norm.length == 36 &&
            norm.removePrefix("PMRK").all { it.isDigit() || it in 'A'..'F' }
    }

    fun isStrongVaultDerivationSecret(raw: String): Boolean {
        return isValidVaultPassphrase(raw) || isValidRecoveryKey(raw)
    }

    /**
     * Account vault secret validator for new Sign Up / vault creation across Android, Web/iPhone PWA, and Relay:
     * strictly requires a strong passphrase (>= 12 characters, non-numeric). Short PINs are rejected.
     */
    fun isValidUniversalAccountSecret(raw: String): Boolean {
        return isValidVaultPassphrase(raw)
    }

    /**
     * Legacy unlock validator used ONLY when unlocking an existing pre-PV3 account during Log In / migration,
     * so users who previously created PV1:/PV2: vaults with 4-8 digit PINs or 6-11 char passwords can unlock and migrate.
     */
    fun isValidLegacyAccountSecret(raw: String): Boolean {
        val trimmed = raw.trim()
        return isValidVaultPassphrase(trimmed) ||
            isValidRecoveryKey(trimmed) ||
            trimmed.matches(Regex("^\\d{4,8}$")) ||
            trimmed.length in 6..128
    }

    /**
     * Local-only App Lock PIN validator (strictly for AppLockManager local screen unlock; NEVER used for vault KDF).
     */
    fun isValidLocalAppLockPin(raw: String): Boolean {
        val trimmed = raw.trim()
        return trimmed.length in 4..32
    }

    fun isValidAccountPin(raw: String): Boolean {
        return isValidVaultPassphrase(raw)
    }

    fun generateAccountSaltHex(): String {
        val bytes = ByteArray(16)
        secureRandom.nextBytes(bytes)
        return bytesToLowerHex(bytes)
    }

    /**
     * Generates a cryptographically random 128-bit Recovery Key formatted as 8 hex quartets:
     * `PMRK-XXXX-XXXX-XXXX-XXXX-XXXX-XXXX-XXXX-XXXX`.
     */
    fun generateRecoveryKey(): String {
        val bytes = ByteArray(16)
        secureRandom.nextBytes(bytes)
        val hex = bytesToHex(bytes)
        val groups = (0 until 32 step 4).map { idx -> hex.substring(idx, idx + 4) }
        return "PMRK-${groups.joinToString("-")}"
    }

    fun normalizeRecoveryKey(raw: String): String {
        return raw.trim().uppercase().replace(Regex("[^A-Z0-9]"), "")
    }

    fun hashAccountPin(username: String, saltHex: String, pin: String): String {
        val norm = normalizeUsername(username)
        val cleanPin = pin.trim()
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("PIN:$norm:$saltHex:$cleanPin".toByteArray(Charsets.UTF_8))
        return bytesToLowerHex(digest)
    }

    fun hashRecoveryKey(username: String, recoveryKey: String): String {
        val norm = normalizeUsername(username)
        val cleanKey = normalizeRecoveryKey(recoveryKey)
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("RK:$norm:$cleanKey".toByteArray(Charsets.UTF_8))
        return bytesToLowerHex(digest)
    }

    fun deriveUsernameClaimTopic(username: String): String {
        val norm = normalizeUsername(username)
        val hash = MessageDigest.getInstance("SHA-256")
            .digest((USER_CLAIM_TOPIC_SALT + norm).toByteArray(Charsets.UTF_8))
        return "pm_reg_" + bytesToLowerHex(hash).take(20)
    }

    // =========================================================================
    // VAULT KDF (600,000 ITERATIONS), UNLOCK PROOF & AUTH TOKEN HASHING
    // =========================================================================

    fun generateAuthToken(): String {
        val bytes = ByteArray(32)
        secureRandom.nextBytes(bytes)
        return bytesToLowerHex(bytes)
    }

    fun hashAuthToken(authToken: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(("PM_AUTH_V2:" + authToken.trim()).toByteArray(Charsets.UTF_8))
        return bytesToLowerHex(digest)
    }

    fun deriveVaultUnlockProof(username: String, secret: String): String {
        val norm = normalizeUsername(username)
        val salt = "PM_UNLOCK_SALT_V3:$norm"
        val key = derivePbkdf2AesKey(norm, salt, secret.trim(), iterations = PBKDF2_ITERATIONS)
        return bytesToLowerHex(key.encoded)
    }

    /**
     * Pre-v2.1.6 legacy 100,000-iteration unlock proof used strictly as a secondary recovery proof
     * so accounts registered before the 600,000-iteration alignment can still unlock and migrate.
     */
    fun deriveLegacy100kVaultUnlockProof(username: String, secret: String): String {
        val norm = normalizeUsername(username)
        val salt = "PM_UNLOCK_SALT_V3:$norm"
        val key = derivePbkdf2AesKey(norm, salt, secret.trim(), iterations = 100_000)
        return bytesToLowerHex(key.encoded)
    }

    fun hashVaultUnlockProof(unlockProof: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(("PM_VAULT_PROOF_V3:" + unlockProof.trim()).toByteArray(Charsets.UTF_8))
        return bytesToLowerHex(digest)
    }

    /**
     * Pure-Kotlin RFC 8018 Section 5.2 PBKDF2-HMAC-SHA256 over platform `HmacSHA256` (Android API 1+).
     * Guarantees byte-identical vault, backup, channel, and app-lock keys across API 24-25 and API 26+
     * with ZERO silent fallback to weaker algorithms such as PBKDF2WithHmacSHA1.
     */
    fun pbkdf2HmacSha256(
        password: ByteArray,
        salt: ByteArray,
        iterations: Int,
        keyLengthBytes: Int
    ): ByteArray {
        require(iterations > 0) { "PBKDF2 iterations must be positive" }
        require(keyLengthBytes > 0) { "PBKDF2 key length must be positive" }
        val hLen = 32
        val blockCount = (keyLengthBytes + hLen - 1) / hLen
        val out = ByteArray(keyLengthBytes)
        val mac = javax.crypto.Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(password, "HmacSHA256"))
        val intBlock = ByteArray(4)
        var offset = 0
        for (blockIdx in 1..blockCount) {
            intBlock[0] = (blockIdx ushr 24).toByte()
            intBlock[1] = (blockIdx ushr 16).toByte()
            intBlock[2] = (blockIdx ushr 8).toByte()
            intBlock[3] = blockIdx.toByte()

            mac.update(salt)
            mac.update(intBlock)
            var u = mac.doFinal()
            val t = u.copyOf()
            for (i in 1 until iterations) {
                u = mac.doFinal(u)
                for (j in 0 until hLen) {
                    t[j] = (t[j].toInt() xor u[j].toInt()).toByte()
                }
            }
            val copyLen = minOf(hLen, keyLengthBytes - offset)
            System.arraycopy(t, 0, out, offset, copyLen)
            offset += copyLen
        }
        return out
    }

    /**
     * Derives PBKDF2-HMAC-SHA256 key material portably across Android API 24-36+:
     * Uses native JCA `PBKDF2WithHmacSHA256` on API 26+ and RFC 8018 [pbkdf2HmacSha256] on API 24-25.
     * NEVER falls back to PBKDF2WithHmacSHA1.
     */
    fun derivePbkdf2HmacSha256Bytes(
        secret: String,
        salt: ByteArray,
        iterations: Int,
        keyLengthBytes: Int = 32
    ): ByteArray {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            val chars = secret.toCharArray()
            val spec = PBEKeySpec(chars, salt, iterations, keyLengthBytes * 8)
            return try {
                SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            } finally {
                spec.clearPassword()
                chars.fill('\u0000')
            }
        }
        val passBytes = secret.toByteArray(Charsets.UTF_8)
        return try {
            pbkdf2HmacSha256(passBytes, salt, iterations, keyLengthBytes)
        } finally {
            passBytes.fill(0)
        }
    }

    private fun derivePbkdf2AesKeyWithDomain(
        domainPrefix: String,
        username: String,
        saltHex: String,
        secret: String,
        iterations: Int = PBKDF2_ITERATIONS
    ): SecretKey {
        val norm = normalizeUsername(username)
        val saltBytes = "$domainPrefix:$norm:$saltHex".toByteArray(Charsets.UTF_8)
        val keyBytes = derivePbkdf2HmacSha256Bytes(secret, saltBytes, iterations, 32)
        return SecretKeySpec(keyBytes, "AES")
    }

    private fun derivePbkdf2AesKey(
        username: String,
        saltHex: String,
        secret: String,
        iterations: Int = PBKDF2_ITERATIONS
    ): SecretKey = derivePbkdf2AesKeyWithDomain("PM_VAULT_V2", username, saltHex, secret, iterations)

    fun encryptAccountVault(
        username: String,
        saltHex: String,
        secret: String,
        payload: AccountVaultPayload
    ): String {
        val cleanSecret = secret.trim()
        require(isStrongVaultDerivationSecret(cleanSecret)) {
            "Vault key derivation requires a passphrase of at least $MIN_VAULT_PASSPHRASE_LENGTH characters (non-numeric) or a 128-bit Recovery Key"
        }
        val norm = normalizeUsername(username)
        val key = derivePbkdf2AesKeyWithDomain("PM_VAULT_V3", norm, saltHex, cleanSecret, PBKDF2_ITERATIONS)
        val json = org.json.JSONObject().apply {
            put("priv", payload.privateKeyBase64)
            put("pub", payload.publicKeyBase64)
            put("nid", payload.nodeId)
            put("dn", payload.displayName)
            put("tok", payload.authToken)
            if (payload.recoveryKey.isNotBlank()) put("rk", payload.recoveryKey)
            put("ep", payload.encryptionKeyEpoch.coerceAtLeast(1))
        }.toString()
        val aad = "PM_VAULT_AAD_V3:$norm:$saltHex".toByteArray(Charsets.UTF_8)
        return VAULT_PREFIX_V3 + encryptAesGcmBase64(json.toByteArray(Charsets.UTF_8), key, aad)
    }

    /**
     * Test-only helper to generate a legacy PV2: vault vector so automated regression suites can verify
     * backward-compatible decryption for pre-PV3 users migrating from older short secrets.
     */
    internal fun encryptLegacyV2VaultForMigrationTest(
        username: String,
        saltHex: String,
        legacySecret: String,
        payload: AccountVaultPayload
    ): String {
        val norm = normalizeUsername(username)
        val key = derivePbkdf2AesKeyWithDomain("PM_VAULT_V2", norm, saltHex, legacySecret.trim(), PBKDF2_ITERATIONS)
        val json = org.json.JSONObject().apply {
            put("priv", payload.privateKeyBase64)
            put("pub", payload.publicKeyBase64)
            put("nid", payload.nodeId)
            put("dn", payload.displayName)
            put("tok", payload.authToken)
            if (payload.recoveryKey.isNotBlank()) put("rk", payload.recoveryKey)
            put("ep", payload.encryptionKeyEpoch.coerceAtLeast(1))
        }.toString()
        val aad = "PM_VAULT_V3:$norm:$saltHex".toByteArray(Charsets.UTF_8)
        return VAULT_PREFIX_V2 + encryptAesGcmBase64(json.toByteArray(Charsets.UTF_8), key, aad)
    }

    fun decryptAccountVault(
        username: String,
        saltHex: String,
        secret: String,
        encryptedVault: String
    ): AccountVaultPayload? {
        val trimmed = encryptedVault.trim()
        val norm = normalizeUsername(username)
        val cleanSecret = secret.trim()
        if (saltHex.isBlank() || cleanSecret.isBlank()) return null

        val isV3 = trimmed.startsWith(VAULT_PREFIX_V3)
        val isV2 = trimmed.startsWith(VAULT_PREFIX_V2)
        val isLegacyV1 = trimmed.startsWith(VAULT_PREFIX_LEGACY)
        if (!isV3 && !isV2 && !isLegacyV1) return null

        return runCatching {
            val iterations = if (isLegacyV1) PBKDF2_LEGACY_ITERATIONS else PBKDF2_ITERATIONS
            val saltDomain = if (isV3) "PM_VAULT_V3" else "PM_VAULT_V2"
            val aad = when {
                isV3 -> "PM_VAULT_AAD_V3:$norm:$saltHex".toByteArray(Charsets.UTF_8)
                isV2 -> "PM_VAULT_V3:$norm:$saltHex".toByteArray(Charsets.UTF_8)
                else -> ByteArray(0)
            }
            val prefix = when {
                isV3 -> VAULT_PREFIX_V3
                isV2 -> VAULT_PREFIX_V2
                else -> VAULT_PREFIX_LEGACY
            }
            val key = derivePbkdf2AesKeyWithDomain(saltDomain, norm, saltHex, cleanSecret, iterations)
            val plainBytes = decryptAesGcmBase64(trimmed.removePrefix(prefix), key, aad)
            val obj = org.json.JSONObject(String(plainBytes, Charsets.UTF_8))
            val priv = obj.optString("priv")
            val pub = obj.optString("pub")
            val nid = obj.optString("nid")
            if (!isValidEcPrivateKeyBase64(priv) || !isValidEcPublicKeyBase64(pub) || nid.isBlank()) {
                return@runCatching null
            }
            AccountVaultPayload(
                privateKeyBase64 = priv,
                publicKeyBase64 = pub,
                nodeId = nid,
                displayName = obj.optString("dn").ifBlank { "@$norm" },
                authToken = obj.optString("tok", ""),
                recoveryKey = obj.optString("rk", ""),
                encryptionKeyEpoch = obj.optInt("ep", 1).coerceAtLeast(1)
            )
        }.getOrNull()
    }

    private fun canonicalClaimSigningString(
        username: String,
        nodeId: String,
        publicKeyBase64: String,
        claimedAt: Long
    ): String = "PM_CLAIM_V2|${normalizeUsername(username)}|${nodeId.trim()}|${publicKeyBase64.trim()}|$claimedAt"

    fun signMessageWithEcKey(privateKeyBase64: String, message: String): String {
        if (!isValidEcPrivateKeyBase64(privateKeyBase64)) return ""
        return runCatching {
            val privBytes = Base64.decode(privateKeyBase64.trim(), Base64.DEFAULT)
            val privKey = KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(privBytes))
            val sig = Signature.getInstance("SHA256withECDSA")
            sig.initSign(privKey, secureRandom)
            sig.update(message.toByteArray(Charsets.UTF_8))
            Base64.encodeToString(sig.sign(), Base64.NO_WRAP)
        }.getOrDefault("")
    }

    private fun p1363ToDer(raw: ByteArray): ByteArray {
        if (raw.size != 64 || raw[0] == 0x30.toByte()) return raw
        fun encodePositiveInt(slice: ByteArray): ByteArray {
            var start = 0
            while (start < slice.lastIndex && slice[start] == 0.toByte()) start++
            val trimmed = slice.copyOfRange(start, slice.size)
            val needsZeroPad = (trimmed[0].toInt() and 0x80) != 0
            val intBody = if (needsZeroPad) ByteArray(1) + trimmed else trimmed
            return byteArrayOf(0x02, intBody.size.toByte()) + intBody
        }
        val rDer = encodePositiveInt(raw.copyOfRange(0, 32))
        val sDer = encodePositiveInt(raw.copyOfRange(32, 64))
        val seqLen = rDer.size + sDer.size
        return byteArrayOf(0x30, seqLen.toByte()) + rDer + sDer
    }

    fun verifyEcSignature(publicKeyBase64: String, message: String, signatureBase64: String): Boolean {
        if (!isValidEcPublicKeyBase64(publicKeyBase64) || signatureBase64.isBlank()) return false
        return runCatching {
            val pubBytes = Base64.decode(publicKeyBase64.trim(), Base64.DEFAULT)
            val pubKey = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(pubBytes))
            val rawSigBytes = Base64.decode(signatureBase64.trim(), Base64.DEFAULT)
            val derSigBytes = if (rawSigBytes.size == 64 && rawSigBytes[0] != 0x30.toByte()) {
                p1363ToDer(rawSigBytes)
            } else {
                rawSigBytes
            }
            val sig = Signature.getInstance("SHA256withECDSA")
            sig.initVerify(pubKey)
            sig.update(message.toByteArray(Charsets.UTF_8))
            sig.verify(derSigBytes)
        }.getOrDefault(false)
    }

    fun canonicalSignedPreKeyString(spkId: String, spkPublicKeyBase64: String): String =
        "PM_SPK_V3|${spkId.trim()}|${spkPublicKeyBase64.trim()}"

    fun generateSignedPreKey(
        identityPrivateKeyBase64: String,
        spkIdOverride: String = "",
        createdAtMs: Long = System.currentTimeMillis()
    ): SignedPreKeyRecord {
        require(isValidEcPrivateKeyBase64(identityPrivateKeyBase64)) {
            "Valid EC P-256 identity private key required to sign prekey"
        }
        val spkPair = generateKeyPair()
        val spkId = spkIdOverride.trim().ifBlank {
            val idBytes = ByteArray(4)
            secureRandom.nextBytes(idBytes)
            bytesToHex(idBytes)
        }
        val transcript = canonicalSignedPreKeyString(spkId, spkPair.publicKeyBase64)
        val sigB64 = signMessageWithEcKey(identityPrivateKeyBase64, transcript)
        require(sigB64.isNotBlank()) { "Failed to sign P-256 prekey" }
        return SignedPreKeyRecord(
            spkId = spkId,
            publicKeyBase64 = spkPair.publicKeyBase64,
            privateKeyBase64 = spkPair.privateKeyBase64,
            signatureBase64 = sigB64,
            createdAtMs = createdAtMs
        )
    }

    fun verifySignedPreKey(
        identityPublicKeyBase64: String,
        spkId: String,
        spkPublicKeyBase64: String,
        signatureBase64: String
    ): Boolean {
        val cleanId = spkId.trim()
        if (cleanId.length !in 4..32 || !cleanId.all { it.isLetterOrDigit() || it == '_' || it == '-' }) {
            return false
        }
        if (!isValidEcPublicKeyBase64(identityPublicKeyBase64) || !isValidEcPublicKeyBase64(spkPublicKeyBase64)) {
            return false
        }
        val transcript = canonicalSignedPreKeyString(cleanId, spkPublicKeyBase64)
        return verifyEcSignature(identityPublicKeyBase64, transcript, signatureBase64)
    }

    fun buildKeyAnnouncePayload(
        identityPublicKeyBase64: String,
        signedPreKey: SignedPreKeyRecord?
    ): String {
        val cleanIk = identityPublicKeyBase64.trim()
        if (signedPreKey == null || signedPreKey.spkId.isBlank() || signedPreKey.publicKeyBase64.isBlank()) {
            return cleanIk
        }
        return org.json.JSONObject().apply {
            put("v", 3)
            put("ik", cleanIk)
            put("spkId", signedPreKey.spkId)
            put("spkPub", signedPreKey.publicKeyBase64)
            put("spkSig", signedPreKey.signatureBase64)
        }.toString()
    }

    fun parseKeyAnnouncePayload(rawPayload: String, fallbackSenderPubKey: String = ""): ParsedKeyAnnounce? {
        val trimmed = rawPayload.trim()
        if (trimmed.startsWith("{")) {
            val parsed = runCatching {
                val obj = org.json.JSONObject(trimmed)
                val ik = obj.optString("ik", fallbackSenderPubKey).trim()
                if (!isValidEcPublicKeyBase64(ik)) return@runCatching null
                ParsedKeyAnnounce(
                    identityPublicKeyBase64 = ik,
                    spkId = obj.optString("spkId", "").trim(),
                    spkPublicKeyBase64 = obj.optString("spkPub", "").trim(),
                    spkSignatureBase64 = obj.optString("spkSig", "").trim()
                )
            }.getOrNull()
            if (parsed != null) return parsed
        }
        val legacyIk = fallbackSenderPubKey.trim().ifBlank { trimmed }
        if (!isValidEcPublicKeyBase64(legacyIk)) return null
        return ParsedKeyAnnounce(identityPublicKeyBase64 = legacyIk)
    }

    fun signUsernameClaim(
        record: UsernameClaimRecord,
        privateKeyBase64: String
    ): UsernameClaimRecord {
        val msg = canonicalClaimSigningString(
            record.username,
            record.nodeId,
            record.publicKeyBase64,
            record.claimedAt
        )
        val sigB64 = signMessageWithEcKey(privateKeyBase64, msg)
        return record.copy(claimVersion = 2, signatureBase64 = sigB64)
    }

    fun verifyUsernameClaimSignature(record: UsernameClaimRecord): Boolean {
        if (record.signatureBase64.isBlank() || record.publicKeyBase64.isBlank()) return false
        val msg = canonicalClaimSigningString(
            record.username,
            record.nodeId,
            record.publicKeyBase64,
            record.claimedAt
        )
        return verifyEcSignature(record.publicKeyBase64, msg, record.signatureBase64)
    }

    fun deriveUsernameBackupTopic(
        username: String,
        authVerifierHash: String,
        publicKeyBase64: String
    ): String {
        val norm = normalizeUsername(username)
        val anchor = authVerifierHash.trim().ifBlank { publicKeyBase64.trim() }
        val hash = MessageDigest.getInstance("SHA-256")
            .digest("PULSEMESH_BACKUP_TOPIC_V1:$norm:$anchor".toByteArray(Charsets.UTF_8))
        val hex = hash.take(16).joinToString("") { "%02x".format(it) }
        return "pulsemesh_bk_$hex"
    }

    private fun deriveBackupAesKey(privateKeyBase64: String, saltHex: String): SecretKey {
        val keyBytes = DoubleRatchetEngine.hkdfDeriveKey(
            ikm = privateKeyBase64.trim().toByteArray(Charsets.UTF_8),
            salt = saltHex.trim().toByteArray(Charsets.UTF_8),
            info = "PULSEMESH_BACKUP_HKDF_V2".toByteArray(Charsets.UTF_8),
            length = 32
        )
        return SecretKeySpec(keyBytes, "AES")
    }

    fun encryptAccountBackup(
        snapshotJson: String,
        privateKeyBase64: String,
        saltHex: String
    ): String {
        if (!isValidEcPrivateKeyBase64(privateKeyBase64)) return ""
        return runCatching {
            val baos = ByteArrayOutputStream()
            GZIPOutputStream(baos).use { gz ->
                gz.write(snapshotJson.toByteArray(Charsets.UTF_8))
            }
            val key = deriveBackupAesKey(privateKeyBase64, saltHex)
            val aad = "PM_BACKUP:${saltHex.trim()}".toByteArray(Charsets.UTF_8)
            BACKUP_PREFIX + encryptAesGcmBase64(baos.toByteArray(), key, aad)
        }.getOrDefault("")
    }

    fun decryptAccountBackup(
        encryptedBackup: String,
        privateKeyBase64: String,
        saltHex: String
    ): String? {
        val trimmed = encryptedBackup.trim()
        if (!trimmed.startsWith(BACKUP_PREFIX) || !isValidEcPrivateKeyBase64(privateKeyBase64)) return null
        return runCatching {
            val key = deriveBackupAesKey(privateKeyBase64, saltHex)
            val aad = "PM_BACKUP:${saltHex.trim()}".toByteArray(Charsets.UTF_8)
            val gzipBytes = decryptAesGcmBase64(trimmed.removePrefix(BACKUP_PREFIX), key, aad)
            GZIPInputStream(ByteArrayInputStream(gzipBytes)).use { gz ->
                gz.readBytes().toString(Charsets.UTF_8)
            }
        }.getOrNull()
    }

    fun splitBackupIntoChunks(
        encryptedBackup: String,
        syncId: String,
        chunkSize: Int = 2800
    ): List<String> {
        val trimmed = encryptedBackup.trim()
        if (!trimmed.startsWith(BACKUP_PREFIX)) return emptyList()
        if (trimmed.length <= chunkSize) return listOf(trimmed)
        val total = (trimmed.length + chunkSize - 1) / chunkSize
        val chunks = ArrayList<String>(total)
        for (i in 0 until total) {
            val start = i * chunkSize
            val end = minOf(trimmed.length, start + chunkSize)
            chunks.add("$BACKUP_CHUNK_PREFIX$syncId:${i + 1}/$total:${trimmed.substring(start, end)}")
        }
        return chunks
    }

    fun reassembleBackupChunks(messages: List<String>): String? {
        var latestFull: String? = null
        val chunkGroups = LinkedHashMap<String, Pair<Int, MutableMap<Int, String>>>()
        for (raw in messages) {
            val msg = raw.trim()
            if (msg.startsWith(BACKUP_PREFIX)) {
                latestFull = msg
            } else if (msg.startsWith(BACKUP_CHUNK_PREFIX)) {
                val body = msg.removePrefix(BACKUP_CHUNK_PREFIX)
                val firstColon = body.indexOf(':')
                val secondColon = if (firstColon > 0) body.indexOf(':', firstColon + 1) else -1
                if (firstColon <= 0 || secondColon <= firstColon) continue
                val syncId = body.substring(0, firstColon)
                val frac = body.substring(firstColon + 1, secondColon)
                val slash = frac.indexOf('/')
                if (slash <= 0) continue
                val idx = frac.substring(0, slash).toIntOrNull() ?: continue
                val total = frac.substring(slash + 1).toIntOrNull() ?: continue
                if (idx !in 1..total || total <= 0) continue
                val slice = body.substring(secondColon + 1)
                val group = chunkGroups.getOrPut(syncId) { total to HashMap() }
                group.second[idx] = slice
                if (group.second.size == group.first) {
                    val assembled = buildString {
                        for (k in 1..group.first) {
                            append(group.second[k].orEmpty())
                        }
                    }
                    if (assembled.startsWith(BACKUP_PREFIX)) {
                        latestFull = assembled
                    }
                }
            }
        }
        return latestFull
    }

    private fun deriveInboxEcdhKey(
        privKeyBase64: String,
        pubKeyBase64: String,
        recipientUsername: String
    ): SecretKey {
        val shared = computeEcdhSharedSecret(privKeyBase64, pubKeyBase64)
        val norm = normalizeUsername(recipientUsername)
        val keyBytes = DoubleRatchetEngine.hkdfDeriveKey(
            ikm = shared,
            salt = norm.toByteArray(Charsets.UTF_8),
            info = "PULSEMESH_INBOX_HKDF_V2:$norm".toByteArray(Charsets.UTF_8),
            length = 32
        )
        return SecretKeySpec(keyBytes, "AES")
    }

    /**
     * Encrypts an async username inbox envelope strictly via Ephemeral-Static ECDH + HKDF-SHA256 +
     * AES-256-GCM ("PMU2:") with AAD binding. Refuses to encrypt without a valid recipient EC public key
     * (legacy PMU1 downgrade removed).
     */
    fun encryptUsernameInboxEnvelope(
        jsonString: String,
        recipientPublicKeyBase64: String,
        recipientUsername: String
    ): String {
        if (!isValidEcPublicKeyBase64(recipientPublicKeyBase64)) return ""
        val normRecipient = normalizeUsername(recipientUsername)
        return runCatching {
            val eph = generateKeyPair()
            val aesKey = deriveInboxEcdhKey(
                eph.privateKeyBase64,
                recipientPublicKeyBase64,
                normRecipient
            )
            val aad = "PMU2:$normRecipient:${eph.publicKeyBase64}".toByteArray(Charsets.UTF_8)
            val cipherB64 = encryptAesGcmBase64(jsonString.toByteArray(Charsets.UTF_8), aesKey, aad)
            "$USER_INBOX_ECDH_PREFIX${eph.publicKeyBase64}:$cipherB64"
        }.getOrDefault("")
    }

    /**
     * Strictly decrypts PMU2 (Ephemeral-Static ECDH) envelopes; legacy unauthenticated PMU1 payloads are rejected.
     */
    fun decryptUsernameInboxEnvelope(
        encryptedPayload: String,
        myPrivateKeyBase64: String,
        myUsername: String
    ): String? {
        val trimmed = encryptedPayload.trim()
        if (!trimmed.startsWith(USER_INBOX_ECDH_PREFIX)) return null
        if (!isValidEcPrivateKeyBase64(myPrivateKeyBase64)) return null
        val normUser = normalizeUsername(myUsername)
        val body = trimmed.removePrefix(USER_INBOX_ECDH_PREFIX)
        val sepIdx = body.indexOf(':')
        if (sepIdx <= 0 || sepIdx >= body.lastIndex) return null
        val ephPubB64 = body.substring(0, sepIdx)
        val cipherB64 = body.substring(sepIdx + 1)
        if (!isValidEcPublicKeyBase64(ephPubB64)) return null
        return runCatching {
            val aesKey = deriveInboxEcdhKey(myPrivateKeyBase64, ephPubB64, normUser)
            val aad = "PMU2:$normUser:$ephPubB64".toByteArray(Charsets.UTF_8)
            val plainBytes = decryptAesGcmBase64(cipherB64, aesKey, aad)
            String(plainBytes, Charsets.UTF_8)
        }.getOrNull()
    }

    // =========================================================================
    // SHARED CHANNEL AEAD PRIMITIVES (ZERO PLAINTEXT FALLBACK)
    // =========================================================================

    fun encrypt(
        plaintext: String,
        sharedSecretHex: String,
        senderFingerprint: String
    ): EncryptedPayload {
        val keyBytes = hexToBytes(sharedSecretHex.padEnd(64, '0').take(64))
        val secretKey: SecretKey = SecretKeySpec(keyBytes, "AES")

        val nonce = ByteArray(12)
        secureRandom.nextBytes(nonce)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(128, nonce))
        val aad = "PM_TACNET_V2:${senderFingerprint.trim()}".toByteArray(Charsets.UTF_8)
        cipher.updateAAD(aad)

        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val ctHex = bytesToHex(ciphertext)
        val nonceHex = bytesToHex(nonce)

        val macDigest = MessageDigest.getInstance("SHA-256").digest(ciphertext)
        val macTagHex = String.format("0x%02X%02X", macDigest[0], macDigest[1])

        return EncryptedPayload(
            ciphertextHex = ctHex,
            nonceHex = nonceHex,
            macTagHex = macTagHex,
            senderFingerprint = senderFingerprint
        )
    }

    fun decrypt(
        encrypted: EncryptedPayload,
        sharedSecretHex: String
    ): String {
        return try {
            val keyBytes = hexToBytes(sharedSecretHex.padEnd(64, '0').take(64))
            val secretKey: SecretKey = SecretKeySpec(keyBytes, "AES")

            val nonce = hexToBytes(encrypted.nonceHex)
            val ciphertext = hexToBytes(encrypted.ciphertextHex)

            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(128, nonce))
            val aad = "PM_TACNET_V2:${encrypted.senderFingerprint.trim()}".toByteArray(Charsets.UTF_8)
            cipher.updateAAD(aad)

            val decrypted = cipher.doFinal(ciphertext)
            String(decrypted, Charsets.UTF_8)
        } catch (_: Exception) {
            "[E2EE DECRYPT ERROR / INVALID KEY]"
        }
    }

    fun encryptAesGcmBase64(
        plaintextBytes: ByteArray,
        key: SecretKey,
        aad: ByteArray = ByteArray(0)
    ): String {
        val iv = ByteArray(12)
        secureRandom.nextBytes(iv)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
        if (aad.isNotEmpty()) cipher.updateAAD(aad)
        val ciphertextWithTag = cipher.doFinal(plaintextBytes)
        val combined = ByteArray(iv.size + ciphertextWithTag.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(ciphertextWithTag, 0, combined, iv.size, ciphertextWithTag.size)
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    fun decryptAesGcmBase64(
        base64Data: String,
        key: SecretKey,
        aad: ByteArray = ByteArray(0)
    ): ByteArray {
        val combined = Base64.decode(base64Data, Base64.DEFAULT)
        require(combined.size > 12) { "Ciphertext too short" }
        val iv = ByteArray(12)
        System.arraycopy(combined, 0, iv, 0, 12)
        val ciphertextWithTag = ByteArray(combined.size - 12)
        System.arraycopy(combined, 12, ciphertextWithTag, 0, ciphertextWithTag.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
        if (aad.isNotEmpty()) cipher.updateAAD(aad)
        return cipher.doFinal(ciphertextWithTag)
    }

    private val HEX_CHARS_UPPER = "0123456789ABCDEF".toCharArray()
    private val HEX_CHARS_LOWER = "0123456789abcdef".toCharArray()

    // =========================================================================
    // PER-PAIR LOCAL LINK SECRETS & HKDF WI-FI KEY EXPANSION (v2.1.8 Task 1)
    // =========================================================================

    private const val LINK_SALT_PREFIX_V1 = "PM_LINK_SALT_V1|"
    private const val WIFI_AWARE_PSK_INFO_V1 = "PULSEMESH_WIFI_AWARE_PSK_V1"
    private const val WIFI_DIRECT_SSID_INFO_V1 = "PULSEMESH_WIFI_DIRECT_SSID_V1"
    private const val WIFI_DIRECT_PASS_INFO_V1 = "PULSEMESH_WIFI_DIRECT_PASS_V1"

    /** Generates a 256-bit CSPRNG per-pair link secret (URL-safe Base64 without padding, 43 chars). */
    fun generatePairLinkSecretBase64(): String {
        val raw = ByteArray(32)
        secureRandom.nextBytes(raw)
        return Base64.encodeToString(raw, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    /** Generates a fresh 128-bit CSPRNG session salt/nonce (32 uppercase hex chars) for per-session HKDF expansion. */
    fun generateLinkSessionSalt(): String {
        val raw = ByteArray(16)
        secureRandom.nextBytes(raw)
        return bytesToHex(raw)
    }

    fun decodePairLinkSecretBytes(secretB64: String): ByteArray? {
        val clean = secretB64.trim()
        if (clean.length < 40 || clean.length > 128) return null
        val standard = clean.replace('-', '+').replace('_', '/').let { s ->
            val rem = s.length % 4
            if (rem == 0) s else s + "=".repeat(4 - rem)
        }
        val decoded = runCatching { Base64.decode(standard, Base64.DEFAULT) }.getOrNull() ?: return null
        return if (decoded.size >= 32) decoded else null
    }

    fun isValidPairLinkSecret(secretB64: String): Boolean = decodePairLinkSecretBytes(secretB64) != null

    /**
     * Expands a 256-bit per-pair link secret into a 32-character URL-safe WPA2/WPA3-PSK passphrase
     * for Wi-Fi Aware (NAN) data-path negotiation. Never uses hardcoded or beacon-derived secrets.
     */
    fun deriveWifiAwarePassphrase(pairSecretB64: String, sessionSalt: String = ""): String {
        val ikm = decodePairLinkSecretBytes(pairSecretB64)
            ?: throw IllegalArgumentException("Valid 256-bit per-pair link secret required for Wi-Fi Aware PSK")
        val salt = "$LINK_SALT_PREFIX_V1${sessionSalt.trim()}".toByteArray(Charsets.UTF_8)
        val out = DoubleRatchetEngine.hkdfDeriveKey(
            ikm = ikm,
            salt = salt,
            info = WIFI_AWARE_PSK_INFO_V1.toByteArray(Charsets.UTF_8),
            length = 24
        )
        return Base64.encodeToString(out, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    /**
     * Expands a 256-bit host/pair link secret and per-session salt into an unpredictable Wi-Fi Direct
     * group name (`DIRECT-PM-<8HEX>`) and 24-character high-entropy passphrase.
     * Never derives credentials from `nodeId` or any beacon field.
     */
    fun deriveWifiDirectGroupCredentials(groupSecretB64: String, sessionSalt: String): Pair<String, String> {
        val ikm = decodePairLinkSecretBytes(groupSecretB64)
            ?: throw IllegalArgumentException("Valid 256-bit link secret required for Wi-Fi Direct credentials")
        val cleanSalt = sessionSalt.trim()
        require(cleanSalt.isNotEmpty()) { "Per-session salt required for Wi-Fi Direct credentials" }
        val salt = "$LINK_SALT_PREFIX_V1$cleanSalt".toByteArray(Charsets.UTF_8)
        val ssidBytes = DoubleRatchetEngine.hkdfDeriveKey(
            ikm = ikm,
            salt = salt,
            info = WIFI_DIRECT_SSID_INFO_V1.toByteArray(Charsets.UTF_8),
            length = 6
        )
        val passBytes = DoubleRatchetEngine.hkdfDeriveKey(
            ikm = ikm,
            salt = salt,
            info = WIFI_DIRECT_PASS_INFO_V1.toByteArray(Charsets.UTF_8),
            length = 18
        )
        val ssid = "DIRECT-PM-${bytesToHex(ssidBytes).take(8)}"
        val passphrase = Base64.encodeToString(passBytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        return Pair(ssid, passphrase)
    }

    private fun bytesToHex(bytes: ByteArray): String {
        val out = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            out[i * 2] = HEX_CHARS_UPPER[v ushr 4]
            out[i * 2 + 1] = HEX_CHARS_UPPER[v and 0x0F]
        }
        return String(out)
    }

    private fun bytesToLowerHex(bytes: ByteArray): String {
        val out = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            out[i * 2] = HEX_CHARS_LOWER[v ushr 4]
            out[i * 2 + 1] = HEX_CHARS_LOWER[v and 0x0F]
        }
        return String(out)
    }

    private fun hexToBytes(hex: String): ByteArray {
        val len = hex.length
        val data = ByteArray(len / 2)
        var i = 0
        while (i < len) {
            data[i / 2] = ((Character.digit(hex[i], 16) shl 4) +
                Character.digit(hex[i + 1], 16)).toByte()
            i += 2
        }
        return data
    }
}
