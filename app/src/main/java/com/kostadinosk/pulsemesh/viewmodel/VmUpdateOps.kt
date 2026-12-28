// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel

import androidx.lifecycle.viewModelScope
import com.kostadinosk.pulsemesh.model.*
import com.kostadinosk.pulsemesh.service.ConnectionDoctor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// In-app update flow, split out of MeshViewModel.

internal fun MeshViewModel.checkForAppUpdateOnStartupImpl() {
    if (!_uiState.value.isInternetEnabled) {
        _uiState.update { it.copy(updateCheckStatus = say("Off-Grid Mode — Startup update check paused", "Λειτουργία εκτός δικτύου: ο έλεγχος ενημέρωσης στην εκκίνηση αναβλήθηκε")) }
        return
    }
    checkForAppUpdateNow(userInitiated = false)
}

internal fun MeshViewModel.dismissAvailableUpdateImpl() {
    val ver = _uiState.value.availableUpdate?.latestVersion.orEmpty()
    if (ver.isNotBlank()) updateBannerDismissedVersion = ver
    _uiState.update { it.copy(availableUpdate = null) }
}

internal fun MeshViewModel.selectUpdateFlavorImpl(flavor: String) {
    val norm = flavor.trim().lowercase()
    if (norm != "lite" && norm != "full") return
    _uiState.update { it.copy(selectedUpdateFlavor = norm) }
}

internal fun MeshViewModel.downloadAndInstallVerifiedUpdateImpl(preferredFlavor: String = _uiState.value.selectedUpdateFlavor) {
    val baseUpd = _uiState.value.availableUpdate ?: return
    val upd = baseUpd.forFlavor(preferredFlavor)
    viewModelScope.launch(Dispatchers.IO) {
        com.kostadinosk.pulsemesh.service.VerifiedApkUpdater.downloadVerifyAndInstall(
            context = getApplication(),
            update = upd
        )
    }
}

internal fun MeshViewModel.pauseUpdateDownloadImpl() {
    com.kostadinosk.pulsemesh.service.VerifiedApkUpdater.pauseDownload()
}
