// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

package com.kostadinosk.pulsemesh.viewmodel

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.kostadinosk.pulsemesh.crypto.AppLockManager
import com.kostadinosk.pulsemesh.crypto.AppLockTimeout
import com.kostadinosk.pulsemesh.crypto.DoubleRatchetEngine
import com.kostadinosk.pulsemesh.crypto.TacticalE2eeManager
import com.kostadinosk.pulsemesh.model.*
import com.kostadinosk.pulsemesh.service.CompactMeshProtocol
import com.kostadinosk.pulsemesh.service.ConnectionDoctor
import com.kostadinosk.pulsemesh.service.DtnCourierEngine
import com.kostadinosk.pulsemesh.util.PersistentChatManager
import com.kostadinosk.pulsemesh.viewmodel.controllers.*
import com.kostadinosk.pulsemesh.service.TacticalAudioService
import com.kostadinosk.pulsemesh.service.BleTxDiagnosticState
import com.kostadinosk.pulsemesh.service.LiveBleRadioService
import com.kostadinosk.pulsemesh.service.RawBleDeviceRecord
import com.kostadinosk.pulsemesh.util.DetectedHardwareInfo
import com.kostadinosk.pulsemesh.util.DevicePreferences
import com.kostadinosk.pulsemesh.util.HardwareDetector
import com.kostadinosk.pulsemesh.util.HardwareMismatchReport
import com.kostadinosk.pulsemesh.util.RootDetector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.random.Random

data class MeshUiState(
    // Top Status Bar & Operator Identity
    val localNodeId: String = "0x4F2A",
    val operatorCallsign: String = "Operator",
    val localDeviceModel: String = "OnePlus 15",
    val txPowerDesc: String = "+14 dBm (Unrooted)",
    val activePeerCount: Int = 0, // 100% Real - starts with 0 peers until discovered
    val realBatteryPercent: Int = 85,
    val hotspotButtonText: String = "HOTSPOT: OFF",

    // Real KernelSU Next Root State (No hardcoded true state)
    val isRootGranted: Boolean = false,
    val isRootVerifying: Boolean = false,
    val rootStatusMessage: String = "Root Not Granted — Open KernelSU Next Manager -> Superuser -> Enable PulseMesh, then tap Verify Root.",
    val rootProbeLogs: List<String> = emptyList(),

    // Real-Time Hardware Detection & 40+ Categorized Model Profile
    val detectedHardware: DetectedHardwareInfo? = null,
    val selectedPhoneProfile: PhoneModelProfile = DeviceCatalog.allModels.first(),
    val hardwareMismatchReport: HardwareMismatchReport? = null,
    val showMismatchWarningDialog: Boolean = false,
    val isMismatchOverrideConfirmed: Boolean = false,

    // Off-Grid & Security Posture
    val isPureOffGrid: Boolean = true,
    val internetGatewayBridgeEnabled: Boolean = false,
    val isInternetEnabled: Boolean = false,
    val isSpokenCallerIdEnabled: Boolean = false,
    val encryptionKeyEpoch: Int = 1,
    val ecFingerprint: String = "7A:B2:3F:89:12:44:C0:EE",
    val ecPublicKey: String = "",
    val signedPreKeyId: String = "",
    val signedPreKeyPublicKey: String = "",
    val signedPreKeySignature: String = "",
    val localPairLinkSecret: String = "",
    val showSetupWizard: Boolean = false,
    val isSimpleMode: Boolean = true,
    val appTheme: com.kostadinosk.pulsemesh.util.AppTheme = com.kostadinosk.pulsemesh.util.AppTheme.LIQUID_GLASS_DARK,
    val themePreset: com.kostadinosk.pulsemesh.util.ThemePreset = com.kostadinosk.pulsemesh.util.ThemePreset.LIQUID_GLASS,
    val themeBrightness: com.kostadinosk.pulsemesh.util.ThemeBrightness = com.kostadinosk.pulsemesh.util.ThemeBrightness.SYSTEM,
    val hardwareReport: com.kostadinosk.pulsemesh.util.HardwareCapabilityReport? = null,
    val meshChannel: String = "pulsemesh_live_primary",

    // Dual-Mode Transport & Live Packet Counters
    val isPureOffGridTransport: Boolean = true,
    val relayStatus: String = "Relay: OFF (Pure BLE)",
    val bleTxStatus: String = "BLE TX: IDLE",
    val connectedServerDeviceAddresses: List<String> = emptyList(),
    val connectedGattClientAddresses: List<String> = emptyList(),
    val isTwoWayGattSymmetric: Boolean = false,
    val hotspotState: com.kostadinosk.pulsemesh.util.HotspotState = com.kostadinosk.pulsemesh.util.HotspotState(),
    val txFramesCount: Int = 0,
    val rxFramesCount: Int = 0,
    val lastRssiDbm: Int = -55,

    // 1-Tap Hands-Free Duplex Call State
    val duplexCallState: com.kostadinosk.pulsemesh.service.DuplexCallState = com.kostadinosk.pulsemesh.service.DuplexCallState(),

    // Nodes & Telemetry (GPS starts null until permission/sensor locks or user places pin)
    val nodes: List<MeshNode> = emptyList(),
    val selectedNode: MeshNode? = null,
    val userLatitude: Double? = null,
    val userLongitude: Double? = null,
    val isGpsLocked: Boolean = false,
    val gpsStatusMessage: String = "GPS Not Locked Yet — Tap 'Request GPS' or Set Location Pin",
    val usingRealGps: Boolean = false,

    // Live Voice Call State (Normal 1-on-1 calls)
    val activePrivateCallNode: MeshNode? = null,
    val incomingPrivateCall: MeshNode? = null,
    val isPrivateCallActive: Boolean = false,

    // Map Settings
    val mapRenderMode: MapRenderMode = MapRenderMode.VECTOR_LEAFLET,
    val isSosActive: Boolean = false,
    val waypoints: List<TacticalWaypoint> = emptyList(),

    // Chat & Channels
    val activeChannel: String = "#Primary-LongFast",
    val packets: List<MeshPacket> = emptyList(),
    val selectedThreadId: String? = null,
    val conversations: List<ChatConversation> = emptyList(),
    val meshGroups: List<MeshGroup> = emptyList(),
    val activeThreadPackets: List<MeshPacket> = emptyList(),
    val searchQuery: String = "",

    // Voice & PTT
    val voiceTransportMode: VoiceTransportMode = VoiceTransportMode.MULTI_HOP_BURST,
    val isPttPressed: Boolean = false,
    val pttTargetNodeId: String = "ALL (Broadcast)",
    val callDurationSec: Int = 0,
    val packetLossPercent: Float = 0f,
    val jitterMs: Int = 0,
    val voiceHopStep: String = "Ready",
    val useLiveMicrophone: Boolean = true,
    val lastPurgeStatus: String = "",

    // Root RF Super-Node Booster (Default unrooted)
    val bleCodedPhyEnabled: Boolean = true,
    val wifiBeaconStuffingEnabled: Boolean = false,
    val unthrottledScanEnabled: Boolean = false,
    val systemlessMountEnabled: Boolean = false,
    val rangeMultiplier: Float = 1.0f,
    val chipsetProfile: ChipsetProfile = ChipsetProfile.QUALCOMM_SNAPDRAGON,

    // Live Radio Hardware Diagnostic & BLE Sniffer State
    val bleTxState: BleTxDiagnosticState = BleTxDiagnosticState(),
    val isBleRxSnifferActive: Boolean = false,
    val scannedBleDevices: List<RawBleDeviceRecord> = emptyList(),
    val totalBleRxPackets: Int = 0,
    val hasRequiredPermissions: Boolean = false,
    val showPermissionsBanner: Boolean = true,

    // Hoisted Top-Level Call & PTT State (Visible Across All Tabs)
    val callState: com.kostadinosk.pulsemesh.service.CallSignalingState = com.kostadinosk.pulsemesh.service.CallSignalingState.IDLE,
    val remoteCallerId: String = "",
    val remoteCallerName: String = "",
    val activeCallTargetId: String = "ALL",
    val activeSpeakingBanner: String = "",
    val pttStatus: String = "STANDBY • READY TO TRANSMIT",
    val rxAudioCount: Int = 0,
    val txAudioCount: Int = 0,

    // Compass Heading, Barometric Altitude, Store-and-Forward DTN & Multi-Layer Omni Stack
    val deviceHeadingDeg: Float = 0f,
    val barometricPressureHpa: Float? = null,
    val barometricAltitudeMeters: Double? = null,
    val pendingDtnCount: Int = 0,
    val wifiAwareEnabled: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q,
    val bell202ModemEnabled: Boolean = false,
    val activeL2capChannelsCount: Int = 0,
    val localL2capPsm: Int = 0,
    val callAckConfirmed: Boolean = false,
    val broadcastCoarseLocationInBle: Boolean = false,
    val locationShareMode: LocationShareMode = LocationShareMode.OFF,
    val showLocationPrivacyUpgradePrompt: Boolean = false,
    val showCompatibilityModePrivacyNotice: Boolean = false,
    val showLegacyRelayMigratedNotice: Boolean = false,
    val showCustomRelayRemovedNotice: Boolean = false,
    val removedCustomRelayHost: String = "",
    val showHybridDefaultNotice: Boolean = false,
    val compatibilityModeAdvertiseLegacy: Boolean = true,
    val legacyBleCafeReceiveEnabled: Boolean = true,
    val meshPassphrase: String = "",
    val isAppInForeground: Boolean = true,
    val isHotspotAutoPopupEnabled: Boolean = true,
    val pendingHotspotPrompt: com.kostadinosk.pulsemesh.service.HotspotPromptInfo? = null,
    val autoCheckInIntervalMin: Int = 0,
    val lastPingSweepReport: String = "Ready — Tap 'Run Mesh Link Sweep' to probe peer RTT, SNR & DTN status.",
    val isPingSweepRunning: Boolean = false,

    // Unique Username Reservation, Offline Hold, PIN/Recovery & Distant Friend Connection
    val claimedUsername: String = "",
    val accountRecoveryKey: String = "",
    val hasAccountPin: Boolean = false,
    val usernameAuthStatus: String = "",
    val isReservingUsername: Boolean = false,
    val isConnectingByUsername: Boolean = false,
    val usernameConnectStatus: String = "",
    val isUsernameOnHold: Boolean = false,
    val pendingUsernameHold: String = "",
    val usernamePopupTitle: String = "",
    val usernamePopupMessage: String = "",
    val showUsernamePopup: Boolean = false,
    val showVaultPassphraseUpgradePrompt: Boolean = false,
    val usernameRelayUrl: String = "",
    val usernameRelayTestStatus: String = "",
    val lastAccountBackupSyncStatus: String = "",

    // PulseMesh v1.1 Tactical Upgrades State
    val isBackgroundRelayServiceEnabled: Boolean = true,
    val isVolumeButtonPttEnabled: Boolean = true,
    val isRadioVoxBridgeEnabled: Boolean = false,
    val isDeadReckoningEnabled: Boolean = false,
    val isBreadcrumbRecording: Boolean = true,
    val breadcrumbs: List<BreadcrumbPoint> = emptyList(),
    val stepCount: Int = 0,
    val messageBurnTtlSeconds: Int = 0,
    val hasDuressPin: Boolean = false,
    val p2pTileSyncStatus: String = "Ready to beam cached map tiles over local mesh",

    // Wi-Fi Direct Embedded Web Portal & High-Visibility SOS State
    val webPortalStatus: com.kostadinosk.pulsemesh.service.WebPortalStatus = com.kostadinosk.pulsemesh.service.WebPortalStatus(),
    val incomingSosAlert: String = "",

    // PulseMesh Field Upgrades State
    val appLanguage: String = "en",
    val sharedFiles: List<SharedMeshFile> = emptyList(),
    val quickStatusVoiceEnabled: Boolean = true,
    val lastQuickStatusCode: String = "",
    val iceBloodType: String = "",
    val iceAllergies: String = "",
    val iceNotes: String = "",
    val iceEmergencyContact: String = "",
    val iceMedicalInfo: String = "",
    val deadManSwitchMinutes: Int = 0,
    val deadManRemainingSeconds: Int = 0,
    val geofenceEnabled: Boolean = false,
    val geofenceLat: Double = 0.0,
    val geofenceLng: Double = 0.0,
    val geofenceRadiusMeters: Int = 500,
    val geofenceAlertMessage: String = "",
    val expeditionModeEnabled: Boolean = false,
    val expeditionAutoBelow20: Boolean = true,
    val hasBarometerSensor: Boolean = false,
    val pressureTrendHpaPer3h: Float? = null,
    val weatherTrendLabel: String = "UNAVAILABLE",
    val isStormAlertActive: Boolean = false,
    val perThreadBurnTtlMap: Map<String, Int> = emptyMap(),
    val hasDecoyPin: Boolean = false,
    val isDecoyModeActive: Boolean = false,

    // PulseMesh v1.4.0 Smart Router & Startup Update Checker State
    val availableUpdate: com.kostadinosk.pulsemesh.service.AppUpdateInfo? = null,
    val selectedUpdateFlavor: String = com.kostadinosk.pulsemesh.BuildConfig.FLAVOR_TIER.lowercase(),
    val isCheckingForUpdate: Boolean = false,
    val updateCheckStatus: String = "",
    val routerSummary: String = "Smart Link-Cost Router Active (Wi-Fi/NAN < L2CAP < GATT < Relay)",
    val routerFailoverCount: Int = 0,
    val binaryBytesSaved: Long = 0L,
    val pmb2PeerCount: Int = 0,

    // PulseMesh v1.5.0 Zero-Trust App Lock, Unified Call, Battery & Messenger State
    val appLockTimeout: AppLockTimeout = AppLockTimeout.OFF,
    val isBiometricUnlockEnabled: Boolean = false,
    val hasAppLockPin: Boolean = false,
    val unifiedCallState: UnifiedCallState = UnifiedCallState(),
    val batteryPowerProfile: BatteryPowerProfile = BatteryPowerProfile.BALANCED,
    val showTacticalHud: Boolean = false,
    val fileTransfers: Map<String, FileTransferProgress> = emptyMap(),
    val typingPeersByThread: Map<String, Pair<String, Long>> = emptyMap(),
    val replyingToPacket: MeshPacket? = null,
    val editingPacket: MeshPacket? = null,
    val inChatSearchQuery: String = "",
    val inChatSearchResults: List<MeshPacket> = emptyList(),
    val availableAudioRoutes: List<com.kostadinosk.pulsemesh.voice.AudioRoute> = listOf(
        com.kostadinosk.pulsemesh.voice.AudioRoute.SPEAKER,
        com.kostadinosk.pulsemesh.voice.AudioRoute.EARPIECE
    ),
    val activeAudioRoute: com.kostadinosk.pulsemesh.voice.AudioRoute = com.kostadinosk.pulsemesh.voice.AudioRoute.SPEAKER,
    val activeAudioDeviceName: String = "Speaker",
    val bluetoothAudioDevices: List<com.kostadinosk.pulsemesh.voice.BluetoothAudioDeviceInfo> = emptyList(),
    val isScanningBluetoothAudio: Boolean = false,
    val pttChannels: List<com.kostadinosk.pulsemesh.voice.PttChannelState> = emptyList(),
    val activePttChannelId: String = "#tactical",
    val pttCourtesyBeepEnabled: Boolean = true,
    val conferencePeers: List<ConferencePeerStatus> = emptyList(),
    val voiceCodecStats: com.kostadinosk.pulsemesh.voice.VoiceCodecStats = com.kostadinosk.pulsemesh.voice.VoiceCodecStats(),
    val voiceNoteRecordingState: com.kostadinosk.pulsemesh.voice.VoiceNoteRecordingState = com.kostadinosk.pulsemesh.voice.VoiceNoteRecordingState(),
    val voiceNotePlaybackState: com.kostadinosk.pulsemesh.voice.VoiceNotePlaybackState = com.kostadinosk.pulsemesh.voice.VoiceNotePlaybackState(),

    // PulseMesh v1.5.5 Map 2.0 CoT, LoRa Hardware Bridge, Verified Updater & Acoustic 2.0 State
    val isCotBridgeEnabled: Boolean = false,
    val loraBridgeState: com.kostadinosk.pulsemesh.service.LoraBridgeState = com.kostadinosk.pulsemesh.service.LoraBridgeState(),
    val apkUpdateInstallState: com.kostadinosk.pulsemesh.service.ApkUpdateInstallState = com.kostadinosk.pulsemesh.service.ApkUpdateInstallState(),
    val lastQrPairingStatus: String = "",
    val acousticV2EncryptedEnabled: Boolean = true,

    val backupStatusMessage: String = "",
    val dmSecurityErrorBanner: String = "",

    // Active Navigation Tab (1: Chats [default start], 0: Map, 2: Voice, 3: Settings)
    val selectedTabIndex: Int = 1
)

class MeshViewModel(application: Application) : AndroidViewModel(application) {

    companion object {
        const val PEER_STALE_TIMEOUT_MS = 45_000L
        const val PEER_UI_THROTTLE_MS = 1_500L
        const val CHAT_ACK_RETRY_DELAY_MS = 900L
        const val CALL_POST_ACTION_COOLDOWN_MS = 6_000L
    }

    val prefs = DevicePreferences(application).also { p ->
        p.applyHybridDefaultsForFreshInstall()
        if (p.removeCustomRelaysIfPresent()) {
            ConnectionDoctor.logEvent(
                ConnectionDoctor.Transport.RELAY,
                "CUSTOM_RELAY_REMOVED_V230",
                "Self-hosted relays are no longer supported; moved to the default relay"
            )
        }
        if (p.migrateLegacyCloudflareRelayIfNeeded()) {
            ConnectionDoctor.logEvent(
                ConnectionDoctor.Transport.RELAY,
                "RELAY_MIGRATED_FROM_2_1",
                "Migrated existing 2.1.x user to explicit Cloudflare blind relay endpoint"
            )
        }
    }
    val appLockManager = AppLockManager(prefs)

    internal val detectedHw = HardwareDetector.detectHardware(application)
    internal val initialSelectedProfile = HardwareDetector.resolveAutoMatchedProfile(detectedHw)
    internal val initialMismatch = HardwareDetector.evaluateMismatch(detectedHw, initialSelectedProfile)

    internal val _uiState = MutableStateFlow(
        MeshUiState(
            localNodeId = prefs.nodeId,
            operatorCallsign = prefs.operatorCallsign,
            localDeviceModel = initialSelectedProfile.modelName,
            isPureOffGrid = prefs.isPureOffGrid,
            internetGatewayBridgeEnabled = prefs.internetGatewayBridgeEnabled,
            isInternetEnabled = prefs.isInternetEnabled,
            isPureOffGridTransport = !prefs.isInternetEnabled,
            isSpokenCallerIdEnabled = prefs.isSpokenCallerIdEnabled,
            ecFingerprint = prefs.fingerprint.ifBlank { "7A:B2:3F:89:12:44:C0:EE" },
            ecPublicKey = prefs.ecPublicKey,
            signedPreKeyId = prefs.getActiveSignedPreKey()?.spkId.orEmpty(),
            signedPreKeyPublicKey = prefs.getActiveSignedPreKey()?.publicKeyBase64.orEmpty(),
            signedPreKeySignature = prefs.getActiveSignedPreKey()?.signatureBase64.orEmpty(),
            localPairLinkSecret = prefs.getOrCreateLocalPairLinkSecret(),
            showSetupWizard = run {
                if (!prefs.isFirstLaunchCompleted && prefs.claimedUsername.isNotBlank()) {
                    prefs.isFirstLaunchCompleted = true
                }
                !prefs.isFirstLaunchCompleted
            },
            realBatteryPercent = detectedHw.batteryPercent,
            detectedHardware = detectedHw,
            selectedPhoneProfile = initialSelectedProfile,
            hardwareMismatchReport = initialMismatch,
            isMismatchOverrideConfirmed = true,
            showMismatchWarningDialog = false,
            isSimpleMode = prefs.isSimpleMode,
            appTheme = prefs.appTheme,
            themePreset = prefs.themePreset,
            themeBrightness = prefs.themeBrightness,
            encryptionKeyEpoch = prefs.encryptionKeyEpoch,
            broadcastCoarseLocationInBle = prefs.locationShareMode == LocationShareMode.COARSE,
            locationShareMode = prefs.locationShareMode,
            showLocationPrivacyUpgradePrompt = prefs.needsLocationPrivacyMigrationPrompt,
            showCompatibilityModePrivacyNotice = prefs.needsCompatibilityModePrivacyNotice,
            showLegacyRelayMigratedNotice = prefs.legacyRelayMigrationNoticePending,
            showCustomRelayRemovedNotice = prefs.customRelayRemovedNoticePending,
            removedCustomRelayHost = prefs.removedCustomRelayHost,
            showHybridDefaultNotice = prefs.hybridDefaultNoticePending,
            compatibilityModeAdvertiseLegacy = prefs.compatibilityModeAdvertiseLegacy,
            legacyBleCafeReceiveEnabled = prefs.legacyBleCafeBeaconEnabled,
            showVaultPassphraseUpgradePrompt = prefs.needsVaultPassphraseUpgradePrompt,
            meshPassphrase = prefs.meshPassphrase,
            pendingDtnCount = 0,
            meshGroups = prefs.loadMeshGroups(),
            batteryPowerProfile = prefs.batteryPowerProfile,
            showTacticalHud = prefs.showTacticalHud,
            isHotspotAutoPopupEnabled = prefs.isHotspotAutoPopupEnabled,
            autoCheckInIntervalMin = prefs.autoCheckInIntervalMin,
            claimedUsername = prefs.claimedUsername,
            accountRecoveryKey = "",
            hasAccountPin = prefs.accountPinHash.isNotBlank(),
            isUsernameOnHold = prefs.isUsernameOnHold,
            pendingUsernameHold = prefs.pendingUsernameHold,
            usernameRelayUrl = prefs.usernameRelayUrl,
            isBackgroundRelayServiceEnabled = prefs.isBackgroundRelayServiceEnabled,
            isVolumeButtonPttEnabled = prefs.isVolumeButtonPttEnabled,
            isRadioVoxBridgeEnabled = prefs.isRadioVoxBridgeEnabled,
            isDeadReckoningEnabled = prefs.isDeadReckoningEnabled,
            isBreadcrumbRecording = prefs.isBreadcrumbRecording,
            appLockTimeout = prefs.appLockTimeout,
            isBiometricUnlockEnabled = prefs.isBiometricUnlockEnabled,
            hasAppLockPin = prefs.appLockPinHash.isNotBlank(),
            breadcrumbs = prefs.loadBreadcrumbs(),
            messageBurnTtlSeconds = prefs.messageBurnTtlSeconds,
            hasDuressPin = prefs.duressPinHash.isNotBlank(),
            appLanguage = prefs.appLanguage,
            quickStatusVoiceEnabled = prefs.quickStatusVoiceEnabled,
            iceBloodType = prefs.iceBloodType,
            iceAllergies = prefs.iceAllergies,
            iceNotes = prefs.iceNotes,
            iceEmergencyContact = prefs.iceEmergencyContact,
            deadManSwitchMinutes = prefs.deadManSwitchMinutes,
            deadManRemainingSeconds = prefs.deadManSwitchMinutes * 60,
            geofenceEnabled = prefs.geofenceEnabled,
            geofenceLat = prefs.geofenceLat,
            geofenceLng = prefs.geofenceLng,
            geofenceRadiusMeters = prefs.geofenceRadiusMeters,
            expeditionModeEnabled = prefs.expeditionModeEnabled,
            expeditionAutoBelow20 = prefs.expeditionAutoBelow20,
            perThreadBurnTtlMap = prefs.getPerThreadBurnTtlMap(),
            hasDecoyPin = prefs.decoyPinHash.isNotBlank()
        )
    )
    val uiState: StateFlow<MeshUiState> = _uiState.asStateFlow()

    @Volatile
    internal var appInForeground: Boolean = true
    @Volatile
    internal var isSyncingUsernameHold: Boolean = false
    internal var backupSyncJob: Job? = null
    internal var internetNetworkCallback: ConnectivityManager.NetworkCallback? = null
    internal val audioFrameSeqCounter = java.util.concurrent.atomic.AtomicInteger(0)
    internal val relayRateMap = java.util.concurrent.ConcurrentHashMap<String, MutableList<Long>>()
    @Volatile
    internal var lastKeyAnnounceBroadcastMs: Long = 0L

    // Thread-safe backing map for discovered peers; UI state updates are throttled to at most once per 1,500ms
    // (or immediately when a brand-new peer is discovered or call/chat state changes).
    val peersBackingMap = java.util.concurrent.ConcurrentHashMap<String, MeshNode>()
    @Volatile
    internal var lastPeerUiSnapshotMs: Long = 0L

    // Tracks peers that have already received their one-time DTN outbox flush on discovery
    val dtnFlushedPeers: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    // Tracks delivery ACKs for outgoing CHAT and E2EE_DM messages (packetId -> acked)
    val pendingChatAcks = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
    internal val lastDuplicateAckSentMs = java.util.concurrent.ConcurrentHashMap<String, Long>()
    val linkCostRouter = com.kostadinosk.pulsemesh.service.LinkCostRouter()
    val floodController = com.kostadinosk.pulsemesh.service.MeshFloodController()
    internal val pendingAckFailoverJobs = java.util.concurrent.ConcurrentHashMap<String, Job>()
    internal val packetPrimaryTierMap = java.util.concurrent.ConcurrentHashMap<String, com.kostadinosk.pulsemesh.service.LinkCostRouter.TransportTier>()
    @Volatile
    internal var updateBannerDismissedVersion: String = ""

    val audioService = TacticalAudioService(
        context = application,
        scope = viewModelScope
    )
    val persistentChatManager = PersistentChatManager(application)
    val dtnCourierEngine = DtnCourierEngine(application)
    val dtnController = DtnController(dtnCourierEngine)
    val securityController = SecurityController(application, prefs)
    val offlineBackupController = com.kostadinosk.pulsemesh.viewmodel.controllers.OfflineBackupController(prefs, securityController)
    val qrPairingController = com.kostadinosk.pulsemesh.viewmodel.controllers.QrPairingController(
        prefs = prefs,
        securityController = securityController,
        normalizeId = { normalizeId(it) },
        onRegisterPeer = { peerId, cs, transport ->
            registerOrUpdatePeerInstant(
                peerNodeId = peerId,
                callsign = cs,
                sourceTransport = transport,
                forceImmediateUiUpdate = true
            )
        },
        onAcceptChangedPeerKey = { acceptChangedPeerKey(it) },
        onUpdateGroups = { updated -> _uiState.update { it.copy(meshGroups = updated) } },
        onSetMeshChannel = { setMeshChannel(it) },
        onSetMeshPassphrase = { setMeshPassphrase(it) },
        onRefreshConversations = { refreshConversationsList() }
    )
    val chatController = ChatController(persistentChatManager)
    val groupController = GroupController(prefs)
    val voiceCallController = VoiceCallController()
    val voiceTransportEngine: com.kostadinosk.pulsemesh.voice.VoiceTransportEngine =
        com.kostadinosk.pulsemesh.voice.VoiceEngineFactory.create(application)
    val audioRouteManager = com.kostadinosk.pulsemesh.voice.AudioRouteManager(application)
    val voiceNoteEngine = com.kostadinosk.pulsemesh.voice.VoiceNoteEngine(application, viewModelScope)
    val pttChannelController = com.kostadinosk.pulsemesh.voice.TacticalPttChannelController()
    val conferenceAudioMixer = com.kostadinosk.pulsemesh.voice.ConferenceAudioMixer()
    val chunkedFileTransferManager = ChunkedFileTransferManager(application)

    val notificationManager = com.kostadinosk.pulsemesh.service.TacticalNotificationManager(application)
    internal val unreadCountsByThread = java.util.concurrent.ConcurrentHashMap<String, Int>()
    val bleRadioService = LiveBleRadioService(application, viewModelScope)
    val gpsService = com.kostadinosk.pulsemesh.service.RealGpsLocationService(application)
    val sensorService = com.kostadinosk.pulsemesh.service.TacticalSensorService(application)
    @Volatile
    internal var rootRadioBoostApplied = false

    val hotspotManager = com.kostadinosk.pulsemesh.util.LocalHotspotManager(application)
    @Volatile
    internal var manualWebPortalPinned: Boolean = false
    @Volatile
    internal var hotspotWebPortalRequested: Boolean = false
    internal val webVoiceSeqCounter = java.util.concurrent.atomic.AtomicInteger(0)
    @Volatile
    internal var latestWebVoiceFrame: Triple<Int, Pair<String, String>, String>? = null
    internal val lastGatewayHeartbeatBridgeMs = java.util.concurrent.ConcurrentHashMap<String, Long>()
    internal val lastGatewayTileRequestMs = java.util.concurrent.ConcurrentHashMap<String, Long>()

    val pulseMeshWebServer: com.kostadinosk.pulsemesh.service.PulseMeshWebServer = com.kostadinosk.pulsemesh.service.PulseMeshWebServer(
        context = application,
        scope = viewModelScope,
        buildInfoJson = { portalUrl, webClientCount -> buildWebPortalInfoJson(portalUrl, webClientCount) },
        buildStateJson = { clientNodeId -> buildWebPortalStateJson(clientNodeId) },
        onClientRegistered = { reg -> handleWebClientRegistration(reg) },
        onWebPacketSubmitted = { submitted -> handleWebSubmittedPacket(submitted) },
        canFetchOnlineTiles = { _uiState.value.isInternetEnabled && hasValidatedOsInternet() }
    )
    val offGridBleEngine: com.kostadinosk.pulsemesh.service.OffGridBleMeshEngine = com.kostadinosk.pulsemesh.service.OffGridBleMeshEngine(
        context = application,
        scope = viewModelScope,
        localNodeId = { _uiState.value.localNodeId },
        localCallsign = { _uiState.value.operatorCallsign },
        getCurrentLocation = { Pair(_uiState.value.userLatitude, _uiState.value.userLongitude) },
        getBatteryPercent = { _uiState.value.realBatteryPercent },
        getLocationAccuracy = { gpsService.gpsState.value.accuracy },
        getHotspotRoleByte = {
            if (autoHotspotNegotiator.isCurrentlyHotspotHost() || _uiState.value.hotspotState.isActive) 0x01 else 0x00
        },
        shouldBroadcastCoarseLocation = { _uiState.value.broadcastCoarseLocationInBle },
        getLocationShareMode = { _uiState.value.locationShareMode },
        getBatteryProfile = { _uiState.value.batteryPowerProfile }
    )

    val autoHotspotNegotiator: com.kostadinosk.pulsemesh.service.AutoHotspotNegotiator = com.kostadinosk.pulsemesh.service.AutoHotspotNegotiator(
        context = application,
        scope = viewModelScope,
        localNodeId = { _uiState.value.localNodeId },
        onSendBleGattPacket = { json -> offGridBleEngine.sendGattPacketChunked(json) },
        onPacketReceived = { json -> handleIncomingRawJson(json) },
        localCallsign = { _uiState.value.operatorCallsign },
        getCurrentLocation = { Pair(_uiState.value.userLatitude, _uiState.value.userLongitude) },
        getBatteryPercent = { _uiState.value.realBatteryPercent },
        isRootedProvider = { _uiState.value.isRootGranted },
        getLocationShareMode = { _uiState.value.locationShareMode },
        localPublicKey = { prefs.ecPublicKey },
        isPeerKnown = { id -> peersBackingMap.containsKey(com.kostadinosk.pulsemesh.service.OffGridBleMeshEngine.normalizeId(id)) },
        signHeartbeat = { packet ->
            prefs.ecPrivateKey.takeIf { it.isNotBlank() }?.let { key ->
                com.kostadinosk.pulsemesh.service.SignedMeshPacketGuard.signPacketHeader(packet, key)
            }
        }
    )

    val tacticalCallService = com.kostadinosk.pulsemesh.service.TacticalCallService(
        context = application,
        scope = viewModelScope,
        audioService = audioService,
        onSendAudioFrame = { encodedBytes ->
            val b64Audio = "ADPCM8K:" + android.util.Base64.encodeToString(encodedBytes, android.util.Base64.NO_WRAP)
            sendVoiceStreamBase64(b64Audio, packetType = "VOICE")
            _uiState.update {
                it.copy(
                    txAudioCount = it.txAudioCount + 1,
                    pttStatus = "TX VOICE (${encodedBytes.size}B 8kHz IMA-ADPCM)",
                    voiceHopStep = "TX VOICE #${it.txAudioCount + 1}"
                )
            }
        }
    )

    val emergencyToolkit = com.kostadinosk.pulsemesh.service.EmergencyToolkitService(
        context = application,
        scope = viewModelScope
    )

    val loraBridge = com.kostadinosk.pulsemesh.service.LoraCompanionBridge(
        context = application,
        scope = viewModelScope,
        onMessageReceived = { msg -> onLoraMessageReceived(msg) }
    )

    internal var cotBridge: com.kostadinosk.pulsemesh.map.AtakCotUdpBridge? = null
    internal var lastNfcIdentityKey: String = ""

    internal var ringSignalRepeatJob: Job? = null
    internal var acceptSignalRetryJob: Job? = null
    internal var speakingBannerClearJob: Job? = null

    @Volatile
    internal var callAcceptConfirmedByPeer: Boolean = false

    @Volatile
    internal var lastCallAcceptAckSentMs: Long = 0L

    @Volatile
    internal var lastCallEndedMs: Long = 0L

    @Volatile
    internal var lastEndedPeerNormId: String? = null

    /**
     * Sends a Base64-encoded 160ms G.711 mu-law voice frame (`type = "VOICE"`, `640B` raw / `856` Base64 chars)
     * exclusively over Hotspot UDP (45888) / TCP (45889), primary BLE GATT (`0000CAFF`) when Hotspot is not linked,
     * and Hybrid `ntfy.sh` ONLY when `isInternetEnabled == true`.
     */
    fun sendVoiceStreamBase64(base64Audio: String, packetType: String = "VOICE") {
        if (base64Audio.isBlank()) return
        val state = _uiState.value
        val targetDst = if ((state.duplexCallState.isInCall || tacticalCallService.callState.value.isInCall) && state.activeCallTargetId.isNotBlank()) {
            state.activeCallTargetId
        } else {
            "ALL"
        }
        val seq = audioFrameSeqCounter.incrementAndGet() and 0xFFFF
        val pkt = com.kostadinosk.pulsemesh.service.WireMeshPacket(
            packetId = "vs_${normalizeId(state.localNodeId)}_${seq}_${System.currentTimeMillis() and 0xFFFF}",
            srcNodeId = state.localNodeId,
            srcCallsign = state.operatorCallsign,
            dstNodeId = targetDst,
            type = packetType,
            payload = base64Audio,
            ttl = 7,
            hops = 0
        )
        sendVoiceAudioPacket(pkt)
    }

    fun normalizeId(id: String): String =
        id.trim().uppercase().removePrefix("0X").removePrefix("NODE-").removePrefix("PEER-").takeLast(4)

    fun isBlockedFakeCallsign(callsign: String): Boolean {
        return com.kostadinosk.pulsemesh.service.OffGridBleMeshEngine.isBlockedFakeCallsign(callsign)
    }

    val meshNetworkService = com.kostadinosk.pulsemesh.service.LiveMeshNetworkService(
        scope = viewModelScope,
        localNodeId = { _uiState.value.localNodeId },
        localCallsign = { _uiState.value.operatorCallsign },
        channelName = { _uiState.value.meshChannel },
        getCurrentLocation = { Pair(_uiState.value.userLatitude, _uiState.value.userLongitude) },
        getBatteryPercent = { _uiState.value.realBatteryPercent },
        isInternetEnabled = { _uiState.value.isInternetEnabled },
        context = application,
        meshPassphrase = { _uiState.value.meshPassphrase },
        localUsername = { _uiState.value.claimedUsername },
        usernameRelayBaseUrl = { _uiState.value.usernameRelayUrl },
        myPrivateKeyBase64 = { prefs.ecPrivateKey },
        myAuthToken = { prefs.accountAuthToken },
        resolvePeerPublicKeyByUsername = { uname ->
            prefs.getUsernameClaim(uname)?.publicKeyBase64.orEmpty()
        },
        getInboxCursor = { prefs.lastUsernameInboxCursor },
        setInboxCursor = { cursor -> prefs.lastUsernameInboxCursor = cursor },
        onInternetRestored = {
            if (prefs.isUsernameOnHold && _uiState.value.isInternetEnabled) {
                syncPendingUsernameHoldIfOnline()
            } else if (_uiState.value.isInternetEnabled) {
                refreshSignedUsernameClaimIfNeeded()
            }
        }
    )

    internal fun hasValidatedOsInternet(): Boolean {
        return runCatching {
            val cm = getApplication<Application>().getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return@runCatching false
            val activeCaps = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }
            if (activeCaps != null &&
                activeCaps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                activeCaps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            ) {
                return@runCatching true
            }
            @Suppress("DEPRECATION")
            cm.allNetworks.any { net ->
                val caps = cm.getNetworkCapabilities(net)
                caps != null &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            }
        }.getOrDefault(false)
    }

    internal var callTimerJob: Job? = null
    internal var telemetryTickJob: Job? = null
    internal var simAnimJob: Job? = null
    internal var autoCheckInJob: Job? = null
    internal var deadManSwitchJob: Job? = null
    @Volatile
    internal var lastStormAlertBroadcastMs: Long = 0L
    internal var statusTts: android.speech.tts.TextToSpeech? = null
    @Volatile
    internal var statusTtsReady: Boolean = false

    internal val vibrator: Vibrator? by lazy {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vibratorManager = application.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vibratorManager?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                application.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
        }.getOrNull()
    }

    init {
        // Automatic startup migration: scrub any legacy bot claims/threads (e.g. "Bravo Relay") left from older installs
        prefs.purgeLegacyBotRecords()
        persistentChatManager.purgeCachedFakeThreads()
        initializeNodes()
        initializeWaypoints()
        initializePackets()
        startTelemetrySimulation()
        verifyRootStatus()

        // 1. Auto-match phone chipset profile against real hardware on launch (works for ANY Android brand)
        val autoProfile = HardwareDetector.resolveAutoMatchedProfile(detectedHw)
        if (prefs.selectedProfileId.isBlank() ||
            prefs.selectedProfileId == "desktop_emulator_container" ||
            prefs.selectedProfileId == "oneplus_15" ||
            prefs.selectedProfileId.startsWith("live_")
        ) {
            selectPhoneModel(autoProfile)
        }

        // 2. Wire adaptive VOICE_STREAM pipeline, foreground mic gates & Hotspot Autoconnect engine
        val fastLinkDetector: () -> Boolean = {
            autoHotspotNegotiator.hasHighSpeedLink() ||
                _uiState.value.isInternetEnabled ||
                (pulseMeshWebServer.isRunning() && _uiState.value.webPortalStatus.activeClientCount > 0)
        }
        audioService.isHighSpeedLinkActive = fastLinkDetector
        tacticalCallService.isHighSpeedLinkActive = fastLinkDetector
        audioService.isBleVoiceSending = { offGridBleEngine.isBleVoiceSendingNow }
        tacticalCallService.isBleVoiceSending = { offGridBleEngine.isBleVoiceSendingNow }
        audioService.isCapturePermitted = {
            appInForeground && (
                audioService.isRecording.value ||
                    audioService.isRecordingVoiceDrop.value ||
                    _uiState.value.isPttPressed
                )
        }
        tacticalCallService.isCapturePermitted = {
            appInForeground && (
                tacticalCallService.callState.value.isInCall ||
                    tacticalCallService.callState.value.isRecordingVoicemail ||
                    _uiState.value.duplexCallState.isInCall ||
                    _uiState.value.duplexCallState.isRecordingVoicemail
                )
        }

        com.kostadinosk.pulsemesh.util.OfflineRegionDownloader.isInternetEnabled = prefs.isInternetEnabled
        autoHotspotNegotiator.setAutoHotspotPopupEnabled(prefs.isHotspotAutoPopupEnabled)
        autoHotspotNegotiator.getLocalPairLinkSecret = { prefs.getOrCreateLocalPairLinkSecret() }
        autoHotspotNegotiator.getPeerLinkSecret = { peerId -> prefs.getPeerLinkSecret(peerId) }
        autoHotspotNegotiator.onEncryptedHotspotCredentialsReady = { ssid, passphrase, hostIp ->
            shareHotspotCredentialsWithPairedPeers(ssid, passphrase, hostIp)
        }
        autoHotspotNegotiator.onWifiInvitePromptReady = { prompt ->
            notificationManager.showWifiInviteNotification(
                hostCallsign = prompt.hostCallsign.ifBlank { prompt.hostNodeId },
                hostNodeId = prompt.hostNodeId,
                trustLabel = prompt.trustLabel,
                ssid = prompt.ssid
            )
        }
        offGridBleEngine.getLocalBeaconKeyBytes = {
            TacticalE2eeManager.decodePairLinkSecretBytes(prefs.getOrCreateLocalPairLinkSecret())
                ?: ByteArray(32)
        }
        offGridBleEngine.getPairedPeerBeaconKeys = { prefs.getAllPairedPeerLinkSecretBytes() }
        offGridBleEngine.allowLegacyCafeBeaconParsing = { prefs.legacyBleCafeBeaconEnabled }
        offGridBleEngine.compatibilityModeAdvertiseLegacy = { prefs.compatibilityModeAdvertiseLegacy }
        autoHotspotNegotiator.experimentalTransportsEnabledProvider = { prefs.experimentalTransportsEnabled }
        if (prefs.autoCheckInIntervalMin > 0) {
            scheduleAutoCheckInLoop(prefs.autoCheckInIntervalMin)
        }
        tacticalCallService.onUnansweredCallResetToIdle = {
            ringSignalRepeatJob?.cancel()
            ringSignalRepeatJob = null
            acceptSignalRetryJob?.cancel()
            acceptSignalRetryJob = null
            callAcceptConfirmedByPeer = false
            notificationManager.clearCallNotification()
            offGridBleEngine.updateCallStateBeacon(
                com.kostadinosk.pulsemesh.service.OffGridBleMeshEngine.CALL_STATE_BYTE_IDLE,
                "ALL"
            )
            _uiState.update {
                it.copy(
                    callState = com.kostadinosk.pulsemesh.service.CallSignalingState.IDLE,
                    remoteCallerId = "",
                    remoteCallerName = "",
                    activeCallTargetId = "ALL",
                    activeSpeakingBanner = "",
                    activePrivateCallNode = null,
                    isPrivateCallActive = false,
                    incomingPrivateCall = null,
                    callAckConfirmed = false
                )
            }
        }

        // Listen for Lock-Screen / Notification Shade Call Action Broadcasts (Accept / Decline / End / Mute)
        viewModelScope.launch {
            com.kostadinosk.pulsemesh.service.TacticalNotificationManager.callActions.collect { action ->
                when (action) {
                    com.kostadinosk.pulsemesh.service.CallNotificationAction.ACCEPT -> acceptDuplexCall()
                    com.kostadinosk.pulsemesh.service.CallNotificationAction.DECLINE -> declineDuplexCall()
                    com.kostadinosk.pulsemesh.service.CallNotificationAction.END -> endDuplexCall()
                    com.kostadinosk.pulsemesh.service.CallNotificationAction.MUTE_TOGGLE -> toggleCallMute()
                }
            }
        }

        // Listen for Notification Shade "MARK AS READ" action on chat notifications
        viewModelScope.launch {
            com.kostadinosk.pulsemesh.service.TacticalNotificationManager.markThreadReadEvents.collect { threadId ->
                markThreadAsRead(threadId)
            }
        }

        // Listen for Notification Shade inline "REPLY" action on chat notifications
        viewModelScope.launch {
            com.kostadinosk.pulsemesh.service.TacticalNotificationManager.chatReplyEvents.collect { reply ->
                sendMessageInThread(reply.threadId, reply.text)
                markThreadAsRead(reply.threadId)
            }
        }

        // Watch real network connectivity so held offline usernames auto-claim when back online
        runCatching {
            val cm = application.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            if (cm != null) {
                val req = NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build()
                val lastNetKickMs = java.util.concurrent.atomic.AtomicLong(0L)
                val cb = object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        if (_uiState.value.isInternetEnabled) {
                            val now = System.currentTimeMillis()
                            if (now - lastNetKickMs.get() > 2_000L && lastNetKickMs.compareAndSet(lastNetKickMs.get(), now)) {
                                // Instant online WebSocket + SSE reconnect on Wi-Fi <-> 5G/LTE transitions
                                meshNetworkService.reconnect()
                                flushPendingDtnPacketsToPeer("ALL")
                            }
                            if (prefs.isUsernameOnHold) {
                                syncPendingUsernameHoldIfOnline()
                            }
                        }
                    }
                }
                cm.registerNetworkCallback(req, cb)
                internetNetworkCallback = cb
            }
        }
        if (prefs.isUsernameOnHold && _uiState.value.isInternetEnabled) {
            syncPendingUsernameHoldIfOnline()
        } else if (_uiState.value.isInternetEnabled) {
            refreshSignedUsernameClaimIfNeeded()
        }

        // Automatic startup update check (strictly skipped when Off-Grid Mode is active)
        checkForAppUpdateOnStartup()

        val identitySetupGate: () -> Boolean = {
            _uiState.value.showSetupWizard || _uiState.value.isReservingUsername
        }
        offGridBleEngine.isIdentitySetupInProgress = identitySetupGate
        autoHotspotNegotiator.isIdentitySetupInProgress = identitySetupGate
        offGridBleEngine.onPeerNodeReplacedByMac = { oldId, newId ->
            evictReplacedPeerNode(oldId, newId)
        }
        autoHotspotNegotiator.onPeerNodeReplacedByP2pMac = { oldId, newId ->
            evictReplacedPeerNode(oldId, newId)
        }

        offGridBleEngine.onImmediatePeerRegistered = { nodeId, callsign, lat, lng, battery, rssi, isHost, transport ->
            registerOrUpdatePeerInstant(
                peerNodeId = nodeId,
                callsign = callsign,
                lat = lat,
                lng = lng,
                battery = battery,
                rssiDbm = rssi,
                isHotspotHost = isHost,
                sourceTransport = transport
            )
        }

        autoHotspotNegotiator.onImmediatePeerRegistered = { nodeId, callsign, peerIp, lat, lng, battery, transport ->
            registerOrUpdatePeerInstant(
                peerNodeId = nodeId,
                callsign = callsign,
                lat = lat,
                lng = lng,
                battery = battery,
                ipAddress = peerIp,
                sourceTransport = transport
            )
        }

        autoHotspotNegotiator.onPeerIpDiscovered = { peerNodeId, peerIp ->
            updatePeerIpAddress(peerNodeId, peerIp)
            flushPendingDtnPacketsToPeer(peerNodeId)
        }

        offGridBleEngine.onPeerBleDiscovered = { peerNodeId, _, _, isHotspotHost ->
            val knownPeerIds = peersBackingMap.values.map { it.id }
            autoHotspotNegotiator.onPeerDiscovered(
                peerId = peerNodeId,
                peerIsHost = isHotspotHost,
                allKnownPeerIds = knownPeerIds,
                authoritativeHostFlag = true
            )
            flushPendingDtnPacketsToPeer(peerNodeId)
        }

        // Walkie-Talkie PTT 160ms G.711 u-Law Base64 frames routed exclusively over 0xCAFF + UDP ("VOICE")
        audioService.onMuLawPttBytesReady = null
        audioService.onStreamingPttChunkReady = { b64Audio ->
            val cleanB64 = b64Audio.removePrefix("ULAW:")
            sendVoiceStreamBase64(cleanB64, packetType = "VOICE")
            _uiState.update {
                it.copy(
                    txAudioCount = it.txAudioCount + 1,
                    pttStatus = "TX VOICE (640B G.711 u-Law)",
                    voiceHopStep = "TX VOICE #${it.txAudioCount + 1}"
                )
            }
        }
        offGridBleEngine.onGattPeerConnectedForKeyExchange = { _ ->
            announcePublicKey(force = true)
        }
        autoHotspotNegotiator.onTcpOrIpPeerReady = { _, _ ->
            announcePublicKey(force = true)
        }

        // Note: offGridBleEngine.incomingPackets and meshNetworkService.incomingPackets already emit
        // every parsed packet once; do not double-subscribe via onRawJsonPacketReceived.
        autoHotspotNegotiator.onPacketReceivedWithMeta = { rawJson, transport, wifiRssi ->
            handleIncomingRawJson(rawJson, transport, wifiRssi)
        }
        autoHotspotNegotiator.onAudioFrameReceived = { rawAudioBytes ->
            val unpackedPa = com.kostadinosk.pulsemesh.service.TacticalAudioService.unpackBinaryAdpcmVoiceFrame(rawAudioBytes)
            val isCurrentlyInCall = tacticalCallService.callState.value.isInCall || _uiState.value.duplexCallState.isInCall
            if (unpackedPa != null) {
                if (unpackedPa.muLawPayload.isNotEmpty() &&
                    shouldAcceptVoiceFrame(unpackedPa.srcNodeId, unpackedPa.seq)
                ) {
                    runCatching {
                        audioService.playIncomingAdpcmBytes(unpackedPa.muLawPayload, isCallAudio = isCurrentlyInCall)
                        if (isCurrentlyInCall) {
                            tacticalCallService.recordIncomingFramePlayed()
                        }
                    }
                    _uiState.update { it.copy(rxAudioCount = it.rxAudioCount + 1) }
                }
            } else {
                val unpackedPv = com.kostadinosk.pulsemesh.service.TacticalAudioService.unpackBinaryVoiceFrame(rawAudioBytes)
                val isNewPv = unpackedPv == null || shouldAcceptVoiceFrame(unpackedPv.srcNodeId, unpackedPv.seq)
                val muLawPayload = unpackedPv?.muLawPayload ?: rawAudioBytes
                if (isNewPv && muLawPayload.isNotEmpty()) {
                    runCatching {
                        audioService.playIncomingMuLawBytes(muLawPayload, isCallAudio = isCurrentlyInCall)
                        if (isCurrentlyInCall) {
                            tacticalCallService.recordIncomingFramePlayed()
                        }
                    }
                    _uiState.update { it.copy(rxAudioCount = it.rxAudioCount + 1) }
                }
            }
        }
        autoHotspotNegotiator.onHotspotButtonStateChanged = { btnText ->
            _uiState.update { it.copy(hotspotButtonText = btnText) }
        }
        autoHotspotNegotiator.onLocalHotspotCredentialsUpdated = { ssid, pass ->
            offGridBleEngine.localHotspotSsid = ssid
            offGridBleEngine.localHotspotPassphrase = pass
        }
        offGridBleEngine.onPeerHotspotPassphraseDiscovered = { peerNodeId, ssidHint, passphrase ->
            val normPeer = normalizeId(peerNodeId)
            val existing = peersBackingMap[normPeer]
            val peerIpHint = existing?.ipAddress?.ifBlank { com.kostadinosk.pulsemesh.service.AutoHotspotNegotiator.P2P_GO_IP }
                ?: com.kostadinosk.pulsemesh.service.AutoHotspotNegotiator.P2P_GO_IP
            if (existing != null) {
                peersBackingMap[normPeer] = existing.copy(
                    isHotspotHost = true,
                    hotspotSsid = ssidHint.ifBlank { existing.hotspotSsid },
                    hotspotPass = passphrase
                )
            }
            autoHotspotNegotiator.handleHotspotAutoJoin(peerNodeId, ssidHint, passphrase, peerIpHint)
        }
        hotspotManager.onHotspotStartedCallback = { ssid, pass, hostIp ->
            hotspotWebPortalRequested = true
            autoHotspotNegotiator.onExternalLocalHotspotStarted(ssid, pass, hostIp)
            pulseMeshWebServer.start(hostIp)
            pulseMeshWebServer.updateHostIpHint(hostIp)
        }
        hotspotManager.onHotspotStoppedCallback = {
            hotspotWebPortalRequested = false
            autoHotspotNegotiator.stopHotspotGroup()
            if (!manualWebPortalPinned) {
                pulseMeshWebServer.stop()
            }
        }
        autoHotspotNegotiator.onFallbackToLocalHotspotCallback = {
            hotspotManager.startLocalHotspot()
        }
        offGridBleEngine.start()

        // Hydrate Double Ratchet sessions from encrypted Room DB & migrate legacy SharedPreferences DTN packets
        securityController.hydrateRatchetSessions()
        runCatching {
            val legacyDtn = prefs.loadPendingDtnPackets()
            if (legacyDtn.isNotEmpty()) {
                legacyDtn.forEach { dtnController.enqueue(it) }
                prefs.savePendingDtnPackets(emptyList())
            }
            _uiState.update { it.copy(pendingDtnCount = dtnController.activeCount()) }
        }
        viewModelScope.launch {
            chunkedFileTransferManager.transfers.collect { map ->
                _uiState.update { it.copy(fileTransfers = map) }
            }
        }
        viewModelScope.launch {
            chatController.typingPeersByThread.collect { typingMap ->
                _uiState.update { it.copy(typingPeersByThread = typingMap) }
            }
        }

        // Wire Offline-to-Internet Gateway Map Tile Bridge (HTTP proxy over Wi-Fi Direct/Hotspot + BLE mesh TILE_REQ fallback)
        val resolveGatewayProxyUrl: () -> String? = {
            val gwPeer = peersBackingMap.values
                .filter { it.isGateway && it.ipAddress.isNotBlank() }
                .minByOrNull { it.hopCount }
            val fallbackHostIp = autoHotspotNegotiator.status.value.hostIp
                .takeIf { it.isNotBlank() && autoHotspotNegotiator.status.value.isConnected && !autoHotspotNegotiator.status.value.isHotspotHost && peersBackingMap.values.any { p -> p.isGateway } }
            val targetIp = gwPeer?.ipAddress?.ifBlank { fallbackHostIp.orEmpty() } ?: fallbackHostIp.orEmpty()
            if (targetIp.isNotBlank()) "http://$targetIp:8080" else null
        }
        val resolveGatewayCallsign: () -> String? = {
            peersBackingMap.values
                .filter { it.isGateway }
                .minByOrNull { it.hopCount }
                ?.callsign
        }
        val requestTileViaBleGateway: (Int, Int, Int) -> Boolean = { z, x, y ->
            requestMapTileFromGatewayPeer(z, x, y)
        }
        com.kostadinosk.pulsemesh.util.NativeTileMapManager.gatewayTileProxyBaseUrl = resolveGatewayProxyUrl
        com.kostadinosk.pulsemesh.util.NativeTileMapManager.gatewayMeshTileRequester = requestTileViaBleGateway
        com.kostadinosk.pulsemesh.util.OfflineRegionDownloader.gatewayTileProxyBaseUrl = resolveGatewayProxyUrl
        com.kostadinosk.pulsemesh.util.OfflineRegionDownloader.gatewayPeerCallsign = resolveGatewayCallsign
        com.kostadinosk.pulsemesh.util.OfflineRegionDownloader.gatewayMeshTileRequester = requestTileViaBleGateway

        // Collect v1.2 Wi-Fi Direct Embedded Web Portal Status
        viewModelScope.launch {
            pulseMeshWebServer.status.collect { wStatus ->
                _uiState.update { it.copy(webPortalStatus = wStatus) }
                if (wStatus.isRunning) {
                    syncBackgroundRelayService(
                        statusSummary = "Hotspot Web Portal LIVE at ${wStatus.portalUrl.ifBlank { ":${wStatus.port}" }}"
                    )
                }
            }
        }

        // Collect BLE mesh telemetry
        viewModelScope.launch {
            offGridBleEngine.telemetry.collect { telem ->
                _uiState.update { current ->
                    current.copy(
                        txFramesCount = telem.txFramesCount,
                        rxFramesCount = telem.rxFramesCount,
                        lastRssiDbm = if (telem.lastRssiDbm != 0) telem.lastRssiDbm else current.lastRssiDbm,
                        bleTxStatus = telem.bleTxStatus,
                        connectedServerDeviceAddresses = telem.connectedServerDeviceAddresses,
                        connectedGattClientAddresses = telem.connectedGattClientAddresses,
                        isTwoWayGattSymmetric = telem.isTwoWayGattSymmetric,
                        activeL2capChannelsCount = telem.activeL2capChannelsCount,
                        localL2capPsm = telem.localL2capPsm
                    )
                }
            }
        }

        // Collect Local-Only & P2P Wi-Fi Hotspot State
        viewModelScope.launch {
            autoHotspotNegotiator.status.collect { aStatus ->
                val isStartingHotspot = aStatus.buttonStateText.contains("STARTING", ignoreCase = true) ||
                    aStatus.role == "P2P_GO" ||
                    aStatus.role == "HOST_AP"
                if (aStatus.isHotspotHost || aStatus.isConnected || hotspotWebPortalRequested) {
                    val hintIp = aStatus.hostIp.ifBlank { com.kostadinosk.pulsemesh.service.AutoHotspotNegotiator.P2P_GO_IP }
                    if (!pulseMeshWebServer.isRunning()) {
                        pulseMeshWebServer.start(hintIp)
                    } else {
                        pulseMeshWebServer.updateHostIpHint(hintIp)
                    }
                } else if (!isStartingHotspot &&
                    !hotspotManager.hotspotState.value.isActive &&
                    !manualWebPortalPinned &&
                    !hotspotWebPortalRequested &&
                    pulseMeshWebServer.isRunning()
                ) {
                    pulseMeshWebServer.stop()
                }
                _uiState.update { current ->
                    current.copy(
                        hotspotButtonText = aStatus.buttonStateText,
                        pendingHotspotPrompt = if (current.isHotspotAutoPopupEnabled) aStatus.pendingHotspotPrompt else null,
                        hotspotState = current.hotspotState.copy(
                            isActive = aStatus.isConnected || current.hotspotState.isActive,
                            ssid = aStatus.ssid.ifBlank { current.hotspotState.ssid },
                            passphrase = aStatus.passphrase.ifBlank { current.hotspotState.passphrase },
                            statusMessage = aStatus.statusMessage
                        )
                    )
                }
            }
        }
        viewModelScope.launch {
            hotspotManager.hotspotState.collect { hState ->
                _uiState.update { current ->
                    current.copy(
                        hotspotState = com.kostadinosk.pulsemesh.util.HotspotState(
                            isActive = hState.isActive || autoHotspotNegotiator.status.value.isConnected,
                            ssid = hState.ssid.ifBlank { autoHotspotNegotiator.status.value.ssid },
                            passphrase = hState.passphrase.ifBlank { autoHotspotNegotiator.status.value.passphrase },
                            statusMessage = if (hState.isActive) hState.statusMessage else autoHotspotNegotiator.status.value.statusMessage
                        )
                    )
                }
            }
        }

        // Register self-managed Telecom PhoneAccount for native call routing & BT controls
        runCatching {
            com.kostadinosk.pulsemesh.voice.PulseMeshTelecomConnectionService.registerSelfManagedPhoneAccount(application)
            com.kostadinosk.pulsemesh.voice.PulseMeshTelecomConnectionService.onSystemAnswerRequested = {
                acceptDuplexCall()
            }
            com.kostadinosk.pulsemesh.voice.PulseMeshTelecomConnectionService.onSystemDisconnectRequested = {
                endDuplexCall()
            }
        }

        // Collect Duplex Call State (duration, mute, speaker, signalingState) & sync UnifiedCallState + FGS escalation
        viewModelScope.launch {
            tacticalCallService.callState.collect { cState ->
                val vStats = voiceTransportEngine.stats.value
                val unified = voiceCallController.buildUnifiedState(
                    duplex = cState,
                    routeLabel = audioRouteManager.activeRoute.value.label,
                    rttMs = vStats.rttMs,
                    lossPct = vStats.packetLossPct,
                    jitterMs = vStats.jitterMs,
                    codecOverride = vStats.codecName,
                    conferencePeers = conferenceAudioMixer.peerStatuses.value
                )
                _uiState.update {
                    it.copy(
                        duplexCallState = cState,
                        unifiedCallState = unified,
                        callState = cState.signalingState,
                        remoteCallerId = cState.peerNodeId.ifBlank { it.remoteCallerId },
                        remoteCallerName = cState.peerCallsign.ifBlank { it.remoteCallerName }
                    )
                }
                if (prefs.isBackgroundRelayServiceEnabled) {
                    syncBackgroundRelayService()
                }
            }
        }

        // Collect Audio Routes, Bluetooth Audio Devices, Conference Mixer & Voice Codec Telemetry
        // Only hand over mic capture to WebRTC once ICE is genuinely CONNECTED/COMPLETED so TacticalCallService
        // always captures and streams audio with zero hardware AudioRecord contention.
        tacticalCallService.isExternalWebRtcMicActive = {
            val iceUpper = voiceTransportEngine.stats.value.iceState.uppercase()
            voiceTransportEngine.isNativeWebRtcAvailable() &&
                (iceUpper == "CONNECTED" || iceUpper == "COMPLETED")
        }
        viewModelScope.launch {
            audioRouteManager.refreshRoutes()
            audioRouteManager.availableRoutes.collect { routes ->
                _uiState.update { it.copy(availableAudioRoutes = routes) }
            }
        }
        viewModelScope.launch {
            audioRouteManager.bluetoothDevices.collect { btList ->
                _uiState.update { it.copy(bluetoothAudioDevices = btList) }
            }
        }
        viewModelScope.launch {
            audioRouteManager.activeDeviceName.collect { devName ->
                _uiState.update { cur ->
                    cur.copy(
                        activeAudioDeviceName = devName,
                        unifiedCallState = cur.unifiedCallState.copy(audioRouteLabel = devName)
                    )
                }
            }
        }
        viewModelScope.launch {
            audioRouteManager.isScanningBluetoothAudio.collect { scanning ->
                _uiState.update { it.copy(isScanningBluetoothAudio = scanning) }
            }
        }
        viewModelScope.launch {
            voiceNoteEngine.recordingState.collect { rec ->
                _uiState.update { it.copy(voiceNoteRecordingState = rec) }
            }
        }
        viewModelScope.launch {
            voiceNoteEngine.playbackState.collect { pb ->
                _uiState.update { it.copy(voiceNotePlaybackState = pb) }
            }
        }
        viewModelScope.launch {
            audioRouteManager.activeRoute.collect { route ->
                val resolvedDev = audioRouteManager.resolvePreferredOutputDevice(route)
                audioService.setAudioRoute(route, resolvedDev)
                tacticalCallService.setAudioRoute(route, resolvedDev, audioRouteManager.activeDeviceName.value)
                _uiState.update { cur ->
                    cur.copy(
                        activeAudioRoute = route,
                        unifiedCallState = cur.unifiedCallState.copy(audioRouteLabel = audioRouteManager.activeDeviceName.value)
                    )
                }
            }
        }
        viewModelScope.launch {
            pttChannelController.channels.collect { chs ->
                _uiState.update { it.copy(pttChannels = chs) }
            }
        }
        viewModelScope.launch {
            pttChannelController.activeChannelId.collect { cid ->
                _uiState.update { it.copy(activePttChannelId = cid) }
            }
        }
        viewModelScope.launch {
            pttChannelController.courtesyBeepEnabled.collect { enabled ->
                _uiState.update { it.copy(pttCourtesyBeepEnabled = enabled) }
            }
        }
        viewModelScope.launch {
            conferenceAudioMixer.peerStatuses.collect { peers ->
                _uiState.update { cur ->
                    cur.copy(
                        conferencePeers = peers,
                        unifiedCallState = cur.unifiedCallState.copy(
                            conferencePeers = peers,
                            isConferenceCall = peers.size > 1 || cur.unifiedCallState.isConferenceCall
                        )
                    )
                }
            }
        }
        viewModelScope.launch {
            voiceTransportEngine.stats.collect { st ->
                val iceUpper = st.iceState.uppercase()
                if (iceUpper == "CONNECTED" || iceUpper == "COMPLETED") {
                    tacticalCallService.markWebRtcConnected(true)
                } else if (iceUpper == "FAILED" || iceUpper == "DISCONNECTED") {
                    tacticalCallService.markWebRtcConnected(false)
                }
                _uiState.update { cur ->
                    cur.copy(
                        voiceCodecStats = st,
                        unifiedCallState = cur.unifiedCallState.copy(
                            codecLabel = st.codecName,
                            rttMs = st.rttMs,
                            packetLossPct = st.packetLossPct,
                            jitterMs = st.jitterMs
                        )
                    )
                }
            }
        }

        // Collect incoming 12-byte BLE mesh beacons & GATT packets from peer devices
        viewModelScope.launch {
            offGridBleEngine.incomingPackets.collect { packet ->
                handleIncomingMeshPacket(packet)
            }
        }

        // Start live cross-device hybrid mesh packet pub/sub
        meshNetworkService.start()

        // Listen for real-time incoming mesh packets from hybrid relay
        viewModelScope.launch {
            meshNetworkService.incomingPackets.collect { packet ->
                handleIncomingMeshPacket(packet)
            }
        }

        // Collect live hybrid relay status
        viewModelScope.launch {
            meshNetworkService.relayStatus.collect { status ->
                _uiState.update { it.copy(relayStatus = status) }
            }
        }

        // Listen for real device GPS state
        viewModelScope.launch {
            gpsService.gpsState.collect { gps ->
                _uiState.update { current ->
                    val userLat = gps.latitude ?: current.userLatitude
                    val userLon = gps.longitude ?: current.userLongitude

                    val updatedNodes = current.nodes.map { node ->
                        if (node.isSelf) {
                            node.copy(
                                latitude = userLat ?: 0.0,
                                longitude = userLon ?: 0.0
                            )
                        } else if (userLat != null && userLon != null && node.latitude != 0.0 && node.longitude != 0.0) {
                            val dist = com.kostadinosk.pulsemesh.service.LiveMeshNetworkService.calculateDistanceMeters(
                                userLat, userLon, node.latitude, node.longitude
                            )
                            node.copy(distanceMeters = dist)
                        } else {
                            node
                        }
                    }

                    val nextBreadcrumbs = if (current.isBreadcrumbRecording && userLat != null && userLon != null && (userLat != 0.0 || userLon != 0.0)) {
                        val lastPt = current.breadcrumbs.lastOrNull()
                        val movedEnough = lastPt == null || com.kostadinosk.pulsemesh.service.LiveMeshNetworkService.calculateDistanceMeters(
                            lastPt.lat, lastPt.lon, userLat, userLon
                        ) >= 4.0
                        if (movedEnough) {
                            val updatedTrail = (current.breadcrumbs + BreadcrumbPoint(
                                lat = userLat,
                                lon = userLon,
                                altM = current.barometricAltitudeMeters ?: 0.0,
                                timestamp = System.currentTimeMillis()
                            )).takeLast(500)
                            prefs.saveBreadcrumbs(updatedTrail)
                            updatedTrail
                        } else {
                            current.breadcrumbs
                        }
                    } else {
                        current.breadcrumbs
                    }

                    current.copy(
                        userLatitude = userLat,
                        userLongitude = userLon,
                        isGpsLocked = gps.isLocked,
                        gpsStatusMessage = gps.statusMessage,
                        usingRealGps = gps.isLocked && !gps.isManualPin,
                        nodes = updatedNodes,
                        breadcrumbs = nextBreadcrumbs
                    )
                }
            }
        }

        viewModelScope.launch {
            bleRadioService.txState.collect { tx ->
                _uiState.update { it.copy(bleTxState = tx) }
            }
        }
        viewModelScope.launch {
            bleRadioService.isRxSnifferActive.collect { active ->
                _uiState.update { it.copy(isBleRxSnifferActive = active) }
            }
        }
        viewModelScope.launch {
            bleRadioService.scannedDevices.collect { list ->
                _uiState.update { it.copy(scannedBleDevices = list) }
            }
        }
        viewModelScope.launch {
            bleRadioService.totalRxPacketsCount.collect { count ->
                _uiState.update { it.copy(totalBleRxPackets = count) }
            }
        }

        // Start real-time Compass (Rotation Vector / Magnetometer), Barometer Altitude & Step Dead-Reckoning service
        val detectedHwReport = runCatching { com.kostadinosk.pulsemesh.util.HardwareCapabilityDetector.detect(application) }.getOrNull()
        val initialWifiAwareActive = autoHotspotNegotiator.isWifiAwareEnabled &&
            (detectedHwReport?.wifiAwareSupported != false)
        _uiState.update {
            it.copy(
                themePreset = prefs.themePreset,
                themeBrightness = prefs.themeBrightness,
                hardwareReport = detectedHwReport,
                localDeviceModel = detectedHwReport?.resolvedMarketingName ?: it.localDeviceModel,
                wifiAwareEnabled = initialWifiAwareActive
            )
        }
        if (prefs.isBackgroundRelayServiceEnabled) {
            syncBackgroundRelayService()
        }
        sensorService.onStepDetected = { headingDeg ->
            val st = _uiState.value
            if (st.isDeadReckoningEnabled) {
                val baseLat = st.userLatitude.takeIf { it != 0.0 } ?: 37.9838
                val baseLon = st.userLongitude.takeIf { it != 0.0 } ?: 23.7275
                val (nextLat, nextLon) = com.kostadinosk.pulsemesh.service.TacticalSensorService.stepAdvanceLatLon(
                    lat = baseLat,
                    lon = baseLon,
                    headingDeg = headingDeg
                )
                val updatedTrail = if (st.isBreadcrumbRecording) {
                    (st.breadcrumbs + BreadcrumbPoint(
                        lat = nextLat,
                        lon = nextLon,
                        altM = st.barometricAltitudeMeters ?: 0.0,
                        timestamp = System.currentTimeMillis()
                    )).takeLast(500).also { prefs.saveBreadcrumbs(it) }
                } else {
                    st.breadcrumbs
                }
                _uiState.update { cur ->
                    cur.copy(
                        userLatitude = nextLat,
                        userLongitude = nextLon,
                        breadcrumbs = updatedTrail
                    )
                }
            }
        }
        sensorService.start()
        gpsService.startWatchingLocation()
        viewModelScope.launch {
            sensorService.sensorState.collect { sState ->
                _uiState.update { current ->
                    val resolvedAlt = sState.barometricAltitudeMeters ?: current.barometricAltitudeMeters
                    val rawDeltaHdg = kotlin.math.abs(sState.deviceHeadingDeg - current.deviceHeadingDeg) % 360f
                    val wrappedDeltaHdg = minOf(rawDeltaHdg, 360f - rawDeltaHdg)
                    val altDelta = if (resolvedAlt != null && current.barometricAltitudeMeters != null) {
                        kotlin.math.abs(resolvedAlt - current.barometricAltitudeMeters)
                    } else if (resolvedAlt != current.barometricAltitudeMeters) 999.0 else 0.0

                    val meaningfulChange = wrappedDeltaHdg >= 2.5f ||
                        altDelta >= 0.8 ||
                        sState.stepCount != current.stepCount ||
                        sState.weatherTrendLabel != current.weatherTrendLabel ||
                        sState.isStormAlertActive != current.isStormAlertActive ||
                        sState.hasBarometerSensor != current.hasBarometerSensor

                    if (!meaningfulChange) {
                        current
                    } else {
                        val selfAlt = current.nodes.firstOrNull { it.isSelf }?.altitudeM
                        val updatedNodes = if (resolvedAlt != null && (selfAlt == null || kotlin.math.abs(selfAlt - resolvedAlt) >= 1.0)) {
                            current.nodes.map { node ->
                                if (node.isSelf) node.copy(altitudeM = resolvedAlt) else node
                            }
                        } else {
                            current.nodes
                        }
                        current.copy(
                            deviceHeadingDeg = sState.deviceHeadingDeg,
                            barometricPressureHpa = sState.barometricPressureHpa,
                            barometricAltitudeMeters = resolvedAlt,
                            hasBarometerSensor = sState.hasBarometerSensor,
                            pressureTrendHpaPer3h = sState.pressureTrendHpaPer3h,
                            weatherTrendLabel = sState.weatherTrendLabel,
                            isStormAlertActive = sState.isStormAlertActive,
                            stepCount = sState.stepCount,
                            nodes = updatedNodes
                        )
                    }
                }
                if (sState.hasBarometerSensor && sState.isStormAlertActive) {
                    val nowStorm = System.currentTimeMillis()
                    if (nowStorm - lastStormAlertBroadcastMs > 30 * 60_000L) {
                        lastStormAlertBroadcastMs = nowStorm
                        val deltaStr = String.format(java.util.Locale.US, "%.1f", sState.pressureTrendHpaPer3h ?: -3.0f)
                        val pVal = String.format(java.util.Locale.US, "%.1f", sState.barometricPressureHpa ?: 1000f)
                        val alertText = "BAROMETRIC STORM ALERT: Pressure dropped $deltaStr hPa (now $pVal hPa)"
                        val st = _uiState.value
                        val pkt = com.kostadinosk.pulsemesh.service.WireMeshPacket(
                            packetId = "wx_${nowStorm and 0xFFFFF}",
                            srcNodeId = st.localNodeId,
                            srcCallsign = st.operatorCallsign,
                            dstNodeId = "ALL",
                            type = "WEATHER_ALERT",
                            payload = alertText,
                            ttl = 5,
                            hops = 0,
                            timestamp = nowStorm
                        )
                        sendOmniPacket(pkt)
                    }
                }
            }
        }

        // Sync LoRa Companion Bridge, Verified APK Updater state, and NFC Tap-to-Pair Identity Payload
        viewModelScope.launch {
            loraBridge.state.collect { lState ->
                _uiState.update { it.copy(loraBridgeState = lState) }
            }
        }
        viewModelScope.launch {
            com.kostadinosk.pulsemesh.service.VerifiedApkUpdater.status.collect { uState ->
                _uiState.update { it.copy(apkUpdateInstallState = uState) }
            }
        }
        syncNfcPairingPayload()
        viewModelScope.launch {
            _uiState.collect { st ->
                val fpKey = "${st.localNodeId}|${st.operatorCallsign}|${st.claimedUsername}|${st.ecPublicKey}"
                if (fpKey != lastNfcIdentityKey) {
                    lastNfcIdentityKey = fpKey
                    syncNfcPairingPayload()
                }
            }
        }
    }

    internal fun buildMergedNodesList(currentSelfNodes: List<MeshNode>): List<MeshNode> {
        val selfNode = currentSelfNodes.firstOrNull { it.isSelf } ?: MeshNode(
            id = _uiState.value.localNodeId,
            callsign = "${_uiState.value.operatorCallsign} (Self)",
            model = _uiState.value.selectedPhoneProfile.modelName,
            isSelf = true
        )
        val peers = peersBackingMap.values
            .filter { !it.isSelf && !isBlockedFakeCallsign(it.callsign) }
            .sortedBy { it.id }
        return listOf(selfNode) + peers
    }

    internal fun updatePeerIpAddress(peerNodeId: String, ipAddress: String) {
        if (peerNodeId.isBlank() || ipAddress.isBlank()) return
        val normPeer = normalizeId(peerNodeId)
        val now = System.currentTimeMillis()
        val existing = peersBackingMap[normPeer]
        if (existing != null) {
            peersBackingMap[normPeer] = existing.copy(
                ipAddress = ipAddress,
                lastHeardAgoSec = 0,
                lastSeenMs = now,
                transports = existing.transports + "UDP/LAN"
            )
        }
        _uiState.update { current ->
            val updatedNodes = current.nodes.map { node ->
                if (!node.isSelf && normalizeId(node.id) == normPeer) {
                    node.copy(
                        ipAddress = ipAddress,
                        lastHeardAgoSec = 0,
                        lastSeenMs = now,
                        transports = node.transports + "UDP/LAN"
                    )
                } else {
                    node
                }
            }
            current.copy(nodes = updatedNodes)
        }
    }

    /**
     * Rule 1 & Rule 2: Decoupled Instant <1s Peer Registration + Throttled UI State Updates (1,500ms).
     * - Maintains thread-safe `peersBackingMap = ConcurrentHashMap<String, MeshNode>()`.
     * - When a beacon or heartbeat arrives from an existing peer, updates `peersBackingMap[normSrc]` immediately in memory,
     *   and ONLY pushes a snapshot to the Compose UI state at most once every `1,500ms` OR immediately when a brand-new peer ID is discovered (`forceImmediateUiUpdate`).
     */
    fun registerOrUpdatePeerInstant(
        peerNodeId: String,
        callsign: String = "",
        lat: Double? = null,
        lng: Double? = null,
        altitude: Double? = null,
        battery: Int? = null,
        rssiDbm: Int = -55,
        ipAddress: String = "",
        isHotspotHost: Boolean = false,
        sourceTransport: String = "BLE",
        nowMs: Long = System.currentTimeMillis(),
        forceImmediateUiUpdate: Boolean = false,
        hopCount: Int? = null,
        isGateway: Boolean = false
    ) { registerOrUpdatePeerInstantImpl(peerNodeId, callsign, lat, lng, altitude, battery, rssiDbm, ipAddress, isHotspotHost, sourceTransport, nowMs, forceImmediateUiUpdate, hopCount, isGateway) }

    /**
     * Prunes a peer from `peersBackingMap` and `activePeers` ONLY if (nowMs - peer.lastSeenMs > 45_000L) (45 seconds).
     */
    fun pruneStalePeers(nowMs: Long = System.currentTimeMillis()) {
        val staleKeys = mutableListOf<String>()
        for ((key, peer) in peersBackingMap) {
            val elapsedMs = nowMs - peer.lastSeenMs
            if (elapsedMs > PEER_STALE_TIMEOUT_MS) {
                staleKeys.add(key)
            } else {
                peersBackingMap[key] = peer.copy(
                    lastHeardAgoSec = (elapsedMs / 1000L).toInt().coerceAtLeast(0)
                )
            }
        }
        for (k in staleKeys) {
            peersBackingMap.remove(k)
            dtnFlushedPeers.remove(k)
            relayRateMap.remove(k)
        }
        // Prune pendingChatAcks if unbounded
        if (pendingChatAcks.size > 2000) {
            val acksIter = pendingChatAcks.keys.iterator()
            var ackPruned = 0
            while (acksIter.hasNext() && ackPruned < 500) {
                acksIter.next()
                acksIter.remove()
                ackPruned++
            }
        }
        lastPeerUiSnapshotMs = nowMs
        _uiState.update { current ->
            val kept = current.nodes.mapNotNull { node ->
                if (node.isSelf) {
                    node.copy(lastHeardAgoSec = 0, lastSeenMs = nowMs)
                } else {
                    val normId = normalizeId(node.id)
                    val backing = peersBackingMap[normId]
                    val elapsedMs = nowMs - (backing?.lastSeenMs ?: node.lastSeenMs)
                    if (elapsedMs > PEER_STALE_TIMEOUT_MS) {
                        peersBackingMap.remove(normId)
                        dtnFlushedPeers.remove(normId)
                        null
                    } else {
                        (backing ?: node).copy(lastHeardAgoSec = (elapsedMs / 1000L).toInt().coerceAtLeast(0))
                    }
                }
            }
            current.copy(
                nodes = kept,
                activePeerCount = kept.count { !it.isSelf }
            )
        }
    }

    /**
     * Top-Bar Hotspot Button Action (`toggleOrConnectHotspot`):
     * - Case 1: If a discovered peer in `activePeers` is broadcasting `hotspotSsid` / `hotspotPass`, immediately connects
     *   to that peer's hotspot and updates the button to `"HOTSPOT: LINKED"`.
     * - Case 2: If no peer hotspot is active yet, creates a Wi-Fi Direct group (`wifiP2pManager.createGroup`) with automatic
     *   fallback to `LocalOnlyHotspot`, updates the button to `"HOTSPOT: HOSTING (...)"`, and broadcasts `HOTSPOT_AUTO_JOIN` over BLE.
     * - Case 3: If already hosting or linked, stops the group and resets the button to `"HOTSPOT: OFF"`.
     */
    fun hostHotspotExplicitly() {
        hotspotWebPortalRequested = true
        pulseMeshWebServer.start(com.kostadinosk.pulsemesh.service.AutoHotspotNegotiator.LOCAL_HOTSPOT_IP)
        // Standard SoftAP (LocalOnlyHotspot / active System Hotspot) FIRST for 100% iPhone/Android/browser TCP compatibility;
        // LocalHotspotManager automatically falls back to Wi-Fi Direct P2P if LocalOnlyHotspot is unavailable.
        hotspotManager.startLocalHotspot()
        val liveBtn = if (hotspotManager.hotspotState.value.isActive) {
            "HOTSPOT: HOSTING (${hotspotManager.hotspotState.value.ssid.ifBlank { "AP" }})"
        } else {
            "HOTSPOT: STARTING..."
        }
        _uiState.update { it.copy(hotspotButtonText = liveBtn) }
        triggerHaptic(50)
    }

    fun joinPeerHotspotExplicitly() {
        val peerWithHotspot = (_uiState.value.nodes.filter { !it.isSelf } + peersBackingMap.values)
            .firstOrNull { it.hotspotPass.isNotBlank() }
        val peerCreds = peerWithHotspot?.let {
            Triple(it.id, it.hotspotSsid, it.hotspotPass)
        }
        val peerIpHint = peerWithHotspot?.ipAddress.orEmpty()
        val nextBtnState = autoHotspotNegotiator.joinPeerHotspotExplicitly(
            discoveredPeerHotspot = peerCreds,
            peerHostIpHint = peerIpHint
        )
        _uiState.update { it.copy(hotspotButtonText = nextBtnState) }
        triggerHaptic(50)
    }

    fun stopHotspotExplicitly() {
        hotspotWebPortalRequested = false
        val nextBtnState = autoHotspotNegotiator.stopHotspotExplicitly(
            onStopLocalHotspot = { hotspotManager.stopLocalHotspot() }
        )
        if (!manualWebPortalPinned) {
            pulseMeshWebServer.stop()
        }
        _uiState.update { it.copy(hotspotButtonText = nextBtnState) }
        triggerHaptic(50)
    }

    fun toggleOrConnectHotspot() {
        val cur = autoHotspotNegotiator.status.value
        val curBtn = _uiState.value.hotspotButtonText
        val isHostingOrLinked = cur.isHotspotHost ||
            hotspotManager.hotspotState.value.isActive ||
            cur.buttonStateText.startsWith("HOTSPOT: HOSTING") ||
            cur.buttonStateText == "HOTSPOT: LINKED" ||
            curBtn.contains("HOST", ignoreCase = true) ||
            curBtn.contains("LINKED", ignoreCase = true) ||
            curBtn.contains("CONNECTED", ignoreCase = true) ||
            curBtn.contains("STARTING", ignoreCase = true)

        if (isHostingOrLinked) {
            stopHotspotExplicitly()
            return
        }

        val peerWithHotspot = (_uiState.value.nodes.filter { !it.isSelf } + peersBackingMap.values)
            .firstOrNull { it.hotspotPass.isNotBlank() }

        if (peerWithHotspot != null) {
            joinPeerHotspotExplicitly()
            return
        }

        hostHotspotExplicitly()
    }

    fun triggerAutoConnectHotspot() {
        toggleOrConnectHotspot()
    }

    fun healHotspotLinkNow() {
        val peerWithHotspot = (_uiState.value.nodes.filter { !it.isSelf } + peersBackingMap.values)
            .firstOrNull { it.hotspotPass.isNotBlank() }
        val summary = autoHotspotNegotiator.healHotspotConnectionNow(peerWithHotspot?.id.orEmpty())
        _uiState.update {
            it.copy(
                pttStatus = summary,
                hotspotButtonText = autoHotspotNegotiator.status.value.buttonStateText
            )
        }
        pingMeshNow()
        triggerHaptic(50)
    }

    fun cycleVoiceClarityPreset() {
        val next = audioService.cycleVoiceClarityPreset()
        _uiState.update {
            it.copy(
                pttStatus = "VOICE DSP: ${next.label}"
            )
        }
        triggerHaptic(35)
    }

    internal fun initializeNodes() {
        val selfId = _uiState.value.localNodeId
        val selfCallsign = "${_uiState.value.operatorCallsign} (Self)"
        val selfModel = _uiState.value.selectedPhoneProfile.modelName
        val realBattery = _uiState.value.realBatteryPercent

        val selfNode = MeshNode(
            id = selfId,
            callsign = selfCallsign,
            model = selfModel,
            latitude = _uiState.value.userLatitude ?: 0.0,
            longitude = _uiState.value.userLongitude ?: 0.0,
            altitudeM = 0.0,
            speedKmh = 0.0,
            batteryPercent = realBattery,
            rssiDbm = -42,
            snrDb = 12.5,
            hopCount = 0,
            lastHeardAgoSec = 0,
            lastSeenMs = System.currentTimeMillis(),
            isSelf = true,
            chipsetProfile = ChipsetProfile.QUALCOMM_SNAPDRAGON
        )

        _uiState.update { it.copy(nodes = listOf(selfNode), activePeerCount = 0) }
    }

    internal fun initializeWaypoints() {
        _uiState.update { it.copy(waypoints = emptyList()) }
    }

    internal fun initializePackets() {
        refreshConversationsList()
    }

    internal fun startTelemetrySimulation() {
        telemetryTickJob?.cancel()
        telemetryTickJob = viewModelScope.launch {
            while (isActive) {
                delay(5000)
                val currentBattery = HardwareDetector.readBatteryPercentage(getApplication())
                val now = System.currentTimeMillis()
                pruneStalePeers(now)
                _uiState.update { current ->
                    val updatedNodes = current.nodes.map { node ->
                        if (node.isSelf) {
                            node.copy(batteryPercent = currentBattery, lastHeardAgoSec = 0, lastSeenMs = now)
                        } else {
                            node
                        }
                    }
                    current.copy(nodes = updatedNodes, realBatteryPercent = currentBattery)
                }
                applyBatterySaver(currentBattery)
            }
        }
    }

    fun selectPhoneModel(profile: PhoneModelProfile) {
        prefs.selectedProfileId = profile.id
        prefs.deviceProfileName = profile.modelName
        prefs.isMismatchOverrideConfirmed = false

        val hw = _uiState.value.detectedHardware ?: HardwareDetector.detectHardware(getApplication())
        val mismatch = HardwareDetector.evaluateMismatch(hw, profile)

        _uiState.update { current ->
            val updatedNodes = current.nodes.map { node ->
                if (node.isSelf) node.copy(model = profile.modelName) else node
            }
            current.copy(
                selectedPhoneProfile = profile,
                localDeviceModel = profile.modelName,
                hardwareMismatchReport = mismatch,
                isMismatchOverrideConfirmed = true,
                showMismatchWarningDialog = false,
                nodes = updatedNodes
            )
        }
        triggerHaptic(30)
    }

    fun autoSwitchToDetectedHardware() {
        val freshHw = HardwareDetector.detectHardware(getApplication())
        val recommended = HardwareDetector.resolveAutoMatchedProfile(freshHw)

        prefs.selectedProfileId = recommended.id
        prefs.deviceProfileName = recommended.modelName
        prefs.isMismatchOverrideConfirmed = true

        val mismatch = HardwareDetector.evaluateMismatch(freshHw, recommended)

        _uiState.update { current ->
            val updatedNodes = current.nodes.map { node ->
                if (node.isSelf) node.copy(model = recommended.modelName) else node
            }
            current.copy(
                detectedHardware = freshHw,
                selectedPhoneProfile = recommended,
                localDeviceModel = recommended.modelName,
                hardwareMismatchReport = mismatch,
                isMismatchOverrideConfirmed = true,
                showMismatchWarningDialog = false,
                nodes = updatedNodes
            )
        }
        triggerHaptic(50)
    }

    fun forceOverrideMismatch() {
        prefs.isMismatchOverrideConfirmed = true
        _uiState.update { it.copy(isMismatchOverrideConfirmed = true, showMismatchWarningDialog = false) }
        triggerHaptic(40)
    }

    fun openMismatchDialog() {
        _uiState.update { it.copy(showMismatchWarningDialog = true) }
        triggerHaptic(25)
    }

    fun closeMismatchDialog() {
        _uiState.update { it.copy(showMismatchWarningDialog = false) }
        triggerHaptic(20)
    }

    fun openSetupWizard() {
        _uiState.update { it.copy(showSetupWizard = true) }
        triggerHaptic(30)
    }

    fun closeSetupWizard() {
        val previousNodeId = _uiState.value.localNodeId.ifBlank { prefs.nodeId }
        prefs.isFirstLaunchCompleted = true
        _uiState.update { it.copy(showSetupWizard = false) }
        transitionLocalNodeIdentity(previousNodeId, _uiState.value.localNodeId, _uiState.value.operatorCallsign)
        triggerHaptic(20)
    }

    fun saveDeviceProfile(
        callsign: String,
        nodeId: String,
        profile: PhoneModelProfile,
        pureOffGrid: Boolean,
        internetBridge: Boolean
    ) { saveDeviceProfileImpl(callsign, nodeId, profile, pureOffGrid, internetBridge) }

    fun setTab(index: Int) {
        _uiState.update { it.copy(selectedTabIndex = index) }
        triggerHaptic(20)
    }

    fun selectNode(node: MeshNode?) {
        _uiState.update { it.copy(selectedNode = node) }
        triggerHaptic(25)
    }

    fun setMapRenderMode(mode: MapRenderMode) {
        _uiState.update { it.copy(mapRenderMode = mode) }
        triggerHaptic(30)
    }

    fun broadcastGpsBeacon() {
        triggerHaptic(50)
        val state = _uiState.value
        val pktId = "PKT#${Random.nextInt(500, 999)}"
        val lat = state.userLatitude
        val lon = state.userLongitude
        val (outTransport, outRssi) = resolveActiveOutboundTransportAndRssi(null)
        val badge = "[$pktId | ${state.localNodeId}->ALL | Hops: 0/5 | $outTransport]"
        val content = "GPS POSITION: ${String.format("%.4f", lat)}°N, ${String.format("%.4f", lon)}°E | Alt: 142m | Battery: ${state.realBatteryPercent}%"

        val newPacket = MeshPacket(
            id = pktId,
            sourceId = state.localNodeId,
            destId = "ALL",
            sourceCallsign = "${state.operatorCallsign} (Self)",
            type = PacketType.GPS_BEACON,
            content = content,
            hops = 0,
            rssiDbm = outRssi,
            transport = outTransport,
            rawHexBadge = badge,
            isIncoming = false
        )

        _uiState.update { it.copy(packets = listOf(newPacket) + it.packets) }
    }

    fun dropWaypoint(title: String, type: WaypointType, lat: Double, lon: Double) { dropWaypointImpl(title, type, lat, lon) }

    fun toggleSosBeacon() { toggleSosBeaconImpl() }

    fun dismissUsernamePopup() {
        prefs.accountRecoveryKey = ""
        _uiState.update {
            it.copy(
                showUsernamePopup = false,
                usernamePopupTitle = "",
                usernamePopupMessage = "",
                accountRecoveryKey = ""
            )
        }
    }

    fun setUsernameRelayUrl(
        rawUrl: String,
        onResult: ((Boolean, String) -> Unit)? = null
    ) { setUsernameRelayUrlImpl(rawUrl, onResult) }

    data class RestoredBackupSummary(
        val restoredMessages: Int,
        val restoredThreads: Int,
        val restoredContacts: Int,
        val restoredGroups: Int
    )

    /**
     * Builds a complete JSON snapshot of the operator's chats, contacts, trusted peer public keys,
     * mesh groups (with AES keys), and app settings so logging in on another device moves all data.
     */
    fun buildEncryptedAccountSnapshotJson(maxJsonChars: Int = 340_000) : String = buildEncryptedAccountSnapshotJsonImpl(maxJsonChars)

    /**
     * Restores all account data (chats, contacts, peer public keys, mesh groups & settings)
     * from a decrypted JSON snapshot onto this device.
     */
    fun restoreAccountSnapshotFromJson(snapshotJson: String) : RestoredBackupSummary = restoreAccountSnapshotFromJsonImpl(snapshotJson)

    fun scheduleAccountBackupSync(immediate: Boolean = false) {
        val uname = prefs.claimedUsername
        if (uname.isBlank() || prefs.isUsernameOnHold || !_uiState.value.isInternetEnabled) return
        if (!TacticalE2eeManager.isValidEcPrivateKeyBase64(prefs.ecPrivateKey)) return
        backupSyncJob?.cancel()
        backupSyncJob = viewModelScope.launch(Dispatchers.IO) {
            if (!immediate) delay(3000)
            syncAccountBackupNowInternal()
        }
    }

    fun syncAccountBackupNow(onResult: ((Boolean, String) -> Unit)? = null) {
        val uname = prefs.claimedUsername
        if (uname.isBlank()) {
            val msg = "Claim or log into a @username first to sync encrypted backups."
            _uiState.update { it.copy(lastAccountBackupSyncStatus = msg) }
            onResult?.invoke(false, msg)
            return
        }
        val canSync = _uiState.value.isInternetEnabled || hasValidatedOsInternet()
        if (!canSync) {
            val msg = "Enable Hybrid Internet to upload your encrypted backup."
            _uiState.update { it.copy(lastAccountBackupSyncStatus = msg) }
            onResult?.invoke(false, msg)
            return
        }
        if (!_uiState.value.isInternetEnabled) {
            toggleInternetEnabled(true)
        }
        _uiState.update { it.copy(lastAccountBackupSyncStatus = "Encrypting & syncing all device data...") }
        viewModelScope.launch(Dispatchers.IO) {
            val ok = syncAccountBackupNowInternal()
            val msg = if (ok) {
                "Encrypted backup synced (chats, contacts, groups & settings)"
            } else {
                "Backup sync failed — will retry automatically."
            }
            _uiState.update { it.copy(lastAccountBackupSyncStatus = msg) }
            onResult?.invoke(ok, msg)
        }
    }

    internal suspend fun syncAccountBackupNowInternal(): Boolean {
        val uname = prefs.claimedUsername
        if (uname.isBlank() || prefs.isUsernameOnHold || !_uiState.value.isInternetEnabled) return false
        val maxJsonChars = if (prefs.usernameRelayUrl.isNotBlank()) 450_000 else 180_000
        val snapshotJson = buildEncryptedAccountSnapshotJson(maxJsonChars = maxJsonChars)
        val encrypted = TacticalE2eeManager.encryptAccountBackup(
            snapshotJson = snapshotJson,
            privateKeyBase64 = prefs.ecPrivateKey,
            saltHex = prefs.accountSaltHex
        )
        if (encrypted.isBlank()) return false
        val authVerifier = prefs.accountAuthToken.takeIf { it.isNotBlank() }?.let {
            TacticalE2eeManager.hashAuthToken(it)
        }.orEmpty()
        val ok = meshNetworkService.publishAccountBackup(
            username = uname,
            encryptedBackup = encrypted,
            authToken = prefs.accountAuthToken,
            authVerifierHash = authVerifier,
            publicKeyBase64 = prefs.ecPublicKey
        )
        if (ok) {
            prefs.lastAccountBackupSyncAt = System.currentTimeMillis()
            _uiState.update {
                it.copy(lastAccountBackupSyncStatus = "Encrypted device sync up to date")
            }
        }
        return ok
    }

    internal fun refreshSignedUsernameClaimIfNeeded() {
        val uname = prefs.claimedUsername
        if (uname.isBlank() || prefs.isUsernameOnHold || !_uiState.value.isInternetEnabled) return
        if (prefs.usernameRelayUrl.isNotBlank()) return // Permanent Cloudflare D1 doesn't need keep-alive refresh
        val now = System.currentTimeMillis()
        if (prefs.lastUsernameClaimRefreshAt > 0L && now - prefs.lastUsernameClaimRefreshAt < 4 * 60 * 60 * 1000L) return
        val existing = prefs.getUsernameClaim(uname) ?: return
        val signed = if (existing.claimVersion >= 2 && existing.signatureBase64.isNotBlank()) {
            existing
        } else {
            TacticalE2eeManager.signUsernameClaim(existing, prefs.ecPrivateKey)
        }
        viewModelScope.launch(Dispatchers.IO) {
            if (meshNetworkService.publishUsernameClaim(signed)) {
                prefs.lastUsernameClaimRefreshAt = System.currentTimeMillis()
                prefs.saveUsernameClaim(signed)
            }
        }
    }

    /**
     * Checks any locally held offline username against the global registry once online.
     * - If still unclaimed (or matches our owner proof), confirms it globally and shows a popup.
     * - If someone else claimed it first, releases the hold and alerts the user via a popup.
     */
    fun syncPendingUsernameHoldIfOnline(onComplete: ((Boolean, String) -> Unit)? = null) { syncPendingUsernameHoldIfOnlineImpl(onComplete) }

    /**
     * Reserves a unique @username first-come-first-serve with a 4–6 digit PIN + generated Recovery Key,
     * OR recovers/logs in to an existing @username when the matching 4–6 digit PIN or Recovery Key is provided.
     * When offline, places the new username ON HOLD and notifies the user with a popup that it will be theirs
     * if not taken when they get back online.
     */
    fun claimOrRecoverUsername(
        rawUsername: String,
        pin: String,
        recoveryKeyInput: String = "",
        isRecoveryMode: Boolean = false,
        onResult: ((Boolean, String) -> Unit)? = null
    ) { claimOrRecoverUsernameImpl(rawUsername, pin, recoveryKeyInput, isRecoveryMode, onResult) }

    internal val retiredPeerNormIds = java.util.concurrent.ConcurrentHashMap<String, Long>()
    internal val lastKeyResyncSentMs = java.util.concurrent.ConcurrentHashMap<String, Long>()

    internal fun isPeerNodeRetired(rawOrNormId: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        val norm = normalizeId(rawOrNormId)
        if (norm.isBlank()) return false
        val retiredAt = retiredPeerNormIds[norm] ?: return false
        if (nowMs - retiredAt > 600_000L) {
            retiredPeerNormIds.remove(norm)
            return false
        }
        return true
    }

    internal fun evictReplacedPeerNode(oldIdRaw: String, newNodeId: String) {
        val oldNorm = normalizeId(oldIdRaw)
        val newNorm = normalizeId(newNodeId)
        val normSelf = normalizeId(_uiState.value.localNodeId)
        if (oldNorm.isBlank() || oldNorm == normSelf || oldNorm == newNorm) return

        retiredPeerNormIds[oldNorm] = System.currentTimeMillis()
        if (newNorm.isNotBlank()) {
            retiredPeerNormIds.remove(newNorm)
        }
        val prevPeer = peersBackingMap.remove(oldNorm)
        dtnFlushedPeers.remove(oldNorm)
        autoHotspotNegotiator.removeReplacedPeer(oldIdRaw, newNodeId)
        offGridBleEngine.markPeerRetired(oldIdRaw)

        if (prevPeer != null && newNorm.isNotBlank()) {
            peersBackingMap[newNorm]?.let { curPeer ->
                val validPrevSsid = prevPeer.hotspotSsid.takeIf { !it.equals("DIRECT-PM-$oldNorm", ignoreCase = true) }.orEmpty()
                val validPrevPass = if (validPrevSsid.isNotBlank()) prevPeer.hotspotPass else ""
                peersBackingMap[newNorm] = curPeer.copy(
                    ipAddress = curPeer.ipAddress.ifBlank { prevPeer.ipAddress },
                    isHotspotHost = curPeer.isHotspotHost || prevPeer.isHotspotHost,
                    hotspotSsid = curPeer.hotspotSsid.ifBlank { validPrevSsid },
                    hotspotPass = curPeer.hotspotPass.ifBlank { validPrevPass }
                )
            }
        }

        // Clean up any empty DM thread that had auto-targeted the retired pre-login node ID
        for (tid in persistentChatManager.getAllThreadIds()) {
            if (tid.startsWith("dm_") && normalizeId(tid.removePrefix("dm_")) == oldNorm) {
                if (persistentChatManager.getPacketsForThread(tid).isEmpty()) {
                    persistentChatManager.deleteThread(tid)
                }
            }
        }

        _uiState.update { cur ->
            val cleaned = buildMergedNodesList(
                cur.nodes.filterNot { !it.isSelf && normalizeId(it.id) == oldNorm }
            )
            val nextSelectedThread = if (
                cur.selectedThreadId != null &&
                cur.selectedThreadId.startsWith("dm_") &&
                normalizeId(cur.selectedThreadId.removePrefix("dm_")) == oldNorm &&
                newNorm.isNotBlank()
            ) {
                "dm_0x$newNorm"
            } else {
                cur.selectedThreadId
            }
            cur.copy(
                nodes = cleaned,
                activePeerCount = cleaned.count { !it.isSelf },
                selectedThreadId = nextSelectedThread
            )
        }
        refreshConversationsList()
    }

    /**
     * Retires a previous local default node ID when signing in, reserving `@username`, or regenerating node ID,
     * refreshing NSD / Hotspot / BLE advertising and notifying nearby peers (`NODE_REPLACED`) so peers never see double hosts.
     */
    internal fun transitionLocalNodeIdentity(previousNodeId: String, newNodeId: String, newCallsign: String) {
        val oldNorm = normalizeId(previousNodeId)
        val newNorm = normalizeId(newNodeId)
        if (newNorm.isNotBlank()) {
            retiredPeerNormIds.remove(newNorm)
        }
        autoHotspotNegotiator.refreshLocalIdentityAndRetireNode(previousNodeId)
        offGridBleEngine.updateCallStateBeacon(
            com.kostadinosk.pulsemesh.service.OffGridBleMeshEngine.CALL_STATE_BYTE_IDLE,
            "ALL"
        )
        pulseMeshWebServer.notifyStateChanged()
        if (oldNorm.isNotBlank() && oldNorm != newNorm) {
            retiredPeerNormIds[oldNorm] = System.currentTimeMillis()
            peersBackingMap.remove(oldNorm)
            dtnFlushedPeers.remove(oldNorm)
            offGridBleEngine.markPeerRetired(previousNodeId)
            val nowTag = System.currentTimeMillis() and 0xFFFF
            val replacePkt = com.kostadinosk.pulsemesh.service.WireMeshPacket(
                packetId = "nrep_${oldNorm}_${newNorm}_$nowTag",
                srcNodeId = newNodeId,
                srcCallsign = newCallsign,
                dstNodeId = "ALL",
                type = "NODE_REPLACED",
                payload = previousNodeId,
                ttl = 5,
                hops = 0,
                senderPubKey = prefs.ecPublicKey,
                srcUsername = _uiState.value.claimedUsername
            )
            sendMeshPacket(replacePkt)
            viewModelScope.launch(Dispatchers.IO) {
                delay(300L)
                sendMeshPacket(replacePkt.copy(packetId = "nrep_${oldNorm}_${newNorm}_${nowTag}_2"))
                delay(600L)
                sendMeshPacket(replacePkt.copy(packetId = "nrep_${oldNorm}_${newNorm}_${nowTag}_3"))
            }
        }
        pingMeshNow()
        announcePublicKey(force = true)
    }

    internal fun broadcastUsernameClaimOnMesh(record: com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord) {
        val pkt = com.kostadinosk.pulsemesh.service.WireMeshPacket(
            packetId = "uclaim_${record.username}_${System.currentTimeMillis() and 0xFFFF}",
            srcNodeId = record.nodeId,
            srcCallsign = record.displayName,
            dstNodeId = "BROADCAST",
            type = "USERNAME_CLAIM",
            payload = record.toPublicWireJson().toString(),
            ttl = 5,
            hops = 0,
            senderPubKey = record.publicKeyBase64,
            srcUsername = record.username
        )
        sendMeshPacket(pkt)
    }

    /**
     * Connects to a distant (or nearby) friend solely by their unique @username, resolves their Node ID & EC public key,
     * opens/creates a 1-on-1 DM thread, and switches directly to that chat.
     */
    fun connectByUsername(
        rawFriendUsername: String,
        onResult: ((Boolean, String) -> Unit)? = null
    ) { connectByUsernameImpl(rawFriendUsername, onResult) }

    /**
     * Resolves the real active outbound transport label (`"BLE 1M"`, `"BLE CODED"`, `"BLE GATT"`, `"HOTSPOT WIFI"`, or `"HYBRID CELL"`)
     * and the real measured RSSI (`Int?`, null when sent via Hybrid Internet or when no RF measurement exists).
     */
    fun resolveActiveOutboundTransportAndRssi(targetPeer: MeshNode? = null): Pair<String, Int?> {
        val state = _uiState.value
        val peerRssi = targetPeer?.rssiDbm?.takeIf { it in -120..-10 && it != -42 }
            ?: peersBackingMap.values.firstOrNull()?.rssiDbm?.takeIf { it in -120..-10 && it != -42 }
            ?: offGridBleEngine.telemetry.value.lastRssiDbm.takeIf { it in -120..-10 }

        return when {
            autoHotspotNegotiator.hasHighSpeedLink() -> {
                val wifiRssi = autoHotspotNegotiator.getRealWifiRssiDbm() ?: peerRssi
                Pair("HOTSPOT WIFI", wifiRssi)
            }
            offGridBleEngine.connectedGattClients.isNotEmpty() || offGridBleEngine.connectedServerDevices.isNotEmpty() -> {
                Pair("BLE GATT", peerRssi)
            }
            state.isInternetEnabled -> {
                Pair("HYBRID CELL", null)
            }
            else -> {
                val phy = targetPeer?.lastBlePhy?.takeIf { it.isNotBlank() }
                    ?: peersBackingMap.values.firstOrNull()?.lastBlePhy?.takeIf { it.isNotBlank() }
                    ?: "BLE 1M"
                Pair(phy, peerRssi)
            }
        }
    }

    /**
     * Creates a new multi-peer `MeshGroup`, saves it to `SharedPreferences`, adds its conversation to `CHATS`,
     * and broadcasts a `GROUP_INVITE` packet so all invited member nodes automatically add the group!
     */
    fun createMeshGroup(groupName: String, memberNodeIds: List<String>) : MeshGroup = createMeshGroupImpl(groupName, memberNodeIds)

    internal fun formatConversationPreview(rawContent: String?): String? {
        if (rawContent.isNullOrBlank()) return null
        return when {
            rawContent.startsWith("[[PM_IMAGE]]:") -> {
                val payload = rawContent.removePrefix("[[PM_IMAGE]]:").trim()
                val caption = payload.substringAfter("||", "").trim()
                if (caption.isNotBlank()) "📷 Photo: $caption" else "📷 Tactical Photo"
            }
            rawContent.startsWith("[[PM_VOICENOTE]]:") -> {
                val parsed = com.kostadinosk.pulsemesh.voice.VoiceNoteEngine.parsePayload(rawContent)
                val sec = ((parsed?.durationMs ?: 1000L) / 1000L).coerceAtLeast(1L)
                "🎙️ Voice note (${sec}s)"
            }
            rawContent.startsWith("[[PM_VOICEDROP]]:") || rawContent.startsWith("[[PM_AUDIO]]:") -> {
                "🎙️ Voice note"
            }
            else -> rawContent
        }
    }

    fun refreshConversationsList() { refreshConversationsListImpl() }

    fun markThreadAsRead(threadId: String) {
        if (threadId.isBlank()) return
        unreadCountsByThread[threadId] = 0
        notificationManager.cancelChatNotificationForThread(threadId)
        refreshConversationsList()
    }

    fun leaveAndDeleteGroup(groupId: String) {
        val cleanGroupId = groupId.trim().removePrefix("group_")
        if (cleanGroupId.isBlank()) return
        val st = _uiState.value
        val existing = prefs.loadMeshGroups().firstOrNull { it.groupId == cleanGroupId }
        if (existing != null) {
            val leavePkt = com.kostadinosk.pulsemesh.service.WireMeshPacket(
                packetId = "gleave_${cleanGroupId}_${st.localNodeId}_${System.currentTimeMillis() and 0xFFFF}",
                srcNodeId = st.localNodeId,
                srcCallsign = st.operatorCallsign,
                dstNodeId = cleanGroupId,
                type = "GROUP_LEAVE",
                payload = st.localNodeId,
                groupId = cleanGroupId,
                groupName = existing.groupName,
                ttl = 5
            )
            sendOmniPacket(leavePkt)
        }
        deleteChatThread("group_$cleanGroupId")
    }

    fun deleteMessageForMe(packetId: String) {
        if (packetId.isBlank()) return
        if (persistentChatManager.deletePacketById(packetId)) {
            _uiState.update { cur ->
                cur.copy(
                    packets = cur.packets.filterNot { it.id == packetId },
                    activeThreadPackets = cur.activeThreadPackets.filterNot { it.id == packetId }
                )
            }
            refreshConversationsList()
            triggerHaptic(25)
        }
    }

    fun deleteChatThread(threadId: String) {
        val cleanId = threadId.trim()
        if (cleanId.isBlank()) return
        persistentChatManager.deleteThread(cleanId)
        unreadCountsByThread.remove(cleanId)
        notificationManager.cancelChatNotificationForThread(cleanId)

        when {
            cleanId.startsWith("group_") -> {
                val gId = cleanId.removePrefix("group_")
                val updatedGroups = prefs.loadMeshGroups().filterNot { it.groupId == gId }
                prefs.saveMeshGroups(updatedGroups)
                _uiState.update { current ->
                    current.copy(meshGroups = updatedGroups)
                }
            }
            cleanId.startsWith("dm_") -> {
                val peerId = cleanId.removePrefix("dm_")
                prefs.addDeletedDmPeerId(peerId)
            }
        }

        _uiState.update { current ->
            if (current.selectedThreadId == cleanId) {
                current.copy(
                    selectedThreadId = null,
                    activeThreadPackets = emptyList(),
                    replyingToPacket = null,
                    editingPacket = null
                )
            } else {
                current
            }
        }
        refreshConversationsList()
        triggerHaptic(30)
    }

    fun selectThread(threadId: String?) {
        if (threadId != null && threadId.startsWith("dm_")) {
            val peerId = threadId.removePrefix("dm_")
            val targetNorm = normalizeId(peerId)
            if (targetNorm == normalizeId(_uiState.value.localNodeId)) {
                persistentChatManager.deleteThread(threadId)
                return
            }
            prefs.removeDeletedDmPeerId(peerId)
            if (prefs.getPeerPublicKey(peerId).isNullOrBlank()) {
                announcePublicKey(force = true)
                requestPeerPublicKey(peerId)
            }
        }
        if (!threadId.isNullOrBlank()) {
            val hadUnread = (unreadCountsByThread[threadId] ?: 0) > 0
            unreadCountsByThread[threadId] = 0
            notificationManager.cancelChatNotificationForThread(threadId)
            if (threadId.startsWith("dm_") && hadUnread) {
                sendReadReceiptsForDmThread(threadId)
            }
        }
        _uiState.update { current ->
            val packets = if (threadId != null) persistentChatManager.getPacketsForThread(threadId) else emptyList()
            val updatedConvos = if (threadId != null) {
                current.conversations.map { c ->
                    if (c.threadId == threadId) c.copy(unreadCount = 0) else c
                }
            } else {
                current.conversations
            }
            current.copy(
                selectedThreadId = threadId,
                conversations = updatedConvos,
                activeThreadPackets = packets,
                packets = packets
            )
        }
        triggerHaptic(20)
    }

    fun setSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun sendMessageInThread(threadId: String, text: String) { sendMessageInThreadImpl(threadId, text) }

    /**
     * Retries transmitting an outgoing chat message that has not yet received a `CHAT_ACK` delivery receipt.
     */
    fun retrySendChatPacket(packet: MeshPacket, forceReencryptDm: Boolean = false) { retrySendChatPacketImpl(packet, forceReencryptDm) }

    internal fun resyncUndeliveredOutgoingDmsForPeer(peerNodeId: String, targetPacketId: String = "") {
        val normPeer = normalizeId(peerNodeId)
        if (normPeer.isBlank() || normPeer == normalizeId(_uiState.value.localNodeId)) return
        val candidateThreads = persistentChatManager.getAllThreadIds().filter { tid ->
            tid.startsWith("dm_") && normalizeId(tid.removePrefix("dm_")) == normPeer
        }.ifEmpty { listOf("dm_0x$normPeer") }

        val now = System.currentTimeMillis()
        val matchingPackets = mutableListOf<MeshPacket>()
        for (tid in candidateThreads) {
            val pkts = persistentChatManager.getPacketsForThread(tid)
            if (targetPacketId.isNotBlank()) {
                pkts.firstOrNull { !it.isIncoming && it.id == targetPacketId }?.let { matchingPackets.add(it) }
            }
            if (matchingPackets.isEmpty()) {
                matchingPackets.addAll(
                    pkts.filter { !it.isIncoming && !it.isDelivered && (now - it.timestamp) <= 600_000L }
                        .takeLast(5)
                )
            }
        }
        for (pkt in matchingPackets.distinctBy { it.id }) {
            retrySendChatPacket(pkt, forceReencryptDm = true)
        }
    }

    /**
     * Automatically flushes queued direct messages that were awaiting a peer's ECDH public key
     * as soon as the peer's public key is learned via KEY_ANNOUNCE, presence, or Web Portal registration.
     */
    internal fun flushPendingKeyExchangeDmsForPeer(peerNodeId: String) {
        val normPeer = normalizeId(peerNodeId)
        if (normPeer.isBlank() || normPeer == normalizeId(_uiState.value.localNodeId)) return
        val matchingThread = persistentChatManager.getAllThreadIds().firstOrNull { tid ->
            tid.startsWith("dm_") && normalizeId(tid.removePrefix("dm_")) == normPeer
        } ?: "dm_0x$normPeer"
        val pending = persistentChatManager.getPacketsForThread(matchingThread).filter { pkt ->
            !pkt.isIncoming &&
                !pkt.isDelivered &&
                (pkt.transport == "ECDH KEY PENDING" ||
                    pkt.transport == "Waiting for key exchange" ||
                    pkt.rawHexBadge.contains("KEY EXCHANGE PENDING"))
        }
        if (pending.isNotEmpty()) {
            ConnectionDoctor.logEvent(
                ConnectionDoctor.Transport.DM,
                "DM_QUEUE_FLUSHED",
                "Flushing ${pending.size} queued DM(s) to ${ConnectionDoctor.redactId(peerNodeId)} after key exchange"
            )
            _uiState.update { it.copy(dmSecurityErrorBanner = "") }
        }
        for (pkt in pending) {
            retrySendChatPacket(pkt)
        }
    }

    /**
     * Room-backed Epidemic DTN Store-and-Forward Courier Outbox (5,000 bundles / 20 MB / 72h TTL).
     */
    fun enqueueDtnPacket(packet: com.kostadinosk.pulsemesh.service.WireMeshPacket) {
        val count = dtnController.enqueue(packet)
        _uiState.update { it.copy(pendingDtnCount = count) }
    }

    fun getPendingDtnPacketsSnapshot(): List<com.kostadinosk.pulsemesh.service.WireMeshPacket> {
        return dtnController.activeBundles()
    }

    /**
     * Initiates Epidemic Bloom-filter DTN reconciliation & priority flushing when a peer connects.
     */
    fun flushPendingDtnPacketsToPeer(peerNodeId: String) {
        val normPeer = normalizeId(peerNodeId)
        if (normPeer.isBlank() || normPeer == normalizeId(_uiState.value.localNodeId)) return
        if (!dtnFlushedPeers.add(normPeer)) return

        val eligible = dtnController.activeBundles().filter { pkt ->
            pkt.dstNodeId == "ALL" ||
                pkt.dstNodeId == "BROADCAST" ||
                pkt.dstNodeId == "ENC_TACNET" ||
                pkt.type == "GROUP_INVITE" ||
                pkt.type == "GROUP_CHAT" ||
                pkt.type == "SOS" ||
                normalizeId(pkt.dstNodeId) == normPeer
        }

        viewModelScope.launch(Dispatchers.IO) {
            val st = _uiState.value
            val bloomPkt = dtnController.buildBloomSyncPacket(st.localNodeId, st.operatorCallsign, peerNodeId)
            sendOmniPacket(bloomPkt)
            for (pkt in eligible.take(24)) {
                sendOmniPacket(pkt)
                delay(120L)
            }
        }
    }

    /**
     * Unified 9-Layer Omni-Connection Router (Outbound).
     */
    fun sendOmniPacket(packet: com.kostadinosk.pulsemesh.service.WireMeshPacket) {
        sendMeshPacket(packet)
    }

    /**
     * Unified Omni-Connection Router (Inbound).
     */
    fun onOmniPacketReceived(packet: com.kostadinosk.pulsemesh.service.WireMeshPacket) {
        handleIncomingPacket(packet)
    }

    fun sendChatMessage(text: String) {
        val currentThread = _uiState.value.selectedThreadId ?: "channel_primary"
        sendMessageInThread(currentThread, text)
    }

    /**
     * Compresses and shares a photo (`Bitmap`) inside the currently selected chat thread.
     * Scales the image down to a compact tactical thumbnail (max 200px) and compresses as JPEG (quality 50)
     * so it fits inside a single encrypted mesh packet (`CHAT` / `E2EE_DM` / `GROUP_CHAT`) over BLE GATT,
     * Swarm Hotspot Wi-Fi, or Hybrid Internet Relay.
     */
    fun sendPhotoInChat(bitmap: android.graphics.Bitmap, caption: String = "") {
        viewModelScope.launch(Dispatchers.Default) {
            try {
                val maxDim = 200
                val w = bitmap.width.coerceAtLeast(1)
                val h = bitmap.height.coerceAtLeast(1)
                val scale = minOf(maxDim.toFloat() / w, maxDim.toFloat() / h, 1f)
                val targetW = (w * scale).toInt().coerceAtLeast(1)
                val targetH = (h * scale).toInt().coerceAtLeast(1)
                val scaled = if (targetW != w || targetH != h) {
                    val out = android.graphics.Bitmap.createBitmap(targetW, targetH, android.graphics.Bitmap.Config.ARGB_8888)
                    val c = android.graphics.Canvas(out)
                    val p = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)
                    c.drawBitmap(
                        bitmap,
                        null,
                        android.graphics.Rect(0, 0, targetW, targetH),
                        p
                    )
                    out
                } else {
                    bitmap
                }
                val baos = java.io.ByteArrayOutputStream()
                scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 50, baos)
                val b64 = android.util.Base64.encodeToString(baos.toByteArray(), android.util.Base64.NO_WRAP)
                val cleanCaption = caption.trim().replace("\n", " ").take(80)
                val payload = if (cleanCaption.isNotBlank()) {
                    "[[PM_IMAGE]]:$b64||$cleanCaption"
                } else {
                    "[[PM_IMAGE]]:$b64"
                }
                viewModelScope.launch(Dispatchers.Main) {
                    val currentThread = _uiState.value.selectedThreadId ?: "channel_primary"
                    sendMessageInThread(currentThread, payload)
                }
            } catch (_: Throwable) {
            }
        }
    }

    /**
     * Generates and sends a visual Tactical Telemetry Recon Card image into the active chat thread.
     */
    fun sendTacticalSnapInChat() {
        val state = _uiState.value
        val bmp = android.graphics.Bitmap.createBitmap(220, 140, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bmp)
        canvas.drawColor(0xFF0B1118.toInt())

        val borderPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = 3f
            color = 0xFF00E676.toInt()
        }
        canvas.drawRect(3f, 3f, 217f, 137f, borderPaint)

        val titlePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF00E676.toInt()
            textSize = 14f
            typeface = android.graphics.Typeface.create(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD)
        }
        val bodyPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.WHITE
            textSize = 11.5f
            typeface = android.graphics.Typeface.create(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.NORMAL)
        }
        val subPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF00E5FF.toInt()
            textSize = 11f
            typeface = android.graphics.Typeface.create(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD)
        }

        val selfBattery = state.nodes.find { it.isSelf }?.batteryPercent ?: 100
        val timeFmt = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())
        canvas.drawText("TACTICAL RECON SNAP", 12f, 24f, titlePaint)
        canvas.drawText("OPR: ${state.operatorCallsign} (${state.localNodeId})", 12f, 48f, bodyPaint)
        canvas.drawText(
            String.format(java.util.Locale.US, "LOC: %.4f, %.4f", state.userLatitude, state.userLongitude),
            12f,
            70f,
            subPaint
        )
        canvas.drawText("BAT: $selfBattery% | PEERS: ${state.activePeerCount}", 12f, 92f, bodyPaint)
        canvas.drawText("UTC: $timeFmt • MESH VERIFIED", 12f, 118f, titlePaint)

        sendPhotoInChat(bmp, "Tactical Telemetry Snapshot ($timeFmt)")
    }

    fun setVoiceTransportMode(mode: VoiceTransportMode) {
        _uiState.update { it.copy(voiceTransportMode = mode) }
        triggerHaptic(30)
    }

    fun setPttTargetNode(nodeId: String) {
        _uiState.update { it.copy(pttTargetNodeId = nodeId) }
        val targetNode = _uiState.value.nodes.find { it.id == nodeId }
        if (targetNode != null && !targetNode.isSelf) {
            val rssi = targetNode.rssiDbm
            val recommended = when {
                rssi >= -75 -> VoiceTransportMode.FULL_DUPLEX_OPUS
                rssi >= -98 -> VoiceTransportMode.MULTI_HOP_BURST
                else -> VoiceTransportMode.GHOST_VOICE
            }
            _uiState.update { it.copy(voiceTransportMode = recommended) }
        }
        triggerHaptic(20)
    }

    fun startPtt() {
        if (_uiState.value.isPttPressed) return
        val selfId = _uiState.value.localNodeId
        val activeChannel = pttChannelController.activeChannelId.value
        val floorGranted = pttChannelController.requestFloor(
            channelId = activeChannel,
            nodeId = selfId,
            callsign = _uiState.value.operatorCallsign
        )
        if (!floorGranted) {
            _uiState.update { it.copy(pttStatus = pttChannelController.floorConflictMessage.value.ifBlank { "FLOOR BUSY ON $activeChannel" }) }
            return
        }
        _uiState.update {
            it.copy(
                isPttPressed = true,
                callDurationSec = 0,
                pttStatus = "$activeChannel • LIVE MIC -> E2EE VOICE...",
                voiceHopStep = "Streaming on $activeChannel..."
            )
        }
        triggerHaptic(80)
        audioService.isCallModeActive = false
        if (!_uiState.value.duplexCallState.isInCall &&
            _uiState.value.activeAudioRoute == com.kostadinosk.pulsemesh.voice.AudioRoute.EARPIECE
        ) {
            selectAudioRoute(com.kostadinosk.pulsemesh.voice.AudioRoute.SPEAKER)
        }
        audioService.useLiveMicrophone = _uiState.value.useLiveMicrophone
        audioService.startTransmission()
        syncBackgroundRelayService()

        callTimerJob?.cancel()
        callTimerJob = viewModelScope.launch {
            var seconds = 0
            while (isActive && _uiState.value.isPttPressed) {
                delay(1000)
                seconds++
                val hopDesc = when (seconds % 3) {
                    0 -> "TX: Hopping via $selfId -> Local RF Carrier"
                    1 -> "RELAY: Stateless 8-Bit PCM (VOICE_STREAM)"
                    else -> "RX: Ready / Carrier Open"
                }
                _uiState.update {
                    it.copy(
                        callDurationSec = seconds,
                        voiceHopStep = hopDesc,
                        packetLossPercent = 0f,
                        jitterMs = it.jitterMs
                    )
                }
            }
        }
    }

    fun stopPtt() {
        if (!_uiState.value.isPttPressed && !audioService.isRecording.value) return
        pttChannelController.releaseFloor(
            channelId = pttChannelController.activeChannelId.value,
            nodeId = _uiState.value.localNodeId
        )
        _uiState.update {
            it.copy(
                isPttPressed = false,
                pttStatus = "${pttChannelController.activeChannelId.value} • STANDBY",
                voiceHopStep = "Ready"
            )
        }
        callTimerJob?.cancel()
        callTimerJob = null
        val fullBurstB64 = audioService.stopTransmission(playRogerBeep = false)
        if (!fullBurstB64.isNullOrBlank() && !_uiState.value.useLiveMicrophone) {
            sendVoiceStreamBase64(fullBurstB64)
        }
        syncBackgroundRelayService()
        triggerHaptic(40)
    }

    fun togglePttOneTap() {
        if (_uiState.value.isPttPressed) {
            stopPtt()
        } else {
            startPtt()
        }
    }

    /**
     * Unified Voice Audio Frame Dispatcher (`type = "VOICE"`):
     * - Sends over Hotspot UDP (45888) and TCP (45889)
     * - Sends over Hybrid Internet (`ntfy.sh`) ONLY when `isInternetEnabled == true`
     * - Sends over primary BLE GATT (`0000CAFF`) via 1-slot `bleVoiceTxChannel` if Hotspot is not yet connected
     */
    fun sendVoiceAudioPacket(
        packet: com.kostadinosk.pulsemesh.service.WireMeshPacket,
        skipWebPortalNotify: Boolean = false
    ) { sendVoiceAudioPacketImpl(packet, skipWebPortalNotify) }

    /**
     * Unified Line-Delimited JSON Mesh Packet Dispatcher:
     * Transmits simultaneously across:
     * 1. Bidirectional BLE GATT (`0000CAFF`, strictly serialized and callback-synchronized; excludes HEARTBEAT/GPS_BEACON)
     * 2. Hotspot / P2P TCP (`Socket(peerIp, 45889)`) and UDP (`DatagramSocket(45888)`)
     * 3. Hybrid Internet (`ntfy.sh`, ONLY when `isInternetEnabled == true`)
     */
    fun sendMeshPacket(packet: com.kostadinosk.pulsemesh.service.WireMeshPacket) { sendMeshPacketImpl(packet) }

    /**
     * Fans out an unacknowledged chat retry across EVERY active transport (BLE, Wi-Fi/Hotspot, Internet Relay, LoRa)
     * without cancelling pending link-cost failover telemetry.
     */
    internal fun sendPacketAllTransports(packet: com.kostadinosk.pulsemesh.service.WireMeshPacket) {
        val state = _uiState.value
        val useCompact = linkCostRouter.peerSupportsPmb2(packet.dstNodeId)
        offGridBleEngine.broadcastPacketChunked(packet, useCompactBinary = useCompact)
        autoHotspotNegotiator.sendCompactPacket(packet, useCompactBinary = useCompact)
        if (state.isInternetEnabled) {
            meshNetworkService.broadcastPacket(packet)
        }
        if (loraBridge.state.value.isConnected &&
            com.kostadinosk.pulsemesh.service.MeshtasticWireCodec.isEligibleForLora(packet.type) &&
            packet.payload.isNotBlank()
        ) {
            loraBridge.sendEncryptedPrivatePayload(packet.type, packet.payload.toByteArray(Charsets.UTF_8))
        }
        pulseMeshWebServer.notifyStateChanged()
    }

    /**
     * Sends lightweight `CHAT_READ` receipts when the user opens a DM thread with unread incoming messages.
     */
    internal fun sendReadReceiptsForDmThread(threadId: String) {
        val state = _uiState.value
        val peerNodeId = threadId.removePrefix("dm_")
        if (peerNodeId.isBlank()) return
        val peerUsername = prefs.findUsernameClaimByNodeId(peerNodeId)?.username.orEmpty()
        // getPacketsForThread returns DESC order (index 0 = newest); take(10) sends READ for the latest messages!
        val recentIncoming = persistentChatManager.getPacketsForThread(threadId)
            .filter { it.isIncoming && it.id.isNotBlank() }
            .take(10)
        for (incoming in recentIncoming) {
            val readPkt = com.kostadinosk.pulsemesh.service.WireMeshPacket(
                packetId = "read_${incoming.id}_${state.localNodeId}_${System.currentTimeMillis() and 0xFFFF}",
                srcNodeId = state.localNodeId,
                srcCallsign = state.operatorCallsign,
                dstNodeId = peerNodeId,
                type = "CHAT_READ",
                payload = incoming.id,
                ttl = 5,
                hops = 0,
                srcUsername = state.claimedUsername,
                dstUsername = peerUsername
            )
            sendMeshPacket(readPkt)
            if (peerUsername.isNotBlank() && (state.isInternetEnabled || hasValidatedOsInternet())) {
                meshNetworkService.sendDirectPacketToUsername(peerUsername, readPkt, allowDirectSend = true)
            }
        }
    }

    internal fun dispatchPacketOnTier(
        tier: com.kostadinosk.pulsemesh.service.LinkCostRouter.TransportTier,
        packet: com.kostadinosk.pulsemesh.service.WireMeshPacket,
        useCompactBinary: Boolean,
        isInternetEnabled: Boolean
    ) {
        when (tier) {
            com.kostadinosk.pulsemesh.service.LinkCostRouter.TransportTier.WIFI_AWARE,
            com.kostadinosk.pulsemesh.service.LinkCostRouter.TransportTier.WIFI_DIRECT_OR_HOTSPOT,
            com.kostadinosk.pulsemesh.service.LinkCostRouter.TransportTier.USB_ETH -> {
                autoHotspotNegotiator.sendCompactPacket(packet, useCompactBinary = useCompactBinary)
            }
            com.kostadinosk.pulsemesh.service.LinkCostRouter.TransportTier.BLE_L2CAP -> {
                if (!offGridBleEngine.sendOverL2cap(packet, useCompactBinary = useCompactBinary)) {
                    offGridBleEngine.sendOverGatt(packet, useCompactBinary = useCompactBinary)
                }
            }
            com.kostadinosk.pulsemesh.service.LinkCostRouter.TransportTier.BLE_GATT -> {
                offGridBleEngine.sendOverGatt(packet, useCompactBinary = useCompactBinary)
            }
            com.kostadinosk.pulsemesh.service.LinkCostRouter.TransportTier.LORA -> {
                if (com.kostadinosk.pulsemesh.service.MeshtasticWireCodec.isEligibleForLora(packet.type) && packet.payload.isNotBlank()) {
                    loraBridge.sendEncryptedPrivatePayload(packet.type, packet.payload.toByteArray(Charsets.UTF_8))
                }
            }
            com.kostadinosk.pulsemesh.service.LinkCostRouter.TransportTier.ACOUSTIC -> {
                // Experimental 50-baud FSK air-gap pairing/SOS only
            }
            com.kostadinosk.pulsemesh.service.LinkCostRouter.TransportTier.RELAY -> {
                if (isInternetEnabled) {
                    meshNetworkService.broadcastPacket(packet)
                }
            }
        }
    }

    internal fun mapTransportToTier(sourceTransport: String): com.kostadinosk.pulsemesh.service.LinkCostRouter.TransportTier {
        val t = sourceTransport.uppercase()
        return when {
            t.contains("NAN") || t.contains("AWARE") ->
                com.kostadinosk.pulsemesh.service.LinkCostRouter.TransportTier.WIFI_AWARE
            t.contains("USB") || t.contains("ETH") ->
                com.kostadinosk.pulsemesh.service.LinkCostRouter.TransportTier.USB_ETH
            t.contains("WIFI") || t.contains("WI-FI") || t.contains("HOTSPOT") ||
                t.contains("TCP") || t.contains("UDP") || t.contains("LAN") || t.contains("MDNS") ->
                com.kostadinosk.pulsemesh.service.LinkCostRouter.TransportTier.WIFI_DIRECT_OR_HOTSPOT
            t.contains("L2CAP") ->
                com.kostadinosk.pulsemesh.service.LinkCostRouter.TransportTier.BLE_L2CAP
            t.contains("LORA") ->
                com.kostadinosk.pulsemesh.service.LinkCostRouter.TransportTier.LORA
            t.contains("ACOUSTIC") ->
                com.kostadinosk.pulsemesh.service.LinkCostRouter.TransportTier.ACOUSTIC
            t.contains("HYBRID") || t.contains("CELL") || t.contains("NTFY") || t.contains("INTERNET") || t.contains("RELAY") ->
                com.kostadinosk.pulsemesh.service.LinkCostRouter.TransportTier.RELAY
            else ->
                com.kostadinosk.pulsemesh.service.LinkCostRouter.TransportTier.BLE_GATT
        }
    }

    internal fun refreshRouterTelemetry(lastRouteReason: String? = null) {
        val stats = linkCostRouter.getStats()
        _uiState.update { cur ->
            val summary = if (!lastRouteReason.isNullOrBlank()) {
                "$lastRouteReason • ${stats.totalRoutedPackets} routed"
            } else {
                cur.routerSummary
            }
            if (cur.routerSummary == summary &&
                cur.routerFailoverCount == stats.failoverEscalations &&
                cur.binaryBytesSaved == stats.binaryBytesSaved &&
                cur.pmb2PeerCount == stats.pmb2PeerCount
            ) {
                cur
            } else {
                cur.copy(
                    routerSummary = summary,
                    routerFailoverCount = stats.failoverEscalations,
                    binaryBytesSaved = stats.binaryBytesSaved,
                    pmb2PeerCount = stats.pmb2PeerCount
                )
            }
        }
    }

    /**
     * Runs once on app startup. Strictly skipped when Off-Grid Mode is active (`isInternetEnabled == false`)
     * so PulseMesh makes zero outbound HTTP requests while off-grid.
     */
    fun checkForAppUpdateOnStartup() {
        if (!_uiState.value.isInternetEnabled) {
            _uiState.update { it.copy(updateCheckStatus = "Off-Grid Mode — Startup update check paused") }
            return
        }
        checkForAppUpdateNow(userInitiated = false)
    }

    /**
     * Checks GitHub Releases (`Kostadinosk/PulseMesh`) for a newer PulseMesh APK release.
     * On manual tap, runs whenever OS internet is available or internet mode is enabled.
     */
    fun checkForAppUpdateNow(userInitiated: Boolean = true) {
        if (!userInitiated && !_uiState.value.isInternetEnabled) return
        if (_uiState.value.isCheckingForUpdate) return
        val currentVersion = com.kostadinosk.pulsemesh.BuildConfig.VERSION_NAME
        _uiState.update {
            it.copy(
                isCheckingForUpdate = true,
                updateCheckStatus = if (userInitiated) "Checking GitHub Releases (current v$currentVersion)..." else it.updateCheckStatus
            )
        }
        viewModelScope.launch(Dispatchers.IO) {
            val result = com.kostadinosk.pulsemesh.service.AppUpdateChecker.checkForUpdate(currentVersion)
            result.onSuccess { info ->
                if (info != null) {
                    val showBanner = userInitiated || info.latestVersion != updateBannerDismissedVersion
                    _uiState.update {
                        it.copy(
                            isCheckingForUpdate = false,
                            availableUpdate = if (showBanner) info else it.availableUpdate,
                            updateCheckStatus = "Update v${info.latestVersion} available! (current v$currentVersion)"
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            isCheckingForUpdate = false,
                            availableUpdate = null,
                            updateCheckStatus = "Up to date (PulseMesh v$currentVersion)"
                        )
                    }
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isCheckingForUpdate = false,
                        updateCheckStatus = if (userInitiated) {
                            "Update check offline/unavailable (${err.message ?: "no network"})"
                        } else {
                            ""
                        }
                    )
                }
            }
        }
    }

    fun dismissAvailableUpdate() {
        val ver = _uiState.value.availableUpdate?.latestVersion.orEmpty()
        if (ver.isNotBlank()) updateBannerDismissedVersion = ver
        _uiState.update { it.copy(availableUpdate = null) }
    }

    fun toggleBell202Modem() {
        // Acoustic modem removed in v2.1.1; always remains disabled.
        _uiState.update { it.copy(bell202ModemEnabled = false) }
    }

    fun transmitBell202AcousticMessage(text: String, isSos: Boolean = false) {
        // Acoustic modem removed in v2.1.1.
    }

    fun syncNfcPairingPayload() {
        qrPairingController.syncNfcPairingPayload(_uiState.value)
    }

    fun handleQrPairingAction(action: com.kostadinosk.pulsemesh.util.QrPairingAction): Pair<Boolean, String> {
        val result = qrPairingController.handleQrPairingAction(_uiState.value, action)
        _uiState.update { it.copy(lastQrPairingStatus = result.second) }
        if (result.first) triggerHaptic(45)
        return result
    }

    fun setCotBridgeEnabled(enabled: Boolean) {
        _uiState.update { it.copy(isCotBridgeEnabled = enabled) }
        if (enabled) {
            val bridge = cotBridge ?: com.kostadinosk.pulsemesh.map.AtakCotUdpBridge(viewModelScope).also { cotBridge = it }
            bridge.startListening { ev ->
                val wpType = when {
                    ev.type.startsWith("a-h", ignoreCase = true) -> WaypointType.HAZARD
                    ev.type.startsWith("b-a", ignoreCase = true) -> WaypointType.SOS
                    else -> WaypointType.RALLY
                }
                val wpId = "COT-${ev.uid.take(24)}"
                val wp = TacticalWaypoint(
                    id = wpId,
                    title = ev.callsign.ifBlank { ev.uid },
                    type = wpType,
                    latitude = ev.lat,
                    longitude = ev.lon,
                    creatorCallsign = "ATAK CoT",
                    timestamp = System.currentTimeMillis(),
                    payloadHex = ev.type
                )
                viewModelScope.launch(Dispatchers.Main) {
                    _uiState.update { cur ->
                        cur.copy(waypoints = cur.waypoints.filterNot { it.id == wp.id } + wp)
                    }
                }
            }
        } else {
            cotBridge?.stop()
        }
    }

    fun onLoraMessageReceived(msg: com.kostadinosk.pulsemesh.service.LoraDecodedMessage) {
        val raw = msg.text.trim()
        if (raw.isEmpty()) return
        if (raw.startsWith("{") || com.kostadinosk.pulsemesh.service.CompactMeshProtocol.isCompactLine(raw)) {
            viewModelScope.launch(Dispatchers.Main) {
                handleIncomingRawJson(raw, "LORA ${msg.protocol.name}", msg.rssiDbm)
            }
            return
        }
        val pkt = com.kostadinosk.pulsemesh.service.WireMeshPacket(
            packetId = "lora_${msg.senderNodeHex}_${System.currentTimeMillis()}",
            srcNodeId = msg.senderNodeHex,
            srcCallsign = "LoRa-${msg.senderNodeHex}",
            dstNodeId = "ALL",
            type = if (raw.startsWith("SOS", ignoreCase = true)) "SOS" else "CHAT",
            payload = raw,
            sourceTransport = "LORA ${msg.protocol.name}",
            rssiDbm = msg.rssiDbm ?: -95
        )
        viewModelScope.launch(Dispatchers.Main) {
            handleIncomingPacket(pkt)
        }
    }

    fun toggleLoraBridge() {
        val st = loraBridge.state.value
        if (st.isEnabled || st.isConnected) {
            loraBridge.disconnect()
        } else {
            loraBridge.scanAndConnect()
        }
        triggerHaptic(30)
    }

    fun selectLoraProtocol(protocol: com.kostadinosk.pulsemesh.service.LoraProtocol) {
        loraBridge.setProtocol(protocol)
    }

    fun scanLoraDevices() {
        loraBridge.scanAndConnect()
    }

    fun selectUpdateFlavor(flavor: String) {
        val norm = flavor.trim().lowercase()
        if (norm != "lite" && norm != "full") return
        _uiState.update { it.copy(selectedUpdateFlavor = norm) }
    }

    fun downloadAndInstallVerifiedUpdate(preferredFlavor: String = _uiState.value.selectedUpdateFlavor) {
        val baseUpd = _uiState.value.availableUpdate ?: return
        val upd = baseUpd.forFlavor(preferredFlavor)
        viewModelScope.launch(Dispatchers.IO) {
            com.kostadinosk.pulsemesh.service.VerifiedApkUpdater.downloadVerifyAndInstall(
                context = getApplication(),
                update = upd
            )
        }
    }

    fun importGpxOrKmlContent(rawXml: String): Pair<Boolean, String> {
        val imported = com.kostadinosk.pulsemesh.map.GpxKmlInterop.parseGpxOrKml(rawXml)
        if (imported.waypoints.isEmpty() && imported.trackPoints.isEmpty()) {
            return Pair(false, "No GPX/KML waypoints or tracks found.")
        }
        val existingIds = _uiState.value.waypoints.map { it.id }.toSet()
        val newWps = imported.waypoints.filterNot { it.id in existingIds }
        val mergedBreadcrumbs = (_uiState.value.breadcrumbs + imported.trackPoints).takeLast(500)
        if (imported.trackPoints.isNotEmpty()) {
            prefs.saveBreadcrumbs(mergedBreadcrumbs)
        }
        _uiState.update { cur ->
            cur.copy(
                waypoints = cur.waypoints + newWps,
                breadcrumbs = mergedBreadcrumbs
            )
        }
        triggerHaptic(35)
        return Pair(true, "Imported ${newWps.size} waypoints & ${imported.trackPoints.size} track points.")
    }

    /**
     * Handles raw incoming JSON line from BLE GATT, Hotspot TCP/UDP, or Hybrid stream.
     */
    internal fun handleIncomingRawJson(
        rawJson: String,
        sourceTransportHint: String = "",
        realRssiHint: Int? = null
    ) { handleIncomingRawJsonImpl(rawJson, sourceTransportHint, realRssiHint) }

    internal val seenIncomingPacketIds: MutableSet<String> =
        java.util.Collections.synchronizedSet(LinkedHashSet())
    internal val relayedPacketIds: MutableSet<String> =
        java.util.Collections.synchronizedSet(LinkedHashSet())
    internal val seenVoiceFrameKeys = LinkedHashMap<String, Long>(256, 0.75f, false)

    internal fun extractVoiceSeqFromPacketId(packetId: String): Int? {
        if (!packetId.startsWith("vs_")) return null
        val seqPart = packetId.split('_').getOrNull(2)?.toIntOrNull() ?: return null
        return seqPart and 0xFFFF
    }

    /**
     * Prevents UDP redundant-send duplicates, self-loopback echo, and UDP+TCP/BLE double-delivery
     * from replaying the same `(srcNodeId, seq)` voice frame twice.
     */
    internal fun shouldAcceptVoiceFrame(
        srcNodeId: String,
        seq: Int,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        val normSrc = normalizeId(srcNodeId)
        val normSelf = normalizeId(_uiState.value.localNodeId)
        if (normSrc.isNotBlank() && normSrc == normSelf) return false
        val maskedSeq = seq and 0xFFFF
        val key = "${normSrc}_$maskedSeq"
        synchronized(seenVoiceFrameKeys) {
            val iter = seenVoiceFrameKeys.entries.iterator()
            while (iter.hasNext()) {
                val entry = iter.next()
                if ((nowMs - entry.value) > 3_000L || seenVoiceFrameKeys.size > 256) {
                    iter.remove()
                } else {
                    break
                }
            }
            if (seenVoiceFrameKeys.containsKey(key)) return false
            seenVoiceFrameKeys[key] = nowMs
            return true
        }
    }

    internal fun recordPacketIdIfNew(packetId: String): Boolean {
        if (packetId.isBlank()) return true
        synchronized(seenIncomingPacketIds) {
            if (seenIncomingPacketIds.contains(packetId)) return false
            while (seenIncomingPacketIds.size >= 4000) {
                val iter = seenIncomingPacketIds.iterator()
                if (iter.hasNext()) {
                    iter.next()
                    iter.remove()
                } else break
            }
            seenIncomingPacketIds.add(packetId)
            return true
        }
    }

    internal fun forgetSeenPacketId(packetId: String) {
        if (packetId.isBlank()) return
        synchronized(seenIncomingPacketIds) {
            seenIncomingPacketIds.remove(packetId)
        }
        synchronized(relayedPacketIds) {
            relayedPacketIds.remove(packetId)
        }
    }

    internal fun isDmDecryptionErrorPlaceholder(text: String): Boolean {
        return text == "[Key Exchange Pending / Decryption Failed]" ||
            text == "[Ratchet Key Desync / Decryption Failed]" ||
            text == "[Encrypted / Key Verification Failed]"
    }

    /**
     * Multi-Hop Relay Filter:
     * NEVER re-broadcasts `HEARTBEAT`, `GPS_BEACON`, `MUTUAL_PING`, `CHAT_ACK`, `VOICE_STREAM`, `VOICE_PTT`, `CALL_AUDIO`, or `HOTSPOT_*`.
     * Only relays user-triggered `CHAT`, `E2EE_DM`, `WAYPOINT`, `SOS`, and `CALL_*` (`CALL_RING`, `CALL_ACCEPT`, `CALL_END`, `CALL_DECLINE`, `CALL_INVITE`)
     * once per `packet.packetId`.
     */
    internal fun buildRelayedPacketIfEligible(
        packet: com.kostadinosk.pulsemesh.service.WireMeshPacket,
        selfNodeId: String = _uiState.value.localNodeId
    ) : com.kostadinosk.pulsemesh.service.WireMeshPacket? = buildRelayedPacketIfEligibleImpl(packet, selfNodeId)

    internal val voiceRelayRateMap = java.util.concurrent.ConcurrentHashMap<String, MutableList<Long>>()

    /**
     * 2-Hop Off-Grid Voice Relay:
     * Bridges targeted 1-to-1 / selective call voice packets (`VOICE` / `CALL_AUDIO`, `dstNodeId != ALL`, `hops == 0`, `ttl >= 2`)
     * across a single intermediate PulseMesh node (`hops = 1, ttl = 1`) with strict deduplication and a 14 frames/sec cap,
     * doubling real-world off-grid call distance around buildings, terrain, and walls without flooding broadcast PTT streams.
     */
    fun buildTwoHopVoiceRelayPacketIfEligible(
        packet: com.kostadinosk.pulsemesh.service.WireMeshPacket,
        selfNodeId: String = _uiState.value.localNodeId
    ): com.kostadinosk.pulsemesh.service.WireMeshPacket? {
        if (packet.type != "VOICE" && packet.type != "CALL_AUDIO") return null
        if (packet.hops > 0 || packet.ttl <= 1) return null
        val normSrc = normalizeId(packet.srcNodeId)
        val normSelf = normalizeId(selfNodeId)
        val normDst = normalizeId(packet.dstNodeId)
        if (normSrc.isBlank() || normSrc == normSelf) return null
        if (normDst.isBlank() || normDst == "ALL" || normDst == "BROADCAST" || normDst == normSelf) return null

        synchronized(relayedPacketIds) {
            if (packet.packetId.isNotBlank() && !relayedPacketIds.add("vrelay_${packet.packetId}")) {
                return null
            }
        }
        val nowMs = System.currentTimeMillis()
        val bucket = voiceRelayRateMap.getOrPut(normSrc) { mutableListOf() }
        synchronized(bucket) {
            val iter = bucket.iterator()
            while (iter.hasNext()) {
                if (nowMs - iter.next() > 1000L) iter.remove()
            }
            if (bucket.size >= 14) return null
            bucket.add(nowMs)
        }
        return packet.copy(ttl = 1, hops = 1)
    }

    internal fun isWifiAwareHardwareSupported(): Boolean {
        val hwReport = _uiState.value.hardwareReport
        if (hwReport != null) {
            return hwReport.wifiAwareSupported && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        }
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            runCatching {
                getApplication<Application>().packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_WIFI_AWARE)
            }.getOrDefault(false)
    }

    internal fun escalateCallLinkToHighSpeedWifi(targetPeerId: String) {
        if (autoHotspotNegotiator.hasHighSpeedLink()) return
        // Ensure zero-AP Wi-Fi Aware (NAN) data-path discovery is live ONLY on devices that actually support Wi-Fi Aware
        if (isWifiAwareHardwareSupported()) {
            if (!_uiState.value.wifiAwareEnabled) {
                autoHotspotNegotiator.setWifiAwareEnabled(true)
                _uiState.update { it.copy(wifiAwareEnabled = true) }
            } else {
                autoHotspotNegotiator.resumeWifiAwareIfSafe()
            }
        }
        // Trigger background Wi-Fi Direct / P2P group negotiation if peer is nearby on BLE
        val peer = peersBackingMap[normalizeId(targetPeerId)]
        val isLocalBlePeer = peer != null && (peer.transports.isEmpty() || peer.transports.any { it.contains("BLE", ignoreCase = true) })
        if (isLocalBlePeer && peer != null) {
            viewModelScope.launch(Dispatchers.IO) {
                runCatching {
                    autoHotspotNegotiator.triggerAutoConnectHotspot(
                        peerNodeId = peer.id,
                        knownPeerIds = peersBackingMap.keys.toList()
                    )
                }
            }
        }
    }

    fun handleIncomingMeshPacket(packet: com.kostadinosk.pulsemesh.service.WireMeshPacket) {
        handleIncomingPacket(packet)
    }

    fun handleIncomingPacket(packet: com.kostadinosk.pulsemesh.service.WireMeshPacket) {
        val c = buildIncomingContext(packet) ?: return
        val notify = when (packet.type) {
            DtnController.TYPE_DTN_BLOOM_SYNC -> handleDtnBloomSync(c)
            DtnController.TYPE_DTN_CUSTODY_ACK -> handleDtnCustodyAck(c)
            ChatController.TYPE_MSG_EDIT -> handleMsgEdit(c)
            ChatController.TYPE_MSG_UNSEND -> handleMsgUnsend(c)
            ChatController.TYPE_MSG_READ -> handleMsgRead(c)
            ChatController.TYPE_TYPING_START -> handleTypingStart(c)
            ChatController.TYPE_TYPING_STOP -> handleTypingStop(c)
            ChunkedFileTransferManager.TYPE_FILE_OFFER -> handleFileOffer(c)
            ChunkedFileTransferManager.TYPE_FILE_CHUNK -> handleFileChunk(c)
            ChunkedFileTransferManager.TYPE_FILE_ACK -> handleFileAck(c)
            "KEY_ANNOUNCE" -> handleKeyAnnounce(c)
            "KEY_REQ" -> handleKeyReq(c)
            "KEY_RESYNC" -> handleKeyResync(c)
            "USERNAME_LOOKUP" -> handleUsernameLookup(c)
            "NODE_REPLACED" -> handleNodeReplaced(c)
            "USERNAME_CLAIM" -> handleUsernameClaim(c)
            "CHAT_ACK" -> handleChatAck(c)
            "CHAT_READ" -> handleChatRead(c)
            "HOTSPOT_INFO", "HOTSPOT_AUTO_JOIN", "HOTSPOT_CREDENTIALS" -> handleHotspotInfo(c)
            "GROUP_LEAVE" -> handleGroupLeave(c)
            "GROUP_INVITE", "GROUP_CHAT" -> handleGroupInvite(c)
            "CHAT", "E2EE_DM" -> handleChat(c)
            "VOICE", "VOICE_STREAM", "VOICE_PTT", "CALL_AUDIO" -> handleVoice(c)
            "CALL_RING", "CALL_INVITE", "GROUP_CALL_INVITE" -> handleCallRing(c)
            "CALL_RINGING" -> handleCallRinging(c)
            "CALL_BUSY" -> handleCallBusy(c)
            "CALL_ACCEPT" -> handleCallAccept(c)
            "CALL_ACCEPT_ACK" -> handleCallAcceptAck(c)
            "CALL_DECLINE" -> handleCallDecline(c)
            "WEBRTC_OFFER", "WEBRTC_ANSWER", "WEBRTC_ICE" -> handleWebrtcOffer(c)
            "CALL_END" -> handleCallEnd(c)
            "WEBRTC_SIGNAL" -> handleWebrtcSignal(c)
            "PTT_FLOOR" -> handlePttFloor(c)
            "WAYPOINT" -> handleWaypoint(c)
            "SOS" -> handleSos(c)
            "SOS_CLEAR" -> handleSosClear(c)
            "QUICK_STATUS" -> handleQuickStatus(c)
            "REACTION" -> handleReaction(c)
            "WEATHER_ALERT" -> handleWeatherAlert(c)
            "TILE_REQ" -> handleTileReq(c)
            "MAP_TILE_SYNC" -> handleMapTileSync(c)
            "TRAIL_SYNC" -> handleTrailSync(c)
            else -> handleOtherPacket(c)
        }
        if (notify) pulseMeshWebServer.notifyStateChanged()
    }

    fun pingMeshNow() {
        val state = _uiState.value
        val localIpStr = autoHotspotNegotiator.myLocalIp.ifBlank { "MESH_HEARTBEAT" }
        val (modeLat, modeLng) = com.kostadinosk.pulsemesh.service.OffGridBleMeshEngine.applyLocationShareMode(
            state.userLatitude,
            state.userLongitude,
            state.locationShareMode
        )
        val hasSharedCoords = state.locationShareMode != LocationShareMode.OFF && (modeLat != 0.0 || modeLng != 0.0)
        val beaconPkt = com.kostadinosk.pulsemesh.service.WireMeshPacket(
            packetId = "ping_${System.currentTimeMillis()}",
            srcNodeId = state.localNodeId,
            srcCallsign = state.operatorCallsign,
            dstNodeId = "BROADCAST",
            type = if (hasSharedCoords) "GPS_BEACON" else "HEARTBEAT",
            payload = localIpStr,
            lat = if (state.locationShareMode == LocationShareMode.OFF) 0.0 else if (hasSharedCoords) modeLat else null,
            lng = if (state.locationShareMode == LocationShareMode.OFF) 0.0 else if (hasSharedCoords) modeLng else null,
            battery = state.realBatteryPercent,
            senderPubKey = prefs.ecPublicKey
        )
        sendMeshPacket(beaconPkt)
        announcePublicKey(force = false)
        meshNetworkService.pingMeshNow()
        triggerHaptic(40)
    }

    fun announcePublicKey(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastKeyAnnounceBroadcastMs < 5_000L) return
        lastKeyAnnounceBroadcastMs = now
        val state = _uiState.value
        val pubKey = state.ecPublicKey.ifBlank { prefs.ecPublicKey }
        if (!TacticalE2eeManager.isValidEcPublicKeyBase64(pubKey)) return
        val activeSpk = prefs.getActiveSignedPreKey()
        val announcePayload = TacticalE2eeManager.buildKeyAnnouncePayload(pubKey, activeSpk)
        val pkt = com.kostadinosk.pulsemesh.service.WireMeshPacket(
            packetId = "key_${normalizeId(state.localNodeId)}_${now and 0xFFFFF}",
            srcNodeId = state.localNodeId,
            srcCallsign = state.operatorCallsign,
            dstNodeId = "BROADCAST",
            type = "KEY_ANNOUNCE",
            payload = announcePayload,
            senderPubKey = pubKey,
            ttl = 2,
            hops = 0,
            battery = state.realBatteryPercent
        )
        sendMeshPacket(pkt)
        if (force) {
            viewModelScope.launch(Dispatchers.IO) {
                delay(400L)
                val cur = _uiState.value
                val latestKey = cur.ecPublicKey.ifBlank { prefs.ecPublicKey }
                if (TacticalE2eeManager.isValidEcPublicKeyBase64(latestKey)) {
                    val latestSpk = prefs.getActiveSignedPreKey()
                    sendMeshPacket(
                        pkt.copy(
                            packetId = "key_${normalizeId(cur.localNodeId)}_${now and 0xFFFFF}_r",
                            srcNodeId = cur.localNodeId,
                            srcCallsign = cur.operatorCallsign,
                            payload = TacticalE2eeManager.buildKeyAnnouncePayload(latestKey, latestSpk),
                            senderPubKey = latestKey
                        )
                    )
                }
            }
        }
    }

    fun processIncomingPeerPublicKey(peerNodeId: String, incomingPubKey: String): String? {
        val clean = incomingPubKey.trim()
        if (!TacticalE2eeManager.isValidEcPublicKeyBase64(clean)) return null
        val normPeer = normalizeId(peerNodeId)
        if (normPeer.isBlank() || normPeer == normalizeId(_uiState.value.localNodeId)) return null

        val keyRotated = prefs.trustAndUpdatePeerPublicKey(peerNodeId, clean)
        if (keyRotated) {
            securityController.resetPeerRatchetSession(peerNodeId)
        }
        val effectiveKey = prefs.getPeerPublicKey(peerNodeId) ?: clean
        val safetyFp = TacticalE2eeManager.computePairwiseSafetyFingerprint(prefs.ecPublicKey, effectiveKey)

        peersBackingMap[normPeer]?.let { existing ->
            peersBackingMap[normPeer] = existing.copy(
                publicKeyBase64 = effectiveKey,
                safetyFingerprint = safetyFp,
                isKeyChangedWarning = false
            )
        }
        _uiState.update { current ->
            val updatedNodes = current.nodes.map { node ->
                if (!node.isSelf && normalizeId(node.id) == normPeer) {
                    node.copy(
                        publicKeyBase64 = effectiveKey,
                        safetyFingerprint = safetyFp,
                        isKeyChangedWarning = false
                    )
                } else {
                    node
                }
            }
            current.copy(nodes = updatedNodes)
        }
        refreshConversationsList()
        flushPendingKeyExchangeDmsForPeer(peerNodeId)
        val hsStatus = autoHotspotNegotiator.status.value
        if (hsStatus.isHotspotHost && hsStatus.ssid.isNotBlank() && hsStatus.passphrase.isNotBlank()) {
            shareHotspotCredentialsWithPairedPeers(
                ssid = hsStatus.ssid,
                passphrase = hsStatus.passphrase,
                hostIp = hsStatus.hostIp,
                targetPeerId = peerNodeId
            )
        }
        if (keyRotated) {
            resyncUndeliveredOutgoingDmsForPeer(peerNodeId)
        }
        return effectiveKey
    }

    fun acceptChangedPeerKey(peerNodeId: String) {
        val acceptedKey = prefs.acceptChangedPeerPublicKey(peerNodeId) ?: return
        securityController.resetPeerRatchetSession(peerNodeId)
        val normPeer = normalizeId(peerNodeId)
        val safetyFp = TacticalE2eeManager.computePairwiseSafetyFingerprint(prefs.ecPublicKey, acceptedKey)
        peersBackingMap[normPeer]?.let { existing ->
            peersBackingMap[normPeer] = existing.copy(
                publicKeyBase64 = acceptedKey,
                safetyFingerprint = safetyFp,
                isKeyChangedWarning = false
            )
        }
        _uiState.update { current ->
            val updatedNodes = current.nodes.map { node ->
                if (!node.isSelf && normalizeId(node.id) == normPeer) {
                    node.copy(
                        publicKeyBase64 = acceptedKey,
                        safetyFingerprint = safetyFp,
                        isKeyChangedWarning = false
                    )
                } else {
                    node
                }
            }
            current.copy(nodes = updatedNodes)
        }
        refreshConversationsList()
        announcePublicKey(force = true)
        triggerHaptic(45)
    }

    fun toggleTransportMode() {
        toggleInternetEnabled()
    }

    fun reconnectRelay() {
        meshNetworkService.reconnect()
        if (_uiState.value.isInternetEnabled) {
            syncPendingUsernameHoldIfOnline()
        }
        triggerHaptic(30)
    }

    fun setAppTheme(theme: com.kostadinosk.pulsemesh.util.AppTheme) {
        prefs.appTheme = theme
        _uiState.update {
            it.copy(
                appTheme = theme,
                themePreset = theme.toThemePreset(),
                themeBrightness = theme.toThemeBrightness()
            )
        }
        scheduleAccountBackupSync()
        triggerHaptic(30)
    }

    fun setThemePreset(preset: com.kostadinosk.pulsemesh.util.ThemePreset) {
        prefs.themePreset = preset
        val mapped = com.kostadinosk.pulsemesh.util.AppTheme.fromPresetAndBrightness(preset, prefs.themeBrightness)
        _uiState.update {
            it.copy(
                themePreset = preset,
                appTheme = mapped
            )
        }
        scheduleAccountBackupSync()
        triggerHaptic(30)
    }

    fun setThemeBrightness(brightness: com.kostadinosk.pulsemesh.util.ThemeBrightness) {
        prefs.themeBrightness = brightness
        val mapped = com.kostadinosk.pulsemesh.util.AppTheme.fromPresetAndBrightness(prefs.themePreset, brightness)
        _uiState.update {
            it.copy(
                themeBrightness = brightness,
                appTheme = mapped
            )
        }
        scheduleAccountBackupSync()
        triggerHaptic(25)
    }

    fun refreshHardwareReport() {
        val report = runCatching {
            com.kostadinosk.pulsemesh.util.HardwareCapabilityDetector.detect(getApplication())
        }.getOrNull()
        _uiState.update {
            it.copy(
                hardwareReport = report,
                localDeviceModel = report?.resolvedMarketingName ?: it.localDeviceModel
            )
        }
    }

    fun toggleLightMode() {
        val next = if (_uiState.value.appTheme == com.kostadinosk.pulsemesh.util.AppTheme.TACTICAL_LIGHT) {
            com.kostadinosk.pulsemesh.util.AppTheme.TACTICAL_DARK
        } else {
            com.kostadinosk.pulsemesh.util.AppTheme.TACTICAL_LIGHT
        }
        setAppTheme(next)
    }

    fun setMeshChannel(channel: String) {
        prefs.meshChannel = channel
        _uiState.update { it.copy(meshChannel = channel) }
        pingMeshNow()
        scheduleAccountBackupSync()
        triggerHaptic(35)
    }

    fun regenerateNodeId() {
        val previousNodeId = _uiState.value.localNodeId.ifBlank { prefs.nodeId }
        val newId = prefs.regenerateNodeId()
        val prevNorm = normalizeId(previousNodeId)
        val newNorm = normalizeId(newId)
        if (prevNorm.isNotBlank() && prevNorm != newNorm) {
            peersBackingMap.remove(prevNorm)
        }
        _uiState.update { current ->
            val updatedNodes = current.nodes
                .filterNot { !it.isSelf && prevNorm.isNotBlank() && prevNorm != newNorm && normalizeId(it.id) == prevNorm }
                .map { if (it.isSelf) it.copy(id = newId) else it }
            current.copy(
                localNodeId = newId,
                nodes = updatedNodes,
                activePeerCount = updatedNodes.count { !it.isSelf }
            )
        }
        transitionLocalNodeIdentity(previousNodeId, newId, _uiState.value.operatorCallsign)
        triggerHaptic(50)
    }

    fun updateCallsign(newCallsign: String) {
        prefs.operatorCallsign = newCallsign
        _uiState.update { current ->
            val updatedNodes = current.nodes.map { if (it.isSelf) it.copy(callsign = "$newCallsign (Self)") else it }
            current.copy(operatorCallsign = newCallsign, nodes = updatedNodes)
        }
        pingMeshNow()
        triggerHaptic(30)
    }

    fun requestGpsUpdates() {
        gpsService.startWatchingLocation()
    }

    fun setManualGpsLocation(lat: Double, lon: Double) {
        gpsService.setManualLocation(lat, lon)
        pingMeshNow()
        triggerHaptic(30)
    }

    fun forceGattReDiscovery() {
        offGridBleEngine.forceTwoWayGattReDiscovery()
        triggerHaptic(45)
    }

    internal fun resolveUsernameForNodeId(nodeId: String): String {
        if (nodeId.isBlank() || nodeId.equals("ALL", ignoreCase = true) || nodeId.equals("BROADCAST", ignoreCase = true)) {
            return ""
        }
        prefs.findUsernameClaimByNodeId(nodeId)?.username?.takeIf { it.isNotBlank() }?.let { return it }
        val normTarget = normalizeId(nodeId)
        val convo = _uiState.value.conversations.firstOrNull {
            !it.peerNodeId.isNullOrBlank() && normalizeId(it.peerNodeId) == normTarget
        }
        val titleUser = convo?.title
            ?.takeIf { it.startsWith("@") }
            ?.removePrefix("@")
            ?.substringBefore(" ")
            ?.substringBefore("•")
            ?.trim()
            .orEmpty()
        return TacticalE2eeManager.normalizeUsername(titleUser).takeIf { it.length >= 3 }.orEmpty()
    }

    /**
     * Transmits `CALL_RING`, `CALL_ACCEPT`, and `CALL_END` over the unified JSON transport:
     * - Clears any queued BLE voice frames first so call control signals transmit with zero delay!
     * - Hotspot TCP 45889 / UDP 45888
     * - Bidirectional BLE GATT `0000CAFF`
     * - Hybrid `ntfy.sh` + Direct `@username` Inbox (when Internet is enabled or available)
     */
    internal fun sendCallControlBurst(
        type: String,
        targetNodeId: String = "ALL",
        payload: String = "",
        repeatCount: Int = 3,
        spacingMs: Long = 120L
    ) { sendCallControlBurstImpl(type, targetNodeId, payload, repeatCount, spacingMs) }

    /**
     * Initiates a Group Mesh Call across all discovered nodes (`dstId = "ALL"`).
     */
    fun startGroupMeshCall() {
        val allGroupNode = MeshNode(
            id = "ALL",
            callsign = "Group Mesh Call (All Peers)",
            isSelf = false
        )
        startDuplexCall(allGroupNode)
    }

    /**
     * Tapping "Call":
     * - Sets `callState = RINGING_OUTGOING`, `activeCallTargetId = node.id`, sets 0xCAFE `callStateByte = 0x01`,
     *   and sends `type = "CALL_RING"` (`ttl = 7`) every 2 seconds while ringing.
     */
    fun startDuplexCall(node: MeshNode) { startDuplexCallImpl(node) }

    /**
     * Tapping "Accept":
     * - Immediately stops incoming vibration, sets `callState = IN_CALL_ACTIVE`, sets 0xCAFE `callStateByte = 0x02`,
     *   clears any pending BLE voice queue, sends `type = "CALL_ACCEPT"` 3 times (spaced 120ms apart),
     *   waits `300ms` before starting microphone capture so the `CALL_ACCEPT` signal reaches the caller cleanly,
     *   and runs a persistent `acceptSignalRetryJob` every 550ms (up to 8s) until `CALL_ACCEPT_ACK` or `VOICE` arrives from the caller!
     */
    fun acceptDuplexCall() { acceptDuplexCallImpl() }

    /**
     * Tapping "Decline":
     * - Sets `callState = IDLE`, stops all audio/ringtones, and sends `CALL_END` over Hotspot TCP/UDP + BLE GATT + Hybrid.
     */
    fun declineDuplexCall() {
        val targetId = _uiState.value.incomingPrivateCall?.id
            ?: _uiState.value.remoteCallerId.ifBlank { "ALL" }
        val targetName = _uiState.value.incomingPrivateCall?.callsign
            ?: _uiState.value.remoteCallerName.ifBlank { "Peer" }
        recordCallEventInChat(targetId, targetName, "Declined voice call", isOutgoing = false)
        lastCallEndedMs = System.currentTimeMillis()
        lastEndedPeerNormId = if (!targetId.equals("ALL", ignoreCase = true)) normalizeId(targetId) else null
        ringSignalRepeatJob?.cancel()
        ringSignalRepeatJob = null
        acceptSignalRetryJob?.cancel()
        acceptSignalRetryJob = null
        callAcceptConfirmedByPeer = false
        offGridBleEngine.updateCallStateBeacon(
            com.kostadinosk.pulsemesh.service.OffGridBleMeshEngine.CALL_STATE_BYTE_CALL_ENDED,
            targetId
        )
        notificationManager.clearCallNotification()
        tacticalCallService.endCall(isUserBusy = true)
        voiceCallController.clearSession()
        voiceTransportEngine.stopCall()
        conferenceAudioMixer.clear()
        audioRouteManager.clearCallAudioMode()
        runCatching { com.kostadinosk.pulsemesh.voice.PulseMeshTelecomConnectionService.markCallEnded() }
        syncBackgroundRelayService()
        _uiState.update {
            it.copy(
                callState = com.kostadinosk.pulsemesh.service.CallSignalingState.IDLE,
                remoteCallerId = "",
                remoteCallerName = "",
                activeCallTargetId = "ALL",
                activeSpeakingBanner = "",
                incomingPrivateCall = null,
                activePrivateCallNode = null,
                isPrivateCallActive = false,
                callAckConfirmed = false
            )
        }
        sendCallControlBurst(type = "CALL_END", targetNodeId = targetId, payload = "DECLINED", repeatCount = 3, spacingMs = 150L)
        triggerHaptic(30)
    }

    /**
     * Tapping "End Call" (or "Hang Up & Send Message" when in Voicemail Recording mode):
     * - If `isRecordingVoicemail` is active, finalizes the recorded voicemail clip and sends it into the recipient's chat thread.
     * - Sets `callState = IDLE`, stops all audio/ringtones, and sends `CALL_END` over Hotspot TCP/UDP + BLE GATT + Hybrid.
     */
    fun endDuplexCall() { endDuplexCallImpl() }

    fun toggleCallMute() {
        tacticalCallService.toggleMute()
        voiceTransportEngine.setMuted(tacticalCallService.callState.value.isMuted)
        triggerHaptic(30)
    }

    fun openThreadFromNotification(threadId: String) {
        if (threadId.isBlank()) return
        _uiState.update {
            it.copy(
                selectedTabIndex = 1,
                selectedThreadId = threadId
            )
        }
        selectThread(threadId)
    }

    fun toggleCallSpeaker() {
        val currentRoute = audioRouteManager.activeRoute.value
        val nextRoute = if (currentRoute == com.kostadinosk.pulsemesh.voice.AudioRoute.SPEAKER) {
            com.kostadinosk.pulsemesh.voice.AudioRoute.EARPIECE
        } else {
            com.kostadinosk.pulsemesh.voice.AudioRoute.SPEAKER
        }
        selectAudioRoute(nextRoute)
        triggerHaptic(30)
    }

    fun selectAudioRoute(route: com.kostadinosk.pulsemesh.voice.AudioRoute, preferredDeviceId: Int? = null) {
        audioRouteManager.selectRoute(route, preferredDeviceId)
        val resolvedDev = audioRouteManager.resolvePreferredOutputDevice(route, preferredDeviceId)
        val devLabel = audioRouteManager.activeDeviceName.value
        audioService.setAudioRoute(route, resolvedDev)
        tacticalCallService.setAudioRoute(route, resolvedDev, devLabel)
        _uiState.update { cur ->
            cur.copy(
                activeAudioRoute = route,
                activeAudioDeviceName = devLabel,
                unifiedCallState = cur.unifiedCallState.copy(audioRouteLabel = devLabel)
            )
        }
        triggerHaptic(20)
    }

    fun searchBluetoothAudioDevices() {
        viewModelScope.launch(Dispatchers.IO) {
            audioRouteManager.searchBluetoothAudioDevices()
        }
        triggerHaptic(20)
    }

    /**
     * Selective Multi-Person Group Voice Call: rings ONLY the selected contacts instead of everyone on the mesh.
     */
    fun startSelectiveGroupCall(selectedPeers: List<MeshNode>) { startSelectiveGroupCallImpl(selectedPeers) }

    internal fun recordCallEventInChat(
        peerNodeId: String,
        peerCallsign: String,
        summary: String,
        isOutgoing: Boolean
    ) {
        if (peerNodeId.isBlank() || peerNodeId.equals("ALL", ignoreCase = true)) return
        val peerNorm = normalizeId(peerNodeId)
        val existingDm = _uiState.value.conversations.find {
            !it.peerNodeId.isNullOrBlank() && normalizeId(it.peerNodeId) == peerNorm
        }
        val threadId = existingDm?.threadId ?: "dm_$peerNodeId"
        val eventPacket = MeshPacket(
            id = "CALL#${System.currentTimeMillis()}_${Random.nextInt(1000, 9999)}",
            sourceId = if (isOutgoing) _uiState.value.localNodeId else peerNodeId,
            destId = if (isOutgoing) peerNodeId else _uiState.value.localNodeId,
            sourceCallsign = if (isOutgoing) "${_uiState.value.operatorCallsign} (Self)" else peerCallsign,
            type = PacketType.TEXT,
            content = summary,
            hops = 0,
            transport = "VOICE CALL",
            rawHexBadge = "[VOICE CALL]",
            isIncoming = !isOutgoing,
            isDelivered = true,
            deliveryStatus = "RECEIVED",
            timestamp = System.currentTimeMillis(),
            attachmentMime = "pulsemesh/call-event"
        )
        persistentChatManager.savePacket(threadId, eventPacket)
        refreshConversationsList()
    }

    fun joinPttChannel(channelId: String) {
        val ch = pttChannelController.joinChannel(channelId, _uiState.value.localNodeId)
        _uiState.update { it.copy(pttStatus = "${ch.channelId} • STANDBY") }
        triggerHaptic(20)
    }

    fun leavePttChannel(channelId: String) {
        pttChannelController.leaveChannel(channelId, _uiState.value.localNodeId)
    }

    fun setPttCourtesyBeepEnabled(enabled: Boolean) {
        pttChannelController.setCourtesyBeepEnabled(enabled)
    }

    fun toggleConferencePeerMute(nodeId: String) {
        val current = _uiState.value.conferencePeers.firstOrNull { it.nodeId == nodeId } ?: return
        conferenceAudioMixer.setPeerMuted(nodeId, !current.isMuted)
    }

    fun kickConferencePeer(nodeId: String) {
        conferenceAudioMixer.kickPeer(nodeId)
    }

    /**
     * Replays up to the last 10 seconds of incoming decoded mesh voice frames ("Say Again" instant replay),
     * strictly isolated between Call RX (`isCallMode = true`) and Walkie-Talkie RX (`isCallMode = false`).
     */
    fun replayLastRxVoice(isCallMode: Boolean = false) {
        val frames = audioService.replayLastRxAudio(isCallAudio = isCallMode)
        if (frames > 0) {
            val secs = String.format(java.util.Locale.US, "%.1f", (frames * 160) / 1000.0)
            val label = if (isCallMode) "CALL RX" else "PTT RX"
            _uiState.update {
                it.copy(
                    pttStatus = "REPLAYING LAST $label ($secs s • $frames frames)..."
                )
            }
            triggerHaptic(40)
        }
    }

    /**
     * Ends an unanswered outgoing call (if ringing), records a compact 3-second G.711 µ-Law Voice Drop clip,
     * and dispatches it as an interactive `[[PM_VOICEDROP]]:` audio bubble inside the target peer's chat thread.
     */
    fun recordAndSendVoiceDropToPeer(targetNodeId: String, targetCallsign: String) {
        val cleanId = targetNodeId.ifBlank { _uiState.value.remoteCallerId.ifBlank { "ALL" } }
        val cleanName = targetCallsign.ifBlank { _uiState.value.remoteCallerName.ifBlank { cleanId } }

        if (_uiState.value.callState != com.kostadinosk.pulsemesh.service.CallSignalingState.IDLE ||
            _uiState.value.duplexCallState.signalingState != com.kostadinosk.pulsemesh.service.CallSignalingState.IDLE
        ) {
            endDuplexCall()
        }

        _uiState.update {
            it.copy(
                pttStatus = "RECORDING 3s VOICE DROP FOR $cleanName..."
            )
        }
        triggerHaptic(60)

        audioService.recordQuickVoiceDropClip(durationMs = 2400L) { voiceDropPayload ->
            val threadId = if (cleanId.equals("ALL", ignoreCase = true)) {
                "channel_primary"
            } else {
                val peerNorm = normalizeId(cleanId)
                val existingDm = _uiState.value.conversations.find {
                    !it.peerNodeId.isNullOrBlank() && normalizeId(it.peerNodeId) == peerNorm
                }
                existingDm?.threadId ?: "dm_$cleanId"
            }
            sendMessageInThread(threadId, voiceDropPayload)
            _uiState.update {
                it.copy(
                    pttStatus = "VOICE DROP SENT TO $cleanName"
                )
            }
            triggerHaptic(40)
        }
    }

    fun startPrivateCall(node: MeshNode) {
        startDuplexCall(node)
    }

    fun acceptPrivateCall() {
        acceptDuplexCall()
    }

    fun declinePrivateCall() {
        declineDuplexCall()
    }

    fun endPrivateCall() {
        endDuplexCall()
    }

    fun rotateEncryptionKeys(): Int {
        val next = prefs.rotateEncryptionKey()
        securityController.clearAllRatchetSessions()
        val newPub = prefs.ecPublicKey
        val newFp = prefs.fingerprint
        for ((k, peer) in peersBackingMap) {
            if (peer.publicKeyBase64.isNotBlank()) {
                val pairwiseFp = TacticalE2eeManager.computePairwiseSafetyFingerprint(newPub, peer.publicKeyBase64)
                peersBackingMap[k] = peer.copy(safetyFingerprint = pairwiseFp)
            }
        }
        val activeSpk = prefs.getActiveSignedPreKey()
        _uiState.update { current ->
            val updatedNodes = current.nodes.map { node ->
                if (!node.isSelf && node.publicKeyBase64.isNotBlank()) {
                    node.copy(
                        safetyFingerprint = TacticalE2eeManager.computePairwiseSafetyFingerprint(newPub, node.publicKeyBase64)
                    )
                } else {
                    node
                }
            }
            current.copy(
                encryptionKeyEpoch = next,
                ecPublicKey = newPub,
                ecFingerprint = newFp,
                signedPreKeyId = activeSpk?.spkId.orEmpty(),
                signedPreKeyPublicKey = activeSpk?.publicKeyBase64.orEmpty(),
                signedPreKeySignature = activeSpk?.signatureBase64.orEmpty(),
                nodes = updatedNodes
            )
        }
        refreshConversationsList()
        announcePublicKey(force = true)
        triggerHaptic(50)
        return next
    }

    fun setCallPushToOverride(active: Boolean) {
        tacticalCallService.setPushToOverride(active)
    }

    fun setLocationShareMode(mode: LocationShareMode) {
        prefs.locationShareMode = mode
        _uiState.update {
            it.copy(
                locationShareMode = mode,
                broadcastCoarseLocationInBle = (mode == LocationShareMode.COARSE)
            )
        }
        offGridBleEngine.updateCallStateBeacon(
            com.kostadinosk.pulsemesh.service.OffGridBleMeshEngine.CALL_STATE_BYTE_IDLE,
            "ALL"
        )
        pingMeshNow()
        triggerHaptic(30)
    }

    fun toggleBroadcastCoarseLocationInBle(enabled: Boolean? = null) {
        val nextMode = when (enabled) {
            true -> LocationShareMode.COARSE
            false -> LocationShareMode.OFF
            null -> if (_uiState.value.locationShareMode == LocationShareMode.COARSE) {
                LocationShareMode.OFF
            } else {
                LocationShareMode.COARSE
            }
        }
        setLocationShareMode(nextMode)
    }

    fun setMeshPassphrase(passphrase: String) {
        val clean = passphrase.trim()
        val effective = if (TacticalE2eeManager.isValidChannelSecret(clean)) clean else ""
        prefs.meshPassphrase = effective
        _uiState.update { it.copy(meshPassphrase = effective) }
        if (_uiState.value.isInternetEnabled) {
            meshNetworkService.reconnect()
        }
        scheduleAccountBackupSync()
        triggerHaptic(30)
    }

    fun generateAndApplyRandomChannelKey(): String {
        val key = TacticalE2eeManager.generateRandomChannelKey()
        setMeshPassphrase(key)
        return key
    }

    fun buildChannelKeyQrPayload(): String = qrPairingController.buildChannelKeyQrPayload(_uiState.value)

    fun canStartMicrophoneCapture(
        forPtt: Boolean = _uiState.value.isPttPressed,
        forCall: Boolean = _uiState.value.duplexCallState.isInCall
    ): Boolean {
        val voiceFgsActive = com.kostadinosk.pulsemesh.service.MeshForegroundRelayService.isVoiceFgsActive
        return (appInForeground || voiceFgsActive) && (forPtt || forCall)
    }

    fun setAppInForeground(inForeground: Boolean) {
        appInForeground = inForeground
        _uiState.update { it.copy(isAppInForeground = inForeground) }
        val voiceFgsActive = com.kostadinosk.pulsemesh.service.MeshForegroundRelayService.isVoiceFgsActive
        if (!inForeground) {
            if (!voiceFgsActive) {
                if (_uiState.value.isPttPressed) {
                    stopPtt()
                } else {
                    audioService.onAppBackgrounded()
                }
                tacticalCallService.onAppBackgrounded()
            }
        } else {
            if (_uiState.value.duplexCallState.isInCall) {
                tacticalCallService.onAppForegrounded()
            }
        }
    }

    fun toggleInternetEnabled(enabled: Boolean? = null) {
        val next = enabled ?: !_uiState.value.isInternetEnabled
        prefs.isInternetEnabled = next
        prefs.isPureOffGrid = !next
        prefs.internetGatewayBridgeEnabled = next
        com.kostadinosk.pulsemesh.util.OfflineRegionDownloader.isInternetEnabled = next
        if (!next) {
            com.kostadinosk.pulsemesh.util.OfflineRegionDownloader.cancelDownload()
        }
        _uiState.update {
            it.copy(
                isInternetEnabled = next,
                isPureOffGridTransport = !next,
                isPureOffGrid = !next,
                internetGatewayBridgeEnabled = next
            )
        }
        meshNetworkService.refreshInternetState()
        if (next) {
            pingMeshNow()
            syncPendingUsernameHoldIfOnline()
            refreshSignedUsernameClaimIfNeeded()
            checkForAppUpdateOnStartup()
        }
        triggerHaptic(30)
    }

    fun setHotspotAutoPopupEnabled(enabled: Boolean) {
        prefs.isHotspotAutoPopupEnabled = enabled
        autoHotspotNegotiator.setAutoHotspotPopupEnabled(enabled)
        _uiState.update {
            it.copy(
                isHotspotAutoPopupEnabled = enabled,
                pendingHotspotPrompt = if (!enabled) null else it.pendingHotspotPrompt
            )
        }
        triggerHaptic(30)
    }

    fun dismissHotspotPrompt() {
        autoHotspotNegotiator.dismissHotspotPrompt()
        notificationManager.clearWifiInviteNotification()
        _uiState.update { it.copy(pendingHotspotPrompt = null) }
        triggerHaptic(20)
    }

    fun confirmHotspotPromptJoin() {
        autoHotspotNegotiator.confirmHotspotPromptJoin()
        notificationManager.clearWifiInviteNotification()
        _uiState.update { it.copy(pendingHotspotPrompt = null) }
        triggerHaptic(40)
    }

    fun connectPeerViaWifi(peerId: String) {
        val normPeer = normalizeId(peerId)
        val peer = peersBackingMap[normPeer]
        val peerLabel = peer?.callsign?.ifBlank { peerId } ?: peerId
        ConnectionDoctor.logEvent(
            ConnectionDoctor.Transport.WIFI,
            "WIFI_MANUAL_CONNECT_TAP",
            "User tapped Connect via Wi-Fi for ${ConnectionDoctor.redactId(peerId)}"
        )
        if (peer != null && peer.hotspotSsid.isNotBlank() && peer.hotspotPass.isNotBlank()) {
            autoHotspotNegotiator.handleHotspotAutoJoin(
                hostNodeId = peer.id,
                ssid = peer.hotspotSsid,
                passphrase = peer.hotspotPass,
                hostIp = peer.ipAddress.ifBlank { "192.168.49.1" },
                isManualJoin = true,
                hostCallsign = peerLabel,
                trustLabel = if (prefs.isPeerExplicitlyVerified(peer.id)) "Verified contact" else "Unverified contact"
            )
            return
        }
        val peerPub = prefs.getPeerPublicKey(peerId)?.takeIf { it.isNotBlank() }
        val status = autoHotspotNegotiator.status.value
        if (peerPub != null && status.isHotspotHost && status.ssid.isNotBlank() && status.passphrase.isNotBlank()) {
            val sent = shareHotspotCredentialsWithPairedPeers(status.ssid, status.passphrase, status.hostIp, targetPeerId = peerId)
            if (sent > 0) return
        }
        if (peerPub != null) {
            announcePublicKey(force = true)
            autoHotspotNegotiator.hostHotspotExplicitly()
        } else {
            // Legacy peer or peer without an E2EE session: fall back to Android system Wi-Fi Direct invite
            autoHotspotNegotiator.initiateSystemWifiDirectInvite(peerLabel)
        }
    }

    fun setAutoCheckInIntervalMin(minutes: Int) {
        val cleanMin = if (minutes in listOf(0, 1, 5, 15)) minutes else 0
        prefs.autoCheckInIntervalMin = cleanMin
        _uiState.update { it.copy(autoCheckInIntervalMin = cleanMin) }
        scheduleAutoCheckInLoop(cleanMin)
        if (cleanMin > 0) {
            broadcastAutomatedCheckInBeacon(cleanMin)
        }
        triggerHaptic(30)
    }

    internal fun scheduleAutoCheckInLoop(minutes: Int) {
        autoCheckInJob?.cancel()
        autoCheckInJob = null
        if (minutes <= 0) return
        autoCheckInJob = viewModelScope.launch {
            while (isActive) {
                delay(minutes * 60_000L)
                broadcastAutomatedCheckInBeacon(minutes)
            }
        }
    }

    internal fun broadcastAutomatedCheckInBeacon(intervalMin: Int) {
        pingMeshNow()
        val state = _uiState.value
        val coordsStr = if (state.userLatitude != null && state.userLongitude != null && state.locationShareMode != LocationShareMode.OFF) {
            "GPS %.4f, %.4f".format(java.util.Locale.US, state.userLatitude, state.userLongitude)
        } else {
            "GPS Privacy (${state.locationShareMode.label})"
        }
        val checkInMsg = "AUTO CHECK-IN (${intervalMin}m): Operator ${state.operatorCallsign} OK • ⚡${state.realBatteryPercent}% • $coordsStr"
        val checkInPkt = com.kostadinosk.pulsemesh.service.WireMeshPacket(
            packetId = "chk_${System.currentTimeMillis() % 1000000}",
            srcNodeId = state.localNodeId,
            srcCallsign = state.operatorCallsign,
            dstNodeId = "ALL",
            type = "CHAT",
            payload = checkInMsg,
            ttl = 7,
            hops = 0,
            lat = state.userLatitude,
            lng = state.userLongitude,
            battery = state.realBatteryPercent
        )
        sendMeshPacket(checkInPkt)
        notificationManager.showSilentAutoCheckInNotification(
            callsign = state.operatorCallsign,
            intervalMin = intervalMin,
            batteryPct = state.realBatteryPercent,
            locationSummary = coordsStr
        )
    }

    fun runMeshLinkQualitySweep() {
        if (_uiState.value.isPingSweepRunning) return
        triggerHaptic(45)
        viewModelScope.launch {
            val startMs = System.currentTimeMillis()
            _uiState.update {
                it.copy(
                    isPingSweepRunning = true,
                    lastPingSweepReport = "SWEEPING MESH: Probing BLE 1M/Coded, GATT 0xCAFF, Swarm UDP & DTN Outbox..."
                )
            }
            pingMeshNow()
            announcePublicKey(force = true)
            flushPendingDtnPacketsToPeer("ALL")
            delay(420L)

            val st = _uiState.value
            val peers = st.nodes.filter { !it.isSelf }
            val elapsedMs = (System.currentTimeMillis() - startMs).coerceAtLeast(18L)
            val gattCount = st.connectedServerDeviceAddresses.size + st.connectedGattClientAddresses.size
            val fastIp = autoHotspotNegotiator.hasHighSpeedLink()
            val report = if (peers.isEmpty()) {
                val activeRadios = buildList {
                    add("BLE 1M/LR")
                    if (gattCount > 0) add("GATT($gattCount)")
                    if (fastIp) add("HOTSPOT-UDP")
                    if (st.isInternetEnabled) add("HYBRID-HTTPS")
                }.joinToString(" + ")
                "SWEEP COMPLETE (${elapsedMs}ms) • 0 Direct Peers in Range • Radios Armed: $activeRadios • DTN Queued: ${st.pendingDtnCount}/50"
            } else {
                val bestPeer = peers.maxByOrNull { it.rssiDbm }
                val avgRssi = peers.map { it.rssiDbm }.average().toInt()
                val linkMarginDb = (avgRssi - (-98)).coerceAtLeast(1)
                val symStr = if (st.isTwoWayGattSymmetric) "2-Way GATT OK" else "GATT Asym/Beacon"
                val fastStr = if (fastIp) "UDP Fast-Link" else "BLE Mesh"
                "SWEEP OK (${elapsedMs}ms) • ${peers.size} Peer(s) • Best: ${bestPeer?.callsign ?: "Peer"} (${bestPeer?.rssiDbm ?: avgRssi} dBm, +${linkMarginDb}dB margin) • $fastStr • $symStr • DTN Flushed (${st.pendingDtnCount} pending)"
            }
            _uiState.update {
                it.copy(
                    isPingSweepRunning = false,
                    lastPingSweepReport = report
                )
            }
            triggerHaptic(30)
        }
    }

    fun toggleSpokenCallerId(enabled: Boolean? = null) {
        val next = enabled ?: !_uiState.value.isSpokenCallerIdEnabled
        prefs.isSpokenCallerIdEnabled = next
        _uiState.update { it.copy(isSpokenCallerIdEnabled = next) }
        triggerHaptic(30)
    }

    fun toggleUseLiveMicrophone() {
        val next = !_uiState.value.useLiveMicrophone
        _uiState.update { it.copy(useLiveMicrophone = next) }
        audioService.useLiveMicrophone = next
        triggerHaptic(30)
    }

    fun purgePhantomAndCachedPeers(): Int {
        var removed = 0
        val staleIter = peersBackingMap.entries.iterator()
        while (staleIter.hasNext()) {
            val e = staleIter.next()
            if (isBlockedFakeCallsign(e.value.callsign)) {
                staleIter.remove()
                removed++
            }
        }
        removed += persistentChatManager.purgeCachedFakeThreads()
        removed += prefs.purgeLegacyBotRecords()
        _uiState.update { cur ->
            val cleanNodes = cur.nodes.filter { n -> n.isSelf || !isBlockedFakeCallsign(n.callsign) }
            cur.copy(
                nodes = cleanNodes,
                activePeerCount = cleanNodes.count { !it.isSelf },
                meshGroups = prefs.loadMeshGroups(),
                lastPurgeStatus = if (removed > 0) {
                    "Purged $removed legacy/phantom bot record(s)"
                } else {
                    "Clean: 0 phantom or legacy bot records found"
                }
            )
        }
        refreshConversationsList()
        triggerHaptic(40)
        return removed
    }

    fun verifyRootStatus() {
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(isRootVerifying = true) }
            val probe = RootDetector.checkRootAccess()
            if (probe.isRooted && !rootRadioBoostApplied) {
                rootRadioBoostApplied = true
                runCatching {
                    val proc = Runtime.getRuntime().exec(
                        arrayOf(
                            "su",
                            "-c",
                            "settings put global ble_scan_always_enabled 1; iw dev wlan0 set power_save off"
                        )
                    )
                    proc.waitFor()
                }
            }
            _uiState.update { current ->
                val newTxPower = if (probe.isRooted) "OS Radio (Root uid=0)" else "Standard OS Radio"
                current.copy(
                    isRootVerifying = false,
                    isRootGranted = probe.isRooted,
                    rootStatusMessage = if (probe.isRooted) {
                        "Root Verified (${probe.rootType}) — uid=0(root) active (Wi-Fi power_save disabled)."
                    } else {
                        "Standard Unrooted Android Mode — All PulseMesh transports operate natively without root."
                    },
                    rootProbeLogs = probe.probeLogs,
                    txPowerDesc = newTxPower,
                    rangeMultiplier = 1.0f,
                    wifiBeaconStuffingEnabled = false,
                    unthrottledScanEnabled = false,
                    systemlessMountEnabled = false
                )
            }
        }
    }

    fun toggleWifiAware() {
        if (!isWifiAwareHardwareSupported()) {
            autoHotspotNegotiator.setWifiAwareEnabled(false)
            _uiState.update { it.copy(wifiAwareEnabled = false) }
            return
        }
        val next = !_uiState.value.wifiAwareEnabled
        autoHotspotNegotiator.setWifiAwareEnabled(next)
        _uiState.update { it.copy(wifiAwareEnabled = next) }
        triggerHaptic(35)
    }

    fun toggleUltrasonicModem() {
        // Retired unreliable 18.5 kHz Ultrasonic in v1.4.2 in favor of audible Bell 202 AFSK (1200/2200 Hz)
        toggleBell202Modem()
    }

    fun toggleBleCodedPhy() {
        val next = !_uiState.value.bleCodedPhyEnabled
        _uiState.update { it.copy(bleCodedPhyEnabled = next, rangeMultiplier = calculateRangeMultiplier(next, it.wifiBeaconStuffingEnabled, it.unthrottledScanEnabled)) }
        triggerHaptic(35)
    }

    fun toggleWifiBeaconStuffing() {
        if (!_uiState.value.isRootGranted) {
            triggerHaptic(60)
            verifyRootStatus()
            return
        }
        val next = !_uiState.value.wifiBeaconStuffingEnabled
        _uiState.update { it.copy(wifiBeaconStuffingEnabled = next, rangeMultiplier = calculateRangeMultiplier(it.bleCodedPhyEnabled, next, it.unthrottledScanEnabled)) }
        triggerHaptic(35)
    }

    fun toggleUnthrottledScan() {
        if (!_uiState.value.isRootGranted) {
            triggerHaptic(60)
            verifyRootStatus()
            return
        }
        val next = !_uiState.value.unthrottledScanEnabled
        _uiState.update { it.copy(unthrottledScanEnabled = next, rangeMultiplier = calculateRangeMultiplier(it.bleCodedPhyEnabled, it.wifiBeaconStuffingEnabled, next)) }
        triggerHaptic(35)
    }

    fun toggleSystemlessMount() {
        if (!_uiState.value.isRootGranted) {
            triggerHaptic(60)
            verifyRootStatus()
            return
        }
        val next = !_uiState.value.systemlessMountEnabled
        _uiState.update { it.copy(systemlessMountEnabled = next) }
        triggerHaptic(35)
    }

    fun selectChipsetProfile(profile: ChipsetProfile) {
        _uiState.update {
            it.copy(
                chipsetProfile = profile,
                localDeviceModel = profile.title
            )
        }
        triggerHaptic(40)
    }

    internal fun calculateRangeMultiplier(ble: Boolean, wifi: Boolean, scan: Boolean): Float = 1.0f

    internal fun triggerHaptic(durationMs: Long) {
        try {
            val vib = vibrator ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vib.vibrate(VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                vib.vibrate(durationMs)
            }
        } catch (_: Exception) {}
    }

    fun startLiveBleTx() {
        bleRadioService.startLiveTx(_uiState.value.localNodeId, _uiState.value.operatorCallsign)
        triggerHaptic(40)
    }

    fun stopLiveBleTx() {
        bleRadioService.stopLiveTx()
        triggerHaptic(30)
    }

    fun toggleRawBleSniffer() {
        if (_uiState.value.isBleRxSnifferActive) {
            bleRadioService.stopRawRxSniffer()
        } else {
            bleRadioService.startRawRxSniffer()
        }
        triggerHaptic(40)
    }

    fun clearScannedBleDevices() {
        bleRadioService.clearScannedDevices()
        triggerHaptic(25)
    }

    fun onPermissionsResult(results: Map<String, Boolean>) {
        val ctx: Context = getApplication()
        fun isGranted(perm: String): Boolean =
            results[perm] == true ||
                androidx.core.content.ContextCompat.checkSelfPermission(
                    ctx,
                    perm
                ) == android.content.pm.PackageManager.PERMISSION_GRANTED

        val radiosGranted = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            isGranted(android.Manifest.permission.BLUETOOTH_SCAN) ||
                isGranted(android.Manifest.permission.BLUETOOTH_CONNECT) ||
                isGranted(android.Manifest.permission.BLUETOOTH_ADVERTISE) ||
                (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
                    isGranted(android.Manifest.permission.NEARBY_WIFI_DEVICES))
        } else {
            true
        }
        val micGranted = isGranted(android.Manifest.permission.RECORD_AUDIO)
        val locationGranted = isGranted(android.Manifest.permission.ACCESS_FINE_LOCATION) ||
            isGranted(android.Manifest.permission.ACCESS_COARSE_LOCATION)

        _uiState.update {
            it.copy(
                hasRequiredPermissions = radiosGranted && micGranted,
                showPermissionsBanner = !(radiosGranted && micGranted)
            )
        }
        if (radiosGranted) {
            offGridBleEngine.initIfReady()
            if (prefs.isBackgroundRelayServiceEnabled) {
                syncBackgroundRelayService()
            }
        }
        if (locationGranted) {
            requestGpsUpdates()
        }
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q ||
            isGranted(android.Manifest.permission.ACTIVITY_RECOGNITION)
        ) {
            sensorService.start()
        }
    }

    fun onPermissionsResult(allGranted: Boolean) {
        _uiState.update {
            it.copy(
                hasRequiredPermissions = allGranted,
                showPermissionsBanner = !allGranted
            )
        }
        if (allGranted) {
            offGridBleEngine.initIfReady()
            if (prefs.isBackgroundRelayServiceEnabled) {
                syncBackgroundRelayService()
            }
            requestGpsUpdates()
        }
    }

    fun dismissPermissionsBanner() {
        _uiState.update { it.copy(showPermissionsBanner = false) }
    }

    fun toggleSimpleMode(enableSimple: Boolean? = null) {
        val newMode = enableSimple ?: !_uiState.value.isSimpleMode
        prefs.isSimpleMode = newMode
        _uiState.update { it.copy(isSimpleMode = newMode) }
        triggerHaptic(30)
    }

    fun toggleLocalHotspot() {
        if (_uiState.value.hotspotState.isActive) {
            hotspotManager.stopLocalHotspot()
            autoHotspotNegotiator.stopHotspotGroup()
        } else {
            hotspotManager.startLocalHotspot()
            autoHotspotNegotiator.startHostP2pGroup(manualTrigger = true)
        }
        triggerHaptic(40)
    }

    // =========================================================================
    // PULSEMESH v1.1 TACTICAL UPGRADE ACTIONS
    // =========================================================================

    fun toggleBackgroundRelayService() {
        val next = !_uiState.value.isBackgroundRelayServiceEnabled
        prefs.isBackgroundRelayServiceEnabled = next
        _uiState.update { it.copy(isBackgroundRelayServiceEnabled = next) }
        if (next) {
            syncBackgroundRelayService()
        } else {
            com.kostadinosk.pulsemesh.service.MeshForegroundRelayService.stop(getApplication())
        }
        triggerHaptic(35)
    }

    fun toggleVolumeButtonPtt() {
        val next = !_uiState.value.isVolumeButtonPttEnabled
        prefs.isVolumeButtonPttEnabled = next
        _uiState.update { it.copy(isVolumeButtonPttEnabled = next) }
        triggerHaptic(30)
    }

    fun toggleRadioVoxBridge() {
        val next = !_uiState.value.isRadioVoxBridgeEnabled
        prefs.isRadioVoxBridgeEnabled = next
        _uiState.update { it.copy(isRadioVoxBridgeEnabled = next) }
        triggerHaptic(35)
    }

    fun toggleDeadReckoning() {
        val next = !_uiState.value.isDeadReckoningEnabled
        prefs.isDeadReckoningEnabled = next
        _uiState.update { it.copy(isDeadReckoningEnabled = next) }
        triggerHaptic(35)
    }

    fun toggleBreadcrumbRecording() {
        val next = !_uiState.value.isBreadcrumbRecording
        prefs.isBreadcrumbRecording = next
        _uiState.update { it.copy(isBreadcrumbRecording = next) }
        triggerHaptic(30)
    }

    fun clearBreadcrumbTrail() {
        prefs.saveBreadcrumbs(emptyList())
        _uiState.update { it.copy(breadcrumbs = emptyList()) }
        triggerHaptic(30)
    }

    fun exportBreadcrumbsAsGpx(): String {
        val pts = _uiState.value.breadcrumbs
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        sb.append("<gpx version=\"1.1\" creator=\"PulseMesh\">\n")
        sb.append("  <trk>\n    <name>PulseMesh Tactical Trail</name>\n    <trkseg>\n")
        for (pt in pts) {
            sb.append(
                String.format(
                    java.util.Locale.US,
                    "      <trkpt lat=\"%.6f\" lon=\"%.6f\"><ele>%.1f</ele><time>%d</time></trkpt>\n",
                    pt.lat,
                    pt.lon,
                    pt.altM,
                    pt.timestamp
                )
            )
        }
        sb.append("    </trkseg>\n  </trk>\n</gpx>")
        return sb.toString()
    }

    fun importBreadcrumbsFromGpx(gpxXml: String): Int {
        if (gpxXml.isBlank()) return 0
        val regex = Regex("""<trkpt\s+lat="([-0-9.]+)"\s+lon="([-0-9.]+)"[^>]*>(?:.*?<ele>([-0-9.]+)</ele>)?""")
        val imported = mutableListOf<BreadcrumbPoint>()
        val now = System.currentTimeMillis()
        for (match in regex.findAll(gpxXml)) {
            val lat = match.groupValues.getOrNull(1)?.toDoubleOrNull() ?: continue
            val lon = match.groupValues.getOrNull(2)?.toDoubleOrNull() ?: continue
            val alt = match.groupValues.getOrNull(3)?.toDoubleOrNull() ?: 0.0
            imported.add(BreadcrumbPoint(lat = lat, lon = lon, altM = alt, timestamp = now))
        }
        if (imported.isNotEmpty()) {
            val merged = (_uiState.value.breadcrumbs + imported).takeLast(500)
            prefs.saveBreadcrumbs(merged)
            _uiState.update { it.copy(breadcrumbs = merged) }
        }
        return imported.size
    }

    fun shareBreadcrumbTrailToMesh() {
        val pts = _uiState.value.breadcrumbs.takeLast(25)
        if (pts.isEmpty()) return
        val arr = org.json.JSONArray()
        for (pt in pts) {
            arr.put(
                org.json.JSONObject().apply {
                    put("lat", pt.lat)
                    put("lon", pt.lon)
                    put("altM", pt.altM)
                    put("ts", pt.timestamp)
                }
            )
        }
        val st = _uiState.value
        val wirePkt = com.kostadinosk.pulsemesh.service.WireMeshPacket(
            packetId = "trail_${normalizeId(st.localNodeId)}_${System.currentTimeMillis() and 0xFFFFF}",
            srcNodeId = st.localNodeId,
            srcCallsign = st.operatorCallsign,
            dstNodeId = "ALL",
            type = "TRAIL_SYNC",
            payload = arr.toString(),
            ttl = 4,
            hops = 0
        )
        sendOmniPacket(wirePkt)
        triggerHaptic(40)
    }

    fun broadcastOfflineMapTilesToPeers(
        centerLat: Double = _uiState.value.userLatitude ?: 37.9838,
        centerLon: Double = _uiState.value.userLongitude ?: 23.7275
    ): Int {
        val chunks = com.kostadinosk.pulsemesh.util.NativeTileMapManager.exportCachedTilesNear(
            context = getApplication(),
            centerLat = centerLat,
            centerLon = centerLon,
            maxTiles = 12
        )
        if (chunks.isEmpty()) {
            _uiState.update {
                it.copy(p2pTileSyncStatus = "No cached map tiles found at current location to beam")
            }
            return 0
        }
        val st = _uiState.value
        _uiState.update {
            it.copy(p2pTileSyncStatus = "Beaming ${chunks.size} cached map tiles to local mesh peers...")
        }
        viewModelScope.launch(Dispatchers.IO) {
            for ((idx, chunk) in chunks.withIndex()) {
                val payloadJson = org.json.JSONObject().apply {
                    put("z", chunk.z)
                    put("x", chunk.x)
                    put("y", chunk.y)
                    put("b64", chunk.base64Png)
                }.toString()
                val pktJson = org.json.JSONObject().apply {
                    val pktId = "tile_${chunk.z}_${chunk.x}_${chunk.y}_${System.currentTimeMillis() and 0xFFFF}"
                    put("id", pktId)
                    put("packetId", pktId)
                    put("type", "MAP_TILE_SYNC")
                    put("t", "MAP_TILE_SYNC")
                    put("srcId", st.localNodeId)
                    put("src", st.localNodeId)
                    put("srcName", st.operatorCallsign)
                    put("cs", st.operatorCallsign)
                    put("dstId", "ALL")
                    put("dst", "ALL")
                    put("ttl", 2)
                    put("hops", 0)
                    put("payload", payloadJson)
                    put("p", payloadJson)
                }.toString()
                autoHotspotNegotiator.sendPacket(pktJson)
                delay(90L)
                _uiState.update {
                    it.copy(p2pTileSyncStatus = "Beamed ${idx + 1}/${chunks.size} map tiles over local mesh")
                }
            }
        }
        triggerHaptic(45)
        return chunks.size
    }

    fun transmitUltrasonicKeyVerifyChirp() {
        // Acoustic modem removed in v2.1.1.
    }

    fun cycleMessageBurnTtl() {
        val options = listOf(0, 60, 300, 3600, 86400)
        val cur = _uiState.value.messageBurnTtlSeconds
        val nextIdx = (options.indexOf(cur) + 1) % options.size
        val nextVal = options[nextIdx]
        prefs.messageBurnTtlSeconds = nextVal
        _uiState.update { it.copy(messageBurnTtlSeconds = nextVal) }
        persistentChatManager.pruneExpiredPackets()
        refreshConversationsList()
        triggerHaptic(30)
    }

    internal fun hashDuressPin(cleanPin: String): String {
        val bytes = java.security.MessageDigest.getInstance("SHA-256")
            .digest("PULSEMESH_DURESS_V11:$cleanPin".toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun setDuressPin(pin: String): Boolean {
        val clean = pin.trim()
        if (clean.isEmpty()) {
            prefs.duressPinHash = ""
            _uiState.update { it.copy(hasDuressPin = false) }
            return true
        }
        if (clean.length < 4) return false
        val hash = hashDuressPin(clean)
        prefs.duressPinHash = hash
        _uiState.update { it.copy(hasDuressPin = true) }
        triggerHaptic(40)
        return true
    }

    fun verifyOrTriggerDuressWipe(enteredPin: String): Boolean {
        val clean = enteredPin.trim()
        val storedHash = prefs.duressPinHash
        if (clean.length < 4 || storedHash.isBlank()) return false
        val candidateHash = hashDuressPin(clean)
        if (candidateHash != storedHash) return false

        // Execute Immediate Emergency Duress Wipe
        persistentChatManager.wipeAllHistoryForDuress()
        prefs.wipeSensitiveVaultForDuress()
        dtnController.wipeAll()
        securityController.clearAllRatchetSessions()
        peersBackingMap.clear()
        _uiState.update { cur ->
            cur.copy(
                localNodeId = prefs.nodeId,
                operatorCallsign = prefs.operatorCallsign,
                ecPublicKey = prefs.ecPublicKey,
                ecFingerprint = prefs.fingerprint,
                claimedUsername = "",
                hasAccountPin = false,
                accountRecoveryKey = "",
                pendingDtnCount = 0,
                breadcrumbs = emptyList(),
                waypoints = emptyList(),
                meshGroups = emptyList(),
                packets = emptyList()
            )
        }
        refreshConversationsList()
        triggerHaptic(120)
        return true
    }

    // =========================================================================
    // PULSEMESH v1.2 WI-FI DIRECT EMBEDDED WEB PORTAL BRIDGE
    // =========================================================================

    fun toggleWebPortal() {
        if (pulseMeshWebServer.isRunning()) {
            manualWebPortalPinned = false
            pulseMeshWebServer.stop()
        } else {
            manualWebPortalPinned = true
            val hintIp = autoHotspotNegotiator.status.value.hostIp
                .ifBlank { autoHotspotNegotiator.myLocalIp }
                .ifBlank { com.kostadinosk.pulsemesh.service.AutoHotspotNegotiator.P2P_GO_IP }
            pulseMeshWebServer.start(hintIp)
        }
        _uiState.update { it.copy(webPortalStatus = pulseMeshWebServer.status.value) }
        triggerHaptic(35)
    }

    fun dismissIncomingSosAlert() {
        _uiState.update { it.copy(incomingSosAlert = "") }
    }

    internal fun requestMapTileFromGatewayPeer(z: Int, x: Int, y: Int): Boolean {
        val gwPeer = peersBackingMap.values
            .filter { it.isGateway }
            .minByOrNull { it.hopCount } ?: return false
        val key = "$z/$x/$y"
        val now = System.currentTimeMillis()
        val prev = lastGatewayTileRequestMs[key] ?: 0L
        if (now - prev < 15_000L) return false
        lastGatewayTileRequestMs[key] = now

        val st = _uiState.value
        val payloadJson = org.json.JSONObject().apply {
            put("z", z)
            put("x", x)
            put("y", y)
        }.toString()
        val reqPkt = com.kostadinosk.pulsemesh.service.WireMeshPacket(
            packetId = "treq_${z}_${x}_${y}_${now and 0xFFFF}",
            srcNodeId = st.localNodeId,
            srcCallsign = st.operatorCallsign,
            dstNodeId = gwPeer.id,
            type = "TILE_REQ",
            payload = payloadJson,
            ttl = 2,
            hops = 0
        )
        sendMeshPacket(reqPkt)
        return true
    }

    /**
     * Permanently deletes ALL local account information associated with [targetUsername] (or the active account if blank).
     * SECURITY RULE: Deletion is ONLY permitted if:
     *  1. The user is currently logged in to that exact account, OR
     *  2. The user provides BOTH the valid PIN AND the valid Recovery Key (`PMRK-...`) for that account.
     */
    fun deleteAllAccountInformation(
        targetUsername: String = "",
        pinInput: String = "",
        recoveryKeyInput: String = ""
    ) : Pair<Boolean, String> = deleteAllAccountInformationImpl(targetUsername, pinInput, recoveryKeyInput)

    // =========================================================================
    // PULSEMESH FIELD FEATURES
    // =========================================================================

    internal fun speakStatusAnnouncement(phrase: String) {
        if (phrase.isBlank()) return
        runCatching {
            val lang = if (_uiState.value.appLanguage == "el") java.util.Locale("el", "GR") else java.util.Locale.US
            if (statusTts == null) {
                statusTts = android.speech.tts.TextToSpeech(getApplication()) { status ->
                    if (status == android.speech.tts.TextToSpeech.SUCCESS) {
                        statusTtsReady = true
                        runCatching {
                            statusTts?.language = lang
                            statusTts?.speak(phrase, android.speech.tts.TextToSpeech.QUEUE_ADD, null, "pm_qs_${System.currentTimeMillis()}")
                        }
                    }
                }
            } else if (statusTtsReady) {
                statusTts?.language = lang
                statusTts?.speak(phrase, android.speech.tts.TextToSpeech.QUEUE_ADD, null, "pm_qs_${System.currentTimeMillis()}")
            }
        }
    }

    // Multi-Language Switcher (en / el)
    fun setAppLanguage(langCode: String) {
        val clean = if (langCode.equals("el", ignoreCase = true)) "el" else "en"
        prefs.appLanguage = clean
        _uiState.update { it.copy(appLanguage = clean) }
        triggerHaptic(25)
    }

    // Offline File & Document Transfer (Hotspot HTTP/HTTPS Portal)
    fun shareLocalFileToPortal(fileName: String, bytes: ByteArray): SharedMeshFile? {
        val st = _uiState.value
        val saved = pulseMeshWebServer.addLocalSharedFile(fileName, bytes, st.operatorCallsign)
        if (saved != null) {
            _uiState.update { it.copy(sharedFiles = pulseMeshWebServer.listSharedFiles()) }
            triggerHaptic(35)
        }
        return saved
    }

    fun deleteSharedFileFromPortal(fileId: String) {
        if (pulseMeshWebServer.deleteSharedFile(fileId)) {
            _uiState.update { it.copy(sharedFiles = pulseMeshWebServer.listSharedFiles()) }
            triggerHaptic(25)
        }
    }

    fun refreshSharedFilesList() {
        _uiState.update { it.copy(sharedFiles = pulseMeshWebServer.listSharedFiles()) }
    }

    // Tactical Quick-Status & One-Tap Check-Ins (Text + Voice)
    fun toggleQuickStatusVoice(enabled: Boolean? = null) {
        val next = enabled ?: !_uiState.value.quickStatusVoiceEnabled
        prefs.quickStatusVoiceEnabled = next
        _uiState.update { it.copy(quickStatusVoiceEnabled = next) }
        triggerHaptic(20)
    }

    fun sendQuickStatus(status: QuickStatusCode, speakAloud: Boolean = _uiState.value.quickStatusVoiceEnabled) {
        val st = _uiState.value
        val now = System.currentTimeMillis()
        val isGreek = st.appLanguage == "el"
        val displayLabel = if (isGreek) status.labelEl else status.labelEn
        val spokenLabel = if (isGreek) status.spokenEl else status.spokenEn
        val pktId = "qs_${now and 0xFFFFF}"
        val payloadJson = org.json.JSONObject().apply {
            put("code", status.code)
            put("voice", speakAloud)
        }.toString()

        val localPkt = MeshPacket(
            id = pktId,
            sourceId = st.localNodeId,
            destId = "ALL",
            sourceCallsign = "${st.operatorCallsign} (Self)",
            type = PacketType.TEXT,
            content = "[STATUS] $displayLabel",
            hops = 0,
            transport = resolveActiveOutboundTransportAndRssi(null).first,
            rawHexBadge = "[$pktId | QUICK_STATUS]",
            isIncoming = false,
            timestamp = now
        )
        persistentChatManager.savePacket("channel_primary", localPkt)
        _uiState.update { cur ->
            val updatedNodes = cur.nodes.map { n ->
                if (n.isSelf) n.copy(quickStatus = displayLabel, quickStatusAtMs = now) else n
            }
            cur.copy(lastQuickStatusCode = status.code, nodes = updatedNodes)
        }
        refreshConversationsList()

        sendOmniPacket(
            com.kostadinosk.pulsemesh.service.WireMeshPacket(
                packetId = pktId,
                srcNodeId = st.localNodeId,
                srcCallsign = st.operatorCallsign,
                dstNodeId = "ALL",
                type = "QUICK_STATUS",
                payload = payloadJson,
                ttl = 7,
                hops = 0,
                lat = st.userLatitude,
                lng = st.userLongitude,
                battery = st.realBatteryPercent,
                timestamp = now
            )
        )
        if (speakAloud) {
            speakStatusAnnouncement("${st.operatorCallsign}: $spokenLabel")
        }
        triggerHaptic(40)
    }

    // Offline Emergency Medical / ICE Card + Dead-Man's Switch
    fun saveIceMedicalCard(bloodType: String, allergies: String, notes: String, emergencyContact: String) {
        prefs.iceBloodType = bloodType
        prefs.iceAllergies = allergies
        prefs.iceNotes = notes
        prefs.iceEmergencyContact = emergencyContact
        _uiState.update {
            it.copy(
                iceBloodType = prefs.iceBloodType,
                iceAllergies = prefs.iceAllergies,
                iceNotes = prefs.iceNotes,
                iceEmergencyContact = prefs.iceEmergencyContact
            )
        }
        triggerHaptic(30)
    }

    fun setDeadManSwitchMinutes(minutes: Int) {
        val clean = if (minutes in listOf(0, 15, 30, 60, 120)) minutes else 0
        prefs.deadManSwitchMinutes = clean
        _uiState.update {
            it.copy(
                deadManSwitchMinutes = clean,
                deadManRemainingSeconds = clean * 60
            )
        }
        startOrRestartDeadManCountdown(clean)
        triggerHaptic(30)
    }

    fun checkInDeadManSwitch() {
        val mins = _uiState.value.deadManSwitchMinutes
        if (mins <= 0) return
        _uiState.update { it.copy(deadManRemainingSeconds = mins * 60) }
        startOrRestartDeadManCountdown(mins)
        triggerHaptic(35)
    }

    internal fun startOrRestartDeadManCountdown(minutes: Int) {
        deadManSwitchJob?.cancel()
        deadManSwitchJob = null
        if (minutes <= 0) return
        deadManSwitchJob = viewModelScope.launch {
            var remaining = minutes * 60
            while (isActive && remaining > 0) {
                delay(1_000L)
                remaining--
                _uiState.update { it.copy(deadManRemainingSeconds = remaining) }
            }
            if (isActive && _uiState.value.deadManSwitchMinutes > 0 && !_uiState.value.isSosActive) {
                toggleSosBeacon()
            }
        }
    }

    // Geofence / Perimeter Alerts
    fun configureGeofence(enabled: Boolean, lat: Double? = null, lng: Double? = null, radiusMeters: Int = _uiState.value.geofenceRadiusMeters) {
        val st = _uiState.value
        val targetLat = lat ?: st.userLatitude ?: st.geofenceLat
        val targetLng = lng ?: st.userLongitude ?: st.geofenceLng
        val cleanRadius = radiusMeters.coerceIn(50, 25_000)
        prefs.geofenceEnabled = enabled
        prefs.geofenceLat = targetLat
        prefs.geofenceLng = targetLng
        prefs.geofenceRadiusMeters = cleanRadius
        _uiState.update {
            it.copy(
                geofenceEnabled = enabled,
                geofenceLat = targetLat,
                geofenceLng = targetLng,
                geofenceRadiusMeters = cleanRadius,
                geofenceAlertMessage = if (!enabled) "" else it.geofenceAlertMessage
            )
        }
        triggerHaptic(35)
    }

    fun dismissGeofenceAlert() {
        _uiState.update { it.copy(geofenceAlertMessage = "") }
    }

    // Battery-Saver Duty-Cycle ("Expedition Mode")
    fun toggleExpeditionMode(enabled: Boolean? = null) {
        val next = enabled ?: !_uiState.value.expeditionModeEnabled
        prefs.expeditionModeEnabled = next
        _uiState.update { it.copy(expeditionModeEnabled = next) }
        triggerHaptic(30)
    }

    fun toggleExpeditionAutoBelow20(enabled: Boolean? = null) {
        val next = enabled ?: !_uiState.value.expeditionAutoBelow20
        prefs.expeditionAutoBelow20 = next
        _uiState.update { it.copy(expeditionAutoBelow20 = next) }
        triggerHaptic(25)
    }

    // Message Reactions (lightweight mesh reaction packets)
    fun sendReaction(packetId: String, emoji: String) {
        val st = _uiState.value
        if (packetId.isBlank() || emoji.isBlank()) return
        if (persistentChatManager.toggleReaction(packetId, emoji, st.operatorCallsign)) {
            refreshConversationsList()
        }
        val payloadJson = org.json.JSONObject().apply {
            put("targetId", packetId)
            put("emoji", emoji)
        }.toString()
        sendOmniPacket(
            com.kostadinosk.pulsemesh.service.WireMeshPacket(
                packetId = "rxn_${System.currentTimeMillis() and 0xFFFFF}",
                srcNodeId = st.localNodeId,
                srcCallsign = st.operatorCallsign,
                dstNodeId = "ALL",
                type = "REACTION",
                payload = payloadJson,
                ttl = 5,
                hops = 0
            )
        )
        triggerHaptic(20)
    }

    // Message Search, Pinned Messages & Trip Log Export
    fun togglePinMessage(threadId: String, packetId: String) {
        if (persistentChatManager.togglePin(threadId, packetId)) {
            refreshConversationsList()
            triggerHaptic(25)
        }
    }

    fun searchMessages(query: String, threadIdFilter: String? = null): List<Pair<String, MeshPacket>> {
        return persistentChatManager.searchPackets(query, threadIdFilter)
    }

    fun exportTripArchiveJson(): String {
        val st = _uiState.value
        val root = org.json.JSONObject().apply {
            put("app", "PulseMesh")
            put("version", "1.4.7")
            put("exportedAt", System.currentTimeMillis())
            put("operator", st.operatorCallsign)
            put("nodeId", st.localNodeId)
            val wpArr = org.json.JSONArray()
            st.waypoints.forEach { w ->
                wpArr.put(org.json.JSONObject().apply {
                    put("id", w.id); put("title", w.title); put("type", w.type.name)
                    put("lat", w.latitude); put("lng", w.longitude); put("ts", w.timestamp)
                })
            }
            put("waypoints", wpArr)
            val bcArr = org.json.JSONArray()
            st.breadcrumbs.forEach { b ->
                bcArr.put(org.json.JSONObject().apply {
                    put("lat", b.lat); put("lon", b.lon); put("altM", b.altM); put("ts", b.timestamp)
                })
            }
            put("breadcrumbs", bcArr)
            val chatsObj = org.json.JSONObject()
            for ((tid, list) in persistentChatManager.exportAllThreadsMap()) {
                val arr = org.json.JSONArray()
                list.forEach { p ->
                    arr.put(org.json.JSONObject().apply {
                        put("id", p.id); put("from", p.sourceCallsign); put("content", p.content)
                        put("ts", p.timestamp); put("pinned", p.isPinned)
                    })
                }
                chatsObj.put(tid, arr)
            }
            put("chats", chatsObj)
        }
        return root.toString(2)
    }

    // QR Contact & Group Instant Join (delegated to QrPairingController)
    fun buildInstantJoinQrPayload(groupId: String? = null): String =
        qrPairingController.buildInstantJoinQrPayload(_uiState.value, groupId)

    fun importInstantJoinQrPayload(rawUri: String): Pair<Boolean, String> {
        val res = qrPairingController.importInstantJoinQrPayload(_uiState.value, rawUri)
        if (res.first) triggerHaptic(50)
        return res
    }

    // Per-Chat Disappearing Burn Timers
    fun setThreadBurnTtl(threadId: String, ttlSeconds: Int) {
        prefs.setPerThreadBurnTtl(threadId, ttlSeconds)
        _uiState.update { it.copy(perThreadBurnTtlMap = prefs.getPerThreadBurnTtlMap()) }
        triggerHaptic(20)
    }

    // Decoy / Panic Mode Profile (delegated to OfflineBackupController)
    fun setDecoyPin(pin: String): Boolean {
        val (ok, hasPin) = offlineBackupController.setDecoyPin(pin)
        if (ok) {
            _uiState.update { it.copy(hasDecoyPin = hasPin, isDecoyModeActive = if (!hasPin) false else it.isDecoyModeActive) }
            if (hasPin) triggerHaptic(35)
        }
        return ok
    }

    fun verifyOrEnterDecoyMode(enteredPin: String): Boolean {
        if (!offlineBackupController.verifyDecoyPin(enteredPin)) return false
        _uiState.update { it.copy(isDecoyModeActive = true) }
        triggerHaptic(40)
        return true
    }

    fun exitDecoyMode() {
        _uiState.update { it.copy(isDecoyModeActive = false) }
        triggerHaptic(30)
    }

    /**
     * Shares active hotspot / Wi-Fi Direct credentials ONLY with authenticated, paired peers
     * over a Double-Ratchet (`PMDR3:` / `PMDR2:`) encrypted DM session. Fails closed for peers
     * without an established keypair and never broadcasts credentials in cleartext.
     */
    fun dismissVaultPassphraseUpgradePrompt() {
        _uiState.update { it.copy(showVaultPassphraseUpgradePrompt = false) }
    }

    /**
     * Upgrades an existing claimed account's vault passphrase to meet the v2.1.8 >= 12-character
     * PV3 minimum: re-encrypts the local identity key into a fresh PV3 vault, updates the relay
     * via authenticated `PUT /v1/users/:username`, and persists `vaultPassphraseV3Upgraded = true`.
     */
    fun upgradeAccountVaultPassphrase(
        newPassphrase: String,
        onResult: (Boolean, String) -> Unit
    ) { upgradeAccountVaultPassphraseImpl(newPassphrase, onResult) }

    fun resolveLocationPrivacyUpgradePrompt(selectedMode: LocationShareMode) {
        prefs.acknowledgeLocationPrivacyPrompt(selectedMode)
        _uiState.update {
            it.copy(
                locationShareMode = selectedMode,
                broadcastCoarseLocationInBle = selectedMode == LocationShareMode.COARSE,
                showLocationPrivacyUpgradePrompt = false
            )
        }
    }

    fun acknowledgeCompatibilityModeNotice(keepEnabled: Boolean) {
        prefs.compatibilityModeAdvertiseLegacy = keepEnabled
        prefs.compatibilityModeNoticeAcked = true
        _uiState.update {
            it.copy(
                compatibilityModeAdvertiseLegacy = keepEnabled,
                showCompatibilityModePrivacyNotice = false
            )
        }
        ConnectionDoctor.logEvent(
            ConnectionDoctor.Transport.BLE,
            if (keepEnabled) "COMPAT_MODE_KEPT" else "COMPAT_MODE_DISABLED_BY_USER",
            "User acknowledged 2.1.x BLE compatibility privacy notice (advertiseLegacy=$keepEnabled)"
        )
    }

    /** First-run notice for the Hybrid default. `stayHybrid = false` switches to off-grid only and clears the relay. */
    fun acknowledgeHybridDefaultNotice(stayHybrid: Boolean) {
        prefs.hybridDefaultNoticePending = false
        if (!stayHybrid) {
            toggleInternetEnabled(false)
            setUsernameRelayUrl("")
        }
        _uiState.update { it.copy(showHybridDefaultNotice = false) }
    }

    fun acknowledgeCustomRelayRemovedNotice() {
        prefs.customRelayRemovedNoticePending = false
        _uiState.update { it.copy(showCustomRelayRemovedNotice = false) }
    }

    fun acknowledgeLegacyRelayMigratedNotice(keepMigratedRelay: Boolean = true) {
        prefs.acknowledgeLegacyRelayMigrationNotice()
        if (!keepMigratedRelay) {
            setUsernameRelayUrl("")
        }
        _uiState.update { it.copy(showLegacyRelayMigratedNotice = false) }
    }

    fun setCompatibilityModeAdvertiseLegacy(enabled: Boolean) {
        prefs.compatibilityModeAdvertiseLegacy = enabled
        prefs.compatibilityModeNoticeAcked = true
        _uiState.update {
            it.copy(
                compatibilityModeAdvertiseLegacy = enabled,
                showCompatibilityModePrivacyNotice = false
            )
        }
        ConnectionDoctor.logEvent(
            ConnectionDoctor.Transport.BLE,
            if (enabled) "COMPAT_ADVERTISE_ENABLED" else "COMPAT_ADVERTISE_DISABLED",
            "2.1.x BLE compatibility advertise toggled to $enabled"
        )
    }

    fun setLegacyBleCafeReceiveEnabled(enabled: Boolean) {
        prefs.legacyBleCafeBeaconEnabled = enabled
        _uiState.update { it.copy(legacyBleCafeReceiveEnabled = enabled) }
        ConnectionDoctor.logEvent(
            ConnectionDoctor.Transport.BLE,
            if (enabled) "LEGACY_RECEIVE_ENABLED" else "LEGACY_RECEIVE_DISABLED",
            "2.1.x legacy 0xCAFE/0xCAFF receive toggled to $enabled"
        )
    }

    fun shareHotspotCredentialsWithPairedPeers(
        ssid: String,
        passphrase: String,
        hostIp: String,
        targetPeerId: String? = null
    ) : Int = shareHotspotCredentialsWithPairedPeersImpl(ssid, passphrase, hostIp, targetPeerId)

    internal fun buildWebPortalInfoJson(portalUrl: String, webClientCount: Int): org.json.JSONObject {
        val state = _uiState.value
        return org.json.JSONObject().apply {
            put("pulsemeshHost", true)
            put("version", "1.4.7")
            put("webrtcSignaling", true)
            put("bell202Acoustic", false)
            put("sslEnabled", state.webPortalStatus.sslEnabled)
            put("httpsSelfTestPassed", state.webPortalStatus.httpsSelfTestPassed)
            put("httpsPortalUrl", state.webPortalStatus.httpsPortalUrl)
            put("sharedFilesCount", state.webPortalStatus.sharedFilesCount)
            put("hostNodeId", state.localNodeId)
            put("hostCallsign", state.operatorCallsign)
            put("ssid", state.hotspotState.ssid)
            put("portalUrl", portalUrl)
            put("offGrid", !state.isInternetEnabled)
            put("peerCount", state.activePeerCount)
            put("webClientCount", webClientCount)
        }
    }

    internal fun buildWebPortalStateJson(clientNodeId: String) : org.json.JSONObject = buildWebPortalStateJsonImpl(clientNodeId)

    internal fun handleWebClientRegistration(reg: com.kostadinosk.pulsemesh.service.WebClientRegistration) {
        viewModelScope.launch(Dispatchers.Main) {
            val cleanId = reg.nodeId.trim()
            if (cleanId.isBlank()) return@launch
            val norm = normalizeId(cleanId)
            if (norm.isBlank() || norm == normalizeId(_uiState.value.localNodeId)) return@launch
            if (reg.publicKeyBase64.isNotBlank() && TacticalE2eeManager.isValidEcPublicKeyBase64(reg.publicKeyBase64)) {
                val rotated = prefs.trustAndUpdatePeerPublicKey(cleanId, reg.publicKeyBase64)
                if (rotated) {
                    securityController.resetPeerRatchetSession(cleanId)
                }
            }
            val now = System.currentTimeMillis()
            val prev = peersBackingMap[norm]
            val updated = (prev ?: MeshNode(
                id = cleanId,
                callsign = reg.callsign,
                model = "Web Portal Client",
                batteryPercent = 100,
                rssiDbm = -32,
                hopCount = 1
            )).copy(
                callsign = reg.callsign.ifBlank { prev?.callsign ?: cleanId },
                latitude = reg.lat ?: prev?.latitude ?: 0.0,
                longitude = reg.lng ?: prev?.longitude ?: 0.0,
                lastSeenMs = now,
                lastHeardAgoSec = 0,
                publicKeyBase64 = reg.publicKeyBase64.ifBlank { prev?.publicKeyBase64 ?: "" },
                transports = (prev?.transports ?: emptySet()) + "WEB PORTAL"
            )
            peersBackingMap[norm] = updated
            _uiState.update { cur ->
                val mergedNodes = buildMergedNodesList(cur.nodes)
                cur.copy(nodes = mergedNodes, activePeerCount = mergedNodes.count { !it.isSelf })
            }
            refreshConversationsList()
            flushPendingKeyExchangeDmsForPeer(cleanId)

            // Announce web peer presence to the rest of the BLE / Wi-Fi / Relay mesh
            val presencePkt = com.kostadinosk.pulsemesh.service.WireMeshPacket(
                packetId = "web_hb_${norm}_$now",
                srcNodeId = cleanId,
                srcCallsign = reg.callsign,
                dstNodeId = "BROADCAST",
                type = if (reg.lat != null && reg.lng != null) "GPS_BEACON" else "HEARTBEAT",
                payload = "PulseMesh Web Portal Client",
                ttl = 7,
                hops = 1,
                lat = reg.lat,
                lng = reg.lng,
                battery = 100,
                senderPubKey = reg.publicKeyBase64,
                timestamp = now
            )
            sendOmniPacket(presencePkt)
        }
    }

    internal fun handleWebSubmittedPacket(submitted: com.kostadinosk.pulsemesh.service.WebSubmittedPacket) { handleWebSubmittedPacketImpl(submitted) }

    fun setAppLockTimeout(timeout: AppLockTimeout) {
        prefs.appLockTimeout = timeout
        _uiState.update { it.copy(appLockTimeout = timeout) }
    }

    fun setAppLockPin(pin: String): Boolean {
        return runCatching {
            appLockManager.setAppLockPin(pin)
            _uiState.update {
                it.copy(
                    hasAppLockPin = true,
                    appLockTimeout = prefs.appLockTimeout
                )
            }
            true
        }.getOrDefault(false)
    }

    fun setBiometricUnlockEnabled(enabled: Boolean) {
        prefs.isBiometricUnlockEnabled = enabled
        if (enabled && prefs.appLockTimeout == AppLockTimeout.OFF) {
            prefs.appLockTimeout = AppLockTimeout.IMMEDIATE
        }
        _uiState.update {
            it.copy(
                isBiometricUnlockEnabled = enabled,
                appLockTimeout = prefs.appLockTimeout
            )
        }
    }

    fun clearAppLock() {
        appLockManager.clearAppLockCredentials()
        _uiState.update {
            it.copy(
                appLockTimeout = AppLockTimeout.OFF,
                isBiometricUnlockEnabled = false,
                hasAppLockPin = false
            )
        }
    }

    fun syncBackgroundRelayService(statusSummary: String = "") {
        if (!prefs.isBackgroundRelayServiceEnabled) return
        val cur = _uiState.value
        val activeVoice = cur.duplexCallState.signalingState != com.kostadinosk.pulsemesh.service.CallSignalingState.IDLE ||
            cur.isPttPressed ||
            audioService.isRecording.value
        val summary = statusSummary.ifBlank {
            if (activeVoice) "Voice Session Active (${cur.batteryPowerProfile.label})" else "BLE 0xCAFE + Wi-Fi Relay (${cur.batteryPowerProfile.label})"
        }
        com.kostadinosk.pulsemesh.service.MeshForegroundRelayService.startOrUpdate(
            context = getApplication(),
            peerCount = cur.activePeerCount,
            dtnCount = cur.pendingDtnCount,
            statusSummary = summary,
            batteryProfile = cur.batteryPowerProfile,
            activeVoiceCall = activeVoice
        )
    }

    private var batterySaverAutoActive = false
    private var batterySaverRestoreProfile = BatteryPowerProfile.BALANCED

    /** Auto low power: Expedition at or below 20% when not charging; restores the previous profile after. */
    private fun applyBatterySaver(batteryPercent: Int) {
        val cur = _uiState.value
        val action = com.kostadinosk.pulsemesh.util.BatterySaverPolicy.decide(
            enabled = cur.expeditionAutoBelow20,
            batteryPercent = batteryPercent,
            charging = HardwareDetector.isCharging(getApplication()),
            currentProfile = cur.batteryPowerProfile,
            autoActive = batterySaverAutoActive,
            restoreProfile = batterySaverRestoreProfile
        )
        when (action) {
            is com.kostadinosk.pulsemesh.util.BatterySaverPolicy.Action.Enter -> {
                batterySaverRestoreProfile = action.previous
                setBatteryPowerProfile(BatteryPowerProfile.EXPEDITION, auto = true)
                batterySaverAutoActive = true
                showBatterySaverToast("Battery at $batteryPercent%: low power mode on (slower scanning)")
            }
            is com.kostadinosk.pulsemesh.util.BatterySaverPolicy.Action.Restore -> {
                batterySaverAutoActive = false
                setBatteryPowerProfile(action.profile, auto = true)
                showBatterySaverToast("Low power mode off: back to ${action.profile.label}")
            }
            com.kostadinosk.pulsemesh.util.BatterySaverPolicy.Action.None -> Unit
        }
    }

    private fun showBatterySaverToast(message: String) {
        runCatching { android.widget.Toast.makeText(getApplication(), message, android.widget.Toast.LENGTH_LONG).show() }
    }

    fun setBatteryPowerProfile(profile: BatteryPowerProfile, auto: Boolean = false) {
        // A manual change ends auto low power so the user's choice is respected.
        // Automatic switches are in-memory only, so a killed app never stays stuck in low power.
        if (!auto) { batterySaverAutoActive = false; prefs.batteryPowerProfile = profile }
        _uiState.update { it.copy(batteryPowerProfile = profile) }
        syncBackgroundRelayService()
        triggerHaptic(30)
    }

    fun setShowTacticalHud(enabled: Boolean) {
        prefs.showTacticalHud = enabled
        _uiState.update { it.copy(showTacticalHud = enabled, isSimpleMode = !enabled) }
        triggerHaptic(25)
    }

    fun startReplyTo(packet: MeshPacket) {
        _uiState.update { it.copy(replyingToPacket = packet, editingPacket = null) }
    }

    fun clearReply() {
        _uiState.update { it.copy(replyingToPacket = null) }
    }

    fun startEditPacket(packet: MeshPacket) {
        if (packet.isIncoming || packet.isUnsent) return
        _uiState.update { it.copy(editingPacket = packet, replyingToPacket = null) }
    }

    fun clearEditPacket() {
        _uiState.update { it.copy(editingPacket = null) }
    }

    fun sendEditedMessage(threadId: String, targetPacketId: String, newText: String) {
        val clean = newText.trim()
        if (clean.isEmpty()) return
        val editedAt = System.currentTimeMillis()
        if (chatController.applyEdit(threadId, targetPacketId, clean, editedAt)) {
            _uiState.update { cur ->
                cur.copy(
                    editingPacket = null,
                    activeThreadPackets = cur.activeThreadPackets.map {
                        if (it.id == targetPacketId) it.copy(content = clean, editedAtMs = editedAt) else it
                    }
                )
            }
            refreshConversationsList()
            val payload = chatController.encodeEditPayload(targetPacketId, threadId, clean, editedAt)
            val dest = if (threadId.startsWith("dm_")) threadId.removePrefix("dm_") else "ALL"
            sendMeshPacket(
                com.kostadinosk.pulsemesh.service.WireMeshPacket(
                    packetId = "edit_${targetPacketId}_${editedAt and 0xFFFF}",
                    srcNodeId = _uiState.value.localNodeId,
                    srcCallsign = _uiState.value.operatorCallsign,
                    dstNodeId = dest,
                    type = ChatController.TYPE_MSG_EDIT,
                    payload = payload
                )
            )
        }
    }

    fun unsendMessage(packetId: String) {
        val tid = _uiState.value.selectedThreadId ?: ""
        if (chatController.applyUnsend(packetId)) {
            _uiState.update { cur ->
                cur.copy(
                    activeThreadPackets = cur.activeThreadPackets.map {
                        if (it.id == packetId) it.copy(isUnsent = true, content = "[Message unsent]") else it
                    }
                )
            }
            refreshConversationsList()
            val dest = if (tid.startsWith("dm_")) tid.removePrefix("dm_") else "ALL"
            sendMeshPacket(
                com.kostadinosk.pulsemesh.service.WireMeshPacket(
                    packetId = "unsend_${packetId}_${System.currentTimeMillis() and 0xFFFF}",
                    srcNodeId = _uiState.value.localNodeId,
                    srcCallsign = _uiState.value.operatorCallsign,
                    dstNodeId = dest,
                    type = ChatController.TYPE_MSG_UNSEND,
                    payload = packetId
                )
            )
        }
    }

    fun sendTypingStatus(threadId: String, isTyping: Boolean) {
        val dest = if (threadId.startsWith("dm_")) threadId.removePrefix("dm_") else "ALL"
        sendMeshPacket(
            com.kostadinosk.pulsemesh.service.WireMeshPacket(
                packetId = "typ_${System.currentTimeMillis() and 0xFFFF}",
                srcNodeId = _uiState.value.localNodeId,
                srcCallsign = _uiState.value.operatorCallsign,
                dstNodeId = dest,
                type = if (isTyping) ChatController.TYPE_TYPING_START else ChatController.TYPE_TYPING_STOP,
                payload = threadId,
                ttl = 1
            )
        )
    }

    fun sendReadReceipt(threadId: String, packetId: String) {
        if (packetId.isBlank()) return
        val dest = if (threadId.startsWith("dm_")) threadId.removePrefix("dm_") else "ALL"
        val payload = chatController.encodeReadReceiptPayload(packetId, threadId)
        sendMeshPacket(
            com.kostadinosk.pulsemesh.service.WireMeshPacket(
                packetId = "read_${packetId}_${System.currentTimeMillis() and 0xFFFF}",
                srcNodeId = _uiState.value.localNodeId,
                srcCallsign = _uiState.value.operatorCallsign,
                dstNodeId = dest,
                type = ChatController.TYPE_MSG_READ,
                payload = payload
            )
        )
    }

    fun searchActiveThread(query: String) {
        val tid = _uiState.value.selectedThreadId
        val matches = if (query.isBlank()) emptyList() else chatController.searchThread(query, tid).map { it.second }
        _uiState.update { it.copy(inChatSearchQuery = query, inChatSearchResults = matches) }
    }

    fun sendFileAttachment(threadId: String, fileName: String, mimeType: String, rawBytes: ByteArray) {
        if (rawBytes.isEmpty()) return
        val tid = "ft_${System.currentTimeMillis()}_${(1000..9999).random()}"
        val dest = when {
            threadId.startsWith("dm_") -> threadId.removePrefix("dm_")
            threadId.startsWith("group_") -> threadId.removePrefix("group_")
            else -> "ALL"
        }
        val isHighSpeed = autoHotspotNegotiator.hasHighSpeedLink() || _uiState.value.isInternetEnabled
        val effectiveBytes = if (mimeType.startsWith("image/", ignoreCase = true)) {
            chunkedFileTransferManager.prepareAdaptivePhotoBytes(rawBytes, isHighSpeedLink = isHighSpeed)
        } else {
            rawBytes
        }
        val st = _uiState.value
        val chunkSize = if (isHighSpeed) ChunkedFileTransferManager.CHUNK_SIZE_BYTES else 2048
        val wirePackets = chunkedFileTransferManager.startOutboundTransfer(
            transferId = tid,
            threadId = threadId,
            targetNodeId = dest,
            fileName = fileName,
            mimeType = mimeType,
            rawBytes = effectiveBytes,
            chunkSize = chunkSize
        )
        val blobPath = chunkedFileTransferManager.transfers.value[tid]?.blobPath.orEmpty()
        val msgPkt = MeshPacket(
            id = tid,
            sourceId = st.localNodeId,
            destId = dest,
            sourceCallsign = st.operatorCallsign,
            type = PacketType.TEXT,
            content = "[[PM_FILE]]:$fileName (${effectiveBytes.size}B)",
            hops = 0,
            transport = if (isHighSpeed) "Wi-Fi Direct / Hybrid" else "BLE Mesh",
            rawHexBadge = "[$tid | FILE ${effectiveBytes.size}B]",
            isIncoming = false,
            attachmentPath = blobPath,
            attachmentMime = mimeType,
            attachmentName = fileName,
            attachmentSizeBytes = effectiveBytes.size.toLong()
        )
        persistentChatManager.savePacket(threadId, msgPkt)
        if (_uiState.value.selectedThreadId == threadId) {
            _uiState.update { it.copy(activeThreadPackets = persistentChatManager.getPacketsForThread(threadId)) }
        }
        refreshConversationsList()
        viewModelScope.launch(Dispatchers.IO) {
            for (pkt in wirePackets) {
                sendMeshPacket(
                    pkt.copy(
                        srcNodeId = st.localNodeId,
                        srcCallsign = st.operatorCallsign
                    )
                )
                delay(if (isHighSpeed) 12L else 75L)
            }
        }
    }

    fun sendVoiceNoteBytes(threadId: String, encodedAudioBytes: ByteArray, durationMs: Long) {
        if (encodedAudioBytes.isEmpty()) return
        val waveform = com.kostadinosk.pulsemesh.voice.VoiceNoteEngine.computeWaveformFromBytes(encodedAudioBytes)
        val payload = com.kostadinosk.pulsemesh.voice.VoiceNoteEngine.buildPayload(
            codec = "ADPCM8K",
            durationMs = durationMs.coerceAtLeast(400L),
            waveformBars = waveform,
            audioBytes = encodedAudioBytes
        )
        sendMessageInThread(threadId, payload)
    }

    fun startChatVoiceNoteRecording() {
        val preferM4a = _uiState.value.isInternetEnabled || autoHotspotNegotiator.hasHighSpeedLink()
        voiceNoteEngine.startRecording(preferM4a = preferM4a)
        triggerHaptic(30)
    }

    fun lockChatVoiceNoteRecording() {
        voiceNoteEngine.lockRecording()
        triggerHaptic(25)
    }

    fun cancelChatVoiceNoteRecording() {
        voiceNoteEngine.cancelRecording()
        triggerHaptic(20)
    }

    fun finishAndSendChatVoiceNote(threadId: String) {
        viewModelScope.launch {
            val recorded = voiceNoteEngine.stopAndFinishRecording()
            if (recorded != null) {
                sendMessageInThread(threadId, recorded.payload)
            }
        }
    }

    fun togglePlayVoiceNote(packetId: String, content: String, speed: Float = _uiState.value.voiceNotePlaybackState.speed) {
        val preferredDev = audioRouteManager.resolvePreferredOutputDevice(audioRouteManager.activeRoute.value)
        voiceNoteEngine.togglePlayOrPause(
            packetId = packetId,
            content = content,
            speed = speed,
            preferredOutputDevice = preferredDev
        )
    }

    fun seekVoiceNote(packetId: String, fraction: Float) {
        voiceNoteEngine.seekTo(packetId, fraction)
    }

    fun setVoiceNoteSpeed(speed: Float) {
        voiceNoteEngine.setPlaybackSpeed(speed)
    }

    fun addGroupMember(groupId: String, memberNodeId: String) {
        val grp = _uiState.value.meshGroups.find { it.groupId == groupId } ?: return
        val updated = groupController.addMemberAndRotateKey(grp, memberNodeId)
        _uiState.update { cur ->
            cur.copy(meshGroups = cur.meshGroups.filterNot { it.groupId == groupId } + updated)
        }
    }

    fun removeGroupMember(groupId: String, memberNodeId: String) {
        val grp = _uiState.value.meshGroups.find { it.groupId == groupId } ?: return
        val updated = groupController.removeMemberAndRotateKey(grp, memberNodeId)
        _uiState.update { cur ->
            cur.copy(meshGroups = cur.meshGroups.filterNot { it.groupId == groupId } + updated)
        }
    }

    fun toggleGroupAdmin(groupId: String, memberNodeId: String) {
        val grp = _uiState.value.meshGroups.find { it.groupId == groupId } ?: return
        val updated = groupController.toggleAdminRole(grp, memberNodeId)
        _uiState.update { cur ->
            cur.copy(meshGroups = cur.meshGroups.filterNot { it.groupId == groupId } + updated)
        }
    }

    fun buildGroupInviteQr(groupId: String): String {
        val grp = _uiState.value.meshGroups.find { it.groupId == groupId } ?: return ""
        return groupController.buildGroupInviteQrPayload(grp)
    }

    fun rotateGroupKeyById(groupId: String) {
        val grp = _uiState.value.meshGroups.find { it.groupId == groupId } ?: return
        val updated = groupController.rotateGroupKey(grp)
        _uiState.update { cur ->
            cur.copy(meshGroups = cur.meshGroups.filterNot { it.groupId == groupId } + updated)
        }
    }

    fun pauseFileTransfer(transferId: String) {
        chunkedFileTransferManager.pauseTransfer(transferId)
        _uiState.update { it.copy(fileTransfers = chunkedFileTransferManager.transfers.value) }
    }

    fun resumeFileTransfer(transferId: String) {
        val missing = chunkedFileTransferManager.buildResumeMissingChunks(transferId)
        _uiState.update { it.copy(fileTransfers = chunkedFileTransferManager.transfers.value) }
        for (pkt in missing) {
            sendMeshPacket(pkt)
        }
    }

    internal fun requestPeerPublicKey(peerNodeId: String) {
        val st = _uiState.value
        val reqPkt = com.kostadinosk.pulsemesh.service.WireMeshPacket(
            packetId = "kreq_${st.localNodeId}_${System.currentTimeMillis() and 0xFFFFF}",
            srcNodeId = st.localNodeId,
            srcCallsign = st.operatorCallsign,
            dstNodeId = peerNodeId.ifBlank { "ALL" },
            type = "KEY_REQ",
            payload = prefs.ecPublicKey,
            ttl = 4,
            hops = 0,
            senderPubKey = prefs.ecPublicKey,
            srcUsername = st.claimedUsername
        )
        sendOmniPacket(reqPkt)
    }

    fun encryptDmWithRatchetOrEcdh(
        peerNodeId: String,
        peerPublicKeyBase64: String,
        plaintext: String
    ): String? = securityController.encryptDm(peerNodeId, peerPublicKeyBase64, plaintext)

    fun decryptDmWithRatchetOrEcdh(
        peerNodeId: String,
        peerPublicKeyBase64: String,
        payload: String,
        fallbackSenderPubKeyBase64: String = ""
    ): String = securityController.decryptDm(peerNodeId, peerPublicKeyBase64, payload, fallbackSenderPubKeyBase64)

    fun sendImSafeCheckIn() {
        val st = _uiState.value
        val gpsPart = if (st.userLatitude != null && st.userLongitude != null && (st.userLatitude != 0.0 || st.userLongitude != 0.0)) {
            "GPS %.5f, %.5f".format(st.userLatitude, st.userLongitude)
        } else {
            "GPS pending"
        }
        val msg = "[CHECK-IN: I AM SAFE] ${st.operatorCallsign} • $gpsPart • Battery ${st.realBatteryPercent}%"
        if (st.isSosActive) {
            toggleSosBeacon()
        }
        emergencyToolkit.stopTorchMorse()
        emergencyToolkit.stopSiren()
        sendMessageInThread("channel_primary", msg)
        triggerHaptic(50)
    }

    fun computePeerSafetyNumber(peerNodeId: String): String =
        offlineBackupController.computePeerSafetyNumber(_uiState.value, peerNodeId)

    fun exportEncryptedBackupEnvelope(passphrase: String): Result<String> {
        return offlineBackupController.exportEncryptedBackupEnvelope(_uiState.value, passphrase)
            .onSuccess { env ->
                _uiState.update { it.copy(backupStatusMessage = "Encrypted .pmbackup ready (${env.length} chars, AES-256-GCM).") }
            }
            .onFailure { err ->
                _uiState.update { it.copy(backupStatusMessage = "Backup export failed: ${err.message}") }
            }
    }

    fun importEncryptedBackupEnvelope(envelope: String, passphrase: String): Result<String> {
        val previousNodeId = _uiState.value.localNodeId.ifBlank { prefs.nodeId }
        return offlineBackupController.importEncryptedBackupPayload(envelope, passphrase)
            .map {
                val prevNorm = normalizeId(previousNodeId)
                val newNorm = normalizeId(prefs.nodeId)
                val activeSpk = prefs.getActiveSignedPreKey()
                _uiState.update { cur ->
                    val updatedNodes = cur.nodes
                        .filterNot { !it.isSelf && prevNorm.isNotBlank() && prevNorm != newNorm && normalizeId(it.id) == prevNorm }
                        .map { n ->
                            if (n.isSelf) n.copy(id = prefs.nodeId, callsign = "${prefs.operatorCallsign} (Self)") else n
                        }
                    cur.copy(
                        operatorCallsign = prefs.operatorCallsign,
                        localNodeId = prefs.nodeId,
                        claimedUsername = prefs.claimedUsername,
                        ecPublicKey = prefs.ecPublicKey,
                        ecFingerprint = prefs.fingerprint,
                        signedPreKeyId = activeSpk?.spkId.orEmpty(),
                        signedPreKeyPublicKey = activeSpk?.publicKeyBase64.orEmpty(),
                        signedPreKeySignature = activeSpk?.signatureBase64.orEmpty(),
                        iceNotes = prefs.iceNotes,
                        iceMedicalInfo = prefs.iceNotes,
                        meshChannel = prefs.meshChannel,
                        nodes = updatedNodes,
                        activePeerCount = updatedNodes.count { !it.isSelf },
                        backupStatusMessage = "Restored identity ${prefs.operatorCallsign} (${prefs.nodeId}) from .pmbackup."
                    )
                }
                transitionLocalNodeIdentity(previousNodeId, prefs.nodeId, prefs.operatorCallsign)
                "Restored ${prefs.operatorCallsign} (${prefs.nodeId})"
            }
            .onFailure { err ->
                _uiState.update { it.copy(backupStatusMessage = "Backup import failed: ${err.message}") }
            }
    }

    override fun onCleared() {
        super.onCleared()
        pulseMeshWebServer.stop()
        internetNetworkCallback?.let { cb ->
            runCatching {
                val cm = getApplication<Application>().getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                cm?.unregisterNetworkCallback(cb)
            }
        }
        internetNetworkCallback = null
        callTimerJob?.cancel()
        telemetryTickJob?.cancel()
        simAnimJob?.cancel()
        acceptSignalRetryJob?.cancel()
        deadManSwitchJob?.cancel()
        runCatching { statusTts?.stop(); statusTts?.shutdown() }
        statusTts = null
        emergencyToolkit.release()
        cotBridge?.stop()
        loraBridge.disconnect()
        audioService.release()
        tacticalCallService.release()
        gpsService.stopWatchingLocation()
        offGridBleEngine.stop()
        autoHotspotNegotiator.release()
        meshNetworkService.stop()
        hotspotManager.stopLocalHotspot()
        bleRadioService.stopLiveTx()
        bleRadioService.stopRawRxSniffer()
        sensorService.stop()
        voiceTransportEngine.stopCall()
        voiceNoteEngine.release()
        conferenceAudioMixer.clear()
        audioRouteManager.clearCallAudioMode()
        audioRouteManager.release()
    }
}
