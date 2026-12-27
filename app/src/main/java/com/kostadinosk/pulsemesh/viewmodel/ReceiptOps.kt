// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

/*
 * CHAT_ACK and CHAT_READ, and their proofs (docs/PROTOCOL.md section 9.3). A proof says that the payload with a
 * certain hash was opened with the key of a contact or group.
 */
package com.kostadinosk.pulsemesh.viewmodel

import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.model.GroupState
import com.kostadinosk.pulsemesh.model.MeshGroup
import com.kostadinosk.pulsemesh.model.MeshPacket
import com.kostadinosk.pulsemesh.service.PeerKeyPolicy
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

private const val MAX_NOTED_PAYLOADS = 8

/** A member's own proof, if it made one, and then the proof of the key. */
private val RECEIPT_PROOF = Regex("""(?:_m([0-9a-f]{32}))?_p([0-9a-f]{32})$""")
private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

/**
 * A payload that was opened with the key of a contact or of a group, in the chat with them. Only for such a payload is
 * there a proof, and there is none for a public channel: this cannot be made for one.
 */
internal class OpenedPayload private constructor(val hash: String) {
    companion object {
        private fun isKeyed(thread: String) = thread.startsWith("dm_") || thread.startsWith("group_")

        /** [payload] has just been opened for [thread]. */
        fun now(thread: String, payload: String): OpenedPayload? =
            if (isKeyed(thread)) OpenedPayload(payloadHash(payload)) else null

        /** What [entry] of [thread] says was opened: the payload with [hash], or the last one. */
        fun stored(thread: String, entry: MeshPacket, hash: String? = null): OpenedPayload? {
            if (!isKeyed(thread) || !entry.isIncoming) return null
            val noted = badgeNotes(entry)?.hashes.orEmpty()
            val found = if (hash == null) noted.lastOrNull() else noted.firstOrNull { it == hash }
            return found?.let { OpenedPayload(it) }
        }
    }
}

/** Notes that [payload] was opened for the entry too: its sender may have sent the message more than once. */
internal fun MeshViewModel.notePayload(thread: String, entry: MeshPacket, payload: String) {
    val notes = badgeNotes(entry) ?: return
    val hash = payloadHash(payload)
    if (hash in notes.hashes) return
    // The first stays: it is the one the message came in.
    val all = notes.hashes + hash
    val kept = if (all.size <= MAX_NOTED_PAYLOADS) all else listOf(all.first()) + all.takeLast(MAX_NOTED_PAYLOADS - 1)
    val start = notes.hashRange.first
    val end = start + notes.hashes.sumOf { " | PAY ".length + it.length }
    val badge = entry.rawHexBadge.replaceRange(start, end, kept.joinToString("") { " | PAY $it" })
    persistentChatManager.updatePacketTransportBadge(thread, entry.id, entry.transport, badge)
}

/** The ID under which the sender of an incoming entry sent it: two of one ID are kept as "id" and "id~1". */
internal fun sentIdOf(entry: MeshPacket): String = entry.id.replace(Regex("(~\\d+)+$"), "")

/** The secret only this phone and the holder of [peerKey] can compute. */
private fun MeshViewModel.secretWith(peerKey: String): ByteArray? =
    runCatching { TacticalE2eeManager.computeEcdhSharedSecret(prefs.ecPrivateKey, peerKey) }.getOrNull()

/** The keys of the members, the one in use first: who confirms a message may not have a new key yet. */
private fun MeshViewModel.secretsOfGroup(groupId: String): List<ByteArray> =
    myGroup(groupId)?.let { readingKeys(it) }.orEmpty().map { android.util.Base64.decode(it.text, android.util.Base64.DEFAULT) }

private fun proofOf(secret: ByteArray, text: String): String {
    val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(secret, "HmacSHA256")) }
    return hex(mac.doFinal(text.toByteArray(Charsets.UTF_8)).copyOf(16))
}

private fun isSame(a: String, b: String) = MessageDigest.isEqual(a.toByteArray(), b.toByteArray())

/** The texts of the three proofs differ, so that none passes for another. */
private fun directText(type: String, ackedId: String, acker: String, hash: String) =
    "PM_RCPT_V1|$type|$ackedId|${PeerKeyPolicy.idHex(acker)}|$hash"

private fun memberText(type: String, groupId: String, ackedId: String, acker: String, hash: String) =
    "PM_RCPT_M1|$type|$groupId|$ackedId|${PeerKeyPolicy.idHex(acker)}|$hash"

private fun groupText(type: String, groupId: String, ackedId: String, acker: String, hash: String) =
    "PM_RCPT_G1|$type|$groupId|$ackedId|${PeerKeyPolicy.idHex(acker)}|$hash"

/** A key that the full ID [id] is made from, and that this phone has for them. */
internal fun MeshViewModel.certifiedKeyOf(id: String): String? = contactKeyOf(id)?.takeIf { PeerKeyPolicy.certifies(id, it) }

/**
 * The key with which a member proves a receipt to [authorId]: the one the packet brought if it is certified as the
 * author's or as a member's, which is what a phone has that signed up and was not started again. Else one it knows.
 */
private fun MeshViewModel.authorKey(group: MeshGroup, authorId: String, attached: String): String? {
    val brought = attached.trim().takeIf {
        TacticalE2eeManager.isValidEcPublicKeyBase64(it) &&
            (PeerKeyPolicy.certifies(authorId, it) || stateOf(group).isIn(PeerKeyPolicy.keyedHex(authorId, it)))
    }
    return brought ?: certifiedKeyOf(authorId)
}

/**
 * The packet ID of a CHAT_ACK or CHAT_READ to [toId]. With [opened] it ends in a proof that only the two ends can make;
 * for a group, one that any member can make and, if this phone has a certified key of the author, one that only this
 * phone and the author can. [attached] is the key the message brought. The payload stays the message ID, which 2.4.9
 * reads.
 */
internal fun MeshViewModel.receiptPacketId(
    type: String, ackedId: String, toId: String, opened: OpenedPayload?, groupId: String = "", attached: String = ""
): String {
    val me = _uiState.value.localNodeId
    val prefix = if (type == "CHAT_READ") "read" else "ack"
    val plain = "${prefix}_${ackedId}_${me}_${System.currentTimeMillis() and 0xFFFF}"
    if (opened == null) return plain
    if (groupId.isBlank()) {
        val secret = contactKeyOf(fullIdOf(toId))?.let { secretWith(it) } ?: return plain
        return "${plain}_p${proofOf(secret, directText(type, ackedId, me, opened.hash))}"
    }
    val group = myGroup(groupId) ?: return plain
    val key = secretsOfGroup(groupId).firstOrNull() ?: return plain
    val own = authorKey(group, toId, attached)?.let { secretWith(it) }
        ?.let { "_m" + proofOf(it, memberText(type, groupId, ackedId, me, opened.hash)) }.orEmpty()
    return "$plain${own}_p${proofOf(key, groupText(type, groupId, ackedId, me, opened.hash))}"
}

/**
 * A receipt that counts. [isProven]: someone who could open the message made it. [isMadeBy]: it has a proof that only
 * the holder of this key can make, so it says who it was.
 */
internal class Receipt(val isProven: Boolean, val isMadeBy: (key: String) -> Boolean = { false })

/** Every public key that this phone has seen, but its own. */
internal fun MeshViewModel.knownKeys(): Set<String> =
    (prefs.getAllPeerPublicKeys().values + peersBackingMap.values.map { it.publicKeyBase64 } +
        prefs.getAllKnownUsernameClaims().map { it.publicKeyBase64 })
        .map { it.trim() }
        .filter { it != prefs.ecPublicKey && TacticalE2eeManager.isValidEcPublicKeyBase64(it) }
        .toSet()

/**
 * The keys of [known] that certify the member of the entry [first] of [state]: by the ID of the key, by another ID they
 * go by, or, for an entry of four characters, by a full ID with that ending. Only a proof with one of them counts for
 * the member. Empty if this phone knows none.
 */
internal fun MeshViewModel.keysOfMember(state: GroupState, first: String, known: Set<String>): List<String> {
    val member = state.members[first] ?: return emptyList()
    val ids = setOf(first, member.id)
    val certified = known.filter { key ->
        val hex = PeerKeyPolicy.keyedHex(first, key)
        hex in ids || (member.id.length == 4 && hex.endsWith(member.id))
    }
    // An ID made from a name certifies no key: the one of a contact the user chose speaks for it.
    val linked = ids.filter { it.length == 16 && isChosenContact("0x$it") }.mapNotNull { contactKeyOf("0x$it") }
    return (certified + linked).distinct()
}

/** The hashes of what this phone sent under [ackedId]: as noted, and of the copy that waits. */
private fun MeshViewModel.sentHashes(ackedId: String): List<String> {
    val queued = dtnCourierEngine.queued(ackedId)?.first?.payload?.let { payloadHash(it) }
    return (dtnCourierEngine.sent.hashesOf(ackedId) + listOfNotNull(queued)).distinct()
}

/** Notes what leaves this phone under its own name, so that a receipt for it can be checked later. */
internal fun MeshViewModel.noteSent(packet: WireMeshPacket): WireMeshPacket {
    if (packet.type !in setOf("E2EE_DM", "GROUP_CHAT", "GROUP_INVITE")) return packet
    val source = PeerKeyPolicy.idHex(packet.srcNodeId)
    if (source == selfHex() || source == PeerKeyPolicy.idHex(_uiState.value.localNodeId)) {
        val id = packet.packetId.substringBefore(RETRY_MARK)
        dtnCourierEngine.sent.addHash(id, payloadHash(packet.payload), packet.groupId)
    }
    return packet
}

/**
 * Null if the receipt [c] for [ackedId] is to be ignored: this phone did not send that message to [c]'s sender, or a
 * proof is wrong or names something that was not sent. Not proven is a receipt without proof, as 2.4.9 sends it.
 */
internal fun MeshViewModel.receiptProofOf(c: IncomingPacketContext, ackedId: String): Receipt? {
    // Changes are not confirmed. A 2.4.9 phone confirms the ones it cannot read as group messages.
    if (ackedId.startsWith("chg_")) return null
    val entryId = ackedId.substringBefore(RETRY_MARK)
    val threads = persistentChatManager.threadsWithOwnMessage(entryId)
    // A group state is no message of a chat, but its members confirm it too.
    val state = if (threads.isEmpty()) dtnCourierEngine.queued(entryId)?.first?.takeIf { it.type == "GROUP_INVITE" } else null
    // Nothing of this phone has the ID: there is nothing that the receipt could mark as read or remove.
    if (threads.isEmpty() && state == null) return Receipt(false)
    // A message that waits for its key has not left, so nobody can have it.
    val own = threads.filter { persistentChatManager.getPacket(it, entryId)?.waitsForKey() != true }
    val proof = RECEIPT_PROOF.find(c.packet.packetId)
    val personal = proof?.groupValues?.get(1).orEmpty()
    val shared = proof?.groupValues?.get(2).orEmpty()
    val hashes = if (proof == null) emptyList() else sentHashes(entryId)
    val type = c.packet.type
    val acker = c.packet.srcNodeId

    // A contact that has sent a proof once is not believed without one. 2.4.9 never sends one.
    fun unproven(contact: String?) = Receipt(false).takeIf { contact == null || !prefs.provesReceipts(contact) }

    fun direct(peer: String): Receipt? {
        val key = contactKeyOf(peer)
        if (proof == null) return unproven(key ?: peer)
        val secret = key?.let { secretWith(it) } ?: return null
        if (hashes.none { isSame(proofOf(secret, directText(type, ackedId, acker, it)), shared) }) return null
        prefs.setProvesReceipts(key)
        return Receipt(true)
    }

    // The group's key is known to every member, so its proof says nothing about which of them made it.
    fun inGroup(groupId: String): Receipt? {
        val group = myGroup(groupId)
        if (group == null || !group.memberIds.any { isSameContact(it, c.identityId) }) return null
        if (proof == null) return unproven(contactKeyOf(c.identityId))
        fun isMadeBy(key: String): Boolean {
            val secret = secretWith(key)?.takeIf { personal.isNotEmpty() } ?: return false
            val isTheirs = hashes.any { isSame(proofOf(secret, memberText(type, groupId, ackedId, acker, it)), personal) }
            if (isTheirs) prefs.setProvesReceipts(key)
            return isTheirs
        }
        val isOfMember = secretsOfGroup(groupId).any { key ->
            hashes.any { isSame(proofOf(key, groupText(type, groupId, ackedId, acker, it)), shared) }
        }
        // Their own proof is enough from a member listed by this very ID, also if they have a newer group key.
        val isOwn = certifiedKeyOf(c.identityId)?.let { isMadeBy(it) } == true &&
            PeerKeyPolicy.idHex(c.identityId) in stateOf(group).inFull
        return if (isOfMember || isOwn) Receipt(true, ::isMadeBy) else null
    }

    if (state != null) return inGroup(state.groupId)
    val verdicts = own.mapNotNull { thread ->
        when {
            thread.startsWith("dm_") -> {
                val peer = thread.removePrefix("dm_")
                if (isSameContact(peer, c.identityId)) direct(peer) else null
            }
            thread.startsWith("group_") -> inGroup(thread.removePrefix("group_"))
            // Nobody can prove a receipt for a public message.
            else -> Receipt(false)
        }
    }
    return verdicts.firstOrNull { it.isProven } ?: verdicts.firstOrNull()
}
