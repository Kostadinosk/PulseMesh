// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel

import com.kostadinosk.pulsemesh.model.WaypointType
import kotlinx.coroutines.flow.update

/**
 * The SOS alarms that were not cleared yet, by owner. The app has one banner, so when one alarm is cleared the
 * banner goes back to the latest of the others.
 */
internal class SosAlarms {
    /** [sentAtMs] is the signed time of the SOS, by the sender's clock. */
    private class Alarm(val text: String, val signerKey: String, val sentAtMs: Long, val earlier: List<Long>)

    private val active = LinkedHashMap<String, Alarm>()
    private val dismissed = HashSet<String>()

    /** The times of the SOS that were cleared, for the hotspot page: it has its own copy of the alert. */
    private val cleared = LinkedHashSet<Long>()

    /** Dismissals since the last alarm arrived or was cleared. */
    private var reveals = 0

    @Synchronized
    fun signerOf(owner: String): String? = active[owner]?.signerKey?.takeIf { it.isNotBlank() }

    @Synchronized
    fun sentAtOf(owner: String): Long? = active[owner]?.sentAtMs

    /** Every alarm raised with [signerKey], also under an ID that uses another key by now. */
    @Synchronized
    fun ownersSignedBy(signerKey: String): List<String> =
        if (signerKey.isBlank()) emptyList() else active.filterValues { it.signerKey == signerKey }.keys.toList()

    @Synchronized
    fun add(owner: String, text: String, signerKey: String, sentAtMs: Long = 0L) {
        reveals = 0
        val before = active.remove(owner)
        dismissed.remove(owner)
        cleared.remove(sentAtMs)
        active[owner] = Alarm(text, signerKey, sentAtMs, before?.let { it.earlier + it.sentAtMs }.orEmpty().takeLast(8))
        if (active.size > MAX_ALARMS) active.remove(active.keys.first())?.also { dismissed.retainAll(active.keys) }
    }

    @Synchronized
    fun remove(owner: String) {
        reveals = 0
        active.remove(owner)?.let { alarm -> (alarm.earlier + alarm.sentAtMs).forEach(::noteCleared) }
        dismissed.remove(owner)
    }

    /** Also for this phone's own SOS, which is not an alarm here. */
    @Synchronized
    fun noteCleared(sentAtMs: Long) {
        cleared.add(sentAtMs)
        if (cleared.size > MAX_ALARMS) cleared.remove(cleared.first())
    }

    @Synchronized
    fun clearedTimes(): List<Long> = cleared.toList()

    /** Every alarm that was not cleared, dismissed or not: owner, text and signed time. */
    @Synchronized
    fun all(): List<Triple<String, String, Long>> = active.map { Triple(it.key, it.value.text, it.value.sentAtMs) }

    /**
     * Only the alarm on screen: the user has not seen the others. But anyone can raise alarms under many keys, so the
     * [MAX_REVEALS]th dismissal in a row takes all signed ones that are waiting. They stay in the chat and on the
     * map, and the banner before it says how many there are. One that arrives later shows as usual. The SOS from this
     * phone's hotspot page is one at most, and is always shown.
     */
    @Synchronized
    fun dismiss(owner: String) {
        if (owner !in active) return
        dismissed.add(owner)
        if (++reveals >= MAX_REVEALS) dismissed.addAll(active.filterValues { it.signerKey.isNotBlank() }.keys)
    }

    /** How many alarms the next dismissal takes without showing them. */
    @Synchronized
    fun unshownOnNextDismiss(): Int =
        if (reveals != MAX_REVEALS - 1) 0
        else (active.filter { it.key !in dismissed && it.value.signerKey.isNotBlank() }.size - 1).coerceAtLeast(0)

    /**
     * Owner and text of the latest alarm the user has not dismissed. A signed one goes before one from the hotspot
     * page of this phone, so that a browser cannot push it off the screen.
     */
    @Synchronized
    fun latest(): Pair<String, String>? {
        val open = active.entries.filter { it.key !in dismissed }
        return (open.lastOrNull { it.value.signerKey.isNotBlank() } ?: open.lastOrNull())?.let { it.key to it.value.text }
    }

    private companion object {
        const val MAX_ALARMS = 100
        const val MAX_REVEALS = 3
    }
}

/** An SOS dated longer ago than this is old beside any later one. */
private const val FRESH_SOS_MS = 10 * 60_000L

/** An alarm dated further than this in our future came from a fast clock, which may be corrected by now. */
private const val CLOCK_SKEW_MS = 2 * 60_000L

/**
 * True for an SOS sent before the one already alarming for the same sender: a late or replayed copy. A recent one is
 * not old beside an alarm dated in our future, since the sender's clock was then set back.
 */
internal fun MeshViewModel.isOlderThanActiveSos(signer: SosSigner, sentAtMs: Long): Boolean {
    val now = System.currentTimeMillis()
    return (sosAlarms.ownersSignedBy(signer.key) + signer.owner).any {
        val active = sosAlarms.sentAtOf(it) ?: Long.MIN_VALUE
        active > sentAtMs && (sentAtMs < now - FRESH_SOS_MS || active <= now + CLOCK_SKEW_MS)
    }
}

/**
 * Removes the SOS pin of [owner], and the banner if it shows that SOS. Callsigns are not compared: anyone can
 * choose the same one.
 */
internal fun MeshViewModel.clearSosOf(owner: String) {
    sosAlarms.remove(owner)
    val next = sosAlarms.latest()
    _uiState.update { cur ->
        val showsIt = cur.incomingSosAlertNodeId == owner && cur.incomingSosAlert.isNotBlank()
        cur.copy(
            incomingSosAlert = if (showsIt) next?.second.orEmpty() else cur.incomingSosAlert,
            incomingSosAlertNodeId = if (showsIt && next != null) next.first else cur.incomingSosAlertNodeId,
            waypoints = cur.waypoints.filterNot {
                it.type == WaypointType.SOS && it.id.equals("SOS-$owner", ignoreCase = true)
            }
        )
    }
}
