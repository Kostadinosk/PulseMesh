// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel

import android.app.Application
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.lifecycle.viewModelScope
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.crypto.drain
import com.kostadinosk.pulsemesh.data.db.MediaBlobStore
import com.kostadinosk.pulsemesh.model.MeshPacket
import com.kostadinosk.pulsemesh.service.EncryptedBackupManager
import com.kostadinosk.pulsemesh.service.NotABackupException
import com.kostadinosk.pulsemesh.service.PulseMeshBackupPayload
import com.kostadinosk.pulsemesh.util.OMITTED_MEDIA
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Between two pieces the screens and incoming messages get their turn. */
private const val ENTRIES_PER_PIECE = 250

/** Where a backup file is. */
class BackupPlace(val write: () -> OutputStream, val read: () -> InputStream, val delete: () -> Unit) {
    companion object {
        fun of(context: Context, uri: Uri): BackupPlace {
            val resolver = context.applicationContext.contentResolver
            return BackupPlace(
                // "t": a longer file that was there before must not leave its end.
                write = { resolver.openOutputStream(uri, "wt") ?: throw FileNotFoundException() },
                read = { resolver.openInputStream(uri) ?: throw FileNotFoundException() },
                delete = { DocumentsContract.deleteDocument(resolver, uri) }
            )
        }
    }
}

/** The file is of another identity than this phone, which has an account or chats. Nothing is changed until [answer] says yes. */
class BackupQuestion(val inFile: String, val here: String, val answer: (Boolean) -> Unit)

/** The one export or import that is running. */
internal class FileBackupRun {
    private var job: Job? = null

    val isRunning: Boolean get() = job?.isActive == true

    @Synchronized
    fun start(next: Job) {
        job = next
        next.start()
    }

    /** After this returns, [change] does nothing more. */
    @Synchronized
    fun stop() {
        job?.cancel()
        job = null
    }

    /** A step that changes what is on this phone. It never happens after [stop]. */
    @Synchronized
    fun <T> change(step: () -> T): T {
        if (!isRunning) throw CancellationException("The backup was stopped")
        return step()
    }
}

/** Saves everything to a file, reads the file back, and only then says that it is saved. */
fun MeshViewModel.exportBackupFile(place: BackupPlace, passphrase: String, onResult: (Boolean, String) -> Unit) {
    if (fileBackup.isRunning) {
        // The file picker has made an empty file already.
        viewModelScope.launch(Dispatchers.IO) { deleteUnfinished(place) }
        return onResult(false, sayBusy())
    }
    runFileBackup(say("Saving the backup. Keep the app open.", "Αποθήκευση αντιγράφου. Κρατήστε την εφαρμογή ανοιχτή."), onResult) {
        withContext(Dispatchers.IO) {
            var isSaved = false
            try {
                if (passphrase.length < EncryptedBackupManager.MIN_PASSPHRASE) return@withContext false to notSaved(sayNoPassphrase())
                val from = whoThisIs()
                val blobs = MediaBlobStore(getApplication<Application>())
                lateinit var written: WrittenBackup
                place.write().use { out ->
                    EncryptedBackupManager.write(out, passphrase) { text -> written = writeBackup(text, from, blobs) { ensureActive() } }
                }
                val found = place.read().use { file -> countBackup(EncryptedBackupManager.open(file, passphrase)) { ensureActive() } }
                ensureActive()
                isSaved = found == written.counts
                isSaved to if (isSaved) saved(written) else notSaved(say("The file is not complete.", "Το αρχείο δεν είναι πλήρες."))
            } catch (e: CancellationException) {
                isSaved = false
                throw e
            } catch (e: Exception) {
                false to notSaved(reason(e, say("The file could not be written and checked.", "Το αρχείο δεν γράφτηκε και δεν ελέγχθηκε σωστά.")))
            } catch (e: OutOfMemoryError) {
                false to notSaved(sayNoMemory())
            } finally {
                if (!isSaved) deleteUnfinished(place)
            }
        }
    }
}

/**
 * Adds everything in a file to what is on this phone. Nothing is changed before the whole file is checked: a wrong
 * passphrase and a damaged file look the same until its end. A file that would replace the account of this phone asks first.
 */
fun MeshViewModel.importBackupFile(place: BackupPlace, passphrase: String, onResult: (Boolean, String) -> Unit) {
    if (fileBackup.isRunning) return onResult(false, sayBusy())
    runFileBackup(say("Checking the backup.", "Έλεγχος αντιγράφου."), onResult) {
        // Still encrypted. A copy, because the file is read three times and must be the same each time.
        val copy = File(getApplication<Application>().cacheDir, "restore.pmbackup")
        try {
            val backup = try {
                withContext(Dispatchers.IO) { checkedBackup(place, passphrase, copy) { ensureActive() } }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val why = if (passphrase.length < EncryptedBackupManager.MIN_PASSPHRASE) sayNoPassphrase()
                else reason(e, say("Wrong passphrase, or the file is damaged.", "Λάθος φράση πρόσβασης ή κατεστραμμένο αρχείο."))
                return@runFileBackup false to notRestored(why)
            } catch (e: OutOfMemoryError) {
                return@runFileBackup false to notRestored(sayNoMemory())
            }
            if (!mayTakeIdentity(PulseMeshBackupPayload.fromJson(backup.from))) {
                return@runFileBackup false to notRestored(say("Restore cancelled.", "Η επαναφορά ακυρώθηκε."))
            }
            restore(backup, copy, passphrase)
        } finally {
            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { copy.delete() }
        }
    }
}

private suspend fun MeshViewModel.mayTakeIdentity(file: PulseMeshBackupPayload): Boolean {
    val isOther = file.ecPublicKey.isNotBlank() && file.ecPrivateKey.isNotBlank() && file.ecPublicKey != prefs.ecPublicKey
    val isInUse = prefs.claimedUsername.isNotBlank() || withContext(Dispatchers.IO) { persistentChatManager.countAll() } > 0
    if (!isOther || !isInUse) return true
    fun name(username: String, callsign: String, id: String) = if (username.isNotBlank()) "@$username" else callsign.ifBlank { id }
    val answer = CompletableDeferred<Boolean>()
    val question = BackupQuestion(
        name(file.claimedUsername, file.operatorCallsign, file.nodeId), name(prefs.claimedUsername, prefs.operatorCallsign, prefs.nodeId)
    ) { answer.complete(it) }
    try {
        _uiState.update { it.copy(backupQuestion = question) }
        return answer.await()
    } finally {
        _uiState.update { it.copy(backupQuestion = null) }
    }
}

private fun MeshViewModel.runFileBackup(status: String, onResult: (Boolean, String) -> Unit, work: suspend () -> Pair<Boolean, String>) {
    val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
        val (isDone, message) = work()
        _uiState.update { it.copy(backupStatusMessage = message) }
        onResult(isDone, message)
    }
    _uiState.update { it.copy(backupStatusMessage = status) }
    fileBackup.start(job)
}

private fun deleteUnfinished(place: BackupPlace) = try {
    place.delete()
} catch (e: Exception) {
    // The place does not allow it. The message says that nothing was saved.
}

private fun MeshViewModel.whoThisIs(): JSONObject {
    val state = _uiState.value
    val card = listOf(prefs.iceBloodType, prefs.iceAllergies, prefs.iceNotes, prefs.iceEmergencyContact)
    return PulseMeshBackupPayload(
        operatorCallsign = prefs.operatorCallsign,
        nodeId = state.localNodeId,
        claimedUsername = prefs.claimedUsername,
        ecPublicKey = prefs.ecPublicKey,
        ecPrivateKey = prefs.ecPrivateKey,
        iceMedicalInfo = (card + state.iceMedicalInfo).filter { it.isNotBlank() }.distinct().joinToString(" • "),
        meshChannel = prefs.meshChannel
    ).toJson().put(
        // Older versions read only "ice", which has it all in one line.
        "iceCard",
        JSONObject().put("blood", card[0]).put("allergies", card[1]).put("notes", card[2]).put("contact", card[3])
    )
}

private class CheckedBackup(val from: JSONObject, val account: SavedAccount?, val expired: Int)

private fun checkedBackup(place: BackupPlace, passphrase: String, copy: File, onStep: () -> Unit): CheckedBackup {
    place.read().use { from ->
        copy.outputStream().use { to ->
            val piece = ByteArray(64 * 1024)
            while (true) {
                val n = from.read(piece)
                if (n < 0) break
                to.write(piece, 0, n)
                onStep()
            }
        }
    }
    copy.inputStream().use { EncryptedBackupManager.open(it, passphrase).drain(onStep) }
    val now = System.currentTimeMillis()
    val threads = LinkedHashMap<String, MutableList<MeshPacket>>()
    val hashes = HashMap<String, String>()
    var expired = 0
    val head = copy.inputStream().use { file ->
        readBackup(EncryptedBackupManager.open(file, passphrase), media = null, onEntry = { threadId, entry ->
            onStep()
            val packet = backupEntry(entry)
            val list = threads.getOrPut(threadId) { mutableListOf() }
            if (packet.isOver(now)) expired++ else list += packet
            entry.optString("mediaHash").takeIf { it.isNotEmpty() }?.let { hashes[mediaKey(threadId, packet.id)] = it }
        })
    }
    return CheckedBackup(head.from, head.account?.let { SavedAccount(it, threads, hashes) }, expired)
}

private suspend fun MeshViewModel.restore(backup: CheckedBackup, copy: File, passphrase: String): Pair<Boolean, String> {
    val previousNodeId = _uiState.value.localNodeId.ifBlank { prefs.nodeId }
    val account = backup.account
    val done = RestoreCounts()
    val result = RestoredFile(expired = backup.expired)
    var problem: String? = null
    // The relay must not get a half restored account.
    backupSyncJob?.cancel()
    try {
        takeIdentity(PulseMeshBackupPayload.fromJson(backup.from), backup.from.optJSONObject("iceCard"))
        if (account != null) {
            val ids = restoreContactsAndSettings(account, done)
            val threads = entriesHere(account, ids, done)
            withContext(Dispatchers.IO) {
                addMessages(threads, result)
                copy.inputStream().use { addMedia(EncryptedBackupManager.open(it, passphrase), ids, result) }
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        problem = reason(e, say("Something went wrong on this phone.", "Κάτι πήγε στραβά σε αυτό το τηλέφωνο."))
    } catch (e: OutOfMemoryError) {
        problem = sayNoMemory()
    }
    bindSavedContacts()
    showIdentity(previousNodeId)
    refreshConversationsList()
    val isFlushed = withContext(Dispatchers.IO) { prefs.flush() }
    if (problem == null && !isFlushed) problem = sayNoSpace()
    scheduleAccountBackupSync()
    if (problem != null) {
        return false to say(
            "The backup is only partly restored: $problem Import the file again to finish. Nothing is added twice.",
            "Το αντίγραφο επαναφέρθηκε μόνο εν μέρει: $problem Εισαγάγετε ξανά το αρχείο για να ολοκληρωθεί. Τίποτα δεν προστίθεται δύο φορές."
        )
    }
    return (result.lost == 0 && result.mediaLost == 0) to restored(account, done, result)
}

/** What happened to the messages of a file and to their photos, recordings and files. */
private class RestoredFile(val expired: Int) {
    var total = 0
    var added = 0
    var lost = 0
    var media = 0
    var mediaLost = 0
}

private fun MeshViewModel.addMessages(threads: Map<String, List<MeshPacket>>, result: RestoredFile) {
    result.total = threads.values.sumOf { it.size }
    var tried = 0
    for ((threadId, entries) in threads) {
        for (piece in entries.chunked(ENTRIES_PER_PIECE)) {
            fileBackup.change {
                result.added += importEntries(mapOf(threadId to piece))
                tried += piece.size
                val status = say("Restoring messages: $tried of ${result.total}.", "Επαναφορά μηνυμάτων: $tried από ${result.total}.")
                _uiState.update { it.copy(backupStatusMessage = status) }
            }
        }
        val here = persistentChatManager.idsOf(threadId).toHashSet()
        result.lost += entries.count { entry -> entry.id !in here && here.none { it.startsWith(entry.id + "~") } }
    }
}

private fun MeshViewModel.addMedia(input: InputStream, ids: BackupIds, result: RestoredFile) {
    val blobs = MediaBlobStore(getApplication<Application>())
    val chats = persistentChatManager
    fun give(owner: MediaOwner, isMissing: (MeshPacket) -> Boolean, change: (MeshPacket) -> MeshPacket) =
        chats.restoreMedia(ids.threadHere(owner.threadId), owner.id, { owner.isOf(it) && isMissing(it) }, change)

    readBackup(input, onEntry = null, media = MediaReader(
        onText = { owners, text ->
            if (isInlineMedia(text)) fileBackup.change {
                result.media += owners.count { owner -> give(owner, { it.content == OMITTED_MEDIA }) { it.copy(content = text) } }
            }
        },
        onFile = { owners, sha, next ->
            fun lacksFile(owner: MediaOwner) = chats.familyOf(ids.threadHere(owner.threadId), owner.id)
                .any { owner.isOf(it) && !it.isUnsent && it.attachmentPath.isBlank() }
            val waiting = owners.filter { lacksFile(it) }
            if (waiting.isNotEmpty()) {
                val received = blobs.receive(sha) { fileBackup.change { next() } }
                try {
                    fileBackup.change {
                        val path = received?.let { blobs.keep(it, sha) }
                        if (path == null) result.mediaLost += waiting.size
                        else result.media += waiting.count { owner ->
                            give(owner, { it.attachmentPath.isBlank() }) {
                                it.copy(
                                    attachmentPath = path,
                                    attachmentName = it.attachmentName.ifBlank { owner.name },
                                    attachmentMime = it.attachmentMime.ifBlank { owner.mime },
                                    attachmentSizeBytes = if (it.attachmentSizeBytes > 0L) it.attachmentSizeBytes else owner.size
                                )
                            }
                        }
                    }
                } finally {
                    received?.delete()
                }
            }
        }
    ))
}

private fun MeshViewModel.takeIdentity(payload: PulseMeshBackupPayload, iceCard: JSONObject?) {
    if (payload.operatorCallsign.isNotBlank()) prefs.operatorCallsign = payload.operatorCallsign
    if (payload.nodeId.isNotBlank()) prefs.nodeId = payload.nodeId
    // Until everything is set, the new key must not count as one of the account that was here before.
    val username = payload.claimedUsername.ifBlank { prefs.claimedUsername }
    prefs.claimedUsername = ""
    val hasKeys = payload.ecPublicKey.isNotBlank() && payload.ecPrivateKey.isNotBlank()
    // With the same key the running conversations go on: they need their sessions.
    if (hasKeys && (payload.ecPublicKey != prefs.ecPublicKey || payload.ecPrivateKey != prefs.ecPrivateKey)) {
        prefs.ecPublicKey = payload.ecPublicKey
        prefs.ecPrivateKey = payload.ecPrivateKey
        prefs.fingerprint = TacticalE2eeManager.deriveFingerprint(payload.ecPublicKey)
        prefs.rotateSignedPreKey()
        securityController.clearAllRatchetSessions()
    }
    prefs.claimedUsername = username
    prefs.noteLocalAccount()
    if (iceCard != null) {
        fun saved(name: String, here: String) = iceCard.optString(name).ifBlank { here }
        prefs.iceBloodType = saved("blood", prefs.iceBloodType)
        prefs.iceAllergies = saved("allergies", prefs.iceAllergies)
        prefs.iceNotes = saved("notes", prefs.iceNotes)
        prefs.iceEmergencyContact = saved("contact", prefs.iceEmergencyContact)
    } else if (payload.iceMedicalInfo.isNotBlank()) {
        prefs.iceNotes = payload.iceMedicalInfo
    }
    // The channel and its passphrase belong together. See restoreContactsAndSettings.
    if (payload.meshChannel.isNotBlank() && !prefs.hasTeamPassphrase) prefs.meshChannel = payload.meshChannel
    _uiState.update { it.copy(iceMedicalInfo = payload.iceMedicalInfo.ifBlank { it.iceMedicalInfo }) }
}

/** Shows the restored identity and tells the phones nearby. */
private fun MeshViewModel.showIdentity(previousNodeId: String) {
    val prevNorm = normalizeId(previousNodeId)
    val newNorm = normalizeId(prefs.nodeId)
    val activeSpk = prefs.getActiveSignedPreKey()
    _uiState.update { cur ->
        val updatedNodes = cur.nodes
            .filterNot { !it.isSelf && prevNorm.isNotBlank() && prevNorm != newNorm && normalizeId(it.id) == prevNorm }
            .map { n -> if (n.isSelf) n.copy(id = prefs.nodeId, callsign = "${prefs.operatorCallsign} (Self)") else n }
        cur.copy(
            operatorCallsign = prefs.operatorCallsign,
            localNodeId = prefs.nodeId,
            claimedUsername = prefs.claimedUsername,
            ecPublicKey = prefs.ecPublicKey,
            ecFingerprint = prefs.fingerprint,
            signedPreKeyId = activeSpk?.spkId.orEmpty(),
            signedPreKeyPublicKey = activeSpk?.publicKeyBase64.orEmpty(),
            signedPreKeySignature = activeSpk?.signatureBase64.orEmpty(),
            iceBloodType = prefs.iceBloodType,
            iceAllergies = prefs.iceAllergies,
            iceNotes = prefs.iceNotes,
            iceEmergencyContact = prefs.iceEmergencyContact,
            meshChannel = prefs.meshChannel,
            nodes = updatedNodes,
            activePeerCount = updatedNodes.count { !it.isSelf }
        )
    }
    transitionLocalNodeIdentity(previousNodeId, prefs.nodeId, prefs.operatorCallsign)
}

private fun MeshViewModel.saved(written: WrittenBackup): String = listOfNotNull(
    say("Backup saved and checked.", "Το αντίγραφο αποθηκεύτηκε και ελέγχθηκε."),
    written.counts.run {
        say(
            "Chats: $chats. Messages: $messages. Contacts: $contacts. Groups: $groups. Photos, recordings and files: $media.",
            "Συνομιλίες: $chats. Μηνύματα: $messages. Επαφές: $contacts. Ομάδες: $groups. Φωτογραφίες, ηχογραφήσεις και αρχεία: $media."
        )
    },
    say(
        "Left out, because this phone cannot read them: messages ${written.unreadable}, files ${written.mediaMissing}.",
        "Έμειναν έξω, γιατί το τηλέφωνο δεν μπορεί να τα διαβάσει: μηνύματα ${written.unreadable}, αρχεία ${written.mediaMissing}."
    ).takeIf { written.unreadable + written.mediaMissing > 0 }
).joinToString(" ")

private fun MeshViewModel.restored(account: SavedAccount?, done: RestoreCounts, result: RestoredFile): String {
    val who = say("Restored ${prefs.operatorCallsign}.", "Επαναφέρθηκε: ${prefs.operatorCallsign}.")
    if (account == null) {
        return who + " " + say(
            "This file is from an older version or the web app. It holds no chats, contacts or groups.",
            "Το αρχείο είναι από παλιότερη έκδοση ή από την εφαρμογή web. Δεν έχει συνομιλίες, επαφές ή ομάδες."
        )
    }
    val here = contactsIn(accountSnapshotWithoutChats(), prefs.ecPublicKey)
    val contacts = contactsIn(account.root, prefs.ecPublicKey).count { it in here }
    val groupsHere = prefs.loadMeshGroups().map { it.groupId }.toSet()
    val saved = account.root.optJSONArray("groups")
    val groups = (0 until (saved?.length() ?: 0)).count { saved?.optJSONObject(it)?.optString("groupId")?.trim() in groupsHere }
    val known = result.total - result.added - result.lost
    return listOfNotNull(
        who,
        say(
            "Chats: ${done.threads}. Messages added: ${result.added}. Contacts: $contacts. Groups: $groups. Photos, recordings and files added: ${result.media}.",
            "Συνομιλίες: ${done.threads}. Νέα μηνύματα: ${result.added}. Επαφές: $contacts. Ομάδες: $groups. Νέες φωτογραφίες, ηχογραφήσεις και αρχεία: ${result.media}."
        ),
        say("Messages already here: $known.", "Μηνύματα που υπήρχαν ήδη: $known.").takeIf { known > 0 },
        say("Disappearing messages whose time is over: ${result.expired}.", "Μηνύματα που έληξαν: ${result.expired}.").takeIf { result.expired > 0 },
        say(
            "Not restored: messages ${result.lost}, files ${result.mediaLost}.",
            "Δεν επαναφέρθηκαν: μηνύματα ${result.lost}, αρχεία ${result.mediaLost}."
        ).takeIf { result.lost + result.mediaLost > 0 }
    ).joinToString(" ")
}

private fun MeshViewModel.notSaved(why: String) = say("Backup not saved.", "Το αντίγραφο δεν αποθηκεύτηκε.") + " " + why

private fun MeshViewModel.notRestored(why: String) = why + " " + say("Nothing was changed.", "Δεν άλλαξε τίποτα.")

private fun MeshViewModel.reason(e: Exception, other: String): String = when {
    e is NotABackupException -> say("This is not a PulseMesh backup file.", "Αυτό δεν είναι αρχείο αντιγράφου του PulseMesh.")
    e is IOException && "ENOSPC" in e.toString() + e.cause -> sayNoSpace()
    e is FileNotFoundException || e is SecurityException -> say("The file cannot be opened.", "Το αρχείο δεν ανοίγει.")
    else -> other
}

private fun MeshViewModel.sayNoSpace() = say("There is not enough free space.", "Δεν υπάρχει αρκετός ελεύθερος χώρος.")

private fun MeshViewModel.sayNoMemory() = say("This phone does not have enough memory for it.", "Το τηλέφωνο δεν έχει αρκετή μνήμη για αυτό.")

private fun MeshViewModel.sayNoPassphrase() =
    say("Enter the passphrase again, at least 8 characters.", "Γράψτε ξανά τη φράση πρόσβασης, τουλάχιστον 8 χαρακτήρες.")

private fun MeshViewModel.sayBusy() = say("Another backup or restore is still running.", "Εκτελείται ήδη άλλο αντίγραφο ή επαναφορά.")
