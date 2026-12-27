// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel

import android.util.Base64
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.model.GroupKey
import com.kostadinosk.pulsemesh.model.GroupLog
import com.kostadinosk.pulsemesh.model.GroupMember
import com.kostadinosk.pulsemesh.model.GroupRequest
import com.kostadinosk.pulsemesh.model.GroupState
import com.kostadinosk.pulsemesh.model.MAX_KEY_NUMBER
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
 * one that matches their ID, or the key of a contact the user verified or wrote to. The group ID, the member IDs and
 * the name are on the air, so none of them says anything about who sent a packet. What a member sends is always the
 * whole state, and model/GroupState.kt merges it into the one that is here.
 */

/** The block in `encryptedKeysJson` that 2.4.9 does not read: the members, the numbers and one tag for each. */
private const val BLOCK = "pm3"
/** The payload of a GROUP_JOIN: a courier keeps no packet without one. */
private const val JOIN_ASKED = "join"
private const val JOIN_REFUSED = "no"
/** A state without a key, for one phone. In a GROUP_INVITE 2.4.9 would show it as a message it cannot read. */
private const val JOIN_STATE = "state"
private const val JOIN_ANSWER = "join|"
private const val MAX_STRANGER_REQUESTS = 5
private const val MAX_CONTACT_REQUESTS = 10
private const val MAX_DROPPED_PER_GROUP = 50
private const val MAX_DROPPED_GROUPS = 100
private const val MAX_REFUSED_INVITES = 200
private const val MAX_ANSWERS = 500
/** Of strangers who write as members: lines in the chat of one group in a day. */
private const val MAX_STRANGER_LINES = 3
private const val STRANGER_LINES_MS = 24 * 60 * 60_000L
private const val ANSWER_INTERVAL_MS = 10 * 60_000L
private const val CODE_VALID_MS = 60 * 60_000L
private const val CODE_ANSWER_MS = 24 * CODE_VALID_MS
private const val NOTICE_BADGE = "[GROUP NOTICE]"
private val MEMBER_HEX = Regex("[0-9A-F]{4}|[0-9A-F]{16}")

private fun hexOf(id: String) = PeerKeyPolicy.idHex(id)

private fun sha256Hex(bytes: ByteArray) =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

private const val RESEND_AGE_MS = 10 * 60_000L
private const val MAX_RESENT = 5

/**
 * The ID this phone has in its groups: the one that its key proves. Between signing up and the next start it uses
 * one made from its name, which nobody can prove.
 */
internal fun MeshViewModel.selfHex() = PeerKeyPolicy.keyedHex(_uiState.value.localNodeId, prefs.ecPublicKey)

/** The IDs under which this phone is known: of its key, in use now, and made from its name. */
private fun MeshViewModel.ownIds(): List<String> = listOfNotNull(
    selfHex(), _uiState.value.localNodeId,
    prefs.claimedUsername.takeIf { it.isNotBlank() }?.let { TacticalE2eeManager.deriveNodeIdFromCallsign(it) }
).map { hexOf(it) }.distinct()

private fun MeshViewModel.ownShorts(): List<String> = ownIds().map { normalizeId(it) }.distinct()

/** The claim of [hex], if that is an ID made from a name. */
private fun MeshViewModel.nameClaimOf(hex: String) = prefs.getAllKnownUsernameClaims().firstOrNull {
    hexOf(it.nodeId) == hex && hexOf(TacticalE2eeManager.deriveNodeIdFromCallsign(it.username)) == hex
}

/** The ID that a contact the user picks has in groups: like [selfHex], if they are known by a name. */
internal fun MeshViewModel.groupIdOf(id: String): String {
    val hex = hexOf(fullIdOf(id))
    val key = nameClaimOf(hex)?.publicKeyBase64?.trim().orEmpty()
    if (!TacticalE2eeManager.isValidEcPublicKeyBase64(key) || contactKeyOf("0x$hex") != key) return hex
    return PeerKeyPolicy.keyedHex(hex, key).also { prefs.offerPeerPublicKey("0x$it", key) }
}

/** The ID made from a name that the member [hex] was seen with. Until its next start, 2.4.9 knows itself only by that. */
private fun MeshViewModel.nameIdOf(hex: String): String? = prefs.getAllKnownUsernameClaims().firstOrNull {
    val name = hexOf(it.nodeId)
    name != hex && nameClaimOf(name) != null && prefs.getPeerPublicKey("0x$name") == it.publicKeyBase64.trim() &&
        PeerKeyPolicy.keyedHex(name, it.publicKeyBase64.trim()) == hex
}?.nodeId

private fun MeshViewModel.tr(en: String, el: String) = AppStrings.tr(_uiState.value.appLanguage, en, el)

internal fun MeshViewModel.storedGroup(groupId: String) = prefs.loadMeshGroups().firstOrNull { it.groupId == groupId }

/** How a member is shown: the ID this phone lists them by. */
private fun MeshViewModel.shownId(hex: String): String = when {
    hex == selfHex() -> "0x${normalizeId(_uiState.value.localNodeId)}"
    hex.length == 4 -> "0x$hex"
    else -> prefs.peerIds.uiIdOf("0x$hex")
}

private fun MeshViewModel.nameOf(hex: String): String {
    val shown = shownId(hex)
    val callsign = rowOf("0x$hex")?.callsign.orEmpty()
    return if (callsign.isBlank() || callsign == shown) shown else "$callsign ($shown)"
}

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
 * The full ID that four characters stand for, if it is a contact the user chose. They are easy to copy, and a full ID
 * in a list of 2.4.9 is only a claim, so nobody else counts for them. For the ID of a contact's name it is the one of
 * their key, if the claim to that name has the key that this phone has for them.
 */
private fun MeshViewModel.provenIdOf(hex: String): String? {
    val self = selfHex()
    if (hex.length == 4 && hex in ownShorts()) return self
    val full = if (hex.length == 16) hex else hexOf(fullIdOf("0x$hex"))
    return full.takeIf { it.length == 16 && (it == self || isChosenContact("0x$it")) }?.let { groupIdOf("0x$it") }
}

/** The state of a group. One stored by 2.4.9 gets its first here. */
internal fun MeshViewModel.stateOf(group: MeshGroup): GroupState {
    val state = group.state ?: GroupState.of(
        group.memberIds.map { hexOf(it) }.filter { MEMBER_HEX.matches(it) }.map { id ->
            provenIdOf(id)?.takeIf { it == selfHex() || it.endsWith(id.takeLast(4)) } ?: id.takeLast(4)
        },
        prefs.getGroupAesKey(group.groupId) ?: group.groupKeyBase64, group.groupName
    )
    // Somebody the user has chosen meanwhile.
    return state.openShorts.fold(state) { known, short ->
        val full = provenIdOf(short) ?: return@fold known
        // This phone's own are of its key, whatever name it signed up with.
        if (full.endsWith(short) || full == selfHex()) known.withProven(short, full) else known.withLinked(short, full)
    }
}

/** The ID in [state] of the member that is shown as [entry]. */
internal fun MeshViewModel.memberId(state: GroupState, entry: String): String? {
    val hex = hexOf(entry)
    val full = hexOf(fullIdOf(entry))
    val self = selfHex()
    if (hex.takeLast(4) in ownShorts() && (hex.length == 4 || hex == self) && state.isIn(self)) return self
    return listOf(hex, full).firstOrNull { state.isIn(it) } ?: state.inFull.filter { it.endsWith(hex) }.singleOrNull()
        ?: groupIdOf(entry).takeIf { state.isIn(it) }
}

/** [group] as it is with [state]. The members keep their order. */
private fun MeshViewModel.withState(group: MeshGroup, state: GroupState): MeshGroup {
    val known = group.memberIds.mapNotNull { memberId(state, it) }
    val members = (known + state.inIds).distinct().map { shownId(it) }.distinct()
    val key = state.key?.text.orEmpty()
    fun stillIn(ids: List<String>) = ids.filter { memberId(state, it) != null }
    return group.copy(
        state = state,
        groupName = state.name.ifBlank { group.groupName },
        memberIds = members,
        adminIds = stillIn(group.adminIds),
        groupKeyBase64 = key,
        keyEpoch = if (key == group.groupKeyBase64) group.keyEpoch else group.keyEpoch + 1,
        log = GroupLog(stillIn(group.log.awaitingKey), stillIn(group.log.seemsGone), stillIn(group.log.kept))
    )
}

/** For groups stored by 2.4.9, and for this phone's own ID as it is now. */
internal fun MeshViewModel.recordGroupMemberIds() {
    val groups = prefs.loadMeshGroups()
    val recorded = groups.map { group ->
        val state = stateOf(group)
        val self = selfHex()
        if (group.state != null) group.copy(memberIds = withState(group, state).memberIds)
        // Others stay as they are listed: a full ID there still says which contact is meant.
        else group.copy(state = state, memberIds = group.memberIds.map { listed ->
            val member = memberId(state, listed)
            if (member != null && (member == self || !member.endsWith(hexOf(listed).takeLast(4)))) shownId(member) else listed
        }.distinct())
    }
    if (recorded == groups) return
    prefs.saveMeshGroups(recorded)
    _uiState.update { it.copy(meshGroups = recorded) }
}

internal fun MeshViewModel.saveGroup(group: MeshGroup) {
    val all = prefs.loadMeshGroups().filterNot { it.groupId == group.groupId } + group
    prefs.saveMeshGroups(all)
    // No key that everyone in the group may have: then nothing is sent with the old one.
    if (group.groupKeyBase64.isBlank()) prefs.removeGroupAesKey(group.groupId)
    _uiState.update { it.copy(meshGroups = all) }
}

/** The group with the state [next], and what follows from it. [sender] is who told this phone, if it was not the user. */
private fun MeshViewModel.storeState(
    group: MeshGroup, next: GroupState, sender: String? = null, incoming: GroupState? = null, isPublished: Boolean = false
): MeshGroup {
    val before = stateOf(group)
    val changed = withState(group, next)
    if (changed != group) saveGroup(changed)
    // The members get the key before a message that needs it.
    if (isPublished) publish(changed)
    if (changed == group) return group
    // Whoever goes out can have a code that was shown while they were in.
    if (before.inIds.any { !next.isIn(it) }) endGroupCode(group.groupId)
    // What waits under a key that has ended is not sent with it any more.
    resendUnderNewKey(changed)
    if (sender != null) tellChanges(changed, before, next, sender, incoming)
    refreshConversationsList()
    scheduleAccountBackupSync()
    if (changed.groupKeyBase64.isNotBlank() && changed.groupKeyBase64 != group.groupKeyBase64) {
        // The last key may have ended before this one came: when somebody left.
        val last = before.key ?: before.keys.maxOrNull()
        sendWaitingGroupMessages(group.groupId, wasReplaced = last?.let { !next.isLive(it) } == true)
    }
    return changed
}

/**
 * Messages that the user wrote while this phone had no key for the group. If the last key does not count any more, also
 * the newest ones that nobody has confirmed and whose copy is no longer queued: what is queued is sent from there.
 */
private fun MeshViewModel.sendWaitingGroupMessages(groupId: String, wasReplaced: Boolean = false) {
    val oldest = System.currentTimeMillis() - RESEND_AGE_MS
    val own = persistentChatManager.findPackets("group_$groupId") { !it.isIncoming && !it.isDelivered && !it.isUnsent }
    val lost = own.filter {
        wasReplaced && it.timestamp >= oldest && "| GROUP AES-256-GCM]" in it.rawHexBadge &&
            !it.content.startsWith("[[PM_FILE]]:") && dtnCourierEngine.queued(it.id) == null
    }
    (own.filter { it.waitsForKey() } + lost.sortedByDescending { it.timestamp }.take(MAX_RESENT))
        .distinctBy { it.id }.forEach { retrySendChatPacket(it, forceReencryptDm = true) }
}

/**
 * The key to send with, or null if this phone was never given one or is not in the group. If everyone who has the
 * last key is not in any more, this makes a new one and sends it to the members first.
 */
internal fun MeshViewModel.ensureGroupKey(groupId: String): String? {
    val group = myGroup(groupId) ?: return null
    val state = stateOf(group)
    val usable = state.key?.text ?: state.takeIf { it.keys.isNotEmpty() && it.isIn(selfHex()) }?.let {
        val next = it.withNewKey(TacticalE2eeManager.generateMarkedGroupKeyBase64(), selfHex()) ?: return null
        storeState(group, next, isPublished = true)
        next.key?.text
    }
    return usable?.takeIf { TacticalE2eeManager.isValidGroupAesKeyBase64(it) }
}

/** The keys that a message of the group may have been written with, the one in use first. */
internal fun MeshViewModel.readingKeys(group: MeshGroup): List<GroupKey> =
    stateOf(group).let { state -> state.keys.filter { state.isLive(it) }.sortedDescending() }

/** Remembers a packet that could not be read, so that a later copy is looked at again. False if it is known. */
internal fun MeshViewModel.noteDroppedGroupPacket(groupId: String, packetId: String): Boolean {
    // Anyone can make up group IDs.
    if (peerIdentity.droppedGroupPackets.size >= MAX_DROPPED_GROUPS && groupId !in peerIdentity.droppedGroupPackets.keys) return true
    val dropped = peerIdentity.droppedGroupPackets.getOrPut(groupId) { ConcurrentHashMap.newKeySet() }
    if (packetId in dropped) return false
    if (dropped.size < MAX_DROPPED_PER_GROUP) dropped.add(packetId)
    return true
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

/** True once in [forMs] for the same [what]. Those who only ask to join have places of their own: anyone can ask. */
private fun MeshViewModel.isFirst(what: String, forMs: Long): Boolean {
    val until = peerIdentity.groupAnswersUntilMs
    val now = System.currentTimeMillis()
    until.values.removeAll { it <= now }
    fun isJoin(key: String) = key.startsWith(JOIN_ANSWER)
    if (until.containsKey(what) || until.keys.count { isJoin(it) == isJoin(what) } >= MAX_ANSWERS) return false
    until[what] = now + forMs
    return true
}

// --- The block --------------------------------------------------------------------------------

/** Binds everything about the group to who sends it and who it is for. Only those two can make it. */
private fun MeshViewModel.groupTag(
    peerKey: String, kind: String, groupId: String, senderHex: String, recipientHex: String, name: String,
    members: String, nameNumber: Int, keyNumber: Int, maker: String, groupKey: String
): String? = runCatching {
    val keyHash = if (groupKey.isEmpty()) "" else sha256Hex(Base64.decode(groupKey, Base64.DEFAULT))
    val text = JSONArray(
        listOf("PM_GROUP_V3", kind, groupId, senderHex, recipientHex, name, members, nameNumber, keyNumber, maker, keyHash)
    ).toString()
    val secret = TacticalE2eeManager.computeEcdhSharedSecret(prefs.ecPrivateKey, peerKey)
    val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(secret, "HmacSHA256")) }
    Base64.encodeToString(mac.doFinal(text.toByteArray(Charsets.UTF_8)).copyOf(16), Base64.NO_WRAP)
}.getOrNull()

/** [state] with one tag for each of [recipients]: ID, and key if this phone has one that is theirs. */
private fun MeshViewModel.tagBlock(
    groupId: String, name: String, kind: String, state: GroupState, recipients: List<Pair<String, String?>>,
    key: GroupKey? = null
): JSONObject {
    val self = selfHex()
    val members = state.membersText()
    val tags = recipients.map { (id, peerKey) ->
        peerKey?.let {
            groupTag(
                it, kind, groupId, self, id, name, members, state.nameNumber, key?.number ?: 0, key?.maker.orEmpty(),
                key?.text.orEmpty()
            )
        }.orEmpty()
    }
    return JSONObject().put("m", members).put("n", state.nameNumber).put("k", key?.number ?: 0)
        .put("w", key?.maker.orEmpty()).put("t", JSONArray(tags))
}

private fun blockOf(c: IncomingPacketContext): JSONObject? =
    runCatching { JSONObject(c.packet.encryptedKeysJson).getJSONObject(BLOCK) }.getOrNull()

/**
 * The state in [block], if it holds a good tag for this phone made with [senderKey]. A packet for the whole group has
 * a tag for each full ID in the table that is in, in that order. One for this phone alone has one tag.
 */
private fun MeshViewModel.checkTag(
    c: IncomingPacketContext, block: JSONObject, senderKey: String, kind: String, groupId: String, groupKey: String = "",
    tags: String = "t"
): GroupState? {
    val self = selfHex()
    val text = block.optString("m")
    val nameNumber = block.optInt("n", -1)
    val keyNumber = block.optInt("k", -1)
    val maker = block.optString("w")
    val members = GroupState.membersOf(text) ?: return null
    if (nameNumber < 0 || keyNumber !in 0..MAX_KEY_NUMBER || !(maker.isEmpty() || MEMBER_HEX.matches(maker))) return null
    val table = GroupState(members, name = c.packet.groupName, nameNumber = nameNumber)
    val index = if (normalizeId(c.packet.dstNodeId) in ownShorts()) 0 else table.inFull.indexOf(self)
    if (index < 0) return null
    val expected = groupTag(
        senderKey, kind, groupId, hexOf(c.identityId), self, c.packet.groupName, text, nameNumber, keyNumber, maker, groupKey
    ) ?: return null
    val got = block.optJSONArray(tags)?.optString(index).orEmpty()
    if (!MessageDigest.isEqual(expected.toByteArray(), got.toByteArray())) return null
    return if (groupKey.isEmpty()) table else table.withGivenKey(groupKey, keyNumber, maker)
}

// --- Invitations ------------------------------------------------------------------------------

/** An invitation that opened with its sender's key. Without [isProven] it is one of 2.4.9, which only claims things. */
private class Invitation(val state: GroupState, val isProven: Boolean)

private fun MeshViewModel.openInvitation(c: IncomingPacketContext, groupId: String): Invitation? {
    val packet = c.packet
    val blocks = runCatching { JSONObject(packet.encryptedKeysJson) }.getOrNull() ?: return null
    val shorts = ownShorts()
    val wrapped = shorts.flatMap { listOf(it, "0x$it", "0X$it") }
        .map { blocks.optString(it) }.firstOrNull { it.isNotBlank() } ?: return null
    for (senderKey in provenKeys(c)) {
        val key = TacticalE2eeManager.unwrapGroupKeyFromMember(wrapped, prefs.ecPrivateKey, senderKey) ?: continue
        if (blocks.has(BLOCK)) {
            val block = blocks.optJSONObject(BLOCK) ?: return null
            return checkTag(c, block, senderKey, "invite", groupId, key)?.let { Invitation(it, isProven = true) }
        }
        // 2.5.0 marks its keys: such a key without the proof means that the proof was taken off.
        if (TacticalE2eeManager.isMarkedGroupKey(key)) return null
        val sender = hexOf(c.identityId)
        val self = selfHex()
        val listed = packet.memberIdsCsv.split(",").filter { it.isNotBlank() }.map { hexOf(it) }.filter { MEMBER_HEX.matches(it) }
        if (listed.none { it.takeLast(4) in shorts } || listed.none { sender.endsWith(it) }) return null
        // The list is a claim: nobody in it but the sender and this phone counts as proven.
        val members = listed.map { if (sender.endsWith(it)) sender else if (it.takeLast(4) in shorts) self else it.takeLast(4) }
        return Invitation(GroupState.of(members, key, packet.groupName), isProven = false)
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
    if (group != null) {
        // Asked first: opening needs work, and whoever is not in it can send any number of them.
        if (!mayTell(group, c) { openInvitation(c, groupId) != null }) return null
        val invitation = openInvitation(c, groupId) ?: return null
        return if (invitation.isProven) takeState(c, group, invitation.state) else takeOfferedKey(c, group, invitation.state)
    }
    val invitation = openInvitation(c, groupId) ?: return null
    // Someone else's numbers are not trusted more than those of a member (see GroupState.merged).
    val self = selfHex()
    val state = GroupState().merged(invitation.state, "").withoutClaimsAbout(self, GroupState(), ownIds())
    if (!state.isIn(sender) || !state.isIn(self)) return null
    val number = if (invitation.isProven) state.numberOf(self) else 0
    val left = prefs.leftGroup(groupId)
    // A group that was left or deleted: only someone who was in it can ask again, after adding this phone again.
    if (left != null && (number <= left.first || sender !in left.second)) return null
    if (prefs.declinedInvite(groupId, sender)?.let { number <= it } == true) return null
    val joined = withState(
        MeshGroup(
            groupId = groupId, groupName = state.name.ifBlank { "Group $groupId" }, memberIds = listOf(shownId(self)),
            createdAt = c.packet.timestamp
        ),
        state
    )
    val isContact = isChosenContact(c.identityId)
    // Without proof of the name and the members, also a contact's invitation waits for the user.
    if (invitation.isProven && left == null && isContact) {
        saveGroup(joined)
        keepRequests { it.group.groupId != groupId }
        return joined
    }
    addRequest(
        GroupRequest(
            joined, sender, c.effectiveCallsign, System.currentTimeMillis(),
            isAskedAgain = left != null, isUnconfirmed = !invitation.isProven, isContact = isContact
        )
    )
    return null
}

/**
 * True if [c]'s sender is in the group. If not, whoever should know why hears it. [isTheirs] opens the packet, to
 * tell if they made it.
 */
private fun MeshViewModel.mayTell(group: MeshGroup, c: IncomingPacketContext, isTheirs: () -> Boolean = { false }): Boolean {
    val sender = hexOf(c.identityId)
    val state = stateOf(group)
    if (state.isIn(sender)) return true
    if (state.isOut(sender)) {
        sayOut(group, sender)
    } else if (sender.length == 16 && sender.takeLast(4) in state.openShorts && provenKeys(c).isNotEmpty() && isTheirs()) {
        val id = "gask_${group.groupId}_${sender.takeLast(4)}"
        if (persistentChatManager.getPacket("group_${group.groupId}", id) == null) {
            addGroupLine(
                group, id,
                tr(
                    "${c.effectiveCallsign} (${shownId(sender)}) changed this group. This phone did not take the change: " +
                        "you have not written to them or verified them, so it cannot tell if they are the member. " +
                        "If you know them, write to them or verify them.",
                    "Ο χρήστης ${c.effectiveCallsign} (${shownId(sender)}) άλλαξε αυτή την ομάδα. Αυτό το τηλέφωνο δεν " +
                        "δέχτηκε την αλλαγή: δεν του έχετε γράψει ούτε τον έχετε επαληθεύσει, άρα δεν ξέρει αν είναι το " +
                        "μέλος. Αν τον γνωρίζετε, γράψτε του ή επαληθεύστε τον."
                )
            )
        }
    } else if (sender.length == 16) {
        tellOfUnknownMember(group, c, sender, isTheirs)
    }
    return false
}

/**
 * Someone writes as a member, but nobody who is in has said that they are. They may have been added by someone who was
 * being removed, or be listed by another ID. The user hears it once for each, and of few strangers.
 */
private fun MeshViewModel.tellOfUnknownMember(group: MeshGroup, c: IncomingPacketContext, sender: String, isTheirs: () -> Boolean) {
    val thread = "group_${group.groupId}"
    val prefix = "gnew_${group.groupId}_"
    if (persistentChatManager.getPacket(thread, prefix + sender) != null) return
    if (!isChosenContact("0x$sender")) {
        val oldest = System.currentTimeMillis() - STRANGER_LINES_MS
        val told = persistentChatManager.findPackets(thread) { it.id.startsWith(prefix) && it.timestamp >= oldest }
        if (told.count { !isChosenContact("0x" + it.id.removePrefix(prefix)) } >= MAX_STRANGER_LINES) return
    }
    if (!isTheirs()) return
    addGroupLine(
        group, prefix + sender,
        tr(
            "${c.effectiveCallsign} (${shownId(sender)}) writes to this group as a member, but is not a member on this " +
                "phone, so nothing from them was taken. If you know them and want them in the group, add them in the " +
                "group settings. If they are listed there with another ID, leave that entry: on other phones both can stand " +
                "for the same person, and removing it can put them out of the group. If you do not know them, you do not " +
                "have to do anything.",
            "Ο χρήστης ${c.effectiveCallsign} (${shownId(sender)}) γράφει σε αυτή την ομάδα ως μέλος, αλλά σε αυτό το " +
                "τηλέφωνο δεν είναι μέλος, άρα δεν έγινε δεκτό τίποτα από αυτόν. Αν τον γνωρίζετε και τον θέλετε στην " +
                "ομάδα, προσθέστε τον από τις ρυθμίσεις της ομάδας. Αν υπάρχει εκεί και με άλλο ID, αφήστε το όπως " +
                "είναι: σε άλλα τηλέφωνα μπορεί και τα δύο να είναι το ίδιο άτομο, και η αφαίρεση μπορεί να τον βγάλει " +
                "από την ομάδα. Αν δεν τον γνωρίζετε, δεν χρειάζεται να κάνετε τίποτα."
        )
    )
}

/** What a current member sent: the two states are merged, and a sender who is behind gets the result. */
private fun MeshViewModel.takeState(c: IncomingPacketContext, group: MeshGroup, incoming: GroupState): MeshGroup {
    val sender = hexOf(c.identityId)
    val known = stateOf(group)
    val next = known.withoutUnheardId(selfHex(), incoming).merged(incoming, sender).withoutClaimsAbout(selfHex(), known, ownIds())
    val changed = storeState(group, next, sender, incoming)
    if (stateOf(changed).isAheadOf(incoming)) answerBehind(changed, listOf(sender))
    // Whom this phone added has no key that was made without knowing of them.
    val after = stateOf(changed)
    val key = after.key
    if (key != null && incoming.keys.any { it.text == key.text }) {
        val self = selfHex()
        answerBehind(changed, after.inFull.filter { !incoming.isIn(it) && after.byOf(it) == self })
    }
    return changed
}

/** An invitation of 2.4.9 can only offer a key that is missing. Nothing says which group it was wrapped for. */
private fun MeshViewModel.takeOfferedKey(c: IncomingPacketContext, group: MeshGroup, incoming: GroupState): MeshGroup? {
    val sender = hexOf(c.identityId)
    val state = stateOf(group)
    val key = incoming.keys.single()
    if (state.key?.text == key.text) return group
    if (state.keys.isNotEmpty() || prefs.declinedInvite(group.groupId, sender) != null) return null
    addRequest(
        GroupRequest(
            withState(group, state.withGivenKey(key.text, 0, "")), sender, c.effectiveCallsign, System.currentTimeMillis(),
            isUnconfirmed = true, isContact = isChosenContact(c.identityId)
        )
    )
    return null
}

/** Sends members who are behind what this phone has, at most once in a while for each state. */
private fun MeshViewModel.answerBehind(group: MeshGroup, members: List<String>) {
    val state = stateOf(group)
    if (!state.isIn(selfHex())) return
    val mark = sha256Hex("${state.membersText()}|${state.name}|${state.key?.text}".toByteArray()).take(12)
    val behind = members.filter { it != selfHex() && state.isIn(it) && isFirst("${group.groupId}|$it|$mark", ANSWER_INTERVAL_MS) }
    if (behind.isNotEmpty()) sendState(group, only = behind)
}

/** Someone who is out writes as if they were in: they hear only that they are not. */
private fun MeshViewModel.sayOut(group: MeshGroup, id: String) {
    val goodbye = stateOf(group).goodbyeTo(id) ?: return
    if (isFirst("${group.groupId}|$id|${goodbye.membersText()}", ANSWER_INTERVAL_MS)) sendStateTo(group, goodbye, id, name = "")
}

/** A message could not be read. Whoever of the two is behind, comparing the states helps both. */
internal fun MeshViewModel.compareStates(group: MeshGroup, writerId: String) {
    val writer = hexOf(writerId)
    val state = stateOf(group)
    // A writer whom this phone has never heard of was added by somebody else, and any member can know about it.
    answerBehind(group, if (state.isIn(writer)) listOf(writer) else state.inFull)
}

/** The writer of a message used an older key. */
internal fun MeshViewModel.answerOldKey(group: MeshGroup, writerId: String) = answerBehind(group, listOf(hexOf(writerId)))

/** True, and they are told, if [c]'s sender was in the group and is not any more. */
internal fun MeshViewModel.isFromSomeoneOut(c: IncomingPacketContext, group: MeshGroup): Boolean {
    val sender = hexOf(c.identityId)
    if (!stateOf(group).isOut(sender)) return false
    sayOut(group, sender)
    return true
}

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
        val known = stateOf(same.group)
        val isFromSameGroup = same.senderId == request.senderId || known.isIn(request.senderId)
        val takesPlace = request.isContact && !isChosenContact("0x${same.senderId}")
        val newest = when {
            isFromSameGroup && !request.isUnconfirmed && !same.isUnconfirmed ->
                request.copy(
                    group = withState(
                        request.group,
                        known.merged(stateOf(request.group), request.senderId).withoutClaimsAbout(selfHex(), known, ownIds())
                    )
                )
            (isFromSameGroup && !request.isUnconfirmed) || takesPlace -> request
            else -> return
        }
        saveRequests(requests.map { if (it === same) newest else it })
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
        sendWaitingGroupMessages(groupId)
    } else if (stateOf(here).keys.isEmpty()) {
        storeState(here, stateOf(here).copy(keys = stateOf(newest.group).keys))
    }
    keepRequests { it.group.groupId != groupId }
    refreshConversationsList()
    scheduleAccountBackupSync()
}

/** With [ignore], nothing more from this sender asks for this group. */
internal fun MeshViewModel.declineGroupRequest(request: GroupRequest, ignore: Boolean = false) {
    prefs.saveDeclinedInvite(
        request.group.groupId, request.senderId,
        if (ignore) Int.MAX_VALUE else if (request.isUnconfirmed) 0 else stateOf(request.group).numberOf(selfHex())
    )
    keepRequests { it.group.groupId != request.group.groupId }
}

// --- Messages ---------------------------------------------------------------------------------

/** The text and the key it was written with, or null if no key of the current members opens it. */
internal fun MeshViewModel.openWithGroupKey(payload: String, group: MeshGroup): Pair<String, GroupKey>? =
    readingKeys(group).firstNotNullOfOrNull { key ->
        TacticalE2eeManager.decryptWithGroupKey(payload, key.text)
            .takeUnless { it == "[Group Decryption Failed]" || it == "[Group Key Missing / Decryption Failed]" }?.let { it to key }
    }

internal fun MeshViewModel.openGroupText(payload: String, group: MeshGroup): String? = openWithGroupKey(payload, group)?.first

private fun MeshViewModel.addGroupLine(
    group: MeshGroup, id: String, text: String, timestamp: Long = System.currentTimeMillis(), badge: String = NOTICE_BADGE
) {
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
 * One line for each change that came from [sender], and whose message it was. Never who did it: any member can put any
 * name on a change, and the others pass it on. Only a claim that this phone did it is answered. [incoming] is what
 * [sender] had, or null if it was the proof of their new ID.
 */
private fun MeshViewModel.tellChanges(
    group: MeshGroup, before: GroupState, after: GroupState, sender: String, incoming: GroupState?
) {
    val self = selfHex()
    val source = nameOf(sender)
    fun line(id: String, en: String, el: String, enTail: String = "", elTail: String = "") =
        addGroupLine(group, "gline_${group.groupId}_$id", tr("$en.$enTail", "$el.$elTail"))
    // A proof by both keys needs nobody's word.
    val (enSays, elSays) = if (incoming == null) "" to "" else ", says $source" to ", λέει ο χρήστης $source"
    // Who is out here and was still in for them: then someone who is out can be behind what they say.
    val unheard = before.members.filter { (first, m) ->
        !m.isIn && incoming != null && (incoming.members[first]?.number ?: 0) < m.number &&
            (incoming.isIn(first) || incoming.isIn(m.id))
    }.map { nameOf(it.value.id) }.distinct().take(3).joinToString(", ")
    fun lineOfBroughtIn(id: String, now: GroupMember, name: String, isSaidOfUs: Boolean) {
        val isMe = now.id == self
        val isAgain = now.number > 1
        val en = when {
            isMe -> "You came into the group again with a message from $source"
            else -> "$name came into the group${if (isAgain) " again" else ""} with a message from $source"
        }
        val el = when {
            isMe -> "Μπήκατε ξανά στην ομάδα με μήνυμα από: $source"
            else -> "Μπήκε${if (isAgain) " ξανά" else ""} στην ομάδα: $name, με μήνυμα από: $source"
        }
        val (enClaim, elClaim) = when {
            !isSaidOfUs -> "" to ""
            isMe -> " It says that you did this, but this phone did not." to " Το μήνυμα λέει ότι το κάνατε εσείς, αλλά δεν το έκανε αυτό το τηλέφωνο."
            else -> " It says that you added them, but this phone did not add them. If you do not know them, remove them." to
                " Το μήνυμα λέει ότι τον προσθέσατε εσείς, αλλά αυτό το τηλέφωνο δεν τον πρόσθεσε. Αν δεν τον γνωρίζετε, αφαιρέστε τον."
        }
        val (enOut, elOut) = if (unheard.isEmpty()) "" to "" else
            " $source had not heard yet who is out of the group: $unheard." to
                " Το τηλέφωνο του $source δεν ήξερε ακόμα ποιος είναι εκτός ομάδας: $unheard."
        val (enAgain, elAgain) = if (!isAgain || isMe || isSaidOfUs) "" to "" else
            " If you do not agree, remove them, or make a new group." to " Αν δεν συμφωνείτε, αφαιρέστε τον ή φτιάξτε νέα ομάδα."
        line(id, en, el, enClaim + enOut + enAgain, elClaim + elOut + elAgain)
    }
    var hasMemberLine = false
    for ((first, now) in after.members) {
        val old = before.members[first]
        val wasIn = old != null && before.isIn(old.id)
        val isIn = after.isIn(now.id)
        val id = "${first}_${now.number}_${now.idChanges}"
        val name = nameOf(now.id)
        val isSaidOfUs = incoming?.claimsFalsely(self, ownIds(), first, after) == true
        // Four characters linked to an ID that has an entry of its own: the line is about that one.
        if (first.length == 4 && now.id != first && (old?.id != first || after.isIn(first))) continue
        when {
            // Only proven to be who was listed by four characters before, or the other way round.
            !wasIn && isIn && (first.takeLast(4) in before.openShorts || now.id in before.inIds) -> continue
            !wasIn && isIn && before.openShorts.any { after.members[it]?.id == now.id } -> continue
            wasIn && !isIn && first.length == 4 && after.inFull.any { it.endsWith(first) } -> continue
            !wasIn && isIn -> lineOfBroughtIn(id, now, name, isSaidOfUs)
            wasIn && !isIn && now.id == self -> line(
                id, "You are no longer in this group, says $source", "Δεν είστε πια σε αυτή την ομάδα, λέει ο χρήστης $source",
                (if (isSaidOfUs) " The message says that you left, but this phone did not leave." else "") + " What you write here is not sent.",
                (if (isSaidOfUs) " Το μήνυμα λέει ότι φύγατε εσείς, αλλά αυτό το τηλέφωνο δεν έφυγε." else "") + " Ό,τι γράφετε εδώ δεν στέλνεται."
            )
            // Nobody removed them: someone who is out has their ID.
            wasIn && !isIn && now.isIn -> line(
                id, "$name is the same person as a member who is out, and is out too$enSays",
                "Το μέλος $name είναι το ίδιο άτομο με κάποιον που είναι εκτός ομάδας, άρα είναι και αυτό εκτός$elSays",
                " If you want them in the group, add them again.", " Αν το θέλετε στην ομάδα, προσθέστε το ξανά."
            )
            // Their own packet, which says that they are out.
            wasIn && !isIn && now.id == sender && incoming?.isIn(sender) == false ->
                line(id, "$name left the group", "Έφυγε από την ομάδα: $name")
            wasIn && !isIn -> line(
                id, "$name is out of the group$enSays", "Εκτός ομάδας: $name$elSays",
                if (isSaidOfUs) " The message says that you removed them, but this phone did not remove them. If you want them in the group, add them again." else "",
                if (isSaidOfUs) " Το μήνυμα λέει ότι τον αφαιρέσατε εσείς, αλλά αυτό το τηλέφωνο δεν τον αφαίρεσε. Αν τον θέλετε στην ομάδα, προσθέστε τον ξανά." else ""
            )
            wasIn && isIn && old!!.id != now.id ->
                line(id, "${shownId(old.id)} now uses the ID $name$enSays", "Το μέλος ${shownId(old.id)} έχει τώρα το ID $name$elSays")
            else -> continue
        }
        hasMemberLine = true
    }
    val key = after.key ?: return
    if (hasMemberLine || key.text == before.key?.text || before.keys.isEmpty()) return
    val isSaidOfUs = incoming?.claimsKeyFalsely(self, ownIds(), key, before) == true
    line(
        "key_${sha256Hex(key.text.toByteArray()).take(12)}", "The group has a new key$enSays", "Η ομάδα έχει νέο κλειδί$elSays",
        if (isSaidOfUs) " The message says that you made it, but this phone did not make it." else "",
        if (isSaidOfUs) " Το μήνυμα λέει ότι το φτιάξατε εσείς, αλλά αυτό το τηλέφωνο δεν το έφτιαξε." else ""
    )
}

/** One line in the chat for each key: how many messages could not be read, and when the last one came. */
internal fun MeshViewModel.showUnreadableGroupNotice(group: MeshGroup, timestamp: Long) {
    val thread = "group_${group.groupId}"
    val id = "gnotice_${group.groupId}_${sha256Hex(stateOf(group).key?.text.orEmpty().toByteArray()).take(12)}"
    val old = persistentChatManager.getPacket(thread, id)
    val count = (old?.rawHexBadge?.substringAfter('|', "")?.removeSuffix("]")?.trim()?.toIntOrNull() ?: 0) + 1
    val text = tr(
        "Messages that could not be read: $count. The phones of the group are comparing their keys. If new messages still " +
            "cannot be read after that, ask a member to add you again. If one is missing, ask its writer to send it again.",
        "Μηνύματα που δεν μπόρεσαν να διαβαστούν: $count. Τα τηλέφωνα της ομάδας συγκρίνουν τα κλειδιά τους. Αν και " +
            "μετά δεν διαβάζονται τα νέα μηνύματα, ζητήστε από ένα μέλος να σας προσθέσει ξανά. Αν λείπει κάποιο, " +
            "ζητήστε από όποιον το έγραψε να το ξαναστείλει."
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
        )
    )
}

// --- What this phone sends --------------------------------------------------------------------

/** A change by the user. A new key follows each, so that nobody who goes out has it and nobody new can read back. */
internal fun MeshViewModel.changeGroup(groupId: String, change: (GroupState) -> GroupState?) {
    val group = myGroup(groupId) ?: return
    val state = stateOf(group)
    val changed = change(state)
    val next = changed?.withNewKey(TacticalE2eeManager.generateMarkedGroupKeyBase64(), selfHex())
        // Somebody made the number of the key as high as it goes. It ends when they are removed.
        ?: changed?.takeIf { it.members != state.members }
    if (next == null) {
        addGroupLine(
            group, "gfull_${groupId}_${System.currentTimeMillis()}",
            tr(
                "This change is not possible in this group any more. Make a new group with the members you want.",
                "Αυτή η αλλαγή δεν γίνεται πια σε αυτή την ομάδα. Φτιάξτε νέα ομάδα με τα μέλη που θέλετε."
            )
        )
        return
    }
    storeState(group, next, isPublished = true)
}

/** The user adds the member that they named by ID or @name. */
internal fun MeshViewModel.addMemberToGroup(groupId: String, input: String) {
    val named = input.trim()
    val hex = if (named.startsWith("@")) idOfName(named) else groupIdOf(named)
    if (hex == null || !MEMBER_HEX.matches(hex)) {
        val group = myGroup(groupId) ?: return
        addGroupLine(
            group, "gadd_${groupId}_${System.currentTimeMillis()}",
            tr(
                "$named was not added: this phone cannot tell who that is. Write to them or verify them first, or add " +
                    "them by their node ID.",
                "Δεν προστέθηκε το $named: αυτό το τηλέφωνο δεν ξέρει ποιος είναι. Γράψτε του ή επαληθεύστε τον πρώτα, " +
                    "ή προσθέστε τον με το node ID του."
            )
        )
        return
    }
    changeGroup(groupId) { state -> if (!MEMBER_HEX.matches(hex)) null else state.added(hex, selfHex())?.takeIf { it.isIn(hex) } }
}

/**
 * The ID of the contact the user chose who has the name [named]. Anyone can claim a name, so it counts only if the
 * claim has the key that this phone has for that contact.
 */
private fun MeshViewModel.idOfName(named: String): String? {
    val claim = prefs.getUsernameClaim(named.removePrefix("@")) ?: return null
    val hex = groupIdOf(claim.nodeId)
    val ids = listOf("0x$hex", claim.nodeId)
    val isTheirs = ids.any { contactKeyOf(it) == claim.publicKeyBase64.trim() } && ids.any { isChosenContact(it) }
    return hex.takeIf { isTheirs }
}

internal fun MeshViewModel.removeMemberFromGroup(groupId: String, shown: String) {
    val group = myGroup(groupId) ?: return
    val member = memberId(stateOf(group), shown) ?: return
    if (member == selfHex()) {
        sendGroupLeave(groupId)
        storeState(group, stateOf(group).removed(member, member))
        return
    }
    changeGroup(groupId) { it.removed(member, selfHex()) }
}

/** Sends a change of this phone to all members, and says who cannot be sent it yet. */
private fun MeshViewModel.publish(group: MeshGroup, text: String? = null) {
    val self = selfHex()
    val without = recipients(stateOf(group)).filter { it.second == null && it.first != self }.map { it.first }
    val next = group.copy(log = group.log.copy(awaitingKey = without))
    saveGroup(next)
    sendState(next, text = text)
    val (known, unknown) = without.partition { isKeyKnown(it) }
    val mark = sha256Hex(stateOf(group).membersText().toByteArray()).take(12)
    if (unknown.isNotEmpty()) {
        val names = unknown.joinToString(", ") { nameOf(it) }
        addGroupLine(
            next, "gwait_${next.groupId}_$mark",
            tr(
                "Not sent to $names: this phone does not know their key. They get the invitation when it arrives.",
                "Δεν στάλθηκε στους $names: αυτό το τηλέφωνο δεν γνωρίζει το κλειδί τους. Θα λάβουν την πρόσκληση " +
                    "όταν φτάσει."
            )
        )
    }
    if (known.isNotEmpty()) {
        val names = known.joinToString(", ") { nameOf(it) }
        addGroupLine(
            next, "gknow_${next.groupId}_$mark",
            tr(
                "Not sent to $names: this phone cannot tell if the key it has is theirs. Write to them or verify them, " +
                    "then they get it.",
                "Δεν στάλθηκε στους $names: αυτό το τηλέφωνο δεν ξέρει αν το κλειδί που έχει είναι δικό τους. Γράψτε τους ή " +
                    "επαληθεύστε τους, και θα το λάβουν."
            )
        )
    }
}

/** [text] is the first message of the group on the other phones. */
internal fun MeshViewModel.publishNewGroup(group: MeshGroup, text: String) = publish(group, text)

/** True if there is a key for them, which this phone may not use: they are no contact that the user chose. */
private fun MeshViewModel.isKeyKnown(hex: String) = contactKeyOf("0x$hex") != null

/**
 * A key arrived, or the user wrote to or verified somebody: whoever waited for that gets the groups they are in.
 * Without [peerNodeId], anyone for whom that is so.
 */
internal fun MeshViewModel.sendWaitingGroupInvites(peerNodeId: String? = null) {
    val peer = peerNodeId?.let { hexOf(fullIdOf(it)) }
    for (group in prefs.loadMeshGroups()) {
        val state = stateOf(group)
        if (!state.isIn(selfHex())) continue
        fun waited(id: String) = group.log.awaitingKey.any { id.endsWith(it) } || group.state?.isIn(id) != true
        val ready = recipients(state)
            .filter { (id, key) -> key != null && (peer == null || id == peer) && waited(id) }.map { it.first }
        val known = withState(group, state)
        val waiting = known.log.awaitingKey.filterNot { w -> ready.any { it.endsWith(w) } }
        val changed = known.copy(log = known.log.copy(awaitingKey = waiting))
        if (ready.isEmpty() && changed.state == group.state) continue
        saveGroup(changed)
        if (ready.isNotEmpty()) sendState(changed, only = ready)
    }
}

/** Who is in, and each one's key if this phone may give them one. */
private fun MeshViewModel.recipients(state: GroupState): List<Pair<String, String?>> {
    val self = selfHex()
    return (state.inFull + state.openShorts).map { id ->
        // Four characters that someone holds without being proven for this group get nothing, and nobody gets a
        // key under an announced key that proves nothing.
        val holder = "0x$id".takeIf { id != self && (id.length == 16 || PeerKeyPolicy.isShort(fullIdOf(it))) }
        id to holder?.let { contactKeyOf(it) }?.takeIf { PeerKeyPolicy.certifies(holder, it) || isChosenContact(holder) }
    }
}

private fun MeshViewModel.groupPacket(
    group: MeshGroup, type: String, id: String, dst: String, payload: String, block: JSONObject, name: String = group.groupName
): WireMeshPacket {
    val state = _uiState.value
    return WireMeshPacket(
        packetId = "${id}_${group.groupId}_${System.currentTimeMillis()}_${Random.nextInt(10_000)}",
        srcNodeId = "0x${selfHex()}",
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
        groupName = name,
        senderPubKey = prefs.ecPublicKey,
        encryptedKeysJson = JSONObject().put(BLOCK, block).toString()
    )
}

private fun MeshViewModel.sendGroupPacket(wire: WireMeshPacket) {
    enqueueDtnPacket(wire)
    sendOmniPacket(wire)
}

/**
 * The member list of a packet. 2.4.9 drops a packet if its own ID is not in it: that is the one of its name until it
 * is started again, and then the one of its key.
 */
internal fun MeshViewModel.memberListOf(group: MeshGroup): String =
    (group.memberIds + stateOf(group).inIds.flatMap { listOfNotNull(it, nameIdOf(it)) }.map { "0x${normalizeId("0x${hexOf(it)}")}" })
        .distinctBy { normalizeId(it) }.joinToString(",")

/** The group's state and key, to all members or only to those in [only]. [text] is what 2.4.9 shows. */
private fun MeshViewModel.sendState(group: MeshGroup, only: List<String>? = null, text: String? = null) {
    val state = stateOf(group)
    val key = state.key
    if (key == null) {
        // Nobody can write yet. Whoever wants to makes a key first.
        only?.forEach { sendStateTo(group, state, it) }
        return
    }
    val shown = text ?: "Group \"${group.groupName}\" updated (${group.memberIds.size} members)"
    val payload = TacticalE2eeManager.encryptWithGroupKey(shown, key.text) ?: return
    val recipients = recipients(state).map { (id, peerKey) -> id to peerKey.takeIf { only == null || id in only } }
    if (recipients.all { it.second == null }) return
    val full = recipients.filter { it.first.length == 16 }
    val wire = groupPacket(
        group, "GROUP_INVITE", "ginv", group.groupId, payload,
        tagBlock(group.groupId, group.groupName, "invite", state, full, key)
    )
    val blocks = JSONObject(wire.encryptedKeysJson)
    for ((id, peerKey) in recipients) {
        if (peerKey == null) continue
        val wrapped = TacticalE2eeManager.wrapGroupKeyForMember(key.text, prefs.ecPrivateKey, peerKey) ?: continue
        blocks.put(normalizeId("0x$id"), wrapped)
        nameIdOf(id)?.let { normalizeId(it) }?.takeUnless { blocks.has(it) }?.let { blocks.put(it, wrapped) }
    }
    sendGroupPacket(wire.copy(encryptedKeysJson = blocks.toString(), memberIdsCsv = memberListOf(group)))
}

/** [state] without a key, to [member] alone. */
private fun MeshViewModel.sendStateTo(group: MeshGroup, state: GroupState, member: String, name: String = group.groupName) {
    val holder = "0x$member"
    val key = contactKeyOf(holder)?.takeIf { PeerKeyPolicy.certifies(holder, it) || isChosenContact(holder) } ?: return
    sendGroupPacket(
        groupPacket(
            group, "GROUP_JOIN", "gstate", holder, JOIN_STATE,
            tagBlock(group.groupId, name, "state", state, listOf(member to key)), name
        )
    )
}

// --- Joining by QR code -----------------------------------------------------------------------

/** This phone shows the code of a group: for an hour, whoever scans it may ask this phone to add them. */
internal fun MeshViewModel.noteGroupCodeShown(groupId: String) {
    prefs.saveGroupCodeShownAt(groupId, System.currentTimeMillis())
}

/** Whoever scanned the code adds nobody from now on, and hears that. */
private fun MeshViewModel.endGroupCode(groupId: String) {
    val end = System.currentTimeMillis() - CODE_VALID_MS - 1
    if (prefs.groupCodeShownAt(groupId) > end) prefs.saveGroupCodeShownAt(groupId, end)
}

/** After joining by a code: proves to the phone that showed it that this one has the key, so that it adds us. */
internal fun MeshViewModel.requestGroupJoin(groupId: String, inviterId: String) {
    val group = storedGroup(groupId) ?: return
    val shown = hexOf(inviterId).takeIf { it.length == 16 } ?: hexOf(fullIdOf(inviterId))
    val inviterKey = contactKeyOf("0x$shown") ?: return
    val inviter = PeerKeyPolicy.keyedHex(shown, inviterKey)
    val key = stateOf(group).key ?: return
    if (inviter.length != 16) return
    val to = listOf(inviter to inviterKey)
    val block = tagBlock(groupId, group.groupName, "join", GroupState(), to, key.copy(number = 0, maker = ""))
        .put("i", tagBlock(groupId, group.groupName, "join", GroupState(), to).getJSONArray("t"))
    sendGroupPacket(groupPacket(group, "GROUP_JOIN", "gjoin", "0x$shown", JOIN_ASKED, block))
    addGroupLine(
        group, "gjoin_wait_$groupId",
        tr(
            "You joined with a code. The other members see you when the phone that showed it adds you. If that does " +
                "not happen, ask a member to add you.",
            "Μπήκατε με κωδικό. Τα άλλα μέλη θα σας δουν όταν σας προσθέσει το τηλέφωνο που τον έδειξε. Αν δεν γίνει, " +
                "ζητήστε από ένα μέλος να σας προσθέσει."
        )
    )
}

/** Handles `"GROUP_JOIN"`: someone scanned a code of ours, the phone whose code we scanned says no, or a state. */
internal fun MeshViewModel.handleGroupJoin(c: IncomingPacketContext): Boolean {
    if (normalizeId(c.packet.dstNodeId) !in ownShorts()) return false
    val groupId = c.packet.groupId.trim()
    val group = storedGroup(groupId) ?: return false
    val block = blockOf(c) ?: return false
    val sender = hexOf(c.identityId)
    if (c.packet.payload == JOIN_STATE) {
        fun state() = provenKeys(c).firstNotNullOfOrNull { checkTag(c, block, it, "state", groupId) }
        if (!mayTell(group, c) { state() != null }) return false
        val state = state() ?: return false
        takeState(c, group, state)
        return true
    }
    val current = stateOf(group)
    if (!current.isIn(selfHex())) return false
    if (c.packet.payload == JOIN_REFUSED) {
        if (!current.isIn(sender)) return false
        if (provenKeys(c).none { checkTag(c, block, it, "join_no", groupId) != null }) return false
        addGroupLine(
            group, "gjoin_no_$groupId",
            tr(
                "You were not added with that code. Ask a member to add you to the group.",
                "Δεν προστεθήκατε με αυτόν τον κωδικό. Ζητήστε από ένα μέλος να σας προσθέσει στην ομάδα."
            )
        )
        return true
    }
    // First who they are, then whether they have the group's key.
    val senderKey = provenKeys(c).firstOrNull { checkTag(c, block, it, "join", groupId, tags = "i") != null }
        ?: return false
    if (current.isIn(sender)) {
        answerBehind(group, listOf(sender))
        return true
    }
    // Anyone can ask. Without a code on show in the last day, there is nobody to answer.
    val shownAt = prefs.groupCodeShownAt(groupId)
    val age = System.currentTimeMillis() - shownAt
    if (age !in 0..CODE_ANSWER_MS) return false
    val hasKey = current.key?.let { checkTag(c, block, senderKey, "join", groupId, it.text) } != null
    val isRecent = age <= CODE_VALID_MS
    if (hasKey && isRecent) {
        changeGroup(groupId) { it.added(sender, selfHex()) }
        return true
    }
    if (!isFirst("$JOIN_ANSWER$groupId|$sender", CODE_ANSWER_MS)) return false
    sendGroupPacket(
        groupPacket(
            group, "GROUP_JOIN", "gjoin", c.identityId, JOIN_REFUSED,
            tagBlock(groupId, group.groupName, "join_no", GroupState(), listOf(sender to senderKey))
        )
    )
    addGroupLine(
        group, "gjoin_no_${groupId}_$shownAt",
        tr(
            "${c.effectiveCallsign} (${shownId(sender)}) scanned a code of this group but was not added. Add them in " +
                "the group settings if they should be in it.",
            "Ο χρήστης ${c.effectiveCallsign} (${shownId(sender)}) σάρωσε κωδικό της ομάδας αλλά δεν προστέθηκε. " +
                "Προσθέστε τον από τις ρυθμίσεις της ομάδας αν πρέπει να είναι μέλος."
        )
    )
    return true
}

// --- Leaving ----------------------------------------------------------------------------------

internal fun MeshViewModel.sendGroupLeave(groupId: String) {
    val group = myGroup(groupId) ?: return
    val self = selfHex()
    val out = stateOf(group).removed(self, self)
    val remaining = recipients(out).filter { it.first.length == 16 }
    sendOmniPacket(
        groupPacket(
            group, "GROUP_LEAVE", "gleave", groupId, _uiState.value.localNodeId,
            tagBlock(groupId, group.groupName, "leave", out, remaining)
        )
    )
}

/**
 * Handles `"GROUP_LEAVE"`: a state in which its sender is out. 2.4.9 cannot prove it, so its packet removes nobody:
 * the user is told and may remove them.
 */
internal fun MeshViewModel.handleGroupLeave(c: IncomingPacketContext): Boolean {
    val groupId = c.packet.groupId.ifBlank { c.packet.dstNodeId }.trim()
    val group = storedGroup(groupId) ?: return false
    val block = blockOf(c)
    if (block == null) {
        val state = stateOf(group)
        val sender = hexOf(c.identityId)
        val claimed = hexOf(c.packet.srcNodeId)
        val entry = group.memberIds.firstOrNull {
            normalizeId(it) != c.normSelf && (memberId(state, it) == sender || claimed.endsWith(hexOf(it)) || hexOf(it).endsWith(claimed))
        } ?: return false
        if (entry in group.log.seemsGone || entry in group.log.kept) return false
        saveGroup(group.copy(log = group.log.copy(seemsGone = group.log.seemsGone + entry)))
        return true
    }
    if (!mayTell(group, c)) return false
    val state = provenKeys(c).firstNotNullOfOrNull { checkTag(c, block, it, "leave", groupId) } ?: return false
    takeState(c, group, state)
    return true
}

/** The user keeps a member whose phone seemed to say that they left. Only a proven leave counts from now on. */
internal fun MeshViewModel.keepGroupMember(groupId: String, memberId: String) {
    val group = storedGroup(groupId) ?: return
    saveGroup(group.copy(log = group.log.copy(seemsGone = group.log.seemsGone - memberId, kept = (group.log.kept + memberId).distinct())))
}

/** A member's new ID, proven by both keys, takes the place of the old one. */
internal fun MeshViewModel.replaceGroupMember(oldId: String, newId: String) {
    for (group in prefs.loadMeshGroups()) storeState(group, stateOf(group).withNewId(hexOf(oldId), hexOf(newId)), hexOf(newId))
}

/**
 * This phone has another ID. If its key is new too, and the old key could sign for that (NODE_REPLACED), the entry in
 * its groups gets the ID of the new key. An ID made from a name changes nothing but what is shown.
 */
internal fun MeshViewModel.moveOwnIdInGroups(old: AnnouncedIdentity, newId: String) {
    if (old.publicKey != prefs.ecPublicKey && PeerKeyPolicy.certifies(old.nodeId, old.publicKey) &&
        PeerKeyPolicy.certifies(newId, prefs.ecPublicKey)
    ) {
        for (group in prefs.loadMeshGroups()) {
            // Its own ID is proven for this phone also where 2.4.9 stored four characters.
            val known = hexOf(old.nodeId).let { stateOf(group).withProven(it.takeLast(4), it) }
            storeState(group, known.withNewId(hexOf(old.nodeId), hexOf(newId)))
        }
    }
    recordGroupMemberIds()
}

/** The user left or deleted the group: it does not come back by itself. */
internal fun MeshViewModel.forgetGroup(groupId: String) {
    val groups = prefs.loadMeshGroups()
    groups.firstOrNull { it.groupId == groupId }?.let { group ->
        val state = stateOf(group)
        prefs.saveLeftGroup(groupId, state.numberOf(selfHex()), state.inFull)
    }
    val remaining = groups.filterNot { it.groupId == groupId }
    prefs.saveMeshGroups(remaining)
    prefs.removeGroupAesKey(groupId)
    dtnCourierEngine.removeGroup(groupId)
    _uiState.update { it.copy(pendingDtnCount = dtnController.activeCount()) }
    endGroupCode(groupId)
    _uiState.update { it.copy(meshGroups = remaining) }
    keepRequests { it.group.groupId != groupId }
}

/** Groups of a backup. One that is here stays as it is, and only gets a key if it never had one. */
internal fun MeshViewModel.restoreGroups(restored: List<MeshGroup>) {
    val here = prefs.loadMeshGroups()
    val kept = here.map { group ->
        val state = stateOf(group)
        val saved = restored.firstOrNull { it.groupId == group.groupId }
        if (state.keys.isNotEmpty() || saved == null) return@map group
        val filled = state.merged(stateOf(saved), "")
        group.copy(state = filled, groupKeyBase64 = filled.key?.text.orEmpty())
    }
    val added = restored.filter { group -> here.none { it.groupId == group.groupId } }.distinctBy { it.groupId }
    added.forEach { prefs.forgetLeftGroup(it.groupId) }
    prefs.saveMeshGroups(kept + added)
    _uiState.update { it.copy(meshGroups = kept + added) }
    recordGroupMemberIds()
    (kept + added).forEach { sendWaitingGroupMessages(it.groupId) }
}
