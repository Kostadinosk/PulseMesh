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
    private class Alarm(val text: String, val signerKey: String)

    private val active = LinkedHashMap<String, Alarm>()
    private val dismissed = HashSet<String>()

    @Synchronized
    fun signerOf(owner: String): String? = active[owner]?.signerKey?.takeIf { it.isNotBlank() }

    /** Every alarm raised with [signerKey], also under an ID that uses another key by now. */
    @Synchronized
    fun ownersSignedBy(signerKey: String): List<String> =
        if (signerKey.isBlank()) emptyList() else active.filterValues { it.signerKey == signerKey }.keys.toList()

    @Synchronized
    fun add(owner: String, text: String, signerKey: String) {
        active.remove(owner)
        dismissed.remove(owner)
        active[owner] = Alarm(text, signerKey)
        if (active.size > MAX_ALARMS) active.remove(active.keys.first())?.also { dismissed.retainAll(active.keys) }
    }

    @Synchronized
    fun remove(owner: String) {
        active.remove(owner)
        dismissed.remove(owner)
    }

    @Synchronized
    fun dismissAll() {
        dismissed.addAll(active.keys)
    }

    /** Owner and text of the latest alarm the user has not dismissed. */
    @Synchronized
    fun latest(): Pair<String, String>? =
        active.entries.lastOrNull { it.key !in dismissed }?.let { it.key to it.value.text }

    private companion object {
        const val MAX_ALARMS = 100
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
