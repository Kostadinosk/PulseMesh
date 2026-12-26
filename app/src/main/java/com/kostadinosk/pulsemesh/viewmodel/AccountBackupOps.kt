// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel

import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.model.MeshPacket
import com.kostadinosk.pulsemesh.model.PacketType
import com.kostadinosk.pulsemesh.service.PeerKeyPolicy
import com.kostadinosk.pulsemesh.util.AppStrings
import com.kostadinosk.pulsemesh.util.OMITTED_MEDIA
import com.kostadinosk.pulsemesh.util.encodeReactionsJson
import com.kostadinosk.pulsemesh.util.parseReactionsJson
import java.util.PriorityQueue
import org.json.JSONArray
import org.json.JSONObject

/** The relay refuses a longer encrypted backup. */
private const val MAX_RELAY_BACKUP_CHARS = 524_288

/** An encrypted backup of at least this size is full enough. */
private const val FULL_BACKUP_CHARS = 420_000
private const val TARGET_BACKUP_CHARS = 470_000
private const val MIN_SNAPSHOT_CHARS = 50_000
private const val MAX_SNAPSHOT_CHARS = 3_000_000
private const val MAX_REFILLS = 2

/** A longer entry waits until the shorter ones of all chats have their place. */
private const val LONG_ENTRY_CHARS = 4_000
private const val LARGE_MEDIA_CHARS = 16_000
private val LARGE_MEDIA = listOf("[[PM_IMAGE]]:", "[[PM_IMG]]:", "[[PM_AUDIO]]:", "[[PM_VOICEDROP]]:", "[[PM_VOICENOTE]]:")

/** What is on this phone but not in [json]: [leftOut] messages, and the media of [mediaLeftOut] others. */
internal class AccountSnapshot(val json: String, val leftOut: Int, val mediaLeftOut: Int)

/**
 * The encrypted backup, small enough for the relay, and what is in it. How much smaller the text gets depends on what
 * is in it, so the first size is a guess: if it gets too long, less is taken, and if much room is left, more. The size
 * that worked is where the next backup starts, because reading long chats again is slow.
 */
internal fun MeshViewModel.encryptedAccountBackup(maxJsonChars: Int): Pair<String, AccountSnapshot> {
    var maxChars = maxOf(maxJsonChars, lastBackupChars)
    var best: Pair<String, AccountSnapshot>? = null
    var refills = 0
    while (true) {
        val snapshot = buildAccountSnapshot(maxChars)
        val blob = TacticalE2eeManager.encryptAccountBackup(snapshot.json, prefs.ecPrivateKey, prefs.accountSaltHex)
        val fits = blob.length <= MAX_RELAY_BACKUP_CHARS
        if (!fits && best == null) {
            maxChars /= 2
            if (maxChars < MIN_SNAPSHOT_CHARS) return blob to snapshot
            continue
        }
        if (fits && blob.length >= (best?.first?.length ?: 0)) {
            best = blob to snapshot
            lastBackupChars = maxChars
        }
        val isComplete = snapshot.leftOut == 0 && snapshot.mediaLeftOut == 0
        if (blob.isEmpty() || isComplete || blob.length in FULL_BACKUP_CHARS..MAX_RELAY_BACKUP_CHARS || refills++ == MAX_REFILLS) return best!!
        val next = (snapshot.json.length.toLong() * TARGET_BACKUP_CHARS / blob.length).coerceAtMost(MAX_SNAPSHOT_CHARS.toLong()).toInt()
        if (next == maxChars) return best!!
        maxChars = next
    }
}

internal fun backupStatus(lang: String, leftOut: Int, mediaLeftOut: Int): String {
    if (leftOut == 0 && mediaLeftOut == 0) {
        return AppStrings.tr(lang, "Encrypted device sync up to date", "Το κρυπτογραφημένο αντίγραφο είναι ενημερωμένο")
    }
    val missing = listOfNotNull(
        AppStrings.tr(lang, "messages, mostly old or public ($leftOut)", "μηνύματα, κυρίως παλιά ή δημόσια ($leftOut)").takeIf { leftOut > 0 },
        AppStrings.tr(lang, "photos and voice notes ($mediaLeftOut)", "φωτογραφίες και φωνητικά μηνύματα ($mediaLeftOut)").takeIf { mediaLeftOut > 0 }
    ).joinToString(", ")
    return AppStrings.tr(
        lang,
        "Backup saved, but it is full. Only on this phone: $missing.",
        "Το αντίγραφο αποθηκεύτηκε, αλλά είναι γεμάτο. Μόνο σε αυτό το τηλέφωνο: $missing."
    )
}

/** The chats for a backup. */
internal class BackupThreads(val json: JSONObject, val leftOut: Int, val mediaLeftOut: Int)

/** Messages of one chat, from new to old, and how many characters of the backup they have. */
private class BackupQueue(val saved: JSONArray, val entries: Iterator<MeshPacket>) {
    var used = 0
    val long = mutableListOf<MeshPacket>()
    var longChars = 0
}

/**
 * The chats for a backup of at most [maxChars] characters. The next message is always from the chat that has the
 * fewest characters so far, so neither many messages nor long ones push out another chat. What others wrote in public
 * channels comes after everything else, because anyone can fill those. Large media is added only if all messages fit.
 */
internal fun MeshViewModel.threadsForBackup(maxChars: Int): BackupThreads {
    persistentChatManager.pruneExpiredPackets()
    val total = persistentChatManager.countAll()
    val threads = JSONObject()
    val media = mutableListOf<Pair<JSONObject, String>>()
    var mediaChars = 0
    var mediaLeftOut = 0
    var room = maxChars
    var included = 0

    fun fill(queues: List<BackupQueue>, isLongTurn: Boolean) {
        val open = PriorityQueue<BackupQueue>(compareBy { it.used })
        open += queues
        while (open.isNotEmpty()) {
            val queue = open.poll()!!
            if (!queue.entries.hasNext()) continue
            val packet = queue.entries.next()
            val isLargeMedia = packet.content.length > LARGE_MEDIA_CHARS && LARGE_MEDIA.any { packet.content.startsWith(it) }
            val entry = backupEntryJson(if (isLargeMedia) packet.copy(content = OMITTED_MEDIA) else packet)
            val size = entry.toString().length + 1
            if (size > LONG_ENTRY_CHARS && !isLongTurn) {
                if (queue.longChars + size <= room) {
                    queue.long += packet
                    queue.longChars += size
                }
                open += queue
                continue
            }
            if (size > room) continue
            room -= size
            queue.used += size
            included++
            queue.saved.put(entry)
            if (isLargeMedia) {
                mediaLeftOut++
                if (mediaChars + packet.content.length <= room) {
                    media += entry to packet.content
                    mediaChars += packet.content.length
                }
            }
            open += queue
        }
    }

    fun fillAll(queues: List<BackupQueue>) {
        fill(queues, isLongTurn = false)
        fill(queues.map { q -> BackupQueue(q.saved, q.long.iterator()).also { it.used = q.used } }, isLongTurn = true)
    }

    val byThread = persistentChatManager.getAllThreadIds().associateWith { threadId ->
        room -= JSONObject.quote(threadId).length + 4
        JSONArray().also { threads.put(threadId, it) }
    }
    val (public, private) = byThread.entries.partition { it.key.startsWith("channel_") }
    fun queue(chat: Map.Entry<String, JSONArray>, isIncoming: Boolean? = null) =
        BackupQueue(chat.value, persistentChatManager.newestFirst(chat.key, isIncoming).iterator())
    fillAll(private.map { queue(it) } + public.map { queue(it, isIncoming = false) })
    fillAll(public.map { queue(it, isIncoming = true) })

    val leftOut = (total - included).coerceAtLeast(0)
    if (leftOut == 0) {
        for ((entry, content) in media) {
            val size = JSONObject.quote(content).length
            if (size > room) continue
            room -= size
            entry.put("content", content)
            mediaLeftOut--
        }
    }
    return BackupThreads(threads, leftOut, mediaLeftOut)
}

/** The entries of a chat in a backup, without those whose time is over. */
internal fun entriesInBackup(root: JSONObject, threadId: String): List<MeshPacket> {
    val saved = root.optJSONObject("threads")?.optJSONArray(threadId) ?: return emptyList()
    val now = System.currentTimeMillis()
    return (0 until saved.length()).mapNotNull { saved.optJSONObject(it) }.map { backupEntry(it) }
        .filter { it.expiresAtMs <= 0L || it.expiresAtMs > now }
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
    if (pkt.expiresAtMs > 0L) put("expiresAtMs", pkt.expiresAtMs)
    if (pkt.editedAtMs > 0L) put("editedAtMs", pkt.editedAtMs)
    if (pkt.isUnsent) put("isUnsent", true)
    if (pkt.isPinned) put("isPinned", true)
    if (pkt.reactions.isNotEmpty()) put("reactions", JSONObject(encodeReactionsJson(pkt.reactions)))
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
    ackedByCallsign = item.optString("ackedByCallsign", ""),
    expiresAtMs = item.optLong("expiresAtMs", 0L),
    editedAtMs = item.optLong("editedAtMs", 0L),
    isUnsent = item.optBoolean("isUnsent", false),
    isPinned = item.optBoolean("isPinned", false),
    reactions = parseReactionsJson(item.optJSONObject("reactions")?.toString().orEmpty())
)

/** True if a sender's name holds exactly this @username, not a longer one. */
internal fun namesAccount(callsign: String, username: String): Boolean = username.isNotBlank() &&
    Regex("(?<![\\p{L}\\p{N}_-])@" + Regex.escape(username) + "(?![\\p{L}\\p{N}_-])", RegexOption.IGNORE_CASE).containsMatchIn(callsign)

/**
 * Deletes what an account wrote or received. [isOwn]: it is the account of this phone. Then its direct and group chats
 * go too, and what it wrote under an earlier ID, but not what is known to be from another account used here.
 */
internal fun MeshViewModel.deleteMessagesOfAccount(username: String, nodeId: String, isOwn: Boolean = false): Int {
    val name = TacticalE2eeManager.normalizeUsername(username)
    fun full(id: String) = PeerKeyPolicy.idHex(fullIdOf(id))
    val target = if (nodeId.isBlank()) "" else full(nodeId)
    fun isTarget(id: String) = target.isNotEmpty() && id.isNotBlank() && full(id) == target
    val otherAccounts = if (!isOwn) emptySet() else prefs.getAllKnownUsernameClaims()
        .filter { it.nodeId.isNotBlank() && TacticalE2eeManager.normalizeUsername(it.username) != name }
        .map { full(it.nodeId) }.toSet() - target - full(prefs.nodeId)
    return persistentChatManager.deleteWhere { row ->
        val isPublic = row.threadId.startsWith("channel_")
        val ownId = if (row.isIncoming) row.destId else row.sourceId
        val isOfOwnAccount = isOwn && (!row.isIncoming || !isPublic) && full(ownId) !in otherAccounts
        isOfOwnAccount || isTarget(row.sourceId) || isTarget(row.destId) || namesAccount(row.sourceCallsign, name) ||
            (row.threadId.startsWith("dm_") && isTarget(row.threadId.removePrefix("dm_")))
    }
}
