// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel

import android.util.Base64
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.model.GroupRequest
import com.kostadinosk.pulsemesh.model.MeshGroup
import com.kostadinosk.pulsemesh.model.MeshPacket
import com.kostadinosk.pulsemesh.model.PacketType
import com.kostadinosk.pulsemesh.service.PeerKeyPolicy
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import com.kostadinosk.pulsemesh.util.AppStrings
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject

/*
 * Who may change a group, and who may put this phone into one (docs/PROTOCOL.md section 10).
 *
 * Any current member can change a group. A sender is proven by the key that wrapped the group key or made the tag:
 * one that matches their ID, or the key of a contact the user verified or wrote to. The group ID, the member IDs and
 * the name are on the air, so none of them says anything about who sent a packet.
 */

/** The block in `encryptedKeysJson` that 2.4.9 does not read: version, full member IDs and one tag each. */
private const val BLOCK = "pm3"
private const val MAX_STRANGER_REQUESTS = 5
private const val MAX_CONTACT_REQUESTS = 10
private const val MAX_DROPPED_PER_GROUP = 50
private const val MAX_DROPPED_GROUPS = 100

private fun hexOf(id: String) = PeerKeyPolicy.idHex(id)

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
 * so they stand for the full ID recorded with the group, or for a contact the user chose.
 */
private fun MeshViewModel.memberId(group: MeshGroup, entry: String): String? {
    val hex = hexOf(entry)
    if (hex.length == 16) return hex
    val recorded = group.fullMemberIds.orEmpty().filter { it.endsWith(hex) }
    if (recorded.isNotEmpty()) return recorded.singleOrNull()
    return hexOf(fullIdOf(entry)).takeIf { it.length == 16 && isChosenContact("0x$it") }
}

private fun MeshViewModel.isCurrentMember(group: MeshGroup, hex: String): Boolean {
    if (hex.length != 16) return false
    // Two members can end the same: then both are recorded, and either of them is one.
    val isRecorded = hex in group.fullMemberIds.orEmpty() &&
        group.memberIds.any { hexOf(it).length <= 4 && hex.endsWith(hexOf(it)) }
    return isRecorded || group.memberIds.any { memberId(group, it) == hex }
}

/** For groups stored without full IDs: records who their members are now, before anyone new can take an ending. */
internal fun MeshViewModel.recordGroupMemberIds() {
    val groups = prefs.loadMeshGroups()
    if (groups.none { it.fullMemberIds == null }) return
    val self = hexOf(_uiState.value.localNodeId)
    val recorded = groups.map { group ->
        if (group.fullMemberIds != null) return@map group
        val ids = group.memberIds.map { hexOf(fullIdOf(it)) } + self
        group.copy(fullMemberIds = ids.filter { it.length == 16 }.distinct())
    }
    prefs.saveMeshGroups(recorded)
    _uiState.update { it.copy(meshGroups = recorded) }
}

private fun MeshViewModel.saveGroup(group: MeshGroup) {
    val all = prefs.loadMeshGroups().filterNot { it.groupId == group.groupId } + group
    prefs.saveMeshGroups(all)
    _uiState.update { it.copy(meshGroups = all) }
    // What could not be read or had no group yet is taken when it arrives again.
    peerIdentity.droppedGroupPackets.remove(group.groupId)?.forEach { forgetSeenPacketId(it) }
}

internal fun MeshViewModel.noteDroppedGroupPacket(groupId: String, packetId: String) {
    // Anyone can make up group IDs.
    if (peerIdentity.droppedGroupPackets.size >= MAX_DROPPED_GROUPS && groupId !in peerIdentity.droppedGroupPackets.keys) return
    val dropped = peerIdentity.droppedGroupPackets.getOrPut(groupId) { ConcurrentHashMap.newKeySet() }
    if (dropped.size < MAX_DROPPED_PER_GROUP) dropped.add(packetId)
}

// --- The tag ----------------------------------------------------------------------------------

/** Binds everything about the group to who sends it and who it is for. Only those two can make it. */
private fun MeshViewModel.groupTag(
    peerKey: String, kind: String, groupId: String, senderHex: String, recipientHex: String,
    name: String, members: String, version: Long, groupKey: String
): String? = runCatching {
    val keyHash = if (groupKey.isEmpty()) "" else MessageDigest.getInstance("SHA-256")
        .digest(Base64.decode(groupKey, Base64.DEFAULT)).joinToString("") { "%02x".format(it) }
    val text = JSONArray(
        listOf("PM_GROUP_V3", kind, groupId, senderHex, recipientHex, name, members, version, keyHash)
    ).toString()
    val secret = TacticalE2eeManager.computeEcdhSharedSecret(prefs.ecPrivateKey, peerKey)
    val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(secret, "HmacSHA256")) }
    Base64.encodeToString(mac.doFinal(text.toByteArray(Charsets.UTF_8)).copyOf(16), Base64.NO_WRAP)
}.getOrNull()

/** The version and the member IDs of the block, if it holds a good tag for this phone made with [senderKey]. */
private fun MeshViewModel.checkTag(
    c: IncomingPacketContext, block: JSONObject, senderKey: String, kind: String, groupId: String, groupKey: String
): Pair<Long, List<String>>? {
    val self = hexOf(c.state.localNodeId)
    val version = block.optLong("v")
    val members = block.optString("m")
    val list = members.split(",")
    val index = list.indexOf(self)
    if (index < 0 || version < 0L || version >= Long.MAX_VALUE / 2) return null
    val expected = groupTag(
        senderKey, kind, groupId, hexOf(c.identityId), self, c.packet.groupName, members, version, groupKey
    ) ?: return null
    val got = block.optJSONArray("t")?.optString(index).orEmpty()
    return if (MessageDigest.isEqual(expected.toByteArray(), got.toByteArray())) version to list else null
}

// --- Invitations ------------------------------------------------------------------------------

/** An invitation that opened with its sender's key. [version] is null for one of 2.4.9. */
private class Invitation(val key: String, val name: String, val members: List<String>, val fullIds: List<String>, val version: Long?)

private fun MeshViewModel.openInvitation(c: IncomingPacketContext, groupId: String): Invitation? {
    val packet = c.packet
    val blocks = runCatching { JSONObject(packet.encryptedKeysJson) }.getOrNull() ?: return null
    val wrapped = listOf(c.normSelf, "0x${c.normSelf}", "0X${c.normSelf}")
        .map { blocks.optString(it) }.firstOrNull { it.isNotBlank() } ?: return null
    val self = hexOf(c.state.localNodeId)
    fun shown(id: String) = if (normalizeId(id) == c.normSelf) "0x${c.normSelf}" else prefs.peerIds.uiIdOf(id)
    for (senderKey in provenKeys(c)) {
        val key = TacticalE2eeManager.unwrapGroupKeyFromMember(wrapped, prefs.ecPrivateKey, senderKey) ?: continue
        val block = blocks.optJSONObject(BLOCK)
        if (block != null) {
            val (version, ids) = checkTag(c, block, senderKey, "invite", groupId, key) ?: return null
            return Invitation(
                key, packet.groupName,
                ids.filter { it.isNotBlank() }.map { shown("0x$it") }.distinct(),
                ids.filter { it.length == 16 }, version
            )
        }
        val listed = packet.memberIdsCsv.split(",").map { it.trim() }.filter { it.isNotBlank() }
        val sender = hexOf(c.identityId)
        if (listed.none { normalizeId(it) == c.normSelf } || listed.none { sender.endsWith(hexOf(it)) }) return null
        val others = listed.filterNot { sender.endsWith(hexOf(it).takeLast(4)) }.map { hexOf(fullIdOf(it)) }
        return Invitation(
            key, packet.groupName, listed.map { shown(it) }.distinct(),
            (others + sender + self).filter { it.length == 16 }.distinct(), null
        )
    }
    return null
}

/**
 * The group that [c]'s invitation is one of, after what it may change. Null if it is not taken: then nothing about
 * it is stored, or it waits as a request.
 */
internal fun MeshViewModel.takeGroupInvite(c: IncomingPacketContext, groupId: String): MeshGroup? {
    val sender = hexOf(c.identityId)
    val group = prefs.loadMeshGroups().firstOrNull { it.groupId == groupId }
    if (group != null && !isCurrentMember(group, sender)) return null
    val invitation = openInvitation(c, groupId) ?: return null
    if (group != null) return updateGroup(group, invitation)

    val version = invitation.version ?: 0L
    val left = prefs.leftGroup(groupId)
    // A group that was left or deleted: only a newer change of someone who was in it can ask again.
    if (left != null && (invitation.version == null || version <= left.first || sender !in left.second)) return null
    if (prefs.declinedInvite(groupId, sender)?.let { version <= it } == true) return null
    if (sender !in invitation.fullIds) return null
    val joined = MeshGroup(
        groupId = groupId,
        groupName = invitation.name.ifBlank { "Group $groupId" },
        memberIds = invitation.members,
        createdAt = c.packet.timestamp,
        groupKeyBase64 = invitation.key,
        version = version,
        fullMemberIds = invitation.fullIds
    )
    if (left == null && isChosenContact(c.identityId)) {
        saveGroup(joined)
        keepRequests { it.group.groupId != groupId }
        return joined
    }
    addRequest(GroupRequest(joined, sender, c.effectiveCallsign, System.currentTimeMillis(), left != null))
    return null
}

/** What a proven current member can change. An invitation of 2.4.9 can only bring a key that is missing. */
private fun MeshViewModel.updateGroup(group: MeshGroup, invitation: Invitation): MeshGroup? {
    val key = prefs.getGroupAesKey(group.groupId)
    val version = invitation.version
    if (version == null || version <= group.version) {
        if (key == invitation.key) return group
        if (key != null || version != null || group.version > 0L) return null
        return group.copy(groupKeyBase64 = invitation.key).also { saveGroup(it) }
    }
    val changed = group.copy(
        groupName = invitation.name.ifBlank { group.groupName },
        memberIds = invitation.members,
        groupKeyBase64 = invitation.key,
        version = version,
        fullMemberIds = invitation.fullIds
    )
    saveGroup(changed)
    refreshConversationsList()
    return changed
}

// --- Requests ---------------------------------------------------------------------------------

private fun MeshViewModel.keepRequests(keep: (GroupRequest) -> Boolean) {
    val requests = prefs.loadGroupRequests().filter(keep)
    prefs.saveGroupRequests(requests)
    _uiState.update { it.copy(groupRequests = requests) }
}

/** Strangers have a few places, one each. A full list takes no more, so nobody is pushed out of it. */
private fun MeshViewModel.addRequest(request: GroupRequest) {
    val requests = prefs.loadGroupRequests()
    val same = requests.firstOrNull { it.senderId == request.senderId && it.group.groupId == request.group.groupId }
    if (same != null && request.group.version <= same.group.version) return
    val others = requests - listOfNotNull(same).toSet()
    val isContact = isChosenContact("0x${request.senderId}")
    val sameKind = others.filter { isChosenContact("0x${it.senderId}") == isContact }
    if (!isContact && sameKind.any { it.senderId == request.senderId }) return
    if (sameKind.size >= if (isContact) MAX_CONTACT_REQUESTS else MAX_STRANGER_REQUESTS) return
    val next = others + request
    prefs.saveGroupRequests(next)
    _uiState.update { it.copy(groupRequests = next) }
}

internal fun MeshViewModel.acceptGroupRequest(request: GroupRequest) {
    val groupId = request.group.groupId
    if (prefs.loadMeshGroups().none { it.groupId == groupId }) {
        prefs.forgetLeftGroup(groupId)
        saveGroup(request.group)
    }
    keepRequests { it.group.groupId != groupId }
    refreshConversationsList()
    scheduleAccountBackupSync()
}

internal fun MeshViewModel.declineGroupRequest(request: GroupRequest) {
    prefs.saveDeclinedInvite(request.group.groupId, request.senderId, request.group.version)
    keepRequests { it.senderId != request.senderId || it.group.groupId != request.group.groupId }
}

// --- Messages ---------------------------------------------------------------------------------

/** The text, or null if the group's key does not open it. */
internal fun MeshViewModel.openGroupText(payload: String, group: MeshGroup): String? {
    val key = prefs.getGroupAesKey(group.groupId) ?: group.groupKeyBase64
    return TacticalE2eeManager.decryptWithGroupKey(payload, key)
        .takeUnless { it == "[Group Decryption Failed]" || it == "[Group Key Missing / Decryption Failed]" }
}

/** One line in the chat, once for each group: something was sent that this phone cannot read. */
internal fun MeshViewModel.showUnreadableGroupNotice(group: MeshGroup, timestamp: Long) {
    val thread = "group_${group.groupId}"
    val id = "gnotice_${group.groupId}"
    if (persistentChatManager.getPacket(thread, id) != null) return
    val text = AppStrings.tr(
        _uiState.value.appLanguage,
        "A message could not be read. This phone may have an old group key. Ask a member to change the group key.",
        "Ένα μήνυμα δεν μπόρεσε να διαβαστεί. Ίσως αυτό το τηλέφωνο έχει παλιό κλειδί ομάδας. Ζητήστε από ένα μέλος να αλλάξει το κλειδί."
    )
    persistentChatManager.savePacket(
        thread,
        MeshPacket(
            id = id, sourceId = group.groupId, destId = group.groupId, sourceCallsign = group.groupName,
            type = PacketType.TEXT, content = text, hops = 0, rawHexBadge = "[GROUP NOTICE]", isIncoming = true,
            timestamp = timestamp
        )
    )
    refreshConversationsList()
}

// --- What this phone sends --------------------------------------------------------------------

/** The form in which a member that the user names is listed. */
internal fun MeshViewModel.shownMemberId(input: String): String =
    input.trim().let { if (it.startsWith("@")) it else prefs.peerIds.uiIdOf(fullIdOf(it)) }

/** A change by the user. The new state goes to the members it then has, so a removed one does not get the new key. */
internal fun MeshViewModel.changeGroup(groupId: String, change: (MeshGroup) -> MeshGroup) {
    val group = myGroup(groupId) ?: return
    val changed = change(group)
    val self = hexOf(_uiState.value.localNodeId)
    val ids = changed.memberIds.mapNotNull {
        if (it in group.memberIds) memberId(group, it) else hexOf(fullIdOf(it)).takeIf { id -> id.length == 16 }
    }
    val next = changed.copy(
        version = maxOf(System.currentTimeMillis(), group.version + 1),
        fullMemberIds = (ids + self).distinct()
    )
    saveGroup(next)
    refreshConversationsList()
    scheduleAccountBackupSync()
    sendGroupInvite(next, "Group \"${next.groupName}\" updated (${next.memberIds.size} members)")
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
        (full ?: hexOf(entry)) to key
    }
}

private fun MeshViewModel.tagBlock(
    group: MeshGroup, kind: String, recipients: List<Pair<String, String?>>, groupKey: String
): JSONObject {
    val self = hexOf(_uiState.value.localNodeId)
    val members = recipients.joinToString(",") { it.first }
    val tags = JSONArray()
    for ((id, key) in recipients) {
        tags.put(
            key?.takeIf { id.length == 16 }
                ?.let { groupTag(it, kind, group.groupId, self, id, group.groupName, members, group.version, groupKey) }
                .orEmpty()
        )
    }
    return JSONObject().put("v", group.version).put("m", members).put("t", tags)
}

internal fun MeshViewModel.sendGroupInvite(group: MeshGroup, text: String) {
    val state = _uiState.value
    val payload = TacticalE2eeManager.encryptWithGroupKey(text, group.groupKeyBase64) ?: return
    val recipients = recipients(group)
    val keys = JSONObject()
    for ((id, key) in recipients) {
        if (key == null) continue
        TacticalE2eeManager.wrapGroupKeyForMember(group.groupKeyBase64, prefs.ecPrivateKey, key)
            ?.let { keys.put(normalizeId("0x$id"), it) }
    }
    keys.put(BLOCK, tagBlock(group, "invite", recipients, group.groupKeyBase64))
    val wire = WireMeshPacket(
        packetId = "ginv_${group.groupId}_${System.currentTimeMillis()}",
        srcNodeId = state.localNodeId,
        srcCallsign = state.operatorCallsign,
        dstNodeId = group.groupId,
        type = "GROUP_INVITE",
        payload = payload,
        ttl = com.kostadinosk.pulsemesh.mesh.MeshHops.DEFAULT_TTL,
        hops = 0,
        lat = state.userLatitude,
        lng = state.userLongitude,
        altitude = state.barometricAltitudeMeters,
        battery = state.realBatteryPercent,
        groupId = group.groupId,
        groupName = group.groupName,
        memberIdsCsv = group.memberIds.joinToString(","),
        senderPubKey = prefs.ecPublicKey,
        encryptedKeysJson = keys.toString()
    )
    enqueueDtnPacket(wire)
    sendOmniPacket(wire)
}

// --- Leaving ----------------------------------------------------------------------------------

internal fun MeshViewModel.sendGroupLeave(groupId: String) {
    val group = myGroup(groupId) ?: return
    val state = _uiState.value
    val remaining = recipients(group).filterNot { it.first == hexOf(state.localNodeId) }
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

/** Handles `"GROUP_LEAVE"`. Only the member can say it. 2.4.9 cannot prove it, so its packet changes nothing. */
internal fun MeshViewModel.handleGroupLeave(c: IncomingPacketContext): Boolean {
    val groupId = c.packet.groupId.ifBlank { c.packet.dstNodeId }.trim()
    val group = prefs.loadMeshGroups().firstOrNull { it.groupId == groupId } ?: return false
    val sender = hexOf(c.identityId)
    if (!isCurrentMember(group, sender)) return false
    val block = runCatching { JSONObject(c.packet.encryptedKeysJson).getJSONObject(BLOCK) }.getOrNull() ?: return false
    val version = provenKeys(c).firstNotNullOfOrNull { checkTag(c, block, it, "leave", groupId, "") }?.first ?: return false
    // Older than the group: it was said before the member came back.
    if (version < group.version) return false
    saveGroup(
        group.copy(
            memberIds = group.memberIds.filterNot { memberId(group, it) == sender },
            fullMemberIds = group.fullMemberIds?.minus(sender)
        )
    )
    refreshConversationsList()
    return true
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
}
