// Copyright (c) 2027 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel

import androidx.lifecycle.viewModelScope
import com.kostadinosk.pulsemesh.service.MeshFloodController
import com.kostadinosk.pulsemesh.service.SendProbe
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import com.kostadinosk.pulsemesh.util.AppStrings
import com.kostadinosk.pulsemesh.viewmodel.controllers.ChunkedFileTransferManager
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

/** What sending and receiving files keeps between packets. */
internal class FileTransferLink {
    /**
     * Chunks of a file that was offered have their own allowance, above the pace of a sender: the general one of
     * 20 packets in 10 seconds would drop them. Nothing else is counted here.
     */
    val chunkAllowance = MeshFloodController(maxPacketsPerWindow = 400)

    /** Chunks whose offer is not here, so that a lost offer does not use up what its retry and other messages need. */
    val unmatchedAllowance = MeshFloodController(maxPacketsPerWindow = 400)

    /** The time for both allowances. Tests set this. */
    var floodClock: () -> Long = System::currentTimeMillis

    /** The wait between two chunks. Tests set this. */
    var pause: suspend (Long) -> Unit = { delay(it) }

    /** One file goes on air at a time, so that the receiver's allowance is enough. */
    val sending = Mutex()

    /** By entry: a file that is sent again stops the older try. */
    val jobs = ConcurrentHashMap<String, Job>()

    /** When a peer was last heard directly over Wi-Fi, and over Bluetooth, by its ID. */
    val heardOverWifi = ConcurrentHashMap<String, Long>()
    val heardOverBluetooth = ConcurrentHashMap<String, Long>()

    /** Null outside tests: then the hotspot says whether any Wi-Fi link is there. */
    var hasWifiLink: (() -> Boolean)? = null

    /** Who has confirmed a file of a group, by entry. */
    val groupConfirmations = ConcurrentHashMap<String, Set<String>>()
}

internal const val NEARBY_MS = 2 * 60_000L

/** The radios that the chunks of a file go over: those of who they are for. */
internal data class FileRoute(val wifi: Boolean, val bluetooth: Boolean) {
    /** Large chunks, fast, and the larger limit: only when nobody it is for needs Bluetooth. */
    val isFast get() = wifi && !bluetooth
}

internal fun MeshViewModel.noteHeardNearby(peerId: String, transport: String, hopCount: Int?, nowMs: Long) {
    if ((hopCount ?: 1) > 1) return
    val name = transport.uppercase()
    val heard = when {
        listOf("WIFI", "WI-FI", "NAN", "UDP", "LAN", "USB").any { name.contains(it) } -> fileLink.heardOverWifi
        name.contains("BLE") -> fileLink.heardOverBluetooth
        else -> return
    }
    val since = nowMs - NEARBY_MS
    val wasNearby = listOf(fileLink.heardOverWifi, fileLink.heardOverBluetooth).any { (it[peerId] ?: 0L) >= since }
    heard[peerId] = nowMs
    // A file that was refused because they were not there waits in the chat.
    if (!wasNearby) viewModelScope.launch(Dispatchers.Main) { sendWaitingFiles(peerId) }
}

private fun MeshViewModel.sendWaitingFiles(peerId: String) {
    for (thread in persistentChatManager.getAllThreadIds()) {
        val isTheirs = when {
            thread.startsWith("dm_") -> thread.removePrefix("dm_").let { isSameContact(it, peerId) && contactKeyOf(it) != null }
            thread.startsWith("group_") -> myGroup(thread.removePrefix("group_"))?.memberIds.orEmpty().any { isSameContact(it, peerId) }
            else -> false
        }
        if (!isTheirs) continue
        persistentChatManager.findPackets(thread) {
            !it.isIncoming && it.waitsForKey() && it.content.startsWith("[[PM_FILE]]:")
        }.filter { !it.isDelivered && !isOlderThanKeyChange(peerId, it) }.forEach { retrySendChatPacket(it) }
    }
}

/**
 * The radios for a file of [threadId], or null if it could only go over the internet relay, which carries no files.
 * Without internet mode, someone who was not heard lately may still be there: then both radios, at the Bluetooth limit.
 */
internal fun MeshViewModel.fileRoute(threadId: String): FileRoute? {
    val since = System.currentTimeMillis() - NEARBY_MS
    val hasWifi = fileLink.hasWifiLink?.invoke() ?: autoHotspotNegotiator.hasHighSpeedLink()
    val members = if (threadId.startsWith("group_")) myGroup(threadId.removePrefix("group_"))?.memberIds.orEmpty() else emptyList()
    fun isFor(id: String) = when {
        threadId.startsWith("dm_") -> isSameContact(id, threadId.removePrefix("dm_"))
        threadId.startsWith("group_") -> members.any { isSameContact(id, it) }
        else -> true
    }
    fun heard(map: Map<String, Long>) = map.filterValues { it >= since }.keys.filter { isFor(it) }
    val onWifi = if (hasWifi) heard(fileLink.heardOverWifi) else emptyList()
    val onBluetoothOnly = heard(fileLink.heardOverBluetooth).filter { id -> onWifi.none { isSameContact(it, id) } }
    return when {
        onWifi.isNotEmpty() || onBluetoothOnly.isNotEmpty() -> FileRoute(onWifi.isNotEmpty(), onBluetoothOnly.isNotEmpty())
        _uiState.value.isInternetEnabled -> null
        else -> FileRoute(wifi = hasWifi, bluetooth = true)
    }
}

/** One chunk, over the radios of its recipient: the router would take any Wi-Fi link there is. */
internal fun MeshViewModel.sendFileChunk(packet: WireMeshPacket, route: FileRoute) {
    val outgoing = buildOutgoingPacket(packet)
    packetTapForTest?.invoke(outgoing)
    if (route.wifi) autoHotspotNegotiator.sendCompactPacket(outgoing, useCompactBinary = true)
    if (route.bluetooth) {
        SendProbe.note(SendProbe.Link.BLUETOOTH, outgoing)
        offGridBleEngine.sendOverGatt(outgoing)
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

internal fun MeshViewModel.refuseLargeFile() = refuseFile(
    "File not sent: it is too large. Over Bluetooth a file can be up to 2 MB, over Wi-Fi up to 32 MB.",
    "Το αρχείο δεν στάλθηκε: είναι πολύ μεγάλο. Με Bluetooth ως 2 MB, με Wi-Fi ως 32 MB."
)

/** False, with a message to the person, if a file of [size] bytes would not arrive. Asked before anything is sent. */
internal fun MeshViewModel.checkFileCanArrive(threadId: String, size: Long): Boolean {
    val route = fileRoute(threadId)
    val limit = if (route?.isFast == true) ChunkedFileTransferManager.MAX_WIFI_BYTES
    else ChunkedFileTransferManager.MAX_BLUETOOTH_BYTES
    if (route == null && wouldLeaveNow(threadId)) {
        refuseFile(
            "File not sent: it would not arrive. Files go only to someone nearby over Wi-Fi or Bluetooth, not over the internet.",
            "Το αρχείο δεν στάλθηκε: δεν θα έφτανε. Τα αρχεία πηγαίνουν μόνο σε κάποιον κοντά με Wi-Fi ή Bluetooth, όχι μέσω διαδικτύου."
        )
        return false
    }
    // A file that only waits for a key can go over Wi-Fi later, so only the largest limit counts for it.
    if (size > if (route == null) ChunkedFileTransferManager.MAX_WIFI_BYTES else limit) {
        refuseLargeFile()
        return false
    }
    return true
}
