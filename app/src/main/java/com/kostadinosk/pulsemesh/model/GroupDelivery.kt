// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.model

import org.json.JSONArray
import org.json.JSONObject

/*
 * Whom a queued group packet still waits for (docs/PROTOCOL.md section 9.3). A member is written as
 * "<first ID>:<number>" of the group's table, so that who was removed and added again counts as someone who came later.
 */
data class Waiting(
    /** The members when the packet was written. */
    val all: Set<String>,
    /** Those of [all] who have not confirmed it with proof. */
    val left: Set<String> = all,
    /** Those of [left] for whom a receipt without proof came. */
    val unproven: Set<String> = emptySet()
) {
    val isDone get() = left.isEmpty()

    /** Everyone who is still waited for has a receipt that nothing proves. */
    val isOnlyUnproven get() = left.isNotEmpty() && unproven.containsAll(left)

    /** Who is not in the group any more is not waited for. */
    fun stillIn(state: GroupState): Waiting = copy(left = left.filterTo(HashSet()) { token ->
        val member = state.members[token.substringBefore(':')]
        member != null && member.number.toString() == token.substringAfter(':') && state.isIn(member.id)
    })

    fun confirmed(who: Set<String>, isProven: Boolean): Waiting =
        if (isProven) copy(left = left - who) else copy(unproven = unproven + who.intersect(left))

    /** Forgets the entries of [members], whom a newer packet is for. */
    fun without(members: Set<String>): Waiting {
        val ids = members.mapTo(HashSet()) { it.substringBefore(':') }
        return copy(left = left.filterTo(HashSet()) { it.substringBefore(':') !in ids })
    }

    /** Somebody is in [state], other than [self], who was not there when the packet was written. */
    fun hasNewcomer(state: GroupState, self: String): Boolean =
        state.inIds.filter { it != self }.any { id -> membersOf(state, id).none { it in all } }

    fun toJson(): JSONObject = JSONObject()
        .put("all", JSONArray(all)).put("left", JSONArray(left)).put("plain", JSONArray(unproven))

    companion object {
        /** The entries of the members who are in and have the ID [id]. */
        fun membersOf(state: GroupState, id: String): Set<String> = state.members
            .filter { (first, m) -> (first == id || m.id == id) && state.isIn(m.id) }
            .mapTo(HashSet()) { (first, m) -> "$first:${m.number}" }

        fun fromJson(o: JSONObject?): Waiting? {
            if (o == null) return null
            fun set(name: String) = o.optJSONArray(name)?.let { a -> (0 until a.length()).mapTo(HashSet()) { a.getString(it) } }
                ?: HashSet<String>()
            return Waiting(set("all"), set("left"), set("plain"))
        }
    }
}
