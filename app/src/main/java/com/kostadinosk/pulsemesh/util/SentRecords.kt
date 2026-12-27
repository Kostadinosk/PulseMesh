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

    /** A record is "<order>|<value>". */
    private fun read(key: String): String? = prefs.getString(key, null)?.substringAfter('|')

    private fun write(key: String, value: String) {
        val all = prefs.all
        val editor = prefs.edit()
        val order = (prefs.getLong(ORDER, 0L) + 1).also { editor.putLong(ORDER, it) }
        if (key !in all && all.size > MAX_RECORDS) {
            all.entries.filter { it.value is String }
                .sortedBy { (it.value as String).substringBefore('|').toLongOrNull() ?: 0L }
                .take(DROPPED_AT_ONCE).forEach { editor.remove(it.key) }
        }
        editor.putString(key, "$order|$value").apply()
    }

    @Synchronized
    fun hashesOf(id: String): List<String> = read("h:$id")?.split(',').orEmpty()

    @Synchronized
    fun addHash(id: String, hash: String) {
        val known = hashesOf(id)
        if (hash !in known) write("h:$id", (known + hash).takeLast(MAX_HASHES).joinToString(","))
    }

    /** The members that the message [id] was written for. Null if that was not noted. */
    @Synchronized
    fun writtenFor(id: String): Set<String>? = read("w:$id")?.split(',')?.filterTo(HashSet()) { it.isNotEmpty() }

    @Synchronized
    fun noteWrittenFor(id: String, members: Set<String>) = write("w:$id", members.joinToString(","))

    @Synchronized
    fun wipe() {
        prefs.edit().clear().commit()
    }

    private companion object {
        const val ORDER = "order"
    }
}
