// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel

import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.model.MeshPacket
import com.kostadinosk.pulsemesh.model.PacketType
import com.kostadinosk.pulsemesh.util.OMITTED_MEDIA
import org.json.JSONArray
import org.json.JSONObject

/** The relay refuses a longer encrypted backup. */
private const val MAX_RELAY_BACKUP_CHARS = 524_288
private const val MIN_SNAPSHOT_CHARS = 50_000
private const val LARGE_MEDIA_CHARS = 16_000
private val LARGE_MEDIA = listOf("[[PM_IMAGE]]:", "[[PM_IMG]]:", "[[PM_AUDIO]]:", "[[PM_VOICEDROP]]:", "[[PM_VOICENOTE]]:")

/** [leftOut]: how many messages of this phone are not in [json]. */
internal class AccountSnapshot(val json: String, val leftOut: Int)

/** The encrypted backup, small enough for the relay, and how many messages had to be left out. */
internal fun MeshViewModel.encryptedAccountBackup(maxJsonChars: Int): Pair<String, Int> {
    var maxChars = maxJsonChars
    while (true) {
        val snapshot = buildAccountSnapshot(maxChars)
        val blob = TacticalE2eeManager.encryptAccountBackup(snapshot.json, prefs.ecPrivateKey, prefs.accountSaltHex)
        // How much smaller the text gets depends on the language.
        maxChars /= 2
        if (blob.length <= MAX_RELAY_BACKUP_CHARS || maxChars < MIN_SNAPSHOT_CHARS) return blob to snapshot.leftOut
    }
}

internal fun backupStatus(leftOut: Int): String = if (leftOut == 0) {
    "Encrypted device sync up to date"
} else {
    "Backup saved, but it is full: $leftOut messages, mostly the oldest, are only on this phone."
}

/**
 * The chats for a backup of at most [maxChars] characters, and the number of messages that did not fit. Every chat
 * gives its newest message, then its second newest, and so on: a busy chat does not push out a quiet one. Very long
 * messages come last, so that one does not take the place of many. Large media is added only if all messages fit.
 */
internal fun MeshViewModel.threadsForBackup(maxChars: Int): Pair<JSONObject, Int> {
    persistentChatManager.pruneExpiredPackets()
    val total = persistentChatManager.countAll()
    val threads = JSONObject()
    val withoutMedia = mutableListOf<Pair<JSONObject, String>>()
    val veryLong = mutableListOf<Pair<JSONArray, JSONObject>>()
    var room = maxChars
    var included = 0
    val open = persistentChatManager.getAllThreadIds().map { threadId ->
        room -= JSONObject.quote(threadId).length + 4
        JSONArray().also { threads.put(threadId, it) } to persistentChatManager.newestFirst(threadId).iterator()
    }.toMutableList()
    while (open.isNotEmpty()) {
        open.removeAll { (saved, entries) ->
            if (!entries.hasNext()) return@removeAll true
            val packet = entries.next()
            val isLargeMedia = packet.content.length > LARGE_MEDIA_CHARS && LARGE_MEDIA.any { packet.content.startsWith(it) }
            val entry = backupEntryJson(packet)
            if (isLargeMedia) entry.put("content", OMITTED_MEDIA)
            val size = entry.toString().length + 1
            if (size > maxChars / 8) {
                if (size <= room) veryLong += saved to entry
                return@removeAll false
            }
            if (size > room) return@removeAll true
            room -= size
            included++
            saved.put(entry)
            if (isLargeMedia) withoutMedia += entry to packet.content
            false
        }
    }
    for ((saved, entry) in veryLong) {
        val size = entry.toString().length + 1
        if (size > room) continue
        room -= size
        included++
        saved.put(entry)
    }
    val leftOut = (total - included).coerceAtLeast(0)
    if (leftOut == 0) {
        for ((entry, content) in withoutMedia) {
            val size = JSONObject.quote(content).length
            if (size > room) continue
            room -= size
            entry.put("content", content)
        }
    }
    return threads to leftOut
}

private fun backupEntryJson(pkt: MeshPacket) = JSONObject().apply {
    put("id", pkt.id)
    put("sourceId", pkt.sourceId)
    put("destId", pkt.destId)
    put("sourceCallsign", pkt.sourceCallsign)
    put("type", pkt.type.name)
    put("content", pkt.content)
    put("hops", pkt.hops)
    if (pkt.rssiDbm != null) put("rssiDbm", pkt.rssiDbm)
    put("transport", pkt.transport)
    put("rawHexBadge", pkt.rawHexBadge)
    put("isIncoming", pkt.isIncoming)
    put("timestamp", pkt.timestamp)
    put("isDelivered", pkt.isDelivered)
    if (pkt.ackedByCallsign.isNotBlank()) put("ackedByCallsign", pkt.ackedByCallsign)
}

/** Reads what [backupEntryJson] wrote, also from older versions. */
internal fun backupEntry(item: JSONObject) = MeshPacket(
    id = item.optString("id", "PKT#000"),
    sourceId = item.optString("sourceId", "0x0000"),
    destId = item.optString("destId", "ALL"),
    sourceCallsign = item.optString("sourceCallsign", "Operator"),
    type = runCatching { PacketType.valueOf(item.optString("type", "TEXT")) }.getOrDefault(PacketType.TEXT),
    content = item.optString("content", ""),
    hops = item.optInt("hops", 0),
    rssiDbm = if (item.has("rssiDbm") && !item.isNull("rssiDbm")) item.optInt("rssiDbm") else null,
    transport = item.optString("transport", "HYBRID RELAY"),
    rawHexBadge = item.optString("rawHexBadge", ""),
    isIncoming = item.optBoolean("isIncoming", false),
    timestamp = item.optLong("timestamp", System.currentTimeMillis()),
    isDelivered = item.optBoolean("isDelivered", false),
    ackedByCallsign = item.optString("ackedByCallsign", "")
)
