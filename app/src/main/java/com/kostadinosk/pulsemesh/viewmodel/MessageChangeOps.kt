// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

/*
 * Edits, unsends, reactions and receipts: who can change or mark a stored message.
 *
 * A change is a MSG_CHANGE packet with the same encryption as the message. A direct change is authenticated by the
 * ratchet session. A group key and the public channels say nothing about who wrote, so those changes are signed.
 * Phones up to 2.4.9 ignore the packet type and keep the old text.
 */
package com.kostadinosk.pulsemesh.viewmodel

import androidx.lifecycle.viewModelScope
import com.kostadinosk.pulsemesh.crypto.EncryptedPayload
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.model.MeshGroup
import com.kostadinosk.pulsemesh.model.MeshPacket
import com.kostadinosk.pulsemesh.model.PacketType
import com.kostadinosk.pulsemesh.service.PeerKeyPolicy
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import com.kostadinosk.pulsemesh.viewmodel.controllers.DmEncryptResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.random.Random

internal const val TYPE_MSG_CHANGE = "MSG_CHANGE"

/** The text of a change starts with this and its version. No version of it is ever a message. */
private const val CHANGE_PREFIX = "[[PM_CHANGE"
private const val CHANGE_V1 = "${CHANGE_PREFIX}_V1]]:"

private const val OP_EDIT = "edit"
private const val OP_UNSEND = "unsend"
private const val OP_REACT = "react"

private const val TACNET_SECRET = "TACNET_SHARED_SECRET_KEY_001"
private const val MAX_PENDING_CHANGES = 200
private const val MAX_REACTION_TIMES = 500
private const val MAX_EMOJI_CHARS = 16

private val PUBLIC_THREADS = setOf("channel_primary", "channel_encrypted")

/** Notes this phone writes into a chat about calls, keys and groups. Nobody else wrote them. */
private val LOCAL_NOTE = Regex("""^\[VOICE CALL]$|^\[KEY MOVED \||AES-256-GCM RANDOM GROUP KEY]$""")

/** Entries the app writes: alarms, reports, positions and canned states. */
private val APP_WRITTEN = Regex("""^\[(SOS|SOS_CLEAR|WEATHER|STATUS|WAYPOINT) \||\| (SOS_CLEAR|QUICK_STATUS)]$|\| WAYPOINT \|""")

private val RECEIPT_PROOF = Regex("""_p([0-9a-f]{32})$""")

internal fun isMessageChange(text: String): Boolean = text.startsWith(CHANGE_PREFIX)

/** Text a person typed. Media, files and signals have their own marks. */
private fun isTypedText(text: String): Boolean =
    text.trimStart().let { !it.startsWith("[[PM_") && !it.startsWith("__PM") }

private fun MeshPacket.isNoteOfThisPhone(): Boolean = LOCAL_NOTE.containsMatchIn(rawHexBadge)

/** A typed message can be edited. Files, media, SOS, call notes and other entries of the app cannot. */
internal fun MeshPacket.isEditable(): Boolean =
    type == PacketType.TEXT && !isUnsent && !isNoteOfThisPhone() && !APP_WRITTEN.containsMatchIn(rawHexBadge) &&
        attachmentName.isBlank() && isTypedText(content)

internal data class MessageChange(
    val op: String,
    val target: String,
    val at: Long,
    val text: String = "",
    val emoji: String = "",
    val on: Boolean = false,
    /** The group or public channel it is for, who signed it, their key and the signature. Empty in a direct chat. */
    val to: String = "",
    val by: String = "",
    val pk: String = "",
    val sig: String = ""
) {
    fun signedText(): String = JSONArray(listOf("PM_CHANGE_V1", to, by, op, target, at, text, emoji, on)).toString()

    fun encode(): String {
        val json = JSONObject().put("op", op).put("id", target).put("at", at)
        if (op == OP_EDIT) json.put("text", text)
        if (op == OP_REACT) json.put("emoji", emoji).put("on", on)
        if (sig.isNotBlank()) json.put("to", to).put("by", by).put("pk", pk).put("sig", sig)
        return CHANGE_V1 + json
    }

    companion object {
        fun parse(plaintext: String): MessageChange? {
            if (!plaintext.startsWith(CHANGE_V1)) return null
            val json = runCatching { JSONObject(plaintext.removePrefix(CHANGE_V1)) }.getOrNull() ?: return null
            val change = MessageChange(
                op = json.optString("op"),
                target = json.optString("id"),
                at = json.optLong("at"),
                text = json.optString("text"),
                emoji = json.optString("emoji"),
                on = json.optBoolean("on"),
                to = json.optString("to"),
                by = json.optString("by"),
                pk = json.optString("pk"),
                sig = json.optString("sig")
            )
            return change.takeIf { it.target.isNotBlank() && it.op in listOf(OP_EDIT, OP_UNSEND, OP_REACT) }
        }
    }
}

// --- Who wrote what ---------------------------------------------------------------------------

/** Full IDs only: a short ID that nobody is known under is not the author for every ID with that ending. */
private fun MeshViewModel.isSameAuthor(a: String, b: String): Boolean =
    PeerKeyPolicy.idHex(fullIdOf(a)) == PeerKeyPolicy.idHex(fullIdOf(b))

/** True for a message of [author] that was edited or unsent here. A copy that arrives again is not shown. */
internal fun MeshViewModel.wasChanged(threadId: String, packetId: String, author: String): Boolean {
    val here = persistentChatManager.getPacket(threadId, packetId) ?: return false
    return here.isIncoming && (here.isUnsent || here.editedAtMs > 0L) && isSameAuthor(here.sourceId, author)
}

/** The group, if this phone is one of its members. */
private fun MeshViewModel.myGroup(groupId: String): MeshGroup? {
    val group = _uiState.value.meshGroups.firstOrNull { it.groupId == groupId }
        ?: prefs.loadMeshGroups().firstOrNull { it.groupId == groupId }
        ?: return null
    val self = normalizeId(_uiState.value.localNodeId)
    return group.takeIf { g -> g.memberIds.any { normalizeId(it) == self } }
}

private fun MeshViewModel.groupKeyOf(group: MeshGroup): String? =
    (prefs.getGroupAesKey(group.groupId) ?: group.groupKeyBase64)
        .takeIf { TacticalE2eeManager.isValidGroupAesKeyBase64(it) }

private fun MeshViewModel.isMember(group: MeshGroup, id: String): Boolean =
    group.memberIds.any { isSameContact(it, id) }

// --- Receiving --------------------------------------------------------------------------------

/** Handles `"MSG_CHANGE"`. */
internal fun MeshViewModel.handleMessageChange(c: IncomingPacketContext): Boolean {
    with(c) {
        val dst = packet.dstNodeId.trim()
        val group = myGroup(dst)
        when {
            group != null -> {
                val key = groupKeyOf(group) ?: return true
                applyGroupChange(c, group.groupId, TacticalE2eeManager.decryptWithGroupKey(packet.payload, key).orEmpty())
            }
            dst.equals("ALL", ignoreCase = true) || dst.equals("BROADCAST", ignoreCase = true) ->
                applySignedChange(c, "ALL", "channel_primary", packet.payload)
            dst == "ENC_TACNET" -> {
                val parts = packet.payload.split(":")
                if (parts.size < 5) return true
                val plain = TacticalE2eeManager.decrypt(EncryptedPayload(parts[1], parts[2], parts[3], parts[4]), TACNET_SECRET)
                applySignedChange(c, dst, "channel_encrypted", plain)
            }
            normalizeId(dst) == normSelf && isDmCiphertext(packet.payload) -> {
                // A failure is answered with nothing: a copy sent again must not be able to end the session.
                val opened = decryptFromContact(c, packet.payload) ?: return true
                when {
                    opened.isDecryptionFailure -> Unit
                    isMessageChange(opened.plaintext) -> applyDirectChange(c, opened.plaintext)
                    // A message passed off as a change. Its sender can still send it again under this ID.
                    else -> forgetSeenPacketId(packet.packetId)
                }
            }
        }
    }
    return true
}

/** A change that only [c]'s sender can have encrypted, for the chat with them. */
internal fun MeshViewModel.applyDirectChange(c: IncomingPacketContext, plaintext: String) {
    val change = MessageChange.parse(plaintext) ?: return
    contactKeyOf(c.identityId)?.let { prefs.setProvesReceipts(it) }
    applyChange("dm_${c.canonicalSrcId}", change, c.identityId, c.canonicalSrcId)
}

/** A change that came encrypted with the key of [groupId]. Every member has that key, so the signature decides. */
internal fun MeshViewModel.applyGroupChange(c: IncomingPacketContext, groupId: String, plaintext: String) {
    val group = myGroup(groupId) ?: return
    if (!isMember(group, c.identityId)) return
    applySignedChange(c, groupId, "group_$groupId", plaintext)
}

private fun MeshViewModel.applySignedChange(c: IncomingPacketContext, to: String, thread: String, plaintext: String) {
    val change = MessageChange.parse(plaintext) ?: return
    if (change.to != to || !isSameAuthor(change.by, c.identityId)) return
    // Anyone reacts in a public channel as before, so only edit and unsend count here.
    if (thread in PUBLIC_THREADS && change.op == OP_REACT) return
    val key = contactKeyOf(c.identityId)
        ?: change.pk.takeIf { PeerKeyPolicy.certifies(c.identityId, it) }
        ?: return
    if (!TacticalE2eeManager.verifyEcSignature(key, change.signedText(), change.sig)) return
    applyChange(thread, change, c.identityId, c.canonicalSrcId)
}

/** [author] is proven to have made [change]. It is applied to a message of [thread] only. */
private fun MeshViewModel.applyChange(thread: String, change: MessageChange, author: String, actor: String) {
    // A change that arrives before its message finds nothing and is dropped.
    val entry = persistentChatManager.getPacket(thread, change.target) ?: return
    if (entry.isUnsent || entry.isNoteOfThisPhone()) return
    if (change.op != OP_REACT) {
        if (!entry.isIncoming || !isSameAuthor(entry.sourceId, author)) return
        // A contact's new key does not rewrite what the old one wrote, while the user has not seen the change.
        if (prefs.peerKeyChangedAt(fullIdOf(author)) > entry.timestamp) return
    }
    val changed = when (change.op) {
        OP_EDIT -> entry.isEditable() && change.at > entry.editedAtMs && change.text.isNotBlank() &&
            isTypedText(change.text) && persistentChatManager.editPacketContent(thread, entry.id, change.text, change.at)
        OP_UNSEND -> persistentChatManager.unsendPacket(entry.id, thread)
        else -> change.emoji.isNotBlank() && change.emoji.length <= MAX_EMOJI_CHARS &&
            isLatestReaction("$thread|${entry.id}|$actor|${change.emoji}", change.at) &&
            persistentChatManager.setReaction(thread, entry.id, change.emoji, actor, change.on)
    }
    if (changed) {
        refreshConversationsList()
        pulseMeshWebServer.notifyStateChanged()
        scheduleAccountBackupSync()
    }
}

/** A group packet can be sent again by anyone who heard it, so an older one of the same reaction does nothing. */
@Synchronized
private fun MeshViewModel.isLatestReaction(reaction: String, at: Long): Boolean {
    val times = runCatching { JSONObject(prefs.reactionTimes) }.getOrElse { JSONObject() }
    if (at <= times.optLong(reaction)) return false
    times.put(reaction, at)
    if (times.length() > MAX_REACTION_TIMES) {
        times.remove(times.keys().asSequence().minByOrNull { times.optLong(it) })
    }
    prefs.reactionTimes = times.toString()
    return true
}

// --- Sending ----------------------------------------------------------------------------------

/** A change that still has to go out. It holds no text: that is read from the chat when it is sent. */
private data class PendingChange(
    val thread: String,
    val target: String,
    val op: String,
    val emoji: String = "",
    val on: Boolean = false,
    val at: Long = System.currentTimeMillis()
)

private val outboxLock = Any()

private fun MeshViewModel.loadPendingChanges(): List<PendingChange> = runCatching {
    val array = JSONArray(prefs.pendingMessageChanges)
    (0 until array.length()).map { array.getJSONObject(it) }.map {
        PendingChange(it.getString("t"), it.getString("id"), it.getString("op"), it.optString("e"), it.optBoolean("on"), it.optLong("at"))
    }
}.getOrDefault(emptyList())

private fun MeshViewModel.savePendingChanges(changes: List<PendingChange>) {
    prefs.pendingMessageChanges = JSONArray(
        changes.takeLast(MAX_PENDING_CHANGES).map {
            JSONObject().put("t", it.thread).put("id", it.target).put("op", it.op).put("e", it.emoji)
                .put("on", it.on).put("at", it.at)
        }
    ).toString()
}

/** The messages whose edit or unsend has not left this phone. */
internal fun MeshViewModel.messagesWithPendingChange(): Set<String> =
    loadPendingChanges().filter { it.op != OP_REACT }.mapTo(HashSet()) { it.target }

private fun MeshViewModel.queueChange(change: PendingChange) {
    synchronized(outboxLock) {
        val kept = loadPendingChanges().filterNot {
            it.thread == change.thread && it.target == change.target &&
                (change.op == OP_UNSEND || (it.op == change.op && it.emoji == change.emoji))
        }
        savePendingChanges(kept + change)
    }
    sendPendingMessageChanges()
}

/** Sends what can be encrypted now. The rest waits for its key. */
internal fun MeshViewModel.sendPendingMessageChanges() {
    synchronized(outboxLock) {
        val pending = loadPendingChanges()
        if (pending.isEmpty()) return
        savePendingChanges(pending.filterNot { sendChange(it) })
    }
    val waiting = messagesWithPendingChange()
    _uiState.update { it.copy(pendingChangeIds = waiting) }
}

/** True if [pending] went out or has nothing left to say. */
private fun MeshViewModel.sendChange(pending: PendingChange): Boolean {
    // A direct chat can get another name when the key of the contact arrives.
    val thread = if (persistentChatManager.getPacket(pending.thread, pending.target) != null) pending.thread
    else persistentChatManager.threadsWithOwnMessage(pending.target).firstOrNull {
        it.startsWith("dm_") && pending.thread.startsWith("dm_") &&
            isSameContact(it.removePrefix("dm_"), pending.thread.removePrefix("dm_"))
    } ?: return true
    val entry = persistentChatManager.getPacket(thread, pending.target) ?: return true
    if (pending.op == OP_EDIT && entry.isUnsent) return true
    val state = _uiState.value
    val change = MessageChange(
        op = pending.op,
        target = pending.target,
        at = if (pending.op == OP_EDIT) entry.editedAtMs else pending.at,
        text = if (pending.op == OP_EDIT) entry.content else "",
        emoji = pending.emoji,
        on = pending.on
    )
    fun signed(to: String): String {
        val unsigned = change.copy(to = to, by = state.localNodeId, pk = prefs.ecPublicKey)
        return unsigned.copy(
            sig = TacticalE2eeManager.signMessageWithEcKey(prefs.ecPrivateKey, unsigned.signedText())
        ).encode()
    }
    var dst = "ALL"
    var group: MeshGroup? = null
    val payload = when {
        thread.startsWith("dm_") -> {
            dst = thread.removePrefix("dm_")
            val key = contactKeyOf(dst) ?: return false
            (securityController.encryptDmResult(fullIdOf(dst), key, change.encode()) as? DmEncryptResult.Success)
                ?.wirePayload ?: return false
        }
        thread.startsWith("group_") -> {
            val found = myGroup(thread.removePrefix("group_")) ?: return false
            group = found
            dst = found.groupId
            val key = groupKeyOf(found) ?: return false
            TacticalE2eeManager.encryptWithGroupKey(signed(dst), key) ?: return false
        }
        thread == "channel_encrypted" -> {
            dst = "ENC_TACNET"
            val enc = TacticalE2eeManager.encrypt(signed(dst), TACNET_SECRET, state.ecFingerprint)
            "ENC:${enc.ciphertextHex}:${enc.nonceHex}:${enc.macTagHex}:${enc.senderFingerprint}"
        }
        thread == "channel_primary" -> signed(dst)
        else -> return true
    }
    val isDm = thread.startsWith("dm_")
    val recipient = if (isDm) prefs.findUsernameClaimByNodeId(fullIdOf(dst))?.username else null
    val wire = WireMeshPacket(
        packetId = "chg_" + java.lang.Long.toHexString(Random.nextLong()),
        srcNodeId = state.localNodeId,
        srcCallsign = state.operatorCallsign,
        dstNodeId = dst,
        type = TYPE_MSG_CHANGE,
        payload = payload,
        groupId = group?.groupId.orEmpty(),
        groupName = group?.groupName.orEmpty(),
        memberIdsCsv = group?.memberIds?.joinToString(",").orEmpty(),
        senderPubKey = if (isDm) prefs.ecPublicKey else "",
        srcUsername = state.claimedUsername,
        dstUsername = recipient.orEmpty()
    )
    fun transmit() {
        sendOmniPacket(wire)
        if (recipient != null && (_uiState.value.isInternetEnabled || hasValidatedOsInternet())) {
            meshNetworkService.sendDirectPacketToUsername(recipient, wire, allowDirectSend = true)
        }
    }
    enqueueDtnPacket(wire)
    transmit()
    viewModelScope.launch(Dispatchers.IO) {
        delay(750L)
        transmit()
    }
    return true
}

/** The chat that has [packetId]: the open one first. */
private fun MeshViewModel.threadOfMessage(packetId: String): String? {
    val selected = _uiState.value.selectedThreadId
    if (selected != null && persistentChatManager.getPacket(selected, packetId) != null) return selected
    return persistentChatManager.getAllThreadIds().firstOrNull { persistentChatManager.getPacket(it, packetId) != null }
}

internal fun MeshViewModel.editOwnMessage(threadId: String, packetId: String, newText: String) {
    val clean = newText.trim()
    if (clean.isEmpty() || !isTypedText(clean)) return
    val entry = persistentChatManager.getPacket(threadId, packetId) ?: return
    if (entry.isIncoming || !entry.isEditable()) return
    val editedAt = maxOf(System.currentTimeMillis(), entry.editedAtMs + 1)
    if (!persistentChatManager.editPacketContent(threadId, packetId, clean, editedAt)) return
    _uiState.update { it.copy(editingPacket = null) }
    refreshConversationsList()
    // A message that has not left yet is sent with the new text when its key arrives.
    if (!entry.waitsForKey()) queueChange(PendingChange(threadId, packetId, OP_EDIT, at = editedAt))
}

internal fun MeshViewModel.unsendOwnMessage(packetId: String) {
    val thread = threadOfMessage(packetId) ?: return
    val entry = persistentChatManager.getPacket(thread, packetId) ?: return
    if (entry.isIncoming || entry.isUnsent || entry.isNoteOfThisPhone()) return
    if (!persistentChatManager.unsendPacket(packetId, thread)) return
    // The message itself is not tried again, and this phone no longer hands it on.
    pendingChatAcks[packetId] = true
    pendingAckFailoverJobs.remove(packetId)?.cancel()
    val carried = dtnController.onCustodyAckReceived(packetId)
    _uiState.update { it.copy(pendingDtnCount = carried) }
    refreshConversationsList()
    if (!entry.waitsForKey()) queueChange(PendingChange(thread, packetId, OP_UNSEND))
}

internal fun MeshViewModel.reactToMessage(packetId: String, emoji: String) {
    if (packetId.isBlank() || emoji.isBlank()) return
    val thread = threadOfMessage(packetId) ?: return
    val entry = persistentChatManager.getPacket(thread, packetId) ?: return
    if (entry.isUnsent) return
    val state = _uiState.value
    val me = state.operatorCallsign
    val on = me !in entry.reactions[emoji].orEmpty()
    if (persistentChatManager.toggleReaction(packetId, emoji, me, thread)) refreshConversationsList()
    if (thread !in PUBLIC_THREADS) {
        queueChange(PendingChange(thread, packetId, OP_REACT, emoji, on))
        return
    }
    // Everyone reads a public channel, and 2.4.9 knows this packet.
    sendOmniPacket(
        WireMeshPacket(
            packetId = "rxn_${System.currentTimeMillis() and 0xFFFFF}",
            srcNodeId = state.localNodeId,
            srcCallsign = me,
            dstNodeId = "ALL",
            type = "REACTION",
            payload = JSONObject().put("targetId", packetId).put("emoji", emoji).toString(),
            ttl = 5,
            hops = 0
        )
    )
}

// --- Receipts ---------------------------------------------------------------------------------

private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

/** The secret only this phone and the holder of [peerKey] can compute. */
private fun MeshViewModel.secretWith(peerKey: String): ByteArray? =
    runCatching { TacticalE2eeManager.computeEcdhSharedSecret(prefs.ecPrivateKey, peerKey) }.getOrNull()

private fun MeshViewModel.secretOfGroup(groupId: String): ByteArray? =
    myGroup(groupId)?.let { groupKeyOf(it) }?.let { android.util.Base64.decode(it, android.util.Base64.DEFAULT) }

private fun receiptProof(secret: ByteArray, type: String, ackedId: String, ackerId: String): String {
    val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(secret, "HmacSHA256")) }
    val text = "PM_RCPT_V1|$type|$ackedId|${PeerKeyPolicy.idHex(ackerId)}"
    return hex(mac.doFinal(text.toByteArray(Charsets.UTF_8)).copyOf(16))
}

/**
 * The packet ID of a CHAT_ACK or CHAT_READ to [toId]. It ends in a proof that only the two ends (or, for a group,
 * its members) can make. The payload stays the message ID, which 2.4.9 reads.
 */
internal fun MeshViewModel.receiptPacketId(type: String, ackedId: String, toId: String, groupId: String = ""): String {
    val me = _uiState.value.localNodeId
    val prefix = if (type == "CHAT_READ") "read" else "ack"
    val plain = "${prefix}_${ackedId}_${me}_${System.currentTimeMillis() and 0xFFFF}"
    val secret = if (groupId.isNotBlank()) secretOfGroup(groupId) else contactKeyOf(fullIdOf(toId))?.let { secretWith(it) }
    return if (secret == null) plain else "${plain}_p${receiptProof(secret, type, ackedId, me)}"
}

/**
 * The chats in which [c]'s receipt for [ackedId] counts. Empty if this phone has no message of its own with that
 * ID, null if it has one and the receipt is not from who it was sent to.
 */
internal fun MeshViewModel.chatsOfReceipt(c: IncomingPacketContext, ackedId: String): List<String>? {
    val own = persistentChatManager.threadsWithOwnMessage(ackedId.substringBefore(RETRY_MARK))
    if (own.isEmpty() || c.packet.sourceTransport == "WEB PORTAL") return own
    val proof = RECEIPT_PROOF.find(c.packet.packetId)?.groupValues?.get(1)
    // A contact that has sent a proof once is not believed without one. 2.4.9 never sends one.
    fun isProven(secret: ByteArray?, contact: String): Boolean {
        if (proof == null) return !prefs.provesReceipts(contact)
        if (secret == null) return false
        val expected = receiptProof(secret, c.packet.type, ackedId, c.packet.srcNodeId)
        val isValid = MessageDigest.isEqual(expected.toByteArray(), proof.toByteArray())
        if (isValid) prefs.setProvesReceipts(contact)
        return isValid
    }
    return own.filter { thread ->
        when {
            thread.startsWith("dm_") -> {
                val peer = thread.removePrefix("dm_")
                val key = contactKeyOf(peer)
                isSameContact(peer, c.identityId) && isProven(key?.let { secretWith(it) }, key ?: peer)
            }
            thread.startsWith("group_") -> {
                val groupId = thread.removePrefix("group_")
                val group = myGroup(groupId)
                group != null && isMember(group, c.identityId) &&
                    isProven(secretOfGroup(groupId), "$groupId|${PeerKeyPolicy.idHex(c.identityId)}")
            }
            else -> true
        }
    }.ifEmpty { null }
}
