// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.ui.screens

import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kostadinosk.pulsemesh.model.ChipsetProfile
import com.kostadinosk.pulsemesh.model.DeviceCatalog
import com.kostadinosk.pulsemesh.model.LocationShareMode
import com.kostadinosk.pulsemesh.model.PhoneModelProfile
import com.kostadinosk.pulsemesh.ui.components.AeroGlossBadgeIcon
import com.kostadinosk.pulsemesh.ui.components.ProMeshRssiChartCard
import com.kostadinosk.pulsemesh.R
import com.kostadinosk.pulsemesh.ui.theme.*
import com.kostadinosk.pulsemesh.util.AppStrings
import com.kostadinosk.pulsemesh.util.AppTheme
import com.kostadinosk.pulsemesh.viewmodel.MeshUiState

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    state: MeshUiState,
    onToggleSimpleMode: () -> Unit,
    onToggleTransportMode: () -> Unit,
    onSelectPhoneProfile: (PhoneModelProfile) -> Unit,
    onAutoMatchHardware: () -> Unit,
    onRegenerateNodeId: () -> Unit,
    onUpdateCallsign: (String) -> Unit,
    onUpdateMeshChannel: (String) -> Unit,
    onPingMeshNow: () -> Unit,
    onRequestGpsPermission: () -> Unit,
    onSetManualLocation: (Double, Double) -> Unit,
    onOpenSetupWizard: () -> Unit,
    onVerifyRoot: () -> Unit = {},
    onToggleInternetEnabled: () -> Unit = {},
    onToggleSpokenCallerId: () -> Unit = {},
    onReconnectRelay: () -> Unit = {},
    onRotateKeys: () -> Unit = {},
    onToggleHotspot: () -> Unit = {},
    onHostHotspot: () -> Unit = {},
    onJoinHotspot: () -> Unit = {},
    onStopHotspot: () -> Unit = {},
    onForceGattReDiscovery: () -> Unit = {},
    onToggleBroadcastCoarseLocation: () -> Unit = {},
    onSelectLocationShareMode: (LocationShareMode) -> Unit = {},
    onUpdateMeshPassphrase: (String) -> Unit = {},
    onToggleHotspotAutoPopup: (Boolean) -> Unit = {},
    onRunMeshLinkSweep: () -> Unit = {},
    onSelectAutoCheckInInterval: (Int) -> Unit = {},
    onToggleLightMode: () -> Unit = {},
    onSelectAppTheme: (AppTheme) -> Unit = {},
    onClaimOrRecoverUsername: (String, String, String, Boolean, (Boolean, String) -> Unit) -> Unit = { _, _, _, _, _ -> },
    onUpdateUsernameRelayUrl: (String, (Boolean, String) -> Unit) -> Unit = { _, _ -> },
    onSyncAccountBackupNow: ((Boolean, String) -> Unit) -> Unit = {},
    onToggleBackgroundRelayService: () -> Unit = {},
    onToggleVolumeButtonPtt: () -> Unit = {},
    onToggleRadioVoxBridge: () -> Unit = {},
    onToggleDeadReckoning: () -> Unit = {},
    onToggleBreadcrumbRecording: () -> Unit = {},
    onClearBreadcrumbTrail: () -> Unit = {},
    onShareBreadcrumbTrail: () -> Unit = {},
    onBroadcastOfflineMapTiles: () -> Unit = {},
    onTransmitKeyVerifyChirp: () -> Unit = {},
    onCycleMessageBurnTtl: () -> Unit = {},
    onSetDuressPin: (String) -> Boolean = { false },
    onTriggerDuressWipe: (String) -> Boolean = { false },
    onExportGpx: () -> String = { "" },
    onImportGpx: (String) -> Int = { 0 },
    onToggleWebPortal: () -> Unit = {},
    onDeleteAccountInfo: (username: String, pin: String, recoveryKey: String) -> Pair<Boolean, String> = { _, _, _ -> Pair(false, "") },
    onSetAppLanguage: (String) -> Unit = {},
    onShareLocalFile: (String, String, ByteArray) -> Boolean = { _, _, _ -> false },
    onDeleteSharedFile: (String) -> Unit = {},
    onSendQuickStatus: (com.kostadinosk.pulsemesh.model.QuickStatusCode) -> Unit = {},
    onToggleQuickStatusVoice: () -> Unit = {},
    onSaveIceMedicalCard: (String, String, String) -> Unit = { _, _, _ -> },
    onSetDeadManSwitchMinutes: (Int) -> Unit = {},
    onCheckInDeadManSwitch: () -> Unit = {},
    onConfigureGeofence: (Boolean, Int) -> Unit = { _, _ -> },
    onToggleExpeditionMode: () -> Unit = {},
    onToggleExpeditionAutoBelow20: () -> Unit = {},
    onExportTripArchive: () -> String = { "" },
    onBuildInstantJoinQr: () -> String = { "" },
    onImportInstantJoinQr: (String) -> Pair<Boolean, String> = { Pair(false, "") },
    onSetDecoyPin: (String) -> Boolean = { false },
    onTriggerDecoyMode: (String) -> Boolean = { false },
    onCheckForUpdateNow: () -> Unit = {},
    onToggleBell202Modem: () -> Unit = {},
    onTransmitBell202Chirp: () -> Unit = {},
    onPurgePhantomPeers: () -> Unit = {},
    onSetShowTacticalHud: (Boolean) -> Unit = {},
    onSetBatteryPowerProfile: (com.kostadinosk.pulsemesh.model.BatteryPowerProfile) -> Unit = {},
    onSetAppLockTimeout: (com.kostadinosk.pulsemesh.crypto.AppLockTimeout) -> Unit = {},
    onSetAppLockPin: (String) -> Unit = {},
    onSetBiometricUnlock: (Boolean) -> Unit = {},
    onClearAppLock: () -> Unit = {},
    onOpenQrScanner: () -> Unit = {},
    onStartVerifiedUpdate: () -> Unit = {},
    onToggleLoraBridge: () -> Unit = {},
    onSelectLoraProtocol: (com.kostadinosk.pulsemesh.service.LoraProtocol) -> Unit = {},
    onScanLoraDevices: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val p = LocalPulsePalette.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val cardShape = tacticalCardShape(state.isSimpleMode, p.isOriginal, p.isAero)
    val btnShape = tacticalButtonShape(state.isSimpleMode, p.isOriginal, p.isAero)
    val isLightMode = state.appTheme == AppTheme.TACTICAL_LIGHT
    val isOriginalTheme = state.appTheme == AppTheme.ORIGINAL
    val isDarkAeroTheme = state.appTheme == AppTheme.FRUTIGER_AERO_DARK
    val isAeroTheme = state.appTheme == AppTheme.FRUTIGER_AERO || isDarkAeroTheme
    val scrollState = rememberScrollState()
    val editCallsignDialogState = remember { mutableStateOf(false) }
    var editCallsignDialog by editCallsignDialogState
    val tempCallsignState = remember { mutableStateOf(state.operatorCallsign) }
    var tempCallsign by tempCallsignState
    val showDuressDialogState = remember { mutableStateOf(false) }
    var showDuressDialog by showDuressDialogState
    val duressPinInputState = remember { mutableStateOf("") }
    var duressPinInput by duressPinInputState
    val duressFeedbackState = remember { mutableStateOf("") }
    var duressFeedback by duressFeedbackState
    val showGpxDialogState = remember { mutableStateOf(false) }
    var showGpxDialog by showGpxDialogState
    val gpxTextInputState = remember { mutableStateOf("") }
    var gpxTextInput by gpxTextInputState
    val gpxFeedbackState = remember { mutableStateOf("") }
    var gpxFeedback by gpxFeedbackState

    val editChannelDialogState = remember { mutableStateOf(false) }
    var editChannelDialog by editChannelDialogState
    val tempChannelState = remember { mutableStateOf(state.meshChannel) }
    var tempChannel by tempChannelState

    val editPassphraseDialogState = remember { mutableStateOf(false) }
    var editPassphraseDialog by editPassphraseDialogState
    val tempPassphraseState = remember { mutableStateOf(state.meshPassphrase) }
    var tempPassphrase by tempPassphraseState

    val manualGpsDialogState = remember { mutableStateOf(false) }
    var manualGpsDialog by manualGpsDialogState
    val manualLatTextState = remember { mutableStateOf(state.userLatitude?.toString() ?: "37.7749") }
    var manualLatText by manualLatTextState
    val manualLonTextState = remember { mutableStateOf(state.userLongitude?.toString() ?: "-122.4194") }
    var manualLonText by manualLonTextState

    val showProfilePickerModalState = remember { mutableStateOf(false) }
    var showProfilePickerModal by showProfilePickerModalState
    val showUsernameAccountDialogState = remember { mutableStateOf(false) }
    var showUsernameAccountDialog by showUsernameAccountDialogState
    val accountDialogRecoveryModeState = remember { mutableStateOf(false) }
    var accountDialogRecoveryMode by accountDialogRecoveryModeState
    val accountDialogRecoveryWithKeyState = remember { mutableStateOf(false) }
    var accountDialogRecoveryWithKey by accountDialogRecoveryWithKeyState
    val accountUsernameInputState = remember(state.claimedUsername) { mutableStateOf(state.claimedUsername) }
    var accountUsernameInput by accountUsernameInputState
    val showRelayUrlDialogState = remember { mutableStateOf(false) }
    var showRelayUrlDialog by showRelayUrlDialogState
    val relayUrlInputState = remember(state.usernameRelayUrl) { mutableStateOf(state.usernameRelayUrl) }
    var relayUrlInput by relayUrlInputState
    val relayDialogFeedbackState = remember { mutableStateOf("") }
    var relayDialogFeedback by relayDialogFeedbackState
    val accountPinInputState = remember { mutableStateOf("") }
    var accountPinInput by accountPinInputState
    val accountRecoveryKeyInputState = remember { mutableStateOf("") }
    var accountRecoveryKeyInput by accountRecoveryKeyInputState
    val accountDialogStatusState = remember { mutableStateOf("") }
    var accountDialogStatus by accountDialogStatusState
    val accountDialogSuccessState = remember { mutableStateOf(false) }
    var accountDialogSuccess by accountDialogSuccessState
    val showDeleteAccountDialogState = remember { mutableStateOf(false) }
    var showDeleteAccountDialog by showDeleteAccountDialogState
    val deleteAccountUsernameInputState = remember(state.claimedUsername) { mutableStateOf(state.claimedUsername) }
    var deleteAccountUsernameInput by deleteAccountUsernameInputState
    val deleteAccountPinInputState = remember { mutableStateOf("") }
    var deleteAccountPinInput by deleteAccountPinInputState
    val deleteAccountRecoveryInputState = remember { mutableStateOf("") }
    var deleteAccountRecoveryInput by deleteAccountRecoveryInputState
    val deleteAccountFeedbackState = remember { mutableStateOf("") }
    var deleteAccountFeedback by deleteAccountFeedbackState
    val deleteAccountErrorState = remember { mutableStateOf("") }
    var deleteAccountError by deleteAccountErrorState

    // Horizontal Expandable Topic Lanes state (defaults to APPEARANCE)
    val selectedLaneState = remember { mutableStateOf("APPEARANCE") }
    var selectedLane by selectedLaneState
    val iceBloodInputState = remember(state.iceBloodType) { mutableStateOf(state.iceBloodType) }
    var iceBloodInput by iceBloodInputState
    val iceAllergiesInputState = remember(state.iceAllergies) { mutableStateOf(state.iceAllergies) }
    var iceAllergiesInput by iceAllergiesInputState
    val iceContactInputState = remember(state.iceEmergencyContact) { mutableStateOf(state.iceEmergencyContact) }
    var iceContactInput by iceContactInputState
    val iceSavedNoticeState = remember { mutableStateOf("") }
    var iceSavedNotice by iceSavedNoticeState
    val shareFileNameInputState = remember { mutableStateOf("field-note.txt") }
    var shareFileNameInput by shareFileNameInputState
    val shareFileTextInputState = remember { mutableStateOf("") }
    var shareFileTextInput by shareFileTextInputState
    val shareFileNoticeState = remember { mutableStateOf("") }
    var shareFileNotice by shareFileNoticeState
    val tripExportNoticeState = remember { mutableStateOf("") }
    var tripExportNotice by tripExportNoticeState
    val joinQrImportInputState = remember { mutableStateOf("") }
    var joinQrImportInput by joinQrImportInputState
    val joinQrFeedbackState = remember { mutableStateOf("") }
    var joinQrFeedback by joinQrFeedbackState
    val showInstantJoinQrDialogState = remember { mutableStateOf(false) }
    var showInstantJoinQrDialog by showInstantJoinQrDialogState
    val decoyPinInputState = remember { mutableStateOf("") }
    var decoyPinInput by decoyPinInputState
    val decoyFeedbackState = remember { mutableStateOf("") }
    var decoyFeedback by decoyFeedbackState

    val isGreek = state.appLanguage == "el"

    Column(
        modifier = modifier
            .fillMaxSize()
            .aeroCanvasBackground(p)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .navigationBarsPadding()
            .verticalScroll(scrollState)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
    SettingsModePill(state = state, onToggleSimpleMode = onToggleSimpleMode, modifier = modifier)
    SettingsLaneTopics(state = state, modifier = modifier, selectedLaneState = selectedLaneState)
    SettingsAppearance(state = state, onRotateKeys = onRotateKeys, onToggleLightMode = onToggleLightMode, onSelectAppTheme = onSelectAppTheme, onToggleVolumeButtonPtt = onToggleVolumeButtonPtt, onSetAppLanguage = onSetAppLanguage, onSetShowTacticalHud = onSetShowTacticalHud, onSetBatteryPowerProfile = onSetBatteryPowerProfile, onSetAppLockTimeout = onSetAppLockTimeout, onSetAppLockPin = onSetAppLockPin, onSetBiometricUnlock = onSetBiometricUnlock, onClearAppLock = onClearAppLock, modifier = modifier, selectedLaneState = selectedLaneState)
    SettingsProConsole(state = state, onOpenSetupWizard = onOpenSetupWizard, onToggleSpokenCallerId = onToggleSpokenCallerId, onReconnectRelay = onReconnectRelay, modifier = modifier, editChannelDialogState = editChannelDialogState, tempChannelState = tempChannelState, selectedLaneState = selectedLaneState)
    SettingsHotspot(state = state, onPingMeshNow = onPingMeshNow, onToggleInternetEnabled = onToggleInternetEnabled, onHostHotspot = onHostHotspot, onJoinHotspot = onJoinHotspot, onStopHotspot = onStopHotspot, onForceGattReDiscovery = onForceGattReDiscovery, onToggleHotspotAutoPopup = onToggleHotspotAutoPopup, onToggleWebPortal = onToggleWebPortal, onToggleLoraBridge = onToggleLoraBridge, onSelectLoraProtocol = onSelectLoraProtocol, onScanLoraDevices = onScanLoraDevices, modifier = modifier, selectedLaneState = selectedLaneState)
    SettingsPowerHardware(state = state, onAutoMatchHardware = onAutoMatchHardware, onToggleExpeditionMode = onToggleExpeditionMode, onToggleExpeditionAutoBelow20 = onToggleExpeditionAutoBelow20, modifier = modifier, showProfilePickerModalState = showProfilePickerModalState, selectedLaneState = selectedLaneState)
    SettingsSafety(state = state, onRunMeshLinkSweep = onRunMeshLinkSweep, onSelectAutoCheckInInterval = onSelectAutoCheckInInterval, onSendQuickStatus = onSendQuickStatus, onToggleQuickStatusVoice = onToggleQuickStatusVoice, onSaveIceMedicalCard = onSaveIceMedicalCard, onSetDeadManSwitchMinutes = onSetDeadManSwitchMinutes, onCheckInDeadManSwitch = onCheckInDeadManSwitch, onConfigureGeofence = onConfigureGeofence, modifier = modifier, selectedLaneState = selectedLaneState, iceBloodInputState = iceBloodInputState, iceAllergiesInputState = iceAllergiesInputState, iceContactInputState = iceContactInputState, iceSavedNoticeState = iceSavedNoticeState)
    SettingsSecurity(state = state, onRotateKeys = onRotateKeys, onSelectLocationShareMode = onSelectLocationShareMode, onSetDecoyPin = onSetDecoyPin, onTriggerDecoyMode = onTriggerDecoyMode, modifier = modifier, editPassphraseDialogState = editPassphraseDialogState, tempPassphraseState = tempPassphraseState, selectedLaneState = selectedLaneState, decoyPinInputState = decoyPinInputState, decoyFeedbackState = decoyFeedbackState)
    SettingsIdentity(state = state, onRegenerateNodeId = onRegenerateNodeId, onSyncAccountBackupNow = onSyncAccountBackupNow, onBuildInstantJoinQr = onBuildInstantJoinQr, onImportInstantJoinQr = onImportInstantJoinQr, onOpenQrScanner = onOpenQrScanner, modifier = modifier, editCallsignDialogState = editCallsignDialogState, tempCallsignState = tempCallsignState, showUsernameAccountDialogState = showUsernameAccountDialogState, accountDialogRecoveryModeState = accountDialogRecoveryModeState, accountUsernameInputState = accountUsernameInputState, showRelayUrlDialogState = showRelayUrlDialogState, relayUrlInputState = relayUrlInputState, relayDialogFeedbackState = relayDialogFeedbackState, accountPinInputState = accountPinInputState, accountRecoveryKeyInputState = accountRecoveryKeyInputState, accountDialogStatusState = accountDialogStatusState, selectedLaneState = selectedLaneState, joinQrImportInputState = joinQrImportInputState, joinQrFeedbackState = joinQrFeedbackState, showInstantJoinQrDialogState = showInstantJoinQrDialogState)
    SettingsMaps(state = state, onRequestGpsPermission = onRequestGpsPermission, modifier = modifier, manualGpsDialogState = manualGpsDialogState, selectedLaneState = selectedLaneState)
    SettingsFiles(state = state, onExportGpx = onExportGpx, onShareLocalFile = onShareLocalFile, onDeleteSharedFile = onDeleteSharedFile, onExportTripArchive = onExportTripArchive, modifier = modifier, selectedLaneState = selectedLaneState, shareFileNameInputState = shareFileNameInputState, shareFileTextInputState = shareFileTextInputState, shareFileNoticeState = shareFileNoticeState, tripExportNoticeState = tripExportNoticeState)
    SettingsRelayAudio(state = state, onToggleBackgroundRelayService = onToggleBackgroundRelayService, onToggleVolumeButtonPtt = onToggleVolumeButtonPtt, onToggleRadioVoxBridge = onToggleRadioVoxBridge, onToggleDeadReckoning = onToggleDeadReckoning, onToggleBreadcrumbRecording = onToggleBreadcrumbRecording, onClearBreadcrumbTrail = onClearBreadcrumbTrail, onShareBreadcrumbTrail = onShareBreadcrumbTrail, onBroadcastOfflineMapTiles = onBroadcastOfflineMapTiles, onTransmitKeyVerifyChirp = onTransmitKeyVerifyChirp, onCycleMessageBurnTtl = onCycleMessageBurnTtl, onExportGpx = onExportGpx, onDeleteAccountInfo = onDeleteAccountInfo, onBuildInstantJoinQr = onBuildInstantJoinQr, onCheckForUpdateNow = onCheckForUpdateNow, onToggleBell202Modem = onToggleBell202Modem, onTransmitBell202Chirp = onTransmitBell202Chirp, onPurgePhantomPeers = onPurgePhantomPeers, onStartVerifiedUpdate = onStartVerifiedUpdate, modifier = modifier, showDuressDialogState = showDuressDialogState, duressPinInputState = duressPinInputState, duressFeedbackState = duressFeedbackState, showGpxDialogState = showGpxDialogState, gpxTextInputState = gpxTextInputState, gpxFeedbackState = gpxFeedbackState, showDeleteAccountDialogState = showDeleteAccountDialogState, deleteAccountUsernameInputState = deleteAccountUsernameInputState, deleteAccountPinInputState = deleteAccountPinInputState, deleteAccountRecoveryInputState = deleteAccountRecoveryInputState, deleteAccountFeedbackState = deleteAccountFeedbackState, deleteAccountErrorState = deleteAccountErrorState, selectedLaneState = selectedLaneState, showInstantJoinQrDialogState = showInstantJoinQrDialogState)
    }

    SettingsProfilePickerDialog(state = state, onSelectPhoneProfile = onSelectPhoneProfile, modifier = modifier, showProfilePickerModalState = showProfilePickerModalState)
    SettingsCallsignDialog(state = state, onUpdateCallsign = onUpdateCallsign, modifier = modifier, editCallsignDialogState = editCallsignDialogState, tempCallsignState = tempCallsignState)
    SettingsChannelDialog(state = state, onUpdateMeshChannel = onUpdateMeshChannel, modifier = modifier, editChannelDialogState = editChannelDialogState, tempChannelState = tempChannelState)
    SettingsManualGpsDialog(state = state, onSetManualLocation = onSetManualLocation, modifier = modifier, manualGpsDialogState = manualGpsDialogState, manualLatTextState = manualLatTextState, manualLonTextState = manualLonTextState)
    SettingsPassphraseDialog(state = state, onUpdateMeshPassphrase = onUpdateMeshPassphrase, modifier = modifier, editPassphraseDialogState = editPassphraseDialogState, tempPassphraseState = tempPassphraseState)
    SettingsAccountDialog(state = state, onClaimOrRecoverUsername = onClaimOrRecoverUsername, modifier = modifier, showUsernameAccountDialogState = showUsernameAccountDialogState, accountDialogRecoveryModeState = accountDialogRecoveryModeState, accountDialogRecoveryWithKeyState = accountDialogRecoveryWithKeyState, accountUsernameInputState = accountUsernameInputState, accountPinInputState = accountPinInputState, accountRecoveryKeyInputState = accountRecoveryKeyInputState, accountDialogStatusState = accountDialogStatusState, accountDialogSuccessState = accountDialogSuccessState)
    SettingsRelayUrlDialog(state = state, onUpdateUsernameRelayUrl = onUpdateUsernameRelayUrl, modifier = modifier, showRelayUrlDialogState = showRelayUrlDialogState, relayUrlInputState = relayUrlInputState, relayDialogFeedbackState = relayDialogFeedbackState)
    SettingsDuressDialog(state = state, onSetDuressPin = onSetDuressPin, onTriggerDuressWipe = onTriggerDuressWipe, modifier = modifier, showDuressDialogState = showDuressDialogState, duressPinInputState = duressPinInputState, duressFeedbackState = duressFeedbackState)
    SettingsGpxDialog(state = state, onImportGpx = onImportGpx, modifier = modifier, showGpxDialogState = showGpxDialogState, gpxTextInputState = gpxTextInputState, gpxFeedbackState = gpxFeedbackState)
}

@Composable
internal fun ProMetricTile(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    val p = LocalPulsePalette.current
    Surface(
        color = p.background,
        shape = tacticalButtonShape(false),
        border = androidx.compose.foundation.BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.Start
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(
                    color = p.textMuted,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = value,
                style = MaterialTheme.typography.labelMedium.copy(
                    color = accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                    fontFamily = FontFamily.Monospace
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

