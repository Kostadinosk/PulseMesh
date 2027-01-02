// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

/*
 * A change can overtake its message: a radio retry, or a message that waits in the internet inbox. It is proven when
 * it arrives, kept here, and applied when the message is stored.
 */
package com.kostadinosk.pulsemesh.viewmodel

import com.kostadinosk.pulsemesh.crypto.KeystoreMasterKeyManager
import com.kostadinosk.pulsemesh.model.MeshPacket
import com.kostadinosk.pulsemesh.service.PeerKeyPolicy
import org.json.JSONArray
import org.json.JSONObject

private const val HELD_MS = 72L * 60L * 60L * 1000L
private const val MAX_HELD_PER_AUTHOR = 20
private const val MAX_HELD_TEXT = 8_000

// Each group has its own room, so that strangers cannot push out what a contact sent.
private const val FROM_CONTACT = "contact"
private const val FROM_OTHERS = "private"
private const val FROM_PUBLIC = "public"
private val MAX_HELD = mapOf(FROM_CONTACT to 100, FROM_OTHERS to 40, FROM_PUBLIC to 40)

private data class HeldChange(
    val thread: String,
    /** The full ID of who made it. */
    val author: String,
    val actor: String,
    val change: MessageChange,
    val pool: String,
    val heldAt: Long
) {
    fun toJson(): JSONObject = JSONObject()
        .put("t", thread).put("a", author).put("actor", actor).put("pool", pool).put("held", heldAt)
        .put("op", change.op).put("id", change.target).put("at", change.at)
        .put("text", change.text).put("emoji", change.emoji).put("on", change.on)

    companion object {
        fun of(o: JSONObject) = HeldChange(
            thread = o.getString("t"),
            author = o.getString("a"),
            actor = o.getString("actor"),
            change = MessageChange(
                op = o.getString("op"), target = o.getString("id"), at = o.getLong("at"),
                text = o.optString("text"), emoji = o.optString("emoji"), on = o.optBoolean("on")
            ),
            pool = o.getString("pool"),
            heldAt = o.getLong("held")
        )
    }
}

/** Oldest first. The list holds the text of edits, so it is saved encrypted. */
private fun MeshViewModel.loadHeld(): List<HeldChange> = runCatching {
    val array = JSONArray(KeystoreMasterKeyManager.unwrapString(getApplication(), prefs.heldMessageChanges))
    val oldest = heldClock() - HELD_MS
    (0 until array.length()).map { HeldChange.of(array.getJSONObject(it)) }.filter { it.heldAt > oldest }
}.getOrDefault(emptyList())

private fun MeshViewModel.saveHeld(held: List<HeldChange>) {
    prefs.heldMessageChanges = if (held.isEmpty()) "" else {
        KeystoreMasterKeyManager.wrapString(getApplication(), JSONArray(held.map { it.toJson() }).toString())
    }
}

/** Keeps a proven change whose message is not here. */
internal fun MeshViewModel.holdChange(
    thread: String, change: MessageChange, author: String, actor: String
) {
    if (change.text.length > MAX_HELD_TEXT || change.emoji.length > MAX_EMOJI_CHARS) return
    val who = PeerKeyPolicy.idHex(fullIdOf(author))
    val contactThread = "dm_" + prefs.peerIds.uiIdOf(author)
    val pool = when {
        prefs.isPeerExplicitlyVerified(author) || isKnownChat(contactThread) -> FROM_CONTACT
        thread in PUBLIC_THREADS -> FROM_PUBLIC
        else -> FROM_OTHERS
    }
    val new = HeldChange(thread, who, actor, change, pool, heldClock())
    var held = loadHeld()
    val same = held.filter { it.thread == thread && it.author == who && it.change.target == change.target }
    // Unsent is final. Otherwise the newest edit and the newest state of each reaction count.
    if (same.any { it.change.op == "unsend" }) return
    val replaced = same.filter {
        change.op == "unsend" || (it.change.op == change.op && it.change.emoji == change.emoji)
    }
    if (change.op != "unsend" && replaced.any { it.change.at >= change.at }) return
    held = held - replaced.toSet()
    // A reaction to another's message is held too, so reactions make room first and push out nothing else.
    fun oldest(of: List<HeldChange>) = of.firstOrNull { it.change.op == "react" }
        ?: of.first().takeIf { change.op != "react" }
    val ofAuthor = held.filter { it.author == who && it.pool == pool }
    if (ofAuthor.size >= MAX_HELD_PER_AUTHOR) held = held - (oldest(ofAuthor) ?: return)
    val inPool = held.filter { it.pool == pool }
    if (inPool.size >= MAX_HELD.getValue(pool)) {
        // Room is taken from whoever has the most.
        val counts = inPool.groupingBy { it.author }.eachCount()
        val most = counts.values.max()
        held = held - (oldest(inPool.filter { counts.getValue(it.author) == most }) ?: return)
    }
    saveHeld(held + new)
}

/**
 * Applies what was held for the message [packetId] of [c]'s sender, which was just stored in [thread]. Returns the
 * entry as it is now.
 */
internal fun MeshViewModel.applyHeldChanges(c: IncomingPacketContext, thread: String, packetId: String): MeshPacket? {
    var entry = persistentChatManager.getPacket(thread, packetId) ?: return null
    val held = loadHeld()
    // A direct chat can get another name when the key of the contact arrives.
    val matching = held.filter {
        it.change.target == sentIdOf(entry!!) && (
            it.thread == thread ||
                (thread.startsWith("dm_") && it.thread.startsWith("dm_") && isSameAuthor(it.author, c.identityId))
            )
    }
    if (matching.isEmpty()) return entry
    val used = matching.filter { one ->
        val applied = changeEntry(thread, entry, one.change, one.author, one.actor)
        if (applied) entry = persistentChatManager.getPacket(thread, packetId) ?: entry
        applied || isSameAuthor(one.author, c.identityId)
    }
    saveHeld(held - used.toSet())
    return entry
}

/** Forgets everything that belongs to a chat that is deleted. */
internal fun MeshViewModel.forgetChangesOfChat(threadId: String) {
    forgetPendingChanges(threadId)
    saveHeld(loadHeld().filterNot { it.thread == threadId })
    if (threadId.startsWith("dm_")) {
        val peer = threadId.removePrefix("dm_")
        prefs.forgetProvesReceipts(peer)
        contactKeyOf(peer)?.let { prefs.forgetProvesReceipts(it) }
    }
}
