// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.util

import android.content.Context

private const val MAX_RECORDS = 1_000
private const val DROPPED_AT_ONCE = 100
private const val MAX_HASHES = 16

/**
 * What this phone keeps of the messages it sent, by message ID, after their queued copy is gone: the hashes of the
 * payloads it sent under the ID, which a receipt has to name, and whom a group message was written for. The oldest
 * records go first.
 */
class SentRecords(context: Context) {
    private val prefs = context.getSharedPreferences("pulsemesh_sent_records", Context.MODE_PRIVATE)

    /** A record is "<order>|<group ID, empty for none>|<value>". */
    private fun read(key: String): String? = prefs.getString(key, null)?.substringAfterLast('|')

    private fun write(key: String, value: String, groupId: String) {
        val all = prefs.all
        val editor = prefs.edit()
        val order = (prefs.getLong(ORDER, 0L) + 1).also { editor.putLong(ORDER, it) }
        if (key !in all && all.size > MAX_RECORDS) {
            all.entries.filter { it.value is String }
                .sortedBy { (it.value as String).substringBefore('|').toLongOrNull() ?: 0L }
                .take(DROPPED_AT_ONCE).forEach { editor.remove(it.key) }
        }
        editor.putString(key, "$order|${groupId.replace("|", "")}|$value").apply()
    }

    fun hashesOf(id: String): List<String> = synchronized(LOCK) { read("h:$id")?.split(',').orEmpty() }

    fun addHash(id: String, hash: String, groupId: String = "") = synchronized(LOCK) {
        val known = hashesOf(id)
        if (hash !in known) write("h:$id", (known + hash).takeLast(MAX_HASHES).joinToString(","), groupId)
    }

    /** The members that the message [id] was written for. Null if that was not noted. */
    fun writtenFor(id: String): Set<String>? =
        synchronized(LOCK) { read("w:$id")?.split(',')?.filterTo(HashSet()) { it.isNotEmpty() } }

    fun noteWrittenFor(id: String, members: Set<String>, groupId: String) =
        synchronized(LOCK) { write("w:$id", members.joinToString(","), groupId) }

    /** For messages that are deleted or have expired. */
    fun forget(ids: Collection<String>) = synchronized(LOCK) {
        if (ids.isEmpty()) return@synchronized
        val editor = prefs.edit()
        for (id in ids) editor.remove("h:$id").remove("w:$id")
        editor.apply()
    }

    fun forgetGroup(groupId: String) = synchronized(LOCK) {
        val clean = groupId.replace("|", "")
        if (clean.isEmpty()) return@synchronized
        val editor = prefs.edit()
        prefs.all.filter { (it.value as? String)?.split('|')?.getOrNull(1) == clean }.keys.forEach { editor.remove(it) }
        editor.apply()
    }

    fun wipe() = synchronized(LOCK) {
        prefs.edit().clear().commit()
    }

    private companion object {
        const val ORDER = "order"
        /** More than one instance writes the same file. */
        val LOCK = Any()
    }
}
