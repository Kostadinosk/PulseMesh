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
import com.kostadinosk.pulsemesh.service.FileCrypto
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
internal const val MAX_EMOJI_CHARS = 16

internal val PUBLIC_THREADS = setOf("channel_primary", "channel_encrypted")

/** Notes this phone writes into a chat about calls, keys and groups. Nobody else wrote them. */
private val LOCAL_NOTE = Regex("""^\[VOICE CALL]$|^\[KEY MOVED \||AES-256-GCM RANDOM GROUP KEY]$""")

/** Entries the app writes: alarms, reports, positions and canned states. */
private val APP_WRITTEN = Regex("""^\[(SOS|SOS_CLEAR|WEATHER|STATUS|WAYPOINT) \||\| (SOS_CLEAR|QUICK_STATUS)]$|\| WAYPOINT \|""")

private val RECEIPT_PROOF = Regex("""_p([0-9a-f]{32})$""")

internal fun isMessageChange(text: String): Boolean = text.startsWith(CHANGE_PREFIX)

/** What a person typed, as it is sent. One that starts like a change gets an invisible mark, so it stays a message. */
internal fun asTypedText(text: String): String = if (isMessageChange(text)) "\u2060$text" else text

/** Text a person typed. Media, files and signals have their own marks. */
internal fun isTypedText(text: String): Boolean =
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

/**
 * Noted in the badge of a received message: the ID its packet came under. The entry's own [MeshPacket.sourceId] can
 * be the short form, which anyone can come to own later.
 */
internal fun writerNote(identityId: String): String = " | FROM ${PeerKeyPolicy.idHex(identityId)}"

/** Noted too: which packet it was, so that a copy of it is known again without being opened. */
internal fun packetNote(payload: String): String =
    " | PAY ${hex(MessageDigest.getInstance("SHA-256").digest(payload.toByteArray()).copyOf(8))}"

private val WRITER_NOTE = Regex(""" \| FROM ([0-9A-F]+)""")

/** Who wrote [entry]. The packet's own ID and target stand before the note in the badge, so the last one counts. */
private fun writerOf(entry: MeshPacket): String =
    WRITER_NOTE.findAll(entry.rawHexBadge).lastOrNull()?.let { "0x" + it.groupValues[1] } ?: entry.sourceId

/** Full IDs only: a short ID that nobody is known under is not the author for every ID with that ending. */
internal fun MeshViewModel.isSameAuthor(a: String, b: String): Boolean =
    PeerKeyPolicy.idHex(fullIdOf(a)) == PeerKeyPolicy.idHex(fullIdOf(b))

// --- Copies of messages that are here -----------------------------------------------------------

/** The messages of [thread] that [c]'s sender wrote under [packetId]. Another's message with that ID is not one. */
private fun MeshViewModel.entriesFrom(c: IncomingPacketContext, thread: String, packetId: String): Sequence<MeshPacket> {
    if (packetId.isBlank()) return emptySequence()
    // A second message with an ID that was taken is saved as "id~1", and so on.
    return generateSequence(0) { it + 1 }
        .map { persistentChatManager.getPacket(thread, if (it == 0) packetId else "$packetId~$it") }
        .takeWhile { it != null }
        .filterNotNull()
        .filter { it.isIncoming && isSameAuthor(writerOf(it), c.identityId) }
}

/** An entry of this release whose packet proved nobody: it was not opened. */
internal fun MeshPacket.isUnprovenCopy() = isIncoming && WRITER_NOTE.containsMatchIn(rawHexBadge) && " | PAY " !in rawHexBadge

/** True if the stored copy of [c]'s packet was opened: that is noted with its packet. */
internal fun MeshViewModel.isOpenedCopy(c: IncomingPacketContext, thread: String): Boolean {
    val note = packetNote(c.packet.payload)
    return entriesFrom(c, thread, c.packet.packetId).any { note in it.rawHexBadge }
}

/**
 * True if the opened direct message [text] is one that is here, sent again: the same sender under the same ID. A newer
 * one than the entry has the text that its sender edited it to.
 */
internal fun MeshViewModel.takeResentText(c: IncomingPacketContext, thread: String, text: String): Boolean {
    val id = c.packet.packetId
    val entry = entriesFrom(c, thread, id).firstOrNull { it.id == id && " | PAY " in it.rawHexBadge } ?: return false
    if (FileCrypto.readOffer(text) != null || entry.content.startsWith("[[PM_FILE]]:")) return false
    val isNewer = !entry.isUnsent && entry.editedAtMs == 0L && entry.content != text && c.packet.timestamp > entry.timestamp
    // Marked as edited just after it was written, so that the edit itself and any later one still apply.
    if (isNewer && persistentChatManager.editPacketContent(thread, id, text, entry.timestamp + 1)) {
        refreshConversationsList()
        pulseMeshWebServer.notifyStateChanged()
    }
    return true
}

/** An entry that an earlier release stored: it has no note of its packet. */
private fun MeshPacket.isFromBefore(packetId: String) =
    !WRITER_NOTE.containsMatchIn(rawHexBadge) && rawHexBadge.startsWith("[$packetId | ")

/**
 * True if [c]'s packet is one that is stored already. Seen packet IDs are only in memory, so after a restart old
 * messages arrive as if new. A ratchet cannot open one twice, so this is asked before it is opened.
 */
internal fun MeshViewModel.isStoredPacket(c: IncomingPacketContext, thread: String): Boolean {
    val note = packetNote(c.packet.payload)
    return entriesFrom(c, thread, c.packet.packetId).any {
        note in it.rawHexBadge || it.isFromBefore(c.packet.packetId)
    }
}

/**
 * True if the opened message is here already: the same text again, or one that was edited or unsent here, which no
 * copy brings back.
 */
internal fun MeshViewModel.isStoredMessage(c: IncomingPacketContext, thread: String, text: String): Boolean =
    entriesFrom(c, thread, c.packet.packetId).any { it.isUnsent || it.editedAtMs > 0L || it.content == text }

/**
 * True if the message that a packet of [c]'s sender is for, which does not open, was opened before: its sender
 * proved it then. It is confirmed again, and nothing is reset or asked for.
 */
internal fun MeshViewModel.wasOpenedBefore(c: IncomingPacketContext, thread: String): Boolean {
    // A file that is offered again has a new key: only what was opened counts.
    val id = c.packet.packetId
    return entriesFrom(c, thread, id).any {
        " | PAY " in it.rawHexBadge || " | E2EE " in it.rawHexBadge || it.isFromBefore(id)
    }
}

/** The group, if this phone is one of its members. */
internal fun MeshViewModel.myGroup(groupId: String): MeshGroup? {
    val group = _uiState.value.meshGroups.firstOrNull { it.groupId == groupId }
        ?: prefs.loadMeshGroups().firstOrNull { it.groupId == groupId }
        ?: return null
    val self = normalizeId(_uiState.value.localNodeId)
    return group.takeIf { g -> g.memberIds.any { normalizeId(it) == self } }
}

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
                openGroupText(packet.payload, group)?.let { applyGroupChange(c, group.groupId, it) }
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
    // Only a key that the author's full ID is made from speaks for them. Any other can be a stranger's that was
    // announced under that ID, and a short ID is anyone's who has a key with that ending.
    if (!PeerKeyPolicy.certifies(c.identityId, change.pk)) return
    if (!TacticalE2eeManager.verifyEcSignature(change.pk, change.signedText(), change.sig)) return
    applyChange(thread, change, c.identityId, c.canonicalSrcId)
}

/** [author] is proven to have made [change]. It is applied to a message of [thread] only, now or when it arrives. */
private fun MeshViewModel.applyChange(thread: String, change: MessageChange, author: String, actor: String) {
    // What did not open is not the message: the change waits for it.
    val entry = persistentChatManager.getPacket(thread, change.target)
        ?.takeUnless { thread.startsWith("dm_") && it.isUnprovenCopy() }
    if (entry == null) {
        holdChange(thread, change, author, actor)
    } else if (changeEntry(thread, entry, change, author, actor)) {
        refreshConversationsList()
        pulseMeshWebServer.notifyStateChanged()
        scheduleAccountBackupSync()
    }
}

/** True if [change] changed [entry]. */
internal fun MeshViewModel.changeEntry(
    thread: String, entry: MeshPacket, change: MessageChange, author: String, actor: String
): Boolean {
    if (entry.isUnsent || entry.isNoteOfThisPhone()) return false
    if (change.op != OP_REACT) {
        if (!entry.isIncoming) return false
        if (thread.startsWith("dm_")) {
            if (!isSameAuthor(entry.sourceId, author)) return false
            // A contact's new key does not rewrite what the old one wrote, while the user has not seen the change.
            if (prefs.peerKeyChangedAt(fullIdOf(author)) > entry.timestamp) return false
        } else if (PeerKeyPolicy.idHex(writerOf(entry)) != PeerKeyPolicy.idHex(author)) {
            // [author] is certified and full. A short ID never becomes one, also if it is resolved later.
            return false
        }
    }
    return when (change.op) {
        OP_EDIT -> entry.isEditable() && change.at > entry.editedAtMs && change.text.isNotBlank() &&
            isTypedText(change.text) && persistentChatManager.editPacketContent(thread, entry.id, change.text, change.at)
        OP_UNSEND -> persistentChatManager.unsendPacket(entry.id, thread).also {
            if (it) dropFileOf(thread, entry)
        }
        else -> change.emoji.isNotBlank() && change.emoji.length <= MAX_EMOJI_CHARS &&
            isLatestReaction("$thread|${entry.id}|$actor|${change.emoji}", change.at) &&
            persistentChatManager.setReaction(thread, entry.id, change.emoji, actor, change.on)
    }
}

/** Stops the transfers of an unsent entry and removes its file, unless another entry has the same one. */
private fun MeshViewModel.dropFileOf(thread: String, entry: MeshPacket) {
    chunkedFileTransferManager.cancelTransfers(entry.id) { chat, sender ->
        val isThisChat = chat == thread || (chat.startsWith("dm_") && thread.startsWith("dm_") &&
            isSameContact(chat.removePrefix("dm_"), thread.removePrefix("dm_")))
        // What is being received is its sender's, what is being sent is this phone's.
        isThisChat && if (entry.isIncoming) sender != null && isSameContact(sender, writerOf(entry)) else sender == null
    }
    if (entry.attachmentPath.isNotBlank() && !persistentChatManager.isAttachmentInUse(entry.attachmentPath)) {
        chunkedFileTransferManager.deleteAttachment(entry.attachmentPath)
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

/** Forgets what still had to go out for a chat that is deleted. */
internal fun MeshViewModel.forgetPendingChanges(threadId: String) {
    synchronized(outboxLock) { savePendingChanges(loadPendingChanges().filterNot { it.thread == threadId }) }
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
            val key = ensureGroupKey(found.groupId) ?: return false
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
        memberIdsCsv = group?.let { memberListOf(it) }.orEmpty(),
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
    enqueueDtnPacket(wire, about = if (pending.op == OP_REACT) "" else pending.target)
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
    scheduleAccountBackupSync()
    // A message that has not left yet is sent with the new text when its key arrives.
    if (!entry.waitsForKey()) queueChange(PendingChange(threadId, packetId, OP_EDIT, at = editedAt))
}

internal fun MeshViewModel.unsendOwnMessage(packetId: String) {
    val thread = threadOfMessage(packetId) ?: return
    val entry = persistentChatManager.getPacket(thread, packetId) ?: return
    if (entry.isIncoming || entry.isUnsent || entry.isNoteOfThisPhone()) return
    if (!persistentChatManager.unsendPacket(packetId, thread)) return
    stopSending(packetId)
    dropFileOf(thread, entry)
    refreshConversationsList()
    scheduleAccountBackupSync()
    if (!entry.waitsForKey()) queueChange(PendingChange(thread, packetId, OP_UNSEND))
}

/** The message, its file and its retries are not tried again, and this phone no longer hands any of them on. */
private fun MeshViewModel.stopSending(packetId: String) {
    cancelledSends.add(packetId)
    // A file that was offered again has an ID of its own.
    fun isOf(id: String) = id == packetId || id.startsWith("$packetId$RETRY_MARK")
    val carried = dtnController.activeBundles().map { it.packetId }.filter(::isOf)
    for (id in (listOf(packetId) + carried + pendingChatAcks.keys.filter(::isOf)).distinct()) {
        pendingChatAcks[id] = true
        pendingAckFailoverJobs.remove(id)?.cancel()
        dtnController.onCustodyAckReceived(id)
    }
    _uiState.update { it.copy(pendingDtnCount = dtnController.activeCount()) }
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

/** The keys of the members, the one in use first: who confirms a message may not have a new key yet. */
private fun MeshViewModel.secretsOfGroup(groupId: String): List<ByteArray> =
    myGroup(groupId)?.let { readingKeys(it) }.orEmpty().map { android.util.Base64.decode(it.text, android.util.Base64.DEFAULT) }

private fun receiptProof(secret: ByteArray, type: String, ackedId: String, ackerId: String): String {
    val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(secret, "HmacSHA256")) }
    val text = "PM_RCPT_V1|$type|$ackedId|${PeerKeyPolicy.idHex(ackerId)}"
    return hex(mac.doFinal(text.toByteArray(Charsets.UTF_8)).copyOf(16))
}

/**
 * The packet ID of a CHAT_ACK or CHAT_READ to [toId]. It ends in a proof that only the two ends (or, for a group,
 * its members) can make. The payload stays the message ID, which 2.4.9 reads.
 */
internal fun MeshViewModel.receiptPacketId(
    type: String, ackedId: String, toId: String, groupId: String = "", isProven: Boolean = true
): String {
    val me = _uiState.value.localNodeId
    val prefix = if (type == "CHAT_READ") "read" else "ack"
    val plain = "${prefix}_${ackedId}_${me}_${System.currentTimeMillis() and 0xFFFF}"
    if (!isProven) return plain
    val secret = if (groupId.isNotBlank()) secretsOfGroup(groupId).firstOrNull() else contactKeyOf(fullIdOf(toId))?.let { secretWith(it) }
    return if (secret == null) plain else "${plain}_p${receiptProof(secret, type, ackedId, me)}"
}

/**
 * What [c]'s receipt for [ackedId] is worth. True: it proves that it comes from who the message was sent to. False:
 * nothing proves that, so it only shows the message as delivered. Null: it does not count at all.
 */
internal fun MeshViewModel.receiptProofOf(c: IncomingPacketContext, ackedId: String): Boolean? {
    // Nobody confirms a change, and a receipt must not take its queued copy.
    if (ackedId.startsWith("chg_")) return null
    val entryId = ackedId.substringBefore(RETRY_MARK)
    val threads = persistentChatManager.threadsWithOwnMessage(entryId)
    // A group state is no message of a chat, but its members confirm it too.
    val state = if (threads.isEmpty()) dtnCourierEngine.queued(entryId)?.first?.takeIf { it.type == "GROUP_INVITE" } else null
    if (threads.isEmpty() && state == null) return false
    // A message that waits for its key has not left, so nobody can have it.
    val own = threads.filter { persistentChatManager.getPacket(it, entryId)?.waitsForKey() != true }
    val proof = RECEIPT_PROOF.find(c.packet.packetId)?.groupValues?.get(1)
    // A contact that has sent a proof once is not believed without one. 2.4.9 never sends one. A group's key is
    // known to every member, so its proof says nothing about what one of them runs.
    fun check(secrets: List<ByteArray>, contact: String?, sender: String? = contact): Boolean? {
        if (proof == null) return false.takeIf { sender == null || !prefs.provesReceipts(sender) }
        val expected = secrets.map { receiptProof(it, c.packet.type, ackedId, c.packet.srcNodeId) }
        if (expected.none { MessageDigest.isEqual(it.toByteArray(), proof.toByteArray()) }) return null
        contact?.let { prefs.setProvesReceipts(it) }
        return true
    }
    fun inGroup(groupId: String): Boolean? {
        val group = myGroup(groupId)
        if (group == null || !isMember(group, c.identityId)) return null
        return check(secretsOfGroup(groupId), null, sender = contactKeyOf(c.identityId))
    }
    if (state != null) return inGroup(state.groupId)
    val verdicts = own.mapNotNull { thread ->
        when {
            thread.startsWith("dm_") -> {
                val peer = thread.removePrefix("dm_")
                if (!isSameContact(peer, c.identityId)) return@mapNotNull null
                val key = contactKeyOf(peer)
                check(listOfNotNull(key?.let { secretWith(it) }), key ?: peer)
            }
            thread.startsWith("group_") -> inGroup(thread.removePrefix("group_"))
            else -> false
        }
    }
    return if (verdicts.isEmpty()) null else true in verdicts
}
