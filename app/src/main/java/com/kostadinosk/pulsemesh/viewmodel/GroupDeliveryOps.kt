// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

/*
 * A group message, state or change of this phone waits in the courier queue for the members who should have it, and
 * is handed over under a key that still counts (docs/PROTOCOL.md section 9.3). model/GroupDelivery.kt says who is
 * waited for.
 */
package com.kostadinosk.pulsemesh.viewmodel

import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.model.MeshGroup
import com.kostadinosk.pulsemesh.model.Waiting
import com.kostadinosk.pulsemesh.service.PeerKeyPolicy
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import org.json.JSONObject

private val GROUP_TYPES = setOf("GROUP_CHAT", "GROUP_INVITE", TYPE_MSG_CHANGE)
private const val RESEND_AGE_MS = 10 * 60_000L
private const val MAX_RESENT = 5

private fun isOfGroup(packet: WireMeshPacket) = packet.type in GROUP_TYPES && packet.groupId.isNotBlank()

/** Not so for what this phone queued for a guest of its web portal. */
private fun MeshViewModel.isOwnGroupPacket(packet: WireMeshPacket) =
    isOfGroup(packet) && PeerKeyPolicy.idHex(packet.srcNodeId).let {
        it == selfHex() || it == PeerKeyPolicy.idHex(_uiState.value.localNodeId)
    }

/**
 * Whom [packet] waits for when it is queued for the first time. Null if it is no group packet of this phone. A message
 * is for those who were in when it was written, also if its copy is made again later.
 */
internal fun MeshViewModel.audienceOf(packet: WireMeshPacket): Waiting? {
    if (!isOwnGroupPacket(packet)) return null
    val state = stateOf(myGroup(packet.groupId) ?: return null)
    val self = selfHex()
    var members = state.inIds.filter { it != self }
    if (packet.type == "GROUP_INVITE") {
        // Only for those who are given the key by this one.
        val keys = runCatching { JSONObject(packet.encryptedKeysJson) }.getOrNull() ?: return null
        members = members.filter { keys.has(normalizeId("0x$it")) }
    }
    val tokens = members.flatMapTo(HashSet()) { Waiting.membersOf(state, it) }
    if (packet.type == "GROUP_CHAT") {
        return Waiting(writtenFor(packet.packetId.substringBefore(RETRY_MARK), packet.groupId, tokens))
    }
    return tokens.takeIf { it.isNotEmpty() }?.let { Waiting(it) }
}

private fun MeshViewModel.writtenFor(messageId: String, groupId: String, now: Set<String>): Set<String> =
    dtnCourierEngine.sent.writtenFor(messageId) ?: now.also { dtnCourierEngine.sent.noteWrittenFor(messageId, it, groupId) }

/** A message that waits for its key is written now, for those who are in now. */
internal fun MeshViewModel.noteWrittenFor(messageId: String, groupId: String) {
    val state = stateOf(myGroup(groupId) ?: return)
    val self = selfHex()
    val members = state.inIds.filter { it != self }.flatMapTo(HashSet()) { Waiting.membersOf(state, it) }
    writtenFor(messageId, groupId, members)
}

/** A receipt that counts for [ackedId] came from [c]'s sender: if that is a member who is waited for, note it. */
internal fun MeshViewModel.takeGroupReceipt(c: IncomingPacketContext, ackedId: String, receipt: Receipt) {
    val (packet, known) = dtnCourierEngine.queued(ackedId) ?: return
    val initial = known ?: audienceOf(packet) ?: return
    val state = stateOf(myGroup(packet.groupId) ?: return)
    val sender = PeerKeyPolicy.idHex(c.identityId)
    var who = Waiting.membersOf(state, memberId(state, c.canonicalSrcId) ?: sender) + Waiting.membersOf(state, sender)
    // Four characters that nobody is proven for stand for whoever has a key with that ending.
    if (who.isEmpty()) who = state.openShorts.filter { sender.endsWith(it) }.flatMapTo(HashSet()) { Waiting.membersOf(state, it) }
    // For a member whose key is known, only what that key made counts, whatever ID the receipt names. A receipt without
    // proof does not count for one who has proved before.
    val seen = knownKeys()
    who = who.filterTo(HashSet()) { token ->
        val keys = keysOfMember(state, token.substringBefore(':'), seen)
        if (receipt.isProven) keys.isEmpty() || keys.any(receipt.isMadeBy) else keys.none { prefs.provesReceipts(it) }
    }
    dtnCourierEngine.updateWaiting(ackedId, initial) { it.confirmed(who, receipt.isProven) }
}

/** True if a key that still counts opens [packet]. */
internal fun MeshViewModel.isUnderLiveKey(packet: WireMeshPacket): Boolean {
    val group = myGroup(packet.groupId) ?: return false
    return openGroupText(packet.payload, group) != null
}

/**
 * Drops what nobody waits for any more, and encrypts waiting messages and changes again if their key does not count,
 * or if it is not the one in use and nobody came into the group since they were written. Returns what was encrypted
 * again. An old state stays until a newer one takes its place.
 */
internal fun MeshViewModel.refreshGroupQueue(): List<WireMeshPacket> {
    // What is queued from now on has its list from the start.
    if (!peerIdentity.hasListedOldCopies) {
        peerIdentity.hasListedOldCopies = true
        listOldCopies()
    }
    val again = mutableListOf<WireMeshPacket>()
    for ((packet, waiting) in dtnCourierEngine.waitingBundles()) {
        val entry = if (packet.type != "GROUP_CHAT") null else {
            val id = packet.packetId.substringBefore(RETRY_MARK)
            persistentChatManager.getPacket("group_${packet.groupId}", id) ?: run {
                // Deleted or burnt: there is nothing to deliver any more. One that cannot be read now is still there.
                if (!persistentChatManager.hasRow("group_${packet.groupId}", id)) {
                    dtnCourierEngine.handleCustodyAck(packet.packetId)
                }
                null
            }
        }
        if (packet.type == "GROUP_CHAT" && entry == null) continue
        val group = myGroup(packet.groupId) ?: continue
        val state = stateOf(group)
        val still = waiting.stillIn(state)
        if (still != waiting) dtnCourierEngine.updateWaiting(packet.packetId) { it.stillIn(state) }
        if (still.isDone) continue
        // It is also not sent again by what still tries to send it from before.
        if (!isUnderLiveKey(packet)) pendingAckFailoverJobs.remove(packet.packetId)?.cancel()
        if (packet.type == "GROUP_INVITE") continue
        val key = state.key?.text ?: continue
        if (opens(packet.payload, key)) continue
        if (still.hasNewcomer(state, selfHex()) && isUnderLiveKey(packet)) continue
        val text = state.keys.firstNotNullOfOrNull { open(packet.payload, it.text) }
            ?: entry?.takeIf { !it.isUnsent && !it.content.startsWith("[[PM_FILE]]:") }?.content
            ?: continue
        val payload = TacticalE2eeManager.encryptWithGroupKey(text, key) ?: continue
        val next = packet.copy(payload = payload, groupName = group.groupName, memberIdsCsv = memberListOf(group))
        // A receipt can name the old payload or the new one.
        noteSent(packet)
        dtnCourierEngine.replaceQueued(noteSent(next))
        again += next
    }
    return again
}

/** Group copies that 2.4.9 queued have no list: they get one of those who are in now. */
private fun MeshViewModel.listOldCopies() {
    for (packet in dtnController.activeBundles().filter { isOwnGroupPacket(it) }) {
        if (dtnCourierEngine.queued(packet.packetId)?.second != null) continue
        val waiting = audienceOf(packet) ?: continue
        dtnCourierEngine.updateWaiting(packet.packetId, waiting) { it }
    }
}

private fun open(payload: String, key: String): String? = TacticalE2eeManager.decryptWithGroupKey(payload, key)
    .takeUnless { it == "[Group Decryption Failed]" || it == "[Group Key Missing / Decryption Failed]" }

private fun opens(payload: String, key: String) = open(payload, key) != null

/** The group changed: what waits is encrypted with the key in use, and the newest of that goes out at once. */
internal fun MeshViewModel.resendUnderNewKey(group: MeshGroup) {
    val oldest = System.currentTimeMillis() - RESEND_AGE_MS
    refreshGroupQueue()
        .filter { it.type == "GROUP_CHAT" && it.groupId == group.groupId && it.timestamp >= oldest }
        .sortedByDescending { it.timestamp }.take(MAX_RESENT)
        .forEach {
            pendingAckFailoverJobs.remove(it.packetId)?.cancel()
            sendOmniPacket(it)
        }
}

/** Whether a queued packet is for the phone [peerId], which came near or asked. "ALL" is whoever is there. */
internal fun MeshViewModel.isHandedTo(packet: WireMeshPacket, peerId: String): Boolean {
    // One that was removed since the list was made is not sent. Only a group packet has to be read for more.
    if (!isOfGroup(packet)) return dtnCourierEngine.isQueued(packet.packetId)
    val waiting = (dtnCourierEngine.queued(packet.packetId) ?: return false).second
    if (waiting == null && !isOwnGroupPacket(packet)) return true
    if (!isUnderLiveKey(packet)) return false
    if (waiting == null) return true
    val state = stateOf(myGroup(packet.groupId) ?: return false)
    val left = waiting.stillIn(state).left
    if (peerId.equals("ALL", ignoreCase = true)) return left.isNotEmpty()
    val full = PeerKeyPolicy.idHex(fullIdOf(peerId))
    val ids = setOfNotNull(full, memberId(state, peerId))
    val entries = state.members.filter { (first, m) -> first in ids || m.id in ids }
    // Who is not in the group at all may carry it to who is.
    if (entries.isEmpty()) return left.isNotEmpty()
    return left.any { it.substringBefore(':') in entries.keys }
}

/** The queued packets that are for [peerId], in the order in which they are handed over. */
internal fun MeshViewModel.queuedFor(peerId: String): List<WireMeshPacket> {
    refreshGroupQueue()
    return dtnController.activeBundles().filter { isHandedTo(it, peerId) }
}

/** The answer to a phone that says which copies it carries. */
internal fun MeshViewModel.missingFor(peerId: String, bloom: String): List<WireMeshPacket> {
    refreshGroupQueue()
    return dtnController.onRemoteBloomSyncReceived(bloom) { isHandedTo(it, peerId) }
}
