// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.crypto

import android.util.Base64
import com.kostadinosk.pulsemesh.service.PeerKeyPolicy
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/*
 * Calls with a contact (docs/PROTOCOL.md section 11): the texts in the signed call signals, the keys of one call and
 * its sealed sound frames. Nothing here knows about screens, radios or who may call.
 */

/** Which kind of client and call a signal belongs to. */
enum class CallForm(val mark: String) {
    /** Between two phones: sealed frames. */
    PHONE("PMC1"),

    /** With the web app: WebRTC. */
    WEB("PMW1"),

    /** For everyone near. Not encrypted. */
    OPEN("OPEN"),

    /** A bare word: 2.4.9 and before. */
    OLD("")
}

/** The text of a call signal: `<word>|<mark>|<callId>|...`. The signature of the packet covers it. */
data class CallWords(
    val word: String,
    val form: CallForm,
    val callId: String = "",
    /** 16 hex characters of the ID that belongs to the receiver's key. The signature does not cover the packet's destination. */
    val to: String = "",
    /** The sender's key for this call only. In an ACK the short hash of the receiver's. */
    val key: String = "",
    val reason: String = ""
) {
    companion object {
        private val CALL_ID = Regex("[0-9a-f]{32}")
        private val HEX16 = Regex("[0-9A-F]{16}")
        private val REASON = Regex("[A-Z]{1,12}")
        private val WORD = Regex("[A-Z_]{1,20}")
        private const val MAX_LENGTH = 256
        private const val KEY_LENGTH = 124

        fun idOfKey(publicKey: String): String = PeerKeyPolicy.idHex(TacticalE2eeManager.derive64BitNodeId(publicKey))

        fun hashOfKey(callKey: String): String =
            MessageDigest.getInstance("SHA-256").digest(Base64.decode(callKey, Base64.DEFAULT)).take(8).joinToString("") { "%02X".format(it) }

        fun ring(form: CallForm, callId: String, to: String, callKey: String) = withKey("RING", form, callId, to, callKey)

        fun accept(form: CallForm, callId: String, to: String, callKey: String) = withKey("ACCEPT", form, callId, to, callKey)

        private fun withKey(word: String, form: CallForm, callId: String, to: String, callKey: String) = when (form) {
            CallForm.PHONE -> "$word|PMC1|$callId|$to|$callKey"
            CallForm.WEB -> "$word|PMW1|$callId|$to"
            CallForm.OPEN -> "$word|OPEN"
            CallForm.OLD -> word
        }

        fun ack(form: CallForm, callId: String, acceptedKey: String) =
            other("ACK", form, callId, if (form == CallForm.PHONE) hashOfKey(acceptedKey) else "")

        fun other(word: String, form: CallForm, callId: String, reason: String = "") = when (form) {
            CallForm.PHONE, CallForm.WEB -> "$word|${form.mark}|$callId" + if (reason.isEmpty()) "" else "|$reason"
            CallForm.OPEN -> "$word|OPEN"
            CallForm.OLD -> word
        }

        /** Null if the text has a mark but is not exactly in its form. Nothing here is expensive except the check of a key. */
        fun parse(text: String): CallWords? {
            if (text.length > MAX_LENGTH) return null
            val p = text.trim().split('|')
            if (p.size == 1) return CallWords(p[0].uppercase(), CallForm.OLD)
            if (!WORD.matches(p[0])) return null
            val form = CallForm.values().firstOrNull { it != CallForm.OLD && it.mark == p[1] } ?: return null
            if (form == CallForm.OPEN) return if (p.size == 2) CallWords(p[0], form) else null
            val callId = p.getOrNull(2)?.takeIf(CALL_ID::matches) ?: return null
            if (p[0] == "RING" || p[0] == "ACCEPT") {
                val to = p.getOrNull(3)?.takeIf(HEX16::matches) ?: return null
                if (form == CallForm.WEB) return if (p.size == 4) CallWords(p[0], form, callId, to) else null
                val key = p.getOrNull(4)?.takeIf { p.size == 5 && it.length == KEY_LENGTH && TacticalE2eeManager.isValidEcPublicKeyBase64(it) }
                return key?.let { CallWords(p[0], form, callId, to, it) }
            }
            if (p[0] == "ACK" && form == CallForm.PHONE) {
                return p.getOrNull(3)?.takeIf { p.size == 4 && HEX16.matches(it) }?.let { CallWords("ACK", form, callId, key = it) }
            }
            return when {
                p.size == 3 -> CallWords(p[0], form, callId)
                p.size == 4 && REASON.matches(p[3]) -> CallWords(p[0], form, callId, reason = p[3])
                else -> null
            }
        }
    }
}

object CallCrypto {
    const val FRAME_TYPE = "CALL_AUDIO"

    /** Base64 may not start with it, so 2.4.9, which plays any voice packet it gets during a call, reads nothing. */
    private const val FRAME_MARK = '='
    private const val MAX_FRAME_TEXT = 1024
    private val random = SecureRandom()

    fun newCallId(): String = ByteArray(16).also(random::nextBytes).joinToString("") { "%02x".format(it) }

    /**
     * The two keys of a call. The call keys are new for every call, so an old call stays closed even if an identity
     * key is lost later. The identity keys bind it to these two people. Null if a key is not valid.
     */
    fun deriveKeys(
        callId: String,
        isCaller: Boolean,
        myIdentityPrivate: String,
        myIdentityPublic: String,
        myCallPrivate: String,
        myCallPublic: String,
        theirIdentityPublic: String,
        theirCallPublic: String
    ): CallKeys? = runCatching {
        val ofCall = TacticalE2eeManager.computeEcdhSharedSecret(myCallPrivate, theirCallPublic)
        val ofPeople = TacticalE2eeManager.computeEcdhSharedSecret(myIdentityPrivate, theirIdentityPublic)
        val mine = listOf(myIdentityPublic, myCallPublic)
        val theirs = listOf(theirIdentityPublic, theirCallPublic)
        val (caller, callee) = if (isCaller) mine to theirs else theirs to mine
        val names = listOf("PM_CALL_V1", callId, caller[0].trim(), callee[0].trim(), caller[1].trim(), callee[1].trim())
        val salt = MessageDigest.getInstance("SHA-256").digest(names.joinToString("|").toByteArray(Charsets.UTF_8))
        val secret = ofCall + ofPeople
        val out = DoubleRatchetEngine.hkdfDeriveKey(secret, salt, "PULSEMESH_CALL_V1".toByteArray(Charsets.UTF_8), 64)
        val fromCaller = out.copyOfRange(0, 32)
        val fromCallee = out.copyOfRange(32, 64)
        listOf(ofCall, ofPeople, secret, out).forEach { it.fill(0) }
        if (isCaller) CallKeys(fromCaller, fromCallee) else CallKeys(fromCallee, fromCaller)
    }.getOrNull()

    /**
     * A sealed frame as a packet. The ID repeats the counter and names the side, `r` for the one who rang and `t` for
     * the one who took the call: both count from 0, and 2.4.9 passes the same ID on only once, whoever sent it.
     */
    fun framePacket(callId: String, frame: ByteArray, from: String, to: String, isCaller: Boolean): WireMeshPacket {
        val counter = ByteBuffer.wrap(frame, 1, 4).int
        return WireMeshPacket(
            packetId = "c${callId.take(3)}${if (isCaller) 'r' else 't'}_${Integer.toHexString(counter)}",
            srcNodeId = from,
            srcCallsign = "",
            dstNodeId = to,
            type = FRAME_TYPE,
            payload = FRAME_MARK + Base64.encodeToString(frame, Base64.NO_WRAP),
            ttl = com.kostadinosk.pulsemesh.mesh.MeshHops.DEFAULT_TTL,
            hops = 0,
            timestamp = 0L
        )
    }

    fun isSealedFrame(packet: WireMeshPacket): Boolean = packet.type == FRAME_TYPE && packet.payload.startsWith(FRAME_MARK)

    fun frameOf(packet: WireMeshPacket): ByteArray? {
        if (!isSealedFrame(packet) || packet.payload.length > MAX_FRAME_TEXT) return null
        return runCatching { Base64.decode(packet.payload.substring(1), Base64.NO_WRAP) }.getOrNull()
    }
}

/** The keys and counters of one call, in memory only. */
class CallKeys internal constructor(private val sendKey: ByteArray, private val openKey: ByteArray) {
    companion object {
        /** 1 byte version and codec, 4 bytes counter, 16 bytes tag. */
        const val OVERHEAD = 21
        const val MAX_FRAMES = 1L shl 31

        /** Past this no frame opens for the rest of the second, not even a real one, so only a flood may get here. */
        const val MAX_FAILED_OPENS_PER_SECOND = 2_000
        private const val HEADER = 5
        private const val MAX_AUDIO = 700
        private const val NO_SOUND: Byte = 0x10
        private const val ADPCM_8K: Byte = 0x11
        private const val WINDOW = 64
        private val DOMAIN = "PM_CALL_F1".toByteArray(Charsets.UTF_8)
    }

    private val sendLock = Any()
    private val openLock = Any()
    private var isWiped = false
    private var nextCounter = 0L
    private var newest = -1L
    private var seen = 0L
    private var secondStartedMs = 0L
    private var failedThisSecond = 0

    internal var clock: () -> Long = System::currentTimeMillis

    @Volatile
    var failedOpens = 0L
        private set

    /** No counter is left. The call has to end, because a counter may never be used twice. */
    val isUsedUp: Boolean get() = synchronized(sendLock) { nextCounter >= MAX_FRAMES }

    internal fun startCounterAt(value: Long) = synchronized(sendLock) { nextCounter = maxOf(nextCounter, value) }

    private fun cipher(mode: Int, key: ByteArray, header: ByteArray): Cipher {
        val nonce = ByteArray(12)
        System.arraycopy(header, 1, nonce, 8, 4)
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            updateAAD(DOMAIN)
            updateAAD(header)
        }
    }

    /** Seals one frame. Empty [audio] is a frame without sound. Null after the call, or if no counter is left. */
    fun seal(audio: ByteArray): ByteArray? = synchronized(sendLock) {
        if (isWiped || nextCounter >= MAX_FRAMES || audio.size > MAX_AUDIO) return null
        val header = ByteBuffer.allocate(HEADER).put(if (audio.isEmpty()) NO_SOUND else ADPCM_8K).putInt(nextCounter.toInt()).array()
        nextCounter++
        runCatching { header + cipher(Cipher.ENCRYPT_MODE, sendKey, header).doFinal(audio) }.getOrNull()
    }

    /** The sound in a frame of the other side, once. Null for everything else, which then changes nothing. */
    fun open(frame: ByteArray): ByteArray? = synchronized(openLock) {
        if (isWiped || frame.size < OVERHEAD || frame.size > OVERHEAD + MAX_AUDIO) return null
        if (frame[0] != ADPCM_8K && frame[0] != NO_SOUND) return null
        val counter = ByteBuffer.wrap(frame, 1, 4).int.toLong()
        if (counter < 0 || !isNew(counter)) return null
        val now = clock()
        if (now - secondStartedMs !in 0..1000L) {
            secondStartedMs = now
            failedThisSecond = 0
        }
        // Anyone can send frames that do not open. They may cost this phone only so much.
        if (failedThisSecond >= MAX_FAILED_OPENS_PER_SECOND) return null
        val header = frame.copyOf(HEADER)
        val audio = runCatching { cipher(Cipher.DECRYPT_MODE, openKey, header).doFinal(frame, HEADER, frame.size - HEADER) }.getOrNull()
        if (audio == null) {
            failedThisSecond++
            failedOpens++
            return null
        }
        markSeen(counter)
        if (frame[0] == NO_SOUND) ByteArray(0) else audio
    }

    private fun isNew(counter: Long): Boolean {
        val back = newest - counter
        return back < 0 || (back < WINDOW && (seen ushr back.toInt()) and 1L == 0L)
    }

    private fun markSeen(counter: Long) {
        val ahead = counter - newest
        if (ahead > 0) {
            seen = (if (ahead >= WINDOW) 0L else seen shl ahead.toInt()) or 1L
            newest = counter
        } else {
            seen = seen or (1L shl (-ahead).toInt())
        }
    }

    fun wipe() = synchronized(sendLock) {
        synchronized(openLock) {
            isWiped = true
            sendKey.fill(0)
            openKey.fill(0)
        }
    }
}
