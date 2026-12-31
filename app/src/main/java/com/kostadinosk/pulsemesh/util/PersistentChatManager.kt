// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.util

import android.content.Context
import com.kostadinosk.pulsemesh.crypto.KeystoreMasterKeyManager
import com.kostadinosk.pulsemesh.data.db.DatabaseFactory
import com.kostadinosk.pulsemesh.data.db.MessageDao
import com.kostadinosk.pulsemesh.data.db.MessageEntity
import com.kostadinosk.pulsemesh.data.db.MessageHead
import com.kostadinosk.pulsemesh.model.MeshPacket
import com.kostadinosk.pulsemesh.model.PacketType
import com.kostadinosk.pulsemesh.service.OffGridBleMeshEngine
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

private const val MAX_MEMORY_CACHE_PER_THREAD = 200
private const val ROWS_PER_QUERY = 500
private const val PRUNE_MIN_INTERVAL_MS = 1_000L

/** What a backup holds instead of a large photo or recording. */
internal const val OMITTED_MEDIA = "[Media attachment omitted to fit encrypted sync quota]"

/**
 * Room-backed unlimited message repository (`PulseMeshDatabase`: SQLCipher on Full flavor,
 * Keystore AES-256-GCM field encryption on Lite flavor) with FTS search, full messenger
 * metadata (replies, edits, unsend, delivery/read receipts, attachments, voice notes), and
 * one-time verified migration from legacy `chat_history_v7.json`.
 *
 * [memoryCache] holds every chat, but only the newest messages of it. The database holds all: whatever changes,
 * deletes or looks for a message has to ask it too, and the database is never written from memory as a whole.
 */
class PersistentChatManager(context: Context) {

    private val NUMBERS = Regex("""(~\d+)+""")

    private val appContext = context.applicationContext
    private val db = DatabaseFactory.getDatabase(appContext)
    private val messageDao: MessageDao = db.messageDao()
    private val sent = SentRecords(context.applicationContext)
    private val historyFile = File(appContext.filesDir, "chat_history_v7.json")
    private val memoryCache = ConcurrentHashMap<String, MutableList<MeshPacket>>()

    init {
        purgeLegacyVersionFiles()
        migrateLegacyV7JsonIfNeeded()
        loadFromRoom()
    }

    private fun purgeLegacyVersionFiles() {
        runCatching {
            val legacyNames = listOf(
                "chat_history.json",
                "chat_history_v1.json",
                "chat_history_v2.json",
                "chat_history_v3.json",
                "chat_history_v4.json",
                "chat_history_v5.json",
                "chat_history_v6.json"
            )
            for (name in legacyNames) {
                val oldFile = File(appContext.filesDir, name)
                if (oldFile.exists()) oldFile.delete()
            }
        }
    }

    @Synchronized
    private fun migrateLegacyV7JsonIfNeeded() {
        if (!historyFile.exists()) return
        val entitiesToInsert = mutableListOf<MessageEntity>()
        runCatching {
            val jsonStr = historyFile.readText()
            val root = JSONObject(jsonStr)
            val threadsObj = root.optJSONObject("threads") ?: JSONObject()
            val keys = threadsObj.keys()
            while (keys.hasNext()) {
                val threadId = keys.next()
                val array = threadsObj.optJSONArray(threadId) ?: continue
                for (i in 0 until array.length()) {
                    val item = array.getJSONObject(i)
                    val contentStr = item.optString("content", "")
                    val cs = item.optString("sourceCallsign", "Operator")
                    if (isBlockedSystemPayload(contentStr)) continue
                    if (OffGridBleMeshEngine.isBlockedFakeCallsign(cs)) continue
                    val srcId = item.optString("sourceId", "0x0000")
                    val pktId = item.optString("id", "PKT#000")
                    if (srcId == "0x0000" && (pktId == "PKT#001" || pktId == "PKT#002") &&
                        (cs == "Mesh Relay" || cs == "Security Gateway")
                    ) {
                        continue
                    }
                    val parsedReactions = LinkedHashMap<String, List<String>>()
                    item.optJSONObject("reactions")?.let { rObj ->
                        val rKeys = rObj.keys()
                        while (rKeys.hasNext()) {
                            val emoji = rKeys.next()
                            val arr = rObj.optJSONArray(emoji) ?: continue
                            val actors = mutableListOf<String>()
                            for (ri in 0 until arr.length()) {
                                val a = arr.optString(ri)
                                if (a.isNotBlank()) actors.add(a)
                            }
                            if (actors.isNotEmpty()) parsedReactions[emoji] = actors
                        }
                    }
                    val pkt = MeshPacket(
                        id = pktId,
                        sourceId = srcId,
                        destId = item.optString("destId", "ALL"),
                        sourceCallsign = cs,
                        type = runCatching { PacketType.valueOf(item.optString("type", "TEXT")) }.getOrDefault(PacketType.TEXT),
                        content = contentStr,
                        hops = item.optInt("hops", 0),
                        rssiDbm = if (item.has("rssiDbm") && !item.isNull("rssiDbm")) item.optInt("rssiDbm") else null,
                        transport = item.optString("transport", "BLE 1M"),
                        rawHexBadge = item.optString("rawHexBadge", ""),
                        isIncoming = item.optBoolean("isIncoming", false),
                        timestamp = item.optLong("timestamp", System.currentTimeMillis()),
                        isDelivered = item.optBoolean("isDelivered", false),
                        ackedByCallsign = item.optString("ackedByCallsign", ""),
                        expiresAtMs = item.optLong("expiresAtMs", 0L),
                        reactions = parsedReactions,
                        isPinned = item.optBoolean("isPinned", false)
                    )
                    if (messageDao.getOneInThread(threadId, pkt.id) == null) {
                        entitiesToInsert.add(toEntity(threadId, pkt))
                    }
                }
            }
            if (entitiesToInsert.isNotEmpty()) {
                messageDao.upsertAll(entitiesToInsert)
            }
            historyFile.delete()
        }
    }

    @Synchronized
    private fun loadFromRoom() {
        memoryCache.clear()
        val allEntities = messageDao.getAllMessagesDesc()
        val seenIdsByThread = HashMap<String, HashSet<String>>()
        val junkRows = mutableListOf<Long>()
        for (entity in allEntities) {
            val pkt = fromEntity(entity) ?: continue
            if (isJunk(pkt)) {
                junkRows += entity.rowId
                continue
            }
            val list = memoryCache.getOrPut(entity.threadId) { mutableListOf() }
            val seen = seenIdsByThread.getOrPut(entity.threadId) { HashSet() }
            if (list.size < MAX_MEMORY_CACHE_PER_THREAD && seen.add(pkt.id)) {
                list.add(pkt)
            }
        }
        deleteRows(junkRows)
        seedDefaultChannelsIfMissing()
    }

    private fun seedDefaultChannelsIfMissing() {
        if (!memoryCache.containsKey("channel_primary")) {
            memoryCache["channel_primary"] = mutableListOf()
        }
        if (!memoryCache.containsKey("channel_encrypted")) {
            memoryCache["channel_encrypted"] = mutableListOf()
        }
    }

    private fun deleteRows(rowIds: List<Long>) = rowIds.chunked(ROWS_PER_QUERY).forEach { messageDao.deleteRows(it) }

    /** Entries of old bots and signals that are no messages. The user's own name can be any name. */
    private fun isJunk(p: MeshPacket): Boolean =
        isBlockedSystemPayload(p.content) || (p.isIncoming && OffGridBleMeshEngine.isBlockedFakeCallsign(p.sourceCallsign))

    @Synchronized
    fun purgeCachedFakeThreads(): Int {
        var removedCount = 0
        for ((tid, list) in memoryCache) {
            // Older junk can come into view when the newest is gone.
            while (true) {
                val junk = list.filter { isJunk(it) }
                if (junk.isEmpty()) break
                deleteRows(junk.mapNotNull { messageDao.getOneInThread(tid, it.id)?.rowId })
                list.removeAll(junk)
                removedCount += junk.size
                refill(tid)
            }
            if (tid.startsWith("dm_") && list.isEmpty() && messageDao.countInThread(tid) == 0) {
                memoryCache.remove(tid)
                removedCount++
            }
        }
        return removedCount
    }

    /** Brings older messages into memory after some were removed, so that a chat is empty only if nothing is left. */
    private fun refill(threadId: String) {
        val list = memoryCache[threadId] ?: return
        if (list.size >= MAX_MEMORY_CACHE_PER_THREAD) return
        val ids = list.mapTo(HashSet()) { it.id }
        val older = messageDao.getThreadMessagesPaged(threadId, MAX_MEMORY_CACHE_PER_THREAD, 0)
            .filter { it.id !in ids }.mapNotNull { fromEntity(it) }
        if (older.isEmpty()) return
        list.addAll(older)
        list.sortByDescending { it.timestamp }
        trim(list)
    }

    private fun isBlockedSystemPayload(content: String): Boolean {
        val trimmed = content.trim()
        if (trimmed.startsWith("[[PM_VOICEDROP]]:") ||
            trimmed.startsWith("[[PM_AUDIO]]:") ||
            trimmed.startsWith("[[PM_IMAGE]]:") ||
            trimmed.startsWith("[[PM_IMG]]:") ||
            trimmed.startsWith("[[PM_FILE]]:") ||
            trimmed.startsWith("[[PM_VOICENOTE]]:")
        ) {
            return false
        }
        return trimmed.startsWith("[[PM_") || trimmed.startsWith("__PM_SYS_CALL_")
    }

    @Synchronized
    fun savePacket(threadId: String, packet: MeshPacket) {
        if (isBlockedSystemPayload(packet.content)) return
        val list = memoryCache.getOrPut(threadId) { mutableListOf() }
        if (list.any { it.id == packet.id }) return
        val toSave = withFreeId(threadId, packet) ?: return
        list.add(0, toSave) // newest first in hot cache; unlimited history persisted in Room
        trim(list)
        messageDao.upsert(toEntity(threadId, toSave))
    }

    private fun trim(list: MutableList<MeshPacket>) {
        while (list.size > MAX_MEMORY_CACHE_PER_THREAD) list.removeAt(list.lastIndex)
    }

    /**
     * Senders choose the IDs, so a new message can have the ID of an old one that is only in the database. Then one of
     * them gets another ID: the old one, because receipts are about the new one, unless only the old one is our own.
     * Null if it is the same message again. One that was unsent or edited here is known by its time or its sender.
     */
    private fun withFreeId(threadId: String, packet: MeshPacket): MeshPacket? {
        val row = messageDao.getOneInThread(threadId, packet.id) ?: return packet
        fun isSame(old: MessageEntity): Boolean {
            if (old.isIncoming != packet.isIncoming) return false
            val isChanged = old.isUnsent || old.editedAtMs > 0L
            if (isChanged && (old.timestamp == packet.timestamp || old.sourceId.equals(packet.sourceId, ignoreCase = true))) return true
            return fromEntity(old)?.content == packet.content
        }
        if (isSame(row)) return null
        var freeId = packet.id
        for (n in generateSequence(1) { it + 1 }) {
            freeId = "${packet.id}~$n"
            if (isSame(messageDao.getOneInThread(threadId, freeId) ?: break)) return null
        }
        if (!row.isIncoming && packet.isIncoming) return packet.copy(id = freeId)
        messageDao.upsert(row.copy(id = freeId))
        return packet
    }

    /** Gives the entry [packetId] of [threadId] another ID if [test] is true for it. */
    @Synchronized
    fun moveAside(threadId: String, packetId: String, test: (MeshPacket) -> Boolean) {
        val here = getPacket(threadId, packetId)?.takeIf(test) ?: return
        val row = messageDao.getOneInThread(threadId, packetId) ?: return
        val freeId = generateSequence(1) { it + 1 }.map { "$packetId~$it" }
            .first { messageDao.getOneInThread(threadId, it) == null }
        messageDao.upsert(row.copy(id = freeId))
        memoryCache[threadId]?.let { list ->
            val at = list.indexOfFirst { it.id == packetId }
            if (at >= 0) list[at] = here.copy(id = freeId)
        }
    }

    /** True if the database has the message, also one whose text cannot be read now. */
    @Synchronized
    fun hasRow(threadId: String, packetId: String): Boolean = messageDao.getOneInThread(threadId, packetId) != null

    /** Removes one message of one chat. */
    @Synchronized
    fun deleteOne(threadId: String, id: String) {
        val row = messageDao.getOneInThread(threadId, id) ?: return
        messageDao.deleteRows(listOf(row.rowId))
        if (memoryCache[threadId]?.removeAll { it.id == id } == true) refill(threadId)
    }

    /**
     * "[id]" and every "[id]~n" of the chat, the first one first. There can be gaps between the numbers, and a merge of
     * two chats can number one again ("[id]~n~m").
     */
    @Synchronized
    fun familyOf(threadId: String, id: String): List<MeshPacket> {
        if (id.isBlank()) return emptyList()
        val numbered = messageDao.getIdsLike(threadId, "$id~%")
            .filter { it.startsWith("$id~") && NUMBERS.matches(it.substring(id.length)) }
            .sortedWith(compareBy<String> { it.length }.thenBy { it })
        return (listOf(id) + numbered).mapNotNull { getPacket(threadId, it) }
    }

    /**
     * Changes a message in [threadId], or in every chat that has it. It can be in memory or only in the database.
     * [change] returns null if there is nothing to change.
     */
    private fun changePacket(packetId: String, threadId: String? = null, change: (MeshPacket) -> MeshPacket?): Boolean {
        if (packetId.isBlank()) return false
        val rows = if (threadId == null) messageDao.getByPacketId(packetId) else listOfNotNull(messageDao.getOneInThread(threadId, packetId))
        var changed = false
        for (row in rows) {
            val list = memoryCache[row.threadId]
            val idx = list?.indexOfFirst { it.id == packetId } ?: -1
            val existing = if (list != null && idx >= 0) list[idx] else fromEntity(row) ?: continue
            val next = change(existing) ?: continue
            if (list != null && idx >= 0) list[idx] = next
            messageDao.upsert(toEntity(row.threadId, next).copy(rowId = row.rowId))
            changed = true
        }
        return changed
    }

    /** False also for a text that [savePacket] refuses: an edit can come from anyone, and would hide the message. */
    @Synchronized
    fun editPacketContent(threadId: String, packetId: String, newContent: String, editedAtMs: Long = System.currentTimeMillis()): Boolean =
        !isBlockedSystemPayload(newContent) &&
            changePacket(packetId, threadId) { it.copy(content = newContent, editedAtMs = editedAtMs) }

    /** A received file is complete. An entry that was unsent meanwhile stays without it. */
    @Synchronized
    fun setAttachment(threadId: String, packetId: String, path: String): Boolean =
        changePacket(packetId, threadId) { if (it.isUnsent) null else it.copy(attachmentPath = path) }

    /** A message of one chat, also one that is only in the database. */
    @Synchronized
    fun getPacket(threadId: String, packetId: String): MeshPacket? =
        memoryCache[threadId]?.firstOrNull { it.id == packetId }
            ?: messageDao.getOneInThread(threadId, packetId)?.let { fromEntity(it) }

    /** Files are stored by their content, so two entries can share one. */
    @Synchronized
    fun isAttachmentInUse(path: String): Boolean = messageDao.countWithAttachment(path) > 0

    /** The chats that hold a message of this phone with this ID. */
    @Synchronized
    fun threadsWithOwnMessage(packetId: String): List<String> =
        messageDao.getByPacketId(packetId).filter { !it.isIncoming }.map { it.threadId }

    @Synchronized
    fun unsendPacket(packetId: String, threadId: String? = null): Boolean = changePacket(packetId, threadId) {
        it.copy(isUnsent = true, content = "[Message unsent]", attachmentPath = "", attachmentName = "", attachmentSizeBytes = 0L)
    }

    @Synchronized
    fun markPacketSent(packetId: String): Boolean = changePacket(packetId) {
        if (it.isDelivered || it.deliveryStatus == "SENT" || it.deliveryStatus == "READ") null else it.copy(deliveryStatus = "SENT")
    }

    @Synchronized
    fun markPacketNotSent(packetId: String): Boolean = changePacket(packetId) {
        if (it.isDelivered || it.deliveryStatus == "NOT_SENT" || it.deliveryStatus == "READ") null else it.copy(deliveryStatus = "NOT_SENT")
    }

    /**
     * Another place now holds the message for the recipient (the relay's inbox or a courier phone), but the
     * recipient has not confirmed it yet. Never overrides RECEIVED or READ.
     */
    @Synchronized
    fun markPacketRelayed(packetId: String): Boolean = changePacket(packetId) {
        val status = it.deliveryStatus.trim().uppercase()
        // A relay or courier holds only the message, never the chunks of its file.
        val isSettled = it.isIncoming || it.isDelivered || it.awaitsFileAck ||
            status == "RELAYED" || status == "RECEIVED" || status == "READ"
        if (isSettled) null else it.copy(deliveryStatus = "RELAYED")
    }

    @Synchronized
    fun markPacketDelivered(packetId: String, ackerCallsign: String = "", isFileAck: Boolean = false): Boolean = changePacket(packetId) {
        val isOurs = !it.isIncoming || it.transport == "WEB PORTAL"
        val isNews = !it.isDelivered || (ackerCallsign.isNotBlank() && it.ackedByCallsign.isBlank())
        if (!isOurs || !isNews || (it.awaitsFileAck && !isFileAck)) return@changePacket null
        it.copy(
            isDelivered = true,
            deliveryStatus = if (it.deliveryStatus == "READ") "READ" else "RECEIVED",
            ackedByCallsign = ackerCallsign.ifBlank { it.ackedByCallsign }
        )
    }

    @Synchronized
    fun markPacketRead(packetId: String): Boolean = changePacket(packetId) {
        if (it.deliveryStatus == "READ" || it.awaitsFileAck) null else it.copy(isDelivered = true, deliveryStatus = "READ")
    }

    @Synchronized
    fun updatePacketTransportBadge(threadId: String, packetId: String, transport: String, rawHexBadge: String): Boolean =
        changePacket(packetId, threadId) { it.copy(transport = transport, rawHexBadge = rawHexBadge) }

    /** A line of this phone's own in a chat, whose text and time move with what it reports. */
    @Synchronized
    fun updateNotice(threadId: String, packetId: String, content: String, timestamp: Long, rawHexBadge: String): Boolean =
        changePacket(packetId, threadId) { it.copy(content = content, timestamp = timestamp, rawHexBadge = rawHexBadge) }

    @Synchronized
    fun pruneExpiredPackets(nowMs: Long = System.currentTimeMillis()): Int {
        var removedCount = 0
        sent.forget(messageDao.getOwnExpiredIds(nowMs))
        val dbRemoved = messageDao.deleteExpired(nowMs)
        for ((tid, list) in memoryCache) {
            val before = list.size
            if (list.removeAll { it.expiresAtMs in 1..nowMs }) {
                removedCount += before - list.size
                refill(tid)
            }
        }
        return maxOf(removedCount, dbRemoved)
    }

    /**
     * Moves every message of [fromThread] into [toThread] and removes the old thread. Used when the same person
     * shows up under two node IDs so one chat holds the history. [isMessage]: see [addEntries]. What cannot be
     * decrypted cannot be moved: it stays where it is.
     */
    @Synchronized
    fun mergeThread(fromThread: String, toThread: String, isMessage: (MeshPacket) -> Boolean): Int {
        if (fromThread == toThread || !memoryCache.containsKey(fromThread)) return 0
        val entries = allEntries(fromThread)
        val moved = addEntries(toThread, entries, isMessage)
        val copied = entries.mapTo(HashSet()) { it.id }
        deleteRows(messageDao.getThreadMessagesDesc(fromThread).filter { it.id in copied }.map { it.rowId })
        memoryCache.remove(fromThread)
        return moved
    }

    /** The whole chat. Decrypts what is not in memory, so only for rare actions. */
    @Synchronized
    fun allEntries(threadId: String): List<MeshPacket> {
        val cached = memoryCache[threadId].orEmpty()
        val ids = cached.mapTo(HashSet()) { it.id }
        return cached + messageDao.getThreadMessagesDesc(threadId).filter { it.id !in ids }.mapNotNull { fromEntity(it) }
    }

    /**
     * The whole chat from the newest message to the oldest. What is not in memory is read in steps, when it is asked
     * for. [isIncoming]: only messages from others, or only own ones.
     */
    fun newestFirst(threadId: String, isIncoming: Boolean? = null): Sequence<MeshPacket> = sequence {
        fun isWanted(incoming: Boolean) = isIncoming == null || incoming == isIncoming
        val cached = getPacketsForThread(threadId)
        yieldAll(cached.filter { isWanted(it.isIncoming) })
        val seen = cached.mapTo(HashSet()) { it.id }
        var offset = 0
        while (true) {
            val rows = messageDao.getThreadMessagesPaged(threadId, MAX_MEMORY_CACHE_PER_THREAD, offset)
            for (row in rows) if (isWanted(row.isIncoming) && seen.add(row.id)) fromEntity(row)?.let { yield(it) }
            if (rows.size < MAX_MEMORY_CACHE_PER_THREAD) break
            offset += rows.size
        }
    }

    /** Every chat with messages, also one whose messages cannot be read now. */
    @Synchronized
    fun storedThreadIds(): Set<String> = memoryCache.keys + messageDao.getAllThreadIds()

    /** The ID of every message of a chat. */
    fun idsOf(threadId: String): List<String> = messageDao.getIdsLike(threadId, "%")

    /**
     * Gives a restored message the photo, recording or file that a backup keeps apart from it. [isIt] knows the
     * message, which can have another ID here. False if there is none that lacks it.
     */
    @Synchronized
    fun restoreMedia(threadId: String, id: String, isIt: (MeshPacket) -> Boolean, change: (MeshPacket) -> MeshPacket): Boolean {
        val entry = getPacket(threadId, id)?.takeIf { !it.isUnsent && isIt(it) }
            ?: familyOf(threadId, id).firstOrNull { !it.isUnsent && isIt(it) } ?: return false
        return changePacket(entry.id, threadId, change)
    }

    /** Every ID that this phone wrote messages under. */
    fun ownSourceIds(): List<String> = messageDao.getOwnSourceIds()

    /** How many messages there are in all chats. */
    fun countAll(): Int = messageDao.countAll()

    /**
     * Adds entries of a backup or of another chat. Senders choose the IDs, and the sender of a file also the chat, so
     * an ID that is taken here does not mean that the entry is here. The same entry is kept once. A different one
     * replaces what someone else put here if that is no message ([isMessage]), otherwise both stay and one gets a new
     * ID. An own message keeps its ID, because its receipts name it. Returns how many were added.
     */
    private fun addEntries(threadId: String, entries: List<MeshPacket>, isMessage: (MeshPacket) -> Boolean): Int {
        // Only what has the same ID is read: a long chat with its photos would not fit in memory.
        val cached = memoryCache.getOrPut(threadId) { mutableListOf() }
        val changed = LinkedHashMap<String, MeshPacket>()
        var added = 0
        fun at(id: String): MeshPacket? = changed[id] ?: getPacket(threadId, id)
        fun put(p: MeshPacket) {
            changed[p.id] = p
        }
        fun isKept(here: MeshPacket, p: MeshPacket): Boolean {
            if (here.isIncoming != p.isIncoming || here.timestamp != p.timestamp || (isMessage(p) && !isMessage(here))) return false
            val isChangedLater = (here.editedAtMs > 0L || here.isUnsent) && (!here.isIncoming || isMessage(here))
            return here.content == p.content || isChangedLater || p.content == OMITTED_MEDIA
        }
        for (p in entries) {
            val here = at(p.id)
            if (here != null && isKept(here, p)) continue
            val copies = generateSequence(1) { it + 1 }.map { "${p.id}~$it" }
            if (here != null && copies.map { at(it) }.takeWhile { it != null }.any { isKept(it!!, p) }) continue
            val freeId by lazy(LazyThreadSafetyMode.NONE) { copies.first { at(it) == null } }
            when {
                here == null || (here.isIncoming && !isMessage(here)) -> put(p)
                here.isIncoming && !p.isIncoming -> {
                    put(here.copy(id = freeId))
                    put(p)
                }
                else -> put(p.copy(id = freeId))
            }
            added++
        }
        if (changed.isEmpty()) return 0
        cached.removeAll { it.id in changed }
        cached.addAll(changed.values)
        cached.sortByDescending { it.timestamp }
        trim(cached)
        messageDao.upsertAll(changed.values.map { toEntity(threadId, it) })
        return added
    }

    @Synchronized
    fun deleteThread(threadId: String): Boolean {
        // Only the IDs: a long chat is not decrypted to be deleted.
        sent.forget(messageDao.getOwnIds(threadId))
        return dropThread(threadId)
    }

    private fun dropThread(threadId: String): Boolean {
        val removedMem = memoryCache.remove(threadId) != null
        val removedDb = messageDao.deleteThread(threadId) > 0
        return removedMem || removedDb
    }

    @Synchronized
    fun deletePacketById(packetId: String): Boolean {
        if (packetId.isBlank()) return false
        // The ID of a message of someone else can be the same as one of an own message.
        if (threadsWithOwnMessage(packetId).isNotEmpty()) sent.forget(listOf(packetId))
        var removedMem = false
        val removedDb = messageDao.deleteByPacketId(packetId) > 0
        for ((tid, list) in memoryCache) {
            if (list.removeAll { it.id == packetId }) {
                removedMem = true
                refill(tid)
            }
        }
        return removedMem || removedDb
    }

    /** Deletes the messages for which [test] is true. It does not get the text, which can be encrypted. */
    @Synchronized
    fun deleteWhere(test: (MessageEntity) -> Boolean): Int {
        val rows = messageDao.getAllMessagesDesc().filter(test)
        sent.forget(rows.filter { !it.isIncoming }.map { it.id })
        deleteRows(rows.map { it.rowId })
        for ((tid, removed) in rows.groupBy { it.threadId }) {
            val list = memoryCache[tid] ?: continue
            val ids = removed.mapTo(HashSet()) { it.id }
            list.removeAll { it.id in ids }
            refill(tid)
            if (list.isEmpty() && !tid.startsWith("channel_")) memoryCache.remove(tid)
        }
        return rows.size
    }

    @Synchronized
    fun wipeAllHistoryForDuress() {
        memoryCache.clear()
        runCatching {
            if (historyFile.exists()) historyFile.delete()
        }
        messageDao.deleteAll()
        seedDefaultChannelsIfMissing()
    }

    @Synchronized
    fun getPacketsForThread(threadId: String): List<MeshPacket> {
        pruneExpiredPacketsThrottled()
        return memoryCache[threadId]?.toList() ?: emptyList()
    }

    /** Callsign the other person last used in this thread (never our own "(Self)" name), without copying the list. */
    @Synchronized
    fun getLastPeerCallsign(threadId: String): String? =
        memoryCache[threadId]?.firstOrNull {
            it.isIncoming && it.sourceCallsign.isNotBlank() && !it.sourceCallsign.contains("(Self)", ignoreCase = true)
        }?.sourceCallsign

    /** True if [test] is true for a message of the chat. It does not get the text, which is slow to decrypt. */
    @Synchronized
    fun hasPacket(threadId: String, test: (MeshPacket) -> Boolean): Boolean {
        val cached = memoryCache[threadId] ?: return false
        return cached.any { test(it.copy(content = "", replyToPreview = "")) } ||
            messageDao.getThreadHeads(threadId).any { test(headOf(it)) }
    }

    /** The messages of the whole chat for which [test] is true. Like [hasPacket], [test] does not get the text. */
    @Synchronized
    fun findPackets(threadId: String, test: (MeshPacket) -> Boolean): List<MeshPacket> {
        val cached = memoryCache[threadId].orEmpty()
        val ids = cached.mapTo(HashSet()) { it.id }
        val older = messageDao.getThreadHeads(threadId).filter { it.id !in ids && test(headOf(it)) }
            .mapNotNull { head -> messageDao.getOneInThread(threadId, head.id)?.let { fromEntity(it) } }
        return cached.filter { test(it.copy(content = "", replyToPreview = "")) } + older
    }

    private fun headOf(head: MessageHead) = MeshPacket(
        id = head.id, sourceId = head.sourceId, destId = head.destId, sourceCallsign = head.sourceCallsign,
        type = PacketType.TEXT, content = "", hops = 0, transport = head.transport,
        rawHexBadge = head.rawHexBadge, isIncoming = head.isIncoming
    )

    /** Newest message of a thread without copying the whole list (the chat list needs only this). */
    @Synchronized
    fun getLastPacket(threadId: String): MeshPacket? {
        pruneExpiredPacketsThrottled()
        return memoryCache[threadId]?.firstOrNull()
    }

    @Volatile private var lastPruneAtMs = 0L

    /**
     * Expiry sweep at most once per second. Building the chat list reads every thread, and each
     * read used to scan every cache and run a DELETE on the database.
     */
    private fun pruneExpiredPacketsThrottled() {
        val now = System.currentTimeMillis()
        if (now - lastPruneAtMs < PRUNE_MIN_INTERVAL_MS) return
        lastPruneAtMs = now
        pruneExpiredPackets(now)
    }

    @Synchronized
    fun getPacketsForThreadPaged(threadId: String, limit: Int, offset: Int): List<MeshPacket> {
        pruneExpiredPackets()
        return messageDao.getThreadMessagesPaged(threadId, limit, offset).mapNotNull { fromEntity(it) }
    }

    @Synchronized
    fun getAllThreadIds(): Set<String> {
        return memoryCache.keys.toSet()
    }

    /** Only what is in memory: the newest messages of every chat. See [newestFirst] for all of them. */
    @Synchronized
    fun exportAllThreadsMap(): Map<String, List<MeshPacket>> {
        val out = LinkedHashMap<String, List<MeshPacket>>()
        for ((threadId, list) in memoryCache) {
            out[threadId] = list.toList()
        }
        return out
    }

    /** [isMessage]: see [addEntries]. */
    @Synchronized
    fun importThreadsMap(threads: Map<String, List<MeshPacket>>, isMessage: (threadId: String, MeshPacket) -> Boolean): Int {
        var importedCount = 0
        for ((threadId, incomingList) in threads) {
            if (threadId.isBlank()) continue
            val hasEntries = !memoryCache[threadId].isNullOrEmpty()
            val entries = incomingList.filter { pkt ->
                // Very old versions put example messages with these two IDs into the channels.
                val isExample = !threadId.startsWith("dm_") && (pkt.id == "PKT#001" || pkt.id == "PKT#002") && hasEntries
                !isBlockedSystemPayload(pkt.content) && pkt.id.isNotBlank() && !isExample
            }
            importedCount += addEntries(threadId, entries) { isMessage(threadId, it) }
        }
        return importedCount
    }

    /** For the public channels, where 2.4.9 also sends a reaction that switches. Elsewhere use [setReaction]. */
    @Synchronized
    fun toggleReaction(packetId: String, emoji: String, actorCallsign: String, threadId: String? = null): Boolean {
        if (packetId.isBlank() || emoji.isBlank()) return false
        val cleanActor = actorCallsign.ifBlank { "Peer" }
        return changePacket(packetId, threadId) { p -> p.withReaction(emoji, cleanActor, cleanActor !in p.reactions[emoji].orEmpty()) }
    }

    private fun MeshPacket.withReaction(emoji: String, actor: String, on: Boolean): MeshPacket? {
        val actors = reactions[emoji].orEmpty()
        if (on == (actor in actors)) return null
        val next = if (on) actors + actor else actors - actor
        return copy(reactions = if (next.isEmpty()) reactions - emoji else reactions + (emoji to next))
    }

    @Synchronized
    fun setReaction(threadId: String, packetId: String, emoji: String, actor: String, on: Boolean): Boolean {
        if (packetId.isBlank() || emoji.isBlank()) return false
        return changePacket(packetId, threadId) { it.withReaction(emoji, actor.ifBlank { "Peer" }, on) }
    }

    @Synchronized
    fun togglePin(threadId: String, packetId: String): Boolean =
        changePacket(packetId, threadId) { it.copy(isPinned = !it.isPinned) }

    @Synchronized
    fun searchPackets(query: String, threadIdFilter: String? = null): List<Pair<String, MeshPacket>> {
        val q = query.trim()
        if (q.isBlank()) return emptyList()

        // Use native SQLite FTS when SQLCipher covers full database encryption; use decrypted fallback on field-encrypted Lite
        if (!DatabaseFactory.requiresFieldEncryption()) {
            val sanitized = q.replace("\"", " ").trim()
            if (sanitized.isNotEmpty()) {
                val ftsRes = runCatching {
                    val ftsQuery = sanitized.split(Regex("\\s+")).filter { it.isNotBlank() }.joinToString(" ") { "$it*" }
                    val entities = if (threadIdFilter != null) {
                        messageDao.searchFtsInThread(threadIdFilter, ftsQuery)
                    } else {
                        messageDao.searchFts(ftsQuery)
                    }
                    entities.mapNotNull { ent -> fromEntity(ent)?.let { ent.threadId to it } }
                }.getOrNull()
                if (!ftsRes.isNullOrEmpty()) return ftsRes
            }
        }

        val results = mutableListOf<Pair<String, MeshPacket>>()
        for ((tid, list) in memoryCache) {
            if (threadIdFilter != null && tid != threadIdFilter) continue
            for (p in list) {
                if (p.content.contains(q, ignoreCase = true) || p.sourceCallsign.contains(q, ignoreCase = true)) {
                    results.add(tid to p)
                }
            }
        }
        return results.sortedByDescending { it.second.timestamp }
    }

    private fun toEntity(threadId: String, p: MeshPacket): MessageEntity {
        val encryptFields = DatabaseFactory.requiresFieldEncryption()
        val storedContent = if (encryptFields && p.content.isNotEmpty()) {
            KeystoreMasterKeyManager.wrapString(appContext, p.content)
        } else {
            p.content
        }
        val storedReplyPreview = if (encryptFields && p.replyToPreview.isNotEmpty()) {
            KeystoreMasterKeyManager.wrapString(appContext, p.replyToPreview)
        } else {
            p.replyToPreview
        }
        return MessageEntity(
            id = p.id,
            threadId = threadId,
            sourceId = p.sourceId,
            destId = p.destId,
            sourceCallsign = p.sourceCallsign,
            type = p.type.name,
            content = storedContent,
            hops = p.hops,
            maxHops = p.maxHops,
            rssiDbm = p.rssiDbm,
            transport = p.transport,
            rawHexBadge = p.rawHexBadge,
            isIncoming = p.isIncoming,
            timestamp = p.timestamp,
            isDelivered = p.isDelivered,
            deliveryStatus = p.deliveryStatus,
            ackedByCallsign = p.ackedByCallsign,
            expiresAtMs = p.expiresAtMs,
            reactionsJson = encodeReactionsJson(p.reactions),
            isPinned = p.isPinned,
            replyToId = p.replyToId,
            replyToSender = p.replyToSender,
            replyToPreview = storedReplyPreview,
            editedAtMs = p.editedAtMs,
            isUnsent = p.isUnsent,
            attachmentPath = p.attachmentPath,
            attachmentMime = p.attachmentMime,
            attachmentName = p.attachmentName,
            attachmentSizeBytes = p.attachmentSizeBytes,
            voiceDurationMs = p.voiceDurationMs
        )
    }

    private fun fromEntity(e: MessageEntity): MeshPacket? {
        val plainContent = if (KeystoreMasterKeyManager.isWrapped(e.content)) {
            KeystoreMasterKeyManager.unwrapString(appContext, e.content) ?: return null
        } else {
            e.content
        }
        val plainReplyPreview = if (KeystoreMasterKeyManager.isWrapped(e.replyToPreview)) {
            KeystoreMasterKeyManager.unwrapString(appContext, e.replyToPreview).orEmpty()
        } else {
            e.replyToPreview
        }
        return MeshPacket(
            id = e.id,
            sourceId = e.sourceId,
            destId = e.destId,
            sourceCallsign = e.sourceCallsign,
            type = runCatching { PacketType.valueOf(e.type) }.getOrDefault(PacketType.TEXT),
            content = plainContent,
            hops = e.hops,
            maxHops = e.maxHops,
            rssiDbm = e.rssiDbm,
            transport = e.transport,
            rawHexBadge = e.rawHexBadge,
            isIncoming = e.isIncoming,
            timestamp = e.timestamp,
            isDelivered = e.isDelivered,
            ackedByCallsign = e.ackedByCallsign,
            expiresAtMs = e.expiresAtMs,
            reactions = parseReactionsJson(e.reactionsJson),
            isPinned = e.isPinned,
            deliveryStatus = e.deliveryStatus,
            replyToId = e.replyToId,
            replyToSender = e.replyToSender,
            replyToPreview = plainReplyPreview,
            editedAtMs = e.editedAtMs,
            isUnsent = e.isUnsent,
            attachmentPath = e.attachmentPath,
            attachmentMime = e.attachmentMime,
            attachmentName = e.attachmentName,
            attachmentSizeBytes = e.attachmentSizeBytes,
            voiceDurationMs = e.voiceDurationMs
        )
    }
}

internal fun encodeReactionsJson(reactions: Map<String, List<String>>): String {
    if (reactions.isEmpty()) return ""
    val rObj = JSONObject()
    for ((emoji, actors) in reactions) {
        val arr = JSONArray()
        actors.forEach { arr.put(it) }
        rObj.put(emoji, arr)
    }
    return rObj.toString()
}

internal fun parseReactionsJson(raw: String): Map<String, List<String>> {
    if (raw.isBlank()) return emptyMap()
    val parsed = LinkedHashMap<String, List<String>>()
    runCatching {
        val rObj = JSONObject(raw)
        val rKeys = rObj.keys()
        while (rKeys.hasNext()) {
            val emoji = rKeys.next()
            val arr = rObj.optJSONArray(emoji) ?: continue
            val actors = mutableListOf<String>()
            for (ri in 0 until arr.length()) {
                val a = arr.optString(ri)
                if (a.isNotBlank()) actors.add(a)
            }
            if (actors.isNotEmpty()) parsed[emoji] = actors
        }
    }
    return parsed
}
