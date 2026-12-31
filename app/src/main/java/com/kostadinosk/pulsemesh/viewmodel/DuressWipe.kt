// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel

import android.app.Application
import android.content.Context
import androidx.core.app.NotificationManagerCompat
import com.kostadinosk.pulsemesh.data.db.MediaBlobStore
import java.io.File
import kotlinx.coroutines.flow.update

/** The emergency wipe: chats, contacts, keys, files, notifications and what the screens hold. */
internal fun MeshViewModel.wipeForDuress() {
    val app = getApplication<Application>()
    // First: a backup or a restore that is running must neither save the real chats nor bring them back.
    fileBackup.stop()
    backupSyncJob?.cancel()
    relayIdentityCheck?.cancel()
    isRelayIdentityChecked = false
    pendingAckFailoverJobs.values.forEach { it.cancel() }
    pendingAckFailoverJobs.clear()

    persistentChatManager.wipeAllHistoryForDuress()
    prefs.wipeSensitiveVaultForDuress()
    independentServers.wipe(withSettings = true)
    // Nothing may link the new identity to the wiped one.
    announcedIdentity = AnnouncedIdentity.of(prefs)
    dtnController.wipeAll()
    securityController.clearAllRatchetSessions()
    securityController.forgetOpenedFirstMessages()
    pulseMeshWebServer.forgetGuests()
    pulseMeshWebServer.forgetSharedFiles()
    peersBackingMap.clear()
    peerIdentity.clearGroups()
    unreadCountsByThread.clear()

    MediaBlobStore(app).wipeAllBlobs()
    // Attachments, voice notes, exports, shared files and the map tiles, which show where the phone was.
    (listOf("pulsemesh_shared_files", "exports", "osm_tiles").map { File(app.filesDir, it) } + app.cacheDir)
        .forEach { dir -> dir.walkBottomUp().filter { it.isFile }.forEach { it.delete() } }
    app.getSharedPreferences("pulsemesh_decoy_notes", Context.MODE_PRIVATE).edit().clear().commit()

    _uiState.update { cur ->
        cur.copy(
            localNodeId = prefs.nodeId,
            operatorCallsign = prefs.operatorCallsign,
            ecPublicKey = prefs.ecPublicKey,
            ecFingerprint = prefs.fingerprint,
            localPairLinkSecret = prefs.getOrCreateLocalPairLinkSecret(),
            signedPreKeyId = prefs.getActiveSignedPreKey()?.spkId.orEmpty(),
            signedPreKeyPublicKey = prefs.getActiveSignedPreKey()?.publicKeyBase64.orEmpty(),
            signedPreKeySignature = prefs.getActiveSignedPreKey()?.signatureBase64.orEmpty(),
            claimedUsername = "",
            isUsernameOnHold = false,
            pendingUsernameHold = "",
            hasAccountPin = false,
            accountRecoveryKey = "",
            unsavedRecoveryKey = "",
            needsSignInAgain = false,
            needsKeyRotationFinish = false,
            usernameAuthStatus = "",
            usernameConnectStatus = "",
            usernamePopupTitle = "",
            usernamePopupMessage = "",
            showUsernamePopup = false,
            lastAccountBackupSyncStatus = "",
            backupStatusMessage = "",
            backupQuestion = null,
            meshChannel = prefs.meshChannel,
            meshPassphrase = prefs.meshPassphrase,
            nodes = cur.nodes.filter { it.isSelf },
            activePeerCount = 0,
            selectedNode = null,
            selectedThreadId = null,
            activeThreadPackets = emptyList(),
            hasOlderMessages = false,
            conversations = emptyList(),
            packets = emptyList(),
            searchQuery = "",
            inChatSearchQuery = "",
            inChatSearchResults = emptyList(),
            replyingToPacket = null,
            editingPacket = null,
            pendingChangeIds = emptySet(),
            typingPeersByThread = emptyMap(),
            fileTransfers = emptyMap(),
            sharedFiles = emptyList(),
            oldChatQuestion = null,
            meshGroups = emptyList(),
            groupRequests = emptyList(),
            pendingDtnCount = 0,
            breadcrumbs = emptyList(),
            waypoints = emptyList(),
            perThreadBurnTtlMap = emptyMap(),
            iceBloodType = "",
            iceAllergies = "",
            iceNotes = "",
            iceEmergencyContact = "",
            iceMedicalInfo = "",
            geofenceEnabled = false,
            geofenceLat = 0.0,
            geofenceLng = 0.0,
            incomingSosAlert = "",
            incomingSosAlertNodeId = "",
            activeSpeakingBanner = "",
            remoteCallerId = "",
            remoteCallerName = "",
            dmSecurityErrorBanner = "",
            callNotice = ""
        )
    }
    meshNetworkService.refreshUsernameInboxListener()
    refreshConversationsList()
    // Last: neither may stop the wipe if it fails.
    NotificationManagerCompat.from(app).cancelAll()
    pulseMeshWebServer.stop()
}

internal fun MeshViewModel.removeDuressPin() {
    prefs.duressPinHash = ""
    prefs.isDuressPinRemovedNoticePending = true
    _uiState.update { it.copy(hasDuressPin = false, showDuressPinRemovedNotice = true) }
}

fun MeshViewModel.dismissDuressPinRemovedNotice() {
    prefs.isDuressPinRemovedNoticePending = false
    _uiState.update { it.copy(showDuressPinRemovedNotice = false) }
}
