// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel

import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord
import com.kostadinosk.pulsemesh.model.MeshPacket
import com.kostadinosk.pulsemesh.service.PeerKeyPolicy
import com.kostadinosk.pulsemesh.util.OMITTED_MEDIA
import com.kostadinosk.pulsemesh.util.PeerIdBook
import org.json.JSONObject

/**
 * Says where the data of a backup goes on this phone.
 *
 * A backup names chats and contacts by four characters, which can already belong to someone else here. Such data
 * goes under the full ID of the backup's contact. If the backup does not say who that is, it goes under the ID its
 * saved key stands for, and without a key under an ID nobody can use ([PeerIdBook.unknownContactId]). It is never
 * added to the chat of the contact who has the short ID here. If the short ID here has only a chat and no key, the
 * contact of the backup gets it and that chat moves away.
 *
 * Everything is decided when this is created, before the restore changes anything.
 */
internal class BackupIds(private val vm: MeshViewModel, private val saved: SavedAccount) {
    private val root: JSONObject = saved.root
    private val book = vm.prefs.peerIds

    /** A login has set the account's ID already. The one on the screen follows after the restore. */
    private val self = PeerKeyPolicy.idHex(vm.prefs.nodeId).takeLast(4)

    private val keys: Map<String, String> = strings("peerPublicKeys")
        .filterValues { TacticalE2eeManager.isValidEcPublicKeyBase64(it) }

    /** Backups since 2.5.0 name the owner of each short ID. */
    private val hasOwners = root.has("shortIdOwners")
    private val owners = strings("shortIdOwners").filter { (short, full) -> full.length == 16 && full.endsWith(short) }

    /** ID in the backup to the ID on this phone, where they differ. */
    private val moved = HashMap<String, String>()

    /** Short IDs whose contact here has the backup's key but never proved it. A copied key looks the same. */
    private val unproven = HashSet<String>()

    /** IDs whose chat here is with someone who never showed a key, while the backup knows the contact. */
    private val strangers = HashSet<String>()

    init {
        val claims = root.optJSONArray("knownClaims")
        val used = keys.keys + owners.keys + threadIds().map { it.removePrefix("dm_") } +
            (0 until (claims?.length() ?: 0)).mapNotNull { claims?.optJSONObject(it)?.optString("nodeId") } +
            groupMembers()
        used.filter { it.isNotBlank() && PeerKeyPolicy.isShort(it) }.map { PeerKeyPolicy.idHex(it) }.distinct()
            .forEach { short -> placeOf(short).takeIf { it != short }?.let { moved[short] = it } }
        threadIds().map { PeerKeyPolicy.idHex(it.removePrefix("dm_")) }.filter { it.length > 4 }.forEach { full ->
            if (isTakenByOther(full)) {
                if (full in keys) strangers += full else moved[full] = PeerKeyPolicy.idHex(book.unknownContactId(full.takeLast(4)))
            }
        }
    }

    private fun strings(name: String): Map<String, String> {
        val obj = root.optJSONObject(name) ?: return emptyMap()
        return obj.keys().asSequence().associate { PeerKeyPolicy.idHex(it) to obj.optString(it).trim() }
    }

    private fun threadIds(): List<String> =
        saved.threads.keys.filter { it.startsWith("dm_") }

    private fun groupMembers(): List<String> {
        val groups = root.optJSONArray("groups") ?: return emptyList()
        return (0 until groups.length()).flatMap { groups.optJSONObject(it)?.optString("memberIdsCsv").orEmpty().split(",") }
            .map { it.trim() }
    }

    private fun idOfKey(key: String) = PeerKeyPolicy.idHex(TacticalE2eeManager.derive64BitNodeId(key))

    /** The full ID that [short] stood for on the phone the backup is from, if the backup shows it. */
    private fun ownerInBackup(short: String): String? {
        owners[short]?.let { return it }
        keys[short]?.let { key -> return idOfKey(key).takeIf { it.endsWith(short) } }
        if (hasOwners) return null
        return keys.keys.filter { it.length == 16 && it.endsWith(short) && !book.isStranger(it) }.singleOrNull()
    }

    private fun placeOf(short: String): String {
        val here = PeerKeyPolicy.idHex(book.resolve(short)).takeIf { it.length > 4 }
        val savedHere = vm.prefs.getPeerPublicKey(here ?: short)
        val owner = ownerInBackup(short)
        val key = owner?.let { keys[it] } ?: keys[short]
        if (here == null && savedHere == null && short != self) {
            if (!isWithSomeoneElse("dm_0x$short", hasKey = key != null)) return short
            if (key == null) return owner ?: PeerKeyPolicy.idHex(book.unknownContactId(short))
            strangers += short
            return short
        }
        if (owner != null && owner == here) return short
        if (key != null && here == null && key == savedHere) return short
        if (owner == null && key != null && key == savedHere) {
            if (book.provenKey(here!!) != key && !vm.prefs.isPeerExplicitlyVerified(here)) unproven += short
            return short
        }
        if (owner == null && isSameOwnChat("dm_0x$short", "dm_0x$short")) return short
        return owner ?: key?.let { idOfKey(it) } ?: PeerKeyPolicy.idHex(book.unknownContactId(short))
    }

    /** True if the chat under this full ID here is someone's of whom nothing shows that it is the backup's contact. */
    private fun isTakenByOther(full: String): Boolean {
        if (book.isUnknownContact(full)) return false
        val keyHere = vm.prefs.getPeerPublicKey(full)
        if (keyHere == null) return isWithSomeoneElse("dm_0x$full", hasKey = full in keys)
        if (full in keys || PeerKeyPolicy.certifies(full, keyHere) || vm.prefs.isPeerExplicitlyVerified(full)) return false
        return !isSameOwnChat("dm_0x$full", "dm_" + book.uiIdOf(full))
    }

    /** For a chat that has no key here. [hasKey]: the backup has one for it. */
    private fun isWithSomeoneElse(thread: String, hasKey: Boolean): Boolean =
        bringsWaiting(thread, thread) ||
            (book.isChatInUse(thread.removePrefix("dm_")) && !sharesOwnMessages(thread, thread) && !isSameChat(thread, hasKey))

    /**
     * True if one of the two chats is completely in the other, word for word. Anyone can send a contact's old packets
     * again, but gets nothing from it: either everything here is the contact's, as if the chat was not here before, or
     * the backup adds nothing to what is here. In the second case a stranger's messages can be among them, so such a
     * chat does not get the contact's key. What does not show who the chat is with is left out on both sides: it can be
     * newer than the backup, and anyone can put files into any chat. If nothing else is in the backup, it shows nothing
     * about the contact: then everything in it must be here already.
     */
    private fun isSameChat(thread: String, hasKey: Boolean): Boolean {
        val allSaved = saved.entries(thread)
        val allHere = vm.persistentChatManager.allEntries(thread)
        // A photo in a backup file is compared by its hash.
        fun textOf(p: MeshPacket): String {
            val hash = saved.mediaHashes[mediaKey(thread, p.id)] ?: return p.content
            return if (p.content == OMITTED_MEDIA) hash else mediaHash(p.content)
        }
        fun messages(entries: List<MeshPacket>) = entries.filter { it.showsChatIsWithSomeone(thread.removePrefix("dm_")) }
            .map { listOf(it.id, it.isIncoming, it.timestamp, textOf(it)) }.toSet()
        val inBackup = messages(allSaved)
        if (inBackup.isEmpty()) {
            val byId = allHere.associateBy { it.id }
            return allSaved.isNotEmpty() && allSaved.all { p ->
                val here = byId[p.id]
                here != null && here.isIncoming == p.isIncoming && here.timestamp == p.timestamp &&
                    (here.content == p.content || p.content == OMITTED_MEDIA || here.isUnsent || here.editedAtMs > 0L)
            }
        }
        val here = messages(allHere)
        return inBackup.containsAll(here) || (!hasKey && here.containsAll(inBackup))
    }

    /**
     * True if the backup has a waiting message that is not in the chat here, and that chat is not empty. The message
     * would be sent to whoever is in that chat.
     */
    private fun bringsWaiting(inBackup: String, here: String): Boolean {
        val waiting = saved.entries(inBackup).filter { !it.isIncoming && it.waitsForKey() }.mapTo(HashSet()) { it.id }
        if (waiting.isEmpty() || !vm.persistentChatManager.hasPacket(here) { true }) return false
        vm.persistentChatManager.hasPacket(here) { p ->
            if (!p.isIncoming) waiting -= p.id
            waiting.isEmpty()
        }
        return waiting.isNotEmpty()
    }

    private fun isSameOwnChat(inBackup: String, here: String) = sharesOwnMessages(inBackup, here) && !bringsWaiting(inBackup, here)

    /** True if both chats hold a message that this phone's user wrote. Nobody else can cause that. */
    private fun sharesOwnMessages(inBackup: String, here: String): Boolean {
        val ids = saved.entries(inBackup).filter { !it.isIncoming }.mapTo(HashSet()) { it.id }
        return vm.persistentChatManager.hasPacket(here) { !it.isIncoming && it.id in ids }
    }

    fun idHere(id: String): String =
        if (id.isBlank()) id else moved[PeerKeyPolicy.idHex(id)]?.let { "0x$it" } ?: id

    fun threadHere(threadId: String): String =
        if (threadId.startsWith("dm_")) "dm_" + idHere(threadId.removePrefix("dm_")) else threadId

    /** This phone is in its own groups under its short ID. */
    fun memberHere(id: String): String = if (PeerKeyPolicy.idHex(id) == self) id else idHere(id)

    /** A name belongs to the key in its claim, which need not be the one that is saved for the short ID. */
    fun claimHere(claim: UsernameClaimRecord): UsernameClaimRecord {
        val short = PeerKeyPolicy.idHex(claim.nodeId)
        val place = moved[short] ?: return claim
        val key = claim.publicKeyBase64.trim()
        val isSameKey = key.isEmpty() || key == (keys[place] ?: keys[short])
        return claim.copy(nodeId = "0x" + if (isSameKey) place else idOfKey(key))
    }

    /** Restores keys and the owners of short IDs, and makes room where someone else is in the contact's place. */
    fun restoreContacts() {
        unproven.forEach { short ->
            val here = book.resolve(short)
            vm.moveChatOf("dm_0x$short", "dm_$here")
            book.release(short)
        }
        strangers.forEach { id ->
            // The full form of a stranger's short ID can be taken too: then nothing says who it was.
            val place = if (id.length <= 4) book.strangerId(id) else book.unknownContactId(id.takeLast(4))
            vm.moveChatOf("dm_0x$id", "dm_$place")
        }
        val savedKeys = LinkedHashMap<String, String>()
        keys.forEach { (id, key) -> if (id.length > 4) savedKeys[id] = key }
        keys.filterKeys { it.length <= 4 }.forEach { (short, key) ->
            val owner = PeerKeyPolicy.idHex(book.resolve(short)).takeIf { it.length > 4 }
            when {
                short in moved -> savedKeys.putIfAbsent(moved.getValue(short), key)
                owner == null -> savedKeys[short] = key
                owner == ownerInBackup(short) -> savedKeys.putIfAbsent(owner, key)
            }
        }
        savedKeys.forEach { (id, key) -> if (id.length > 4) makeRoom(id, key) }
        vm.prefs.restorePeerPublicKeys(savedKeys)
        book.restoreOwners(owners)
        if (hasOwners) keys.keys.filter { it.length == 16 && it.takeLast(4) !in owners }.forEach { book.noteNewcomer(it) }
        val restored = threadIds().map { threadHere(it) }.toSet()
        vm.bindSavedContacts { it in restored }
    }

    /** Someone used the full ID of a contact in the backup with another key. Their chat is not the contact's. */
    private fun makeRoom(id: String, key: String) {
        val keyHere = vm.prefs.getPeerPublicKey(id) ?: return
        if (keyHere == key || PeerKeyPolicy.certifies(id, keyHere) || vm.prefs.isPeerExplicitlyVerified(id)) return
        val here = "dm_" + book.uiIdOf(id)
        val inBackup = if (owners[id.takeLast(4)] == id || ownerInBackup(id.takeLast(4)) == id) "dm_0x" + id.takeLast(4) else "dm_0x$id"
        if (!isSameOwnChat(inBackup, here)) vm.moveChatOf(here, "dm_" + TacticalE2eeManager.derive64BitNodeId(keyHere))
    }
}
