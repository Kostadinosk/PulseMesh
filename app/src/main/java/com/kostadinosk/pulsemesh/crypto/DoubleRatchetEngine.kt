// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.crypto

import android.util.Base64
import org.json.JSONObject
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Signal-style Double Ratchet Engine over ECDH P-256 (`secp256r1`) + RFC 5869 HKDF-SHA256 + AES-256-GCM.
 *
 * Provides per-message Forward Secrecy and Post-Compromise Break-In Recovery (`PMDR2:` envelopes),
 * out-of-order skipped message key caching (up to 100 skipped keys per session), and AEAD AAD
 * authentication over envelope metadata.
 */
object DoubleRatchetEngine {
    private const val MAX_ANSWERED_HANDSHAKES = 16
    private const val MAX_OPENED_FIRST = 2000

    const val ENVELOPE_PREFIX_V3 = "PMDR3:"
    const val ENVELOPE_PREFIX = "PMDR2:"
    private const val EC_CURVE = "secp256r1"
    private const val MAX_SKIP = 100
    private const val X3DH_INFO_V3 = "PULSEMESH_X3DH_P256_V3"
    private const val KDF_RK_INFO_V3 = "PULSEMESH_DR_RK_V3"
    private const val KDF_RK_INFO = "PULSEMESH_DR_RK_V2"
    private const val KDF_CK_MSG_LABEL = 0x01
    private const val KDF_CK_NEXT_LABEL = 0x02

    private val secureRandom = SecureRandom()

    data class RatchetSessionState(
        val peerId: String,
        val rootKeyB64: String,
        val sendChainKeyB64: String,
        val recvChainKeyB64: String,
        val dhLocalPrivB64: String,
        val dhLocalPubB64: String,
        val dhRemotePubB64: String,
        val sendN: Int = 0,
        val recvN: Int = 0,
        val prevSendN: Int = 0,
        val skippedKeys: LinkedHashMap<String, String> = LinkedHashMap(),
        val protocolVersion: Int = 2,
        val pendingIkPubB64: String = "",
        val pendingEkPubB64: String = "",
        val pendingSpkId: String = "",
        /** Ephemeral keys of the handshakes this side answered. One of them never starts the session again. */
        val answeredHandshakes: List<String> = emptyList()
    ) {
        fun toJsonString(): String = JSONObject().apply {
            put("peerId", peerId)
            put("pv", protocolVersion)
            put("rk", rootKeyB64)
            put("cks", sendChainKeyB64)
            put("ckr", recvChainKeyB64)
            put("dhsPriv", dhLocalPrivB64)
            put("dhsPub", dhLocalPubB64)
            put("dhrPub", dhRemotePubB64)
            put("ns", sendN)
            put("nr", recvN)
            put("pn", prevSendN)
            if (pendingIkPubB64.isNotBlank()) put("pik", pendingIkPubB64)
            if (pendingEkPubB64.isNotBlank()) put("pek", pendingEkPubB64)
            if (pendingSpkId.isNotBlank()) put("pspk", pendingSpkId)
            val sk = JSONObject()
            for ((k, v) in skippedKeys) sk.put(k, v)
            put("skipped", sk)
            if (answeredHandshakes.isNotEmpty()) put("hs", org.json.JSONArray(answeredHandshakes))
        }.toString()

        companion object {
            fun fromJsonString(raw: String): RatchetSessionState? {
                return runCatching {
                    val obj = JSONObject(raw)
                    val peerId = obj.optString("peerId")
                    val rk = obj.optString("rk")
                    val dhsPriv = obj.optString("dhsPriv")
                    val dhsPub = obj.optString("dhsPub")
                    if (peerId.isBlank() || rk.isBlank() || dhsPriv.isBlank() || dhsPub.isBlank()) {
                        return@runCatching null
                    }
                    val skipped = LinkedHashMap<String, String>()
                    obj.optJSONObject("skipped")?.let { skObj ->
                        val keys = skObj.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            val v = skObj.optString(k)
                            if (v.isNotBlank()) skipped[k] = v
                        }
                    }
                    RatchetSessionState(
                        peerId = peerId,
                        rootKeyB64 = rk,
                        sendChainKeyB64 = obj.optString("cks", ""),
                        recvChainKeyB64 = obj.optString("ckr", ""),
                        dhLocalPrivB64 = dhsPriv,
                        dhLocalPubB64 = dhsPub,
                        dhRemotePubB64 = obj.optString("dhrPub", ""),
                        sendN = obj.optInt("ns", 0),
                        recvN = obj.optInt("nr", 0),
                        prevSendN = obj.optInt("pn", 0),
                        answeredHandshakes = obj.optJSONArray("hs")?.let { a -> List(a.length()) { a.optString(it) } }.orEmpty(),
                        skippedKeys = skipped,
                        protocolVersion = obj.optInt("pv", 2).coerceIn(2, 3),
                        pendingIkPubB64 = obj.optString("pik", ""),
                        pendingEkPubB64 = obj.optString("pek", ""),
                        pendingSpkId = obj.optString("pspk", "")
                    )
                }.getOrNull()
            }
        }
    }

    private val sessions = ConcurrentHashMap<String, RatchetSessionState>()

    var onSessionUpdated: ((peerId: String, stateJson: String) -> Unit)? = null

    private fun normPeer(peerId: String): String =
        peerId.trim().uppercase().removePrefix("0X").removePrefix("NODE-").removePrefix("PEER-")

    // =========================================================================
    // RFC 5869 HKDF-SHA256
    // =========================================================================

    fun hkdfExtract(salt: ByteArray, ikm: ByteArray): ByteArray {
        val actualSalt = if (salt.isEmpty()) ByteArray(32) else salt
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(actualSalt, "HmacSHA256"))
        return mac.doFinal(ikm)
    }

    fun hkdfExpand(prk: ByteArray, info: ByteArray, length: Int): ByteArray {
        require(length in 1..(255 * 32)) { "Invalid HKDF length: $length" }
        val mac = Mac.getInstance("HmacSHA256")
        val keySpec = SecretKeySpec(prk, "HmacSHA256")
        val result = ByteArray(length)
        var t = ByteArray(0)
        var offset = 0
        var counter = 1
        while (offset < length) {
            mac.init(keySpec)
            mac.update(t)
            mac.update(info)
            mac.update(counter.toByte())
            t = mac.doFinal()
            val copyLen = minOf(t.size, length - offset)
            System.arraycopy(t, 0, result, offset, copyLen)
            offset += copyLen
            counter++
        }
        return result
    }

    fun hkdfDeriveKey(
        ikm: ByteArray,
        salt: ByteArray = ByteArray(0),
        info: ByteArray,
        length: Int = 32
    ): ByteArray {
        val prk = hkdfExtract(salt, ikm)
        return hkdfExpand(prk, info, length)
    }

    // =========================================================================
    // ECDH & CHAIN KDF HELPERS
    // =========================================================================

    private fun generateEcKeyPair(): Pair<String, String> {
        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(ECGenParameterSpec(EC_CURVE), secureRandom)
        val kp = kpg.generateKeyPair()
        val privB64 = Base64.encodeToString(kp.private.encoded, Base64.NO_WRAP)
        val pubB64 = Base64.encodeToString(kp.public.encoded, Base64.NO_WRAP)
        return privB64 to pubB64
    }

    private fun ecdhSharedSecret(privB64: String, pubB64: String): ByteArray {
        val kf = KeyFactory.getInstance("EC")
        val priv = kf.generatePrivate(PKCS8EncodedKeySpec(Base64.decode(privB64, Base64.DEFAULT)))
        val pub = kf.generatePublic(X509EncodedKeySpec(Base64.decode(pubB64, Base64.DEFAULT)))
        val ka = KeyAgreement.getInstance("ECDH")
        ka.init(priv)
        ka.doPhase(pub, true)
        return ka.generateSecret()
    }

    private fun kdfRootKey(rootKey: ByteArray, dhOut: ByteArray, protocolVersion: Int = 2): Pair<ByteArray, ByteArray> {
        val infoStr = if (protocolVersion >= 3) KDF_RK_INFO_V3 else KDF_RK_INFO
        val out = hkdfDeriveKey(
            ikm = dhOut,
            salt = rootKey,
            info = infoStr.toByteArray(Charsets.UTF_8),
            length = 64
        )
        val newRoot = out.copyOfRange(0, 32)
        val newChain = out.copyOfRange(32, 64)
        return newRoot to newChain
    }

    private fun kdfChainKey(chainKey: ByteArray): Pair<ByteArray, ByteArray> {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(chainKey, "HmacSHA256"))
        val msgKey = mac.doFinal(byteArrayOf(KDF_CK_MSG_LABEL.toByte()))
        mac.init(SecretKeySpec(chainKey, "HmacSHA256"))
        val nextChain = mac.doFinal(byteArrayOf(KDF_CK_NEXT_LABEL.toByte()))
        return nextChain to msgKey
    }

    /**
     * Derives the 32-byte PMDR3 X3DH-P256 initial root key on the initiator side:
     *   DH1 = ECDH(IK_A_priv, SPK_B_pub)
     *   DH2 = ECDH(EK_A_priv, IK_B_pub)
     *   DH3 = ECDH(EK_A_priv, SPK_B_pub)
     *   IKM = (0xFF * 32) || DH1 || DH2 || DH3
     *   RK0 = HKDF-SHA256(IKM, salt = 0x00 * 32, info = "PULSEMESH_X3DH_P256_V3", len = 32)
     */
    fun deriveX3dhRootKeyInitiator(
        localIdentityPrivB64: String,
        peerIdentityPubB64: String,
        ephemeralPrivB64: String,
        peerSpkPubB64: String
    ): ByteArray {
        val dh1 = ecdhSharedSecret(localIdentityPrivB64, peerSpkPubB64)
        val dh2 = ecdhSharedSecret(ephemeralPrivB64, peerIdentityPubB64)
        val dh3 = ecdhSharedSecret(ephemeralPrivB64, peerSpkPubB64)
        val ikm = ByteArray(32 + dh1.size + dh2.size + dh3.size)
        java.util.Arrays.fill(ikm, 0, 32, 0xFF.toByte())
        System.arraycopy(dh1, 0, ikm, 32, dh1.size)
        System.arraycopy(dh2, 0, ikm, 32 + dh1.size, dh2.size)
        System.arraycopy(dh3, 0, ikm, 32 + dh1.size + dh2.size, dh3.size)
        return try {
            hkdfDeriveKey(
                ikm = ikm,
                salt = ByteArray(32),
                info = X3DH_INFO_V3.toByteArray(Charsets.UTF_8),
                length = 32
            )
        } finally {
            dh1.fill(0)
            dh2.fill(0)
            dh3.fill(0)
            ikm.fill(0)
        }
    }

    /**
     * Derives the 32-byte PMDR3 X3DH-P256 initial root key on the responder side:
     *   DH1 = ECDH(SPK_B_priv, IK_A_pub)
     *   DH2 = ECDH(IK_B_priv,  EK_A_pub)
     *   DH3 = ECDH(SPK_B_priv, EK_A_pub)
     */
    fun deriveX3dhRootKeyResponder(
        localIdentityPrivB64: String,
        localSpkPrivB64: String,
        peerIdentityPubB64: String,
        peerEphemeralPubB64: String
    ): ByteArray {
        val dh1 = ecdhSharedSecret(localSpkPrivB64, peerIdentityPubB64)
        val dh2 = ecdhSharedSecret(localIdentityPrivB64, peerEphemeralPubB64)
        val dh3 = ecdhSharedSecret(localSpkPrivB64, peerEphemeralPubB64)
        val ikm = ByteArray(32 + dh1.size + dh2.size + dh3.size)
        java.util.Arrays.fill(ikm, 0, 32, 0xFF.toByte())
        System.arraycopy(dh1, 0, ikm, 32, dh1.size)
        System.arraycopy(dh2, 0, ikm, 32 + dh1.size, dh2.size)
        System.arraycopy(dh3, 0, ikm, 32 + dh1.size + dh2.size, dh3.size)
        return try {
            hkdfDeriveKey(
                ikm = ikm,
                salt = ByteArray(32),
                info = X3DH_INFO_V3.toByteArray(Charsets.UTF_8),
                length = 32
            )
        } finally {
            dh1.fill(0)
            dh2.fill(0)
            dh3.fill(0)
            ikm.fill(0)
        }
    }

    // =========================================================================
    // SESSION MANAGEMENT & RATCHET OPERATIONS
    // =========================================================================

    /**
     * Initializes a PMDR3 session as initiator using the peer's ECDSA-signed prekey (`SPK_B`).
     * Verifies `SPK_B` signature against `peerIdentityPubB64`, generates a disposable ephemeral
     * keypair `EK_A` (whose private key is discarded immediately), and steps the initial sending
     * ratchet chain off `peerSpkPubB64` so `peerIdentityPubB64` never doubles as a ratchet key.
     */
    @Synchronized
    fun initSessionV3AsInitiator(
        peerId: String,
        localIdentityPrivB64: String,
        localIdentityPubB64: String,
        peerIdentityPubB64: String,
        peerSpkId: String,
        peerSpkPubB64: String,
        peerSpkSigB64: String,
        ephemeralKeyPairOverride: Pair<String, String>? = null,
        initialRatchetKeyPairOverride: Pair<String, String>? = null
    ): RatchetSessionState {
        if (!TacticalE2eeManager.verifySignedPreKey(
                identityPublicKeyBase64 = peerIdentityPubB64,
                spkId = peerSpkId,
                spkPublicKeyBase64 = peerSpkPubB64,
                signatureBase64 = peerSpkSigB64
            )
        ) {
            throw java.security.SignatureException("Peer signed prekey ECDSA verification failed")
        }
        val norm = normPeer(peerId)
        val (ekPriv, ekPub) = ephemeralKeyPairOverride ?: generateEcKeyPair()
        val initialRk = deriveX3dhRootKeyInitiator(
            localIdentityPrivB64 = localIdentityPrivB64,
            peerIdentityPubB64 = peerIdentityPubB64,
            ephemeralPrivB64 = ekPriv,
            peerSpkPubB64 = peerSpkPubB64
        )
        val (dhsPriv, dhsPub) = initialRatchetKeyPairOverride ?: generateEcKeyPair()
        val dhOut = ecdhSharedSecret(dhsPriv, peerSpkPubB64)
        val (newRk, sendCk) = kdfRootKey(initialRk, dhOut, protocolVersion = 3)
        initialRk.fill(0)
        dhOut.fill(0)

        val state = RatchetSessionState(
            peerId = norm,
            rootKeyB64 = Base64.encodeToString(newRk, Base64.NO_WRAP),
            sendChainKeyB64 = Base64.encodeToString(sendCk, Base64.NO_WRAP),
            recvChainKeyB64 = "",
            dhLocalPrivB64 = dhsPriv,
            dhLocalPubB64 = dhsPub,
            dhRemotePubB64 = peerSpkPubB64.trim(),
            sendN = 0,
            recvN = 0,
            prevSendN = 0,
            protocolVersion = 3,
            pendingIkPubB64 = localIdentityPubB64.trim(),
            pendingEkPubB64 = ekPub.trim(),
            pendingSpkId = peerSpkId.trim()
        )
        sessions[norm] = state
        onSessionUpdated?.invoke(norm, state.toJsonString())
        return state
    }

    @Synchronized
    fun initSessionAsInitiator(
        peerId: String,
        rootSharedSecret: ByteArray,
        peerDhPublicKeyBase64: String
    ): RatchetSessionState {
        val norm = normPeer(peerId)
        val (dhsPriv, dhsPub) = generateEcKeyPair()
        val dhOut = ecdhSharedSecret(dhsPriv, peerDhPublicKeyBase64)
        val initialRk = hkdfDeriveKey(rootSharedSecret, info = "PM_DR_INIT_RK".toByteArray(Charsets.UTF_8), length = 32)
        val (newRk, sendCk) = kdfRootKey(initialRk, dhOut, protocolVersion = 2)
        val state = RatchetSessionState(
            peerId = norm,
            rootKeyB64 = Base64.encodeToString(newRk, Base64.NO_WRAP),
            sendChainKeyB64 = Base64.encodeToString(sendCk, Base64.NO_WRAP),
            recvChainKeyB64 = "",
            dhLocalPrivB64 = dhsPriv,
            dhLocalPubB64 = dhsPub,
            dhRemotePubB64 = peerDhPublicKeyBase64.trim(),
            sendN = 0,
            recvN = 0,
            prevSendN = 0,
            protocolVersion = 2
        )
        sessions[norm] = state
        onSessionUpdated?.invoke(norm, state.toJsonString())
        return state
    }

    @Synchronized
    fun initSessionAsResponder(
        peerId: String,
        rootSharedSecret: ByteArray,
        localDhPrivateKeyBase64: String,
        localDhPublicKeyBase64: String
    ): RatchetSessionState {
        val norm = normPeer(peerId)
        val initialRk = hkdfDeriveKey(rootSharedSecret, info = "PM_DR_INIT_RK".toByteArray(Charsets.UTF_8), length = 32)
        val state = RatchetSessionState(
            peerId = norm,
            rootKeyB64 = Base64.encodeToString(initialRk, Base64.NO_WRAP),
            sendChainKeyB64 = "",
            recvChainKeyB64 = "",
            dhLocalPrivB64 = localDhPrivateKeyBase64.trim(),
            dhLocalPubB64 = localDhPublicKeyBase64.trim(),
            dhRemotePubB64 = "",
            sendN = 0,
            recvN = 0,
            prevSendN = 0,
            protocolVersion = 2
        )
        sessions[norm] = state
        onSessionUpdated?.invoke(norm, state.toJsonString())
        return state
    }

    @Synchronized
    fun hasSession(peerId: String): Boolean = sessions.containsKey(normPeer(peerId))

    /**
     * The first messages of a session that were opened, as hashes. A session that is dropped or healed forgets what
     * it answered, and such a message sent again could start it over.
     */
    private val openedFirst = LinkedHashSet<String>()

    /** Called with all of [openedFirst] when one is added, so that it survives a restart. */
    var onFirstMessageOpened: ((List<String>) -> Unit)? = null

    @Synchronized
    fun forgetOpenedFirst() = openedFirst.clear()

    @Synchronized
    fun restoreOpenedFirst(marks: List<String>) {
        openedFirst.addAll(marks.filter { it.isNotBlank() })
    }

    /** [start] is the handshake's ephemeral key, or for PMDR2 the ratchet key of the first chain. */
    private fun markOf(start: String, n: Int): String = java.security.MessageDigest.getInstance("SHA-256")
        .digest("$start|$n".toByteArray(Charsets.UTF_8)).take(12).joinToString("") { "%02x".format(it) }

    @Synchronized
    private fun wasOpened(start: String, n: Int): Boolean = markOf(start, n) in openedFirst

    /** A probe only proves a key; the message is opened for real afterwards. */
    private fun noteOpened(norm: String, start: String, n: Int) {
        if (norm.startsWith("PROBE-") || !openedFirst.add(markOf(start, n))) return
        while (openedFirst.size > MAX_OPENED_FIRST) openedFirst.remove(openedFirst.first())
        onFirstMessageOpened?.invoke(openedFirst.toList())
    }

    /** True if [payload] carries a handshake that this side has answered already. */
    fun isAnsweredHandshake(peerId: String, payload: String): Boolean = runCatching {
        val trimmed = payload.trim()
        val isV3 = trimmed.startsWith(ENVELOPE_PREFIX_V3)
        val raw = Base64.decode(trimmed.removePrefix(if (isV3) ENVELOPE_PREFIX_V3 else ENVELOPE_PREFIX), Base64.DEFAULT)
        val env = JSONObject(String(raw, Charsets.UTF_8))
        val ek = env.optString("ek").trim()
        val start = if (isV3) ek else env.optString("dh").trim()
        (start.isNotBlank() && wasOpened(start, env.optInt("n", -1))) ||
            ek.isNotBlank() && ek in sessions[normPeer(peerId)]?.answeredHandshakes.orEmpty()
    }.getOrDefault(false)

    @Synchronized
    fun getSessionProtocolVersion(peerId: String): Int? = sessions[normPeer(peerId)]?.protocolVersion

    @Synchronized
    fun removeSession(peerId: String) {
        sessions.remove(normPeer(peerId))
    }

    @Synchronized
    fun clearAllSessions() {
        sessions.clear()
    }

    @Synchronized
    fun exportSessionStateJson(peerId: String): String? = sessions[normPeer(peerId)]?.toJsonString()

    @Synchronized
    fun importSessionStateJson(peerId: String, rawJson: String): Boolean {
        val state = RatchetSessionState.fromJsonString(rawJson) ?: return false
        val norm = normPeer(peerId)
        sessions[norm] = state.copy(peerId = norm)
        return true
    }

    @Synchronized
    fun encrypt(
        peerId: String,
        plaintext: ByteArray,
        aad: ByteArray = ByteArray(0),
        ivOverride: ByteArray? = null
    ): String? {
        val norm = normPeer(peerId)
        var state = sessions[norm] ?: return null
        val pv = state.protocolVersion
        if (state.sendChainKeyB64.isBlank()) {
            if (state.dhRemotePubB64.isBlank()) return null
            val (dhsPriv, dhsPub) = generateEcKeyPair()
            val rk = Base64.decode(state.rootKeyB64, Base64.DEFAULT)
            val dhOut = ecdhSharedSecret(dhsPriv, state.dhRemotePubB64)
            val (newRk, newCks) = kdfRootKey(rk, dhOut, protocolVersion = pv)
            state = state.copy(
                rootKeyB64 = Base64.encodeToString(newRk, Base64.NO_WRAP),
                sendChainKeyB64 = Base64.encodeToString(newCks, Base64.NO_WRAP),
                dhLocalPrivB64 = dhsPriv,
                dhLocalPubB64 = dhsPub,
                prevSendN = state.sendN,
                sendN = 0
            )
        }

        val cks = Base64.decode(state.sendChainKeyB64, Base64.DEFAULT)
        val (nextCks, msgKey) = kdfChainKey(cks)
        val n = state.sendN

        val isV3 = pv >= 3
        val includeHandshake = isV3 &&
            state.recvChainKeyB64.isBlank() &&
            state.pendingEkPubB64.isNotBlank() &&
            state.pendingSpkId.isNotBlank()
        val hsIk = if (includeHandshake) state.pendingIkPubB64 else ""
        val hsEk = if (includeHandshake) state.pendingEkPubB64 else ""
        val hsSpkId = if (includeHandshake) state.pendingSpkId else ""

        val headerAad = if (isV3) {
            buildHeaderAadV3(hsIk, hsEk, hsSpkId, state.dhLocalPubB64, n, state.prevSendN, aad)
        } else {
            buildHeaderAad(state.dhLocalPubB64, n, state.prevSendN, aad)
        }

        val iv = if (ivOverride != null && ivOverride.size == 12) {
            ivOverride.copyOf()
        } else {
            ByteArray(12).also { secureRandom.nextBytes(it) }
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(msgKey, "AES"), GCMParameterSpec(128, iv))
        cipher.updateAAD(headerAad)
        val ciphertextWithTag = cipher.doFinal(plaintext)
        msgKey.fill(0)

        val combined = ByteArray(iv.size + ciphertextWithTag.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(ciphertextWithTag, 0, combined, iv.size, ciphertextWithTag.size)

        val updated = state.copy(
            sendChainKeyB64 = Base64.encodeToString(nextCks, Base64.NO_WRAP),
            sendN = n + 1
        )
        sessions[norm] = updated
        onSessionUpdated?.invoke(norm, updated.toJsonString())

        if (isV3) {
            val envelopeJson = JSONObject().apply {
                put("v", 3)
                if (includeHandshake) {
                    put("ik", hsIk)
                    put("ek", hsEk)
                    put("spkId", hsSpkId)
                }
                put("dh", updated.dhLocalPubB64)
                put("n", n)
                put("pn", updated.prevSendN)
                put("ct", Base64.encodeToString(combined, Base64.NO_WRAP))
            }.toString().replace("\\/", "/")
            return ENVELOPE_PREFIX_V3 + Base64.encodeToString(envelopeJson.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        }

        val envelopeJson = JSONObject().apply {
            put("dh", updated.dhLocalPubB64)
            put("n", n)
            put("pn", updated.prevSendN)
            put("ct", Base64.encodeToString(combined, Base64.NO_WRAP))
        }.toString().replace("\\/", "/")
        return ENVELOPE_PREFIX + Base64.encodeToString(envelopeJson.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
    }

    /**
     * Decrypts a PMDR3 envelope using an existing v3 session or bootstraps/heals a v3 responder
     * session from the envelope's `(ik, ek, spkId)` X3DH-P256 header if AEAD tag verification succeeds.
     */
    @Synchronized
    fun decryptV3(
        peerId: String,
        payload: String,
        localIdentityPrivB64: String,
        acceptedPeerIdentityPubs: List<String> = emptyList(),
        resolveLocalSignedPreKey: (spkId: String) -> Pair<String, String>?,
        aad: ByteArray = ByteArray(0)
    ): ByteArray? {
        val trimmed = payload.trim()
        if (!trimmed.startsWith(ENVELOPE_PREFIX_V3)) return null
        val norm = normPeer(peerId)

        val envJson = runCatching {
            val raw = Base64.decode(trimmed.removePrefix(ENVELOPE_PREFIX_V3), Base64.DEFAULT)
            JSONObject(String(raw, Charsets.UTF_8))
        }.getOrNull() ?: return null

        val hsIk = envJson.optString("ik", "").trim()
        val hsEk = envJson.optString("ek", "").trim()
        val hsSpkId = envJson.optString("spkId", "").trim()
        val headerDh = envJson.optString("dh", "").trim()
        val n = envJson.optInt("n", -1)
        val pn = envJson.optInt("pn", 0)
        val ctB64 = envJson.optString("ct", "")
        if (headerDh.isBlank() || n < 0 || ctB64.isBlank()) return null
        val headerAad = buildHeaderAadV3(hsIk, hsEk, hsSpkId, headerDh, n, pn, aad)

        // 1. Try existing v3 session first
        val existing = sessions[norm]
        if (existing != null && existing.protocolVersion >= 3) {
            val plainFromExisting = tryDecryptAgainstSessionState(existing, headerDh, n, pn, ctB64, headerAad, clearPendingHandshake = hsIk.isBlank())
            if (plainFromExisting != null) {
                if (hsEk.isNotBlank()) noteOpened(norm, hsEk, n)
                sessions[norm] = plainFromExisting.second
                onSessionUpdated?.invoke(norm, plainFromExisting.second.toJsonString())
                return plainFromExisting.first
            }
        }

        // 2. Bootstrap or authenticated responder re-sync from X3DH-P256 handshake header
        if (hsIk.isBlank() || hsEk.isBlank() || hsSpkId.isBlank()) return null
        // A first message sent again would start the session over and throw the current one away.
        val answered = existing?.answeredHandshakes.orEmpty()
        if (hsEk in answered || wasOpened(hsEk, n)) return null
        if (!TacticalE2eeManager.isValidEcPublicKeyBase64(hsIk) ||
            !TacticalE2eeManager.isValidEcPublicKeyBase64(hsEk) ||
            !TacticalE2eeManager.isValidEcPrivateKeyBase64(localIdentityPrivB64)
        ) {
            return null
        }
        if (acceptedPeerIdentityPubs.isNotEmpty() && acceptedPeerIdentityPubs.none { it.trim() == hsIk }) {
            return null
        }
        val (spkPrivB64, spkPubB64) = resolveLocalSignedPreKey(hsSpkId) ?: return null
        val initialRk = runCatching {
            deriveX3dhRootKeyResponder(
                localIdentityPrivB64 = localIdentityPrivB64,
                localSpkPrivB64 = spkPrivB64,
                peerIdentityPubB64 = hsIk,
                peerEphemeralPubB64 = hsEk
            )
        }.getOrNull() ?: return null

        val preservedSkipped = existing?.skippedKeys?.let { LinkedHashMap(it) } ?: LinkedHashMap()
        val candidate = RatchetSessionState(
            peerId = norm,
            rootKeyB64 = Base64.encodeToString(initialRk, Base64.NO_WRAP),
            sendChainKeyB64 = "",
            recvChainKeyB64 = "",
            dhLocalPrivB64 = spkPrivB64.trim(),
            dhLocalPubB64 = spkPubB64.trim(),
            dhRemotePubB64 = "",
            sendN = 0,
            recvN = 0,
            prevSendN = 0,
            skippedKeys = preservedSkipped,
            protocolVersion = 3,
            answeredHandshakes = (answered + hsEk).takeLast(MAX_ANSWERED_HANDSHAKES)
        )
        initialRk.fill(0)

        val bootstrapped = tryDecryptAgainstSessionState(candidate, headerDh, n, pn, ctB64, headerAad, clearPendingHandshake = true)
            ?: return null
        noteOpened(norm, hsEk, n)
        sessions[norm] = bootstrapped.second
        onSessionUpdated?.invoke(norm, bootstrapped.second.toJsonString())
        return bootstrapped.first
    }

    private fun tryDecryptAgainstSessionState(
        initialState: RatchetSessionState,
        headerDh: String,
        n: Int,
        pn: Int,
        ctB64: String,
        headerAad: ByteArray,
        clearPendingHandshake: Boolean
    ): Pair<ByteArray, RatchetSessionState>? {
        val skipLookupKey = "$headerDh|$n"
        val existingSkippedB64 = initialState.skippedKeys[skipLookupKey]
        if (!existingSkippedB64.isNullOrBlank()) {
            val mk = Base64.decode(existingSkippedB64, Base64.DEFAULT)
            val plain = decryptAead(ctB64, mk, headerAad) ?: return null
            mk.fill(0)
            val nextSkipped = LinkedHashMap(initialState.skippedKeys)
            nextSkipped.remove(skipLookupKey)
            val updated = initialState.copy(skippedKeys = nextSkipped)
            return plain to updated
        }

        val tempSkipped = LinkedHashMap(initialState.skippedKeys)
        var state = initialState
        if (headerDh != state.dhRemotePubB64) {
            state = skipMessageKeys(state, pn, tempSkipped) ?: return null
            state = dhRatchetStep(state, headerDh) ?: return null
        }
        state = skipMessageKeys(state, n, tempSkipped) ?: return null
        if (state.recvChainKeyB64.isBlank()) return null

        val ckr = Base64.decode(state.recvChainKeyB64, Base64.DEFAULT)
        val (nextCkr, msgKey) = kdfChainKey(ckr)
        val plain = decryptAead(ctB64, msgKey, headerAad) ?: return null
        msgKey.fill(0)

        val updated = state.copy(
            recvChainKeyB64 = Base64.encodeToString(nextCkr, Base64.NO_WRAP),
            recvN = state.recvN + 1,
            skippedKeys = tempSkipped,
            pendingIkPubB64 = if (clearPendingHandshake) "" else state.pendingIkPubB64,
            pendingEkPubB64 = if (clearPendingHandshake) "" else state.pendingEkPubB64,
            pendingSpkId = if (clearPendingHandshake) "" else state.pendingSpkId
        )
        return plain to updated
    }

    @Synchronized
    fun decrypt(
        peerId: String,
        payload: String,
        aad: ByteArray = ByteArray(0)
    ): ByteArray? {
        val trimmed = payload.trim()
        if (!trimmed.startsWith(ENVELOPE_PREFIX)) return null
        val norm = normPeer(peerId)
        val state = sessions[norm] ?: return null
        if (state.protocolVersion != 2) return null

        val envJson = runCatching {
            val raw = Base64.decode(trimmed.removePrefix(ENVELOPE_PREFIX), Base64.DEFAULT)
            JSONObject(String(raw, Charsets.UTF_8))
        }.getOrNull() ?: return null

        val headerDh = envJson.optString("dh", "").trim()
        val n = envJson.optInt("n", -1)
        val pn = envJson.optInt("pn", 0)
        val ctB64 = envJson.optString("ct", "")
        if (headerDh.isBlank() || n < 0 || ctB64.isBlank()) return null
        val headerAad = buildHeaderAad(headerDh, n, pn, aad)
        // Only a chain that the session does not know can be an old first message.
        if (pn == 0 && headerDh != state.dhRemotePubB64 && wasOpened(headerDh, n)) return null

        val res = tryDecryptAgainstSessionState(state, headerDh, n, pn, ctB64, headerAad, clearPendingHandshake = false)
            ?: return null
        if (pn == 0) noteOpened(norm, headerDh, n)
        sessions[norm] = res.second
        onSessionUpdated?.invoke(norm, res.second.toJsonString())
        return res.first
    }

    /**
     * Cryptographically authenticated Double Ratchet responder self-healing:
     * Resolves dual-initiator glare (both peers sent a first message simultaneously) or peer app reinstall
     * without ever downgrading to plaintext or corrupting existing sessions on forged packets.
     * Constructs a fresh responder candidate from `rootSharedSecret` + `localDh*` and commits it ONLY
     * if 128-bit AES-GCM authentication (`decryptAead` with header AAD) succeeds.
     */
    @Synchronized
    fun tryHealResponderAndDecrypt(
        peerId: String,
        payload: String,
        rootSharedSecret: ByteArray,
        localDhPrivateKeyBase64: String,
        localDhPublicKeyBase64: String,
        aad: ByteArray = ByteArray(0)
    ): ByteArray? {
        val trimmed = payload.trim()
        if (!trimmed.startsWith(ENVELOPE_PREFIX)) return null
        val norm = normPeer(peerId)

        val envJson = runCatching {
            val raw = Base64.decode(trimmed.removePrefix(ENVELOPE_PREFIX), Base64.DEFAULT)
            JSONObject(String(raw, Charsets.UTF_8))
        }.getOrNull() ?: return null

        val headerDh = envJson.optString("dh", "").trim()
        val n = envJson.optInt("n", -1)
        val pn = envJson.optInt("pn", 0)
        val ctB64 = envJson.optString("ct", "")
        if (headerDh.isBlank() || n < 0 || ctB64.isBlank()) return null
        if (wasOpened(headerDh, n)) return null
        val headerAad = buildHeaderAad(headerDh, n, pn, aad)

        val initialRk = hkdfDeriveKey(rootSharedSecret, info = "PM_DR_INIT_RK".toByteArray(Charsets.UTF_8), length = 32)
        val preservedSkipped = sessions[norm]?.skippedKeys?.let { LinkedHashMap(it) } ?: LinkedHashMap()
        var candidate = RatchetSessionState(
            peerId = norm,
            rootKeyB64 = Base64.encodeToString(initialRk, Base64.NO_WRAP),
            sendChainKeyB64 = "",
            recvChainKeyB64 = "",
            dhLocalPrivB64 = localDhPrivateKeyBase64.trim(),
            dhLocalPubB64 = localDhPublicKeyBase64.trim(),
            dhRemotePubB64 = "",
            sendN = 0,
            recvN = 0,
            prevSendN = 0,
            skippedKeys = preservedSkipped
        )

        candidate = skipMessageKeys(candidate, pn, preservedSkipped) ?: return null
        candidate = dhRatchetStep(candidate, headerDh) ?: return null
        candidate = skipMessageKeys(candidate, n, preservedSkipped) ?: return null
        if (candidate.recvChainKeyB64.isBlank()) return null

        val ckr = Base64.decode(candidate.recvChainKeyB64, Base64.DEFAULT)
        val (nextCkr, msgKey) = kdfChainKey(ckr)
        val plain = decryptAead(ctB64, msgKey, headerAad) ?: return null

        val healed = candidate.copy(
            recvChainKeyB64 = Base64.encodeToString(nextCkr, Base64.NO_WRAP),
            recvN = candidate.recvN + 1,
            skippedKeys = preservedSkipped
        )
        noteOpened(norm, headerDh, n)
        sessions[norm] = healed
        onSessionUpdated?.invoke(norm, healed.toJsonString())
        return plain
    }

    private fun skipMessageKeys(
        state: RatchetSessionState,
        untilN: Int,
        skippedTarget: LinkedHashMap<String, String>
    ): RatchetSessionState? {
        if (untilN - state.recvN > MAX_SKIP) return null
        if (state.recvChainKeyB64.isBlank()) {
            return if (untilN == state.recvN) state else null
        }
        var currentCk = Base64.decode(state.recvChainKeyB64, Base64.DEFAULT)
        var currentN = state.recvN
        while (currentN < untilN) {
            val (nextCk, mk) = kdfChainKey(currentCk)
            currentCk = nextCk
            val mapKey = "${state.dhRemotePubB64}|$currentN"
            skippedTarget[mapKey] = Base64.encodeToString(mk, Base64.NO_WRAP)
            while (skippedTarget.size > MAX_SKIP) {
                val eldest = skippedTarget.keys.firstOrNull() ?: break
                skippedTarget.remove(eldest)
            }
            currentN++
        }
        return state.copy(
            recvChainKeyB64 = Base64.encodeToString(currentCk, Base64.NO_WRAP),
            recvN = currentN
        )
    }

    private fun dhRatchetStep(
        state: RatchetSessionState,
        newRemoteDhPubB64: String
    ): RatchetSessionState? {
        return runCatching {
            val pv = state.protocolVersion
            val rk0 = Base64.decode(state.rootKeyB64, Base64.DEFAULT)
            val dhRecv = ecdhSharedSecret(state.dhLocalPrivB64, newRemoteDhPubB64)
            val (rk1, ckr) = kdfRootKey(rk0, dhRecv, protocolVersion = pv)

            val (newLocalPriv, newLocalPub) = generateEcKeyPair()
            val dhSend = ecdhSharedSecret(newLocalPriv, newRemoteDhPubB64)
            val (rk2, cks) = kdfRootKey(rk1, dhSend, protocolVersion = pv)

            state.copy(
                rootKeyB64 = Base64.encodeToString(rk2, Base64.NO_WRAP),
                sendChainKeyB64 = Base64.encodeToString(cks, Base64.NO_WRAP),
                recvChainKeyB64 = Base64.encodeToString(ckr, Base64.NO_WRAP),
                dhLocalPrivB64 = newLocalPriv,
                dhLocalPubB64 = newLocalPub,
                dhRemotePubB64 = newRemoteDhPubB64,
                prevSendN = state.sendN,
                sendN = 0,
                recvN = 0
            )
        }.getOrNull()
    }

    private fun decryptAead(ctB64: String, msgKey: ByteArray, aad: ByteArray): ByteArray? {
        return runCatching {
            val combined = Base64.decode(ctB64, Base64.DEFAULT)
            if (combined.size <= 12) return@runCatching null
            val iv = combined.copyOfRange(0, 12)
            val ctWithTag = combined.copyOfRange(12, combined.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(msgKey, "AES"), GCMParameterSpec(128, iv))
            cipher.updateAAD(aad)
            cipher.doFinal(ctWithTag)
        }.getOrNull()
    }

    private fun buildHeaderAad(dhPub: String, n: Int, pn: Int, extraAad: ByteArray): ByteArray {
        val header = "PMDR2|$dhPub|$n|$pn|".toByteArray(Charsets.UTF_8)
        if (extraAad.isEmpty()) return header
        val combined = ByteArray(header.size + extraAad.size)
        System.arraycopy(header, 0, combined, 0, header.size)
        System.arraycopy(extraAad, 0, combined, header.size, extraAad.size)
        return combined
    }

    private fun buildHeaderAadV3(
        ikPub: String,
        ekPub: String,
        spkId: String,
        dhPub: String,
        n: Int,
        pn: Int,
        extraAad: ByteArray
    ): ByteArray {
        val header = "PMDR3|$ikPub|$ekPub|$spkId|$dhPub|$n|$pn|".toByteArray(Charsets.UTF_8)
        if (extraAad.isEmpty()) return header
        val combined = ByteArray(header.size + extraAad.size)
        System.arraycopy(header, 0, combined, 0, header.size)
        System.arraycopy(extraAad, 0, combined, header.size, extraAad.size)
        return combined
    }
}
