// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel

import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.model.BatteryPowerProfile
import com.kostadinosk.pulsemesh.service.WireMeshPacket
import com.kostadinosk.pulsemesh.service.servers.IndependentServers
import com.kostadinosk.pulsemesh.service.servers.SERVERS_TRANSPORT
import com.kostadinosk.pulsemesh.service.servers.ServerContact
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/*
 * Where the independent servers (service/servers) meet the rest of the app. Each hook elsewhere is one line that names
 * [MeshViewModel.independentServers]. While the switch is off none of them does anything.
 */

/** What the user does in the settings block. */
sealed interface ServersAction {
    data class SetEnabled(val isOn: Boolean) : ServersAction
    data class Add(val address: String) : ServersAction
    data class Remove(val url: String) : ServersAction
    data class SetPulseMeshServerOff(val isOff: Boolean) : ServersAction
}

/** The way out of the app that [IndependentServers] sees. */
internal fun MeshViewModel.serversApp() = object : IndependentServers.App {
    private val vm = this@serversApp

    override fun publicKey() = prefs.ecPublicKey
    override fun privateKeys() = (listOf(prefs.ecPrivateKey) + prefs.previousPrivateKeys()).distinct()

    override fun contactOf(id: String): ServerContact? {
        if (id.isBlank() || prefs.peerIds.isUnknownContact(id)) return null
        val full = fullIdOf(id)
        if (isSendingPaused(full) || !isChosenContact(full)) return null
        val key = contactKeyOf(full)?.trim()?.takeIf { it != prefs.ecPublicKey && TacticalE2eeManager.isValidEcPublicKeyBase64(it) }
        return key?.let { ServerContact(full, it) }
    }

    override fun contacts(): List<ServerContact> =
        prefs.getAllPeerPublicKeys().keys.mapNotNull { contactOf(it) }.distinctBy { it.id }
            .sortedByDescending { persistentChatManager.getLastPacket("dm_" + prefs.peerIds.uiIdOf(it.id))?.timestamp ?: 0L }

    override fun isWaiting(packetId: String) = dtnCourierEngine.isQueued(packetId)

    override fun waitingPackets() = dtnController.activeBundles().filter { isOwn(it) }

    override fun preKey(): String {
        val active = prefs.getActiveSignedPreKey() ?: return ""
        return TacticalE2eeManager.buildKeyAnnouncePayload(prefs.ecPublicKey, active)
    }

    override fun onPreKey(contact: ServerContact, preKey: String) {
        val offered = TacticalE2eeManager.parseKeyAnnouncePayload(preKey) ?: return
        if (offered.identityPublicKeyBase64 != contact.key || prefs.getPeerSignedPreKey(contact.id)?.spkId == offered.spkId) return
        prefs.savePeerSignedPreKey(
            contact.id, contact.key, offered.spkId, offered.spkPublicKeyBase64, offered.spkSignatureBase64
        )
    }

    override fun encryptAgain(contact: ServerContact, packetId: String) = onMain { resyncUndeliveredOutgoingDmsForPeer(contact.id, packetId) }

    override fun onAccepted(packetId: String) = onMain { markOutgoingRelayed(packetId) }

    override fun onTooLarge(packetId: String) = onMain {
        _uiState.update {
            it.copy(
                dmSecurityErrorBanner = say(
                    "This message is too large for the independent servers. It waits for another connection.",
                    "Αυτό το μήνυμα είναι πολύ μεγάλο για τους ανεξάρτητους διακομιστές. Περιμένει άλλη σύνδεση."
                )
            )
        }
    }

    override fun deliver(packet: WireMeshPacket) =
        onMain { handleIncomingMeshPacket(packet.copy(dstNodeId = _uiState.value.localNodeId)) }

    override fun savesPower() = _uiState.value.batteryPowerProfile == BatteryPowerProfile.EXPEDITION

    private fun onMain(task: () -> Unit) {
        vm.viewModelScopeForServers.launch(Dispatchers.Main) { task() }
    }
}

private fun MeshViewModel.isOwn(packet: WireMeshPacket) =
    packet.hops == 0 && normalizeId(packet.srcNodeId) == normalizeId(_uiState.value.localNodeId)

/** Hook of `sendMeshPacketImpl`: this phone's own packets only, never what it passes on for others. */
internal fun MeshViewModel.offerToServers(packet: WireMeshPacket) {
    if (isOwn(packet)) independentServers.offer(packet)
}

/** Hook of `init`. Follows the internet switch and its automatic pause. */
internal fun MeshViewModel.startIndependentServers() {
    viewModelScopeForServers.launch {
        _uiState.map { it.isInternetEnabled }.distinctUntilChanged().collect { independentServers.setInternet(it) }
    }
    viewModelScopeForServers.launch {
        independentServers.state.collect { servers -> _uiState.update { it.copy(servers = servers) } }
    }
}

/** True if a message to [id] has no way out but a server: nobody was heard near this phone lately who could take it. */
internal fun MeshViewModel.waitsForServer(id: String): Boolean {
    // Not only for chosen contacts: writing to someone makes them one.
    if (!independentServers.isOn || autoHotspotNegotiator.hasHighSpeedLink() || contactKeyOf(id) == null) return false
    val since = System.currentTimeMillis() - NEARBY_MS
    return listOf(fileLink.heardOverWifi, fileLink.heardOverBluetooth).none { heard -> heard.values.any { it >= since } }
}

/** What came over a server can be days old, so it does not say that its sender is here now. */
internal fun seenAtMs(packet: WireMeshPacket, lastSeenMs: Long): Long = System.currentTimeMillis().let {
    if (packet.sourceTransport == SERVERS_TRANSPORT) minOf(it, maxOf(packet.timestamp, lastSeenMs)) else it
}

fun MeshViewModel.onServersAction(action: ServersAction) {
    when (action) {
        is ServersAction.SetEnabled -> independentServers.setEnabled(action.isOn)
        is ServersAction.Add -> independentServers.addServer(action.address)
        is ServersAction.Remove -> independentServers.removeServer(action.url)
        is ServersAction.SetPulseMeshServerOff -> {
            independentServers.setPulseMeshServerOff(action.isOff)
            // The address is blank from now on, and what is connected to it ends.
            _uiState.update { it.copy(usernameRelayUrl = prefs.usernameRelayUrl) }
            meshNetworkService.stop()
            meshNetworkService.start()
            meshNetworkService.refreshInternetState()
        }
    }
}
