// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel

import android.util.Base64
import android.util.JsonReader
import android.util.JsonToken
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord
import com.kostadinosk.pulsemesh.crypto.drain
import com.kostadinosk.pulsemesh.data.db.MediaBlobStore
import com.kostadinosk.pulsemesh.model.MeshPacket
import com.kostadinosk.pulsemesh.util.OMITTED_MEDIA
import java.io.InputStream
import java.io.Writer
import org.json.JSONArray
import org.json.JSONObject

/*
 * What is inside a backup file:
 *   { ...who it is from, as in 2.4.9...,
 *     "account": { ...the account backup of the relay, with all messages... },
 *     "media": [ {"of": [messages], "text": [pieces]} or {"of": [messages], "sha": hash, "file": [Base64 pieces]} ] }
 * 2.4.9 ignores the last two. Photos, recordings and files come last and in pieces, so that they are never in memory
 * together.
 */

private const val FILE_PIECE_BYTES = 48 * 1024
private const val TEXT_PIECE_CHARS = 32 * 1024
private val SHA256 = Regex("[0-9a-f]{64}")

/** A message that has a photo, a recording or a file. */
internal class MediaOwner(
    val threadId: String,
    val id: String,
    val timestamp: Long,
    val isIncoming: Boolean,
    val name: String = "",
    val mime: String = "",
    val size: Long = 0L
) {
    constructor(threadId: String, p: MeshPacket) :
        this(threadId, p.id, p.timestamp, p.isIncoming, p.attachmentName, p.attachmentMime, p.attachmentSizeBytes)

    constructor(o: JSONObject) : this(
        o.optString("thread"), o.optString("id"), o.optLong("at"), o.optBoolean("in"),
        o.optString("name"), o.optString("mime"), o.optLong("size")
    )

    fun toJson(): JSONObject = JSONObject().put("thread", threadId).put("id", id).put("at", timestamp).put("in", isIncoming)
        .put("name", name).put("mime", mime).put("size", size)

    fun isOf(p: MeshPacket) = p.timestamp == timestamp && p.isIncoming == isIncoming
}

/** How much is in a backup. [media] counts messages with a photo, a recording or a file. */
internal data class BackupCounts(
    val chats: Int = 0,
    val messages: Int = 0,
    val contacts: Int = 0,
    val groups: Int = 0,
    val media: Int = 0
)

/** [unreadable] messages and the files of [mediaMissing] messages are on this phone but cannot be opened. */
internal class WrittenBackup(val counts: BackupCounts, val unreadable: Int, val mediaMissing: Int)

/** Everyone whose key or name is saved, once each, without the user. */
internal fun contactsIn(account: JSONObject, ownKey: String): Set<String> {
    val keys = account.optJSONObject("peerPublicKeys")
    val claims = account.optJSONArray("knownClaims") ?: JSONArray()
    val saved = keys?.keys()?.asSequence()?.map { keys.optString(it).trim() }.orEmpty().toSet()
    val named = (0 until claims.length()).mapNotNull { claims.optJSONObject(it) }.mapNotNull { UsernameClaimRecord.fromJson(it) }
        .map { it.publicKeyBase64.trim().ifEmpty { "@" + TacticalE2eeManager.normalizeUsername(it.username) } }
    return saved + named - ownKey.trim() - ""
}

/** Writes the content of a backup file. [onStep] is called often and can stop the work with an exception. */
internal fun MeshViewModel.writeBackup(out: Writer, from: JSONObject, blobs: MediaBlobStore, onStep: () -> Unit): WrittenBackup {
    val chats = persistentChatManager
    chats.pruneExpiredPackets()
    val account = accountSnapshotWithoutChats()
    var chatCount = 0
    var messages = 0
    var unreadable = 0
    val inline = mutableListOf<MediaOwner>()
    val files = LinkedHashMap<String, MutableList<MediaOwner>>()

    out.write(from.toString().dropLast(1) + ",\"account\":" + account.toString().dropLast(1) + ",\"threads\":{")
    for (threadId in chats.storedThreadIds()) {
        var inChat = 0
        for (id in chats.idsOf(threadId)) {
            onStep()
            val packet = chats.getPacket(threadId, id)
            if (packet == null) {
                if (chats.hasRow(threadId, id)) unreadable++
                continue
            }
            // One that waits to be sent keeps its photo: it could go out before the photo is back.
            val isApart = packet.isLargeMedia() && !packet.waitsForKey()
            val entry = backupEntryJson(if (isApart) packet.copy(content = OMITTED_MEDIA) else packet, isFull = true)
            if (isApart) {
                inline += MediaOwner(threadId, packet)
                entry.put("mediaHash", mediaHash(packet.content))
            }
            if (packet.attachmentPath.isNotBlank()) files.getOrPut(packet.attachmentPath) { mutableListOf() } += MediaOwner(threadId, packet)
            if (inChat++ == 0) out.write((if (chatCount++ == 0) "" else ",") + JSONObject.quote(threadId) + ":[") else out.write(",")
            out.write(entry.toString())
        }
        if (inChat > 0) out.write("]")
        messages += inChat
    }
    out.write("}},\"media\":[")

    var media = 0
    var mediaMissing = 0
    fun begin(owners: List<MediaOwner>) {
        out.write((if (media == 0) "" else ",") + "{\"of\":" + JSONArray(owners.map { it.toJson() }))
        media += owners.size
    }
    for (owner in inline) {
        onStep()
        // Null if it was deleted meanwhile.
        val content = chats.getPacket(owner.threadId, owner.id)?.takeIf { it.isLargeMedia() }?.content ?: continue
        begin(listOf(owner))
        out.write(",\"text\":[")
        var at = 0
        while (at < content.length) {
            var end = minOf(content.length, at + TEXT_PIECE_CHARS)
            if (end < content.length && content[end - 1].isHighSurrogate()) end--
            out.write((if (at == 0) "" else ",") + JSONObject.quote(content.substring(at, end)))
            at = end
        }
        out.write("]}")
    }
    for ((path, owners) in files) {
        onStep()
        if (!blobs.isWhole(path, onStep)) {
            mediaMissing += owners.size
            continue
        }
        begin(owners)
        out.write(",\"sha\":" + JSONObject.quote(path.substringAfterLast('/').removeSuffix(".enc")) + ",\"file\":[")
        blobs.openBlob(path)!!.use { blob ->
            val piece = ByteArray(FILE_PIECE_BYTES)
            var isFirst = true
            while (true) {
                onStep()
                val n = blob.read(piece)
                if (n < 0) break
                out.write((if (isFirst) "\"" else ",\"") + Base64.encodeToString(piece, 0, n, Base64.NO_WRAP) + "\"")
                isFirst = false
            }
        }
        out.write("]}")
    }
    out.write("]}")
    val groups = account.getJSONArray("groups").length()
    val counts = BackupCounts(chatCount, messages, contactsIn(account, prefs.ecPublicKey).size, groups, media)
    return WrittenBackup(counts, unreadable, mediaMissing)
}

private fun MediaBlobStore.isWhole(path: String, onStep: () -> Unit): Boolean = try {
    openBlob(path)?.use { it.drain(onStep) } != null
} catch (e: java.io.IOException) {
    false
} catch (e: java.security.GeneralSecurityException) {
    false
}

/** What is read of the media in a file. The functions get the messages and the content. */
internal class MediaReader(
    val onText: (List<MediaOwner>, String) -> Unit,
    /** Hash of the file and a function that gives its pieces, then null. */
    val onFile: (List<MediaOwner>, String, () -> ByteArray?) -> Unit
)

/** Who a backup is from, its account without the chats, and nothing of the parts that nobody asked for. */
internal class BackupHead(val from: JSONObject, val account: JSONObject?)

/**
 * Reads the content of a backup file once. [onEntry] gets every message, [media] everything that belongs to one. What
 * is not wanted is skipped.
 */
internal fun readBackup(input: InputStream, onEntry: ((threadId: String, JSONObject) -> Unit)?, media: MediaReader?): BackupHead {
    val from = JSONObject()
    var account: JSONObject? = null
    val reader = JsonReader(input.reader(Charsets.UTF_8))
    reader.beginObject()
    while (reader.hasNext()) {
        when (val name = reader.nextName()) {
            "account" -> account = if (onEntry == null) null.also { reader.skipValue() } else readAccount(reader, onEntry)
            "media" -> if (media == null) reader.skipValue() else readMedia(reader, media)
            else -> from.put(name, reader.nextJson())
        }
    }
    reader.endObject()
    return BackupHead(from, account)
}

private fun readAccount(reader: JsonReader, onEntry: (String, JSONObject) -> Unit): JSONObject {
    val account = JSONObject()
    reader.beginObject()
    while (reader.hasNext()) {
        val name = reader.nextName()
        if (name != "threads") {
            account.put(name, reader.nextJson())
            continue
        }
        reader.beginObject()
        while (reader.hasNext()) {
            val threadId = reader.nextName()
            reader.beginArray()
            while (reader.hasNext()) (reader.nextJson() as? JSONObject)?.let { onEntry(threadId, it) }
            reader.endArray()
        }
        reader.endObject()
    }
    reader.endObject()
    return account
}

private fun readMedia(reader: JsonReader, media: MediaReader) {
    reader.beginArray()
    while (reader.hasNext()) {
        var owners = emptyList<MediaOwner>()
        var sha = ""
        reader.beginObject()
        while (reader.hasNext()) {
            when (reader.nextName()) {
                "of" -> owners = (reader.nextJson() as? JSONArray)?.let { list ->
                    (0 until list.length()).mapNotNull { list.optJSONObject(it) }.map { MediaOwner(it) }
                }.orEmpty()
                "sha" -> sha = reader.nextString()
                "text" -> {
                    val text = StringBuilder()
                    reader.beginArray()
                    while (reader.hasNext()) text.append(reader.nextString())
                    reader.endArray()
                    media.onText(owners, text.toString())
                }
                "file" -> {
                    reader.beginArray()
                    if (SHA256.matches(sha)) {
                        media.onFile(owners, sha) { if (reader.hasNext()) Base64.decode(reader.nextString(), Base64.DEFAULT) else null }
                    }
                    while (reader.hasNext()) reader.skipValue()
                    reader.endArray()
                }
                else -> reader.skipValue()
            }
        }
        reader.endObject()
    }
    reader.endArray()
}

private fun JsonReader.nextJson(): Any = when (peek()) {
    JsonToken.BEGIN_OBJECT -> JSONObject().also { obj ->
        beginObject()
        while (hasNext()) obj.put(nextName(), nextJson())
        endObject()
    }
    JsonToken.BEGIN_ARRAY -> JSONArray().also { list ->
        beginArray()
        while (hasNext()) list.put(nextJson())
        endArray()
    }
    JsonToken.BOOLEAN -> nextBoolean()
    JsonToken.NUMBER -> nextString().let { it.toLongOrNull() ?: it.toDouble() }
    JsonToken.NULL -> JSONObject.NULL.also { nextNull() }
    else -> nextString()
}

/** What is in a file, read to the end, so that a wrong passphrase or a changed byte shows as an exception. */
internal fun countBackup(input: InputStream, onStep: () -> Unit): BackupCounts {
    val chats = HashSet<String>()
    var messages = 0
    var media = 0
    val head = readBackup(
        input,
        onEntry = { threadId, _ ->
            onStep()
            chats += threadId
            messages++
        },
        media = MediaReader(
            onText = { owners, _ -> onStep(); media += owners.size },
            onFile = { owners, _, next ->
                while (next() != null) onStep()
                media += owners.size
            }
        )
    )
    input.drain(onStep)
    val account = head.account ?: return BackupCounts()
    val contacts = contactsIn(account, head.from.optString("pub")).size
    return BackupCounts(chats.size, messages, contacts, account.optJSONArray("groups")?.length() ?: 0, media)
}
