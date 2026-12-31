// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.service.servers

import java.security.MessageDigest
import java.security.SecureRandom
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal fun ByteArray.toHex(): String {
    val digits = "0123456789abcdef"
    val out = StringBuilder(size * 2)
    for (b in this) out.append(digits[(b.toInt() shr 4) and 15]).append(digits[b.toInt() and 15])
    return out.toString()
}

/** Null if [this] is not lower case hex of [bytes] bytes. */
internal fun String.fromHex(bytes: Int): ByteArray? {
    if (length != bytes * 2 || any { it !in '0'..'9' && it !in 'a'..'f' }) return null
    return ByteArray(bytes) { ((Character.digit(this[it * 2], 16) shl 4) or Character.digit(this[it * 2 + 1], 16)).toByte() }
}

internal fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

/** One event as NIP-01 describes it: what a relay takes, stores and gives back. */
internal class NostrEvent(
    val id: String, val pubkey: String, val createdAt: Long, val kind: Int,
    val tags: List<List<String>>, val content: String, val sig: String
) {
    fun tag(name: String): String? = tags.firstOrNull { it.size >= 2 && it[0] == name }?.get(1)

    /**
     * True if this app could have made it. Anyone may post something else under a tag, and an honest server passes it on.
     * Only plain characters: programs differ in how they write others, and so in the ID they find.
     */
    fun hasOurShape(): Boolean = tags.size == 2 && tags.all { row -> row.size == 2 && row.all { isPlain(it, 64) } } &&
        createdAt >= 0 && isPlain(content, Mailbox.MAX_CONTENT)

    private fun isPlain(text: String, max: Int) =
        text.length <= max && text.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '+' || it == '/' || it == '=' }

    fun toJson(): String =
        "{\"id\":\"$id\",\"pubkey\":\"$pubkey\",\"created_at\":$createdAt,\"kind\":$kind,\"tags\":${tagsJson(tags)}," +
            "\"content\":${quoted(content)},\"sig\":\"$sig\"}"

    /** True if the ID is the hash of what the event says and its key signed that. */
    fun isAuthentic(): Boolean {
        val hash = idOf(pubkey, createdAt, kind, tags, content)
        if (hash.toHex() != id) return false
        return ThrowawaySchnorr.verify(hash, pubkey.fromHex(32) ?: return false, sig.fromHex(64) ?: return false)
    }

    companion object {
        fun idOf(pubkey: String, createdAt: Long, kind: Int, tags: List<List<String>>, content: String): ByteArray =
            sha256("[0,\"$pubkey\",$createdAt,$kind,${tagsJson(tags)},${quoted(content)}]".toByteArray(Charsets.UTF_8))

        /** Signed with a key made for this one event. */
        fun create(createdAt: Long, kind: Int, tags: List<List<String>>, content: String, random: SecureRandom): NostrEvent {
            val key = ThrowawaySchnorr.newKey(random)
            val pubkey = ThrowawaySchnorr.publicKey(key).toHex()
            val id = idOf(pubkey, createdAt, kind, tags, content)
            val sig = ThrowawaySchnorr.sign(id, key, ByteArray(32).also { random.nextBytes(it) })
            key.fill(0)
            return NostrEvent(id.toHex(), pubkey, createdAt, kind, tags, content, sig.toHex())
        }

        /** Only the shape is checked here, see [isAuthentic]. Null if a field is missing or of another type. */
        fun parse(json: JSONObject): NostrEvent? {
            val kind = json.opt("kind") as? Int ?: return null
            val createdAt = (json.opt("created_at") as? Number)?.takeIf { it is Int || it is Long }?.toLong() ?: return null
            val rawTags = json.opt("tags") as? JSONArray ?: return null
            val tags = (0 until rawTags.length()).map { i ->
                val row = rawTags.opt(i) as? JSONArray ?: return null
                (0 until row.length()).map { j -> row.opt(j) as? String ?: return null }
            }
            return NostrEvent(
                id = json.opt("id") as? String ?: return null,
                pubkey = json.opt("pubkey") as? String ?: return null,
                createdAt = createdAt, kind = kind, tags = tags,
                content = json.opt("content") as? String ?: return null,
                sig = json.opt("sig") as? String ?: return null
            )
        }

        private fun tagsJson(tags: List<List<String>>) =
            tags.joinToString(",", "[", "]") { row -> row.joinToString(",", "[", "]") { quoted(it) } }

        /** Quoted exactly as NIP-01 wants it. `JSONObject.quote` also changes "/", which gives another ID. */
        internal fun quoted(text: String): String {
            val out = StringBuilder(text.length + 2).append('"')
            for (c in text) when (c) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                '\b' -> out.append("\\b")
                '\u000C' -> out.append("\\f")
                else -> if (c < ' ') out.append("\\u%04x".format(c.code)) else out.append(c)
            }
            return out.append('"').toString()
        }
    }
}

/** What a relay says, or null if it is nothing this app reads. */
internal object RelayMessage {
    private const val MAX_DEPTH = 6

    /** The parser calls itself for every bracket: a message of brackets only would end the app. */
    private fun isTooDeep(text: String): Boolean {
        var depth = 0
        var inString = false
        var escaped = false
        for (c in text) {
            if (inString) {
                if (escaped) escaped = false else if (c == '\\') escaped = true else if (c == '"') inString = false
            } else when (c) {
                '"' -> inString = true
                '[', '{' -> if (++depth > MAX_DEPTH) return true
                ']', '}' -> depth--
                // The parser also takes 'text' and comments, in which brackets would not be counted right.
                '\'', '/', '#' -> return true
            }
        }
        return false
    }

    fun parse(text: String): JSONArray? {
        if (isTooDeep(text)) return null
        return try {
            JSONArray(text)
        } catch (e: JSONException) {
            null
        }
    }
}
