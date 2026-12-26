// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel

import android.util.Base64
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.model.GroupLog
import com.kostadinosk.pulsemesh.model.GroupRemoval
import com.kostadinosk.pulsemesh.model.GroupRequest
import com.kostadinosk.pulsemesh.model.MeshGroup
import com.kostadinosk.pulsemesh.model.MeshPacket
import com.kostadinosk.pulsemesh.model.PacketType
import com.kostadinosk.pulsemesh.service.PeerKeyPolicy
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import com.kostadinosk.pulsemesh.util.AppStrings
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject

/*
 * Who may change a group, and who may put this phone into one (docs/PROTOCOL.md section 10).
 *
 * Any current member can change a group. A sender is proven by the key that wrapped the group key or made the tag:
 * one that matches their ID, or the key of a contact the user verified or wrote to. A full member ID is recorded
 * only for a contact the user chose, or from a change that a member proved. The group ID, the member IDs and the
 * name are on the air, so none of them says anything about who sent a packet. GroupState.kt orders the changes.
 */

/** The block in `encryptedKeysJson` that 2.4.9 does not read: number, full member IDs, order and one tag each. */
private const val BLOCK = "pm3"
/** The payload of a GROUP_JOIN: a courier keeps no packet without one. */
private const val JOIN_ASKED = "join"
private const val JOIN_REFUSED = "no"
private const val MAX_STRANGER_REQUESTS = 5
private const val MAX_CONTACT_REQUESTS = 10
private const val MAX_DROPPED_PER_GROUP = 50
private const val MAX_DROPPED_GROUPS = 100
private const val MAX_REFUSED_INVITES = 200
private const val ANSWER_INTERVAL_MS = 10 * 60_000L
private const val CODE_VALID_MS = 60 * 60_000L
private const val CODE_ANSWER_MS = 24 * CODE_VALID_MS
private const val NOTICE_BADGE = "[GROUP NOTICE]"

private fun hexOf(id: String) = PeerKeyPolicy.idHex(id)

private fun MeshViewModel.selfHex() = hexOf(_uiState.value.localNodeId)

private fun MeshViewModel.tr(en: String, el: String) = AppStrings.tr(_uiState.value.appLanguage, en, el)

private fun MeshViewModel.storedGroup(groupId: String) = prefs.loadMeshGroups().firstOrNull { it.groupId == groupId }

/** How a member is shown: the ID this phone lists them by. */
private fun MeshViewModel.shownId(hex: String): String =
    if (hex == selfHex()) "0x${normalizeId(_uiState.value.localNodeId)}" else prefs.peerIds.uiIdOf("0x$hex")

// --- Who is a member --------------------------------------------------------------------------

/** A contact the user verified or wrote to, and whose key has not changed unasked. */
private fun MeshViewModel.isChosenContact(id: String): Boolean =
    prefs.isPeerExplicitlyVerified(id) || (!hasKeyWarning(id) && isKnownChat("dm_" + prefs.peerIds.uiIdOf(id)))

/** The keys that prove [c]'s packet is from the ID it names, if it was made with one of them. */
private fun MeshViewModel.provenKeys(c: IncomingPacketContext): List<String> {
    val id = c.identityId
    if (hexOf(id).length != 16) return emptyList()
    val known = contactKeyOf(id)
    return listOfNotNull(known, c.packet.senderPubKey.trim()).distinct().filter {
        TacticalE2eeManager.isValidEcPublicKeyBase64(it) &&
            (PeerKeyPolicy.certifies(id, it) || (it == known && isChosenContact(id)))
    }
}

/**
 * The full ID of the member listed as [entry], or null if nobody is proven for it. Four characters are easy to copy,
 * and a full ID in a list of 2.4.9 is only a claim, so both stand for what was recorded with the group, or for a
 * contact the user chose.
 */
private fun MeshViewModel.memberId(group: MeshGroup, entry: String): String? {
    val hex = hexOf(entry)
    if (hex.isEmpty()) return null
    val recorded = group.fullMemberIds.orEmpty().filter { it.endsWith(hex) }
    if (recorded.isNotEmpty()) return recorded.singleOrNull()
    val self = selfHex()
    if (self.endsWith(hex)) return self
    val full = if (hex.length == 16) hex else hexOf(fullIdOf(entry))
    return full.takeIf { it.length == 16 && isChosenContact("0x$it") }
}

private fun MeshViewModel.isCurrentMember(group: MeshGroup, hex: String): Boolean {
    if (hex.length != 16) return false
    // Two members can end the same: then both are recorded, and either of them is one.
    val isRecorded = hex in group.fullMemberIds.orEmpty() &&
        group.memberIds.any { hexOf(it).length <= 4 && hex.endsWith(hexOf(it)) }
    return isRecorded || group.memberIds.any { memberId(group, it) == hex }
}

/** For groups stored without full IDs: records the members who are contacts the user chose. */
internal fun MeshViewModel.recordGroupMemberIds() {
    val groups = prefs.loadMeshGroups()
    if (groups.none { it.fullMemberIds == null }) return
    val self = selfHex()
    val recorded = groups.map { group ->
        if (group.fullMemberIds != null) return@map group
        val ids = group.memberIds.mapNotNull { memberId(group, it) } + self
        group.copy(fullMemberIds = ids.filter { it.length == 16 }.distinct())
    }
    prefs.saveMeshGroups(recorded)
    _uiState.update { it.copy(meshGroups = recorded) }
}

/** The members as a change lists them: 16 characters for those who are proven, 4 for the others. */
private fun MeshViewModel.listed(group: MeshGroup): List<String> =
    group.memberIds.map { memberId(group, it) ?: hexOf(it).takeLast(4) }.distinct()

private fun MeshViewModel.stateOf(group: MeshGroup) = GroupState(
    members = listed(group),
    version = group.version,
    base = group.version - 1,
    mark = group.log.mark.ifBlank { keyMark(prefs.getGroupAesKey(group.groupId) ?: group.groupKeyBase64) },
    history = group.log.history,
    removed = group.log.removed
)

internal fun MeshViewModel.saveGroup(group: MeshGroup) {
    val all = prefs.loadMeshGroups().filterNot { it.groupId == group.groupId } + group
    prefs.saveMeshGroups(all)
    _uiState.update { it.copy(meshGroups = all) }
    // What could not be read or had no group yet is taken when it arrives again.
    peerIdentity.droppedGroupPackets.remove(group.groupId)?.forEach { forgetSeenPacketId(it) }
    sendWaitingGroupMessages(group.groupId)
}

/** Messages that the user wrote while this phone had no key for the group. */
private fun MeshViewModel.sendWaitingGroupMessages(groupId: String) {
    if (prefs.getGroupAesKey(groupId) == null) return
    persistentChatManager.findPackets("group_$groupId") { !it.isIncoming && !it.isDelivered && it.waitsForKey() }
        .forEach { retrySendChatPacket(it) }
}

internal fun MeshViewModel.noteDroppedGroupPacket(groupId: String, packetId: String) {
    // Anyone can make up group IDs.
    if (peerIdentity.droppedGroupPackets.size >= MAX_DROPPED_GROUPS && groupId !in peerIdentity.droppedGroupPackets.keys) return
    val dropped = peerIdentity.droppedGroupPackets.getOrPut(groupId) { ConcurrentHashMap.newKeySet() }
    if (dropped.size < MAX_DROPPED_PER_GROUP) dropped.add(packetId)
}

/**
 * An invitation that was not taken does not use up its ID: the genuine one can follow an altered copy, and a change
 * can arrive before the one that made its sender a member.
 */
internal fun MeshViewModel.noteInvite(packetId: String, wasTaken: Boolean) {
    val refused = peerIdentity.refusedInvites
    if (wasTaken) {
        refused.remove(packetId)
        return
    }
    if (refused.size >= MAX_REFUSED_INVITES) refused.clear()
    refused.add(packetId)
}

// --- The tag ----------------------------------------------------------------------------------

/** Binds everything about the group to who sends it and who it is for. Only those two can make it. */
private fun MeshViewModel.groupTag(
    peerKey: String, kind: String, groupId: String, senderHex: String, recipientHex: String,
    name: String, members: String, version: Long, groupKey: String, base: Long, removed: String, history: String
): String? = runCatching {
    val keyHash = if (groupKey.isEmpty()) "" else sha256Hex(Base64.decode(groupKey, Base64.DEFAULT))
    val text = JSONArray(
        listOf("PM_GROUP_V3", kind, groupId, senderHex, recipientHex, name, members, version, keyHash, base, removed, history)
    ).toString()
    val secret = TacticalE2eeManager.computeEcdhSharedSecret(prefs.ecPrivateKey, peerKey)
    val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(secret, "HmacSHA256")) }
    Base64.encodeToString(mac.doFinal(text.toByteArray(Charsets.UTF_8)).copyOf(16), Base64.NO_WRAP)
}.getOrNull()

private fun blockOf(c: IncomingPacketContext): JSONObject? =
    runCatching { JSONObject(c.packet.encryptedKeysJson).getJSONObject(BLOCK) }.getOrNull()

/** The state in [block], if it holds a good tag for this phone made with [senderKey]. */
private fun MeshViewModel.checkTag(
    c: IncomingPacketContext, block: JSONObject, senderKey: String, kind: String, groupId: String, groupKey: String,
    tags: String = "t"
): GroupState? {
    val self = hexOf(c.state.localNodeId)
    val version = block.optLong("v", -1L)
    val base = block.optLong("b", -2L)
    val members = block.optString("m")
    val removed = block.optString("r")
    val history = block.optString("h")
    val list = members.split(",")
    val index = list.indexOf(self)
    if (index < 0 || version < 0L || version >= Long.MAX_VALUE / 2 || base < -1L || (version > 0L && base >= version)) {
        return null
    }
    val expected = groupTag(
        senderKey, kind, groupId, hexOf(c.identityId), self, c.packet.groupName, members, version, groupKey,
        base, removed, history
    ) ?: return null
    val got = block.optJSONArray(tags)?.optString(index).orEmpty()
    if (!MessageDigest.isEqual(expected.toByteArray(), got.toByteArray())) return null
    val dropped = GroupRemoval.listOf(removed)
    // A leave keeps the key, so the state after it goes by the leave's mark.
    val mark = dropped.firstOrNull { it.isLeave && it.version == version }?.mark ?: keyMark(groupKey)
    return GroupState(
        list.filter { it.length == 16 || it.length == 4 }, version, base, mark,
        history.split(",").filter { it.isNotBlank() }, dropped
    )
}

private fun MeshViewModel.tagBlock(
    group: MeshGroup, kind: String, recipients: List<Pair<String, String?>>, groupKey: String,
    members: String = recipients.joinToString(",") { it.first }
): JSONObject {
    val self = selfHex()
    val base = group.version - 1
    val isState = kind == "invite"
    val removed = if (isState) group.log.removed.joinToString(",") else ""
    val history = if (isState) group.log.history.joinToString(",") else ""
    val tags = JSONArray()
    for ((id, key) in recipients) {
        tags.put(
            key?.takeIf { id.length == 16 }
                ?.let {
                    groupTag(
                        it, kind, group.groupId, self, id, group.groupName, members, group.version, groupKey,
                        base, removed, history
                    )
                }
                .orEmpty()
        )
    }
    return JSONObject().put("v", group.version).put("m", members).put("b", base)
        .put("r", removed).put("h", history).put("t", tags)
}

// --- Invitations ------------------------------------------------------------------------------

/** An invitation that opened with its sender's key. [state] is null for one of 2.4.9. */
private class Invitation(
    val key: String, val name: String, val members: List<String>, val fullIds: List<String>, val state: GroupState?
)

private fun MeshViewModel.openInvitation(c: IncomingPacketContext, groupId: String): Invitation? {
    val packet = c.packet
    val blocks = runCatching { JSONObject(packet.encryptedKeysJson) }.getOrNull() ?: return null
    val wrapped = listOf(c.normSelf, "0x${c.normSelf}", "0X${c.normSelf}")
        .map { blocks.optString(it) }.firstOrNull { it.isNotBlank() } ?: return null
    val self = hexOf(c.state.localNodeId)
    fun shown(id: String) = if (normalizeId(id) == c.normSelf) "0x${c.normSelf}" else prefs.peerIds.uiIdOf(id)
    for (senderKey in provenKeys(c)) {
        val key = TacticalE2eeManager.unwrapGroupKeyFromMember(wrapped, prefs.ecPrivateKey, senderKey) ?: continue
        if (blocks.has(BLOCK)) {
            val block = blocks.optJSONObject(BLOCK) ?: return null
            val state = checkTag(c, block, senderKey, "invite", groupId, key) ?: return null
            return Invitation(
                key, packet.groupName, state.members.map { shown("0x$it") }.distinct(),
                state.members.filter { it.length == 16 }, state
            )
        }
        // 2.5.0 marks its keys: such a key without the proof means that the proof was taken off.
        if (TacticalE2eeManager.isMarkedGroupKey(key)) return null
        val listed = packet.memberIdsCsv.split(",").map { it.trim() }.filter { it.isNotBlank() }
        val sender = hexOf(c.identityId)
        if (listed.none { normalizeId(it) == c.normSelf } || listed.none { sender.endsWith(hexOf(it)) }) return null
        // The list is a claim: nobody in it but the sender and this phone counts as proven.
        return Invitation(key, packet.groupName, listed.map { shown(it) }.distinct(), listOf(sender, self), null)
    }
    return null
}

/**
 * The group that [c]'s invitation is one of, after what it may change. Null if it is not taken: then nothing about
 * it is stored, or it waits as a request.
 */
internal fun MeshViewModel.takeGroupInvite(c: IncomingPacketContext, groupId: String): MeshGroup? {
    val sender = hexOf(c.identityId)
    val group = storedGroup(groupId)
    if (group != null && !isCurrentMember(group, sender)) return null
    val invitation = openInvitation(c, groupId) ?: return null
    if (group != null) return updateGroup(c, group, invitation)

    val state = invitation.state
    val version = state?.version ?: 0L
    if (version > MAX_FIRST_VERSION) return null
    val left = prefs.leftGroup(groupId)
    // A group that was left or deleted: only a newer change of someone who was in it can ask again.
    if (left != null && (state == null || version <= left.first || sender !in left.second)) return null
    if (prefs.declinedInvite(groupId, sender)?.let { version <= it } == true) return null
    if (sender !in invitation.fullIds) return null
    val joined = MeshGroup(
        groupId = groupId,
        groupName = invitation.name.ifBlank { "Group $groupId" },
        memberIds = invitation.members,
        createdAt = c.packet.timestamp,
        groupKeyBase64 = invitation.key,
        version = version,
        fullMemberIds = invitation.fullIds,
        log = if (state == null) GroupLog() else
            GroupLog(mark = state.mark, history = state.history, removed = state.removed)
    )
    val isContact = isChosenContact(c.identityId)
    // Without proof of the name and the members, also a contact's invitation waits for the user.
    if (state != null && left == null && isContact) {
        saveGroup(joined)
        keepRequests { it.group.groupId != groupId }
        return joined
    }
    addRequest(
        GroupRequest(
            joined, sender, c.effectiveCallsign, System.currentTimeMillis(),
            isAskedAgain = left != null, isUnconfirmed = state == null, isContact = isContact
        )
    )
    return null
}

/** What a proven current member can change. An invitation of 2.4.9 can only offer a key that is missing. */
private fun MeshViewModel.updateGroup(c: IncomingPacketContext, group: MeshGroup, invitation: Invitation): MeshGroup? {
    val sender = hexOf(c.identityId)
    val key = prefs.getGroupAesKey(group.groupId)
    val incoming = invitation.state
    if (incoming == null) {
        if (key == invitation.key) return group
        // Nothing says which group this key was wrapped for, so the user decides.
        if (key != null || group.version > 0L || prefs.declinedInvite(group.groupId, sender) != null) return null
        addRequest(
            GroupRequest(
                group.copy(groupKeyBase64 = invitation.key), sender, c.effectiveCallsign, System.currentTimeMillis(),
                isUnconfirmed = true, isContact = isChosenContact(c.identityId)
            )
        )
        return null
    }
    if (key == null && incoming.version >= group.version) return takeState(group, invitation, incoming)
    val current = stateOf(group)
    var here = group
    val log = group.log
    if (log.ownMark.isNotEmpty()) {
        if (incoming.knows(log.ownVersion, log.ownMark)) {
            here = group.copy(log = log.copy(ownAdds = emptyList(), ownMark = "", ownVersion = 0L))
            saveGroup(here)
        } else if (incoming.mark != current.mark && incoming.version - current.version <= MAX_VERSION_JUMP &&
            incoming.beats(current)
        ) {
            // A change of this phone and the sender's were made side by side, and the sender's holds. If that
            // loses something of ours, or one of the two brings back a removed member, ours is made again on top.
            val isLost = incoming.bringsBack(current).isNotEmpty() || current.bringsBack(incoming).isNotEmpty() ||
                log.ownAdds.any { !incoming.has(it) && !incoming.names(it) }
            if (isLost) {
                changeAgain(group, current, invitation, incoming)
                return null
            }
        }
    }
    return when (judge(incoming, current)) {
        Verdict.SAME -> here
        Verdict.ADOPT -> takeState(here, invitation, incoming)
        Verdict.ANSWER -> {
            answerBehind(here, sender)
            null
        }
        Verdict.HOLD -> null
    }
}

private fun MeshViewModel.takeState(group: MeshGroup, invitation: Invitation, state: GroupState): MeshGroup {
    val changed = group.copy(
        groupName = invitation.name.ifBlank { group.groupName },
        memberIds = invitation.members,
        groupKeyBase64 = invitation.key,
        version = state.version,
        fullMemberIds = invitation.fullIds,
        log = GroupLog(
            mark = state.mark,
            history = state.history,
            removed = keptRemovals(state.members, state.removed, group.log.removed),
            awaitingKey = group.log.awaitingKey.filter { state.has(it) },
            seemsGone = group.log.seemsGone.filter { gone -> invitation.members.contains(gone) }
        )
    )
    saveGroup(changed)
    refreshConversationsList()
    return changed
}

/** Makes this phone's change again on top of the sender's: who it added stays, who either side dropped does not. */
private fun MeshViewModel.changeAgain(group: MeshGroup, current: GroupState, invitation: Invitation, incoming: GroupState) {
    val dropped = incoming.bringsBack(current)
    val added = group.log.ownAdds.filter { !incoming.has(it) && !incoming.names(it) }
    val members = incoming.members - dropped.toSet() + added
    val key = TacticalE2eeManager.generateMarkedGroupKeyBase64()
    val next = group.copy(
        groupName = invitation.name.ifBlank { group.groupName },
        memberIds = members.map { shownId(it) },
        groupKeyBase64 = key,
        keyEpoch = group.keyEpoch + 1,
        version = maxOf(current.version, incoming.version) + 1,
        fullMemberIds = (members.filter { it.length == 16 } + selfHex()).distinct(),
        log = group.log.copy(
            mark = keyMark(key),
            history = laterHistory(listOf(current.mark, incoming.mark), incoming.history, current.history),
            removed = keptRemovals(members, incoming.removed, current.removed),
            ownAdds = group.log.ownAdds.filter { own -> members.any { sameMember(it, own) } },
            ownMark = keyMark(key),
            ownVersion = maxOf(current.version, incoming.version) + 1,
            seemsGone = emptyList()
        )
    )
    publish(next)
}

/** Sends a member who is behind what this phone has, at most once in a while for each state. */
private fun MeshViewModel.answerBehind(group: MeshGroup, member: String) {
    if (group.version <= 0L) return
    val now = System.currentTimeMillis()
    val id = "${group.groupId}|$member|${stateOf(group).mark}"
    val last = peerIdentity.lastGroupAnswerMs[id]
    if (last != null && now - last in 0 until ANSWER_INTERVAL_MS) return
    peerIdentity.lastGroupAnswerMs[id] = now
    sendGroupInvite(group, updatedText(group), only = listOf(member))
}

private fun updatedText(group: MeshGroup) = "Group \"${group.groupName}\" updated (${group.memberIds.size} members)"

// --- Requests ---------------------------------------------------------------------------------

private fun MeshViewModel.keepRequests(keep: (GroupRequest) -> Boolean) {
    saveRequests(prefs.loadGroupRequests().filter(keep))
}

private fun MeshViewModel.saveRequests(requests: List<GroupRequest>) {
    prefs.saveGroupRequests(requests)
    _uiState.update { it.copy(groupRequests = requests) }
}

/**
 * One request for each group. The sender of the one that waits, and members it proves, bring it up to date. A
 * contact's takes a stranger's place. Strangers have a few places, one each, and the oldest of theirs gives way.
 */
private fun MeshViewModel.addRequest(request: GroupRequest) {
    val requests = prefs.loadGroupRequests()
    val same = requests.firstOrNull { it.group.groupId == request.group.groupId }
    if (same != null) {
        val isFromSameGroup = same.senderId == request.senderId || isCurrentMember(same.group, request.senderId)
        val isNewer = !request.isUnconfirmed &&
            (same.isUnconfirmed || stateOf(request.group).let { it.mark != stateOf(same.group).mark && it.beats(stateOf(same.group)) })
        val takesPlace = request.isContact && !isChosenContact("0x${same.senderId}")
        if (!(isFromSameGroup && isNewer) && !takesPlace) return
        saveRequests(requests.map { if (it === same) request else it })
        return
    }
    val strangers = requests.filterNot { isChosenContact("0x${it.senderId}") }
    var kept = requests
    if (request.isContact) {
        if (requests.size - strangers.size >= MAX_CONTACT_REQUESTS) return
    } else {
        if (strangers.any { it.senderId == request.senderId }) return
        if (strangers.size >= MAX_STRANGER_REQUESTS) kept = requests - strangers.minBy { it.receivedAt }
    }
    saveRequests(kept + request)
}

internal fun MeshViewModel.acceptGroupRequest(request: GroupRequest) {
    val groupId = request.group.groupId
    // The newest state that this phone has been given.
    val newest = prefs.loadGroupRequests().firstOrNull { it.group.groupId == groupId } ?: request
    val here = storedGroup(groupId)
    if (here == null) {
        prefs.forgetLeftGroup(groupId)
        saveGroup(newest.group)
    } else if (prefs.getGroupAesKey(groupId) == null) {
        saveGroup(here.copy(groupKeyBase64 = newest.group.groupKeyBase64))
    }
    keepRequests { it.group.groupId != groupId }
    refreshConversationsList()
    scheduleAccountBackupSync()
}

/** With [ignore], nothing more from this sender asks for this group. */
internal fun MeshViewModel.declineGroupRequest(request: GroupRequest, ignore: Boolean = false) {
    prefs.saveDeclinedInvite(
        request.group.groupId, request.senderId, if (ignore) Long.MAX_VALUE else request.group.version
    )
    keepRequests { it.group.groupId != request.group.groupId }
}

// --- Messages ---------------------------------------------------------------------------------

/** The text, or null if the group's key does not open it. */
internal fun MeshViewModel.openGroupText(payload: String, group: MeshGroup): String? {
    val key = prefs.getGroupAesKey(group.groupId) ?: group.groupKeyBase64
    return TacticalE2eeManager.decryptWithGroupKey(payload, key)
        .takeUnless { it == "[Group Decryption Failed]" || it == "[Group Key Missing / Decryption Failed]" }
}

private fun MeshViewModel.addGroupLine(group: MeshGroup, id: String, text: String, timestamp: Long, badge: String = NOTICE_BADGE) {
    persistentChatManager.savePacket(
        "group_${group.groupId}",
        MeshPacket(
            id = id, sourceId = group.groupId, destId = group.groupId, sourceCallsign = group.groupName,
            type = PacketType.TEXT, content = text, hops = 0, rawHexBadge = badge, isIncoming = true,
            timestamp = timestamp
        )
    )
    refreshConversationsList()
}

/**
 * One line in the chat for each key: how many messages could not be read, and when the last one came. It does not
 * ask the user to change the group here: a phone with an old key is the one that should not.
 */
internal fun MeshViewModel.showUnreadableGroupNotice(group: MeshGroup, timestamp: Long) {
    val thread = "group_${group.groupId}"
    val id = "gnotice_${group.groupId}_${stateOf(group).mark}"
    val old = persistentChatManager.getPacket(thread, id)
    val count = (old?.rawHexBadge?.substringAfter('|', "")?.removeSuffix("]")?.trim()?.toIntOrNull() ?: 0) + 1
    val text = tr(
        "Messages that could not be read: $count. This phone may have an old group key. Do not change the group on " +
            "this phone. Ask another member to change the group key.",
        "Μηνύματα που δεν μπόρεσαν να διαβαστούν: $count. Ίσως αυτό το τηλέφωνο έχει παλιό κλειδί ομάδας. Μην " +
            "αλλάξετε την ομάδα από αυτό το τηλέφωνο. Ζητήστε από άλλο μέλος να αλλάξει το κλειδί."
    )
    val badge = "[GROUP NOTICE | $count]"
    if (old == null) {
        addGroupLine(group, id, text, timestamp, badge)
    } else {
        persistentChatManager.updateNotice(thread, id, text, maxOf(timestamp, old.timestamp), badge)
        refreshConversationsList()
    }
}

/** The portal shows the message in the chat, so it has to say when the message went nowhere. */
internal fun MeshViewModel.noteNotSentToGroup(groupId: String, packetId: String) {
    val group = storedGroup(groupId) ?: return
    addGroupLine(
        group, "gunsent_$packetId",
        tr(
            "This message was not sent: this phone does not have the group key yet.",
            "Το μήνυμα δεν στάλθηκε: αυτό το τηλέφωνο δεν έχει ακόμα το κλειδί της ομάδας."
        ),
        System.currentTimeMillis()
    )
}

// --- What this phone sends --------------------------------------------------------------------

/** The form in which a member that the user names is listed. */
internal fun MeshViewModel.shownMemberId(input: String): String =
    input.trim().let { if (it.startsWith("@")) it else prefs.peerIds.uiIdOf(fullIdOf(it)) }

/** A change by the user. The new state goes to the members it then has, so a removed one does not get the new key. */
internal fun MeshViewModel.changeGroup(groupId: String, change: (MeshGroup) -> MeshGroup) {
    val group = myGroup(groupId) ?: return
    val current = stateOf(group)
    val changed = change(group)
    val self = selfHex()
    val ids = changed.memberIds.mapNotNull {
        if (it in group.memberIds) memberId(group, it) else hexOf(fullIdOf(it)).takeIf { id -> id.length == 16 }
    }
    val version = group.version + 1
    val numbered = changed.copy(version = version, fullMemberIds = (ids + self).distinct())
    val members = listed(numbered)
    val mark = keyMark(numbered.groupKeyBase64)
    val dropped = current.members.filter { old -> members.none { sameMember(it, old) } }
        .map { GroupRemoval(it, version, mark) }
    val added = members.filter { !current.has(it) }
    val log = group.log
    val next = numbered.copy(
        log = log.copy(
            mark = mark,
            history = laterHistory(listOf(current.mark), log.history),
            removed = keptRemovals(members, dropped, log.removed),
            ownAdds = ((if (log.ownMark.isEmpty()) emptyList() else log.ownAdds) + added)
                .filter { own -> members.any { sameMember(it, own) } }.distinct(),
            ownMark = mark,
            ownVersion = version,
            seemsGone = log.seemsGone.filter { numbered.memberIds.contains(it) }
        )
    )
    publish(next)
}

/** Saves and sends a change of this phone, and says who cannot be sent it yet. */
private fun MeshViewModel.publish(group: MeshGroup) {
    val self = selfHex()
    val unknown = recipients(group).filter { it.second == null && !self.endsWith(it.first) }.map { it.first }
    val next = group.copy(log = group.log.copy(awaitingKey = unknown))
    saveGroup(next)
    refreshConversationsList()
    scheduleAccountBackupSync()
    sendGroupInvite(next, updatedText(next))
    if (unknown.isNotEmpty()) {
        val names = unknown.joinToString(", ") { if (it.length == 16) shownId(it) else "0x$it" }
        addGroupLine(
            next, "gwait_${next.groupId}_${next.version}",
            tr(
                "Not sent to $names: this phone does not know their key. They get the invitation when it arrives.",
                "Δεν στάλθηκε στους $names: αυτό το τηλέφωνο δεν γνωρίζει το κλειδί τους. Θα λάβουν την πρόσκληση " +
                    "όταν φτάσει."
            ),
            System.currentTimeMillis()
        )
    }
}

/** A key arrived: the members who waited for theirs get the invitation. */
internal fun MeshViewModel.sendWaitingGroupInvites(peerNodeId: String) {
    val peer = hexOf(peerNodeId)
    if (peer.length < 4) return
    for (group in prefs.loadMeshGroups()) {
        if (group.log.awaitingKey.none { sameMember(it, peer) }) continue
        val ready = recipients(group)
            .filter { (id, key) -> key != null && group.log.awaitingKey.any { sameMember(it, id) } }
            .map { it.first }
        if (ready.isEmpty()) continue
        saveGroup(group.copy(log = group.log.copy(awaitingKey = group.log.awaitingKey.filter { w -> ready.none { sameMember(it, w) } })))
        sendGroupInvite(group, updatedText(group), only = ready)
    }
}

/** The member IDs for the block, and each member's key if this phone may give them one. */
private fun MeshViewModel.recipients(group: MeshGroup): List<Pair<String, String?>> {
    val state = _uiState.value
    val normSelf = normalizeId(state.localNodeId)
    return group.memberIds.map { entry ->
        if (normalizeId(entry) == normSelf) return@map hexOf(state.localNodeId) to null
        val full = memberId(group, entry)
        // Four characters that someone holds without being proven for this group get nothing, and nobody gets a
        // key under an announced key that proves nothing.
        val id = full?.let { "0x$it" } ?: entry.takeIf { PeerKeyPolicy.isShort(fullIdOf(it)) }
        val key = id?.let { holder ->
            contactKeyOf(holder)?.takeIf { PeerKeyPolicy.certifies(holder, it) || isChosenContact(holder) }
        }
        (full ?: hexOf(entry).takeLast(4)) to key
    }.distinctBy { it.first }
}

private fun MeshViewModel.groupPacket(group: MeshGroup, type: String, id: String, dst: String, payload: String, keys: String): WireMeshPacket {
    val state = _uiState.value
    return WireMeshPacket(
        packetId = id,
        srcNodeId = state.localNodeId,
        srcCallsign = state.operatorCallsign,
        dstNodeId = dst,
        type = type,
        payload = payload,
        ttl = com.kostadinosk.pulsemesh.mesh.MeshHops.DEFAULT_TTL,
        hops = 0,
        lat = state.userLatitude,
        lng = state.userLongitude,
        altitude = state.barometricAltitudeMeters,
        battery = state.realBatteryPercent,
        groupId = group.groupId,
        groupName = group.groupName,
        senderPubKey = prefs.ecPublicKey,
        encryptedKeysJson = keys
    )
}

/** The group's state, to all its members or only to those in [only]. */
internal fun MeshViewModel.sendGroupInvite(group: MeshGroup, text: String, only: List<String>? = null) {
    val payload = TacticalE2eeManager.encryptWithGroupKey(text, group.groupKeyBase64) ?: return
    val all = recipients(group)
    val recipients = if (only == null) all else
        all.map { (id, key) -> id to key.takeIf { only.any { sameMember(it, id) } } }
    val keys = JSONObject()
    for ((id, key) in recipients) {
        if (key == null) continue
        TacticalE2eeManager.wrapGroupKeyForMember(group.groupKeyBase64, prefs.ecPrivateKey, key)
            ?.let { keys.put(normalizeId("0x$id"), it) }
    }
    keys.put(BLOCK, tagBlock(group, "invite", recipients, group.groupKeyBase64))
    val wire = groupPacket(
        group, "GROUP_INVITE",
        "ginv_${group.groupId}_${System.currentTimeMillis()}_${Random.nextInt(10_000)}",
        group.groupId, payload, keys.toString()
    ).copy(memberIdsCsv = group.memberIds.joinToString(","))
    enqueueDtnPacket(wire)
    sendOmniPacket(wire)
}

// --- Joining by QR code -----------------------------------------------------------------------

/** This phone shows the code of a group: for an hour, whoever scans it may ask this phone to add them. */
internal fun MeshViewModel.noteGroupCodeShown(groupId: String) {
    prefs.saveGroupCodeShownAt(groupId, System.currentTimeMillis())
}

/** After joining by a code: proves to the phone that showed it that this one has the key, so that it adds us. */
internal fun MeshViewModel.requestGroupJoin(groupId: String, inviterId: String) {
    val group = storedGroup(groupId) ?: return
    val inviter = hexOf(inviterId).takeIf { it.length == 16 } ?: hexOf(fullIdOf(inviterId))
    val inviterKey = contactKeyOf("0x$inviter") ?: return
    if (inviter.length != 16 || group.groupKeyBase64.isBlank()) return
    val to = listOf(inviter to inviterKey)
    val block = tagBlock(group, "join", to, group.groupKeyBase64, members = inviter)
        .put("i", tagBlock(group, "join", to, "", members = inviter).getJSONArray("t"))
    val wire = groupPacket(
        group, "GROUP_JOIN", "gjoin_${groupId}_${System.currentTimeMillis()}_${Random.nextInt(10_000)}",
        "0x$inviter", JOIN_ASKED, JSONObject().put(BLOCK, block).toString()
    )
    enqueueDtnPacket(wire)
    sendOmniPacket(wire)
    addGroupLine(
        group, "gjoin_wait_$groupId",
        tr(
            "You joined with a code. The other members see you when the phone that showed it adds you. If that does " +
                "not happen, ask a member to add you.",
            "Μπήκατε με κωδικό. Τα άλλα μέλη θα σας δουν όταν σας προσθέσει το τηλέφωνο που τον έδειξε. Αν δεν γίνει, " +
                "ζητήστε από ένα μέλος να σας προσθέσει."
        ),
        System.currentTimeMillis()
    )
}

/** Handles `"GROUP_JOIN"`: someone scanned a code of ours, or the phone whose code we scanned says no. */
internal fun MeshViewModel.handleGroupJoin(c: IncomingPacketContext): Boolean {
    if (normalizeId(c.packet.dstNodeId) != c.normSelf) return false
    val groupId = c.packet.groupId.trim()
    val group = myGroup(groupId) ?: return false
    val block = blockOf(c) ?: return false
    val sender = hexOf(c.identityId)
    if (c.packet.payload == JOIN_REFUSED) {
        if (!isCurrentMember(group, sender)) return false
        if (provenKeys(c).none { checkTag(c, block, it, "join_no", groupId, "") != null }) return false
        addGroupLine(
            group, "gjoin_no_$groupId",
            tr(
                "You were not added with that code. Ask a member to add you to the group.",
                "Δεν προστεθήκατε με αυτόν τον κωδικό. Ζητήστε από ένα μέλος να σας προσθέσει στην ομάδα."
            ),
            System.currentTimeMillis()
        )
        return true
    }
    // First who they are, then whether they have the group's key.
    val senderKey = provenKeys(c).firstOrNull { checkTag(c, block, it, "join", groupId, "", tags = "i") != null }
        ?: return false
    if (isCurrentMember(group, sender)) {
        answerBehind(group, sender)
        return true
    }
    // Anyone can ask. Without a code on show in the last day, there is nobody to answer.
    val shownAt = prefs.groupCodeShownAt(groupId)
    val age = System.currentTimeMillis() - shownAt
    if (age !in 0..CODE_ANSWER_MS) return false
    val hasKey = checkTag(c, block, senderKey, "join", groupId, group.groupKeyBase64) != null
    val isRecent = age <= CODE_VALID_MS
    if (hasKey && isRecent) {
        changeGroup(groupId) { groupController.addMemberAndRotateKey(it, prefs.peerIds.uiIdOf("0x$sender")) }
        return true
    }
    val asker = "join|$groupId|$sender"
    if (peerIdentity.lastGroupAnswerMs.size >= MAX_REFUSED_INVITES || peerIdentity.lastGroupAnswerMs[asker] != null) {
        return false
    }
    peerIdentity.lastGroupAnswerMs[asker] = System.currentTimeMillis()
    val refusal = groupPacket(
        group, "GROUP_JOIN", "gjoin_${groupId}_${System.currentTimeMillis()}_${Random.nextInt(10_000)}",
        c.identityId, JOIN_REFUSED,
        JSONObject().put(BLOCK, tagBlock(group, "join_no", listOf(sender to senderKey), "", members = sender)).toString()
    )
    enqueueDtnPacket(refusal)
    sendOmniPacket(refusal)
    addGroupLine(
        group, "gjoin_no_${groupId}_$shownAt",
        tr(
            "${c.effectiveCallsign} (${shownId(sender)}) scanned a code of this group but was not added. Add them in " +
                "the group settings if they should be in it.",
            "Ο χρήστης ${c.effectiveCallsign} (${shownId(sender)}) σάρωσε κωδικό της ομάδας αλλά δεν προστέθηκε. " +
                "Προσθέστε τον από τις ρυθμίσεις της ομάδας αν πρέπει να είναι μέλος."
        ),
        System.currentTimeMillis()
    )
    return true
}

// --- Leaving ----------------------------------------------------------------------------------

internal fun MeshViewModel.sendGroupLeave(groupId: String) {
    val group = myGroup(groupId) ?: return
    val state = _uiState.value
    val remaining = recipients(group).filterNot { it.first == selfHex() }
    sendOmniPacket(
        WireMeshPacket(
            packetId = "gleave_${groupId}_${state.localNodeId}_${System.currentTimeMillis() and 0xFFFF}",
            srcNodeId = state.localNodeId,
            srcCallsign = state.operatorCallsign,
            dstNodeId = groupId,
            type = "GROUP_LEAVE",
            payload = state.localNodeId,
            groupId = groupId,
            groupName = group.groupName,
            ttl = 5,
            senderPubKey = prefs.ecPublicKey,
            encryptedKeysJson = JSONObject().put(BLOCK, tagBlock(group, "leave", remaining, "")).toString()
        )
    )
}

/**
 * Handles `"GROUP_LEAVE"`. Only the member can say it. 2.4.9 cannot prove it, so its packet removes nobody: the
 * user is told and may remove them.
 */
internal fun MeshViewModel.handleGroupLeave(c: IncomingPacketContext): Boolean {
    val groupId = c.packet.groupId.ifBlank { c.packet.dstNodeId }.trim()
    val group = storedGroup(groupId) ?: return false
    val sender = hexOf(c.identityId)
    val block = blockOf(c)
    if (block == null) {
        val claimed = hexOf(c.packet.srcNodeId)
        val entry = group.memberIds.firstOrNull {
            normalizeId(it) != c.normSelf && (memberId(group, it) == sender || sameMember(hexOf(it), claimed))
        } ?: return false
        if (entry in group.log.seemsGone) return false
        saveGroup(group.copy(log = group.log.copy(seemsGone = group.log.seemsGone + entry)))
        return true
    }
    if (!isCurrentMember(group, sender)) return false
    val said = provenKeys(c).firstNotNullOfOrNull { checkTag(c, block, it, "leave", groupId, "") } ?: return false
    // Older than a change of the group: it was said before the member came back. Other leaves do not count.
    val leavesSince = group.log.removed.count { it.isLeave && it.version > said.version }
    if (said.version < group.version - leavesSince) return false
    val current = stateOf(group)
    val mark = leaveMark(prefs.getGroupAesKey(groupId) ?: group.groupKeyBase64, sender)
    val version = group.version + 1
    saveGroup(
        group.copy(
            memberIds = group.memberIds.filterNot { memberId(group, it) == sender },
            fullMemberIds = group.fullMemberIds?.minus(sender),
            version = version,
            log = group.log.copy(
                mark = mark,
                history = laterHistory(listOf(current.mark), group.log.history),
                removed = keptRemovals(
                    emptyList(), listOf(GroupRemoval(sender, version, mark, isLeave = true)), group.log.removed
                )
            )
        )
    )
    refreshConversationsList()
    return true
}

/** The user keeps a member whose phone seemed to say that they left. */
internal fun MeshViewModel.keepGroupMember(groupId: String, memberId: String) {
    val group = storedGroup(groupId) ?: return
    saveGroup(group.copy(log = group.log.copy(seemsGone = group.log.seemsGone - memberId)))
}

/** A member's new ID, proven by both keys, takes the place of the old one. */
internal fun MeshViewModel.replaceGroupMember(oldId: String, newId: String) {
    val old = hexOf(oldId)
    val new = hexOf(newId)
    for (group in prefs.loadMeshGroups()) {
        if (!isCurrentMember(group, old)) continue
        saveGroup(
            group.copy(
                memberIds = group.memberIds.map { if (memberId(group, it) == old) prefs.peerIds.uiIdOf(newId) else it }.distinct(),
                fullMemberIds = (group.fullMemberIds.orEmpty() - old + new).distinct()
            )
        )
    }
}

/** The user left or deleted the group: it does not come back by itself. */
internal fun MeshViewModel.forgetGroup(groupId: String) {
    val groups = prefs.loadMeshGroups()
    groups.firstOrNull { it.groupId == groupId }?.let { group ->
        prefs.saveLeftGroup(groupId, group.version, group.memberIds.mapNotNull { memberId(group, it) })
    }
    val remaining = groups.filterNot { it.groupId == groupId }
    prefs.saveMeshGroups(remaining)
    prefs.removeGroupAesKey(groupId)
    _uiState.update { it.copy(meshGroups = remaining) }
    keepRequests { it.group.groupId != groupId }
}

/** Groups of a backup. One that is here keeps its key, members and name. */
internal fun MeshViewModel.restoreGroups(restored: List<MeshGroup>) {
    val here = prefs.loadMeshGroups()
    val missingKey = here.map { group ->
        if (prefs.getGroupAesKey(group.groupId) != null) return@map group
        val key = restored.firstOrNull { it.groupId == group.groupId }?.groupKeyBase64.orEmpty()
        group.copy(groupKeyBase64 = key)
    }
    val added = restored.filter { group -> here.none { it.groupId == group.groupId } }.distinctBy { it.groupId }
    added.forEach { prefs.forgetLeftGroup(it.groupId) }
    prefs.saveMeshGroups(missingKey + added)
    _uiState.update { it.copy(meshGroups = missingKey + added) }
    recordGroupMemberIds()
    (missingKey + added).forEach { sendWaitingGroupMessages(it.groupId) }
}
