// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel

import com.kostadinosk.pulsemesh.model.MeshPacket
import com.kostadinosk.pulsemesh.model.PacketType
import com.kostadinosk.pulsemesh.service.SignedMeshPacketGuard
import com.kostadinosk.pulsemesh.service.SosLocation
import com.kostadinosk.pulsemesh.service.WebSubmittedPacket
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import com.kostadinosk.pulsemesh.util.AppStrings
import kotlinx.coroutines.flow.update

/*
 * SOS from the hotspot page. A browser has no key that other phones trust, so this phone sends its SOS, signed and in
 * its own name, and the text names both: "SOS from <browser> via <this phone>".
 *
 * Other phones keep one alarm per sender, and one signed clear ends it. So a clear is sent only when nothing is left
 * that this phone is calling for, and whatever is left is sent again.
 */

internal class PortalSos {
    class Call(val name: String, val text: String, val raisedAtMs: Long)

    /** What each browser session raised and did not cancel, oldest first. */
    val calls = LinkedHashMap<String, Call>()

    /** The text of this phone's own latest SOS, and when it was raised. */
    var ownPayload = ""
    var ownRaisedAtMs = 0L
}

/** The server always names the session. The node ID stands in only where there is none. */
private fun sessionOf(submitted: WebSubmittedPacket) = submitted.sessionKey.ifBlank { submitted.clientNodeId }

private const val MAX_PORTAL_NAME_CHARS = 40

/** "|" would start the medical notes, which the position parser does not read past. */
private fun plain(text: String) = text.replace('|', '/')

private fun MeshViewModel.portalHeading(name: String): String {
    val host = plain(_uiState.value.operatorCallsign)
    val guest = plain(name).take(MAX_PORTAL_NAME_CHARS)
    return AppStrings.tr(_uiState.value.appLanguage, "SOS from $guest via $host", "SOS από $guest μέσω $host")
}

/** Sends an SOS or its clear as this phone, signed here. */
private fun MeshViewModel.sendAsHost(type: String, payload: String, packetId: String, timestamp: Long) {
    val state = _uiState.value
    val position = if (type == "SOS") SosLocation.parse(payload) else null
    val packet = WireMeshPacket(
        packetId = packetId,
        srcNodeId = state.localNodeId,
        srcCallsign = state.operatorCallsign,
        dstNodeId = "ALL",
        type = type,
        payload = payload,
        ttl = com.kostadinosk.pulsemesh.mesh.MeshHops.DEFAULT_TTL,
        hops = 0,
        lat = position?.first,
        lng = position?.second,
        battery = state.realBatteryPercent,
        timestamp = timestamp,
        senderPubKey = prefs.ecPublicKey,
        srcUsername = state.claimedUsername
    )
    sendOmniPacket(
        if (prefs.ecPrivateKey.isBlank()) packet else SignedMeshPacketGuard.signPacketHeader(packet, prefs.ecPrivateKey)
    )
}

private fun MeshViewModel.showPortalAlarm(call: PortalSos.Call) {
    sosAlarms.add(PORTAL_SOS_OWNER, call.text, signerKey = "", sentAtMs = call.raisedAtMs)
    val (owner, shown) = sosAlarms.latest() ?: return
    _uiState.update { it.copy(incomingSosAlert = shown, incomingSosAlertNodeId = owner) }
}

internal fun MeshViewModel.raisePortalSos(submitted: WebSubmittedPacket, srcId: String, srcCallsign: String, now: Long) {
    val lat = submitted.lat
    val lng = submitted.lng
    val hasFix = lat != null && lng != null && lat in -90.0..90.0 && lng in -180.0..180.0 && (lat != 0.0 || lng != 0.0)
    // Receivers place the pin from the last position in the signed text, so it goes at the end, also when there is
    // none: a position typed into the message must not stand in.
    val position = " @ " + if (hasFix) SosLocation.label(lat!!, lng!!) else "NO GPS LOCK"
    val heading = portalHeading(srcCallsign)
    // The page sends its SOS text as "payload".
    val typed = plain(submitted.text.ifBlank { submitted.payload }.trim())
    val room = SosLocation.MAX_PAYLOAD_BYTES - SosLocation.LAST_KNOWN_RESERVE_BYTES -
        "$heading: $position".toByteArray(Charsets.UTF_8).size
    val content = heading + (if (typed.isBlank()) "" else ": " + SosLocation.shorten(typed, room)) + position

    val pkt = MeshPacket(
        id = submitted.packetId,
        sourceId = srcId,
        destId = "ALL",
        sourceCallsign = srcCallsign,
        type = PacketType.SOS,
        content = content,
        hops = 1,
        rssiDbm = -32,
        transport = "WEB PORTAL",
        rawHexBadge = "[SOS | ${badgeText(srcId)}->ALL | WEB PORTAL]",
        isIncoming = true,
        timestamp = now
    )
    persistentChatManager.savePacket("channel_primary", pkt)
    val session = sessionOf(submitted)
    portalSos.calls.remove(session)
    portalSos.calls[session] = PortalSos.Call(srcCallsign, content, now)
    _uiState.update { it.copy(packets = listOf(pkt) + it.packets, portalSosCount = portalSos.calls.size) }
    showPortalAlarm(portalSos.calls.getValue(session))
    audioService.playSosAlarmPulse()
    refreshConversationsList()
    sendAsHost("SOS", content, submitted.packetId, now)
    triggerHaptic(160)
}

/** False if this session has no open SOS. */
internal fun MeshViewModel.clearPortalSos(submitted: WebSubmittedPacket, srcCallsign: String): Boolean {
    val gone = portalSos.calls.remove(sessionOf(submitted))
    if (gone == null) {
        // Nothing is open at all (as after a restart): take the portal's banner off this screen only.
        if (portalSos.calls.isEmpty()) clearSosOf(PORTAL_SOS_OWNER)
        return false
    }
    // The pages drop this alert also while another one is still open.
    sosAlarms.noteCleared(gone.raisedAtMs)
    _uiState.update { it.copy(portalSosCount = portalSos.calls.size) }
    val left = portalSos.calls.values.lastOrNull()
    if (left == null) clearSosOf(PORTAL_SOS_OWNER) else showPortalAlarm(left)
    tellOthersAfterCancel(srcCallsign)
    return true
}

/** The host ends every open browser SOS, for a guest who left without cancelling. */
internal fun MeshViewModel.endPortalSos() {
    val last = portalSos.calls.values.lastOrNull() ?: return
    portalSos.calls.clear()
    _uiState.update { it.copy(portalSosCount = 0) }
    clearSosOf(PORTAL_SOS_OWNER)
    tellOthersAfterCancel(last.name)
    pulseMeshWebServer.notifyStateChanged()
}

private fun MeshViewModel.tellOthersAfterCancel(name: String) {
    val now = System.currentTimeMillis()
    val isHostCalling = _uiState.value.isSosActive
    if (portalSos.calls.isEmpty() && !isHostCalling) {
        val cancelled = AppStrings.tr(_uiState.value.appLanguage, "cancelled", "ακυρώθηκε")
        sendAsHost("SOS_CLEAR", "${portalHeading(name)}: $cancelled", "PKT#SOS_CLR_P_$now", now)
        return
    }
    // Something is still calling, so nothing is cancelled. Other phones may show the cancelled text: replace it.
    val guestsAt = resendPortalSos(after = now)
    if (isHostCalling && portalSos.ownPayload.isNotBlank()) {
        // Dated after the guests', so that receivers keep the host's own whichever arrives first.
        sendAsHost("SOS", asSentAgain(portalSos.ownPayload, portalSos.ownRaisedAtMs), "PKT#SOS_O_$now", guestsAt + 1)
    }
}

/** A text that is sent again gets the time of sending, so it says when its position was true. */
private fun MeshViewModel.asSentAgain(payload: String, raisedAtMs: Long): String = SosLocation.markLastKnown(
    payload,
    AppStrings.tr(_uiState.value.appLanguage, "last known", "τελευταία γνωστή"),
    java.text.SimpleDateFormat("HH:mm", java.util.Locale.US).format(java.util.Date(raisedAtMs))
)

/**
 * Sends the browsers' SOS that are still open, dated just later than [after] so that a clear of then spares them.
 * Returns that date.
 */
internal fun MeshViewModel.resendPortalSos(after: Long): Long {
    val timestamp = maxOf(System.currentTimeMillis(), after + 1)
    portalSos.calls.values.toList().forEachIndexed { i, call ->
        sendAsHost("SOS", asSentAgain(call.text, call.raisedAtMs), "PKT#SOS_P_${after}_$i", timestamp)
    }
    return timestamp
}
