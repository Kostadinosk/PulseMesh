// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel

import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.model.MeshPacket
import com.kostadinosk.pulsemesh.model.PacketType
import com.kostadinosk.pulsemesh.util.AppStrings
import com.kostadinosk.pulsemesh.util.OMITTED_MEDIA
import com.kostadinosk.pulsemesh.util.encodeReactionsJson
import com.kostadinosk.pulsemesh.util.parseReactionsJson
import java.security.MessageDigest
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
            val isLargeMedia = packet.isLargeMedia()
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

/**
 * An account backup that was read. [threads]: the entries of each chat, without those whose time is over.
 * [mediaHashes]: of the photos and recordings that a backup file keeps apart from their messages, see [mediaKey].
 */
internal class SavedAccount(
    val root: JSONObject,
    val threads: Map<String, List<MeshPacket>>,
    val mediaHashes: Map<String, String> = emptyMap()
) {
    fun entries(threadId: String): List<MeshPacket> = threads[threadId].orEmpty()

    companion object {
        fun parse(json: String): SavedAccount {
            val root = JSONObject(json)
            val saved = root.optJSONObject("threads") ?: JSONObject()
            val now = System.currentTimeMillis()
            return SavedAccount(root, saved.keys().asSequence().associateWith { threadId ->
                val entries = saved.optJSONArray(threadId) ?: JSONArray()
                (0 until entries.length()).mapNotNull { entries.optJSONObject(it) }.map { backupEntry(it) }.filterNot { it.isOver(now) }
            })
        }
    }
}

internal fun mediaKey(threadId: String, id: String) = "$threadId\n$id"

internal fun mediaHash(content: String): String =
    MessageDigest.getInstance("SHA-256").digest(content.toByteArray()).joinToString("") { "%02x".format(it) }

internal fun MeshPacket.isOver(now: Long) = expiresAtMs in 1..now

internal fun MeshPacket.isLargeMedia() = content.length > LARGE_MEDIA_CHARS && isInlineMedia(content)

internal fun isInlineMedia(content: String) = LARGE_MEDIA.any { content.startsWith(it) }

/** [isFull]: also what the relay backup leaves out to save room. */
internal fun backupEntryJson(pkt: MeshPacket, isFull: Boolean = false) = JSONObject().apply {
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
    if (!isFull) return@apply
    put("deliveryStatus", pkt.deliveryStatus)
    put("maxHops", pkt.maxHops)
    if (pkt.replyToId.isNotEmpty()) put("replyToId", pkt.replyToId)
    if (pkt.replyToSender.isNotEmpty()) put("replyToSender", pkt.replyToSender)
    if (pkt.replyToPreview.isNotEmpty()) put("replyToPreview", pkt.replyToPreview)
    if (pkt.attachmentName.isNotEmpty()) put("attachmentName", pkt.attachmentName)
    if (pkt.attachmentMime.isNotEmpty()) put("attachmentMime", pkt.attachmentMime)
    if (pkt.attachmentSizeBytes > 0L) put("attachmentSizeBytes", pkt.attachmentSizeBytes)
    if (pkt.voiceDurationMs > 0L) put("voiceDurationMs", pkt.voiceDurationMs)
}

/** Reads what [backupEntryJson] wrote, also from older versions. A path in it would mean nothing on this phone. */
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
    reactions = parseReactionsJson(item.optJSONObject("reactions")?.toString().orEmpty()),
    deliveryStatus = item.optString("deliveryStatus").ifBlank { if (item.optBoolean("isDelivered", false)) "DELIVERED" else "SENT" },
    maxHops = item.optInt("maxHops", 5),
    replyToId = item.optString("replyToId", ""),
    replyToSender = item.optString("replyToSender", ""),
    replyToPreview = item.optString("replyToPreview", ""),
    attachmentName = item.optString("attachmentName", ""),
    attachmentMime = item.optString("attachmentMime", ""),
    attachmentSizeBytes = item.optLong("attachmentSizeBytes", 0L),
    voiceDurationMs = item.optLong("voiceDurationMs", 0L)
)
