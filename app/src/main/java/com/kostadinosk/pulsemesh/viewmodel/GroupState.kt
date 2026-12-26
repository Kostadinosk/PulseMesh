// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel

import android.util.Base64
import com.kostadinosk.pulsemesh.model.GroupRemoval
import java.security.MessageDigest

/*
 * The order of changes to a group (docs/PROTOCOL.md section 10.3). Every state has a number that rises by one with
 * each change, the marks of the states before it, and the members it dropped. From two states, every phone comes to
 * the same answer about which one holds.
 */

/** A number that rises by more than this at once is refused. */
internal const val MAX_VERSION_JUMP = 1000L
/** The highest number with which a group can be new to a phone. */
internal const val MAX_FIRST_VERSION = 1_000_000L
private const val MAX_HISTORY = 12
private const val MAX_REMOVALS = 50

internal fun sha256Hex(bytes: ByteArray) =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

/** Names the state that a change made: each change has a new key. */
internal fun keyMark(groupKey: String): String =
    runCatching { sha256Hex(Base64.decode(groupKey, Base64.DEFAULT)).take(12) }.getOrDefault("")

/** Names the state after a member left, which keeps the key. The same on every phone that heard them. */
internal fun leaveMark(groupKey: String, leaver: String): String =
    sha256Hex("leave|${keyMark(groupKey)}|$leaver".toByteArray()).take(12)

/** A member is listed by 16 hex characters, or by the last 4 if nobody is proven for them. */
internal fun sameMember(a: String, b: String) = a.endsWith(b) || b.endsWith(a)

internal data class GroupState(
    val members: List<String>,
    val version: Long,
    /** The number of the state this one was made from. */
    val base: Long,
    val mark: String,
    /** Newest first. */
    val history: List<String>,
    val removed: List<GroupRemoval>
) {
    fun has(member: String) = members.any { sameMember(it, member) }

    fun names(member: String) = removed.any { sameMember(it.id, member) }

    /** True if this state was made knowing the state [mark] with the number [number]. */
    fun knows(number: Long, mark: String): Boolean =
        mark == this.mark || (number <= base && (mark in history || number <= base - history.size))

    /** Its members whom [other] dropped, in a way this state does not know of. */
    fun bringsBack(other: GroupState): List<String> = members.filter { member ->
        other.removed.any { sameMember(it.id, member) && !knows(it.version, it.mark) }
    }

    /** True if it lacks a member of [other] without saying that it dropped them. */
    fun dropsUnnamed(other: GroupState) = other.members.any { !has(it) && !names(it) }

    /** The same answer on every phone, in either order. */
    fun beats(other: GroupState): Boolean {
        val isStale = bringsBack(other).isNotEmpty()
        return when {
            isStale != other.bringsBack(this).isNotEmpty() -> !isStale
            version != other.version -> version > other.version
            else -> mark > other.mark
        }
    }
}

internal enum class Verdict {
    SAME, ADOPT,
    /** The sender is behind, and is sent what this phone has. */
    ANSWER,
    /** Not taken and not answered. */
    HOLD
}

internal fun judge(incoming: GroupState, current: GroupState): Verdict = when {
    incoming.mark == current.mark -> Verdict.SAME
    incoming.version - current.version > MAX_VERSION_JUMP -> Verdict.HOLD
    current.mark in incoming.history ->
        if (incoming.bringsBack(current).isEmpty()) Verdict.ADOPT else Verdict.ANSWER
    incoming.mark in current.history || !incoming.beats(current) -> Verdict.ANSWER
    incoming.bringsBack(current).isNotEmpty() || incoming.dropsUnnamed(current) -> Verdict.HOLD
    else -> Verdict.ADOPT
}

internal fun laterHistory(vararg marks: List<String>): List<String> =
    marks.flatMap { it }.filter { it.isNotBlank() }.distinct().take(MAX_HISTORY)

/** What a state remembers as dropped: what [first] says, then what else is known, and nobody who is a member. */
internal fun keptRemovals(members: List<String>, first: List<GroupRemoval>, other: List<GroupRemoval>): List<GroupRemoval> =
    (first + other.filter { o -> first.none { sameMember(it.id, o.id) } })
        .filter { removal -> members.none { sameMember(it, removal.id) } }
        .sortedBy { it.version }
        .takeLast(MAX_REMOVALS)
