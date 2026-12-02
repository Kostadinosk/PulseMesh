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
        if (p.migrateLegacyCloudflareRelayIfNeeded()) {
            ConnectionDoctor.logEvent(
                ConnectionDoctor.Transport.RELAY,
                "RELAY_MIGRATED_FROM_2_1",
                "Migrated existing 2.1.x user to explicit Cloudflare blind relay endpoint"
            )
        }
    }
    val appLockManager = AppLockManager(prefs)

    private val detectedHw = HardwareDetector.detectHardware(application)
    private val initialSelectedProfile = HardwareDetector.resolveAutoMatchedProfile(detectedHw)
    private val initialMismatch = HardwareDetector.evaluateMismatch(detectedHw, initialSelectedProfile)

    private val _uiState = MutableStateFlow(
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
    private var appInForeground: Boolean = true
    @Volatile
    private var isSyncingUsernameHold: Boolean = false
    private var backupSyncJob: Job? = null
    private var internetNetworkCallback: ConnectivityManager.NetworkCallback? = null
    private val audioFrameSeqCounter = java.util.concurrent.atomic.AtomicInteger(0)
    private val relayRateMap = java.util.concurrent.ConcurrentHashMap<String, MutableList<Long>>()
    @Volatile
    private var lastKeyAnnounceBroadcastMs: Long = 0L

    // Thread-safe backing map for discovered peers; UI state updates are throttled to at most once per 1,500ms
    // (or immediately when a brand-new peer is discovered or call/chat state changes).
    val peersBackingMap = java.util.concurrent.ConcurrentHashMap<String, MeshNode>()
    @Volatile
    private var lastPeerUiSnapshotMs: Long = 0L

    // Tracks peers that have already received their one-time DTN outbox flush on discovery
    val dtnFlushedPeers: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    // Tracks delivery ACKs for outgoing CHAT and E2EE_DM messages (packetId -> acked)
    val pendingChatAcks = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
    private val lastDuplicateAckSentMs = java.util.concurrent.ConcurrentHashMap<String, Long>()
    val linkCostRouter = com.kostadinosk.pulsemesh.service.LinkCostRouter()
    val floodController = com.kostadinosk.pulsemesh.service.MeshFloodController()
    private val pendingAckFailoverJobs = java.util.concurrent.ConcurrentHashMap<String, Job>()
    private val packetPrimaryTierMap = java.util.concurrent.ConcurrentHashMap<String, com.kostadinosk.pulsemesh.service.LinkCostRouter.TransportTier>()
    @Volatile
    private var updateBannerDismissedVersion: String = ""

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
    private val unreadCountsByThread = java.util.concurrent.ConcurrentHashMap<String, Int>()
    val bleRadioService = LiveBleRadioService(application, viewModelScope)
    val gpsService = com.kostadinosk.pulsemesh.service.RealGpsLocationService(application)
    val sensorService = com.kostadinosk.pulsemesh.service.TacticalSensorService(application)
    @Volatile
    private var rootRadioBoostApplied = false

    val hotspotManager = com.kostadinosk.pulsemesh.util.LocalHotspotManager(application)
    @Volatile
    private var manualWebPortalPinned: Boolean = false
    @Volatile
    private var hotspotWebPortalRequested: Boolean = false
    private val webVoiceSeqCounter = java.util.concurrent.atomic.AtomicInteger(0)
    @Volatile
    private var latestWebVoiceFrame: Triple<Int, Pair<String, String>, String>? = null
    private val lastGatewayHeartbeatBridgeMs = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val lastGatewayTileRequestMs = java.util.concurrent.ConcurrentHashMap<String, Long>()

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
        getLocationShareMode = { _uiState.value.locationShareMode }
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

    private var cotBridge: com.kostadinosk.pulsemesh.map.AtakCotUdpBridge? = null
    private var lastNfcIdentityKey: String = ""

    private var ringSignalRepeatJob: Job? = null
    private var acceptSignalRetryJob: Job? = null
    private var speakingBannerClearJob: Job? = null

    @Volatile
    private var callAcceptConfirmedByPeer: Boolean = false

    @Volatile
    private var lastCallAcceptAckSentMs: Long = 0L

    @Volatile
    private var lastCallEndedMs: Long = 0L

    @Volatile
    private var lastEndedPeerNormId: String? = null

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

    private fun hasValidatedOsInternet(): Boolean {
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

    private var callTimerJob: Job? = null
    private var telemetryTickJob: Job? = null
    private var simAnimJob: Job? = null
    private var autoCheckInJob: Job? = null
    private var deadManSwitchJob: Job? = null
    @Volatile
    private var lastStormAlertBroadcastMs: Long = 0L
    private var statusTts: android.speech.tts.TextToSpeech? = null
    @Volatile
    private var statusTtsReady: Boolean = false

    private val vibrator: Vibrator? by lazy {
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

    private fun buildMergedNodesList(currentSelfNodes: List<MeshNode>): List<MeshNode> {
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

    private fun updatePeerIpAddress(peerNodeId: String, ipAddress: String) {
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
    ) {
        val normSrc = normalizeId(peerNodeId)
        val normSelf = normalizeId(_uiState.value.localNodeId)
        if (normSrc.isBlank() || normSrc == normSelf) return
        if (isPeerNodeRetired(normSrc, nowMs)) return
        if (callsign.isNotBlank() && isBlockedFakeCallsign(callsign)) return

        val canonicalSrcId = "0x$normSrc"
        val current = _uiState.value
        val existingPeer = peersBackingMap[normSrc] ?: current.nodes.find { !it.isSelf && normalizeId(it.id) == normSrc }
        val isBrandNewPeer = existingPeer == null

        val resolvedCallsign = callsign.trim().takeIf { it.isNotBlank() && !isBlockedFakeCallsign(it) }
            ?: existingPeer?.callsign?.takeIf { !isBlockedFakeCallsign(it) }
            ?: "Node-$normSrc"

        val peerLat = lat?.takeIf { it != 0.0 } ?: existingPeer?.latitude ?: 0.0
        val peerLng = lng?.takeIf { it != 0.0 } ?: existingPeer?.longitude ?: 0.0
        val distance = if (current.userLatitude != null && current.userLongitude != null && peerLat != 0.0 && peerLng != 0.0) {
            com.kostadinosk.pulsemesh.service.LiveMeshNetworkService.calculateDistanceMeters(
                current.userLatitude, current.userLongitude, peerLat, peerLng
            )
        } else existingPeer?.distanceMeters

        val mergedTransports = (existingPeer?.transports ?: emptySet()) +
            listOfNotNull(sourceTransport.takeIf { it.isNotBlank() })

        val resolvedBlePhy = if (sourceTransport == "BLE CODED" || sourceTransport == "BLE 1M") {
            sourceTransport
        } else {
            existingPeer?.lastBlePhy ?: "BLE 1M"
        }

        if (prefs.isPeerKeyChanged(canonicalSrcId)) {
            prefs.acceptChangedPeerPublicKey(canonicalSrcId)
            securityController.resetPeerRatchetSession(canonicalSrcId)
        }
        val storedPeerKey = existingPeer?.publicKeyBase64?.ifBlank { null }
            ?: prefs.getPeerPublicKey(canonicalSrcId).orEmpty()
        val storedSafetyFp = if (storedPeerKey.isNotBlank()) {
            TacticalE2eeManager.computePairwiseSafetyFingerprint(prefs.ecPublicKey, storedPeerKey)
        } else {
            existingPeer?.safetyFingerprint.orEmpty()
        }
        val storedKeyWarning = false

        val resolvedHopCount = when {
            hopCount != null -> {
                val cleanHop = hopCount.coerceIn(1, 7)
                // If we recently heard this peer directly (1 hop within 15s), prefer the shorter hop count
                if (existingPeer != null &&
                    existingPeer.hopCount < cleanHop &&
                    (nowMs - existingPeer.lastSeenMs) < 15_000L
                ) {
                    existingPeer.hopCount
                } else {
                    cleanHop
                }
            }
            else -> existingPeer?.hopCount ?: 1
        }

        val updatedPeer = MeshNode(
            id = existingPeer?.id ?: canonicalSrcId,
            callsign = resolvedCallsign,
            model = existingPeer?.model ?: "Discovered Mesh Peer",
            latitude = peerLat,
            longitude = peerLng,
            altitudeM = altitude ?: existingPeer?.altitudeM ?: 100.0,
            speedKmh = 0.0,
            batteryPercent = battery ?: existingPeer?.batteryPercent ?: 85,
            rssiDbm = if (rssiDbm != 0) rssiDbm else (existingPeer?.rssiDbm ?: -55),
            snrDb = existingPeer?.snrDb ?: 14.0,
            hopCount = resolvedHopCount,
            lastHeardAgoSec = 0,
            lastSeenMs = nowMs,
            isSelf = false,
            isGateway = isGateway || (existingPeer?.isGateway == true),
            distanceMeters = distance,
            ipAddress = ipAddress.ifBlank { existingPeer?.ipAddress.orEmpty() },
            isHotspotHost = isHotspotHost || (existingPeer?.isHotspotHost == true),
            hotspotSsid = existingPeer?.hotspotSsid.orEmpty(),
            hotspotPass = existingPeer?.hotspotPass.orEmpty(),
            lastBlePhy = resolvedBlePhy,
            transports = mergedTransports,
            publicKeyBase64 = storedPeerKey,
            safetyFingerprint = storedSafetyFp,
            isKeyChangedWarning = storedKeyWarning
        )

        // Retire any stale pre-login default host/node entry from the same physical device
        // (e.g. same P2P Group Owner IP 192.168.49.1 / 192.168.43.1 when hosting, or same E2EE public key)
        if (storedPeerKey.isNotBlank() || (updatedPeer.isHotspotHost && (updatedPeer.ipAddress == "192.168.49.1" || updatedPeer.ipAddress == "192.168.43.1"))) {
            val duplicateKeys = peersBackingMap.entries
                .filter { (k, v) ->
                    k != normSrc && (
                        (storedPeerKey.isNotBlank() && v.publicKeyBase64 == storedPeerKey) ||
                            (updatedPeer.isHotspotHost && v.isHotspotHost && updatedPeer.ipAddress.isNotBlank() && v.ipAddress == updatedPeer.ipAddress)
                        )
                }
                .map { it.key }
            for (dupNorm in duplicateKeys) {
                peersBackingMap.remove(dupNorm)
                autoHotspotNegotiator.removeReplacedPeer("0x$dupNorm", canonicalSrcId)
                offGridBleEngine.peerIsHotspotHost.remove("0x$dupNorm")
            }
        }
        peersBackingMap[normSrc] = updatedPeer

        val isIdentityOrIpUpgrade = existingPeer != null && (
            (existingPeer.callsign.startsWith("Node-") && !resolvedCallsign.startsWith("Node-")) ||
            (existingPeer.ipAddress.isBlank() && updatedPeer.ipAddress.isNotBlank())
        )
        val shouldPushUi = isBrandNewPeer ||
            isIdentityOrIpUpgrade ||
            forceImmediateUiUpdate ||
            (nowMs - lastPeerUiSnapshotMs >= PEER_UI_THROTTLE_MS)

        if (shouldPushUi) {
            lastPeerUiSnapshotMs = nowMs
            _uiState.update { stateSnap ->
                val mergedNodes = buildMergedNodesList(stateSnap.nodes)
                stateSnap.copy(
                    nodes = mergedNodes,
                    activePeerCount = mergedNodes.count { !it.isSelf }
                )
            }
            refreshConversationsList()
        }
    }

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

    private fun initializeNodes() {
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

    private fun initializeWaypoints() {
        _uiState.update { it.copy(waypoints = emptyList()) }
    }

    private fun initializePackets() {
        refreshConversationsList()
    }

    private fun startTelemetrySimulation() {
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
    ) {
        val previousNodeId = _uiState.value.localNodeId.ifBlank { prefs.nodeId }
        val enableInternet = internetBridge || !pureOffGrid
        val effectivePureOffGrid = !enableInternet

        prefs.operatorCallsign = callsign
        prefs.nodeId = nodeId
        prefs.selectedProfileId = profile.id
        prefs.deviceProfileName = profile.modelName
        prefs.isPureOffGrid = effectivePureOffGrid
        prefs.internetGatewayBridgeEnabled = enableInternet
        prefs.isInternetEnabled = enableInternet
        prefs.isFirstLaunchCompleted = true

        com.kostadinosk.pulsemesh.util.OfflineRegionDownloader.isInternetEnabled = enableInternet
        if (!enableInternet) {
            com.kostadinosk.pulsemesh.util.OfflineRegionDownloader.cancelDownload()
        }

        if (!TacticalE2eeManager.isValidEcPublicKeyBase64(prefs.ecPublicKey) ||
            !TacticalE2eeManager.isValidEcPrivateKeyBase64(prefs.ecPrivateKey)
        ) {
            val keyPair = TacticalE2eeManager.generateKeyPair(callsign)
            prefs.ecPublicKey = keyPair.publicKeyBase64
            prefs.ecPrivateKey = keyPair.privateKeyBase64
            prefs.fingerprint = keyPair.fingerprint
        }
        val activePub = prefs.ecPublicKey
        val activeFp = prefs.fingerprint.ifBlank { TacticalE2eeManager.deriveFingerprint(activePub) }

        val hw = _uiState.value.detectedHardware ?: HardwareDetector.detectHardware(getApplication())
        val mismatch = HardwareDetector.evaluateMismatch(hw, profile)

        _uiState.update { current ->
            val updatedNodes = current.nodes.map { node ->
                if (node.isSelf) {
                    node.copy(
                        id = nodeId,
                        callsign = "$callsign (Self)",
                        model = profile.modelName
                    )
                } else {
                    node
                }
            }

            current.copy(
                localNodeId = nodeId,
                operatorCallsign = callsign,
                selectedPhoneProfile = profile,
                localDeviceModel = profile.modelName,
                isPureOffGrid = effectivePureOffGrid,
                internetGatewayBridgeEnabled = enableInternet,
                isInternetEnabled = enableInternet,
                isPureOffGridTransport = effectivePureOffGrid,
                ecFingerprint = activeFp,
                ecPublicKey = activePub,
                hardwareMismatchReport = mismatch,
                nodes = updatedNodes,
                showSetupWizard = false,
                showMismatchWarningDialog = false
            )
        }
        meshNetworkService.refreshInternetState()
        transitionLocalNodeIdentity(previousNodeId, nodeId, callsign)
        if (enableInternet) {
            checkForAppUpdateOnStartup()
        }
        triggerHaptic(60)
    }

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

    fun dropWaypoint(title: String, type: WaypointType, lat: Double, lon: Double) {
        val state = _uiState.value
        val wpId = "WP-${Random.nextInt(10, 99)}"
        val now = System.currentTimeMillis()
        val hexPayload = "0x${Random.nextLong(0x10000000000000L, 0xFFFFFFFFFFFFFFL).toString(16).uppercase()}"
        val cleanTitle = title.trim().ifBlank { type.label }
        val newWp = TacticalWaypoint(
            id = wpId,
            title = cleanTitle,
            type = type,
            latitude = lat,
            longitude = lon,
            creatorCallsign = "${state.operatorCallsign} (Self)",
            timestamp = now,
            payloadHex = hexPayload
        )

        val pktId = "PKT#${Random.nextInt(400, 899)}"
        val (outTransport, outRssi) = resolveActiveOutboundTransportAndRssi(null)
        val badge = "[$pktId | ${state.localNodeId}->ALL | Hops: 0/7 | WAYPOINT | $outTransport]"
        val packet = MeshPacket(
            id = pktId,
            sourceId = state.localNodeId,
            destId = "ALL",
            sourceCallsign = "${state.operatorCallsign} (Self)",
            type = PacketType.WAYPOINT,
            content = "WAYPOINT BROADCAST: ${newWp.title} (${newWp.type.label}) @ ${String.format("%.4f", lat)}°N, ${String.format("%.4f", lon)}°E",
            hops = 0,
            rssiDbm = outRssi,
            transport = outTransport,
            rawHexBadge = badge,
            isIncoming = false,
            waypointData = newWp
        )

        _uiState.update {
            it.copy(
                waypoints = it.waypoints + newWp,
                packets = listOf(packet) + it.packets
            )
        }

        val wpJson = org.json.JSONObject().apply {
            put("id", wpId)
            put("title", cleanTitle)
            put("type", type.name)
            put("lat", lat)
            put("lon", lon)
            put("creator", state.operatorCallsign)
            put("ts", now)
        }.toString()

        val wirePacket = com.kostadinosk.pulsemesh.service.WireMeshPacket(
            packetId = "wp_${wpId}_$now",
            srcNodeId = state.localNodeId,
            srcCallsign = state.operatorCallsign,
            dstNodeId = "ALL",
            type = "WAYPOINT",
            payload = wpJson,
            ttl = 7,
            hops = 0,
            lat = lat,
            lng = lon,
            altitude = state.barometricAltitudeMeters,
            battery = state.realBatteryPercent,
            timestamp = now
        )
        sendOmniPacket(wirePacket)
        if (state.isCotBridgeEnabled) {
            cotBridge?.sendCotXml(com.kostadinosk.pulsemesh.map.AtakCotInterop.encodeWaypointToCotXml(newWp))
        }
        triggerHaptic(60)
    }

    fun toggleSosBeacon() {
        val nowActive = !_uiState.value.isSosActive
        _uiState.update { it.copy(isSosActive = nowActive, incomingSosAlert = if (!nowActive) "" else it.incomingSosAlert) }
        triggerHaptic(if (nowActive) 320 else 60)
        if (nowActive) {
            audioService.playSosAlarmPulse()
        }

        val state = _uiState.value
        val now = System.currentTimeMillis()
        val (outTransport, outRssi) = resolveActiveOutboundTransportAndRssi(null)
        val hasGps = state.userLatitude != null && state.userLongitude != null
        val coordLabel = if (hasGps) {
            String.format(java.util.Locale.US, "%.4f°, %.4f°", state.userLatitude, state.userLongitude)
        } else {
            "NO GPS LOCK"
        }

        if (nowActive) {
            val pktId = "PKT#SOS_${now and 0xFFFF}"
            val iceParts = buildList {
                if (state.iceBloodType.isNotBlank()) add("Blood: ${state.iceBloodType}")
                if (state.iceAllergies.isNotBlank()) add("Allergies: ${state.iceAllergies}")
                if (state.iceNotes.isNotBlank()) add("Med: ${state.iceNotes}")
                if (state.iceEmergencyContact.isNotBlank()) add("ICE: ${state.iceEmergencyContact}")
            }
            val iceSuffix = if (iceParts.isNotEmpty()) " | ICE [${iceParts.joinToString("; ")}]" else ""
            val sosMsg = "MAYDAY: EMERGENCY SOS BEACON TRIGGERED BY ${state.operatorCallsign} (${state.localNodeId}) @ $coordLabel$iceSuffix"
            val badge = "[$pktId | ${state.localNodeId}->ALL | PRIORITY: EMERGENCY | $outTransport]"
            val packet = MeshPacket(
                id = pktId,
                sourceId = state.localNodeId,
                destId = "ALL",
                sourceCallsign = "${state.operatorCallsign} (Self)",
                type = PacketType.SOS,
                content = sosMsg,
                hops = 0,
                rssiDbm = outRssi,
                transport = outTransport,
                rawHexBadge = badge,
                isIncoming = false,
                timestamp = now
            )
            persistentChatManager.savePacket("channel_primary", packet)
            val latVal = state.userLatitude
            val lngVal = state.userLongitude
            if (latVal != null && lngVal != null) {
                val sosWp = TacticalWaypoint(
                    id = "SOS-${normalizeId(state.localNodeId)}",
                    title = "SOS: ${state.operatorCallsign}",
                    type = WaypointType.SOS,
                    latitude = latVal,
                    longitude = lngVal,
                    creatorCallsign = "${state.operatorCallsign} (Self)",
                    timestamp = now,
                    payloadHex = "0xSOS"
                )
                _uiState.update { cur ->
                    cur.copy(
                        waypoints = cur.waypoints.filterNot {
                            it.id == sosWp.id || it.id == "SOS-${state.localNodeId.takeLast(4)}"
                        } + sosWp,
                        packets = listOf(packet) + cur.packets
                    )
                }
            } else {
                _uiState.update { it.copy(packets = listOf(packet) + it.packets) }
            }
            refreshConversationsList()

            val wirePacket = com.kostadinosk.pulsemesh.service.WireMeshPacket(
                packetId = pktId,
                srcNodeId = state.localNodeId,
                srcCallsign = state.operatorCallsign,
                dstNodeId = "ALL",
                type = "SOS",
                payload = sosMsg,
                ttl = 7,
                hops = 0,
                lat = state.userLatitude,
                lng = state.userLongitude,
                altitude = state.barometricAltitudeMeters,
                battery = state.realBatteryPercent,
                timestamp = now,
                sourceTransport = outTransport,
                rssiDbm = outRssi,
                srcUsername = state.claimedUsername
            )
            sendOmniPacket(wirePacket)
        } else {
            // Remove our own red SOS waypoint from the map immediately on cancel!
            val selfNorm = normalizeId(state.localNodeId)
            val clearId = "PKT#SOS_CLR_${now and 0xFFFF}"
            val clearMsg = "SOS CLEARED by ${state.operatorCallsign} (${state.localNodeId})"
            _uiState.update { cur ->
                cur.copy(
                    isSosActive = false,
                    incomingSosAlert = if (cur.incomingSosAlert.contains(state.operatorCallsign, ignoreCase = true)) "" else cur.incomingSosAlert,
                    waypoints = cur.waypoints.filterNot { wp ->
                        wp.type == WaypointType.SOS && (
                            wp.id.equals("SOS-$selfNorm", ignoreCase = true) ||
                                wp.id.equals("SOS-${state.localNodeId.takeLast(4)}", ignoreCase = true) ||
                                wp.creatorCallsign.contains("(Self)", ignoreCase = true)
                            )
                    }
                )
            }
            val clearChatPkt = MeshPacket(
                id = clearId,
                sourceId = state.localNodeId,
                destId = "ALL",
                sourceCallsign = "${state.operatorCallsign} (Self)",
                type = PacketType.TEXT,
                content = clearMsg,
                hops = 0,
                transport = outTransport,
                rawHexBadge = "[$clearId | SOS_CLEAR]",
                isIncoming = false,
                timestamp = now
            )
            persistentChatManager.savePacket("channel_primary", clearChatPkt)
            refreshConversationsList()

            val wireClear = com.kostadinosk.pulsemesh.service.WireMeshPacket(
                packetId = clearId,
                srcNodeId = state.localNodeId,
                srcCallsign = state.operatorCallsign,
                dstNodeId = "ALL",
                type = "SOS_CLEAR",
                payload = clearMsg,
                ttl = 7,
                hops = 0,
                lat = state.userLatitude,
                lng = state.userLongitude,
                battery = state.realBatteryPercent,
                timestamp = now,
                sourceTransport = outTransport,
                rssiDbm = outRssi,
                srcUsername = state.claimedUsername
            )
            sendOmniPacket(wireClear)
        }
    }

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
    ) {
        val clean = rawUrl.trim().trimEnd('/')
        if (clean.isNotBlank() && !clean.startsWith("https://") && !clean.startsWith("http://")) {
            val err = "Relay URL must start with https:// (or leave blank for Free Built-in Relay)."
            _uiState.update { it.copy(usernameRelayTestStatus = err) }
            onResult?.invoke(false, err)
            return
        }
        prefs.usernameRelayUrl = clean
        prefs.lastUsernameInboxCursor = 0L
        ConnectionDoctor.updateRelayState(
            internetEnabled = _uiState.value.isInternetEnabled,
            relayConfigured = clean.isNotBlank(),
            relayHost = if (clean.isNotBlank()) runCatching { java.net.URI(clean).host ?: clean }.getOrDefault(clean) else ""
        )
        _uiState.update {
            it.copy(
                usernameRelayUrl = clean,
                usernameRelayTestStatus = if (clean.isBlank()) {
                    "Internet relay: not configured (off-grid BLE/Wi-Fi mesh remains active)"
                } else {
                    "Testing $clean..."
                }
            )
        }
        meshNetworkService.refreshInternetState()
        if (clean.isBlank()) {
            onResult?.invoke(true, "Internet relay cleared (not configured)")
            return
        }
        if (!_uiState.value.isInternetEnabled) {
            val msg = "Saved Cloudflare Relay URL. Enable Hybrid Internet to connect."
            _uiState.update { it.copy(usernameRelayTestStatus = msg) }
            onResult?.invoke(true, msg)
            return
        }
        viewModelScope.launch {
            val (ok, msg) = meshNetworkService.testUsernameRelayHealth(clean)
            _uiState.update { it.copy(usernameRelayTestStatus = msg) }
            if (ok) {
                if (prefs.isUsernameOnHold) {
                    syncPendingUsernameHoldIfOnline()
                } else {
                    val currentName = prefs.claimedUsername
                    val localClaim = prefs.getUsernameClaim(currentName)
                    if (currentName.isNotBlank() && localClaim != null) {
                        val lookup = meshNetworkService.pollUsernameClaimWithStatus(currentName)
                        if (lookup.reachable && lookup.claim == null) {
                            meshNetworkService.publishUsernameClaimWithStatus(localClaim, isUpdate = false)
                        }
                    }
                }
            }
            onResult?.invoke(ok, msg)
        }
    }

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
    fun buildEncryptedAccountSnapshotJson(maxJsonChars: Int = 340_000): String {
        val state = _uiState.value
        val root = org.json.JSONObject()
        root.put("v", 1)
        root.put("exportedAt", System.currentTimeMillis())

        val settingsObj = org.json.JSONObject().apply {
            put("appTheme", prefs.appTheme.name)
            put("meshChannel", prefs.meshChannel)
            put("meshPassphrase", prefs.meshPassphrase)
            put("isSimpleMode", prefs.isSimpleMode)
            put("isHotspotAutoPopupEnabled", prefs.isHotspotAutoPopupEnabled)
            put("autoCheckInIntervalMin", prefs.autoCheckInIntervalMin)
            put("isSpokenCallerIdEnabled", prefs.isSpokenCallerIdEnabled)
            put("locationShareMode", prefs.locationShareMode.name)
            put("broadcastCoarseLocationInBle", prefs.broadcastCoarseLocationInBle)
            put("internetGatewayBridgeEnabled", prefs.internetGatewayBridgeEnabled)
            put("usernameRelayUrl", prefs.usernameRelayUrl)
            put("lastUsernameInboxCursor", prefs.lastUsernameInboxCursor)
            put("encryptionKeyEpoch", prefs.encryptionKeyEpoch)
            put("operatorCallsign", state.operatorCallsign)
        }
        root.put("settings", settingsObj)

        val claimsArr = org.json.JSONArray()
        for (claim in prefs.getAllKnownUsernameClaims()) {
            claimsArr.put(claim.toPublicWireJson())
        }
        root.put("knownClaims", claimsArr)

        val peerKeysObj = org.json.JSONObject()
        for ((id, pubKey) in prefs.getAllPeerPublicKeys()) {
            peerKeysObj.put(id, pubKey)
        }
        root.put("peerPublicKeys", peerKeysObj)

        val groupsArr = org.json.JSONArray()
        for (grp in prefs.loadMeshGroups()) {
            groupsArr.put(
                org.json.JSONObject().apply {
                    put("groupId", grp.groupId)
                    put("groupName", grp.groupName)
                    put("memberIdsCsv", grp.memberIds.joinToString(","))
                    put("createdAt", grp.createdAt)
                    if (grp.groupKeyBase64.isNotBlank()) put("groupKeyBase64", grp.groupKeyBase64)
                }
            )
        }
        root.put("groups", groupsArr)

        fun serializeThreads(maxPerThread: Int, stripHugeMedia: Boolean): org.json.JSONObject {
            val threadsObj = org.json.JSONObject()
            for ((threadId, packets) in persistentChatManager.exportAllThreadsMap()) {
                val arr = org.json.JSONArray()
                for (pkt in packets.take(maxPerThread)) {
                    val content = if (stripHugeMedia && pkt.content.length > 16_000 &&
                        (pkt.content.startsWith("[[PM_IMAGE]]:") ||
                            pkt.content.startsWith("[[PM_AUDIO]]:") ||
                            pkt.content.startsWith("[[PM_VOICEDROP]]:"))
                    ) {
                        "[Media attachment omitted to fit encrypted sync quota]"
                    } else {
                        pkt.content
                    }
                    arr.put(
                        org.json.JSONObject().apply {
                            put("id", pkt.id)
                            put("sourceId", pkt.sourceId)
                            put("destId", pkt.destId)
                            put("sourceCallsign", pkt.sourceCallsign)
                            put("type", pkt.type.name)
                            put("content", content)
                            put("hops", pkt.hops)
                            if (pkt.rssiDbm != null) put("rssiDbm", pkt.rssiDbm)
                            put("transport", pkt.transport)
                            put("rawHexBadge", pkt.rawHexBadge)
                            put("isIncoming", pkt.isIncoming)
                            put("timestamp", pkt.timestamp)
                            put("isDelivered", pkt.isDelivered)
                            if (pkt.ackedByCallsign.isNotBlank()) put("ackedByCallsign", pkt.ackedByCallsign)
                        }
                    )
                }
                threadsObj.put(threadId, arr)
            }
            return threadsObj
        }

        root.put("threads", serializeThreads(maxPerThread = 200, stripHugeMedia = false))
        var out = root.toString()
        if (out.length > maxJsonChars) {
            root.put("threads", serializeThreads(maxPerThread = 120, stripHugeMedia = true))
            out = root.toString()
        }
        if (out.length > maxJsonChars) {
            root.put("threads", serializeThreads(maxPerThread = 45, stripHugeMedia = true))
            out = root.toString()
        }
        return out
    }

    /**
     * Restores all account data (chats, contacts, peer public keys, mesh groups & settings)
     * from a decrypted JSON snapshot onto this device.
     */
    fun restoreAccountSnapshotFromJson(snapshotJson: String): RestoredBackupSummary {
        var restoredMsgs = 0
        var restoredThreads = 0
        var restoredContacts = 0
        var restoredGroups = 0

        runCatching {
            val root = org.json.JSONObject(snapshotJson)

            // 1. Settings & Preferences
            val settings = root.optJSONObject("settings")
            if (settings != null) {
                val restoredTheme = runCatching {
                    com.kostadinosk.pulsemesh.util.AppTheme.valueOf(settings.optString("appTheme", prefs.appTheme.name))
                }.getOrDefault(prefs.appTheme)
                val restoredChannel = settings.optString("meshChannel", prefs.meshChannel)
                    .ifBlank { prefs.meshChannel }
                val restoredPass = settings.optString("meshPassphrase", prefs.meshPassphrase)
                    .ifBlank { prefs.meshPassphrase }
                val restoredSimple = settings.optBoolean("isSimpleMode", prefs.isSimpleMode)
                val restoredHotspotPopup = settings.optBoolean("isHotspotAutoPopupEnabled", prefs.isHotspotAutoPopupEnabled)
                val restoredCheckIn = settings.optInt("autoCheckInIntervalMin", prefs.autoCheckInIntervalMin)
                val restoredSpokenId = settings.optBoolean("isSpokenCallerIdEnabled", prefs.isSpokenCallerIdEnabled)
                val restoredLocMode = runCatching {
                    LocationShareMode.valueOf(settings.optString("locationShareMode", prefs.locationShareMode.name))
                }.getOrDefault(prefs.locationShareMode)
                val restoredCoarse = settings.optBoolean("broadcastCoarseLocationInBle", prefs.broadcastCoarseLocationInBle)
                val restoredRelayUrl = settings.optString("usernameRelayUrl", "").trim()
                val restoredCursor = settings.optLong("lastUsernameInboxCursor", prefs.lastUsernameInboxCursor)
                val restoredEpoch = settings.optInt("encryptionKeyEpoch", prefs.encryptionKeyEpoch).coerceAtLeast(1)

                prefs.appTheme = restoredTheme
                prefs.meshChannel = restoredChannel
                prefs.meshPassphrase = restoredPass
                prefs.isSimpleMode = restoredSimple
                prefs.isHotspotAutoPopupEnabled = restoredHotspotPopup
                prefs.autoCheckInIntervalMin = restoredCheckIn
                prefs.isSpokenCallerIdEnabled = restoredSpokenId
                prefs.locationShareMode = restoredLocMode
                prefs.broadcastCoarseLocationInBle = restoredCoarse
                if (restoredRelayUrl.isNotBlank() && prefs.usernameRelayUrl.isBlank()) {
                    prefs.usernameRelayUrl = restoredRelayUrl
                }
                if (restoredCursor > prefs.lastUsernameInboxCursor) {
                    prefs.lastUsernameInboxCursor = restoredCursor
                }
                if (restoredEpoch > prefs.encryptionKeyEpoch) {
                    prefs.encryptionKeyEpoch = restoredEpoch
                }

                _uiState.update { cur ->
                    cur.copy(
                        appTheme = restoredTheme,
                        meshChannel = restoredChannel,
                        meshPassphrase = restoredPass,
                        isSimpleMode = restoredSimple,
                        isHotspotAutoPopupEnabled = restoredHotspotPopup,
                        autoCheckInIntervalMin = restoredCheckIn,
                        isSpokenCallerIdEnabled = restoredSpokenId,
                        locationShareMode = restoredLocMode,
                        broadcastCoarseLocationInBle = restoredLocMode == LocationShareMode.COARSE || restoredCoarse,
                        encryptionKeyEpoch = prefs.encryptionKeyEpoch,
                        usernameRelayUrl = prefs.usernameRelayUrl
                    )
                }
            }

            // 2. Trusted Peer Public Keys (TOFU)
            val peerKeysObj = root.optJSONObject("peerPublicKeys")
            if (peerKeysObj != null) {
                val map = LinkedHashMap<String, String>()
                val keysIter = peerKeysObj.keys()
                while (keysIter.hasNext()) {
                    val k = keysIter.next()
                    val v = peerKeysObj.optString(k, "")
                    if (v.isNotBlank()) map[k] = v
                }
                prefs.restorePeerPublicKeys(map)
            }

            // 3. Known @Username Contacts
            val claimsArr = root.optJSONArray("knownClaims")
            if (claimsArr != null) {
                for (i in 0 until claimsArr.length()) {
                    val obj = claimsArr.optJSONObject(i) ?: continue
                    val rec = com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord.fromJson(obj) ?: continue
                    prefs.saveUsernameClaim(rec)
                    if (rec.username != prefs.claimedUsername) {
                        restoredContacts++
                    }
                }
            }

            // 4. Mesh Groups & AES-256 Keys
            val groupsArr = root.optJSONArray("groups")
            if (groupsArr != null) {
                val restoredList = mutableListOf<MeshGroup>()
                for (i in 0 until groupsArr.length()) {
                    val obj = groupsArr.optJSONObject(i) ?: continue
                    val gid = obj.optString("groupId").trim()
                    val gname = obj.optString("groupName").trim()
                    val members = obj.optString("memberIdsCsv")
                        .split(",")
                        .map { it.trim() }
                        .filter { it.isNotBlank() }
                        .distinct()
                    val gKey = obj.optString("groupKeyBase64", "").trim()
                    if (gid.isNotBlank() && gname.isNotBlank()) {
                        if (gKey.isNotBlank()) prefs.saveGroupAesKey(gid, gKey)
                        restoredList.add(
                            MeshGroup(
                                groupId = gid,
                                groupName = gname,
                                memberIds = members,
                                createdAt = obj.optLong("createdAt", System.currentTimeMillis()),
                                groupKeyBase64 = gKey
                            )
                        )
                    }
                }
                if (restoredList.isNotEmpty()) {
                    val merged = (prefs.loadMeshGroups() + restoredList).distinctBy { it.groupId }
                    prefs.saveMeshGroups(merged)
                    restoredGroups = restoredList.size
                }
            }

            // 5. All Chat Threads & Messages
            val threadsObj = root.optJSONObject("threads")
            if (threadsObj != null) {
                val threadsMap = LinkedHashMap<String, List<MeshPacket>>()
                val tKeys = threadsObj.keys()
                while (tKeys.hasNext()) {
                    val tid = tKeys.next()
                    val arr = threadsObj.optJSONArray(tid) ?: continue
                    val list = mutableListOf<MeshPacket>()
                    for (i in 0 until arr.length()) {
                        val item = arr.optJSONObject(i) ?: continue
                        list.add(
                            MeshPacket(
                                id = item.optString("id", "PKT#000"),
                                sourceId = item.optString("sourceId", "0x0000"),
                                destId = item.optString("destId", "ALL"),
                                sourceCallsign = item.optString("sourceCallsign", "Operator"),
                                type = runCatching {
                                    PacketType.valueOf(item.optString("type", "TEXT"))
                                }.getOrDefault(PacketType.TEXT),
                                content = item.optString("content", ""),
                                hops = item.optInt("hops", 0),
                                rssiDbm = if (item.has("rssiDbm") && !item.isNull("rssiDbm")) item.optInt("rssiDbm") else null,
                                transport = item.optString("transport", "HYBRID RELAY"),
                                rawHexBadge = item.optString("rawHexBadge", ""),
                                isIncoming = item.optBoolean("isIncoming", false),
                                timestamp = item.optLong("timestamp", System.currentTimeMillis()),
                                isDelivered = item.optBoolean("isDelivered", false),
                                ackedByCallsign = item.optString("ackedByCallsign", "")
                            )
                        )
                    }
                    if (list.isNotEmpty()) {
                        threadsMap[tid] = list
                        restoredThreads++
                    }
                }
                if (threadsMap.isNotEmpty()) {
                    restoredMsgs = persistentChatManager.importThreadsMap(threadsMap)
                }
            }
        }

        refreshConversationsList()
        return RestoredBackupSummary(
            restoredMessages = restoredMsgs,
            restoredThreads = restoredThreads,
            restoredContacts = restoredContacts,
            restoredGroups = restoredGroups
        )
    }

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

    private suspend fun syncAccountBackupNowInternal(): Boolean {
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

    private fun refreshSignedUsernameClaimIfNeeded() {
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
    fun syncPendingUsernameHoldIfOnline(onComplete: ((Boolean, String) -> Unit)? = null) {
        val heldName = prefs.pendingUsernameHold
        if (!prefs.isUsernameOnHold || heldName.isBlank() || !_uiState.value.isInternetEnabled) return
        if (isSyncingUsernameHold) return
        isSyncingUsernameHold = true

        viewModelScope.launch {
            try {
                val lookup = meshNetworkService.pollUsernameClaimWithStatus(heldName)
                if (!lookup.reachable) {
                    return@launch
                }

                val remoteClaim = lookup.claim
                val myAuthHash = prefs.accountAuthToken.takeIf { it.isNotBlank() }?.let {
                    TacticalE2eeManager.hashAuthToken(it)
                }.orEmpty()
                val takenBySomeoneElse = remoteClaim != null &&
                    remoteClaim.publicKeyBase64 != prefs.ecPublicKey &&
                    (myAuthHash.isBlank() || remoteClaim.authVerifierHash != myAuthHash) &&
                    (prefs.accountPinHash.isBlank() || remoteClaim.pinHash != prefs.accountPinHash) &&
                    (prefs.accountRecoveryHash.isBlank() || remoteClaim.recoveryHash != prefs.accountRecoveryHash)

                fun releaseTakenHold(ownerRecord: com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord?) {
                    if (ownerRecord != null) prefs.saveUsernameClaim(ownerRecord)
                    prefs.isUsernameOnHold = false
                    prefs.pendingUsernameHold = ""
                    prefs.claimedUsername = ""
                    prefs.accountSaltHex = ""
                    prefs.accountPinHash = ""
                    prefs.accountRecoveryKey = ""
                    prefs.accountRecoveryHash = ""
                    prefs.accountAuthToken = ""

                    val takenMsg = "@$heldName was already taken by another user while you were offline. Please choose a different username."
                    _uiState.update {
                        it.copy(
                            claimedUsername = "",
                            accountRecoveryKey = "",
                            hasAccountPin = false,
                            isUsernameOnHold = false,
                            pendingUsernameHold = "",
                            usernameAuthStatus = takenMsg,
                            usernamePopupTitle = "USERNAME ALREADY TAKEN",
                            usernamePopupMessage = takenMsg,
                            showUsernamePopup = true
                        )
                    }
                    refreshConversationsList()
                    onComplete?.invoke(false, takenMsg)
                }

                if (takenBySomeoneElse) {
                    releaseTakenHold(remoteClaim)
                    return@launch
                }

                val heldRecord = prefs.getUsernameClaim(heldName) ?: run {
                    val authTok = prefs.accountAuthToken.ifBlank { TacticalE2eeManager.generateAuthToken() }
                    prefs.accountAuthToken = authTok
                    TacticalE2eeManager.signUsernameClaim(
                        com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord(
                            username = heldName,
                            displayName = _uiState.value.operatorCallsign.ifBlank { "@$heldName" },
                            nodeId = _uiState.value.localNodeId,
                            publicKeyBase64 = prefs.ecPublicKey,
                            saltHex = prefs.accountSaltHex,
                            pinHash = prefs.accountPinHash,
                            recoveryHash = prefs.accountRecoveryHash,
                            claimedAt = System.currentTimeMillis(),
                            claimVersion = 2,
                            authVerifierHash = TacticalE2eeManager.hashAuthToken(authTok)
                        ),
                        prefs.ecPrivateKey
                    )
                }
                val publishRes = meshNetworkService.publishUsernameClaimWithStatus(heldRecord, isUpdate = false)
                if (publishRes.conflict) {
                    val winner = meshNetworkService.pollUsernameClaimWithStatus(heldName).claim
                    releaseTakenHold(winner)
                    return@launch
                }
                if (publishRes.success) {
                    prefs.isUsernameOnHold = false
                    prefs.pendingUsernameHold = ""
                    prefs.lastUsernameClaimRefreshAt = System.currentTimeMillis()
                    prefs.saveUsernameClaim(heldRecord)
                    val okMsg = "@$heldName was not taken and is now officially yours!"
                    _uiState.update {
                        it.copy(
                            isUsernameOnHold = false,
                            pendingUsernameHold = "",
                            usernameAuthStatus = okMsg,
                            usernamePopupTitle = "USERNAME CONFIRMED!",
                            usernamePopupMessage = okMsg,
                            showUsernamePopup = true
                        )
                    }
                    meshNetworkService.refreshUsernameInboxListener()
                    broadcastUsernameClaimOnMesh(heldRecord)
                    refreshConversationsList()
                    scheduleAccountBackupSync(immediate = true)
                    onComplete?.invoke(true, okMsg)
                }
            } finally {
                isSyncingUsernameHold = false
            }
        }
    }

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
    ) {
        val norm = TacticalE2eeManager.normalizeUsername(rawUsername)
        if (!TacticalE2eeManager.isValidUsername(norm)) {
            val err = "Username must be 3–24 characters (letters, numbers, _ or -)."
            _uiState.update { it.copy(usernameAuthStatus = err, isReservingUsername = false) }
            onResult?.invoke(false, err)
            return
        }

        val cleanPin = pin.trim()
        val cleanRecovery = recoveryKeyInput.trim()

        // Sign Up strictly requires a strong passphrase (>= 12 chars, non-numeric; short PINs are restricted to local App Lock).
        // Log In allows legacy account secrets (for pre-PV3 migration) or a 128-bit PMRK-... Recovery Key.
        val hasValidSecret = if (isRecoveryMode) {
            TacticalE2eeManager.isValidLegacyAccountSecret(cleanPin)
        } else {
            TacticalE2eeManager.isValidVaultPassphrase(cleanPin)
        }
        val hasRecoveryKey = isRecoveryMode && cleanRecovery.isNotBlank()
        if (!hasValidSecret && !hasRecoveryKey) {
            val err = if (isRecoveryMode) {
                "Enter your account passphrase (or legacy PIN / PMRK-... Recovery Key) to log in to @$norm."
            } else {
                "Vault security requires a strong passphrase of at least 12 characters (short numeric PINs are only allowed for local App Lock)."
            }
            _uiState.update { it.copy(usernameAuthStatus = err, isReservingUsername = false) }
            onResult?.invoke(false, err)
            return
        }

        fun migrateLocalNodeIdInGroups(oldNodeId: String, newNodeId: String) {
            val oldNorm = normalizeId(oldNodeId)
            val newNorm = normalizeId(newNodeId)
            if (oldNorm.isBlank() || newNorm.isBlank() || oldNorm == newNorm) return
            val existingGroups = prefs.loadMeshGroups()
            if (existingGroups.isEmpty()) return
            var changed = false
            val migrated = existingGroups.map { grp ->
                if (grp.memberIds.any { normalizeId(it) == oldNorm }) {
                    changed = true
                    val updatedMembers = (grp.memberIds.map { if (normalizeId(it) == oldNorm) newNodeId else it } + newNodeId).distinct()
                    grp.copy(memberIds = updatedMembers)
                } else grp
            }
            if (changed) {
                prefs.saveMeshGroups(migrated)
                _uiState.update { it.copy(meshGroups = migrated) }
            }
        }

        fun applyOfflineHold(record: com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord, recoveryKey: String) {
            val previousNodeId = _uiState.value.localNodeId.ifBlank { prefs.nodeId }
            prefs.claimedUsername = norm
            prefs.nodeId = record.nodeId
            migrateLocalNodeIdInGroups(previousNodeId, record.nodeId)
            prefs.operatorCallsign = record.displayName
            prefs.accountSaltHex = record.saltHex
            prefs.accountPinHash = record.pinHash
            prefs.accountRecoveryKey = ""
            prefs.accountRecoveryHash = record.recoveryHash
            prefs.pendingUsernameHold = norm
            prefs.isUsernameOnHold = true
            prefs.saveUsernameClaim(record)

            val holdMsg = "@$norm is on hold while you are offline. If it isn't taken when you get back online again, it's yours!"
            val prevNorm = normalizeId(previousNodeId)
            val newNorm = normalizeId(record.nodeId)
            if (prevNorm.isNotBlank() && prevNorm != newNorm) {
                peersBackingMap.remove(prevNorm)
            }
            _uiState.update { cur ->
                val updatedNodes = cur.nodes
                    .filterNot { !it.isSelf && prevNorm.isNotBlank() && prevNorm != newNorm && normalizeId(it.id) == prevNorm }
                    .map { n ->
                        if (n.isSelf) n.copy(id = record.nodeId, callsign = "${record.displayName} (Self)") else n
                    }
                cur.copy(
                    claimedUsername = norm,
                    localNodeId = record.nodeId,
                    operatorCallsign = record.displayName,
                    hasAccountPin = true,
                    accountRecoveryKey = recoveryKey,
                    isUsernameOnHold = true,
                    pendingUsernameHold = norm,
                    nodes = updatedNodes,
                    activePeerCount = updatedNodes.count { !it.isSelf },
                    usernameAuthStatus = holdMsg,
                    isReservingUsername = false,
                    usernamePopupTitle = "USERNAME ON HOLD",
                    usernamePopupMessage = "$holdMsg Save your one-time Recovery Key: $recoveryKey",
                    showUsernamePopup = true
                )
            }
            transitionLocalNodeIdentity(previousNodeId, record.nodeId, record.displayName)
            broadcastUsernameClaimOnMesh(record)
            refreshConversationsList()
            onResult?.invoke(true, holdMsg)
        }

        fun completeWithResolvedClaim(
            remoteClaim: com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord?,
            isOnlineReachable: Boolean
        ) {
            val localClaim = prefs.getUsernameClaim(norm)
            val existingClaim = when {
                localClaim != null && remoteClaim != null ->
                    if (localClaim.claimedAt in 1 until remoteClaim.claimedAt) localClaim else remoteClaim
                else -> remoteClaim ?: localClaim
            }
            if (remoteClaim != null) {
                prefs.saveUsernameClaim(remoteClaim)
            }

            if (existingClaim != null && existingClaim.claimedAt > 0L) {
                if (!isRecoveryMode) {
                    val err = "Username @$norm is already reserved. Switch to Log In if this is your account, or choose another username."
                    _uiState.update { it.copy(usernameAuthStatus = err, isReservingUsername = false) }
                    onResult?.invoke(false, err)
                    return
                }

                val pinVaultDecrypted = if (existingClaim.pinVault.isNotBlank() && TacticalE2eeManager.isValidLegacyAccountSecret(cleanPin)) {
                    TacticalE2eeManager.decryptAccountVault(norm, existingClaim.saltHex, cleanPin, existingClaim.pinVault)
                } else null
                val recoveryVaultDecrypted = if (existingClaim.recoveryVault.isNotBlank() && cleanRecovery.isNotBlank()) {
                    TacticalE2eeManager.decryptAccountVault(
                        norm,
                        existingClaim.saltHex,
                        TacticalE2eeManager.normalizeRecoveryKey(cleanRecovery),
                        existingClaim.recoveryVault
                    ) ?: TacticalE2eeManager.decryptAccountVault(
                        norm,
                        existingClaim.saltHex,
                        cleanRecovery.uppercase(),
                        existingClaim.recoveryVault
                    )
                } else null

                val unlockedVault = pinVaultDecrypted ?: recoveryVaultDecrypted
                val pinMatches = pinVaultDecrypted != null || (
                    existingClaim.pinHash.isNotBlank() &&
                        TacticalE2eeManager.isValidLegacyAccountSecret(cleanPin) &&
                        TacticalE2eeManager.hashAccountPin(norm, existingClaim.saltHex, cleanPin) == existingClaim.pinHash
                    )
                val recoveryMatches = recoveryVaultDecrypted != null || (
                    existingClaim.recoveryHash.isNotBlank() &&
                        cleanRecovery.isNotBlank() &&
                        TacticalE2eeManager.hashRecoveryKey(norm, cleanRecovery) == existingClaim.recoveryHash
                    )

                if (!pinMatches && !recoveryMatches) {
                    val err = "Invalid password, PIN, or Recovery Key for @$norm."
                    _uiState.update { it.copy(usernameAuthStatus = err, isReservingUsername = false) }
                    onResult?.invoke(false, err)
                    return
                }

                // Restore full E2EE EC keypair from decrypted vault if recovering on another device!
                if (unlockedVault != null) {
                    val keypairChanged = unlockedVault.privateKeyBase64 != prefs.ecPrivateKey ||
                        unlockedVault.publicKeyBase64 != prefs.ecPublicKey
                    prefs.ecPrivateKey = unlockedVault.privateKeyBase64
                    prefs.ecPublicKey = unlockedVault.publicKeyBase64
                    prefs.fingerprint = TacticalE2eeManager.deriveFingerprint(unlockedVault.publicKeyBase64)
                    if (keypairChanged) {
                        securityController.clearAllRatchetSessions()
                        prefs.rotateSignedPreKey()
                    }
                    if (unlockedVault.authToken.isNotBlank()) {
                        prefs.accountAuthToken = unlockedVault.authToken
                    }
                    if (unlockedVault.encryptionKeyEpoch > prefs.encryptionKeyEpoch) {
                        prefs.encryptionKeyEpoch = unlockedVault.encryptionKeyEpoch
                    }
                }

                // Valid PIN or Recovery Key — recover account on this device!
                val previousNodeId = _uiState.value.localNodeId.ifBlank { prefs.nodeId }
                val displayCallsign = unlockedVault?.displayName?.ifBlank { existingClaim.displayName }
                    ?: existingClaim.displayName.ifBlank { "@$norm" }
                prefs.claimedUsername = norm
                prefs.nodeId = existingClaim.nodeId
                migrateLocalNodeIdInGroups(previousNodeId, existingClaim.nodeId)
                prefs.operatorCallsign = displayCallsign
                prefs.accountSaltHex = existingClaim.saltHex
                prefs.accountRecoveryKey = ""
                if (existingClaim.pinHash.isNotBlank()) prefs.accountPinHash = existingClaim.pinHash
                if (existingClaim.recoveryHash.isNotBlank()) prefs.accountRecoveryHash = existingClaim.recoveryHash
                val isStillHeld = !isOnlineReachable &&
                    prefs.isUsernameOnHold &&
                    prefs.pendingUsernameHold == norm
                if (isOnlineReachable) {
                    prefs.isUsernameOnHold = false
                    prefs.pendingUsernameHold = ""
                }
                val activePubKey = unlockedVault?.publicKeyBase64 ?: prefs.ecPublicKey
                val activeSpk = prefs.getActiveSignedPreKey()
                val signedUpdate = TacticalE2eeManager.signUsernameClaim(
                    existingClaim.copy(
                        displayName = displayCallsign,
                        publicKeyBase64 = activePubKey,
                        spkId = activeSpk?.spkId.orEmpty(),
                        spkPublicKeyBase64 = activeSpk?.publicKeyBase64.orEmpty(),
                        spkSignatureBase64 = activeSpk?.signatureBase64.orEmpty()
                    ),
                    prefs.ecPrivateKey
                )
                prefs.saveUsernameClaim(signedUpdate)

                fun finalizeRecoveryUi(summary: RestoredBackupSummary?) {
                    val migratedDetail = if (summary != null &&
                        (summary.restoredMessages > 0 || summary.restoredContacts > 0 || summary.restoredGroups > 0 || summary.restoredThreads > 0)
                    ) {
                        " • Moved ${summary.restoredMessages} msgs, ${summary.restoredContacts} contacts, ${summary.restoredGroups} groups & settings"
                    } else {
                        " • E2EE Keys & Settings Restored"
                    }
                    val okMsg = "Logged in as @$norm (${existingClaim.nodeId})$migratedDetail"
                    val prevNorm = normalizeId(previousNodeId)
                    val newNorm = normalizeId(existingClaim.nodeId)
                    if (prevNorm.isNotBlank() && prevNorm != newNorm) {
                        peersBackingMap.remove(prevNorm)
                    }
                    _uiState.update { cur ->
                        val updatedNodes = cur.nodes
                            .filterNot { !it.isSelf && prevNorm.isNotBlank() && prevNorm != newNorm && normalizeId(it.id) == prevNorm }
                            .map { n ->
                                if (n.isSelf) n.copy(id = existingClaim.nodeId, callsign = "$displayCallsign (Self)") else n
                            }
                        cur.copy(
                            claimedUsername = norm,
                            localNodeId = existingClaim.nodeId,
                            operatorCallsign = displayCallsign,
                            ecPublicKey = prefs.ecPublicKey,
                            ecFingerprint = prefs.fingerprint,
                            encryptionKeyEpoch = prefs.encryptionKeyEpoch,
                            hasAccountPin = existingClaim.pinVault.isNotBlank() || existingClaim.pinHash.isNotBlank(),
                            accountRecoveryKey = "",
                            isUsernameOnHold = isStillHeld,
                            pendingUsernameHold = if (isStillHeld) norm else "",
                            nodes = updatedNodes,
                            activePeerCount = updatedNodes.count { !it.isSelf },
                            usernameAuthStatus = okMsg,
                            isReservingUsername = false,
                            usernamePopupTitle = "DEVICE MIGRATION COMPLETE",
                            usernamePopupMessage = okMsg,
                            showUsernamePopup = summary != null
                        )
                    }
                    transitionLocalNodeIdentity(previousNodeId, existingClaim.nodeId, displayCallsign)
                    meshNetworkService.refreshUsernameInboxListener()
                    broadcastUsernameClaimOnMesh(signedUpdate)
                    refreshConversationsList()
                    onResult?.invoke(true, okMsg)
                }

                if (isOnlineReachable) {
                    if (!_uiState.value.isInternetEnabled) {
                        toggleInternetEnabled(true)
                    }
                    viewModelScope.launch {
                        val encryptedBackup = meshNetworkService.fetchAccountBackup(
                            username = norm,
                            authToken = prefs.accountAuthToken,
                            authVerifierHash = existingClaim.authVerifierHash,
                            publicKeyBase64 = activePubKey,
                            allowDirectLookup = true
                        )
                        val restoredSummary = if (!encryptedBackup.isNullOrBlank()) {
                            val decryptedJson = TacticalE2eeManager.decryptAccountBackup(
                                encryptedBackup = encryptedBackup,
                                privateKeyBase64 = prefs.ecPrivateKey,
                                saltHex = existingClaim.saltHex
                            )
                            if (!decryptedJson.isNullOrBlank()) {
                                restoreAccountSnapshotFromJson(decryptedJson)
                            } else null
                        } else null
                        meshNetworkService.publishUsernameClaimWithStatus(
                            signedUpdate,
                            isUpdate = true,
                            allowDirectLookup = true
                        )
                        finalizeRecoveryUi(restoredSummary)
                    }
                } else {
                    finalizeRecoveryUi(null)
                }
                return
            }

            // No existing claim found
            if (isRecoveryMode) {
                val err = if (isOnlineReachable) {
                    "No account found for @$norm. Switch to Sign Up to create it."
                } else {
                    "Offline: No local account found for @$norm. Connect to internet to Log In, or switch to Sign Up to create it."
                }
                _uiState.update { it.copy(usernameAuthStatus = err, isReservingUsername = false) }
                onResult?.invoke(false, err)
                return
            }

            if (!TacticalE2eeManager.isValidVaultPassphrase(cleanPin)) {
                val err = "Enter a strong passphrase of at least 12 characters (non-numeric) to protect @$norm."
                _uiState.update { it.copy(usernameAuthStatus = err, isReservingUsername = false) }
                onResult?.invoke(false, err)
                return
            }

            val saltHex = TacticalE2eeManager.generateAccountSaltHex()
            val pinHash = TacticalE2eeManager.hashAccountPin(norm, saltHex, cleanPin)
            val recoveryKey = TacticalE2eeManager.generateRecoveryKey()
            val recoveryHash = TacticalE2eeManager.hashRecoveryKey(norm, recoveryKey)
            val authToken = TacticalE2eeManager.generateAuthToken()
            val authVerifierHash = TacticalE2eeManager.hashAuthToken(authToken)
            val unlockProof = TacticalE2eeManager.deriveVaultUnlockProof(norm, cleanPin)
            val unlockVerifierHash = TacticalE2eeManager.hashVaultUnlockProof(unlockProof)
            val assignedNodeId = TacticalE2eeManager.deriveNodeIdFromCallsign(norm)
            val displayCallsign = _uiState.value.operatorCallsign
                .takeIf { it.isNotBlank() && !it.startsWith("User-") }
                ?: "@$norm"

            val vaultPayload = com.kostadinosk.pulsemesh.crypto.AccountVaultPayload(
                privateKeyBase64 = prefs.ecPrivateKey,
                publicKeyBase64 = prefs.ecPublicKey,
                nodeId = assignedNodeId,
                displayName = displayCallsign,
                authToken = authToken,
                recoveryKey = "",
                encryptionKeyEpoch = prefs.encryptionKeyEpoch
            )
            val pinVault = TacticalE2eeManager.encryptAccountVault(norm, saltHex, cleanPin, vaultPayload)
            val recoveryVault = TacticalE2eeManager.encryptAccountVault(
                norm,
                saltHex,
                TacticalE2eeManager.normalizeRecoveryKey(recoveryKey),
                vaultPayload
            )

            val activeSpk = prefs.getActiveSignedPreKey()
            val newClaim = TacticalE2eeManager.signUsernameClaim(
                com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord(
                    username = norm,
                    displayName = displayCallsign,
                    nodeId = assignedNodeId,
                    publicKeyBase64 = prefs.ecPublicKey,
                    saltHex = saltHex,
                    pinHash = pinHash,
                    recoveryHash = recoveryHash,
                    claimedAt = System.currentTimeMillis(),
                    claimVersion = 3,
                    pinVault = pinVault,
                    recoveryVault = recoveryVault,
                    authVerifierHash = authVerifierHash,
                    unlockVerifierHash = unlockVerifierHash,
                    spkId = activeSpk?.spkId.orEmpty(),
                    spkPublicKeyBase64 = activeSpk?.publicKeyBase64.orEmpty(),
                    spkSignatureBase64 = activeSpk?.signatureBase64.orEmpty()
                ),
                prefs.ecPrivateKey
            )
            prefs.accountAuthToken = authToken

            if (!isOnlineReachable) {
                applyOfflineHold(newClaim, recoveryKey)
                return
            }

            viewModelScope.launch {
                val publishRes = meshNetworkService.publishUsernameClaimWithStatus(
                    newClaim,
                    isUpdate = false,
                    allowDirectLookup = true
                )
                if (publishRes.conflict) {
                    val err = "Username @$norm was just claimed by someone else. Enter PIN/Recovery Key or pick another."
                    _uiState.update { it.copy(usernameAuthStatus = err, isReservingUsername = false) }
                    onResult?.invoke(false, err)
                    return@launch
                }
                if (!publishRes.success) {
                    applyOfflineHold(newClaim, recoveryKey)
                    return@launch
                }

                val previousNodeId = _uiState.value.localNodeId.ifBlank { prefs.nodeId }
                prefs.claimedUsername = norm
                prefs.nodeId = assignedNodeId
                migrateLocalNodeIdInGroups(previousNodeId, assignedNodeId)
                prefs.operatorCallsign = displayCallsign
                prefs.accountSaltHex = saltHex
                prefs.accountPinHash = pinHash
                prefs.accountRecoveryKey = ""
                prefs.accountRecoveryHash = recoveryHash
                prefs.isUsernameOnHold = false
                prefs.pendingUsernameHold = ""
                prefs.lastUsernameClaimRefreshAt = System.currentTimeMillis()
                prefs.saveUsernameClaim(newClaim)
                if (!_uiState.value.isInternetEnabled) {
                    toggleInternetEnabled(true)
                }

                val okMsg = "Reserved @$norm ($assignedNodeId) with E2EE Vault. Save your Recovery Key!"
                val prevNorm = normalizeId(previousNodeId)
                val newNorm = normalizeId(assignedNodeId)
                if (prevNorm.isNotBlank() && prevNorm != newNorm) {
                    peersBackingMap.remove(prevNorm)
                }
                _uiState.update { cur ->
                    val updatedNodes = cur.nodes
                        .filterNot { !it.isSelf && prevNorm.isNotBlank() && prevNorm != newNorm && normalizeId(it.id) == prevNorm }
                        .map { n ->
                            if (n.isSelf) n.copy(id = assignedNodeId, callsign = "$displayCallsign (Self)") else n
                        }
                    cur.copy(
                        claimedUsername = norm,
                        localNodeId = assignedNodeId,
                        operatorCallsign = displayCallsign,
                        hasAccountPin = true,
                        accountRecoveryKey = recoveryKey,
                        isUsernameOnHold = false,
                        pendingUsernameHold = "",
                        nodes = updatedNodes,
                        activePeerCount = updatedNodes.count { !it.isSelf },
                        usernameAuthStatus = okMsg,
                        isReservingUsername = false,
                        usernamePopupTitle = "USERNAME RESERVED!",
                        usernamePopupMessage = "@$norm is now officially yours (ECDSA signed & PBKDF2-encrypted)! Save your Recovery Key: $recoveryKey",
                        showUsernamePopup = true
                    )
                }
                transitionLocalNodeIdentity(previousNodeId, assignedNodeId, displayCallsign)
                meshNetworkService.refreshUsernameInboxListener()
                broadcastUsernameClaimOnMesh(newClaim)
                refreshConversationsList()
                scheduleAccountBackupSync(immediate = true)
                onResult?.invoke(true, okMsg)
            }
        }

        val canQueryOnline = _uiState.value.isInternetEnabled || hasValidatedOsInternet()
        if (!canQueryOnline) {
            completeWithResolvedClaim(remoteClaim = null, isOnlineReachable = false)
        } else {
            _uiState.update { it.copy(isReservingUsername = true, usernameAuthStatus = "Checking @$norm...") }
            viewModelScope.launch {
                val lookup = meshNetworkService.pollUsernameClaimWithStatus(norm, allowDirectLookup = true)
                val resolvedClaim = if (
                    isRecoveryMode &&
                    lookup.claim != null &&
                    lookup.claim.pinVault.isBlank() &&
                    lookup.claim.recoveryVault.isBlank()
                ) {
                    val unlockSecret = if (cleanRecovery.isNotBlank()) {
                        TacticalE2eeManager.normalizeRecoveryKey(cleanRecovery)
                    } else {
                        cleanPin
                    }
                    val proof = TacticalE2eeManager.deriveVaultUnlockProof(norm, unlockSecret)
                    val legacyProof = TacticalE2eeManager.deriveLegacy100kVaultUnlockProof(norm, unlockSecret)
                    meshNetworkService.fetchVaultWithUnlockProof(norm, unlockProof = proof, legacyUnlockProof = legacyProof) ?: lookup.claim
                } else {
                    lookup.claim
                }
                completeWithResolvedClaim(remoteClaim = resolvedClaim, isOnlineReachable = lookup.reachable)
            }
        }
    }

    private val retiredPeerNormIds = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val lastKeyResyncSentMs = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private fun isPeerNodeRetired(rawOrNormId: String, nowMs: Long = System.currentTimeMillis()): Boolean {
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
    private fun transitionLocalNodeIdentity(previousNodeId: String, newNodeId: String, newCallsign: String) {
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

    private fun broadcastUsernameClaimOnMesh(record: com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord) {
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
    ) {
        val normFriend = TacticalE2eeManager.normalizeUsername(rawFriendUsername)
        if (!TacticalE2eeManager.isValidUsername(normFriend)) {
            val err = "Enter a valid username (3–24 characters)."
            _uiState.update { it.copy(usernameConnectStatus = err, isConnectingByUsername = false) }
            onResult?.invoke(false, err)
            return
        }
        val selfNorm = TacticalE2eeManager.normalizeUsername(_uiState.value.claimedUsername)
        if (selfNorm.isNotBlank() && normFriend == selfNorm) {
            val err = "That is your own username."
            _uiState.update { it.copy(usernameConnectStatus = err, isConnectingByUsername = false) }
            onResult?.invoke(false, err)
            return
        }

        val canQueryOnline = _uiState.value.isInternetEnabled || hasValidatedOsInternet()
        // Broadcast USERNAME_LOOKUP over BLE/Wi-Fi mesh so nearby/multi-hop peers can reply off-grid
        val lookupPkt = com.kostadinosk.pulsemesh.service.WireMeshPacket(
            packetId = "ulook_${normFriend}_${System.currentTimeMillis() and 0xFFFF}",
            srcNodeId = _uiState.value.localNodeId,
            srcCallsign = _uiState.value.operatorCallsign,
            dstNodeId = "BROADCAST",
            type = "USERNAME_LOOKUP",
            payload = normFriend,
            ttl = 5,
            hops = 0,
            senderPubKey = prefs.ecPublicKey,
            srcUsername = _uiState.value.claimedUsername
        )
        sendMeshPacket(lookupPkt)

        fun finishConnect(remoteClaim: com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord?) {
            val localClaim = prefs.getUsernameClaim(normFriend)
                ?: prefs.getAllKnownUsernameClaims().firstOrNull {
                    TacticalE2eeManager.normalizeUsername(it.username) == normFriend
                }
            val resolvedClaim = remoteClaim ?: localClaim
            val matchedPeer = peersBackingMap.values.firstOrNull {
                TacticalE2eeManager.normalizeUsername(it.callsign) == normFriend
            }
            val friendNodeId = resolvedClaim?.nodeId
                ?: matchedPeer?.id
                ?: TacticalE2eeManager.deriveNodeIdFromCallsign(normFriend)
            val friendDisplay = resolvedClaim?.displayName?.ifBlank { "@$normFriend" }
                ?: matchedPeer?.callsign
                ?: "@$normFriend"
            val friendPubKey = resolvedClaim?.publicKeyBase64?.ifBlank { null }
                ?: matchedPeer?.publicKeyBase64.orEmpty()

            if (resolvedClaim != null) {
                prefs.saveUsernameClaim(resolvedClaim)
            } else {
                prefs.saveUsernameClaim(
                    com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord(
                        username = normFriend,
                        displayName = friendDisplay,
                        nodeId = friendNodeId,
                        publicKeyBase64 = friendPubKey,
                        saltHex = "",
                        pinHash = "",
                        recoveryHash = "",
                        claimedAt = 0L
                    )
                )
            }
            if (friendPubKey.isNotBlank()) {
                val rotated = prefs.trustAndUpdatePeerPublicKey(friendNodeId, friendPubKey)
                if (rotated) {
                    securityController.resetPeerRatchetSession(friendNodeId)
                }
            }
            if (resolvedClaim != null && canQueryOnline && !_uiState.value.isInternetEnabled) {
                toggleInternetEnabled(true)
            }

            val threadId = "dm_$friendNodeId"
            val statusMsg = if (_uiState.value.isInternetEnabled || canQueryOnline) {
                if (resolvedClaim != null) {
                    "Connected to @$normFriend ($friendNodeId) via Global Relay."
                } else {
                    "DM thread ready for @$normFriend ($friendNodeId). Messages route via their personal inbox."
                }
            } else if (matchedPeer != null) {
                "Connected to @$normFriend ($friendNodeId) over local mesh."
            } else {
                "DM thread ready for @$normFriend ($friendNodeId). Enable Hybrid Internet to reach distant friends outside BLE range."
            }

            _uiState.update {
                it.copy(
                    isConnectingByUsername = false,
                    usernameConnectStatus = statusMsg,
                    selectedTabIndex = 1
                )
            }
            refreshConversationsList()
            selectThread(threadId)
            scheduleAccountBackupSync()
            triggerHaptic(45)
            onResult?.invoke(true, statusMsg)
        }

        if (!canQueryOnline) {
            finishConnect(null)
        } else {
            _uiState.update { it.copy(isConnectingByUsername = true, usernameConnectStatus = "Looking up @$normFriend...") }
            viewModelScope.launch {
                val remote = meshNetworkService.pollUsernameClaim(normFriend, allowDirectLookup = true)
                finishConnect(remote)
            }
        }
    }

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
    fun createMeshGroup(groupName: String, memberNodeIds: List<String>): MeshGroup {
        val state = _uiState.value
        val cleanName = groupName.trim().ifBlank { "Tactical Squad" }
        val groupId = "GRP-${Random.nextInt(1000, 9999)}"
        val normalizedMembers = (memberNodeIds.map { "0x${normalizeId(it)}" } + "0x${normalizeId(state.localNodeId)}")
            .filter { it.length >= 3 && it != "0x" }
            .distinct()

        val groupKeyB64 = TacticalE2eeManager.generateGroupAesKeyBase64()
        prefs.saveGroupAesKey(groupId, groupKeyB64)

        val newGroup = MeshGroup(
            groupId = groupId,
            groupName = cleanName,
            memberIds = normalizedMembers,
            createdAt = System.currentTimeMillis(),
            groupKeyBase64 = groupKeyB64
        )

        val updatedGroups = (state.meshGroups.filterNot { it.groupId == groupId } + newGroup)
        prefs.saveMeshGroups(updatedGroups)
        _uiState.update { it.copy(meshGroups = updatedGroups) }

        val threadId = "group_$groupId"
        val (outTransport, outRssi) = resolveActiveOutboundTransportAndRssi(null)
        val systemMsg = "Group \"$cleanName\" created (${normalizedMembers.size} members: ${normalizedMembers.joinToString(", ")})"
        val initPacket = MeshPacket(
            id = "grp_init_${groupId}_${System.currentTimeMillis()}",
            sourceId = state.localNodeId,
            destId = groupId,
            sourceCallsign = "${state.operatorCallsign} (Self)",
            type = PacketType.TEXT,
            content = systemMsg,
            hops = 0,
            rssiDbm = outRssi,
            transport = outTransport,
            rawHexBadge = "[$groupId | AES-256-GCM RANDOM GROUP KEY]",
            isIncoming = false,
            timestamp = System.currentTimeMillis()
        )
        persistentChatManager.savePacket(threadId, initPacket)
        refreshConversationsList()
        selectThread(threadId)

        val wrappedKeysObj = org.json.JSONObject()
        for (memberId in normalizedMembers) {
            val mNorm = normalizeId(memberId)
            if (mNorm.isBlank() || mNorm == normalizeId(state.localNodeId)) continue
            val mPub = prefs.getPeerPublicKey(memberId) ?: peersBackingMap[mNorm]?.publicKeyBase64
            if (!mPub.isNullOrBlank()) {
                TacticalE2eeManager.wrapGroupKeyForMember(
                    groupKeyBase64 = groupKeyB64,
                    myPrivateKeyBase64 = prefs.ecPrivateKey,
                    memberPublicKeyBase64 = mPub
                )?.let { wrapped ->
                    wrappedKeysObj.put(mNorm, wrapped)
                }
            }
        }

        val encryptedInvite = TacticalE2eeManager.encryptWithGroupKey(systemMsg, groupKeyB64)
            ?: return newGroup
        val inviteWire = com.kostadinosk.pulsemesh.service.WireMeshPacket(
            packetId = "ginv_${groupId}_${System.currentTimeMillis()}",
            srcNodeId = state.localNodeId,
            srcCallsign = state.operatorCallsign,
            dstNodeId = groupId,
            type = "GROUP_INVITE",
            payload = encryptedInvite,
            ttl = 7,
            hops = 0,
            lat = state.userLatitude,
            lng = state.userLongitude,
            altitude = state.barometricAltitudeMeters,
            battery = state.realBatteryPercent,
            groupId = groupId,
            groupName = cleanName,
            memberIdsCsv = normalizedMembers.joinToString(","),
            senderPubKey = prefs.ecPublicKey,
            encryptedKeysJson = wrappedKeysObj.toString()
        )
        enqueueDtnPacket(inviteWire)
        sendOmniPacket(inviteWire)
        triggerHaptic(50)
        return newGroup
    }

    private fun formatConversationPreview(rawContent: String?): String? {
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

    fun refreshConversationsList() {
        val state = _uiState.value
        val primaryPackets = persistentChatManager.getPacketsForThread("channel_primary")
        val encPackets = persistentChatManager.getPacketsForThread("channel_encrypted")

        val lastPrimary = primaryPackets.firstOrNull()
        val lastEnc = encPackets.firstOrNull()

        val convos = mutableListOf<ChatConversation>()

        // 1. Public Mesh Broadcast (ALL) & TacNet Encrypted Broadcast
        convos.add(
            ChatConversation(
                threadId = "channel_primary",
                title = "Public Mesh Broadcast (ALL)",
                isChannel = true,
                isEncrypted = false,
                lastMessageText = formatConversationPreview(lastPrimary?.content) ?: "Public broadcast mesh nominal.",
                lastTimestamp = lastPrimary?.timestamp ?: (System.currentTimeMillis() - 100000),
                unreadCount = unreadCountsByThread["channel_primary"] ?: 0,
                isPinned = true
            )
        )
        convos.add(
            ChatConversation(
                threadId = "channel_encrypted",
                title = "#TacNet-Encrypted",
                isChannel = true,
                isEncrypted = true,
                lastMessageText = formatConversationPreview(lastEnc?.content) ?: "AES-256-GCM authenticated group.",
                lastTimestamp = lastEnc?.timestamp ?: (System.currentTimeMillis() - 80000),
                unreadCount = unreadCountsByThread["channel_encrypted"] ?: 0,
                isPinned = true
            )
        )

        // 2. Custom Multi-Mesh Group Chats (MeshGroup)
        val myNorm = normalizeId(state.localNodeId)
        val persistedGroups = prefs.loadMeshGroups()
        val activeGroups = (state.meshGroups + persistedGroups).distinctBy { it.groupId }
            .filter { grp -> grp.memberIds.any { normalizeId(it) == myNorm } }

        for (grp in activeGroups) {
            val gThreadId = "group_${grp.groupId}"
            val gPackets = persistentChatManager.getPacketsForThread(gThreadId)
            val lastGMsg = gPackets.firstOrNull()
            convos.add(
                ChatConversation(
                    threadId = gThreadId,
                    title = "${grp.groupName} (${grp.memberIds.size} nodes)",
                    isChannel = false,
                    isGroup = true,
                    isEncrypted = true,
                    groupId = grp.groupId,
                    memberIds = grp.memberIds,
                    lastMessageText = formatConversationPreview(lastGMsg?.content) ?: "Multi-peer AES-256-GCM group ready.",
                    lastTimestamp = lastGMsg?.timestamp ?: grp.createdAt,
                    unreadCount = unreadCountsByThread[gThreadId] ?: 0,
                    isPinned = true,
                    isOnline = true
                )
            )
        }

        // 3. 1-on-1 Direct Chats (E2EE DMs + Connected @Usernames) — strictly NEVER allow self-chat!
        val selfNormId = normalizeId(state.localNodeId)
        val peerNodes = (state.nodes.filter { !it.isSelf } + peersBackingMap.values)
            .filter { normalizeId(it.id) != selfNormId }
            .distinctBy { normalizeId(it.id) }
            .filter { !isBlockedFakeCallsign(it.callsign) }
        val savedDmThreads = persistentChatManager.getAllThreadIds()
            .filter { it.startsWith("dm_") }
            .filter { tid ->
                val isSelfDm = normalizeId(tid.removePrefix("dm_")) == selfNormId
                if (isSelfDm) persistentChatManager.deleteThread(tid)
                !isSelfDm
            }
        val knownClaims = prefs.getAllKnownUsernameClaims().filter { claim ->
            normalizeId(claim.nodeId) != selfNormId
        }
        val allPeerIds = (
            peerNodes.map { it.id } +
                savedDmThreads.map { it.removePrefix("dm_") } +
                knownClaims.map { it.nodeId }
            )
            .filter { it.isNotBlank() && normalizeId(it) != selfNormId }
            .distinctBy { normalizeId(it) }

        val deletedDmPeerIds = prefs.getDeletedDmPeerIds()
        for (peerId in allPeerIds) {
            val threadId = "dm_$peerId"
            val normPeerId = normalizeId(peerId)
            val packets = persistentChatManager.getPacketsForThread(threadId)
            if (normPeerId in deletedDmPeerIds) {
                if (packets.isEmpty()) continue
                prefs.removeDeletedDmPeerId(peerId)
            }
            val peer = peerNodes.find { normalizeId(it.id) == normPeerId }
            val claim = prefs.findUsernameClaimByNodeId(peerId)
            val lastMsg = packets.firstOrNull()
            val candidateCallsign = peer?.callsign
                ?: claim?.let { "@${it.username}" }
                ?: lastMsg?.sourceCallsign
                ?: continue
            if (isBlockedFakeCallsign(candidateCallsign)) continue

            if (prefs.isPeerKeyChanged(peerId)) {
                prefs.acceptChangedPeerPublicKey(peerId)
                securityController.resetPeerRatchetSession(peerId)
            }
            val storedPeerKey = peer?.publicKeyBase64?.ifBlank { null }
                ?: claim?.publicKeyBase64?.ifBlank { null }
                ?: prefs.getPeerPublicKey(peerId).orEmpty()
            val safetyFp = peer?.safetyFingerprint?.ifBlank { null } ?: if (storedPeerKey.isNotBlank()) {
                TacticalE2eeManager.computePairwiseSafetyFingerprint(prefs.ecPublicKey, storedPeerKey)
            } else {
                ""
            }
            val keyWarning = false
            val displayTitle = if (claim != null && !candidateCallsign.contains("@${claim.username}")) {
                "@${claim.username} • $candidateCallsign ($peerId)"
            } else {
                "$candidateCallsign ($peerId)"
            }

            convos.add(
                ChatConversation(
                    threadId = threadId,
                    title = displayTitle,
                    isChannel = false,
                    isEncrypted = true,
                    peerNodeId = peerId,
                    peerCallsign = candidateCallsign,
                    lastMessageText = formatConversationPreview(lastMsg?.content)
                        ?: if (claim != null) {
                            "Username Inbox Ready (@${claim.username})"
                        } else if (state.isSimpleMode) {
                            "Encrypted direct chat ready."
                        } else if (safetyFp.isNotBlank()) {
                            "ECDH P-256 TOFU ($safetyFp)"
                        } else {
                            "Waiting for peer ECDH key exchange."
                        },
                    lastTimestamp = lastMsg?.timestamp ?: (if (peer != null || claim != null) System.currentTimeMillis() else 0L),
                    unreadCount = unreadCountsByThread[threadId] ?: 0,
                    isPinned = false,
                    isOnline = peer != null || (claim != null && state.isInternetEnabled),
                    safetyFingerprint = safetyFp,
                    isKeyChangedWarning = keyWarning
                )
            )
        }

        _uiState.update { current ->
            val activeThreadId = current.selectedThreadId
            val activePackets = if (activeThreadId != null) {
                persistentChatManager.getPacketsForThread(activeThreadId)
            } else {
                primaryPackets
            }
            current.copy(
                meshGroups = activeGroups,
                conversations = convos,
                activeThreadPackets = activePackets,
                packets = activePackets
            )
        }
    }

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

    fun sendMessageInThread(threadId: String, text: String) {
        if (text.isBlank()) return
        val state = _uiState.value
        val trimmed = text.trim()
        val pktId = "PKT#${(System.currentTimeMillis() and 0xFFFFFL).toString(16).uppercase()}${Random.nextInt(100, 999)}"

        val isPrimary = threadId == "channel_primary"
        val isEncChannel = threadId == "channel_encrypted"
        val isGroupChat = threadId.startsWith("group_")
        val isDm = threadId.startsWith("dm_")
        if (isDm && normalizeId(threadId.removePrefix("dm_")) == normalizeId(state.localNodeId)) {
            persistentChatManager.deleteThread(threadId)
            return
        }
        if (isDm) {
            prefs.removeDeletedDmPeerId(threadId.removePrefix("dm_"))
        }

        val groupObj = if (isGroupChat) {
            val gId = threadId.removePrefix("group_")
            state.meshGroups.find { it.groupId == gId } ?: prefs.loadMeshGroups().find { it.groupId == gId }
        } else null

        val targetDest = when {
            isPrimary -> "ALL"
            isEncChannel -> "ENC_TACNET"
            isGroupChat -> groupObj?.groupId ?: threadId.removePrefix("group_")
            isDm -> threadId.removePrefix("dm_")
            else -> "ALL"
        }

        val targetPeerNode = if (isDm) {
            peersBackingMap[normalizeId(targetDest)] ?: state.nodes.find { !it.isSelf && normalizeId(it.id) == normalizeId(targetDest) }
        } else null

        val (realOutboundTransport, realOutboundRssi) = resolveActiveOutboundTransportAndRssi(targetPeerNode)
        val recipientClaim = if (isDm) prefs.findUsernameClaimByNodeId(targetDest) else null
        val canDirectInboxOnline = state.isInternetEnabled || hasValidatedOsInternet()

        val wirePayload: String
        val badge: String
        var canTransmitWire = true
        var inboxOnlyWithoutEcdh = false
        var dmSessionFailed = false

        if (isGroupChat) {
            val groupKeyB64 = groupObj?.groupKeyBase64?.takeIf { TacticalE2eeManager.isValidGroupAesKeyBase64(it) }
                ?: prefs.getGroupAesKey(targetDest)
                ?: TacticalE2eeManager.generateGroupAesKeyBase64().also { prefs.saveGroupAesKey(targetDest, it) }
            val encGroup = TacticalE2eeManager.encryptWithGroupKey(trimmed, groupKeyB64)
            if (encGroup != null) {
                wirePayload = encGroup
                badge = "[$pktId | ${state.localNodeId}->$targetDest | GROUP AES-256-GCM]"
            } else {
                wirePayload = ""
                canTransmitWire = false
                badge = "[$pktId | GROUP KEY PENDING]"
            }
        } else if (isEncChannel || isDm) {
            if (isDm) {
                val peerPubKey = prefs.getPeerPublicKey(targetDest)
                    ?: peersBackingMap[normalizeId(targetDest)]?.publicKeyBase64
                    ?: recipientClaim?.publicKeyBase64?.takeIf { TacticalE2eeManager.isValidEcPublicKeyBase64(it) }
                    ?: ""
                when (val dmRes = securityController.encryptDmResult(targetDest, peerPubKey, trimmed)) {
                    is com.kostadinosk.pulsemesh.viewmodel.controllers.DmEncryptResult.Success -> {
                        wirePayload = dmRes.wirePayload
                        val protoTag = if (dmRes.isLegacyNoPrekey) {
                            "DOUBLE RATCHET PMDR2 | PMDR2_NO_PREKEY"
                        } else {
                            "DOUBLE RATCHET PMDR3 FS + AES-256-GCM"
                        }
                        badge = "[$pktId | ${state.localNodeId}->$targetDest | $protoTag]"
                        if (_uiState.value.dmSecurityErrorBanner.isNotEmpty()) {
                            _uiState.update { it.copy(dmSecurityErrorBanner = "") }
                        }
                    }
                    is com.kostadinosk.pulsemesh.viewmodel.controllers.DmEncryptResult.MissingKeys -> {
                        wirePayload = ""
                        canTransmitWire = false
                        inboxOnlyWithoutEcdh = false
                        badge = "[$pktId | ECDH KEY EXCHANGE PENDING]"
                        ConnectionDoctor.logEvent(
                            ConnectionDoctor.Transport.DM,
                            "DM_WAITING_KEY_EXCHANGE",
                            "Queued DM to ${ConnectionDoctor.redactId(targetDest)}: waiting for peer public key exchange"
                        )
                        _uiState.update {
                            it.copy(dmSecurityErrorBanner = "Waiting for key exchange with $targetDest (message queued; sends automatically when keys arrive)")
                        }
                        announcePublicKey(force = true)
                        requestPeerPublicKey(targetDest)
                    }
                    is com.kostadinosk.pulsemesh.viewmodel.controllers.DmEncryptResult.SessionFailed -> {
                        wirePayload = ""
                        canTransmitWire = false
                        inboxOnlyWithoutEcdh = false
                        dmSessionFailed = true
                        badge = "[$pktId | SECURE SESSION COULD NOT BE ESTABLISHED (${dmRes.exceptionClassName})]"
                        ConnectionDoctor.logEvent(
                            ConnectionDoctor.Transport.DM,
                            "DM_SESSION_FAILED",
                            "DM encryption failed for ${ConnectionDoctor.redactId(targetDest)}: ${dmRes.exceptionClassName}"
                        )
                        _uiState.update {
                            it.copy(dmSecurityErrorBanner = "${dmRes.userMessage} (${dmRes.exceptionClassName})")
                        }
                    }
                }
            } else {
                val sharedSecret = "TACNET_SHARED_SECRET_KEY_001"
                val enc = TacticalE2eeManager.encrypt(
                    plaintext = trimmed,
                    sharedSecretHex = sharedSecret,
                    senderFingerprint = state.ecFingerprint
                )
                wirePayload = "ENC:${enc.ciphertextHex}:${enc.nonceHex}:${enc.macTagHex}:${enc.senderFingerprint}"
                badge = "[$pktId | ${state.localNodeId}->$targetDest | E2EE: AES-256-GCM | TAG: ${enc.macTagHex}]"
            }
        } else {
            wirePayload = trimmed
            badge = "[$pktId | ${state.localNodeId}->ALL | Hops: 0/7 | $realOutboundTransport]"
        }

        val nowMs = System.currentTimeMillis()
        val effectiveBurnSec = state.perThreadBurnTtlMap[threadId] ?: state.messageBurnTtlSeconds
        val burnExpMs = if (effectiveBurnSec > 0) nowMs + effectiveBurnSec * 1000L else 0L
        val replyTarget = state.replyingToPacket
        val parsedVoiceNote = com.kostadinosk.pulsemesh.voice.VoiceNoteEngine.parsePayload(trimmed)
        val hasOutboundPath = canTransmitWire && (
            state.isInternetEnabled ||
                autoHotspotNegotiator.hasHighSpeedLink() ||
                state.activePeerCount > 0 ||
                offGridBleEngine.isBleHardwareReady()
            )
        val noRouteReason = if (canTransmitWire && !hasOutboundPath) {
            if (state.activePeerCount == 0 && !autoHotspotNegotiator.hasHighSpeedLink() && !state.isInternetEnabled) {
                "Peer offline (queued)"
            } else {
                "No route (queued)"
            }
        } else {
            ""
        }
        if (noRouteReason.isNotEmpty()) {
            ConnectionDoctor.logEvent(
                ConnectionDoctor.Transport.DM,
                "DM_NO_ROUTE_QUEUED",
                "Message to ${ConnectionDoctor.redactId(targetDest)} queued: $noRouteReason"
            )
        }
        val userPacket = MeshPacket(
            id = pktId,
            sourceId = state.localNodeId,
            destId = targetDest,
            sourceCallsign = "${state.operatorCallsign} (Self)",
            type = PacketType.TEXT,
            content = trimmed,
            hops = 0,
            rssiDbm = realOutboundRssi,
            transport = when {
                dmSessionFailed -> "SESSION FAILED"
                !canTransmitWire -> "Waiting for key exchange"
                noRouteReason.isNotEmpty() -> noRouteReason
                else -> realOutboundTransport
            },
            rawHexBadge = badge,
            isIncoming = false,
            isDelivered = false,
            deliveryStatus = when {
                dmSessionFailed -> "FAILED"
                !canTransmitWire -> "QUEUED"
                hasOutboundPath -> "SENT"
                else -> "QUEUED"
            },
            timestamp = nowMs,
            expiresAtMs = burnExpMs,
            replyToId = replyTarget?.id.orEmpty(),
            replyToSender = replyTarget?.sourceCallsign.orEmpty(),
            replyToPreview = replyTarget?.content?.take(80).orEmpty(),
            attachmentMime = if (parsedVoiceNote != null) "audio/pulsemesh-voicenote" else "",
            voiceDurationMs = parsedVoiceNote?.durationMs ?: 0L
        )
        if (replyTarget != null) {
            _uiState.update { it.copy(replyingToPacket = null) }
        }

        // Immediately display the message in the sender's chat list
        persistentChatManager.savePacket(threadId, userPacket)
        refreshConversationsList()
        scheduleAccountBackupSync()
        triggerHaptic(30)

        if (!canTransmitWire) {
            // If a DM is waiting for a peer's ECDH public key and we have Internet, auto-fetch the peer's claim & flush
            if (isDm && recipientClaim != null && canDirectInboxOnline) {
                viewModelScope.launch(Dispatchers.IO) {
                    val fetched = meshNetworkService.pollUsernameClaim(recipientClaim.username, allowDirectLookup = true)
                    if (fetched != null && TacticalE2eeManager.isValidEcPublicKeyBase64(fetched.publicKeyBase64)) {
                        prefs.saveUsernameClaim(fetched)
                        val rotated = prefs.trustAndUpdatePeerPublicKey(targetDest, fetched.publicKeyBase64)
                        if (rotated) {
                            securityController.resetPeerRatchetSession(targetDest)
                        }
                        withContext(Dispatchers.Main) {
                            flushPendingKeyExchangeDmsForPeer(targetDest)
                        }
                    }
                }
            }
            return
        }

        val wirePacket = com.kostadinosk.pulsemesh.service.WireMeshPacket(
            packetId = pktId,
            srcNodeId = state.localNodeId,
            srcCallsign = state.operatorCallsign,
            dstNodeId = targetDest,
            type = when {
                isGroupChat -> "GROUP_CHAT"
                isDm -> "E2EE_DM"
                else -> "CHAT"
            },
            payload = wirePayload,
            lat = state.userLatitude,
            lng = state.userLongitude,
            altitude = state.barometricAltitudeMeters,
            battery = state.realBatteryPercent,
            sourceTransport = realOutboundTransport,
            rssiDbm = realOutboundRssi,
            groupId = if (isGroupChat) targetDest else "",
            groupName = groupObj?.groupName ?: "",
            memberIdsCsv = groupObj?.memberIds?.joinToString(",") ?: "",
            senderPubKey = if (isDm || isGroupChat) prefs.ecPublicKey else "",
            srcUsername = state.claimedUsername,
            dstUsername = recipientClaim?.username ?: ""
        )

        pendingChatAcks[pktId] = false
        if (!inboxOnlyWithoutEcdh) {
            enqueueDtnPacket(wirePacket)
            sendOmniPacket(wirePacket)
        }
        if (isDm && recipientClaim != null && canDirectInboxOnline) {
            if (!state.isInternetEnabled) {
                toggleInternetEnabled(true)
            }
            meshNetworkService.sendDirectPacketToUsername(
                recipientClaim.username,
                wirePacket,
                allowDirectSend = true
            )
        }
        if (isPrimary && trimmed.length <= 10) {
            offGridBleEngine.broadcastShortChatInScanResponse(trimmed)
        }
        // Reliable multi-chunk BLE delivery for longer Voice Notes (> 1.4 KB) when on pure BLE without Wi-Fi/Internet
        val isPureOffGridBle = !state.isInternetEnabled &&
            !hasValidatedOsInternet() &&
            !autoHotspotNegotiator.hasHighSpeedLink() &&
            !offGridBleEngine.hasActiveL2capChannel()
        if (parsedVoiceNote != null && wirePayload.length > 1400 && isPureOffGridBle) {
            val chunkBytes = wirePayload.toByteArray(Charsets.UTF_8)
            val vnChunks = chunkedFileTransferManager.startOutboundTransfer(
                transferId = pktId,
                threadId = threadId,
                targetNodeId = targetDest,
                fileName = "voicenote_$pktId.pmvn",
                mimeType = "audio/pulsemesh-voicenote",
                rawBytes = chunkBytes,
                chunkSize = 1024
            )
            viewModelScope.launch(Dispatchers.IO) {
                for (cPkt in vnChunks) {
                    sendMeshPacket(
                        cPkt.copy(
                            srcNodeId = state.localNodeId,
                            srcCallsign = state.operatorCallsign,
                            senderPubKey = prefs.ecPublicKey
                        )
                    )
                    delay(65L)
                }
            }
        }

        // Progressive Multi-Radio Automatic Retry (1.2s, 3.2s, 6.0s): escalates across ALL active radios without cancelling failover
        viewModelScope.launch(Dispatchers.IO) {
            val retryDelays = longArrayOf(1_200L, 2_000L, 2_800L)
            for (waitMs in retryDelays) {
                delay(waitMs)
                if (pendingChatAcks[pktId] == true) break
                val cur = _uiState.value
                val hasActiveRoute = cur.activePeerCount > 0 || cur.isInternetEnabled || autoHotspotNegotiator.hasHighSpeedLink() || hasValidatedOsInternet()
                if (!hasActiveRoute) break
                if (!inboxOnlyWithoutEcdh) {
                    sendPacketAllTransports(wirePacket)
                }
                if (isDm && recipientClaim != null && (cur.isInternetEnabled || hasValidatedOsInternet())) {
                    meshNetworkService.sendDirectPacketToUsername(
                        recipientClaim.username,
                        wirePacket,
                        allowDirectSend = true
                    )
                }
            }
        }
    }

    /**
     * Retries transmitting an outgoing chat message that has not yet received a `CHAT_ACK` delivery receipt.
     */
    fun retrySendChatPacket(packet: MeshPacket, forceReencryptDm: Boolean = false) {
        if (packet.isIncoming) return
        if (!forceReencryptDm && packet.isDelivered) return
        val state = _uiState.value
        val existingDtn = dtnController.activeBundles().find { it.packetId == packet.id }
        if (existingDtn != null && !forceReencryptDm && existingDtn.type != "E2EE_DM") {
            pendingChatAcks[packet.id] = false
            announcePublicKey(force = true)
            sendOmniPacket(existingDtn)
            viewModelScope.launch(Dispatchers.IO) {
                delay(750L)
                if (pendingChatAcks[packet.id] != true) {
                    sendOmniPacket(existingDtn)
                }
            }
            triggerHaptic(45)
            return
        }

        // Re-construct and re-encrypt with the peer's latest public key / Double Ratchet state
        val threadId = when {
            packet.destId.equals("ALL", ignoreCase = true) || packet.destId.equals("BROADCAST", ignoreCase = true) -> "channel_primary"
            packet.destId.equals("ENC_TACNET", ignoreCase = true) -> "channel_encrypted"
            state.meshGroups.any { it.groupId == packet.destId } || prefs.loadMeshGroups().any { it.groupId == packet.destId } -> "group_${packet.destId}"
            packet.destId.isNotBlank() -> {
                persistentChatManager.getAllThreadIds().firstOrNull { tid ->
                    tid.startsWith("dm_") && normalizeId(tid.removePrefix("dm_")) == normalizeId(packet.destId)
                } ?: "dm_${packet.destId}"
            }
            else -> state.selectedThreadId ?: "channel_primary"
        }
        val isGroupChat = threadId.startsWith("group_")
        val isDm = threadId.startsWith("dm_")
        if (isDm && normalizeId(threadId.removePrefix("dm_")) == normalizeId(state.localNodeId)) {
            persistentChatManager.deleteThread(threadId)
            return
        }
        if (isDm) {
            prefs.removeDeletedDmPeerId(threadId.removePrefix("dm_"))
        }
        val targetDest = packet.destId.ifBlank {
            if (isDm) threadId.removePrefix("dm_") else "ALL"
        }
        val groupObj = if (isGroupChat) {
            state.meshGroups.find { it.groupId == targetDest } ?: prefs.loadMeshGroups().find { it.groupId == targetDest }
        } else null

        val wirePayload: String? = when {
            isGroupChat -> {
                val groupKeyB64 = groupObj?.groupKeyBase64?.takeIf { TacticalE2eeManager.isValidGroupAesKeyBase64(it) }
                    ?: prefs.getGroupAesKey(targetDest)
                if (!groupKeyB64.isNullOrBlank()) {
                    TacticalE2eeManager.encryptWithGroupKey(packet.content, groupKeyB64)
                } else null
            }
            isDm -> {
                val peerPubKey = prefs.getPeerPublicKey(targetDest)
                    ?: peersBackingMap[normalizeId(targetDest)]?.publicKeyBase64?.takeIf { it.isNotBlank() }
                    ?: prefs.findUsernameClaimByNodeId(targetDest)?.publicKeyBase64?.takeIf { it.isNotBlank() }
                    ?: ""
                when (val dmRes = securityController.encryptDmResult(targetDest, peerPubKey, packet.content)) {
                    is com.kostadinosk.pulsemesh.viewmodel.controllers.DmEncryptResult.Success -> {
                        if (_uiState.value.dmSecurityErrorBanner.isNotEmpty()) {
                            _uiState.update { it.copy(dmSecurityErrorBanner = "") }
                        }
                        dmRes.wirePayload
                    }
                    is com.kostadinosk.pulsemesh.viewmodel.controllers.DmEncryptResult.MissingKeys -> {
                        announcePublicKey(force = true)
                        null
                    }
                    is com.kostadinosk.pulsemesh.viewmodel.controllers.DmEncryptResult.SessionFailed -> {
                        _uiState.update {
                            it.copy(dmSecurityErrorBanner = "${dmRes.userMessage} (${dmRes.exceptionClassName})")
                        }
                        null
                    }
                }
            }
            threadId == "channel_encrypted" -> {
                val enc = TacticalE2eeManager.encrypt(
                    plaintext = packet.content,
                    sharedSecretHex = "TACNET_SHARED_SECRET_KEY_001",
                    senderFingerprint = state.ecFingerprint
                )
                "ENC:${enc.ciphertextHex}:${enc.nonceHex}:${enc.macTagHex}:${enc.senderFingerprint}"
            }
            else -> packet.content
        }

        if (!wirePayload.isNullOrBlank()) {
            val (realOutboundTransport, realOutboundRssi) = resolveActiveOutboundTransportAndRssi(
                peersBackingMap[normalizeId(targetDest)]
            )
            val refreshedBadge = when {
                isGroupChat -> "[${packet.id} | ${state.localNodeId}->$targetDest | GROUP AES-256-GCM]"
                isDm -> "[${packet.id} | ${state.localNodeId}->$targetDest | DOUBLE RATCHET E2EE]"
                threadId == "channel_encrypted" -> "[${packet.id} | ${state.localNodeId}->$targetDest | E2EE: AES-256-GCM]"
                else -> "[${packet.id} | ${state.localNodeId}->ALL | $realOutboundTransport]"
            }
            if (persistentChatManager.updatePacketTransportBadge(threadId, packet.id, realOutboundTransport, refreshedBadge)) {
                refreshConversationsList()
            }
            val recipientClaim = if (isDm) prefs.findUsernameClaimByNodeId(targetDest) else null
            val wirePkt = com.kostadinosk.pulsemesh.service.WireMeshPacket(
                packetId = packet.id,
                srcNodeId = state.localNodeId,
                srcCallsign = state.operatorCallsign,
                dstNodeId = targetDest,
                type = when {
                    isGroupChat -> "GROUP_CHAT"
                    isDm -> "E2EE_DM"
                    else -> "CHAT"
                },
                payload = wirePayload,
                lat = state.userLatitude,
                lng = state.userLongitude,
                altitude = state.barometricAltitudeMeters,
                battery = state.realBatteryPercent,
                sourceTransport = realOutboundTransport,
                rssiDbm = realOutboundRssi,
                groupId = if (isGroupChat) targetDest else "",
                groupName = groupObj?.groupName ?: "",
                memberIdsCsv = groupObj?.memberIds?.joinToString(",") ?: "",
                senderPubKey = if (isDm || isGroupChat) prefs.ecPublicKey else "",
                srcUsername = state.claimedUsername,
                dstUsername = recipientClaim?.username ?: ""
            )
            pendingChatAcks[packet.id] = false
            dtnController.onCustodyAckReceived(packet.id)
            enqueueDtnPacket(wirePkt)
            sendOmniPacket(wirePkt)
            val canDirectInboxOnline = state.isInternetEnabled || hasValidatedOsInternet()
            if (isDm && recipientClaim != null && canDirectInboxOnline) {
                meshNetworkService.sendDirectPacketToUsername(
                    recipientClaim.username,
                    wirePkt,
                    allowDirectSend = true
                )
            }
            viewModelScope.launch(Dispatchers.IO) {
                delay(750L)
                if (pendingChatAcks[packet.id] != true) {
                    sendOmniPacket(wirePkt)
                    if (isDm && recipientClaim != null && (_uiState.value.isInternetEnabled || hasValidatedOsInternet())) {
                        meshNetworkService.sendDirectPacketToUsername(
                            recipientClaim.username,
                            wirePkt,
                            allowDirectSend = true
                        )
                    }
                }
            }
        }
        if (!forceReencryptDm) {
            triggerHaptic(45)
        }
    }

    private fun resyncUndeliveredOutgoingDmsForPeer(peerNodeId: String, targetPacketId: String = "") {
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
    private fun flushPendingKeyExchangeDmsForPeer(peerNodeId: String) {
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
    ) {
        val state = _uiState.value
        val unifiedJson = org.json.JSONObject().apply {
            put("id", packet.packetId)
            put("type", packet.type)
            put("srcId", packet.srcNodeId)
            put("srcName", packet.srcCallsign.take(12))
            put("dstId", packet.dstNodeId)
            put("ttl", packet.ttl)
            put("hops", packet.hops)
            put("payload", packet.payload)
        }.toString()

        // 1. Local Hotspot UDP (45888): send zero-bloat raw binary "PA" frame for ADPCM8K payloads
        if (!skipWebPortalNotify && pulseMeshWebServer.isRunning() && packet.payload.isNotBlank()) {
            val vSeq = webVoiceSeqCounter.incrementAndGet()
            latestWebVoiceFrame = Triple(vSeq, packet.srcNodeId to packet.srcCallsign, packet.payload)
            pulseMeshWebServer.notifyVoiceFrame(
                packet.srcNodeId,
                packet.srcCallsign,
                packet.payload,
                isCallAudio = packet.type == "CALL_AUDIO" || state.duplexCallState.isInCall
            )
        }
        if (packet.payload.startsWith("ADPCM8K:")) {
            val rawAdpcm = runCatching {
                android.util.Base64.decode(packet.payload.removePrefix("ADPCM8K:"), android.util.Base64.DEFAULT)
            }.getOrNull()
            if (rawAdpcm != null && rawAdpcm.size > 4) {
                val parsedSeq = extractVoiceSeqFromPacketId(packet.packetId)
                val seq = parsedSeq ?: (audioFrameSeqCounter.get() and 0xFFFF)
                val paFrame = com.kostadinosk.pulsemesh.service.TacticalAudioService.packBinaryAdpcmVoiceFrame(
                    srcNodeId = packet.srcNodeId,
                    dstNodeId = packet.dstNodeId,
                    seq = seq,
                    adpcmBytes = rawAdpcm
                )
                autoHotspotNegotiator.sendBinaryVoiceUdpPacket(paFrame, jsonTcpFallback = unifiedJson)
            } else {
                autoHotspotNegotiator.sendVoiceUdpPacket(unifiedJson)
            }
        } else {
            autoHotspotNegotiator.sendVoiceUdpPacket(unifiedJson)
        }

        // 2. Hybrid Internet Relay (ntfy.sh + direct @username inbox) ONLY when Internet Enabled
        if (state.isInternetEnabled) {
            meshNetworkService.broadcastAudioPacket(packet)
            if (!packet.dstNodeId.equals("ALL", ignoreCase = true) &&
                !packet.dstNodeId.equals("BROADCAST", ignoreCase = true) &&
                packet.dstNodeId.isNotBlank()
            ) {
                val peerUser = resolveUsernameForNodeId(packet.dstNodeId)
                if (peerUser.isNotBlank()) {
                    meshNetworkService.sendDirectPacketToUsername(peerUser, packet, allowDirectSend = true)
                }
            }
        }

        // 3. Primary BLE L2CAP / GATT (0000CAFF) 1-slot latest-frame voice channel if Hotspot isn't actively delivering
        // or if a BLE L2CAP CoC voice stream is open. Downshifts to Long-Range 4kHz when BLE RSSI < -80 dBm.
        if (!autoHotspotNegotiator.hasActiveVoiceDeliveryPath() || offGridBleEngine.hasActiveL2capChannel()) {
            val peerRssi = offGridBleEngine.getPeerRssiDbm(packet.dstNodeId)
            val useLongRangeLowBitrate = peerRssi < -80 && !offGridBleEngine.hasActiveL2capChannel()
            val blePacket = if (packet.payload.startsWith("ADPCM8K:") && !useLongRangeLowBitrate) {
                packet.copy(ttl = packet.ttl.coerceAtLeast(2))
            } else {
                runCatching {
                    val rawPayload = packet.payload
                    val pcm8k = if (rawPayload.startsWith("ADPCM8K:")) {
                        val adpcmBytes = android.util.Base64.decode(rawPayload.removePrefix("ADPCM8K:"), android.util.Base64.DEFAULT)
                        com.kostadinosk.pulsemesh.service.TacticalAudioService.decodeImaAdpcm8kHz(adpcmBytes)
                    } else {
                        val rawBytes = android.util.Base64.decode(rawPayload, android.util.Base64.DEFAULT)
                        if (rawBytes.size == com.kostadinosk.pulsemesh.service.TacticalAudioService.VOICE_SLICE_SAMPLES_160MS) {
                            com.kostadinosk.pulsemesh.service.TacticalAudioService.decodeMuLawToPcm16(rawBytes)
                        } else {
                            ShortArray(0)
                        }
                    }
                    if (pcm8k.isNotEmpty()) {
                        val compact640 = com.kostadinosk.pulsemesh.service.TacticalAudioService.encode160msVoiceMuLaw640(pcm8k)
                        val compactB64 = android.util.Base64.encodeToString(compact640, android.util.Base64.NO_WRAP)
                        packet.copy(payload = compactB64, ttl = packet.ttl.coerceAtLeast(2))
                    } else {
                        packet.copy(ttl = packet.ttl.coerceAtLeast(2))
                    }
                }.getOrDefault(packet.copy(ttl = packet.ttl.coerceAtLeast(2)))
            }
            offGridBleEngine.sendVoiceFrameIfBleIdle(blePacket)
        }
    }

    /**
     * Unified Line-Delimited JSON Mesh Packet Dispatcher:
     * Transmits simultaneously across:
     * 1. Bidirectional BLE GATT (`0000CAFF`, strictly serialized and callback-synchronized; excludes HEARTBEAT/GPS_BEACON)
     * 2. Hotspot / P2P TCP (`Socket(peerIp, 45889)`) and UDP (`DatagramSocket(45888)`)
     * 3. Hybrid Internet (`ntfy.sh`, ONLY when `isInternetEnabled == true`)
     */
    fun sendMeshPacket(packet: com.kostadinosk.pulsemesh.service.WireMeshPacket) {
        if (packet.type == "VOICE" || packet.type == "VOICE_STREAM" || packet.type == "CALL_AUDIO" || packet.type == "VOICE_PTT") {
            sendVoiceAudioPacket(packet)
            return
        }
        val state = _uiState.value
        val gpsAcc = packet.accuracy ?: gpsService.gpsState.value.accuracy
        val (outLat, outLng) = if (state.locationShareMode == LocationShareMode.OFF) {
            Pair(0.0, 0.0)
        } else if (packet.lat != null && packet.lng != null) {
            com.kostadinosk.pulsemesh.service.OffGridBleMeshEngine.applyLocationShareMode(packet.lat, packet.lng, state.locationShareMode)
        } else {
            Pair(null, null)
        }
        val isLocalGateway = state.isInternetEnabled && state.internetGatewayBridgeEnabled && hasValidatedOsInternet()
        val effectiveIsGateway = packet.isGateway || (normalizeId(packet.srcNodeId) == normalizeId(state.localNodeId) && isLocalGateway)

        val baseFiltered = packet.copy(
            lat = outLat,
            lng = outLng,
            accuracy = gpsAcc,
            altitude = packet.altitude ?: state.barometricAltitudeMeters,
            isGateway = effectiveIsGateway,
            senderPubKey = if (
                packet.senderPubKey.isBlank() &&
                normalizeId(packet.srcNodeId) == normalizeId(state.localNodeId) &&
                com.kostadinosk.pulsemesh.service.SignedMeshPacketGuard.isCriticalSignedType(packet.type)
            ) {
                prefs.ecPublicKey
            } else {
                packet.senderPubKey
            }
        )
        val filteredPacket = if (
            baseFiltered.headerSig.isBlank() &&
            normalizeId(baseFiltered.srcNodeId) == normalizeId(state.localNodeId) &&
            com.kostadinosk.pulsemesh.service.SignedMeshPacketGuard.isCriticalSignedType(baseFiltered.type) &&
            prefs.ecPrivateKey.isNotBlank()
        ) {
            com.kostadinosk.pulsemesh.service.SignedMeshPacketGuard.signPacketHeader(
                packet = baseFiltered,
                privateKeyB64 = prefs.ecPrivateKey
            )
        } else {
            baseFiltered
        }

        val availableTiers = LinkedHashSet<com.kostadinosk.pulsemesh.service.LinkCostRouter.TransportTier>().apply {
            if (autoHotspotNegotiator.isWifiAwareRuntimeAvailable && autoHotspotNegotiator.hasHighSpeedLink()) {
                add(com.kostadinosk.pulsemesh.service.LinkCostRouter.TransportTier.WIFI_AWARE)
            }
            if (autoHotspotNegotiator.hasHighSpeedLink()) {
                add(com.kostadinosk.pulsemesh.service.LinkCostRouter.TransportTier.WIFI_DIRECT_OR_HOTSPOT)
            }
            if (offGridBleEngine.hasActiveL2capChannel()) {
                add(com.kostadinosk.pulsemesh.service.LinkCostRouter.TransportTier.BLE_L2CAP)
            }
            add(com.kostadinosk.pulsemesh.service.LinkCostRouter.TransportTier.BLE_GATT)
            if (state.loraBridgeState.isConnected) {
                add(com.kostadinosk.pulsemesh.service.LinkCostRouter.TransportTier.LORA)
            }
            if (state.isInternetEnabled) {
                add(com.kostadinosk.pulsemesh.service.LinkCostRouter.TransportTier.RELAY)
            }
            if (state.bell202ModemEnabled) {
                add(com.kostadinosk.pulsemesh.service.LinkCostRouter.TransportTier.ACOUSTIC)
            }
        }
        val plan = linkCostRouter.planRoute(
            packet = filteredPacket,
            availableTiers = availableTiers
        )

        if (plan.useCompactBinary) {
            val compactSize = CompactMeshProtocol.encodeCompact(filteredPacket).size
            val canonicalJsonSize = CompactMeshProtocol.toCanonicalJson(filteredPacket).toByteArray(Charsets.UTF_8).size
            linkCostRouter.recordBinarySavings(canonicalJsonSize, compactSize)
        }

        if (plan.fanOutAll) {
            // Emergency SOS, Live Call Signaling, or Mesh Broadcast: fan out across all active radios
            offGridBleEngine.broadcastPacketChunked(filteredPacket, useCompactBinary = plan.useCompactBinary)
            autoHotspotNegotiator.sendCompactPacket(filteredPacket, useCompactBinary = plan.useCompactBinary)
            if (state.isInternetEnabled) {
                meshNetworkService.broadcastPacket(filteredPacket)
            }
            if (loraBridge.state.value.isConnected && filteredPacket.payload.isNotBlank() &&
                com.kostadinosk.pulsemesh.service.MeshtasticWireCodec.isEligibleForLora(filteredPacket.type)
            ) {
                loraBridge.sendEncryptedPrivatePayload(
                    filteredPacket.type,
                    filteredPacket.payload.toByteArray(Charsets.UTF_8)
                )
            }
        } else {
            // Directed DM / peer-specific packet: send on lowest-cost link first, escalate on ACK timeout
            val primaryTier = plan.orderedTiers.first()
            packetPrimaryTierMap[filteredPacket.packetId] = primaryTier
            dispatchPacketOnTier(primaryTier, filteredPacket, plan.useCompactBinary, state.isInternetEnabled)

            val needsAckFailover = filteredPacket.packetId.isNotBlank() &&
                (filteredPacket.type == "CHAT" || filteredPacket.type == "E2EE_DM" || filteredPacket.type == "GROUP_CHAT") &&
                plan.orderedTiers.size > 1
            if (needsAckFailover) {
                pendingAckFailoverJobs.remove(filteredPacket.packetId)?.cancel()
                val backupTiers = plan.orderedTiers.drop(1)
                pendingAckFailoverJobs[filteredPacket.packetId] = viewModelScope.launch(Dispatchers.IO) {
                    var failedTier = primaryTier
                    for (nextTier in backupTiers) {
                        delay(2_200L)
                        if (pendingChatAcks[filteredPacket.packetId] == true) break
                        linkCostRouter.recordDeliveryTimeout(filteredPacket.dstNodeId, failedTier)
                        packetPrimaryTierMap[filteredPacket.packetId] = nextTier
                        dispatchPacketOnTier(
                            nextTier,
                            filteredPacket,
                            useCompactBinary = plan.useCompactBinary,
                            isInternetEnabled = _uiState.value.isInternetEnabled
                        )
                        refreshRouterTelemetry("Failover -> ${nextTier.label}")
                        failedTier = nextTier
                    }
                    pendingAckFailoverJobs.remove(filteredPacket.packetId)
                }
            }
        }

        refreshRouterTelemetry(plan.reason)

        // 4. Wi-Fi Direct Embedded Web Portal SSE + WebSocket Push
        pulseMeshWebServer.notifyStateChanged()
    }

    /**
     * Fans out an unacknowledged chat retry across EVERY active transport (BLE, Wi-Fi/Hotspot, Internet Relay, LoRa)
     * without cancelling pending link-cost failover telemetry.
     */
    private fun sendPacketAllTransports(packet: com.kostadinosk.pulsemesh.service.WireMeshPacket) {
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
    private fun sendReadReceiptsForDmThread(threadId: String) {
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

    private fun dispatchPacketOnTier(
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

    private fun mapTransportToTier(sourceTransport: String): com.kostadinosk.pulsemesh.service.LinkCostRouter.TransportTier {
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

    private fun refreshRouterTelemetry(lastRouteReason: String? = null) {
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
    private fun handleIncomingRawJson(
        rawJson: String,
        sourceTransportHint: String = "",
        realRssiHint: Int? = null
    ) {
        if (com.kostadinosk.pulsemesh.service.CompactMeshProtocol.isCompactLine(rawJson)) {
            val decoded = com.kostadinosk.pulsemesh.service.CompactMeshProtocol.decodeLineAuto(
                rawJson,
                sourceTransport = sourceTransportHint.ifBlank { "WI-FI PMB2" }
            )
            if (decoded != null) {
                handleIncomingPacket(decoded.copy(rssiDbm = realRssiHint ?: decoded.rssiDbm))
            }
            return
        }
        runCatching {
            val root = org.json.JSONObject(rawJson)
            val type = root.optString("type").ifBlank { root.optString("t") }
            val src = root.optString("srcId")
                .ifBlank { root.optString("src") }
                .ifBlank { root.optString("srcNodeId") }
            val srcName = root.optString("srcName")
                .ifBlank { root.optString("cs") }
                .ifBlank { root.optString("srcCallsign", "") }
            val dst = root.optString("dstId")
                .ifBlank { root.optString("dst") }
                .ifBlank { root.optString("dstNodeId", "ALL") }
            val payloadStr = root.optString("payload").ifBlank { root.optString("p", "") }

            if (type == "HOTSPOT_INFO" || type == "HOTSPOT_AUTO_JOIN" || type == "HOTSPOT_CREDENTIALS") {
                val inner = runCatching { org.json.JSONObject(payloadStr) }.getOrNull() ?: root
                val ssid = inner.optString("ssid").ifBlank { root.optString("ssid") }
                val pass = inner.optString("passphrase")
                    .ifBlank { inner.optString("pass") }
                    .ifBlank { root.optString("passphrase") }
                val hostIp = inner.optString("hostIp")
                    .ifBlank { inner.optString("ip") }
                    .ifBlank { root.optString("hostIp", "192.168.49.1") }
                if (src.isNotBlank() && normalizeId(src) != normalizeId(_uiState.value.localNodeId)) {
                    val normPeer = normalizeId(src)
                    peersBackingMap[normPeer]?.let { existing ->
                        peersBackingMap[normPeer] = existing.copy(
                            hotspotSsid = ssid.ifBlank { existing.hotspotSsid },
                            hotspotPass = pass.ifBlank { existing.hotspotPass },
                            ipAddress = hostIp.ifBlank { existing.ipAddress },
                            isHotspotHost = true
                        )
                    }
                    autoHotspotNegotiator.handleHotspotAutoJoin(src, ssid, pass, hostIp)
                }
            }

            val parsedAcc = when {
                root.has("acc") -> root.getDouble("acc").toFloat()
                root.has("accuracy") -> root.getDouble("accuracy").toFloat()
                else -> null
            }

            val packet = com.kostadinosk.pulsemesh.service.WireMeshPacket(
                packetId = root.optString("id").ifBlank { root.optString("packetId", "pkt_${System.currentTimeMillis()}") },
                srcNodeId = src,
                srcCallsign = srcName,
                dstNodeId = dst,
                type = type.ifBlank { "HEARTBEAT" },
                payload = payloadStr,
                ttl = root.optInt("ttl", 7),
                hops = root.optInt("hops", 0),
                lat = if (root.has("lat")) root.getDouble("lat") else null,
                lng = if (root.has("lng")) root.getDouble("lng") else null,
                altitude = if (root.has("alt")) root.getDouble("alt") else if (root.has("altitude")) root.getDouble("altitude") else null,
                accuracy = parsedAcc,
                battery = if (root.has("bat")) root.getInt("bat") else if (root.has("battery")) root.getInt("battery") else null,
                timestamp = root.optLong("ts", root.optLong("timestamp", System.currentTimeMillis())),
                sourceTransport = sourceTransportHint,
                rssiDbm = realRssiHint,
                groupId = root.optString("groupId", ""),
                groupName = root.optString("groupName", ""),
                memberIdsCsv = root.optString("memberIds", ""),
                senderPubKey = root.optString("pk", "").ifBlank { root.optString("senderPubKey", "") },
                encryptedKeysJson = root.optString("ekeys", "").ifBlank { root.optString("encryptedKeys", "") },
                srcUsername = root.optString("su", ""),
                dstUsername = root.optString("du", ""),
                isGateway = root.optBoolean("gw", false)
            )
            viewModelScope.launch(Dispatchers.Main) {
                handleIncomingPacket(packet)
            }
        }
    }

    private val seenIncomingPacketIds: MutableSet<String> =
        java.util.Collections.synchronizedSet(LinkedHashSet())
    private val relayedPacketIds: MutableSet<String> =
        java.util.Collections.synchronizedSet(LinkedHashSet())
    private val seenVoiceFrameKeys = LinkedHashMap<String, Long>(256, 0.75f, false)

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

    private fun forgetSeenPacketId(packetId: String) {
        if (packetId.isBlank()) return
        synchronized(seenIncomingPacketIds) {
            seenIncomingPacketIds.remove(packetId)
        }
        synchronized(relayedPacketIds) {
            relayedPacketIds.remove(packetId)
        }
    }

    private fun isDmDecryptionErrorPlaceholder(text: String): Boolean {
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
    ): com.kostadinosk.pulsemesh.service.WireMeshPacket? {
        val normSrc = normalizeId(packet.srcNodeId)
        val normSelf = normalizeId(selfNodeId)
        val normDst = normalizeId(packet.dstNodeId)
        if (normSrc.isBlank() || normSrc == normSelf) return null
        if (packet.ttl <= 1) return null
        if (packet.packetId.startsWith("ble_") || packet.packetId.startsWith("udp_hb_")) return null

        // Do not relay unicast packets that have already reached their final destination (self),
        // and never flood-relay broadcast CHAT_ACK packets.
        val isBroadcastDst = normDst.isBlank() || normDst == "ALL" || normDst == "BROADCAST"
        if ((packet.type == "CHAT_ACK" || packet.type == "CHAT_READ") && (isBroadcastDst || normDst == normSelf)) return null
        if ((packet.type == "E2EE_DM" || packet.type == "TILE_REQ" || packet.type == "KEY_RESYNC") && normDst == normSelf) return null

        val allowedRelayType = packet.type == "CHAT" ||
            packet.type == "E2EE_DM" ||
            packet.type == "CHAT_ACK" ||
            packet.type == "CHAT_READ" ||
            packet.type == "GROUP_INVITE" ||
            packet.type == "GROUP_CHAT" ||
            packet.type == "GROUP_LEAVE" ||
            packet.type == "WAYPOINT" ||
            packet.type == "SOS" ||
            packet.type == "SOS_CLEAR" ||
            packet.type == "QUICK_STATUS" ||
            packet.type == "REACTION" ||
            packet.type == "WEATHER_ALERT" ||
            packet.type == "CALL_RING" ||
            packet.type == "CALL_RINGING" ||
            packet.type == "CALL_BUSY" ||
            packet.type == "GROUP_CALL_INVITE" ||
            packet.type == "CALL_INVITE" ||
            packet.type == "CALL_ACCEPT" ||
            packet.type == "CALL_ACCEPT_ACK" ||
            packet.type == "CALL_END" ||
            packet.type == "CALL_DECLINE" ||
            packet.type == "WEBRTC_SIGNAL" ||
            packet.type == "WEBRTC_OFFER" ||
            packet.type == "WEBRTC_ANSWER" ||
            packet.type == "WEBRTC_ICE" ||
            packet.type == "KEY_REQ" ||
            packet.type == "KEY_ANNOUNCE" ||
            packet.type == "KEY_RESYNC" ||
            packet.type == "USERNAME_CLAIM" ||
            packet.type == "USERNAME_LOOKUP" ||
            packet.type == "NODE_REPLACED" ||
            packet.type == "TILE_REQ"
        if (!allowedRelayType) return null

        if (packet.type == "KEY_RESYNC") {
            forgetSeenPacketId(packet.payload.trim())
        }

        synchronized(relayedPacketIds) {
            if (packet.packetId.isNotBlank() && !relayedPacketIds.add(packet.packetId)) {
                return null
            }
            while (relayedPacketIds.size > 2000) {
                val iter = relayedPacketIds.iterator()
                if (iter.hasNext()) {
                    iter.next()
                    iter.remove()
                } else break
            }
        }

        // Per-source flood rate limiter: max 5 relayed packets per second per normalized srcId
        val nowMs = System.currentTimeMillis()
        val rateWindow = relayRateMap.getOrPut(normSrc) { mutableListOf() }
        synchronized(rateWindow) {
            val iter = rateWindow.iterator()
            while (iter.hasNext()) {
                if (nowMs - iter.next() > 1000L) {
                    iter.remove()
                }
            }
            if (rateWindow.size >= 5) {
                return null
            }
            rateWindow.add(nowMs)
        }
        return packet.copy(ttl = packet.ttl - 1, hops = packet.hops + 1)
    }

    private val voiceRelayRateMap = java.util.concurrent.ConcurrentHashMap<String, MutableList<Long>>()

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

    private fun isWifiAwareHardwareSupported(): Boolean {
        val hwReport = _uiState.value.hardwareReport
        if (hwReport != null) {
            return hwReport.wifiAwareSupported && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        }
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            runCatching {
                getApplication<Application>().packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_WIFI_AWARE)
            }.getOrDefault(false)
    }

    private fun escalateCallLinkToHighSpeedWifi(targetPeerId: String) {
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
        val state = _uiState.value
        val normSrc = normalizeId(packet.srcNodeId)
        val normSelf = normalizeId(state.localNodeId)
        // Strictly ignore our own packets, retired pre-login ghost nodes, blank node IDs, and blocked fake/server callsigns
        if (normSrc.isBlank() || normSrc == normSelf) return
        if (packet.type != "NODE_REPLACED" && packet.type != "USERNAME_CLAIM" && isPeerNodeRetired(normSrc)) return
        if (packet.srcCallsign.isNotBlank() && isBlockedFakeCallsign(packet.srcCallsign)) return

        // Task 4: Per-source flood rate limiting and cryptographic header verification for SOS, location & call signaling
        if (packet.type != "VOICE" && packet.type != "CALL_AUDIO" && packet.type != "VOICE_STREAM") {
            if (!floodController.allowFromSource(normSrc)) return
        }
        if (com.kostadinosk.pulsemesh.service.SignedMeshPacketGuard.isCriticalSignedType(packet.type)) {
            val cachedPub = prefs.getPeerPublicKey(packet.srcNodeId)
            val attachedPub = packet.senderPubKey.takeIf { TacticalE2eeManager.isValidEcPublicKeyBase64(it) }
            val trustedPub = cachedPub ?: attachedPub
            if (packet.headerSig.isNotBlank()) {
                if (trustedPub.isNullOrBlank() || !com.kostadinosk.pulsemesh.service.SignedMeshPacketGuard.verifyPacketHeader(packet, trustedPub)) {
                    ConnectionDoctor.logEvent(
                        ConnectionDoctor.Transport.DM,
                        "CRITICAL_SIG_INVALID",
                        "Dropped ${packet.type} from ${ConnectionDoctor.redactId(packet.srcNodeId)}: invalid signature or missing key"
                    )
                    return // Drop forged/tampered SOS, location, or call-signaling packet before UI or rebroadcast
                }
                if (cachedPub.isNullOrBlank() && !attachedPub.isNullOrBlank()) {
                    // Accept newly handshaken peer identity key once signature verifies
                    processIncomingPeerPublicKey(packet.srcNodeId, attachedPub)
                }
            } else if (packet.type.equals("SOS", ignoreCase = true)) {
                // Unsigned SOS must NEVER trigger alarms, banners, or SOS map pins
                ConnectionDoctor.logEvent(
                    ConnectionDoctor.Transport.DM,
                    "SOS_UNSIGNED_REJECTED",
                    "Blocked unsigned SOS from ${ConnectionDoctor.redactId(packet.srcNodeId)} before alarm trigger"
                )
                return
            }
        }

        // Update Link-Cost Router peer health & PMB2 capability auto-negotiation
        linkCostRouter.recordPeerObserved(
            peerNodeId = packet.srcNodeId,
            tier = mapTransportToTier(packet.sourceTransport),
            supportsPmb2 = packet.sourceTransport.contains("PMB2", ignoreCase = true),
            rssiDbm = packet.rssiDbm
        )

        // Global 4000-ID deduplication across all radios to prevent multi-hop infinite loops
        if (packet.type != "HEARTBEAT" && packet.type != "GPS_BEACON") {
            if (!recordPacketIdIfNew(packet.packetId)) {
                // Even when a retried CHAT / E2EE_DM / GROUP_CHAT arrives again, still return a rate-limited CHAT_ACK
                // if we already received it so the sender doesn't get stuck on "NO ACK / RETRY"!
                if (packet.packetId.isNotBlank() &&
                    (packet.type == "CHAT" || packet.type == "E2EE_DM" || packet.type == "GROUP_CHAT")
                ) {
                    val isBroadcastMsg = packet.dstNodeId == "ALL" || packet.dstNodeId == "BROADCAST" || packet.dstNodeId == "ENC_TACNET"
                    val isDmForMe = normalizeId(packet.dstNodeId) == normSelf
                    val grpId = packet.groupId.ifBlank { packet.dstNodeId }.trim()
                    val isGroupMember = packet.type == "GROUP_CHAT" && grpId.isNotBlank() &&
                        (_uiState.value.meshGroups.any { it.groupId == grpId && it.memberIds.any { m -> normalizeId(m) == normSelf } })
                    if (isBroadcastMsg || isDmForMe || isGroupMember) {
                        val nowAck = System.currentTimeMillis()
                        val lastSent = lastDuplicateAckSentMs[packet.packetId] ?: 0L
                        if (nowAck - lastSent >= 800L) {
                            lastDuplicateAckSentMs[packet.packetId] = nowAck
                            val ackPkt = com.kostadinosk.pulsemesh.service.WireMeshPacket(
                                packetId = "ack_${packet.packetId}_${state.localNodeId}_${nowAck and 0xFFFF}",
                                srcNodeId = state.localNodeId,
                                srcCallsign = state.operatorCallsign,
                                dstNodeId = packet.srcNodeId,
                                type = "CHAT_ACK",
                                payload = packet.packetId,
                                ttl = 5,
                                hops = 0,
                                srcUsername = state.claimedUsername,
                                dstUsername = packet.srcUsername
                            )
                            sendMeshPacket(ackPkt)
                            if (packet.srcUsername.isNotBlank() && (state.isInternetEnabled || hasValidatedOsInternet())) {
                                meshNetworkService.sendDirectPacketToUsername(packet.srcUsername, ackPkt, allowDirectSend = true)
                            }
                        }
                    }
                }
                return
            }
        }

        // Universal Multi-Hop Flood Relay Rule (TTL = 7) for eligible user packets only
        val isFromInternet = packet.sourceTransport == "HYBRID CELL"
        val isActiveGateway = state.isInternetEnabled && state.internetGatewayBridgeEnabled && hasValidatedOsInternet()
        buildRelayedPacketIfEligible(packet, state.localNodeId)?.let { relayed ->
            viewModelScope.launch(Dispatchers.IO) {
                delay(Random.nextLong(30L, 81L))
                sendMeshPacket(relayed)
                // If an offline neighbor sent a DM targeting a remote @username, bridge it to their direct internet inbox!
                if (isActiveGateway && !isFromInternet && relayed.dstUsername.isNotBlank()) {
                    meshNetworkService.sendDirectPacketToUsername(
                        relayed.dstUsername,
                        relayed,
                        allowDirectSend = true
                    )
                }
            }
        }
        buildTwoHopVoiceRelayPacketIfEligible(packet, state.localNodeId)?.let { relayedVoice ->
            viewModelScope.launch(Dispatchers.IO) {
                sendVoiceAudioPacket(relayedVoice)
            }
        }

        // Bidirectional Offline-to-Internet Presence Gateway Bridge:
        // Periodically bridge HEARTBEAT/GPS_BEACON (max 1 per 20s per peer) between local BLE/Wi-Fi and Internet
        // so offline users discover distant internet peers and distant internet peers discover offline users.
        if (isActiveGateway && (packet.type == "HEARTBEAT" || packet.type == "GPS_BEACON") && packet.ttl > 1) {
            val nowBridge = System.currentTimeMillis()
            val bridgeKey = "${if (isFromInternet) "in" else "out"}_$normSrc"
            val lastBridge = lastGatewayHeartbeatBridgeMs[bridgeKey] ?: 0L
            if (nowBridge - lastBridge >= 20_000L) {
                lastGatewayHeartbeatBridgeMs[bridgeKey] = nowBridge
                val bridgedPresence = packet.copy(
                    packetId = "gw_${if (isFromInternet) "dl" else "ul"}_${normSrc}_${nowBridge and 0xFFFFF}",
                    ttl = (packet.ttl - 1).coerceAtLeast(1),
                    hops = packet.hops + 1
                )
                viewModelScope.launch(Dispatchers.IO) {
                    if (!isFromInternet) {
                        // Offline local peer -> Internet mesh
                        meshNetworkService.broadcastPacket(bridgedPresence)
                    } else if (peersBackingMap.values.any { !it.transports.contains("HYBRID CELL") } ||
                        autoHotspotNegotiator.hasHighSpeedLink() ||
                        pulseMeshWebServer.isRunning()
                    ) {
                        // Distant internet peer -> Local BLE/Wi-Fi Direct mesh
                        offGridBleEngine.broadcastPacketChunked(bridgedPresence)
                        val bridgeJson = org.json.JSONObject().apply {
                            put("id", bridgedPresence.packetId)
                            put("packetId", bridgedPresence.packetId)
                            put("type", bridgedPresence.type)
                            put("t", bridgedPresence.type)
                            put("srcId", bridgedPresence.srcNodeId)
                            put("src", bridgedPresence.srcNodeId)
                            put("srcName", bridgedPresence.srcCallsign)
                            put("cs", bridgedPresence.srcCallsign)
                            put("dstId", bridgedPresence.dstNodeId)
                            put("dst", bridgedPresence.dstNodeId)
                            put("ttl", bridgedPresence.ttl)
                            put("hops", bridgedPresence.hops)
                            put("payload", bridgedPresence.payload)
                            put("p", bridgedPresence.payload)
                            bridgedPresence.lat?.let { put("lat", it) }
                            bridgedPresence.lng?.let { put("lng", it) }
                            bridgedPresence.battery?.let { put("bat", it) }
                            if (bridgedPresence.senderPubKey.isNotBlank()) put("pk", bridgedPresence.senderPubKey)
                            if (bridgedPresence.isGateway) put("gw", true)
                            put("ts", bridgedPresence.timestamp)
                        }.toString()
                        autoHotspotNegotiator.sendPacket(bridgeJson)
                    }
                }
            }
        }

        val canonicalSrcId = "0x$normSrc"
        val peerReportsHost = packet.type == "HOTSPOT_INFO" ||
            packet.type == "HOTSPOT_AUTO_JOIN" ||
            packet.payload == "HOTSPOT_HOST_ACTIVE"

        // If HEARTBEAT, HOTSPOT_INFO, or HOTSPOT_AUTO_JOIN contains a peer IP, register it on the peer node
        val extractedIp = when {
            packet.type == "HOTSPOT_INFO" || packet.type == "HOTSPOT_AUTO_JOIN" -> {
                runCatching {
                    org.json.JSONObject(packet.payload).optString("hostIp", "192.168.49.1")
                }.getOrDefault("192.168.49.1")
            }
            packet.payload.trim().matches(Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")) && !packet.payload.trim().startsWith("127.") -> {
                packet.payload.trim()
            }
            else -> null
        }
        if (!extractedIp.isNullOrBlank()) {
            autoHotspotNegotiator.registerPeerIp(canonicalSrcId, extractedIp)
        }

        val isHighPriorityUserEvent = packet.type != "HEARTBEAT" &&
            packet.type != "GPS_BEACON" &&
            packet.type != "MUTUAL_PING"

        val existingPeer = peersBackingMap[normSrc] ?: state.nodes.find { !it.isSelf && normalizeId(it.id) == normSrc }
        val isNewPeer = existingPeer == null

        val srcUpper = packet.sourceTransport.uppercase()
        val resolvedTransport = when {
            srcUpper.contains("HYBRID") || srcUpper.contains("INTERNET") || srcUpper.contains("NTFY") || srcUpper.contains("INBOX") -> "HYBRID CELL"
            srcUpper.contains("WEB") -> "WEB PORTAL"
            srcUpper.contains("HOTSPOT") || srcUpper.contains("WIFI") || srcUpper.contains("WI-FI") ||
                srcUpper.contains("NAN") || srcUpper.contains("TCP") || srcUpper.contains("UDP") || srcUpper.contains("MDNS") -> "HOTSPOT WIFI"
            srcUpper.contains("L2CAP") -> "BLE L2CAP"
            srcUpper.contains("CODED") -> "BLE CODED"
            srcUpper.contains("GATT") -> "BLE GATT"
            srcUpper.contains("BLE 1M") || srcUpper.startsWith("BLE") -> "BLE 1M"
            srcUpper.contains("LORA") -> "LORA"
            packet.packetId.startsWith("udp_hb_") || !extractedIp.isNullOrBlank() -> "HOTSPOT WIFI"
            packet.packetId.startsWith("ble_") -> existingPeer?.lastBlePhy?.ifBlank { "BLE 1M" } ?: "BLE 1M"
            offGridBleEngine.hasActiveL2capChannel() -> "BLE L2CAP"
            offGridBleEngine.connectedGattClients.isNotEmpty() || offGridBleEngine.connectedServerDevices.isNotEmpty() -> "BLE GATT"
            autoHotspotNegotiator.hasHighSpeedLink() -> "HOTSPOT WIFI"
            state.isInternetEnabled -> "HYBRID CELL"
            else -> existingPeer?.lastBlePhy?.ifBlank { "BLE 1M" } ?: "BLE 1M"
        }

        val resolvedRssiDbm: Int? = if (resolvedTransport == "HYBRID CELL") {
            null
        } else {
            packet.rssiDbm
                ?: offGridBleEngine.peerLastRssi[normSrc]
                ?: existingPeer?.rssiDbm?.takeIf { it != 0 && it != -42 }
                ?: if (resolvedTransport == "HOTSPOT WIFI") autoHotspotNegotiator.getRealWifiRssiDbm() else null
        }

        // True hop count: direct neighbor sends hops=0 on wire -> 1 hop away; each relay adds +1 hop.
        val receivedHops = (packet.hops + 1).coerceIn(1, 7)

        registerOrUpdatePeerInstant(
            peerNodeId = canonicalSrcId,
            callsign = packet.srcCallsign,
            lat = packet.lat,
            lng = packet.lng,
            altitude = packet.altitude,
            battery = packet.battery,
            rssiDbm = resolvedRssiDbm ?: existingPeer?.rssiDbm ?: -55,
            ipAddress = extractedIp.orEmpty(),
            isHotspotHost = peerReportsHost,
            sourceTransport = resolvedTransport,
            forceImmediateUiUpdate = isNewPeer || isHighPriorityUserEvent,
            hopCount = receivedHops,
            isGateway = packet.isGateway || resolvedTransport == "HYBRID CELL"
        )

        val peerNode = peersBackingMap[normSrc]
        val updatedNodes = buildMergedNodesList(_uiState.value.nodes)
        val peerCount = updatedNodes.count { !it.isSelf }

        // Evaluate Geofence perimeter breach if enabled and peer reported real GPS
        val curGeo = _uiState.value
        if (curGeo.geofenceEnabled && (curGeo.geofenceLat != 0.0 || curGeo.geofenceLng != 0.0) &&
            packet.lat != null && packet.lng != null && (packet.lat != 0.0 || packet.lng != 0.0)
        ) {
            val distFromFence = com.kostadinosk.pulsemesh.service.LiveMeshNetworkService.calculateDistanceMeters(
                curGeo.geofenceLat, curGeo.geofenceLng, packet.lat, packet.lng
            )
            if (distFromFence > curGeo.geofenceRadiusMeters.toDouble()) {
                val peerLabel = peerNode?.callsign ?: packet.srcCallsign.ifBlank { canonicalSrcId }
                val breachMsg = "PERIMETER ALERT: $peerLabel is ${distFromFence.toInt()}m from rally (limit ${curGeo.geofenceRadiusMeters}m)"
                if (curGeo.geofenceAlertMessage != breachMsg) {
                    _uiState.update { it.copy(geofenceAlertMessage = breachMsg) }
                    triggerHaptic(90)
                }
            }
        }

        if (peerNode != null) {
            val allKnownIds = peersBackingMap.values.map { it.id }
            autoHotspotNegotiator.onPeerDiscovered(peerNode.id, peerNode.isHotspotHost, allKnownIds)
            if (isNewPeer) {
                flushPendingDtnPacketsToPeer(peerNode.id)
            }
        }

        val effectiveCallsign = peerNode?.callsign ?: packet.srcCallsign.takeIf { !isBlockedFakeCallsign(it) } ?: canonicalSrcId
        val fallbackCallNode = peerNode ?: MeshNode(
            id = canonicalSrcId,
            callsign = effectiveCallsign,
            isSelf = false
        )

        if (packet.senderPubKey.isNotBlank()) {
            processIncomingPeerPublicKey(canonicalSrcId, packet.senderPubKey)
        }

        // 2. Handle specific packet types
        when (packet.type) {
            DtnController.TYPE_DTN_BLOOM_SYNC -> {
                val missing = dtnController.onRemoteBloomSyncReceived(packet.payload)
                if (missing.isNotEmpty()) {
                    viewModelScope.launch(Dispatchers.IO) {
                        for (bundle in missing) {
                            sendOmniPacket(bundle)
                            delay(80L)
                        }
                    }
                }
            }
            DtnController.TYPE_DTN_CUSTODY_ACK -> {
                val remaining = dtnController.onCustodyAckReceived(packet.payload.trim())
                _uiState.update { it.copy(pendingDtnCount = remaining) }
            }
            ChatController.TYPE_MSG_EDIT -> {
                runCatching {
                    val obj = org.json.JSONObject(packet.payload)
                    val targetId = obj.optString("targetId")
                    val tid = obj.optString("threadId")
                    val content = obj.optString("content")
                    val editedAt = obj.optLong("editedAt", System.currentTimeMillis())
                    if (targetId.isNotBlank() && tid.isNotBlank()) {
                        chatController.applyEdit(tid, targetId, content, editedAt)
                        _uiState.update { cur ->
                            cur.copy(
                                activeThreadPackets = cur.activeThreadPackets.map {
                                    if (it.id == targetId) it.copy(content = content, editedAtMs = editedAt) else it
                                }
                            )
                        }
                        refreshConversationsList()
                    }
                }
            }
            ChatController.TYPE_MSG_UNSEND -> {
                val targetId = packet.payload.trim()
                if (targetId.isNotBlank() && chatController.applyUnsend(targetId)) {
                    _uiState.update { cur ->
                        cur.copy(
                            activeThreadPackets = cur.activeThreadPackets.map {
                                if (it.id == targetId) it.copy(isUnsent = true, content = "[Message unsent]") else it
                            }
                        )
                    }
                    refreshConversationsList()
                }
            }
            ChatController.TYPE_MSG_READ -> {
                runCatching {
                    val obj = org.json.JSONObject(packet.payload)
                    val targetId = obj.optString("targetId")
                    if (targetId.isNotBlank() && chatController.applyReadReceipt(targetId)) {
                        _uiState.update { cur ->
                            cur.copy(
                                activeThreadPackets = cur.activeThreadPackets.map {
                                    if (it.id == targetId) it.copy(isDelivered = true, deliveryStatus = "READ") else it
                                }
                            )
                        }
                    }
                }
            }
            ChatController.TYPE_TYPING_START -> {
                val tid = packet.payload.ifBlank { "dm_${canonicalSrcId}" }
                chatController.updateTypingIndicator(tid, effectiveCallsign, isTyping = true)
            }
            ChatController.TYPE_TYPING_STOP -> {
                val tid = packet.payload.ifBlank { "dm_${canonicalSrcId}" }
                chatController.updateTypingIndicator(tid, effectiveCallsign, isTyping = false)
            }
            ChunkedFileTransferManager.TYPE_FILE_OFFER -> {
                chunkedFileTransferManager.handleIncomingOffer(packet.payload, "dm_${canonicalSrcId}")
            }
            ChunkedFileTransferManager.TYPE_FILE_CHUNK -> {
                chunkedFileTransferManager.handleIncomingChunk(packet.payload)?.let { done ->
                    val isChunkedVoiceNote = done.mimeType.equals("audio/pulsemesh-voicenote", ignoreCase = true)
                    val resolvedContent = if (isChunkedVoiceNote) {
                        val rawText = runCatching { java.io.File(done.blobPath).readText(Charsets.UTF_8).trim() }.getOrDefault("")
                        val fbKey = packet.senderPubKey.ifBlank { prefs.getPendingChangedPeerPublicKey(canonicalSrcId).orEmpty() }
                        when {
                            rawText.startsWith(DoubleRatchetEngine.ENVELOPE_PREFIX) || rawText.startsWith("E2EE_ECDH_V2:") -> {
                                val pk = prefs.getPeerPublicKey(canonicalSrcId) ?: fbKey
                                decryptDmWithRatchetOrEcdh(canonicalSrcId, pk, rawText, fbKey)
                            }
                            else -> rawText.ifBlank { "[[PM_FILE]]:${done.fileName} (${done.totalBytes}B)" }
                        }
                    } else {
                        "[[PM_FILE]]:${done.fileName} (${done.totalBytes}B)"
                    }
                    val vnParsed = if (isChunkedVoiceNote) com.kostadinosk.pulsemesh.voice.VoiceNoteEngine.parsePayload(resolvedContent) else null
                    val mediaPacket = MeshPacket(
                        id = done.transferId,
                        sourceId = canonicalSrcId,
                        destId = packet.dstNodeId,
                        sourceCallsign = effectiveCallsign,
                        type = PacketType.TEXT,
                        content = resolvedContent,
                        hops = receivedHops,
                        rssiDbm = resolvedRssiDbm,
                        transport = resolvedTransport,
                        rawHexBadge = "[${done.transferId} | $canonicalSrcId | ${if (isChunkedVoiceNote) "VOICENOTE" else "FILE"} ${done.sha256.take(8)}]",
                        isIncoming = true,
                        timestamp = packet.timestamp,
                        attachmentPath = if (isChunkedVoiceNote) "" else done.blobPath,
                        attachmentMime = done.mimeType,
                        attachmentName = if (isChunkedVoiceNote) "" else done.fileName,
                        attachmentSizeBytes = done.totalBytes,
                        voiceDurationMs = vnParsed?.durationMs ?: 0L
                    )
                    persistentChatManager.savePacket(done.threadId, mediaPacket)
                    refreshConversationsList()
                    val ackPayload = org.json.JSONObject().put("tid", done.transferId).toString()
                    sendMeshPacket(
                        com.kostadinosk.pulsemesh.service.WireMeshPacket(
                            packetId = "fack_${done.transferId}",
                            srcNodeId = state.localNodeId,
                            srcCallsign = state.operatorCallsign,
                            dstNodeId = canonicalSrcId,
                            type = ChunkedFileTransferManager.TYPE_FILE_ACK,
                            payload = ackPayload
                        )
                    )
                }
            }
            ChunkedFileTransferManager.TYPE_FILE_ACK -> {
                chunkedFileTransferManager.handleIncomingAck(packet.payload)
            }
            "KEY_ANNOUNCE" -> {
                val parsedAnn = TacticalE2eeManager.parseKeyAnnouncePayload(packet.payload, packet.senderPubKey)
                val candidateKey = parsedAnn?.identityPublicKeyBase64
                    ?: packet.senderPubKey.ifBlank { packet.payload }.trim()
                if (TacticalE2eeManager.isValidEcPublicKeyBase64(candidateKey)) {
                    val hadKeyBefore = prefs.getPeerPublicKey(canonicalSrcId) != null
                    if (parsedAnn != null &&
                        parsedAnn.spkId.isNotBlank() &&
                        parsedAnn.spkPublicKeyBase64.isNotBlank() &&
                        parsedAnn.spkSignatureBase64.isNotBlank()
                    ) {
                        prefs.savePeerSignedPreKey(
                            nodeId = canonicalSrcId,
                            identityPubKeyBase64 = candidateKey,
                            spkId = parsedAnn.spkId,
                            spkPubKeyBase64 = parsedAnn.spkPublicKeyBase64,
                            spkSignatureBase64 = parsedAnn.spkSignatureBase64
                        )
                    }
                    processIncomingPeerPublicKey(canonicalSrcId, candidateKey)
                    if (!hadKeyBefore) {
                        announcePublicKey(force = true)
                    }
                }
            }
            "KEY_REQ" -> {
                if (packet.dstNodeId == "ALL" || normalizeId(packet.dstNodeId) == normSelf) {
                    if (TacticalE2eeManager.isValidEcPublicKeyBase64(packet.senderPubKey)) {
                        processIncomingPeerPublicKey(canonicalSrcId, packet.senderPubKey)
                    }
                    announcePublicKey(force = true)
                }
            }
            "KEY_RESYNC" -> {
                if (packet.dstNodeId == "ALL" || normalizeId(packet.dstNodeId) == normSelf) {
                    if (TacticalE2eeManager.isValidEcPublicKeyBase64(packet.senderPubKey)) {
                        processIncomingPeerPublicKey(canonicalSrcId, packet.senderPubKey)
                    }
                    securityController.resetPeerRatchetSession(canonicalSrcId)
                    announcePublicKey(force = true)
                    resyncUndeliveredOutgoingDmsForPeer(
                        peerNodeId = canonicalSrcId,
                        targetPacketId = packet.payload.trim()
                    )
                }
            }
            "USERNAME_LOOKUP" -> {
                val queriedNorm = TacticalE2eeManager.normalizeUsername(packet.payload)
                if (TacticalE2eeManager.isValidUsername(queriedNorm)) {
                    val myClaimNorm = TacticalE2eeManager.normalizeUsername(state.claimedUsername)
                    val matchingClaim = when {
                        myClaimNorm == queriedNorm -> prefs.getUsernameClaim(myClaimNorm)
                        else -> prefs.getUsernameClaim(queriedNorm)
                            ?.takeIf { it.claimedAt > 0L && it.publicKeyBase64.isNotBlank() }
                    }
                    if (matchingClaim != null) {
                        broadcastUsernameClaimOnMesh(matchingClaim)
                    }
                }
            }
            "NODE_REPLACED" -> {
                val oldIdRaw = packet.payload.trim()
                evictReplacedPeerNode(oldIdRaw, canonicalSrcId)
            }
            "USERNAME_CLAIM" -> {
                runCatching {
                    val rec = com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord.fromJson(org.json.JSONObject(packet.payload))
                    if (rec != null) {
                        val sigValid = rec.claimVersion < 2 || rec.signatureBase64.isBlank() ||
                            TacticalE2eeManager.verifyUsernameClaimSignature(rec)
                        if (sigValid) {
                            val existing = prefs.getUsernameClaim(rec.username)
                            val sameOwner = existing == null ||
                                existing.claimedAt == 0L ||
                                (existing.publicKeyBase64.isNotBlank() && existing.publicKeyBase64 == rec.publicKeyBase64) ||
                                (existing.authVerifierHash.isNotBlank() && existing.authVerifierHash == rec.authVerifierHash) ||
                                (existing.pinHash.isNotBlank() && existing.pinHash == rec.pinHash) ||
                                (existing.recoveryHash.isNotBlank() && existing.recoveryHash == rec.recoveryHash)
                            if (sameOwner) {
                                prefs.saveUsernameClaim(rec)
                                if (rec.spkId.isNotBlank() &&
                                    rec.spkPublicKeyBase64.isNotBlank() &&
                                    rec.spkSignatureBase64.isNotBlank() &&
                                    rec.publicKeyBase64.isNotBlank()
                                ) {
                                    prefs.savePeerSignedPreKey(
                                        nodeId = rec.nodeId,
                                        identityPubKeyBase64 = rec.publicKeyBase64,
                                        spkId = rec.spkId,
                                        spkPubKeyBase64 = rec.spkPublicKeyBase64,
                                        spkSignatureBase64 = rec.spkSignatureBase64
                                    )
                                }
                                refreshConversationsList()
                            }
                        }
                    }
                }
            }
            "CHAT_ACK" -> {
                val ackedId = packet.payload.trim()
                if (ackedId.isNotBlank()) {
                    pendingChatAcks[ackedId] = true
                    pendingAckFailoverJobs.remove(ackedId)?.cancel()
                    val ackTier = packetPrimaryTierMap.remove(ackedId) ?: mapTransportToTier(packet.sourceTransport)
                    linkCostRouter.recordAckSuccess(packet.srcNodeId, ackTier)
                    refreshRouterTelemetry()
                    val remainingDtn = dtnController.onCustodyAckReceived(ackedId)
                    val updated = persistentChatManager.markPacketDelivered(ackedId, effectiveCallsign)
                    // Immediately update in-memory UI packets so the checkmark flips to RECEIVED without delay
                    _uiState.update { cur ->
                        val updatedPkts = cur.packets.map { mp ->
                            if (mp.id == ackedId && (!mp.isDelivered || (effectiveCallsign.isNotBlank() && mp.ackedByCallsign.isBlank()))) {
                                mp.copy(
                                    isDelivered = true,
                                    deliveryStatus = if (mp.deliveryStatus == "READ") "READ" else "RECEIVED",
                                    ackedByCallsign = effectiveCallsign.ifBlank { mp.ackedByCallsign }
                                )
                            } else mp
                        }
                        val updatedThreadPkts = cur.activeThreadPackets.map { mp ->
                            if (mp.id == ackedId && (!mp.isDelivered || (effectiveCallsign.isNotBlank() && mp.ackedByCallsign.isBlank()))) {
                                mp.copy(
                                    isDelivered = true,
                                    deliveryStatus = if (mp.deliveryStatus == "READ") "READ" else "RECEIVED",
                                    ackedByCallsign = effectiveCallsign.ifBlank { mp.ackedByCallsign }
                                )
                            } else mp
                        }
                        cur.copy(
                            packets = updatedPkts,
                            activeThreadPackets = updatedThreadPkts,
                            pendingDtnCount = remainingDtn
                        )
                    }
                    if (updated) {
                        refreshConversationsList()
                    }
                    pulseMeshWebServer.notifyStateChanged()
                }
            }
            "CHAT_READ" -> {
                val readId = packet.payload.trim()
                if (readId.isNotBlank()) {
                    pendingChatAcks[readId] = true
                    pendingAckFailoverJobs.remove(readId)?.cancel()
                    val remainingDtn = dtnController.onCustodyAckReceived(readId)
                    val updated = persistentChatManager.markPacketRead(readId)
                    _uiState.update { cur ->
                        val updatedPkts = cur.packets.map { mp ->
                            if (mp.id == readId) {
                                mp.copy(
                                    isDelivered = true,
                                    deliveryStatus = "READ",
                                    ackedByCallsign = effectiveCallsign.ifBlank { mp.ackedByCallsign }
                                )
                            } else mp
                        }
                        val updatedThreadPkts = cur.activeThreadPackets.map { mp ->
                            if (mp.id == readId) {
                                mp.copy(
                                    isDelivered = true,
                                    deliveryStatus = "READ",
                                    ackedByCallsign = effectiveCallsign.ifBlank { mp.ackedByCallsign }
                                )
                            } else mp
                        }
                        cur.copy(
                            packets = updatedPkts,
                            activeThreadPackets = updatedThreadPkts,
                            pendingDtnCount = remainingDtn
                        )
                    }
                    if (updated) {
                        refreshConversationsList()
                    }
                    pulseMeshWebServer.notifyStateChanged()
                }
            }
            "HOTSPOT_INFO", "HOTSPOT_AUTO_JOIN", "HOTSPOT_CREDENTIALS" -> {
                val inner = runCatching { org.json.JSONObject(packet.payload) }.getOrNull()
                if (inner != null) {
                    val hostIp = inner.optString("hostIp").ifBlank { inner.optString("ip", "192.168.49.1") }
                    val allowLegacyCleartext = prefs.legacyAcceptCleartextHotspotJoin
                    val ssid = if (allowLegacyCleartext) inner.optString("ssid") else ""
                    val pass = if (allowLegacyCleartext) {
                        inner.optString("passphrase").ifBlank { inner.optString("pass") }
                    } else ""
                    peersBackingMap[normSrc]?.let { existing ->
                        peersBackingMap[normSrc] = existing.copy(
                            hotspotSsid = if (allowLegacyCleartext && ssid.isNotBlank()) ssid else existing.hotspotSsid,
                            hotspotPass = if (allowLegacyCleartext && pass.isNotBlank()) pass else existing.hotspotPass,
                            ipAddress = hostIp.ifBlank { existing.ipAddress },
                            isHotspotHost = true
                        )
                    }
                    _uiState.update { cur ->
                        cur.copy(nodes = buildMergedNodesList(cur.nodes))
                    }
                    if (allowLegacyCleartext && ssid.isNotBlank() && pass.isNotBlank()) {
                        autoHotspotNegotiator.handleHotspotAutoJoin(canonicalSrcId, ssid, pass, hostIp)
                    }
                }
            }
            "GROUP_LEAVE" -> {
                val grpId = packet.groupId.ifBlank { packet.dstNodeId }.trim()
                if (grpId.isBlank()) return
                val existing = _uiState.value.meshGroups.find { it.groupId == grpId }
                    ?: prefs.loadMeshGroups().find { it.groupId == grpId }
                    ?: return
                val filteredMembers = existing.memberIds.filterNot { normalizeId(it) == normSrc }
                val updatedGroup = existing.copy(memberIds = filteredMembers)
                val updatedGroups = _uiState.value.meshGroups.filterNot { it.groupId == grpId } + updatedGroup
                prefs.saveMeshGroups(updatedGroups)
                _uiState.update { it.copy(meshGroups = updatedGroups) }
                refreshConversationsList()
            }
            "GROUP_INVITE", "GROUP_CHAT" -> {
                val grpId = packet.groupId.ifBlank { packet.dstNodeId }.trim()
                if (grpId.isBlank()) return
                val grpName = packet.groupName.ifBlank { "Group $grpId" }.trim()
                val parsedMembers = packet.memberIdsCsv
                    .split(",")
                    .map { it.trim() }
                    .filter { it.isNotBlank() }

                val existingGroup = _uiState.value.meshGroups.find { it.groupId == grpId }
                    ?: prefs.loadMeshGroups().find { it.groupId == grpId }

                val effectiveMembers = if (parsedMembers.isNotEmpty()) {
                    parsedMembers
                } else {
                    existingGroup?.memberIds ?: emptyList()
                }

                // Check if our own myNodeId is in memberIds
                val isMember = effectiveMembers.any { normalizeId(it) == normSelf } ||
                    (existingGroup?.memberIds?.any { normalizeId(it) == normSelf } == true)

                if (!isMember) {
                    // Not a member: do not display locally (buildRelayedPacketIfEligible already forwarded it with ttl - 1)
                    return
                }

                val senderPubForWrap = prefs.getPeerPublicKey(canonicalSrcId)
                    ?: packet.senderPubKey.takeIf { TacticalE2eeManager.isValidEcPublicKeyBase64(it) }.orEmpty()

                if (packet.encryptedKeysJson.isNotBlank() && senderPubForWrap.isNotBlank()) {
                    runCatching {
                        val keysObj = org.json.JSONObject(packet.encryptedKeysJson)
                        val wrappedForMe = keysObj.optString(normSelf)
                            .ifBlank { keysObj.optString("0x$normSelf") }
                            .ifBlank { keysObj.optString("0X$normSelf") }
                        if (wrappedForMe.isNotBlank()) {
                            TacticalE2eeManager.unwrapGroupKeyFromMember(
                                wrappedPayload = wrappedForMe,
                                myPrivateKeyBase64 = prefs.ecPrivateKey,
                                senderPublicKeyBase64 = senderPubForWrap
                            )?.let { unwrappedKey ->
                                prefs.saveGroupAesKey(grpId, unwrappedKey)
                            }
                        }
                    }
                }

                val activeGroupKey = prefs.getGroupAesKey(grpId)
                    ?: existingGroup?.groupKeyBase64.orEmpty()

                // Automatically add or update the MeshGroup in meshGroups & SharedPreferences
                val mergedGroup = MeshGroup(
                    groupId = grpId,
                    groupName = if (grpName.startsWith("Group ") && existingGroup != null) existingGroup.groupName else grpName,
                    memberIds = effectiveMembers.map { "0x${normalizeId(it)}" }.distinct(),
                    createdAt = existingGroup?.createdAt ?: packet.timestamp,
                    groupKeyBase64 = activeGroupKey
                )
                val updatedGroups = (_uiState.value.meshGroups.filterNot { it.groupId == grpId } + mergedGroup)
                prefs.saveMeshGroups(updatedGroups)
                _uiState.update {
                    it.copy(
                        meshGroups = updatedGroups,
                        nodes = updatedNodes,
                        activePeerCount = peerCount
                    )
                }

                if (packet.packetId.isNotBlank()) {
                    val ackPkt = com.kostadinosk.pulsemesh.service.WireMeshPacket(
                        packetId = "ack_${packet.packetId}_${state.localNodeId}_${System.currentTimeMillis() and 0xFFFF}",
                        srcNodeId = state.localNodeId,
                        srcCallsign = state.operatorCallsign,
                        dstNodeId = packet.srcNodeId,
                        type = "CHAT_ACK",
                        payload = packet.packetId,
                        ttl = 5,
                        hops = 0,
                        srcUsername = state.claimedUsername,
                        dstUsername = packet.srcUsername
                    )
                    sendMeshPacket(ackPkt)
                    if (packet.srcUsername.isNotBlank() && (state.isInternetEnabled || hasValidatedOsInternet())) {
                        meshNetworkService.sendDirectPacketToUsername(packet.srcUsername, ackPkt, allowDirectSend = true)
                    }
                }

                val decryptedText = TacticalE2eeManager.decryptWithGroupKey(packet.payload, activeGroupKey)
                val groupThreadId = "group_$grpId"
                val groupMsgPkt = MeshPacket(
                    id = packet.packetId,
                    sourceId = peerNode?.id ?: canonicalSrcId,
                    destId = grpId,
                    sourceCallsign = effectiveCallsign,
                    type = PacketType.TEXT,
                    content = decryptedText,
                    hops = receivedHops,
                    rssiDbm = resolvedRssiDbm,
                    transport = resolvedTransport,
                    rawHexBadge = "[${packet.packetId} | $canonicalSrcId->$grpId | Hop $receivedHops]",
                    isIncoming = true,
                    timestamp = packet.timestamp
                )
                persistentChatManager.savePacket(groupThreadId, groupMsgPkt)
                if (!state.isAppInForeground || state.selectedTabIndex != 1 || state.selectedThreadId != groupThreadId) {
                    unreadCountsByThread.compute(groupThreadId) { _, prev -> (prev ?: 0) + 1 }
                    val grpName = state.meshGroups.find { it.groupId == grpId }?.groupName ?: "Group $grpId"
                    notificationManager.showChatNotification(
                        threadId = groupThreadId,
                        senderCallsign = "$effectiveCallsign @ $grpName",
                        senderNodeId = canonicalSrcId,
                        messagePreview = decryptedText,
                        transport = resolvedTransport
                    )
                }
                refreshConversationsList()
                scheduleAccountBackupSync()
                triggerHaptic(40)
            }
            "CHAT", "E2EE_DM" -> {
                val isDirectedToMe = normalizeId(packet.dstNodeId) == normSelf || (packet.type == "E2EE_DM" && (packet.dstNodeId == "ALL" || packet.dstNodeId == "BROADCAST"))
                val isEncryptedChannel = packet.dstNodeId == "ENC_TACNET"
                val isPublic = (packet.dstNodeId == "ALL" || packet.dstNodeId == "BROADCAST") && packet.type != "E2EE_DM"

                _uiState.update {
                    it.copy(
                        nodes = updatedNodes,
                        activePeerCount = peerCount
                    )
                }

                if (isPublic || isEncryptedChannel || isDirectedToMe) {
                    val threadId = when {
                        isPublic -> "channel_primary"
                        isEncryptedChannel -> "channel_encrypted"
                        else -> "dm_${peerNode?.id ?: canonicalSrcId}"
                    }

                    val fallbackKey = packet.senderPubKey.ifBlank {
                        prefs.getPendingChangedPeerPublicKey(canonicalSrcId).orEmpty()
                    }
                    var isLegacyNoForwardSecrecy = false
                    val displayContent = when {
                        packet.payload.startsWith(DoubleRatchetEngine.ENVELOPE_PREFIX_V3) ||
                            packet.payload.startsWith(DoubleRatchetEngine.ENVELOPE_PREFIX) -> {
                            val peerPubKey = prefs.getPeerPublicKey(canonicalSrcId)
                                ?: peersBackingMap[normalizeId(canonicalSrcId)]?.publicKeyBase64?.takeIf { it.isNotBlank() }
                                ?: prefs.findUsernameClaimByNodeId(canonicalSrcId)?.publicKeyBase64?.takeIf { it.isNotBlank() }
                                ?: fallbackKey
                            securityController.decryptDmResult(canonicalSrcId, peerPubKey, packet.payload, fallbackKey).plaintext
                        }
                        packet.payload.startsWith("E2EE_ECDH_V2:") -> {
                            val peerPubKey = prefs.getPeerPublicKey(canonicalSrcId)
                                ?: peersBackingMap[normalizeId(canonicalSrcId)]?.publicKeyBase64?.takeIf { it.isNotBlank() }
                                ?: prefs.findUsernameClaimByNodeId(canonicalSrcId)?.publicKeyBase64?.takeIf { it.isNotBlank() }
                                ?: fallbackKey
                            val legacyRes = securityController.decryptDmResult(canonicalSrcId, peerPubKey, packet.payload, fallbackKey)
                            isLegacyNoForwardSecrecy = legacyRes.isLegacyStaticEcdh
                            legacyRes.plaintext
                        }
                        packet.payload.startsWith("ENC:") -> {
                            val parts = packet.payload.split(":")
                            if (parts.size >= 5) {
                                val ctHex = parts[1]
                                val nonceHex = parts[2]
                                val macTag = parts[3]
                                val senderFp = parts[4]
                                val sharedSecret = if (isEncryptedChannel) "TACNET_SHARED_SECRET_KEY_001" else state.ecPublicKey.ifBlank { "0123456789ABCDEF0123456789ABCDEF" }
                                TacticalE2eeManager.decrypt(
                                    com.kostadinosk.pulsemesh.crypto.EncryptedPayload(ctHex, nonceHex, macTag, senderFp),
                                    sharedSecret
                                )
                            } else {
                                packet.payload
                            }
                        }
                        else -> packet.payload
                    }

                    // Authenticated Double-Ratchet encrypted hotspot credential share (replaces cleartext BLE broadcast)
                    if (packet.type == "E2EE_DM" &&
                        (packet.payload.startsWith(DoubleRatchetEngine.ENVELOPE_PREFIX_V3) ||
                            packet.payload.startsWith(DoubleRatchetEngine.ENVELOPE_PREFIX)) &&
                        displayContent.trim().startsWith("{")
                    ) {
                        val credJson = runCatching { org.json.JSONObject(displayContent) }.getOrNull()
                        if (credJson != null && credJson.optString("pmType") == "HOTSPOT_CRED_V2") {
                            val ssid = credJson.optString("ssid").trim()
                            val pass = credJson.optString("passphrase").trim()
                            val hostIp = credJson.optString("hostIp").ifBlank { "192.168.49.1" }
                            val expiresAtMs = credJson.optLong("expiresAtMs", 0L)
                            if (expiresAtMs > 0L && System.currentTimeMillis() > expiresAtMs) {
                                ConnectionDoctor.logEvent(
                                    ConnectionDoctor.Transport.WIFI,
                                    "WIFI_CRED_EXPIRED",
                                    "Ignored expired HOTSPOT_CRED_V2 from ${ConnectionDoctor.redactId(canonicalSrcId)}"
                                )
                                return
                            }
                            if (ssid.isNotBlank() && pass.isNotBlank()) {
                                val peerCallsign = peersBackingMap[normSrc]?.callsign?.ifBlank { packet.srcCallsign } ?: packet.srcCallsign
                                val isVerified = prefs.isPeerExplicitlyVerified(canonicalSrcId)
                                val trustLabel = if (isVerified) "Verified contact" else "Unverified contact"
                                peersBackingMap[normSrc]?.let { existing ->
                                    peersBackingMap[normSrc] = existing.copy(
                                        hotspotSsid = ssid,
                                        hotspotPass = pass,
                                        ipAddress = hostIp,
                                        isHotspotHost = true
                                    )
                                }
                                _uiState.update { cur -> cur.copy(nodes = buildMergedNodesList(cur.nodes)) }
                                ConnectionDoctor.logEvent(
                                    ConnectionDoctor.Transport.WIFI,
                                    "WIFI_CRED_RECEIVED",
                                    "Received E2EE HOTSPOT_CRED_V2 from ${ConnectionDoctor.redactId(canonicalSrcId)} ($trustLabel)"
                                )
                                autoHotspotNegotiator.handleHotspotAutoJoin(
                                    hostNodeId = canonicalSrcId,
                                    ssid = ssid,
                                    passphrase = pass,
                                    hostIp = hostIp,
                                    hostCallsign = peerCallsign,
                                    trustLabel = trustLabel,
                                    expiresAtMs = expiresAtMs,
                                    autoJoinVerified = isVerified && prefs.autoJoinVerifiedWifiEnabled
                                )
                            }
                            return
                        }
                    }

                    // If an encrypted DM could not be decrypted because the sender still used our old keypair
                    // or a desynced ratchet chain, DO NOT send CHAT_ACK and DO NOT render a broken placeholder;
                    // instead reset our ratchet session, announce our current public key, and request automatic KEY_RESYNC.
                    if (packet.type == "E2EE_DM" && isDmDecryptionErrorPlaceholder(displayContent)) {
                        forgetSeenPacketId(packet.packetId)
                        securityController.resetPeerRatchetSession(canonicalSrcId)
                        val nowResync = System.currentTimeMillis()
                        val resyncKey = "${normSrc}_${packet.packetId}"
                        val lastSent = lastKeyResyncSentMs[resyncKey] ?: 0L
                        if (nowResync - lastSent >= 1_200L) {
                            lastKeyResyncSentMs[resyncKey] = nowResync
                            val senderUser = packet.srcUsername.ifBlank {
                                prefs.findUsernameClaimByNodeId(packet.srcNodeId)?.username.orEmpty()
                            }
                            val resyncPkt = com.kostadinosk.pulsemesh.service.WireMeshPacket(
                                packetId = "kresync_${normSelf}_${normSrc}_${nowResync and 0xFFFFF}",
                                srcNodeId = state.localNodeId,
                                srcCallsign = state.operatorCallsign,
                                dstNodeId = canonicalSrcId,
                                type = "KEY_RESYNC",
                                payload = packet.packetId,
                                ttl = 5,
                                hops = 0,
                                senderPubKey = prefs.ecPublicKey,
                                srcUsername = state.claimedUsername,
                                dstUsername = senderUser
                            )
                            sendMeshPacket(resyncPkt)
                            if (senderUser.isNotBlank() && (state.isInternetEnabled || hasValidatedOsInternet())) {
                                meshNetworkService.sendDirectPacketToUsername(senderUser, resyncPkt, allowDirectSend = true)
                            }
                            announcePublicKey(force = true)
                        }
                        return
                    }

                    // Send back a lightweight CHAT_ACK only after clean decryption/receipt
                    if (packet.packetId.isNotBlank()) {
                        val ackTargetUsername = packet.srcUsername.ifBlank {
                            prefs.findUsernameClaimByNodeId(packet.srcNodeId)?.username.orEmpty()
                        }
                        val ackPkt = com.kostadinosk.pulsemesh.service.WireMeshPacket(
                            packetId = "ack_${packet.packetId}_${state.localNodeId}_${System.currentTimeMillis() and 0xFFFF}",
                            srcNodeId = state.localNodeId,
                            srcCallsign = state.operatorCallsign,
                            dstNodeId = packet.srcNodeId,
                            type = "CHAT_ACK",
                            payload = packet.packetId,
                            ttl = 5,
                            hops = 0,
                            srcUsername = state.claimedUsername,
                            dstUsername = ackTargetUsername
                        )
                        sendMeshPacket(ackPkt)
                        if (ackTargetUsername.isNotBlank() && (state.isInternetEnabled || hasValidatedOsInternet())) {
                            meshNetworkService.sendDirectPacketToUsername(ackTargetUsername, ackPkt, allowDirectSend = true)
                        }
                    }

                    val legacySuffix = if (isLegacyNoForwardSecrecy) " | LEGACY_NO_FS" else ""
                    val chatPkt = MeshPacket(
                        id = packet.packetId,
                        sourceId = peerNode?.id ?: canonicalSrcId,
                        destId = packet.dstNodeId,
                        sourceCallsign = effectiveCallsign,
                        type = PacketType.TEXT,
                        content = displayContent,
                        hops = receivedHops,
                        rssiDbm = resolvedRssiDbm,
                        transport = resolvedTransport,
                        rawHexBadge = "[${packet.packetId} | $canonicalSrcId->${packet.dstNodeId} | Hop $receivedHops$legacySuffix]",
                        isIncoming = true,
                        timestamp = packet.timestamp
                    )

                    if (packet.srcUsername.isNotBlank()) {
                        val normSenderUser = TacticalE2eeManager.normalizeUsername(packet.srcUsername)
                        if (TacticalE2eeManager.isValidUsername(normSenderUser) && prefs.getUsernameClaim(normSenderUser) == null) {
                            prefs.saveUsernameClaim(
                                com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord(
                                    username = normSenderUser,
                                    displayName = effectiveCallsign,
                                    nodeId = peerNode?.id ?: canonicalSrcId,
                                    publicKeyBase64 = packet.senderPubKey,
                                    saltHex = "",
                                    pinHash = "",
                                    recoveryHash = "",
                                    claimedAt = 0L
                                )
                            )
                        }
                    }
                    persistentChatManager.savePacket(threadId, chatPkt)
                    val isCurrentlyViewingThisThread = appInForeground &&
                        _uiState.value.selectedTabIndex == 1 &&
                        _uiState.value.selectedThreadId == threadId
                    if (!isCurrentlyViewingThisThread) {
                        unreadCountsByThread.compute(threadId) { _, prev -> (prev ?: 0) + 1 }
                        notificationManager.showChatNotification(
                            threadId = threadId,
                            senderCallsign = effectiveCallsign,
                            senderNodeId = canonicalSrcId,
                            messagePreview = displayContent,
                            transport = resolvedTransport
                        )
                    } else if (threadId.startsWith("dm_") && packet.packetId.isNotBlank()) {
                        // Thread is actively open on screen: immediately dispatch CHAT_READ receipt over mesh & internet relay
                        val readTargetUser = packet.srcUsername.ifBlank {
                            prefs.findUsernameClaimByNodeId(packet.srcNodeId)?.username.orEmpty()
                        }
                        val readPkt = com.kostadinosk.pulsemesh.service.WireMeshPacket(
                            packetId = "read_${packet.packetId}_${state.localNodeId}_${System.currentTimeMillis() and 0xFFFF}",
                            srcNodeId = state.localNodeId,
                            srcCallsign = state.operatorCallsign,
                            dstNodeId = packet.srcNodeId,
                            type = "CHAT_READ",
                            payload = packet.packetId,
                            ttl = 5,
                            hops = 0,
                            srcUsername = state.claimedUsername,
                            dstUsername = readTargetUser
                        )
                        sendMeshPacket(readPkt)
                        if (readTargetUser.isNotBlank() && (state.isInternetEnabled || hasValidatedOsInternet())) {
                            meshNetworkService.sendDirectPacketToUsername(readTargetUser, readPkt, allowDirectSend = true)
                        }
                    }
                    refreshConversationsList()
                    scheduleAccountBackupSync()
                    triggerHaptic(40)
                }
            }
            "VOICE", "VOICE_STREAM", "VOICE_PTT", "CALL_AUDIO" -> {
                val isRobolectric = Build.FINGERPRINT.equals("robolectric", ignoreCase = true) ||
                    Build.MODEL.contains("robolectric", ignoreCase = true)
                if (!isRobolectric && !com.kostadinosk.pulsemesh.BuildConfig.IS_FULL_FLAVOR) {
                    // Lite flavor omits Calls & Walkie-Talkie playback (2-hop relay already forwarded above)
                    return
                }
                val dstNorm = normalizeId(packet.dstNodeId)
                val curUi = _uiState.value
                val isGroupOrPtt = packet.dstNodeId.isBlank() ||
                    packet.dstNodeId.equals("ALL", ignoreCase = true) ||
                    packet.dstNodeId.equals("BROADCAST", ignoreCase = true)
                val isCurrentlyInCall = tacticalCallService.callState.value.isInCall ||
                    curUi.duplexCallState.isInCall ||
                    curUi.callState == com.kostadinosk.pulsemesh.service.CallSignalingState.IN_CALL_ACTIVE
                val isCurrentlyRinging = curUi.callState != com.kostadinosk.pulsemesh.service.CallSignalingState.IDLE ||
                    curUi.duplexCallState.signalingState != com.kostadinosk.pulsemesh.service.CallSignalingState.IDLE
                val isForMe = isGroupOrPtt ||
                    dstNorm == normSelf ||
                    isCurrentlyInCall ||
                    isCurrentlyRinging

                if (!isForMe) return

                val nowMs = System.currentTimeMillis()
                val inPostHangupWindow = (nowMs - lastCallEndedMs) < 2_500L &&
                    (lastEndedPeerNormId == null || lastEndedPeerNormId == normSrc)
                val isCurrentlyIdle = curUi.callState == com.kostadinosk.pulsemesh.service.CallSignalingState.IDLE &&
                    curUi.duplexCallState.signalingState == com.kostadinosk.pulsemesh.service.CallSignalingState.IDLE

                if (isCurrentlyIdle && inPostHangupWindow) {
                    // Drop residual trailing voice frames from the call we just hung up
                    return
                }

                // Receiving matching VOICE while RINGING_OUTGOING switches caller to IN_CALL_ACTIVE
                if ((curUi.duplexCallState.signalingState == com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING ||
                    curUi.callState == com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING) &&
                    (curUi.activeCallTargetId.equals("ALL", ignoreCase = true) ||
                        normalizeId(curUi.activeCallTargetId) == normSrc)
                ) {
                    ringSignalRepeatJob?.cancel()
                    ringSignalRepeatJob = null
                    val callTarget = if (curUi.activeCallTargetId.equals("ALL", ignoreCase = true)) {
                        "ALL"
                    } else {
                        fallbackCallNode.id
                    }
                    offGridBleEngine.updateCallStateBeacon(
                        com.kostadinosk.pulsemesh.service.OffGridBleMeshEngine.CALL_STATE_BYTE_IN_CALL_ACTIVE,
                        callTarget
                    )
                    callAcceptConfirmedByPeer = true
                    tacticalCallService.acceptCall(startMicDelayMs = 0L)
                    tacticalCallService.markCallAcceptAcked()
                    _uiState.update {
                        it.copy(
                            callState = com.kostadinosk.pulsemesh.service.CallSignalingState.IN_CALL_ACTIVE,
                            remoteCallerId = if (callTarget == "ALL") "ALL" else fallbackCallNode.id,
                            remoteCallerName = if (callTarget == "ALL") "Group Mesh Call (All Peers)" else fallbackCallNode.callsign,
                            isPrivateCallActive = true,
                            activePrivateCallNode = fallbackCallNode,
                            incomingPrivateCall = null,
                            callAckConfirmed = true
                        )
                    }
                    sendCallControlBurst(
                        type = "CALL_ACCEPT_ACK",
                        targetNodeId = fallbackCallNode.id,
                        payload = "ACK",
                        repeatCount = 2,
                        spacingMs = 110L
                    )
                } else if (isCurrentlyInCall) {
                    // Receiving any live VOICE frame from the call peer implicitly confirms the call handshake
                    if (!callAcceptConfirmedByPeer) {
                        callAcceptConfirmedByPeer = true
                        acceptSignalRetryJob?.cancel()
                        acceptSignalRetryJob = null
                        tacticalCallService.markCallAcceptAcked()
                        _uiState.update { it.copy(callAckConfirmed = true) }
                    }
                }

                val isCallPacket = isCurrentlyInCall ||
                    tacticalCallService.callState.value.isInCall ||
                    _uiState.value.duplexCallState.isInCall
                val jsonVoiceSeq = extractVoiceSeqFromPacketId(packet.packetId)
                if (jsonVoiceSeq != null && !shouldAcceptVoiceFrame(packet.srcNodeId, jsonVoiceSeq)) {
                    return
                }
                if (packet.payload.isNotBlank()) {
                    runCatching {
                        audioService.playAudioBase64(packet.payload, isCallAudio = isCallPacket)
                        if (isCallPacket) {
                            tacticalCallService.recordIncomingFramePlayed()
                        }
                    }
                    val vSeq = webVoiceSeqCounter.incrementAndGet()
                    latestWebVoiceFrame = Triple(vSeq, canonicalSrcId to effectiveCallsign, packet.payload)
                    pulseMeshWebServer.notifyVoiceFrame(canonicalSrcId, effectiveCallsign, packet.payload)
                }
                val speakerLabel = "SPEAKING: $effectiveCallsign (Hop ${packet.hops})"
                speakingBannerClearJob?.cancel()
                speakingBannerClearJob = viewModelScope.launch {
                    delay(1600L)
                    _uiState.update { it.copy(activeSpeakingBanner = "") }
                }
                _uiState.update {
                    it.copy(
                        rxAudioCount = it.rxAudioCount + 1,
                        activeSpeakingBanner = speakerLabel,
                        pttStatus = speakerLabel,
                        voiceHopStep = "RX Voice Frame from $effectiveCallsign (Hop ${packet.hops})"
                    )
                }
            }
            "CALL_RING", "CALL_INVITE", "GROUP_CALL_INVITE" -> {
                val isRobolectric = Build.FINGERPRINT.equals("robolectric", ignoreCase = true) ||
                    Build.MODEL.contains("robolectric", ignoreCase = true)
                if (!isRobolectric && !com.kostadinosk.pulsemesh.BuildConfig.IS_FULL_FLAVOR) {
                    if (normalizeId(packet.dstNodeId) == normSelf) {
                        sendCallControlBurst(
                            type = "CALL_DECLINE",
                            targetNodeId = fallbackCallNode.id,
                            payload = "DECLINE",
                            repeatCount = 2,
                            spacingMs = 90L
                        )
                    }
                    return
                }
                val curUi = _uiState.value
                // If we already accepted and are IN_CALL_ACTIVE with this caller, but the caller is STILL ringing
                // (because our initial CALL_ACCEPT burst dropped), immediately re-send CALL_ACCEPT!
                if (curUi.callState == com.kostadinosk.pulsemesh.service.CallSignalingState.IN_CALL_ACTIVE ||
                    curUi.duplexCallState.signalingState == com.kostadinosk.pulsemesh.service.CallSignalingState.IN_CALL_ACTIVE
                ) {
                    val activePeerNorm = normalizeId(
                        curUi.activePrivateCallNode?.id
                            ?: curUi.remoteCallerId.ifBlank { curUi.activeCallTargetId }
                    )
                    if (curUi.activeCallTargetId.equals("ALL", ignoreCase = true) ||
                        activePeerNorm == normSrc ||
                        normalizeId(packet.dstNodeId) == normSelf
                    ) {
                        if (activePeerNorm.isNotBlank() && activePeerNorm != normSrc && !curUi.activeCallTargetId.equals("ALL", ignoreCase = true)) {
                            sendCallControlBurst(
                                type = "CALL_BUSY",
                                targetNodeId = fallbackCallNode.id,
                                payload = "BUSY",
                                repeatCount = 2,
                                spacingMs = 90L
                            )
                            return
                        }
                        sendCallControlBurst(
                            type = "CALL_ACCEPT",
                            targetNodeId = fallbackCallNode.id,
                            payload = "ACCEPT",
                            repeatCount = 2,
                            spacingMs = 100L
                        )
                    }
                    return
                }
                if (curUi.callState != com.kostadinosk.pulsemesh.service.CallSignalingState.IDLE ||
                    curUi.duplexCallState.signalingState != com.kostadinosk.pulsemesh.service.CallSignalingState.IDLE
                ) {
                    return
                }
                val nowMs = System.currentTimeMillis()
                val isFromCafeBeacon = packet.packetId.startsWith("cafe_call_")
                if ((nowMs - lastCallEndedMs) < CALL_POST_ACTION_COOLDOWN_MS &&
                    (lastEndedPeerNormId == null || lastEndedPeerNormId == normSrc)
                ) {
                    // 6-second post-action anti-bounce cooldown: suppress stale 0x01 beacons / in-flight CALL_RING
                    return
                }
                val isGroupRing = !isFromCafeBeacon && (
                    packet.type.equals("GROUP_CALL_INVITE", ignoreCase = true) ||
                        packet.dstNodeId.equals("ALL", ignoreCase = true) ||
                        packet.dstNodeId.equals("BROADCAST", ignoreCase = true)
                    )
                val isTargetedToMe = isFromCafeBeacon || normalizeId(packet.dstNodeId) == normSelf
                if (isTargetedToMe || isGroupRing) {
                    val ringTarget = if (isGroupRing && packet.dstNodeId.equals("ALL", ignoreCase = true)) "ALL" else fallbackCallNode.id
                    val displayName = if (isGroupRing) "${fallbackCallNode.callsign} (Group Call)" else fallbackCallNode.callsign
                    tacticalCallService.startIncomingCall(fallbackCallNode.id, displayName, state.isSpokenCallerIdEnabled)
                    // WhatsApp-style CALL_RINGING receipt so caller transitions "Calling..." -> "Ringing..."
                    sendCallControlBurst(
                        type = "CALL_RINGING",
                        targetNodeId = fallbackCallNode.id,
                        payload = "RINGING",
                        repeatCount = 2,
                        spacingMs = 100L
                    )
                    notificationManager.showIncomingCallNotification(
                        callerNodeId = fallbackCallNode.id,
                        callerCallsign = displayName,
                        transportLabel = if (autoHotspotNegotiator.hasHighSpeedLink() || _uiState.value.isInternetEnabled) "WebRTC Opus HD" else "BLE Off-Grid Mesh"
                    )
                    _uiState.update {
                        it.copy(
                            nodes = updatedNodes,
                            activePeerCount = peerCount,
                            callState = com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_INCOMING,
                            remoteCallerId = fallbackCallNode.id,
                            remoteCallerName = displayName,
                            activeCallTargetId = ringTarget,
                            incomingPrivateCall = fallbackCallNode,
                            selectedTabIndex = 2
                        )
                    }
                    triggerHaptic(120)
                }
            }
            "CALL_RINGING" -> {
                val curUi = _uiState.value
                if (curUi.callState == com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING ||
                    curUi.duplexCallState.signalingState == com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING
                ) {
                    tacticalCallService.markRemoteRingingConfirmed()
                }
            }
            "CALL_BUSY" -> {
                val curUi = _uiState.value
                if (curUi.callState == com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING ||
                    curUi.duplexCallState.signalingState == com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING
                ) {
                    recordCallEventInChat(
                        peerNodeId = fallbackCallNode.id,
                        peerCallsign = fallbackCallNode.callsign,
                        summary = "Busy - ${fallbackCallNode.callsign} is on another call",
                        isOutgoing = true
                    )
                    ringSignalRepeatJob?.cancel()
                    ringSignalRepeatJob = null
                    tacticalCallService.endCall(isUserBusy = true)
                    voiceTransportEngine.stopCall()
                    _uiState.update {
                        it.copy(
                            callState = com.kostadinosk.pulsemesh.service.CallSignalingState.IDLE,
                            remoteCallerId = "",
                            remoteCallerName = "",
                            activeCallTargetId = "ALL",
                            activePrivateCallNode = null,
                            isPrivateCallActive = false,
                            pttStatus = "${fallbackCallNode.callsign} is busy on another call"
                        )
                    }
                }
            }
            "CALL_ACCEPT" -> {
                val curUi = _uiState.value
                val isAlreadyInCall = curUi.callState == com.kostadinosk.pulsemesh.service.CallSignalingState.IN_CALL_ACTIVE ||
                    curUi.duplexCallState.signalingState == com.kostadinosk.pulsemesh.service.CallSignalingState.IN_CALL_ACTIVE
                if (isAlreadyInCall) {
                    // If we already transitioned to IN_CALL_ACTIVE with this peer and receive a retry CALL_ACCEPT,
                    // re-send CALL_ACCEPT_ACK (rate-limited) so the callee stops retrying.
                    val activePeerNorm = normalizeId(
                        curUi.activePrivateCallNode?.id
                            ?: curUi.remoteCallerId.ifBlank { curUi.activeCallTargetId }
                    )
                    val now = System.currentTimeMillis()
                    if ((curUi.activeCallTargetId.equals("ALL", ignoreCase = true) || activePeerNorm == normSrc) &&
                        (now - lastCallAcceptAckSentMs >= 380L)
                    ) {
                        lastCallAcceptAckSentMs = now
                        sendCallControlBurst(
                            type = "CALL_ACCEPT_ACK",
                            targetNodeId = fallbackCallNode.id,
                            payload = "ACK",
                            repeatCount = 2,
                            spacingMs = 100L
                        )
                    }
                    return
                }

                val isRingingOutgoing = curUi.callState == com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING ||
                    curUi.duplexCallState.signalingState == com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING
                // Strictly require RINGING_OUTGOING state so an in-flight or stale CALL_ACCEPT
                // after hanging up NEVER re-enters a call or redirects to Group Mesh Call!
                if (!isRingingOutgoing) return

                val targetNorm = normalizeId(curUi.activeCallTargetId)
                val isGroupOutgoing = curUi.activeCallTargetId.equals("ALL", ignoreCase = true)
                val acceptForMe = isGroupOutgoing ||
                    targetNorm == normSrc ||
                    normalizeId(packet.dstNodeId) == normSelf
                if (!acceptForMe) return

                // Receiving CALL_ACCEPT immediately switches the caller to callState = IN_CALL_ACTIVE
                // and starts the caller's microphone and speaker!
                ringSignalRepeatJob?.cancel()
                ringSignalRepeatJob = null
                acceptSignalRetryJob?.cancel()
                acceptSignalRetryJob = null
                callAcceptConfirmedByPeer = true
                lastCallAcceptAckSentMs = System.currentTimeMillis()
                val targetId = if (isGroupOutgoing) "ALL" else fallbackCallNode.id
                offGridBleEngine.updateCallStateBeacon(
                    com.kostadinosk.pulsemesh.service.OffGridBleMeshEngine.CALL_STATE_BYTE_IN_CALL_ACTIVE,
                    targetId
                )
                tacticalCallService.acceptCall(startMicDelayMs = 0L)
                tacticalCallService.markCallAcceptAcked()
                val activePeerDisplay = if (targetId == "ALL") "Group Mesh Call (All Peers)" else fallbackCallNode.callsign
                notificationManager.clearCallNotification()
                _uiState.update {
                    it.copy(
                        nodes = updatedNodes,
                        activePeerCount = peerCount,
                        callState = com.kostadinosk.pulsemesh.service.CallSignalingState.IN_CALL_ACTIVE,
                        remoteCallerId = if (targetId == "ALL") "ALL" else fallbackCallNode.id,
                        remoteCallerName = activePeerDisplay,
                        activeCallTargetId = targetId,
                        isPrivateCallActive = true,
                        activePrivateCallNode = fallbackCallNode,
                        incomingPrivateCall = null,
                        callAckConfirmed = true,
                        selectedTabIndex = 2
                    )
                }
                // Transmit 3-way handshake CALL_ACCEPT_ACK back to the callee so the callee knows the caller connected
                sendCallControlBurst(
                    type = "CALL_ACCEPT_ACK",
                    targetNodeId = fallbackCallNode.id,
                    payload = "ACK",
                    repeatCount = 2,
                    spacingMs = 110L
                )
                triggerHaptic(80)
            }
            "CALL_ACCEPT_ACK" -> {
                val curUi = _uiState.value
                if (curUi.callState == com.kostadinosk.pulsemesh.service.CallSignalingState.IN_CALL_ACTIVE ||
                    curUi.duplexCallState.signalingState == com.kostadinosk.pulsemesh.service.CallSignalingState.IN_CALL_ACTIVE
                ) {
                    callAcceptConfirmedByPeer = true
                    acceptSignalRetryJob?.cancel()
                    acceptSignalRetryJob = null
                    tacticalCallService.markCallAcceptAcked()
                    _uiState.update {
                        it.copy(
                            nodes = updatedNodes,
                            activePeerCount = peerCount,
                            callAckConfirmed = true
                        )
                    }
                }
            }
            "CALL_DECLINE" -> {
                val curUi = _uiState.value
                if (curUi.callState == com.kostadinosk.pulsemesh.service.CallSignalingState.IDLE &&
                    curUi.duplexCallState.signalingState == com.kostadinosk.pulsemesh.service.CallSignalingState.IDLE
                ) {
                    return
                }
                val isConnectedInCall = curUi.callState == com.kostadinosk.pulsemesh.service.CallSignalingState.IN_CALL_ACTIVE ||
                    curUi.duplexCallState.isInCall ||
                    curUi.duplexCallState.signalingState == com.kostadinosk.pulsemesh.service.CallSignalingState.IN_CALL_ACTIVE ||
                    tacticalCallService.callState.value.isInCall
                val isRingingOutgoingOnly = !isConnectedInCall && (
                    curUi.callState == com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING ||
                        curUi.duplexCallState.signalingState == com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING ||
                        tacticalCallService.callState.value.signalingState == com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING
                    )
                val peerIdForVm = curUi.activePrivateCallNode?.id
                    ?: curUi.remoteCallerId.ifBlank { fallbackCallNode.id }
                val peerNameForVm = curUi.activePrivateCallNode?.callsign
                    ?: curUi.remoteCallerName.ifBlank { fallbackCallNode.callsign }
                lastCallEndedMs = System.currentTimeMillis()
                lastEndedPeerNormId = normSrc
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
                if (isRingingOutgoingOnly) {
                    tacticalCallService.enterVoicemailRecordingMode(
                        peerId = peerIdForVm,
                        peerCallsign = peerNameForVm,
                        promptBanner = "RECIPIENT HUNG UP — SPEAK YOUR MESSAGE, THEN TAP HANG UP TO SEND",
                        spokenPrompt = "The recipient hung up. Please say what you want to send, then press hang up."
                    )
                } else {
                    tacticalCallService.endCall(isUserBusy = false)
                }
                _uiState.update {
                    it.copy(
                        nodes = updatedNodes,
                        activePeerCount = peerCount,
                        callState = com.kostadinosk.pulsemesh.service.CallSignalingState.IDLE,
                        remoteCallerId = "",
                        remoteCallerName = "",
                        activeCallTargetId = "ALL",
                        activeSpeakingBanner = "",
                        isPrivateCallActive = false,
                        activePrivateCallNode = null,
                        incomingPrivateCall = null,
                        callAckConfirmed = false
                    )
                }
                triggerHaptic(60)
            }
            "WEBRTC_OFFER", "WEBRTC_ANSWER", "WEBRTC_ICE" -> {
                if (packet.payload.isNotBlank()) {
                    voiceTransportEngine.onRemoteSignal(packet.payload)
                }
                // Also relay WebRTC P2P signaling frames to connected Web/iPhone PWA clients over /ws & SSE
                pulseMeshWebServer.notifyCallSignal(
                    type = packet.type,
                    srcNodeId = packet.srcNodeId,
                    srcCallsign = effectiveCallsign,
                    dstNodeId = packet.dstNodeId.ifBlank { "ALL" },
                    payload = packet.payload
                )
            }
            "CALL_END" -> {
                val curUi = _uiState.value
                if (curUi.callState == com.kostadinosk.pulsemesh.service.CallSignalingState.IDLE &&
                    curUi.duplexCallState.signalingState == com.kostadinosk.pulsemesh.service.CallSignalingState.IDLE
                ) {
                    return
                }
                val activePeerNorm = normalizeId(
                    curUi.activePrivateCallNode?.id
                        ?: curUi.incomingPrivateCall?.id
                        ?: curUi.remoteCallerId
                )
                val matchesActivePeer = curUi.activeCallTargetId.equals("ALL", ignoreCase = true) ||
                    activePeerNorm.isBlank() ||
                    activePeerNorm == normSrc ||
                    normalizeId(packet.dstNodeId) == normSelf
                if (!matchesActivePeer) return

                // Only trigger Voicemail Recording if the outgoing call was STILL RINGING and had NOT yet been accepted!
                // If the peer already accepted the call (IN_CALL_ACTIVE) and then hung up, end the call cleanly with NO voicemail.
                val isConnectedInCall = curUi.callState == com.kostadinosk.pulsemesh.service.CallSignalingState.IN_CALL_ACTIVE ||
                    curUi.duplexCallState.isInCall ||
                    curUi.duplexCallState.signalingState == com.kostadinosk.pulsemesh.service.CallSignalingState.IN_CALL_ACTIVE ||
                    tacticalCallService.callState.value.isInCall
                val isRingingOutgoingOnly = !isConnectedInCall && (
                    curUi.callState == com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING ||
                        curUi.duplexCallState.signalingState == com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING ||
                        tacticalCallService.callState.value.signalingState == com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING
                    )

                val peerIdForVm = curUi.activePrivateCallNode?.id
                    ?: curUi.remoteCallerId.ifBlank { fallbackCallNode.id }
                val peerNameForVm = curUi.activePrivateCallNode?.callsign
                    ?: curUi.remoteCallerName.ifBlank { fallbackCallNode.callsign }

                lastCallEndedMs = System.currentTimeMillis()
                lastEndedPeerNormId = normSrc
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
                if (isRingingOutgoingOnly) {
                    tacticalCallService.enterVoicemailRecordingMode(
                        peerId = peerIdForVm,
                        peerCallsign = peerNameForVm,
                        promptBanner = "RECIPIENT HUNG UP — SPEAK YOUR MESSAGE, THEN TAP HANG UP TO SEND",
                        spokenPrompt = "The recipient hung up. Please say what you want to send, then press hang up."
                    )
                } else {
                    tacticalCallService.endCall(isUserBusy = false)
                    voiceCallController.clearSession()
                    voiceTransportEngine.stopCall()
                    conferenceAudioMixer.clear()
                    runCatching { com.kostadinosk.pulsemesh.voice.PulseMeshTelecomConnectionService.markCallEnded() }
                }
                _uiState.update {
                    it.copy(
                        nodes = updatedNodes,
                        activePeerCount = peerCount,
                        callState = com.kostadinosk.pulsemesh.service.CallSignalingState.IDLE,
                        remoteCallerId = "",
                        remoteCallerName = "",
                        activeCallTargetId = "ALL",
                        activeSpeakingBanner = "",
                        isPrivateCallActive = false,
                        activePrivateCallNode = null,
                        incomingPrivateCall = null,
                        callAckConfirmed = false
                    )
                }
                triggerHaptic(40)
            }
            "WEBRTC_SIGNAL" -> {
                if (packet.payload.isNotBlank()) {
                    val isOffer = runCatching {
                        org.json.JSONObject(packet.payload).optString("kind") == "offer"
                    }.getOrDefault(false)
                    if (isOffer && _uiState.value.duplexCallState.isInCall) {
                        val callId = voiceCallController.currentCallId().ifBlank { "call_${System.currentTimeMillis()}" }
                        voiceTransportEngine.startCall(
                            callId = callId,
                            peerNodeId = fallbackCallNode.id,
                            isCaller = false,
                            iceServers = emptyList(),
                            onOutboundAudio = {},
                            onSignalMessage = { sigJson ->
                                sendCallControlBurst(type = "WEBRTC_SIGNAL", targetNodeId = fallbackCallNode.id, payload = sigJson, repeatCount = 1, spacingMs = 50L)
                            }
                        )
                    }
                    voiceTransportEngine.onRemoteSignal(packet.payload)
                }
            }
            "PTT_FLOOR" -> {
                val obj = runCatching { org.json.JSONObject(packet.payload) }.getOrNull()
                if (obj != null) {
                    pttChannelController.onRemoteFloorSignal(
                        channelId = obj.optString("ch", "#tactical"),
                        speakerNodeId = packet.srcNodeId,
                        speakerCallsign = effectiveCallsign,
                        timestampMs = obj.optLong("ts", packet.timestamp),
                        acquired = obj.optBoolean("acquired", true)
                    )
                }
            }
            "WAYPOINT" -> {
                val wpObj = runCatching { org.json.JSONObject(packet.payload) }.getOrNull()
                val wpId = wpObj?.optString("id")?.ifBlank { packet.packetId } ?: packet.packetId
                val wpTitle = wpObj?.optString("title")?.ifBlank { "Tactical Pin" } ?: packet.payload.ifBlank { "Tactical Pin" }
                val wpTypeStr = wpObj?.optString("type").orEmpty()
                val wpType = runCatching { WaypointType.valueOf(wpTypeStr) }.getOrDefault(WaypointType.RALLY)
                val wpLat = wpObj?.optDouble("lat", packet.lat ?: 0.0) ?: (packet.lat ?: 0.0)
                val wpLon = wpObj?.optDouble("lon", packet.lng ?: 0.0) ?: (packet.lng ?: 0.0)
                val creator = wpObj?.optString("creator")?.ifBlank { effectiveCallsign } ?: effectiveCallsign
                val wpTs = wpObj?.optLong("ts", packet.timestamp) ?: packet.timestamp

                if (wpLat != 0.0 || wpLon != 0.0) {
                    val incomingWp = TacticalWaypoint(
                        id = wpId,
                        title = wpTitle,
                        type = wpType,
                        latitude = wpLat,
                        longitude = wpLon,
                        creatorCallsign = creator,
                        timestamp = wpTs,
                        payloadHex = "0x${wpId.hashCode().toUInt().toString(16).uppercase()}"
                    )
                    val wpPkt = MeshPacket(
                        id = packet.packetId,
                        sourceId = peerNode?.id ?: canonicalSrcId,
                        destId = "ALL",
                        sourceCallsign = effectiveCallsign,
                        type = PacketType.WAYPOINT,
                        content = "SHARED PIN [$wpTypeStr]: $wpTitle @ ${String.format("%.4f", wpLat)}, ${String.format("%.4f", wpLon)}",
                        hops = receivedHops,
                        rssiDbm = resolvedRssiDbm,
                        transport = "Shared Map Pin",
                        rawHexBadge = "[WAYPOINT | $canonicalSrcId->ALL | Hop $receivedHops]",
                        isIncoming = true,
                        waypointData = incomingWp
                    )
                    _uiState.update { current ->
                        val dedupWps = current.waypoints.filterNot { it.id == incomingWp.id } + incomingWp
                        current.copy(
                            nodes = updatedNodes,
                            activePeerCount = peerCount,
                            waypoints = dedupWps,
                            packets = listOf(wpPkt) + current.packets
                        )
                    }
                    triggerHaptic(50)
                } else {
                    _uiState.update {
                        it.copy(
                            nodes = updatedNodes,
                            activePeerCount = peerCount
                        )
                    }
                }
            }
            "SOS" -> {
                val sosPkt = MeshPacket(
                    id = packet.packetId,
                    sourceId = peerNode?.id ?: canonicalSrcId,
                    destId = "ALL",
                    sourceCallsign = effectiveCallsign,
                    type = PacketType.SOS,
                    content = "SOS ALERT FROM $effectiveCallsign: ${packet.payload}",
                    hops = receivedHops,
                    rssiDbm = resolvedRssiDbm,
                    transport = resolvedTransport,
                    rawHexBadge = "[SOS | $canonicalSrcId->ALL | Hop $receivedHops | PRIORITY]",
                    isIncoming = true,
                    timestamp = packet.timestamp
                )
                persistentChatManager.savePacket("channel_primary", sosPkt)
                val updatedWps = if (packet.lat != null && packet.lng != null && (packet.lat != 0.0 || packet.lng != 0.0)) {
                    val sosWp = TacticalWaypoint(
                        id = "SOS-${normSrc}",
                        title = "SOS: $effectiveCallsign",
                        type = WaypointType.SOS,
                        latitude = packet.lat,
                        longitude = packet.lng,
                        creatorCallsign = effectiveCallsign,
                        timestamp = packet.timestamp,
                        payloadHex = "0xSOS"
                    )
                    _uiState.value.waypoints.filterNot { it.id == sosWp.id } + sosWp
                } else {
                    _uiState.value.waypoints
                }
                _uiState.update {
                    it.copy(
                        nodes = updatedNodes,
                        activePeerCount = peerCount,
                        waypoints = updatedWps,
                        packets = listOf(sosPkt) + it.packets,
                        incomingSosAlert = "SOS FROM $effectiveCallsign: ${packet.payload.ifBlank { "EMERGENCY DISTRESS" }}"
                    )
                }
                audioService.playSosAlarmPulse()
                if (!appInForeground || _uiState.value.selectedTabIndex != 1) {
                    notificationManager.showChatNotification(
                        threadId = "channel_primary",
                        senderCallsign = "⚠ SOS: $effectiveCallsign",
                        senderNodeId = canonicalSrcId,
                        messagePreview = packet.payload.ifBlank { "EMERGENCY SOS DISTRESS BEACON" },
                        transport = resolvedTransport
                    )
                }
                refreshConversationsList()
                triggerHaptic(320)
            }
            "SOS_CLEAR" -> {
                _uiState.update { cur ->
                    cur.copy(
                        nodes = updatedNodes,
                        activePeerCount = peerCount,
                        incomingSosAlert = if (cur.incomingSosAlert.contains(effectiveCallsign, ignoreCase = true) ||
                            cur.incomingSosAlert.contains(canonicalSrcId, ignoreCase = true)
                        ) "" else cur.incomingSosAlert,
                        waypoints = cur.waypoints.filterNot { wp ->
                            wp.type == WaypointType.SOS && (
                                wp.id.equals("SOS-$normSrc", ignoreCase = true) ||
                                    wp.id.equals("SOS-${canonicalSrcId.takeLast(4)}", ignoreCase = true) ||
                                    wp.creatorCallsign.equals(effectiveCallsign, ignoreCase = true)
                                )
                        }
                    )
                }
                val clrPkt = MeshPacket(
                    id = packet.packetId,
                    sourceId = peerNode?.id ?: canonicalSrcId,
                    destId = "ALL",
                    sourceCallsign = effectiveCallsign,
                    type = PacketType.TEXT,
                    content = packet.payload.ifBlank { "SOS CLEARED by $effectiveCallsign" },
                    hops = receivedHops,
                    transport = resolvedTransport,
                    rawHexBadge = "[SOS_CLEAR | $canonicalSrcId->ALL | Hop $receivedHops]",
                    isIncoming = true,
                    timestamp = packet.timestamp
                )
                persistentChatManager.savePacket("channel_primary", clrPkt)
                refreshConversationsList()
            }
            "QUICK_STATUS" -> {
                val statusObj = runCatching { org.json.JSONObject(packet.payload) }.getOrNull()
                val rawCode = statusObj?.optString("code")?.ifBlank { packet.payload } ?: packet.payload
                val speakFlag = statusObj?.optBoolean("voice", true) ?: true
                val qs = QuickStatusCode.fromCode(rawCode)
                val isGreek = _uiState.value.appLanguage == "el"
                val label = if (qs != null) (if (isGreek) qs.labelEl else qs.labelEn) else rawCode.take(32)
                peersBackingMap[normSrc]?.let { pNode ->
                    peersBackingMap[normSrc] = pNode.copy(
                        quickStatus = label,
                        quickStatusAtMs = packet.timestamp
                    )
                }
                val qsPkt = MeshPacket(
                    id = packet.packetId,
                    sourceId = peerNode?.id ?: canonicalSrcId,
                    destId = "ALL",
                    sourceCallsign = effectiveCallsign,
                    type = PacketType.TEXT,
                    content = "[STATUS] $label",
                    hops = receivedHops,
                    transport = resolvedTransport,
                    rawHexBadge = "[STATUS | $canonicalSrcId->ALL | Hop $receivedHops]",
                    isIncoming = true,
                    timestamp = packet.timestamp
                )
                persistentChatManager.savePacket("channel_primary", qsPkt)
                _uiState.update { cur ->
                    val merged = buildMergedNodesList(cur.nodes)
                    cur.copy(nodes = merged, activePeerCount = merged.count { !it.isSelf })
                }
                refreshConversationsList()
                if (speakFlag && _uiState.value.quickStatusVoiceEnabled) {
                    val spoken = if (qs != null) (if (isGreek) qs.spokenEl else qs.spokenEn) else label
                    speakStatusAnnouncement("$effectiveCallsign: $spoken")
                }
                triggerHaptic(35)
            }
            "REACTION" -> {
                var targetId = ""
                var emoji = ""
                val jsonObj = runCatching { org.json.JSONObject(packet.payload) }.getOrNull()
                if (jsonObj != null) {
                    targetId = jsonObj.optString("targetId").trim()
                    emoji = jsonObj.optString("emoji").trim()
                } else if (packet.payload.contains("|")) {
                    val parts = packet.payload.split("|", limit = 2)
                    targetId = parts[0].trim()
                    emoji = parts.getOrElse(1) { "" }.trim()
                }
                if (targetId.isNotBlank() && emoji.isNotBlank()) {
                    if (persistentChatManager.toggleReaction(targetId, emoji, effectiveCallsign)) {
                        refreshConversationsList()
                        pulseMeshWebServer.notifyStateChanged()
                    }
                }
            }
            "WEATHER_ALERT" -> {
                val wxPkt = MeshPacket(
                    id = packet.packetId,
                    sourceId = peerNode?.id ?: canonicalSrcId,
                    destId = "ALL",
                    sourceCallsign = effectiveCallsign,
                    type = PacketType.TEXT,
                    content = "⛈️ ${packet.payload.ifBlank { "BAROMETRIC STORM WARNING" }}",
                    hops = receivedHops,
                    transport = resolvedTransport,
                    rawHexBadge = "[WEATHER | $canonicalSrcId->ALL | Hop $receivedHops]",
                    isIncoming = true,
                    timestamp = packet.timestamp
                )
                persistentChatManager.savePacket("channel_primary", wxPkt)
                refreshConversationsList()
                triggerHaptic(60)
            }
            "TILE_REQ" -> {
                // Gateway Peer serves offline neighbors' map tile requests over BLE/Wi-Fi Direct!
                if (state.isInternetEnabled && state.internetGatewayBridgeEnabled && hasValidatedOsInternet()) {
                    runCatching {
                        val obj = org.json.JSONObject(packet.payload)
                        val z = obj.optInt("z", -1)
                        val x = obj.optInt("x", -1)
                        val y = obj.optInt("y", -1)
                        if (z in 0..19 && x >= 0 && y >= 0) {
                            viewModelScope.launch(Dispatchers.IO) {
                                val pngBytes = com.kostadinosk.pulsemesh.util.NativeTileMapManager.fetchTileBytesOnline(
                                    context = getApplication(),
                                    z = z,
                                    x = x,
                                    y = y
                                )
                                if (pngBytes != null && pngBytes.size in 32..65536) {
                                    val b64 = android.util.Base64.encodeToString(pngBytes, android.util.Base64.NO_WRAP)
                                    val payloadJson = org.json.JSONObject().apply {
                                        put("z", z)
                                        put("x", x)
                                        put("y", y)
                                        put("b64", b64)
                                    }.toString()
                                    val replyPkt = com.kostadinosk.pulsemesh.service.WireMeshPacket(
                                        packetId = "tile_${z}_${x}_${y}_${System.currentTimeMillis() and 0xFFFF}",
                                        srcNodeId = state.localNodeId,
                                        srcCallsign = state.operatorCallsign,
                                        dstNodeId = canonicalSrcId,
                                        type = "MAP_TILE_SYNC",
                                        payload = payloadJson,
                                        ttl = 3,
                                        hops = 0,
                                        isGateway = true
                                    )
                                    val replyJson = org.json.JSONObject().apply {
                                        put("id", replyPkt.packetId)
                                        put("packetId", replyPkt.packetId)
                                        put("type", "MAP_TILE_SYNC")
                                        put("t", "MAP_TILE_SYNC")
                                        put("srcId", replyPkt.srcNodeId)
                                        put("src", replyPkt.srcNodeId)
                                        put("srcName", replyPkt.srcCallsign)
                                        put("cs", replyPkt.srcCallsign)
                                        put("dstId", replyPkt.dstNodeId)
                                        put("dst", replyPkt.dstNodeId)
                                        put("ttl", replyPkt.ttl)
                                        put("hops", 0)
                                        put("gw", true)
                                        put("payload", payloadJson)
                                        put("p", payloadJson)
                                    }.toString()
                                    autoHotspotNegotiator.sendPacket(replyJson)
                                    offGridBleEngine.broadcastPacketChunked(replyPkt)
                                }
                            }
                        }
                    }
                }
            }
            "MAP_TILE_SYNC" -> {
                runCatching {
                    val obj = org.json.JSONObject(packet.payload)
                    val z = obj.optInt("z", -1)
                    val x = obj.optInt("x", -1)
                    val y = obj.optInt("y", -1)
                    val b64 = obj.optString("b64", "")
                    if (z in 0..19 && x >= 0 && y >= 0 && b64.isNotBlank()) {
                        viewModelScope.launch(Dispatchers.IO) {
                            val ok = com.kostadinosk.pulsemesh.util.NativeTileMapManager.importCachedTileChunk(
                                context = getApplication(),
                                z = z,
                                x = x,
                                y = y,
                                base64Png = b64
                            )
                            if (ok) {
                                _uiState.update {
                                    it.copy(
                                        p2pTileSyncStatus = "Received offline map tile z=$z/$x/$y from $effectiveCallsign"
                                    )
                                }
                            }
                        }
                    }
                }
            }
            "TRAIL_SYNC" -> {
                runCatching {
                    val arr = org.json.JSONArray(packet.payload)
                    val incomingPts = mutableListOf<BreadcrumbPoint>()
                    for (i in 0 until arr.length()) {
                        val item = arr.optJSONObject(i) ?: continue
                        val lat = item.optDouble("lat", Double.NaN)
                        val lon = item.optDouble("lon", Double.NaN)
                        if (!lat.isNaN() && !lon.isNaN()) {
                            incomingPts.add(
                                BreadcrumbPoint(
                                    lat = lat,
                                    lon = lon,
                                    altM = item.optDouble("altM", 0.0),
                                    timestamp = item.optLong("ts", System.currentTimeMillis())
                                )
                            )
                        }
                    }
                    if (incomingPts.isNotEmpty()) {
                        val merged = (_uiState.value.breadcrumbs + incomingPts).takeLast(500)
                        prefs.saveBreadcrumbs(merged)
                        _uiState.update { it.copy(breadcrumbs = merged) }
                    }
                }
            }
            else -> {
                if (packet.type.startsWith("KEY_VERIFY:")) {
                    val rxChecksum = packet.type.substringAfter("KEY_VERIFY:").toIntOrNull() ?: -1
                    val peerKey = prefs.getPendingChangedPeerPublicKey(canonicalSrcId)
                        ?: prefs.getPeerPublicKey(canonicalSrcId)
                        ?: peersBackingMap[normSrc]?.publicKeyBase64
                        ?: ""
                    if (rxChecksum >= 0 && peerKey.isNotBlank()) {
                        val expectedChecksum = com.kostadinosk.pulsemesh.service.Bell202AcousticModem.fingerprintChecksum8(peerKey)
                        if (rxChecksum == expectedChecksum) {
                            acceptChangedPeerKey(canonicalSrcId)
                            triggerHaptic(75)
                        }
                    }
                }
                // For background HEARTBEAT / GPS_BEACON, registerOrUpdatePeerInstant already handled throttled UI updates
            }
        }
        pulseMeshWebServer.notifyStateChanged()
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

    private fun resolveUsernameForNodeId(nodeId: String): String {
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
    private fun sendCallControlBurst(
        type: String,
        targetNodeId: String = "ALL",
        payload: String = "",
        repeatCount: Int = 3,
        spacingMs: Long = 120L
    ) {
        val state = _uiState.value
        val directPeerUsername = resolveUsernameForNodeId(targetNodeId)
        offGridBleEngine.clearPendingBleVoiceQueue()
        pulseMeshWebServer.notifyCallSignal(type, state.localNodeId, state.operatorCallsign, targetNodeId, payload)
        viewModelScope.launch(Dispatchers.IO) {
            repeat(repeatCount) { idx ->
                val rawPkt = com.kostadinosk.pulsemesh.service.WireMeshPacket(
                    packetId = "c_${System.currentTimeMillis() % 100000}_${idx}_${Random.nextInt(10, 99)}",
                    srcNodeId = state.localNodeId,
                    srcCallsign = state.operatorCallsign.take(12),
                    dstNodeId = targetNodeId,
                    type = type,
                    payload = payload,
                    ttl = 7,
                    hops = 0,
                    senderPubKey = prefs.ecPublicKey,
                    srcUsername = state.claimedUsername,
                    dstUsername = directPeerUsername
                )
                val pkt = if (prefs.ecPrivateKey.isNotBlank() &&
                    com.kostadinosk.pulsemesh.service.SignedMeshPacketGuard.isCriticalSignedType(rawPkt.type)
                ) {
                    com.kostadinosk.pulsemesh.service.SignedMeshPacketGuard.signPacketHeader(rawPkt, prefs.ecPrivateKey)
                } else {
                    rawPkt
                }
                val unifiedJson = org.json.JSONObject().apply {
                    put("id", pkt.packetId)
                    put("type", pkt.type)
                    put("t", pkt.type)
                    put("srcId", pkt.srcNodeId)
                    put("src", pkt.srcNodeId)
                    put("srcName", pkt.srcCallsign)
                    put("cs", pkt.srcCallsign)
                    put("dstId", pkt.dstNodeId)
                    put("dst", pkt.dstNodeId)
                    put("ttl", pkt.ttl)
                    put("hops", pkt.hops)
                    put("ts", pkt.timestamp)
                    if (pkt.senderPubKey.isNotBlank()) {
                        put("pk", pkt.senderPubKey)
                    }
                    if (pkt.srcEphemeralId.isNotBlank()) {
                        put("ep", pkt.srcEphemeralId)
                    }
                    if (pkt.headerSig.isNotBlank()) {
                        put("sig", pkt.headerSig)
                    }
                    if (pkt.payload.isNotBlank()) {
                        put("payload", pkt.payload)
                        put("p", pkt.payload)
                    }
                }.toString()

                // 1. Hotspot TCP 45889 & UDP 45888
                runCatching { autoHotspotNegotiator.sendPacket(unifiedJson) }
                // 2. Bidirectional BLE GATT `0000CAFF` (plain JSON so control bursts never require PMB2 negotiation)
                runCatching { offGridBleEngine.broadcastPacketChunked(pkt, useCompactBinary = false) }
                // 3. Hybrid Relay + Direct @username Inbox (so @username contacts always ring even across channels)
                if (_uiState.value.isInternetEnabled) {
                    runCatching { meshNetworkService.broadcastPacket(pkt) }
                }
                if (directPeerUsername.isNotBlank() && (_uiState.value.isInternetEnabled || hasValidatedOsInternet())) {
                    if (idx == 0 || type == "CALL_ACCEPT" || type == "CALL_END") {
                        runCatching {
                            meshNetworkService.sendDirectPacketToUsername(
                                directPeerUsername,
                                pkt,
                                allowDirectSend = true
                            )
                        }
                    }
                }
                if (idx < repeatCount - 1) {
                    delay(spacingMs)
                }
            }
        }
    }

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
    fun startDuplexCall(node: MeshNode) {
        if (node.id != "ALL" && (node.callsign.isBlank() || !node.callsign.any { it.isLetterOrDigit() } || isBlockedFakeCallsign(node.callsign))) return
        val targetId = if (node.id.isBlank()) "ALL" else node.id
        lastCallEndedMs = 0L
        lastEndedPeerNormId = null
        callAcceptConfirmedByPeer = false
        acceptSignalRetryJob?.cancel()
        acceptSignalRetryJob = null
        offGridBleEngine.clearPendingBleVoiceQueue()
        audioService.isCallModeActive = true
        val initialRoute = audioRouteManager.applyCallStartDefaultRoute()
        selectAudioRoute(initialRoute)
        tacticalCallService.startOutgoingCall(targetId, node.callsign)
        escalateCallLinkToHighSpeedWifi(targetId)
        val callId = "call_${System.currentTimeMillis()}_${targetId.takeLast(6)}"
        val myPriv = prefs.ecPrivateKey
        if (targetId == "ALL") {
            val rawPass = _uiState.value.meshPassphrase.ifBlank { _uiState.value.meshChannel }
            val fallbackGroupKey = android.util.Base64.encodeToString(
                java.security.MessageDigest.getInstance("SHA-256").digest(rawPass.toByteArray(Charsets.UTF_8)),
                android.util.Base64.NO_WRAP
            )
            val groupKey = _uiState.value.meshGroups.firstOrNull()?.groupKeyBase64 ?: fallbackGroupKey
            voiceCallController.establishGroupVoiceSession(callId, groupKey)
        } else {
            val peerPub = prefs.getPeerPublicKey(targetId).orEmpty()
            if (myPriv.isNotBlank() && peerPub.isNotBlank()) {
                voiceCallController.establishPeerVoiceSession(callId, myPriv, peerPub)
            } else {
                ConnectionDoctor.logEvent(
                    ConnectionDoctor.Transport.CALL,
                    "CALL_KEY_EXCHANGE_REQUESTED",
                    "Call to ${ConnectionDoctor.redactId(targetId)} missing peer key; requesting KEY_ANNOUNCE"
                )
                announcePublicKey(force = true)
                requestPeerPublicKey(targetId)
            }
            conferenceAudioMixer.addOrUpdatePeer(targetId, node.callsign)
        }
        val curCallNetState = _uiState.value
        val hasAnyCallLink = curCallNetState.isInternetEnabled ||
            autoHotspotNegotiator.hasHighSpeedLink() ||
            curCallNetState.activePeerCount > 0 ||
            offGridBleEngine.isBleHardwareReady()
        if (!hasAnyCallLink) {
            ConnectionDoctor.logEvent(
                ConnectionDoctor.Transport.CALL,
                "CALL_NO_ACTIVE_LINK",
                "Call to ${ConnectionDoctor.redactId(targetId)} has no active BLE, Wi-Fi, or Relay link"
            )
            _uiState.update {
                it.copy(dmSecurityErrorBanner = "Call signaling has no active link (peer offline or radios disabled)")
            }
        } else {
            ConnectionDoctor.logEvent(
                ConnectionDoctor.Transport.CALL,
                "CALL_RING_INITIATED",
                "Signaling call to ${ConnectionDoctor.redactId(targetId)} over active links (wifi=${autoHotspotNegotiator.hasHighSpeedLink()}, ble=${offGridBleEngine.isBleHardwareReady()}, relay=${curCallNetState.isInternetEnabled})"
            )
        }
        runCatching {
            com.kostadinosk.pulsemesh.voice.PulseMeshTelecomConnectionService.reportOutgoingCall(
                getApplication(),
                callId,
                node.callsign
            )
        }
        offGridBleEngine.updateCallStateBeacon(
            com.kostadinosk.pulsemesh.service.OffGridBleMeshEngine.CALL_STATE_BYTE_RINGING_OUTGOING,
            targetId
        )
        _uiState.update {
            it.copy(
                callState = com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING,
                remoteCallerId = targetId,
                remoteCallerName = node.callsign,
                activeCallTargetId = targetId,
                activePrivateCallNode = node,
                isPrivateCallActive = true,
                callAckConfirmed = false,
                selectedTabIndex = 2
            )
        }

        sendCallControlBurst(type = "CALL_RING", targetNodeId = targetId, payload = "RING", repeatCount = 2, spacingMs = 120L)
        ringSignalRepeatJob?.cancel()
        ringSignalRepeatJob = viewModelScope.launch(Dispatchers.IO) {
            while (isActive && _uiState.value.duplexCallState.signalingState == com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING) {
                delay(2000L)
                if (isActive && _uiState.value.duplexCallState.signalingState == com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING) {
                    sendCallControlBurst(type = "CALL_RING", targetNodeId = targetId, payload = "RING", repeatCount = 1, spacingMs = 120L)
                }
            }
        }
        triggerHaptic(60)
    }

    /**
     * Tapping "Accept":
     * - Immediately stops incoming vibration, sets `callState = IN_CALL_ACTIVE`, sets 0xCAFE `callStateByte = 0x02`,
     *   clears any pending BLE voice queue, sends `type = "CALL_ACCEPT"` 3 times (spaced 120ms apart),
     *   waits `300ms` before starting microphone capture so the `CALL_ACCEPT` signal reaches the caller cleanly,
     *   and runs a persistent `acceptSignalRetryJob` every 550ms (up to 8s) until `CALL_ACCEPT_ACK` or `VOICE` arrives from the caller!
     */
    fun acceptDuplexCall() {
        val cur = _uiState.value
        val isRinging = cur.callState == com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_INCOMING ||
            cur.callState == com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING ||
            cur.duplexCallState.signalingState == com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_INCOMING ||
            cur.duplexCallState.signalingState == com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING
        if (!isRinging) return

        val caller = cur.incomingPrivateCall ?: cur.duplexCallState.let {
            if (it.peerNodeId.isNotBlank()) MeshNode(id = it.peerNodeId, callsign = it.peerCallsign) else null
        } ?: cur.let {
            if (it.remoteCallerId.isNotBlank()) MeshNode(id = it.remoteCallerId, callsign = it.remoteCallerName.ifBlank { it.remoteCallerId }) else null
        } ?: return

        val replyTarget = if (cur.activeCallTargetId.equals("ALL", ignoreCase = true) && caller.id == "ALL") {
            "ALL"
        } else {
            caller.id.ifBlank { "ALL" }
        }

        lastCallEndedMs = 0L
        lastEndedPeerNormId = null
        callAcceptConfirmedByPeer = false
        ringSignalRepeatJob?.cancel()
        ringSignalRepeatJob = null
        acceptSignalRetryJob?.cancel()
        audioService.isCallModeActive = true
        val initialRoute = audioRouteManager.applyCallStartDefaultRoute()
        selectAudioRoute(initialRoute)
        escalateCallLinkToHighSpeedWifi(replyTarget)
        acceptSignalRetryJob = null
        offGridBleEngine.clearPendingBleVoiceQueue()

        offGridBleEngine.updateCallStateBeacon(
            com.kostadinosk.pulsemesh.service.OffGridBleMeshEngine.CALL_STATE_BYTE_IN_CALL_ACTIVE,
            replyTarget
        )

        // Minimal 60ms delay on BLE (0ms on Wi-Fi) so CALL_ACCEPT signal dispatches and mic starts with minimal latency
        val micDelay = if (autoHotspotNegotiator.hasHighSpeedLink()) 0L else 60L
        tacticalCallService.acceptCall(startMicDelayMs = micDelay)
        val acceptCallId = voiceCallController.currentCallId().ifBlank { "call_${System.currentTimeMillis()}_${replyTarget.takeLast(6)}" }
        val myPriv = prefs.ecPrivateKey
        if (!voiceCallController.hasActiveVoiceKey()) {
            if (replyTarget == "ALL") {
                val rawPass = _uiState.value.meshPassphrase.ifBlank { _uiState.value.meshChannel }
                val fallbackGroupKey = android.util.Base64.encodeToString(
                    java.security.MessageDigest.getInstance("SHA-256").digest(rawPass.toByteArray(Charsets.UTF_8)),
                    android.util.Base64.NO_WRAP
                )
                val gKey = _uiState.value.meshGroups.firstOrNull()?.groupKeyBase64 ?: fallbackGroupKey
                voiceCallController.establishGroupVoiceSession(acceptCallId, gKey)
            } else {
                val peerPub = prefs.getPeerPublicKey(replyTarget).orEmpty()
                if (myPriv.isNotBlank() && peerPub.isNotBlank()) {
                    voiceCallController.establishPeerVoiceSession(acceptCallId, myPriv, peerPub)
                }
                conferenceAudioMixer.addOrUpdatePeer(replyTarget, caller.callsign)
            }
        }
        runCatching {
            com.kostadinosk.pulsemesh.voice.PulseMeshTelecomConnectionService.markCallActive()
        }
        syncBackgroundRelayService()
        notificationManager.clearCallNotification()
        _uiState.update {
            it.copy(
                callState = com.kostadinosk.pulsemesh.service.CallSignalingState.IN_CALL_ACTIVE,
                remoteCallerId = caller.id,
                remoteCallerName = caller.callsign,
                activeCallTargetId = replyTarget,
                incomingPrivateCall = null,
                activePrivateCallNode = caller,
                isPrivateCallActive = true,
                callAckConfirmed = false,
                selectedTabIndex = 2
            )
        }

        // Send CALL_ACCEPT 3 times (spaced 120ms apart) across Hotspot TCP/UDP + BLE L2CAP/GATT + Hybrid
        sendCallControlBurst(
            type = "CALL_ACCEPT",
            targetNodeId = replyTarget,
            payload = "ACCEPT",
            repeatCount = 3,
            spacingMs = 120L
        )

        // Persistent 3-Way Handshake Retry Loop: re-send CALL_ACCEPT every 550ms until CALL_ACCEPT_ACK or VOICE arrives
        acceptSignalRetryJob = viewModelScope.launch(Dispatchers.IO) {
            var retries = 0
            while (isActive &&
                !callAcceptConfirmedByPeer &&
                retries < 14 &&
                (_uiState.value.callState == com.kostadinosk.pulsemesh.service.CallSignalingState.IN_CALL_ACTIVE ||
                    _uiState.value.duplexCallState.signalingState == com.kostadinosk.pulsemesh.service.CallSignalingState.IN_CALL_ACTIVE)
            ) {
                delay(550L)
                if (!isActive || callAcceptConfirmedByPeer) break
                val stillActive = _uiState.value.callState == com.kostadinosk.pulsemesh.service.CallSignalingState.IN_CALL_ACTIVE ||
                    _uiState.value.duplexCallState.signalingState == com.kostadinosk.pulsemesh.service.CallSignalingState.IN_CALL_ACTIVE
                if (!stillActive) break
                retries++
                offGridBleEngine.updateCallStateBeacon(
                    com.kostadinosk.pulsemesh.service.OffGridBleMeshEngine.CALL_STATE_BYTE_IN_CALL_ACTIVE,
                    replyTarget
                )
                sendCallControlBurst(
                    type = "CALL_ACCEPT",
                    targetNodeId = replyTarget,
                    payload = "ACCEPT",
                    repeatCount = 1,
                    spacingMs = 90L
                )
            }
        }
        triggerHaptic(50)
    }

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
    fun endDuplexCall() {
        val prevCallState = tacticalCallService.callState.value
        val targetId = _uiState.value.activePrivateCallNode?.id
            ?: _uiState.value.activeCallTargetId.ifBlank {
                _uiState.value.remoteCallerId.ifBlank {
                    prevCallState.peerNodeId.ifBlank { "ALL" }
                }
            }
        val targetName = _uiState.value.activePrivateCallNode?.callsign
            ?: _uiState.value.remoteCallerName.ifBlank { prevCallState.peerCallsign.ifBlank { "Peer" } }
        if (prevCallState.isInCall && prevCallState.durationSeconds > 0) {
            val mins = prevCallState.durationSeconds / 60
            val secs = prevCallState.durationSeconds % 60
            val durStr = if (mins > 0) "${mins}m ${secs}s" else "${secs}s"
            recordCallEventInChat(targetId, targetName, "Voice call • $durStr", isOutgoing = true)
        } else if (prevCallState.isRinging) {
            recordCallEventInChat(targetId, targetName, "Cancelled voice call", isOutgoing = true)
        }
        lastCallEndedMs = System.currentTimeMillis()
        lastEndedPeerNormId = if (!targetId.equals("ALL", ignoreCase = true)) normalizeId(targetId) else null
        ringSignalRepeatJob?.cancel()
        ringSignalRepeatJob = null
        acceptSignalRetryJob?.cancel()
        acceptSignalRetryJob = null
        callAcceptConfirmedByPeer = false
        notificationManager.clearCallNotification()
        offGridBleEngine.updateCallStateBeacon(
            com.kostadinosk.pulsemesh.service.OffGridBleMeshEngine.CALL_STATE_BYTE_CALL_ENDED,
            targetId
        )

        val vmResult = if (tacticalCallService.callState.value.isRecordingVoicemail) {
            tacticalCallService.finishVoicemailAndEndCall()
        } else {
            tacticalCallService.endCall(isUserBusy = false)
            null
        }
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
                activePrivateCallNode = null,
                isPrivateCallActive = false,
                incomingPrivateCall = null,
                callAckConfirmed = false
            )
        }

        if (vmResult != null) {
            val (vmPeerId, vmPeerName, vmPayload) = vmResult
            val threadId = if (vmPeerId.equals("ALL", ignoreCase = true) || vmPeerId.isBlank()) {
                "channel_primary"
            } else {
                val peerNorm = normalizeId(vmPeerId)
                val existingDm = _uiState.value.conversations.find {
                    !it.peerNodeId.isNullOrBlank() && normalizeId(it.peerNodeId) == peerNorm
                }
                existingDm?.threadId ?: "dm_$vmPeerId"
            }
            sendMessageInThread(threadId, vmPayload)
            _uiState.update {
                it.copy(pttStatus = "VOICEMAIL SENT TO $vmPeerName")
            }
        } else {
            sendCallControlBurst(type = "CALL_END", targetNodeId = targetId, payload = "ENDED", repeatCount = 3, spacingMs = 150L)
        }
        triggerHaptic(40)
    }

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
    fun startSelectiveGroupCall(selectedPeers: List<MeshNode>) {
        val uniqueTargets = selectedPeers
            .filter { !it.isSelf && it.id.isNotBlank() }
            .distinctBy { normalizeId(it.id) }
        if (uniqueTargets.isEmpty()) {
            startGroupMeshCall()
            return
        }
        if (uniqueTargets.size == 1) {
            startDuplexCall(uniqueTargets.first())
            return
        }

        val label = uniqueTargets.take(3).joinToString(", ") { it.callsign } +
            if (uniqueTargets.size > 3) " +${uniqueTargets.size - 3}" else ""
        val participantNames = uniqueTargets.map { it.callsign }
        val groupCallId = "gcall_${System.currentTimeMillis()}"

        lastCallEndedMs = 0L
        lastEndedPeerNormId = null
        callAcceptConfirmedByPeer = false
        val initialRoute = audioRouteManager.applyCallStartDefaultRoute()
        selectAudioRoute(initialRoute)
        tacticalCallService.startOutgoingCall("ALL", "Group Call ($label)", participants = participantNames)
        escalateCallLinkToHighSpeedWifi(uniqueTargets.first().id)
        conferenceAudioMixer.clear()
        uniqueTargets.forEach { conferenceAudioMixer.addOrUpdatePeer(it.id, it.callsign) }

        val rawPass = _uiState.value.meshPassphrase.ifBlank { _uiState.value.meshChannel }
        val fallbackGroupKey = android.util.Base64.encodeToString(
            java.security.MessageDigest.getInstance("SHA-256").digest(rawPass.toByteArray(Charsets.UTF_8)),
            android.util.Base64.NO_WRAP
        )
        val gKey = _uiState.value.meshGroups.firstOrNull()?.groupKeyBase64 ?: fallbackGroupKey
        voiceCallController.establishGroupVoiceSession(groupCallId, gKey)

        _uiState.update {
            it.copy(
                callState = com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING,
                remoteCallerId = "ALL",
                remoteCallerName = "Group Call ($label)",
                activeCallTargetId = "ALL",
                activePrivateCallNode = null,
                isPrivateCallActive = true,
                callAckConfirmed = false,
                selectedTabIndex = 2
            )
        }

        val invitePayload = org.json.JSONObject().apply {
            put("callId", groupCallId)
            put("participants", org.json.JSONArray(participantNames))
        }.toString()
        uniqueTargets.forEach { target ->
            sendCallControlBurst(
                type = "GROUP_CALL_INVITE",
                targetNodeId = target.id,
                payload = invitePayload,
                repeatCount = 2,
                spacingMs = 110L
            )
        }
        ringSignalRepeatJob?.cancel()
        ringSignalRepeatJob = viewModelScope.launch(Dispatchers.IO) {
            while (isActive && _uiState.value.duplexCallState.signalingState == com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING) {
                delay(2200L)
                if (isActive && _uiState.value.duplexCallState.signalingState == com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING) {
                    uniqueTargets.forEach { target ->
                        sendCallControlBurst(
                            type = "GROUP_CALL_INVITE",
                            targetNodeId = target.id,
                            payload = invitePayload,
                            repeatCount = 1,
                            spacingMs = 90L
                        )
                    }
                }
            }
        }
        triggerHaptic(60)
    }

    private fun recordCallEventInChat(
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

    private fun scheduleAutoCheckInLoop(minutes: Int) {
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

    private fun broadcastAutomatedCheckInBeacon(intervalMin: Int) {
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

    private fun calculateRangeMultiplier(ble: Boolean, wifi: Boolean, scan: Boolean): Float = 1.0f

    private fun triggerHaptic(durationMs: Long) {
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

    private fun hashDuressPin(cleanPin: String): String {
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

    private fun requestMapTileFromGatewayPeer(z: Int, x: Int, y: Int): Boolean {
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
    ): Pair<Boolean, String> {
        val state = _uiState.value
        val activeUser = TacticalE2eeManager.normalizeUsername(state.claimedUsername)
        val normTarget = TacticalE2eeManager.normalizeUsername(targetUsername)
        val effectiveUser = normTarget.ifBlank { activeUser }

        val isLoggedInToTarget = activeUser.isNotBlank() && (normTarget.isBlank() || normTarget == activeUser)

        val matchingClaim = if (effectiveUser.isNotBlank()) {
            prefs.getAllKnownUsernameClaims().firstOrNull {
                TacticalE2eeManager.normalizeUsername(it.username) == effectiveUser
            }
        } else null

        if (!isLoggedInToTarget) {
            if (effectiveUser.isBlank()) {
                return Pair(false, "Sign in to an account first, or enter a @username with BOTH its PIN and Recovery Key.")
            }
            val cleanPin = pinInput.trim()
            val cleanRecovery = recoveryKeyInput.trim()
            if (cleanPin.isBlank() || cleanRecovery.isBlank()) {
                return Pair(false, "Authentication required: provide BOTH the PIN and Recovery Key for @$effectiveUser (or sign in first).")
            }
            if (matchingClaim == null) {
                return Pair(false, "No local credentials found for @$effectiveUser to verify PIN + Recovery Key.")
            }
            val salt = matchingClaim.saltHex.ifBlank { prefs.accountSaltHex }
            val pinVaultOk = matchingClaim.pinVault.isNotBlank() &&
                TacticalE2eeManager.decryptAccountVault(effectiveUser, salt, cleanPin, matchingClaim.pinVault) != null
            val pinHashOk = matchingClaim.pinHash.isNotBlank() &&
                TacticalE2eeManager.isValidLegacyAccountSecret(cleanPin) &&
                TacticalE2eeManager.hashAccountPin(effectiveUser, salt, cleanPin) == matchingClaim.pinHash
            val pinValid = pinVaultOk || pinHashOk

            val recoveryVaultOk = matchingClaim.recoveryVault.isNotBlank() && (
                TacticalE2eeManager.decryptAccountVault(
                    effectiveUser,
                    salt,
                    TacticalE2eeManager.normalizeRecoveryKey(cleanRecovery),
                    matchingClaim.recoveryVault
                ) != null ||
                    TacticalE2eeManager.decryptAccountVault(
                        effectiveUser,
                        salt,
                        cleanRecovery.uppercase(),
                        matchingClaim.recoveryVault
                    ) != null
                )
            val recoveryHashOk = matchingClaim.recoveryHash.isNotBlank() &&
                TacticalE2eeManager.hashRecoveryKey(effectiveUser, cleanRecovery) == matchingClaim.recoveryHash
            val recoveryValid = recoveryVaultOk || recoveryHashOk

            if (!pinValid || !recoveryValid) {
                val reason = when {
                    !pinValid && !recoveryValid -> "Both PIN and Recovery Key are invalid for @$effectiveUser."
                    !pinValid -> "Invalid PIN for @$effectiveUser (BOTH PIN and Recovery Key must match)."
                    else -> "Invalid Recovery Key for @$effectiveUser (BOTH PIN and Recovery Key must match)."
                }
                return Pair(false, "Deletion denied: $reason")
            }
        }

        val targetNodeId = matchingClaim?.nodeId ?: if (isLoggedInToTarget) state.localNodeId else ""

        val authTokenBeforeDelete = prefs.accountAuthToken
        val privKeyBeforeDelete = prefs.ecPrivateKey
        val erasedMsgs = persistentChatManager.deleteAllDataMatchingAccount(effectiveUser, targetNodeId)
        val deletedActive = prefs.deleteAccountInformation(effectiveUser)

        // Also delete from our Cloudflare Workers + D1 username registry when online
        if (effectiveUser.isNotBlank() && (authTokenBeforeDelete.isNotBlank() || privKeyBeforeDelete.isNotBlank())) {
            viewModelScope.launch(Dispatchers.IO) {
                meshNetworkService.deleteUsernameFromRelay(
                    username = effectiveUser,
                    authToken = authTokenBeforeDelete,
                    privateKeyBase64 = privKeyBeforeDelete,
                    allowDirectLookup = true
                )
            }
        }

        if (deletedActive) {
            dtnController.wipeAll()
            securityController.clearAllRatchetSessions()
            peersBackingMap.entries.removeIf { (_, node) ->
                val normN = normalizeId(node.id)
                (targetNodeId.isNotBlank() && normN == normalizeId(targetNodeId)) ||
                    (effectiveUser.isNotBlank() && node.callsign.contains("@$effectiveUser", ignoreCase = true))
            }
            _uiState.update { cur ->
                cur.copy(
                    localNodeId = prefs.nodeId,
                    operatorCallsign = prefs.operatorCallsign,
                    ecPublicKey = prefs.ecPublicKey,
                    ecFingerprint = prefs.fingerprint,
                    claimedUsername = "",
                    accountRecoveryKey = "",
                    hasAccountPin = false,
                    isUsernameOnHold = false,
                    pendingUsernameHold = "",
                    usernameAuthStatus = "Account data permanently erased",
                    pendingDtnCount = 0,
                    breadcrumbs = emptyList(),
                    meshGroups = emptyList(),
                    selectedThreadId = null
                )
            }
        } else {
            peersBackingMap.entries.removeIf { (_, node) ->
                (targetNodeId.isNotBlank() && normalizeId(node.id) == normalizeId(targetNodeId)) ||
                    (effectiveUser.isNotBlank() && node.callsign.contains("@$effectiveUser", ignoreCase = true))
            }
        }
        refreshConversationsList()
        triggerHaptic(80)
        val label = if (effectiveUser.isNotBlank()) "@$effectiveUser" else "active account"
        return Pair(true, "Deleted all local account data for $label ($erasedMsgs message(s) removed).")
    }

    // =========================================================================
    // PULSEMESH FIELD FEATURES
    // =========================================================================

    private fun speakStatusAnnouncement(phrase: String) {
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

    private fun startOrRestartDeadManCountdown(minutes: Int) {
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
    ) {
        val cleanPass = newPassphrase.trim()
        if (!TacticalE2eeManager.isValidVaultPassphrase(cleanPass)) {
            onResult(false, "Passphrase must be at least 12 characters, non-numeric, and not a common password.")
            return
        }
        val username = TacticalE2eeManager.normalizeUsername(prefs.claimedUsername)
        if (username.length < 3) {
            onResult(false, "No claimed @username found on this device.")
            return
        }
        val privKey = prefs.ecPrivateKey
        val pubKey = prefs.ecPublicKey
        if (!TacticalE2eeManager.isValidEcPrivateKeyBase64(privKey) || !TacticalE2eeManager.isValidEcPublicKeyBase64(pubKey)) {
            onResult(false, "Local EC identity keypair unavailable.")
            return
        }
        val existingClaim = prefs.getUsernameClaim(username)
        val saltHex = existingClaim?.saltHex?.takeIf { it.length >= 16 } ?: TacticalE2eeManager.generateAccountSaltHex()
        val authToken = prefs.accountAuthToken
        val recoveryKey = prefs.accountRecoveryKey.ifBlank { TacticalE2eeManager.generateRecoveryKey() }
        val nodeId = prefs.nodeId
        val displayName = prefs.operatorCallsign.ifBlank { "@$username" }
        val claimedAt = existingClaim?.claimedAt?.takeIf { it > 0L } ?: System.currentTimeMillis()

        val payload = com.kostadinosk.pulsemesh.crypto.AccountVaultPayload(
            privateKeyBase64 = privKey,
            publicKeyBase64 = pubKey,
            nodeId = nodeId,
            displayName = displayName,
            authToken = authToken,
            recoveryKey = recoveryKey,
            encryptionKeyEpoch = prefs.encryptionKeyEpoch
        )
        val newPinVault = TacticalE2eeManager.encryptAccountVault(username, saltHex, cleanPass, payload)
        val newRecoveryVault = TacticalE2eeManager.encryptAccountVault(
            username,
            saltHex,
            TacticalE2eeManager.normalizeRecoveryKey(recoveryKey),
            payload
        )
        val newUnlockProof = TacticalE2eeManager.deriveVaultUnlockProof(username, cleanPass)
        val newUnlockVerifierHash = TacticalE2eeManager.hashVaultUnlockProof(newUnlockProof)
        val claimSig = TacticalE2eeManager.signMessageWithEcKey(
            privKey,
            "PM_CLAIM_V2|$username|$nodeId|$pubKey|$claimedAt"
        )

        viewModelScope.launch(Dispatchers.IO) {
            var relayMsg = ""
            if (authToken.isNotBlank() && prefs.usernameRelayUrl.startsWith("http")) {
                runCatching {
                    val endpoint = "${prefs.usernameRelayUrl.trimEnd('/')}/v1/users/$username"
                    val conn = (java.net.URL(endpoint).openConnection() as java.net.HttpURLConnection).apply {
                        requestMethod = "PUT"
                        connectTimeout = 6_000
                        readTimeout = 6_000
                        doOutput = true
                        setRequestProperty("Content-Type", "application/json")
                        setRequestProperty("X-PulseMesh-Auth", authToken)
                    }
                    val bodyJson = org.json.JSONObject().apply {
                        put("nodeId", nodeId)
                        put("displayName", displayName)
                        put("publicKeyBase64", pubKey)
                        put("pinVault", newPinVault)
                        put("recoveryVault", newRecoveryVault)
                        put("unlockVerifierHash", newUnlockVerifierHash)
                        put("sig", claimSig)
                    }.toString()
                    conn.outputStream.use { it.write(bodyJson.toByteArray(Charsets.UTF_8)) }
                    val code = conn.responseCode
                    conn.disconnect()
                    if (code !in 200..299) {
                        relayMsg = " (relay returned HTTP $code; saved locally)"
                    }
                }.onFailure {
                    relayMsg = " (offline; saved locally)"
                }
            }

            prefs.saveUsernameClaim(
                com.kostadinosk.pulsemesh.crypto.UsernameClaimRecord(
                    username = username,
                    displayName = displayName,
                    nodeId = nodeId,
                    publicKeyBase64 = pubKey,
                    saltHex = saltHex,
                    claimedAt = claimedAt,
                    claimVersion = 3,
                    pinVault = newPinVault,
                    recoveryVault = newRecoveryVault,
                    authVerifierHash = existingClaim?.authVerifierHash.orEmpty(),
                    unlockVerifierHash = newUnlockVerifierHash,
                    signatureBase64 = claimSig
                )
            )
            prefs.vaultPassphraseV3Upgraded = true
            _uiState.update { it.copy(showVaultPassphraseUpgradePrompt = false) }
            withContext(Dispatchers.Main) {
                onResult(true, "Account vault upgraded to 12+ char PV3 passphrase$relayMsg.")
            }
        }
    }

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
    ): Int {
        if (ssid.isBlank() || passphrase.isBlank()) {
            ConnectionDoctor.logEvent(ConnectionDoctor.Transport.WIFI, "WIFI_CRED_EMPTY", "Skipped HOTSPOT_CRED_V2 share: blank SSID or passphrase")
            return 0
        }
        val state = _uiState.value
        val normSelf = normalizeId(state.localNodeId)
        val expiresAtMs = System.currentTimeMillis() + 30L * 60_000L
        val credPayload = org.json.JSONObject().apply {
            put("pmType", "HOTSPOT_CRED_V2")
            put("ssid", ssid)
            put("passphrase", passphrase)
            put("hostIp", hostIp.ifBlank { "192.168.49.1" })
            put("expiresAtMs", expiresAtMs)
            val tok = pulseMeshWebServer.getCurrentSessionToken()
            if (tok.isNotBlank()) put("portalToken", tok)
            val fp = state.webPortalStatus.tlsCertFingerprintSha256
            if (fp.isNotBlank()) put("tlsFingerprint", fp)
        }.toString()

        val normTarget = targetPeerId?.let { normalizeId(it) }.orEmpty()
        val candidatePeerIds = linkedSetOf<String>()
        if (normTarget.isNotBlank()) {
            candidatePeerIds.add(targetPeerId!!)
        } else {
            peersBackingMap.values.forEach { candidatePeerIds.add(it.id) }
        }

        var sentCount = 0
        for (candidateId in candidatePeerIds) {
            val normPeer = normalizeId(candidateId)
            if (normPeer.isBlank() || normPeer == normSelf) continue
            val peerPub = prefs.getPeerPublicKey(candidateId)?.takeIf { it.isNotBlank() }
            if (peerPub == null) {
                ConnectionDoctor.logEvent(
                    ConnectionDoctor.Transport.WIFI,
                    "WIFI_CRED_SKIPPED_NO_KEY",
                    "Cannot send HOTSPOT_CRED_V2 to ${ConnectionDoctor.redactId(candidateId)}: peer public key unknown"
                )
                continue
            }
            val enc = securityController.encryptDmResult(candidateId, peerPub, credPayload)
            if (enc is com.kostadinosk.pulsemesh.viewmodel.controllers.DmEncryptResult.Success) {
                val dmPkt = com.kostadinosk.pulsemesh.service.WireMeshPacket(
                    packetId = "hscred_${normSelf}_${normPeer}_${System.currentTimeMillis() and 0xFFFFF}",
                    srcNodeId = state.localNodeId,
                    srcCallsign = state.operatorCallsign,
                    dstNodeId = candidateId,
                    type = "E2EE_DM",
                    payload = enc.wirePayload,
                    senderPubKey = state.ecPublicKey,
                    srcUsername = state.claimedUsername
                )
                sendMeshPacket(dmPkt)
                sentCount++
                ConnectionDoctor.logEvent(
                    ConnectionDoctor.Transport.WIFI,
                    "WIFI_CRED_SENT",
                    "Sent expiring E2EE HOTSPOT_CRED_V2 to ${ConnectionDoctor.redactId(candidateId)}"
                )
            } else {
                ConnectionDoctor.logEvent(
                    ConnectionDoctor.Transport.WIFI,
                    "WIFI_CRED_ENCRYPT_FAILED",
                    "Failed encrypting HOTSPOT_CRED_V2 for ${ConnectionDoctor.redactId(candidateId)}"
                )
            }
        }
        return sentCount
    }

    private fun buildWebPortalInfoJson(portalUrl: String, webClientCount: Int): org.json.JSONObject {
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

    private fun buildWebPortalStateJson(clientNodeId: String): org.json.JSONObject {
        val state = _uiState.value
        val normClient = normalizeId(clientNodeId)
        val normSelf = normalizeId(state.localNodeId)

        val activeHostSpk = prefs.getActiveSignedPreKey()
        val hostObj = org.json.JSONObject().apply {
            put("id", state.localNodeId)
            put("callsign", state.operatorCallsign)
            put("batteryPercent", state.realBatteryPercent)
            put("latitude", state.userLatitude ?: 0.0)
            put("longitude", state.userLongitude ?: 0.0)
            put("publicKeyBase64", state.ecPublicKey)
            if (activeHostSpk != null) {
                put("spkId", activeHostSpk.spkId)
                put("spkPub", activeHostSpk.publicKeyBase64)
                put("spkSig", activeHostSpk.signatureBase64)
            }
        }

        val nodesArr = org.json.JSONArray()
        for (n in state.nodes) {
            if (n.isSelf) continue
            val peerSpk = prefs.getPeerSignedPreKey(n.id)
            nodesArr.put(org.json.JSONObject().apply {
                put("id", n.id)
                put("callsign", n.callsign)
                put("batteryPercent", n.batteryPercent)
                put("rssiDbm", n.rssiDbm)
                put("hopCount", n.hopCount)
                put("latitude", n.latitude)
                put("longitude", n.longitude)
                put("publicKeyBase64", n.publicKeyBase64)
                if (peerSpk != null) {
                    put("spkId", peerSpk.spkId)
                    put("spkPub", peerSpk.publicKeyBase64)
                    put("spkSig", peerSpk.signatureBase64)
                }
                val tArr = org.json.JSONArray()
                n.transports.forEach { tArr.put(it) }
                put("transports", tArr)
            })
        }

        val groupsArr = org.json.JSONArray()
        for (g in state.meshGroups) {
            groupsArr.put(org.json.JSONObject().apply {
                put("groupId", g.groupId)
                put("groupName", g.groupName)
                val mArr = org.json.JSONArray()
                g.memberIds.forEach { mArr.put(it) }
                put("memberIds", mArr)
            })
        }

        val wpArr = org.json.JSONArray()
        for (wp in state.waypoints) {
            wpArr.put(org.json.JSONObject().apply {
                put("id", wp.id)
                put("title", wp.title)
                put("type", wp.type.name)
                put("latitude", wp.latitude)
                put("longitude", wp.longitude)
                put("creatorCallsign", wp.creatorCallsign)
                put("timestamp", wp.timestamp)
            })
        }

        val pktsArr = org.json.JSONArray()
        // Merge persisted chat threads + in-memory packets so web/iPhone clients see ALL BLE/Wi-Fi/Internet chats & DMs
        val mergedById = LinkedHashMap<String, MeshPacket>()
        for ((_, list) in persistentChatManager.exportAllThreadsMap()) {
            for (pkt in list) {
                mergedById.putIfAbsent(pkt.id, pkt)
            }
        }
        for (pkt in state.packets.take(160)) {
            mergedById.putIfAbsent(pkt.id, pkt)
        }
        val recentPackets = mergedById.values
            .sortedBy { it.timestamp }
            .takeLast(200)

        for (p in recentPackets) {
            val dst = p.destId
            val srcNorm = normalizeId(p.sourceId)
            val dstNorm = normalizeId(dst)
            val threadId = when {
                dst.equals("ALL", ignoreCase = true) || dst.equals("BROADCAST", ignoreCase = true) -> "channel_primary"
                dst.equals("ENC_TACNET", ignoreCase = true) -> "channel_encrypted"
                state.meshGroups.any { it.groupId == dst } -> "group_$dst"
                normClient.isNotBlank() && (dstNorm == normClient || srcNorm == normClient) -> {
                    val peerId = if (srcNorm == normClient) dst else p.sourceId
                    "dm_$peerId"
                }
                dstNorm == normSelf && normClient.isNotBlank() && srcNorm == normClient -> "dm_${state.localNodeId}"
                else -> continue
            }
            pktsArr.put(org.json.JSONObject().apply {
                put("id", p.id)
                put("threadId", threadId)
                put("sourceId", p.sourceId)
                put("destId", p.destId)
                put("sourceCallsign", p.sourceCallsign)
                put("type", p.type.name)
                put("content", p.content)
                put("hops", p.hops)
                put("transport", p.transport)
                put("timestamp", p.timestamp)
                put("isDelivered", p.isDelivered)
                if (p.ackedByCallsign.isNotBlank()) put("ackedByCallsign", p.ackedByCallsign)
                if (p.isPinned) put("isPinned", true)
                if (p.reactions.isNotEmpty()) {
                    val rObj = org.json.JSONObject()
                    for ((em, actors) in p.reactions) {
                        val rArr = org.json.JSONArray()
                        actors.forEach { rArr.put(it) }
                        rObj.put(em, rArr)
                    }
                    put("reactions", rObj)
                }
            })
        }

        val root = org.json.JSONObject().apply {
            put("hostNode", hostObj)
            put("nodes", nodesArr)
            put("groups", groupsArr)
            put("waypoints", wpArr)
            put("packets", pktsArr)
            put("isSosActive", state.isSosActive)
            put("recentCallSignals", pulseMeshWebServer.getRecentCallSignalsJson())
        }
        latestWebVoiceFrame?.let { (seq, who, b64) ->
            root.put("recentVoice", org.json.JSONObject().apply {
                put("seq", seq)
                put("srcNodeId", who.first)
                put("srcCallsign", who.second)
                put("payload", b64)
            })
        }
        return root
    }

    private fun handleWebClientRegistration(reg: com.kostadinosk.pulsemesh.service.WebClientRegistration) {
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

    private fun handleWebSubmittedPacket(submitted: com.kostadinosk.pulsemesh.service.WebSubmittedPacket) {
        viewModelScope.launch(Dispatchers.Main) {
            val now = System.currentTimeMillis()
            val srcId = submitted.clientNodeId.ifBlank { _uiState.value.localNodeId }
            val srcCallsign = submitted.callsign.ifBlank { "WebNode" }

            when (submitted.type) {
                "WEBRTC_OFFER", "WEBRTC_ANSWER", "WEBRTC_ICE" -> {
                    val targetDst = submitted.dstNodeId.ifBlank { "ALL" }
                    val wire = com.kostadinosk.pulsemesh.service.WireMeshPacket(
                        packetId = submitted.packetId,
                        srcNodeId = srcId,
                        srcCallsign = srcCallsign,
                        dstNodeId = targetDst,
                        type = submitted.type,
                        payload = submitted.payload,
                        ttl = 7,
                        hops = 1,
                        sourceTransport = "WEB PORTAL",
                        timestamp = now
                    )
                    sendMeshPacket(wire)
                }
                "CALL_RING", "CALL_ACCEPT", "CALL_DECLINE", "CALL_END" -> {
                    val targetDst = submitted.dstNodeId.ifBlank { _uiState.value.localNodeId }
                    val wire = com.kostadinosk.pulsemesh.service.WireMeshPacket(
                        packetId = submitted.packetId,
                        srcNodeId = srcId,
                        srcCallsign = srcCallsign,
                        dstNodeId = targetDst,
                        type = submitted.type,
                        payload = submitted.payload.ifBlank { submitted.type },
                        ttl = 7,
                        hops = 1,
                        sourceTransport = "WEB PORTAL",
                        timestamp = now
                    )
                    handleIncomingPacket(wire)
                    if (normalizeId(targetDst) != normalizeId(_uiState.value.localNodeId)) {
                        sendOmniPacket(wire)
                    }
                }
                "VOICE_PTT", "VOICE", "CALL_AUDIO" -> {
                    val b64 = submitted.payload.trim()
                    if (b64.isBlank()) return@launch
                    val isCall = submitted.type == "CALL_AUDIO"
                    runCatching {
                        audioService.playAudioBase64(b64, isCallAudio = isCall)
                        if (isCall) {
                            tacticalCallService.recordIncomingFramePlayed()
                        }
                    }
                    // If Host was ringing out to Web Peer and Web Peer starts sending live CALL_AUDIO,
                    // auto-transition Host cleanly to IN_CALL_ACTIVE matching native BLE/Hotspot call handling.
                    if (isCall) {
                        val curUi = _uiState.value
                        if (curUi.duplexCallState.signalingState == com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING ||
                            curUi.callState == com.kostadinosk.pulsemesh.service.CallSignalingState.RINGING_OUTGOING
                        ) {
                            ringSignalRepeatJob?.cancel()
                            ringSignalRepeatJob = null
                            callAcceptConfirmedByPeer = true
                            tacticalCallService.acceptCall(startMicDelayMs = 0L)
                            tacticalCallService.markCallAcceptAcked()
                            val webNode = peersBackingMap[normalizeId(srcId)] ?: MeshNode(
                                id = srcId,
                                callsign = srcCallsign,
                                isSelf = false
                            )
                            _uiState.update {
                                it.copy(
                                    callState = com.kostadinosk.pulsemesh.service.CallSignalingState.IN_CALL_ACTIVE,
                                    remoteCallerId = webNode.id,
                                    remoteCallerName = webNode.callsign,
                                    isPrivateCallActive = true,
                                    activePrivateCallNode = webNode,
                                    incomingPrivateCall = null,
                                    callAckConfirmed = true
                                )
                            }
                        } else if (!callAcceptConfirmedByPeer && tacticalCallService.callState.value.isInCall) {
                            callAcceptConfirmedByPeer = true
                            acceptSignalRetryJob?.cancel()
                            acceptSignalRetryJob = null
                            tacticalCallService.markCallAcceptAcked()
                            _uiState.update { it.copy(callAckConfirmed = true) }
                        }
                    }
                    val vSeq = webVoiceSeqCounter.incrementAndGet()
                    latestWebVoiceFrame = Triple(vSeq, srcId to srcCallsign, b64)
                    val wire = com.kostadinosk.pulsemesh.service.WireMeshPacket(
                        packetId = submitted.packetId,
                        srcNodeId = srcId,
                        srcCallsign = srcCallsign,
                        dstNodeId = submitted.dstNodeId.ifBlank { "ALL" },
                        type = if (isCall) "CALL_AUDIO" else "VOICE_PTT",
                        payload = b64,
                        ttl = 5,
                        hops = 1,
                        timestamp = now
                    )
                    // skipWebPortalNotify = true because PulseMeshWebServer.handleClientSocket already notified SSE
                    sendVoiceAudioPacket(wire, skipWebPortalNotify = true)
                }
                "CHAT_ACK" -> {
                    val ackedId = submitted.payload.ifBlank { submitted.text }.trim()
                    if (ackedId.isNotBlank()) {
                        val wire = com.kostadinosk.pulsemesh.service.WireMeshPacket(
                            packetId = submitted.packetId,
                            srcNodeId = srcId,
                            srcCallsign = srcCallsign,
                            dstNodeId = submitted.dstNodeId.ifBlank { _uiState.value.localNodeId },
                            type = "CHAT_ACK",
                            payload = ackedId,
                            ttl = 5,
                            hops = 1,
                            sourceTransport = "WEB PORTAL",
                            timestamp = now
                        )
                        handleIncomingPacket(wire)
                        val targetDstNorm = normalizeId(submitted.dstNodeId)
                        if (targetDstNorm.isNotBlank() && targetDstNorm != normalizeId(_uiState.value.localNodeId)) {
                            sendOmniPacket(wire)
                        }
                    }
                }
                "SOS_CLEAR" -> {
                    val wire = com.kostadinosk.pulsemesh.service.WireMeshPacket(
                        packetId = submitted.packetId,
                        srcNodeId = srcId,
                        srcCallsign = srcCallsign,
                        dstNodeId = "ALL",
                        type = "SOS_CLEAR",
                        payload = submitted.text.ifBlank { "SOS CANCELLED by $srcCallsign" },
                        ttl = 7,
                        hops = 1,
                        sourceTransport = "WEB PORTAL",
                        timestamp = now
                    )
                    handleIncomingPacket(wire)
                    sendOmniPacket(wire)
                }
                "QUICK_STATUS", "CALL_SPEAK" -> {
                    val wire = com.kostadinosk.pulsemesh.service.WireMeshPacket(
                        packetId = submitted.packetId,
                        srcNodeId = srcId,
                        srcCallsign = srcCallsign,
                        dstNodeId = submitted.dstNodeId.ifBlank { "ALL" },
                        type = "QUICK_STATUS",
                        payload = submitted.payload.ifBlank { submitted.text },
                        ttl = 7,
                        hops = 1,
                        lat = submitted.lat,
                        lng = submitted.lng,
                        sourceTransport = "WEB PORTAL",
                        timestamp = now
                    )
                    handleIncomingPacket(wire)
                    sendOmniPacket(wire)
                }
                "REACTION" -> {
                    val wire = com.kostadinosk.pulsemesh.service.WireMeshPacket(
                        packetId = submitted.packetId,
                        srcNodeId = srcId,
                        srcCallsign = srcCallsign,
                        dstNodeId = "ALL",
                        type = "REACTION",
                        payload = submitted.payload.ifBlank { submitted.text },
                        ttl = 5,
                        hops = 1,
                        sourceTransport = "WEB PORTAL",
                        timestamp = now
                    )
                    handleIncomingPacket(wire)
                    sendOmniPacket(wire)
                }
                "WAYPOINT" -> {
                    val lat = submitted.waypointLat ?: submitted.lat ?: return@launch
                    val lng = submitted.waypointLng ?: submitted.lng ?: return@launch
                    val wpType = runCatching { WaypointType.valueOf(submitted.waypointType) }.getOrDefault(WaypointType.RALLY)
                    val title = submitted.waypointTitle.ifBlank { wpType.label }
                    val wpId = "wp_web_$now"
                    val wp = TacticalWaypoint(
                        id = wpId,
                        title = title,
                        type = wpType,
                        latitude = lat,
                        longitude = lng,
                        creatorCallsign = srcCallsign,
                        timestamp = now,
                        payloadHex = "0x${wpId.hashCode().toUInt().toString(16).uppercase()}"
                    )
                    val pkt = MeshPacket(
                        id = submitted.packetId,
                        sourceId = srcId,
                        destId = "ALL",
                        sourceCallsign = srcCallsign,
                        type = PacketType.WAYPOINT,
                        content = "SHARED PIN [${wpType.name}]: $title @ ${String.format("%.4f", lat)}, ${String.format("%.4f", lng)}",
                        hops = 1,
                        rssiDbm = -32,
                        transport = "WEB PORTAL",
                        rawHexBadge = "[WAYPOINT | $srcId->ALL | WEB PORTAL]",
                        isIncoming = true,
                        waypointData = wp,
                        timestamp = now
                    )
                    _uiState.update { cur ->
                        cur.copy(
                            waypoints = cur.waypoints.filterNot { it.id == wpId } + wp,
                            packets = listOf(pkt) + cur.packets
                        )
                    }
                    val wpJson = org.json.JSONObject().apply {
                        put("id", wpId)
                        put("title", title)
                        put("type", wpType.name)
                        put("lat", lat)
                        put("lon", lng)
                        put("creator", srcCallsign)
                        put("ts", now)
                    }.toString()
                    sendOmniPacket(
                        com.kostadinosk.pulsemesh.service.WireMeshPacket(
                            packetId = submitted.packetId,
                            srcNodeId = srcId,
                            srcCallsign = srcCallsign,
                            dstNodeId = "ALL",
                            type = "WAYPOINT",
                            payload = wpJson,
                            ttl = 7,
                            hops = 1,
                            lat = lat,
                            lng = lng,
                            timestamp = now
                        )
                    )
                }
                "SOS" -> {
                    val content = submitted.text.ifBlank { "PRIORITY SOS FROM $srcCallsign (WEB PORTAL)" }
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
                        rawHexBadge = "[SOS | $srcId->ALL | WEB PORTAL]",
                        isIncoming = true,
                        timestamp = now
                    )
                    persistentChatManager.savePacket("channel_primary", pkt)
                    _uiState.update {
                        it.copy(
                            packets = listOf(pkt) + it.packets,
                            incomingSosAlert = content
                        )
                    }
                    audioService.playSosAlarmPulse()
                    refreshConversationsList()
                    sendOmniPacket(
                        com.kostadinosk.pulsemesh.service.WireMeshPacket(
                            packetId = submitted.packetId,
                            srcNodeId = srcId,
                            srcCallsign = srcCallsign,
                            dstNodeId = "ALL",
                            type = "SOS",
                            payload = content,
                            ttl = 7,
                            hops = 1,
                            lat = submitted.lat,
                            lng = submitted.lng,
                            timestamp = now
                        )
                    )
                    triggerHaptic(160)
                }
                else -> {
                    val text = submitted.text.ifBlank { submitted.payload }.trim()
                    if (text.isBlank()) return@launch
                    val tid = submitted.threadId
                    val isEnc = tid == "channel_encrypted"
                    val isGroup = tid.startsWith("group_")
                    val isDm = tid.startsWith("dm_")
                    val dstNodeId = when {
                        isEnc -> "ENC_TACNET"
                        isGroup -> tid.removePrefix("group_")
                        isDm -> tid.removePrefix("dm_")
                        else -> "ALL"
                    }
                    val isDmToHost = isDm && normalizeId(dstNodeId) == normalizeId(_uiState.value.localNodeId)
                    val effectiveThreadId = if (isDmToHost) "dm_$srcId" else tid
                    val hostCallsign = _uiState.value.operatorCallsign
                    val meshPkt = MeshPacket(
                        id = submitted.packetId,
                        sourceId = srcId,
                        destId = dstNodeId,
                        sourceCallsign = srcCallsign,
                        type = PacketType.TEXT,
                        content = text,
                        hops = 1,
                        rssiDbm = -32,
                        transport = "WEB PORTAL",
                        rawHexBadge = "[${submitted.packetId} | $srcId->$dstNodeId | WEB PORTAL]",
                        isIncoming = true,
                        timestamp = now,
                        isDelivered = isDmToHost,
                        ackedByCallsign = if (isDmToHost) hostCallsign else ""
                    )
                    _uiState.update { it.copy(packets = listOf(meshPkt) + it.packets) }
                    persistentChatManager.savePacket(effectiveThreadId, meshPkt)
                    refreshConversationsList()

                    if (!isDmToHost) {
                        val wireType = when {
                            isDm -> "E2EE_DM"
                            isGroup -> "GROUP_CHAT"
                            else -> "CHAT"
                        }
                        val peerPub = if (isDm) {
                            prefs.getPeerPublicKey(dstNodeId) ?: peersBackingMap[normalizeId(dstNodeId)]?.publicKeyBase64
                        } else null
                        val wirePayload = when {
                            isDm && !peerPub.isNullOrBlank() ->
                                encryptDmWithRatchetOrEcdh(dstNodeId, peerPub, text)
                            isDm -> null
                            else -> text
                        }
                        if (wirePayload == null) {
                            announcePublicKey(force = true)
                            pulseMeshWebServer.notifyStateChanged()
                            return@launch
                        }
                        val relayedWire = com.kostadinosk.pulsemesh.service.WireMeshPacket(
                            packetId = submitted.packetId,
                            srcNodeId = srcId,
                            srcCallsign = srcCallsign,
                            dstNodeId = dstNodeId,
                            type = wireType,
                            payload = wirePayload,
                            ttl = 7,
                            hops = 1,
                            groupId = if (isGroup) dstNodeId else "",
                            senderPubKey = submitted.publicKeyBase64.ifBlank { prefs.ecPublicKey },
                            timestamp = now
                        )
                        enqueueDtnPacket(relayedWire)
                        sendOmniPacket(relayedWire)
                    } else {
                        pulseMeshWebServer.notifyStateChanged()
                    }
                }
            }
        }
    }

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

    fun setBatteryPowerProfile(profile: BatteryPowerProfile) {
        prefs.batteryPowerProfile = profile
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

    private fun requestPeerPublicKey(peerNodeId: String) {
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
