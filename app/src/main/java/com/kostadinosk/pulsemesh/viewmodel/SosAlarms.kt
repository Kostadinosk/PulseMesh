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
    private class Alarm(val text: String, val signerKey: String, val sentAtMs: Long)

    private val active = LinkedHashMap<String, Alarm>()
    private val dismissed = HashSet<String>()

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
        active.remove(owner)
        dismissed.remove(owner)
        active[owner] = Alarm(text, signerKey, sentAtMs)
        if (active.size > MAX_ALARMS) active.remove(active.keys.first())?.also { dismissed.retainAll(active.keys) }
    }

    @Synchronized
    fun remove(owner: String) {
        active.remove(owner)
        dismissed.remove(owner)
    }

    /** Only the alarm on screen: the user has not seen the others. */
    @Synchronized
    fun dismiss(owner: String) {
        if (owner in active) dismissed.add(owner)
    }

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
    }
}

/** An SOS dated this recently is never old: its sender's clock may have been set back since the last one. */
private const val FRESH_SOS_MS = 10 * 60_000L

/** True for an SOS sent well before the one already alarming for the same sender: a late or replayed copy. */
internal fun MeshViewModel.isOlderThanActiveSos(signer: SosSigner, sentAtMs: Long): Boolean =
    sentAtMs < System.currentTimeMillis() - FRESH_SOS_MS && (sosAlarms.ownersSignedBy(signer.key) + signer.owner)
        .any { (sosAlarms.sentAtOf(it) ?: Long.MIN_VALUE) > sentAtMs }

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
