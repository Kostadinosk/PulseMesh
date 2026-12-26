// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.model

import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

/*
 * Who is in a group and which key it uses (docs/PROTOCOL.md section 10.2), without anything of Android or the
 * network. Phones that miss each other's changes merge what they have. The result does not depend on the order in
 * which packets arrive, on repeated packets, or on missed ones.
 */

/** Even, so that everyone who is in can still be removed. Someone who is out at this number cannot be added again. */
internal const val MAX_MEMBER_NUMBER = 1_000_000
internal const val MAX_KEY_NUMBER = 1_000_000
private const val MAX_ID_CHANGES = 9_999
/** Everyone who was ever in the group, also those who are out: forgetting one would let them come back. */
internal const val MAX_MEMBERS_KEPT = 250
private const val MAX_KEYS_KEPT = 6

/** [text] as JSON. A backup or a stored group with something else in it counts as empty. */
private fun jsonOrNull(text: String): JSONObject? = runCatching { JSONObject(text) }.getOrNull()

/**
 * One person in the group. [number] is odd while they are in and even when they are out, and only rises. [id] is the
 * ID they use now, after [idChanges] proven changes: a new ID never undoes a removal, because the two are kept apart.
 * [by] says who gave them this number. Anyone can claim that, so it is never shown and never decides who is in.
 */
data class GroupMember(val number: Int, val id: String, val idChanges: Int = 0, val by: String = "") {
    val isIn get() = number % 2 == 1

    fun merged(other: GroupMember): GroupMember {
        val n = if (compareValuesBy(this, other, { it.number }, { it.by }) >= 0) this else other
        val i = if (compareValuesBy(this, other, { it.idChanges }, { it.id }) >= 0) this else other
        return GroupMember(n.number, i.id, i.idChanges, n.by)
    }
}

/**
 * A key of the group. [outs] is [GroupState.outs] at the time it was made: who had it is in as long as that has not
 * changed. Of two such keys the one with the higher [number] is used, then the one with the greater text.
 */
data class GroupKey(val text: String, val number: Int, val outs: String, val maker: String = "") : Comparable<GroupKey> {
    override fun compareTo(other: GroupKey) = compareValuesBy(this, other, { it.number }, { it.text })
}

/** [members] is keyed by the first ID of each person: 16 hex digits, or 4 if nobody is proven for them (2.4.9). */
data class GroupState(
    val members: Map<String, GroupMember> = emptyMap(),
    val keys: List<GroupKey> = emptyList(),
    val name: String = "",
    val nameNumber: Int = 0
) {
    // --- Members ----------------------------------------------------------------------------------

    private fun outOfShort(member: Map.Entry<String, GroupMember>): Int = maxOf(
        if (member.key.length > 4) shortOut(member.key) else 0, if (member.value.id.length > 4) shortOut(member.value.id) else 0
    )

    /** The number at which four characters were removed: that also removes the full ID they stood for. */
    private fun shortOut(id: String): Int = members[id.takeLast(4)]?.number?.takeIf { it % 2 == 0 } ?: 0

    /** Four characters stand for nobody any more once a full ID with that ending is or was in the group. */
    private fun isCovered(short: String) = members.any { (first, m) ->
        first.length > 4 && (first.endsWith(short) || m.id.endsWith(short))
    }

    /** Four characters that are known to be a full ID with another ending, which has an entry of its own (see [withLinked]). */
    private fun isLinked(first: String, m: GroupMember) = first.length == 4 && m.id.length > 4 && m.id in members

    /**
     * The first ID and the ID in use of every entry that is out. Such an ID is out, also if another entry has it too: a
     * member could put their own ID into the entry of someone else, and come back by it after they were removed.
     */
    private val outIds: Set<String> by lazy { members.filterValues { !it.isIn }.flatMap { listOf(it.key, it.value.id) }.toSet() }

    /** Everyone who is in: full IDs, and four characters where nobody is proven. The same order on every phone. */
    val inIds: List<String> by lazy {
        members.entries.filter { it.value.isIn }
            .filter { if (it.key.length == 4) !isCovered(it.key) && !isLinked(it.key, it.value) else it.value.number > outOfShort(it) && it.value.id !in outIds }
            .map { if (it.key.length == 4) it.key else it.value.id }.distinct().sorted()
    }

    val inFull: List<String> get() = inIds.filter { it.length > 4 }
    val openShorts: List<String> get() = inIds.filter { it.length == 4 }

    fun isIn(id: String) = id in inIds

    /** True for someone who was in the group and is not any more. Unlike somebody it never heard of. */
    fun isOut(id: String) = !isIn(id) && members.any { (first, m) -> !m.isIn && (first == id || m.id == id) }

    /** The number of who uses [id] now, or 0. */
    fun numberOf(id: String): Int = members.values.filter { it.id == id }.maxOfOrNull { it.number } ?: 0

    fun byOf(id: String): String = members.values.filter { it.id == id }.maxByOrNull { it.number }?.by.orEmpty()

    /** Null if they cannot be added: the group is full, or their number cannot rise. The same state if they are in. */
    fun added(id: String, by: String): GroupState? {
        // Also if they are in under a newer ID.
        if (isIn(id) || members[id]?.let { it.id != id && isIn(it.id) } == true) return this
        // Every entry that would keep them out.
        val firsts = members.filter { (first, m) -> m.id == id || first == id }.keys.ifEmpty { setOf(id) }
        if (id !in members && firsts == setOf(id) && members.size >= MAX_MEMBERS_KEPT) return null
        val next = copy(members = members + firsts.map { first ->
            val old = members[first]
            val floor = maxOf(old?.number ?: 0, if (id.length > 4) shortOut(id) else 0)
            val number = if (floor % 2 == 0) floor + 1 else floor
            val changes = (old?.idChanges ?: 0) + if (old != null && old.id != id) 1 else 0
            if (number > MAX_MEMBER_NUMBER || changes > MAX_ID_CHANGES) return null
            first to GroupMember(number, id, changes, if (number == old?.number) old.by else by)
        })
        // Another ID that was out only by one of these entries does not come back with them.
        return next.inFull.filter { it != id && !isIn(it) }.fold(next) { state, other -> state.removed(other, by) }
    }

    fun removed(id: String, by: String): GroupState = copy(
        members = members.mapValues { (first, m) -> if ((m.id == id || first == id && id.length == 4) && m.isIn) m.copy(number = m.number + 1, by = by) else m }
    )

    /** The person who used [old] uses [new] from now on. Someone who is out stays out, also with the new ID. */
    fun withNewId(old: String, new: String): GroupState = copy(
        members = members.mapValues { (_, m) ->
            if (m.id == old && m.idChanges < MAX_ID_CHANGES) m.copy(id = new, idChanges = m.idChanges + 1) else m
        }
    )

    /**
     * For a phone whose own ID [self] replaced another: if a member with the state [other] added [self] as somebody
     * new, the proof of the new ID was not heard. The old ID is then a member of its own again, as it is for them.
     */
    fun withoutUnheardId(self: String, other: GroupState): GroupState {
        if (!other.isIn(self) || other.members[self] == null) return this
        return copy(members = members.mapValues { (first, m) ->
            val theirs = other.members[first]
            if (first != self && m.id == self && theirs != null && theirs.idChanges < m.idChanges) {
                m.copy(id = theirs.id, idChanges = theirs.idChanges)
            } else m
        })
    }

    /** The four characters [short] are proven to be [full]. */
    fun withProven(short: String, full: String): GroupState {
        val m = members[short] ?: return this
        return if (short !in openShorts) this else copy(members = members + (full to GroupMember(m.number, full, by = m.by)))
    }

    /**
     * The four characters [short] are the ID of a name, and [full] is the ID of the same person's key. Unlike a new ID
     * this ends no key: they had it before, and 2.4.9 phones go on with it.
     */
    fun withLinked(short: String, full: String): GroupState {
        val m = members[short] ?: return this
        if (short !in openShorts || m.idChanges >= MAX_ID_CHANGES) return this
        val own = members[full] ?: GroupMember(m.number, full, by = m.by)
        return copy(members = members + (short to m.copy(id = full, idChanges = m.idChanges + 1)) + (full to own))
    }

    // --- Keys -------------------------------------------------------------------------------------

    /**
     * Names everyone who is out and every ID that was replaced: all who can have a key and should not. With the ID in
     * use, because that one is out too, also where it is listed as somebody else. Linked four characters count only
     * if the person they stand for is not in.
     */
    val outs: String by lazy {
        val gone = members.toSortedMap()
            .filter { (first, m) -> !m.isIn || (m.idChanges > 0 && !(first.length == 4 && isIn(if (isLinked(first, m)) m.id else first))) }
            .map { (first, m) -> first + (if (m.isIn) "" else ":${m.number}") + (if (m.idChanges == 0) "" else ">${m.id}@${m.idChanges}") }
        if (gone.isEmpty()) "" else MessageDigest.getInstance("SHA-256").digest(gone.joinToString(",").toByteArray())
            .take(12).joinToString("") { "%02x".format(it) }
    }

    /** A key counts only while nobody has gone out since it was made. */
    fun isLive(key: GroupKey) = key.outs == outs

    val key: GroupKey? by lazy { keys.filter { isLive(it) }.maxOrNull() }

    private fun withKey(key: GroupKey): GroupState {
        val same = keys.firstOrNull { it.text == key.text }
        // One that somebody who is out has does not count again, whoever says so. Number 0: from a code or from 2.4.9,
        // where nothing said who was out.
        if (same != null && same.number > 0 && same.outs != key.outs) return this
        val all = keys.filterNot { it.text == key.text } + key.copy(number = maxOf(key.number, same?.number ?: 0))
        return copy(
            keys = all.sortedWith(compareByDescending<GroupKey> { isLive(it) }.then(compareByDescending { it })).take(MAX_KEYS_KEPT)
        )
    }

    /** [key] as it was given with a table that has the same people out. */
    fun withGivenKey(text: String, number: Int, maker: String): GroupState = copy(keys = listOf(GroupKey(text, number, outs, maker)))

    /** With [text] as the new key for all who are in. Null if no key can come after the one in use. */
    fun withNewKey(text: String, maker: String): GroupState? {
        // Also after the keys that no longer count, unless somebody made their number very high.
        val last = maxOf(key?.number ?: 0, keys.map { it.number }.filter { it < MAX_KEY_NUMBER / 2 }.maxOrNull() ?: 0)
        return if (last >= MAX_KEY_NUMBER) null else withKey(GroupKey(text, last + 1, outs, maker))
    }

    // --- Merging ----------------------------------------------------------------------------------

    /** Every full ID of the person who uses [id]. */
    private fun idsOf(id: String): Set<String> = members.filter { (first, m) -> first == id || m.id == id }
        .flatMap { listOf(it.key, it.value.id) }.toSet() + id

    /** All that can name this phone, [self], in a claim: also [alsoSelf], and the four characters of each. */
    private fun ownIds(self: String, alsoSelf: Collection<String>): Set<String> =
        (idsOf(self) + alsoSelf).flatMap { listOf(it, it.takeLast(4)) }.toSet()

    /** True if this packet of another phone says that this phone gave [first] the number that [after] has, and [after] does not. */
    fun claimsFalsely(self: String, alsoSelf: Collection<String>, first: String, after: GroupState): Boolean {
        val own = after.ownIds(self, alsoSelf)
        val claim = members[first] ?: return false
        val now = after.members[first] ?: return false
        return claim.number == now.number && claim.by in own && now.by !in own
    }

    /** True if this packet says that this phone made [key], and [before] does not have it. */
    fun claimsKeyFalsely(self: String, alsoSelf: Collection<String>, key: GroupKey, before: GroupState) =
        key.maker in ownIds(self, alsoSelf) && keys.any { it.text == key.text } && before.keys.none { it.text == key.text }

    /**
     * This state, merged from [known] and a packet, without the claims in it that this phone, [self], gave a number.
     * Only what [known] has from this phone itself stays: otherwise it would pass on what others say about it.
     * [GroupMember.by] never decides who is in, so phones that differ in it still have the same group.
     */
    fun withoutClaimsAbout(self: String, known: GroupState, alsoSelf: Collection<String> = emptyList()): GroupState {
        val own = ownIds(self, alsoSelf)
        // What this phone did itself always has its full ID.
        val ownBefore = known.idsOf(self)
        return copy(members = members.mapValues { (first, m) ->
            val before = known.members[first]?.takeIf { it.number == m.number }?.by.orEmpty()
            if (m.by !in own) m else m.copy(by = if (before in own && before !in ownBefore) "" else before)
        })
    }

    /**
     * This state after a packet of [sender] with [other]. Nobody becomes a member through their own packet: about
     * themselves it can only say that they left. An empty [sender] is this phone itself.
     */
    fun merged(other: GroupState, sender: String): GroupState {
        val all = members.toMutableMap()
        for ((first, theirs) in other.members.toSortedMap()) {
            if (theirs.number !in 1..MAX_MEMBER_NUMBER || theirs.idChanges > MAX_ID_CHANGES) continue
            val mine = members[first]
            if (mine == null && all.size >= MAX_MEMBERS_KEPT) continue
            var taken = theirs
            if (sender.isNotEmpty() && (first == sender || theirs.id == sender || mine?.id == sender)) {
                if (mine != null) {
                    if (theirs.id == sender) taken = taken.copy(id = mine.id, idChanges = mine.idChanges)
                    if (theirs.isIn) taken = taken.copy(number = mine.number, by = mine.by)
                } else if (theirs.id != sender || !isIn(sender)) continue
                // Otherwise they are in already, as somebody else as well. A removal of either entry ends both (outIds).
            }
            all[first] = mine?.merged(taken) ?: taken
        }
        val isTheirName = compareValuesBy(other, this, { it.nameNumber }, { it.name }) > 0 && other.name.isNotBlank()
        val next = copy(
            members = all, name = if (isTheirName) other.name else name,
            nameNumber = if (isTheirName) other.nameNumber else nameNumber
        )
        // A key made without knowing of someone who is out, or by someone who is out now, is not taken.
        if (other.outs != next.outs || (sender.isNotEmpty() && !next.isIn(sender))) return next
        return other.keys.filter { other.isLive(it) && it.number in 0..MAX_KEY_NUMBER }.fold(next) { state, key -> state.withKey(key) }
    }

    /** True if [other] lacks something of this one. */
    fun isAheadOf(other: GroupState): Boolean {
        val isNewerMember = members.any { (first, mine) ->
            val theirs = other.members[first] ?: return@any true
            mine.number > theirs.number || mine.idChanges > theirs.idChanges
        }
        val current = key
        return isNewerMember || nameNumber > other.nameNumber ||
            (current != null && other.keys.none { it.text == current.text || it > current })
    }

    /** What someone who is out may hear: that they are out, and nothing else about the group. Null for anyone else. */
    fun goodbyeTo(id: String): GroupState? {
        if (isIn(id)) return null
        val entries = members.filter { (first, m) -> !m.isIn && (first == id || m.id == id) }
        return if (entries.isEmpty()) null else GroupState(entries.mapValues { it.value.copy(by = "") })
    }

    // --- Text ------------------------------------------------------------------------------------

    /** `ID[:number][/position of who gave it][>ID now@changes]`, in the order of the IDs. The number 1 is left out. */
    fun membersText(): String {
        val sorted = members.toSortedMap()
        val firsts = sorted.keys.toList()
        return sorted.entries.joinToString(",") { (first, m) ->
            val by = if (m.by.isEmpty()) -1 else
                firsts.indexOf(m.by).takeIf { it >= 0 } ?: firsts.indexOfFirst { sorted.getValue(it).id == m.by }
            first + (if (m.number == 1) "" else ":${m.number}") + (if (by < 0) "" else "/$by") +
                (if (m.idChanges == 0) "" else ">${m.id}@${m.idChanges}")
        }
    }

    fun toJson(): JSONObject = JSONObject()
        .put("members", membersText()).put("name", name).put("nameNumber", nameNumber)
        .put("keys", JSONArray(keys.map {
            JSONObject().put("key", it.text).put("number", it.number).put("maker", it.maker).put("outs", it.outs)
        }))

    companion object {
        private val MEMBER = Regex("([0-9A-F]{4}|[0-9A-F]{16})(?::(\\d{1,9}))?(?:/(\\d{1,4}))?(?:>([0-9A-F]{16})@(\\d{1,9}))?")

        /** The members in [text], or null if it is not in the form of [membersText]. */
        fun membersOf(text: String): Map<String, GroupMember>? {
            if (text.isEmpty()) return emptyMap()
            val parts = text.split(",").map { MEMBER.matchEntire(it)?.groupValues ?: return null }
            val firsts = parts.map { it[1] }
            if (firsts.toSet().size != firsts.size) return null
            val ids = parts.map { it[4].ifEmpty { it[1] } }
            return parts.indices.associate { i ->
                val p = parts[i]
                firsts[i] to GroupMember(
                    p[2].ifEmpty { "1" }.toInt(), ids[i], p[5].ifEmpty { "0" }.toInt(),
                    p[3].toIntOrNull()?.let { ids.getOrNull(it) }.orEmpty()
                )
            }
        }

        /** A group with [ids] in it. [key] is empty if this phone does not have it. */
        fun of(ids: Collection<String>, key: String, name: String, nameNumber: Int = 0, keyNumber: Int = 0, maker: String = "") =
            GroupState(
                ids.distinct().associateWith { GroupMember(1, it) },
                if (key.isBlank()) emptyList() else listOf(GroupKey(key, keyNumber, "", maker)),
                name, nameNumber
            )

        fun fromJson(text: String): GroupState? {
            val o = jsonOrNull(text) ?: return null
            val members = membersOf(o.optString("members"))?.takeIf { it.isNotEmpty() } ?: return null
            val keys = o.optJSONArray("keys") ?: JSONArray()
            return GroupState(
                members,
                (0 until keys.length()).mapNotNull { keys.optJSONObject(it) }.map { k ->
                    GroupKey(k.optString("key"), k.optInt("number"), k.optString("outs"), k.optString("maker"))
                },
                o.optString("name"), o.optInt("nameNumber")
            )
        }
    }
}
