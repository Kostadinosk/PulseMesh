// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel

import com.kostadinosk.pulsemesh.service.MeshFloodController
import com.kostadinosk.pulsemesh.util.AppStrings
import com.kostadinosk.pulsemesh.viewmodel.controllers.ChunkedFileTransferManager
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex

/** What sending and receiving files keeps between packets. */
internal class FileTransferLink {
    /**
     * Chunks of a file that was offered have their own allowance, above the pace of a sender: the general one of
     * 20 packets in 10 seconds would drop them. Nothing else is counted here.
     */
    val chunkAllowance = MeshFloodController(maxPacketsPerWindow = 400)

    /** The time for both allowances. Tests set this. */
    var floodClock: () -> Long = System::currentTimeMillis

    /** The wait between two chunks. Tests set this. */
    var pause: suspend (Long) -> Unit = { delay(it) }

    /** One file goes on air at a time, so that the receiver's allowance is enough. */
    val sending = Mutex()

    /** By entry: a file that is sent again stops the older try. */
    val jobs = ConcurrentHashMap<String, Job>()

    /** When a peer was last heard directly over Wi-Fi or Bluetooth, by its ID. */
    val heardNearby = ConcurrentHashMap<String, Long>()
}

private const val NEARBY_MS = 2 * 60_000L

internal fun MeshViewModel.noteHeardNearby(peerId: String, transport: String, hopCount: Int?, nowMs: Long) {
    if (transport.isBlank() || transport == "HYBRID CELL" || transport == "WEB PORTAL" || (hopCount ?: 1) > 1) return
    fileLink.heardNearby[peerId] = nowMs
}

/**
 * False if a file for [threadId] could only go over the internet relay, which carries no files: then it would not
 * arrive. Without internet mode nothing is known, and it goes to whoever is there.
 */
private fun MeshViewModel.isAnyoneNearby(threadId: String): Boolean {
    if (!_uiState.value.isInternetEnabled) return true
    if (autoHotspotNegotiator.hasHighSpeedLink() || offGridBleEngine.hasActiveL2capChannel()) return true
    val since = System.currentTimeMillis() - NEARBY_MS
    val heard = fileLink.heardNearby.filterValues { it >= since }.keys
    return when {
        threadId.startsWith("dm_") -> heard.any { isSameContact(it, threadId.removePrefix("dm_")) }
        threadId.startsWith("group_") -> {
            val members = myGroup(threadId.removePrefix("group_"))?.memberIds.orEmpty()
            heard.any { id -> members.any { isSameContact(id, it) } }
        }
        else -> heard.isNotEmpty()
    }
}

/** A file of a contact or group without a key waits in the chat: nothing of it leaves yet. */
private fun MeshViewModel.wouldLeaveNow(threadId: String): Boolean = when {
    threadId.startsWith("dm_") -> threadId.removePrefix("dm_").let { !isSendingPaused(it) && contactKeyOf(it) != null }
    threadId.startsWith("group_") -> !prefs.getGroupAesKey(threadId.removePrefix("group_")).isNullOrBlank()
    else -> true
}

internal fun MeshViewModel.refuseFile(en: String, el: String) {
    _uiState.update { it.copy(dmSecurityErrorBanner = AppStrings.tr(it.appLanguage, en, el)) }
}

/** False, with a message to the person, if a file of [size] bytes would not arrive. Asked before anything is sent. */
internal fun MeshViewModel.checkFileCanArrive(threadId: String, size: Long): Boolean {
    val isFast = autoHotspotNegotiator.hasHighSpeedLink()
    val limit = if (isFast) ChunkedFileTransferManager.MAX_WIFI_BYTES else ChunkedFileTransferManager.MAX_BLUETOOTH_BYTES
    if (size > limit) {
        refuseFile(
            "File not sent: it is too large. Over Bluetooth a file can be up to 2 MB, over Wi-Fi up to 32 MB.",
            "Το αρχείο δεν στάλθηκε: είναι πολύ μεγάλο. Με Bluetooth ως 2 MB, με Wi-Fi ως 32 MB."
        )
        return false
    }
    if (wouldLeaveNow(threadId) && !isAnyoneNearby(threadId)) {
        refuseFile(
            "File not sent: it would not arrive. Files go only to someone nearby over Wi-Fi or Bluetooth, not over the internet.",
            "Το αρχείο δεν στάλθηκε: δεν θα έφτανε. Τα αρχεία πηγαίνουν μόνο σε κάποιον κοντά με Wi-Fi ή Bluetooth, όχι μέσω διαδικτύου."
        )
        return false
    }
    return true
}
