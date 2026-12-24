package com.example.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.nfc.NfcAdapter
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.core.bridge.WebReceiverSession
import com.example.core.bridge.WebReceiverSessionManager
import com.example.core.continuity.ClipboardSyncPacket
import com.example.core.continuity.GroupRoomCoordinator
import com.example.core.continuity.MediaHandoffPayload
import com.example.core.continuity.MediaHandoffValidator
import com.example.core.continuity.UniversalClipboardGuard
import com.example.core.ecosystem.AutomationCatalog
import com.example.core.ecosystem.AutomationRuleState
import com.example.core.ecosystem.CloudRelayDeploymentPolicy
import com.example.core.ecosystem.HardwareEcosystemStatus
import com.example.core.ecosystem.NfcHardwareStatus
import com.example.core.ecosystem.SmartShareMetadataItem
import com.example.core.ecosystem.SmartShareSuggestion
import com.example.core.ecosystem.SmartSharingAdvisor
import com.example.core.edgedrop.EdgeDropDirection
import com.example.core.edgedrop.EdgeDropSessionState
import com.example.core.edgedrop.EdgeZone
import com.example.core.interactions.SharingInteractionSettings
import com.example.core.library.DeviceStorageSummary
import com.example.core.library.LibraryQueryEngine
import com.example.core.motion.CoordinatedAnimationEngine
import com.example.core.motion.CoordinatedAnimationState
import com.example.core.online.OnlineCatalog
import com.example.core.online.OnlineClient
import com.example.core.online.OnlineException
import com.example.core.online.OnlineInvite
import com.example.core.online.OnlineServerState
import com.example.core.online.OnlineSnapshot
import com.example.core.platform.AccessCenterEntry
import com.example.core.platform.AndroidDiscoveryAdapter
import com.example.core.platform.DeviceRenderingCapabilities
import com.example.core.platform.DiscoveryPhase
import com.example.core.platform.DiscoverySnapshot
import com.example.core.platform.PermissionStateEvaluator
import com.example.core.platform.PhysicalCapabilityDetector
import com.example.core.platform.RenderingCapabilityEvaluator
import com.example.core.tapconnect.BrandExperienceEngine
import com.example.core.tapconnect.BrandExperienceProfile
import com.example.core.tapconnect.CapabilityAwareSelector
import com.example.core.tapconnect.HardwareCapabilitySnapshot
import com.example.core.tapconnect.InteractionSelection
import com.example.core.tapconnect.TapConnectCoordinator
import com.example.core.tapconnect.TapConnectDirection
import com.example.core.tapconnect.TapConnectIntroPayload
import com.example.core.tapconnect.TapConnectSessionState
import com.example.core.protocol.OspProtocol
import com.example.core.protocol.ParsedPairingUri
import com.example.core.security.CryptoSelfCheckResult
import com.example.core.security.DeviceIdentityInfo
import com.example.core.security.OspHandshakeSession
import com.example.core.engine.HyperVerify
import com.example.core.sharing.NearbyOfferDirection
import com.example.core.sharing.NearbyShareCoordinator
import com.example.core.sharing.NearbyShareOffer
import com.example.core.telemetry.ConnectionStatus
import com.example.core.telemetry.TransferTelemetry
import com.example.core.transport.IncomingLanOfferRequest
import com.example.core.transport.LanServerStatus
import com.example.core.transport.LanTransferClient
import com.example.core.transport.LanTransferServer
import com.example.core.transport.LanWireProtocol
import com.example.core.transport.OspTransportMode
import com.example.core.transport.QrTurboPayload
import com.example.core.transport.QrTurboSessionManager
import com.example.core.transport.RelayStatusSnapshot
import com.example.core.transport.SignalingEndpointValidator
import com.example.data.local.LibraryCategory
import com.example.data.local.LibraryEntryEntity
import com.example.data.local.OgPreferences
import com.example.data.local.SharingRoomEntity
import com.example.data.local.TransferManifestEntity
import com.example.data.local.TrustedDeviceEntity
import com.example.di.DefaultOgAppContainer
import com.example.di.OgAppDependencies
import com.example.ui.screens.OnlineModeUiState
import com.example.ui.theme.AccentPreset
import com.example.ui.theme.ThemeMode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

data class PairingPayloadState(
    val uri: String,
    val token: String,
    val expiresAtEpochSec: Long
)

class OgShareViewModel(
    application: Application,
    private val container: OgAppDependencies = DefaultOgAppContainer(application)
) : AndroidViewModel(application) {

    private val repository = container.repository
    private val prefsRepo = container.preferencesRepository
    private val discoveryAdapter = container.discoveryAdapter
    private val identityKeyManager = container.identityKeyManager
    private val relayClient = container.relayClient
    private val hyperFlowEngine = container.hyperFlowEngine
    private val onlineController = container.onlineController

    val preferences: StateFlow<OgPreferences> = prefsRepo.preferences
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), OgPreferences())

    val discovery: StateFlow<DiscoverySnapshot> = discoveryAdapter.state

    val libraryEntries: StateFlow<List<LibraryEntryEntity>> = repository.libraryEntries
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val manifests: StateFlow<List<TransferManifestEntity>> = repository.manifests
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val trustedDevices: StateFlow<List<TrustedDeviceEntity>> = repository.trustedDevices
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val sharingRooms: StateFlow<List<SharingRoomEntity>> = repository.sharingRooms
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _permissions = MutableStateFlow(
        PermissionStateEvaluator.evaluateForContext(application)
    )
    val permissions: StateFlow<List<AccessCenterEntry>> = _permissions.asStateFlow()

    private val _capabilities = MutableStateFlow(
        RenderingCapabilityEvaluator.inspectDevice(application)
    )
    val capabilities: StateFlow<DeviceRenderingCapabilities> = _capabilities.asStateFlow()

    private val _storageSummary = MutableStateFlow(
        LibraryQueryEngine.inspectDeviceStorage(application.filesDir.path)
    )
    val storageSummary: StateFlow<DeviceStorageSummary> = _storageSummary.asStateFlow()

    private val ogRootDir = File(application.filesDir, "ogshare")
    private val receivedDir = File(ogRootDir, "received")
    private val stagingDir = File(ogRootDir, "staging")

    private val _lanTelemetry = MutableStateFlow(TransferTelemetry.Idle)
    val telemetry: StateFlow<TransferTelemetry> = combine(
        hyperFlowEngine.telemetry,
        _lanTelemetry
    ) { engineTel, lanTel ->
        if (lanTel.connectionStatus != ConnectionStatus.IDLE && lanTel.totalBytes > 0L) lanTel else engineTel
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), TransferTelemetry.Idle)

    private val _lanServerStatus = MutableStateFlow(LanServerStatus())
    val lanServerStatus: StateFlow<LanServerStatus> = _lanServerStatus.asStateFlow()

    private val _receivedFiles = MutableStateFlow<List<File>>(scanReceivedFiles())
    val receivedFiles: StateFlow<List<File>> = _receivedFiles.asStateFlow()

    private val _isTransferActive = MutableStateFlow(false)
    val isTransferActive: StateFlow<Boolean> = _isTransferActive.asStateFlow()

    private val pendingLanApprovals = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()
    private val cancelActiveFlag = AtomicBoolean(false)
    private var activeSendJob: Job? = null
    private var lanServer: LanTransferServer? = null

    private val _activePairing = MutableStateFlow<PairingPayloadState?>(null)
    val activePairing: StateFlow<PairingPayloadState?> = _activePairing.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    private val _isPlanning = MutableStateFlow(false)
    val isPlanning: StateFlow<Boolean> = _isPlanning.asStateFlow()

    private val _deviceIdentity = MutableStateFlow(identityKeyManager.getOrCreateIdentity())
    val deviceIdentity: StateFlow<DeviceIdentityInfo> = _deviceIdentity.asStateFlow()

    private val _cryptoSelfCheck = MutableStateFlow<CryptoSelfCheckResult?>(null)
    val cryptoSelfCheck: StateFlow<CryptoSelfCheckResult?> = _cryptoSelfCheck.asStateFlow()

    private val _transportMode = MutableStateFlow(OspTransportMode.BALANCED)
    val transportMode: StateFlow<OspTransportMode> = _transportMode.asStateFlow()

    val allowRelayFallback: StateFlow<Boolean> = preferences.map { it.allowRelayFallback }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    private val _activeQrTurbo = MutableStateFlow<QrTurboPayload?>(null)
    val activeQrTurbo: StateFlow<QrTurboPayload?> = _activeQrTurbo.asStateFlow()

    val relayStatus: StateFlow<RelayStatusSnapshot> = combine(onlineController.state, preferences) { online, prefs ->
        if (online.server != OnlineServerState.ONLINE) return@combine relayClient.status()
        RelayStatusSnapshot(
            serverConfigured = true,
            endpointLabel = Uri.parse(prefs.run { onlineRelayUrl.ifBlank { onlineServerUrl } }).host.orEmpty(),
            maxSessionQuotaMb = online.relayQuotaMb ?: 0,
            note = "Used only when no direct connection is possible. The relay sees ciphertext only."
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), relayClient.status())

    private val _signalingValidationNote = MutableStateFlow<String?>(null)
    val signalingValidationNote: StateFlow<String?> = _signalingValidationNote.asStateFlow()

    private val nearbyShareCoordinator = NearbyShareCoordinator()
    private val _nearbyOffers = MutableStateFlow<List<NearbyShareOffer>>(emptyList())
    val nearbyOffers: StateFlow<List<NearbyShareOffer>> = _nearbyOffers.asStateFlow()

    private val _pendingIncomingOffer = MutableStateFlow<NearbyShareOffer?>(null)
    val pendingIncomingOffer: StateFlow<NearbyShareOffer?> = _pendingIncomingOffer.asStateFlow()

    private val _edgeDropZone = MutableStateFlow(EdgeZone.RIGHT)
    val edgeDropZone: StateFlow<EdgeZone> = _edgeDropZone.asStateFlow()

    private val _edgeDropDirection = MutableStateFlow(EdgeDropDirection.PHONE_TO_COMPUTER)
    val edgeDropDirection: StateFlow<EdgeDropDirection> = _edgeDropDirection.asStateFlow()

    private val _edgeDropSession = MutableStateFlow<EdgeDropSessionState?>(null)
    val edgeDropSession: StateFlow<EdgeDropSessionState?> = _edgeDropSession.asStateFlow()

    private val _activeWebSession = MutableStateFlow<WebReceiverSession?>(null)
    val activeWebSession: StateFlow<WebReceiverSession?> = _activeWebSession.asStateFlow()

    private val tapConnectCoordinator = TapConnectCoordinator()

    private val _interactionSettings = MutableStateFlow(SharingInteractionSettings())
    val interactionSettings: StateFlow<SharingInteractionSettings> = _interactionSettings.asStateFlow()

    private val _physicalCapabilities = MutableStateFlow(inspectPhysicalCapabilities(application))
    val physicalCapabilities: StateFlow<HardwareCapabilitySnapshot> = _physicalCapabilities.asStateFlow()

    private val _tapConnectSession = MutableStateFlow<TapConnectSessionState?>(null)
    val tapConnectSession: StateFlow<TapConnectSessionState?> = _tapConnectSession.asStateFlow()

    private val groupRoomCoordinator = GroupRoomCoordinator()

    private val _universalClipboardEnabled = MutableStateFlow(false)
    val universalClipboardEnabled: StateFlow<Boolean> = _universalClipboardEnabled.asStateFlow()

    private val _stagedClipboard = MutableStateFlow<ClipboardSyncPacket?>(null)
    val stagedClipboard: StateFlow<ClipboardSyncPacket?> = _stagedClipboard.asStateFlow()

    private val _stagedHandoff = MutableStateFlow<MediaHandoffPayload?>(null)
    val stagedHandoff: StateFlow<MediaHandoffPayload?> = _stagedHandoff.asStateFlow()

    private val _smartSharingConsent = MutableStateFlow(false)
    val smartSharingConsent: StateFlow<Boolean> = _smartSharingConsent.asStateFlow()

    private val _remoteAccessEnabled = MutableStateFlow(false)
    val remoteAccessEnabled: StateFlow<Boolean> = _remoteAccessEnabled.asStateFlow()

    private val _automationRules = MutableStateFlow(AutomationCatalog.defaultRules)
    val automationRules: StateFlow<List<AutomationRuleState>> = _automationRules.asStateFlow()

    private val _ecosystemRelayNote = MutableStateFlow<String?>(null)
    val ecosystemRelayNote: StateFlow<String?> = _ecosystemRelayNote.asStateFlow()

    private val _hardwareEcosystemStatus = MutableStateFlow(inspectHardwareEcosystem(application))
    val hardwareEcosystemStatus: StateFlow<HardwareEcosystemStatus> = _hardwareEcosystemStatus.asStateFlow()

    private val onlineSignalingNote = MutableStateFlow<String?>(null)
    private val onlineRelayNote = MutableStateFlow<String?>(null)
    private val onlineConnectionNote = MutableStateFlow<String?>(null)

    val onlineSession: StateFlow<OnlineSnapshot> = onlineController.state
    val onlineInvite: StateFlow<OnlineInvite?> = onlineController.pendingInvite

    private val _onlineCatalogs = MutableStateFlow<Map<String, OnlineCatalog>>(emptyMap())
    val onlineCatalogs: StateFlow<Map<String, OnlineCatalog>> = _onlineCatalogs.asStateFlow()

    val onlineModeState: StateFlow<OnlineModeUiState> = combine(
        preferences,
        onlineController.state,
        onlineSignalingNote,
        onlineRelayNote,
        onlineConnectionNote
    ) { prefs, online, signalingNote, relayNote, checkNote ->
        OnlineModeUiState.from(prefs, online, signalingNote, relayNote, checkNote)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), OnlineModeUiState())

    val smartSuggestions: StateFlow<List<SmartShareSuggestion>> = combine(
        _smartSharingConsent,
        libraryEntries
    ) { consent, entries ->
        SmartSharingAdvisor.recommend(
            consentEnabled = consent,
            items = entries.map {
                SmartShareMetadataItem(
                    name = it.displayName,
                    category = it.category,
                    sizeBytes = it.sizeBytes
                )
            }
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val interactionSelection: StateFlow<InteractionSelection> = combine(
        _physicalCapabilities,
        _interactionSettings
    ) { caps, settings ->
        CapabilityAwareSelector.selectBest(
            caps = caps,
            preferred = settings.preferredMethod,
            tapConnectEnabled = settings.tapConnectEnabled,
            nfcPairingEnabled = settings.nfcPairingEnabled
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        CapabilityAwareSelector.selectBest(_physicalCapabilities.value)
    )

    val brandProfile: StateFlow<BrandExperienceProfile> = combine(
        _physicalCapabilities,
        _tapConnectSession
    ) { caps, session ->
        session?.brandProfile ?: BrandExperienceEngine.resolveExperience(
            localManufacturer = caps.manufacturer,
            localModel = caps.model,
            peerManufacturer = null,
            peerModel = null
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        BrandExperienceEngine.resolveExperience(
            _physicalCapabilities.value.manufacturer,
            _physicalCapabilities.value.model,
            null,
            null
        )
    )

    val coordinatedAnimState: StateFlow<CoordinatedAnimationState> = combine(
        _tapConnectSession,
        telemetry,
        preferences
    ) { session, tel, prefs ->
        CoordinatedAnimationEngine.deriveState(
            session = session,
            telemetry = tel,
            reducedMotion = prefs.reducedMotion
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        CoordinatedAnimationEngine.deriveState(null, telemetry.value, false)
    )

    init {
        viewModelScope.launch {
            prefsRepo.ensureDeviceIdentity()
        }
    }

    fun onAppResumed() {
        refreshPermissions()
        refreshNetwork()
        refreshCapabilities()
        refreshStorage()
        _hardwareEcosystemStatus.value = inspectHardwareEcosystem(getApplication())
        _physicalCapabilities.value = inspectPhysicalCapabilities(getApplication())
    }

    fun refreshStorage() {
        _storageSummary.value = LibraryQueryEngine.inspectDeviceStorage(
            getApplication<Application>().filesDir.path
        )
    }

    fun clearBanner() {
        _statusBanner.value = null
    }

    fun postBanner(message: String) {
        _statusBanner.value = message
    }

    fun refreshPermissions() {
        _permissions.value = PermissionStateEvaluator.evaluateForContext(
            context = getApplication(),
            trustedDeviceCount = trustedDevices.value.count { !it.isRevoked },
            activeRoomCount = sharingRooms.value.size,
            importedItemCount = libraryEntries.value.size
        )
    }

    fun refreshNetwork() {
        discoveryAdapter.refreshLocalNetwork()
    }

    fun refreshCapabilities() {
        _capabilities.value = RenderingCapabilityEvaluator.inspectDevice(getApplication())
    }

    fun toggleDiscovery() {
        val prefs = preferences.value
        val current = discovery.value
        if (current.phase == DiscoveryPhase.SCANNING) {
            discoveryAdapter.stopDiscovery()
            stopLanServer()
        } else {
            val port = ensureLanServerRunning()
            discoveryAdapter.startDiscovery(
                deviceId = prefs.deviceId.ifBlank { "og-local" },
                displayName = prefs.deviceName.ifBlank {
                    AndroidDiscoveryAdapter.defaultDeviceDisplayName()
                },
                port = if (port > 0) port else LanWireProtocol.DEFAULT_PORT,
                advertiseSelf = prefs.visibleOnLan
            )
        }
    }

    private fun ensureLanServerRunning(): Int {
        val existing = lanServer
        if (existing != null && existing.status.value.isRunning) {
            return existing.status.value.boundPort
        }
        val prefs = preferences.value
        val server = LanTransferServer(
            localDeviceId = prefs.deviceId.ifBlank { "og-local" },
            localDisplayName = prefs.deviceName.ifBlank {
                AndroidDiscoveryAdapter.defaultDeviceDisplayName()
            },
            localOsVersion = "Android ${android.os.Build.VERSION.RELEASE}",
            identityProvider = identityKeyManager,
            stagingDir = stagingDir,
            outputDir = receivedDir,
            isPeerTrusted = { id -> trustedDevices.value.any { it.deviceId == id && !it.isRevoked } },
            isPeerRevoked = { id -> trustedDevices.value.any { it.deviceId == id && it.isRevoked } },
            onApprovalRequest = { req -> awaitLanApproval(req) },
            onFileReceived = { received ->
                repository.recordTransferManifest(received.manifest, "RECEIVED")
                refreshReceivedFiles()
                _statusBanner.value = "Received & verified ${received.manifest.fileName} from ${received.peerDisplayName}."
            },
            onTelemetryUpdate = { tel ->
                _lanTelemetry.value = tel
                _isTransferActive.value = tel.connectionStatus == ConnectionStatus.DIRECT_CONNECTED ||
                    tel.connectionStatus == ConnectionStatus.VERIFYING
            }
        )
        lanServer = server
        val port = server.start(LanWireProtocol.DEFAULT_PORT)
        _lanServerStatus.value = server.status.value
        return port
    }

    private fun stopLanServer() {
        lanServer?.stop()
        lanServer = null
        _lanServerStatus.value = LanServerStatus()
        pendingLanApprovals.values.forEach { it.complete(false) }
        pendingLanApprovals.clear()
    }

    private suspend fun awaitLanApproval(req: IncomingLanOfferRequest): Boolean {
        val prefs = preferences.value
        if (!prefs.requireApproval && req.isPeerTrusted) return true
        val deferred = CompletableDeferred<Boolean>()
        pendingLanApprovals[req.offerId] = deferred
        val offer = NearbyShareOffer(
            offerId = req.offerId,
            peerDeviceId = req.peerDeviceId,
            peerDisplayName = req.peerDisplayName,
            peerPlatform = "android",
            peerFingerprintPrefix = req.peerFingerprintPrefix,
            isPeerTrusted = req.isPeerTrusted,
            sasCode = req.sasCode,
            fileNames = listOf(req.fileName),
            totalSizeBytes = req.totalSizeBytes,
            direction = NearbyOfferDirection.INCOMING
        )
        _pendingIncomingOffer.value = offer
        _statusBanner.value = "Incoming encrypted file from ${req.peerDisplayName} (SAS ${req.sasCode})."
        return try {
            deferred.await()
        } finally {
            pendingLanApprovals.remove(req.offerId)
            if (_pendingIncomingOffer.value?.offerId == req.offerId) {
                _pendingIncomingOffer.value = null
            }
        }
    }

    fun refreshReceivedFiles() {
        _receivedFiles.value = scanReceivedFiles()
    }

    private fun scanReceivedFiles(): List<File> =
        if (receivedDir.exists() && receivedDir.isDirectory) {
            receivedDir.listFiles()
                ?.filter { it.isFile && !it.name.endsWith(".part") }
                ?.sortedByDescending { it.lastModified() }
                .orEmpty()
        } else {
            emptyList()
        }

    fun cancelActiveTransfer() {
        cancelActiveFlag.set(true)
        activeSendJob?.cancel()
        hyperFlowEngine.cancel()
        _isTransferActive.value = false
        _lanTelemetry.value = TransferTelemetry.Idle
        _statusBanner.value = "Active transfer cancelled."
    }

    fun addManualPeer(host: String, portText: String, label: String) {
        val port = portText.trim().toIntOrNull()
        if (port == null) {
            _statusBanner.value = "Invalid port number (use 1–65535)."
            return
        }
        discoveryAdapter.addManualPeer(host, port, label)
            .onSuccess { peer ->
                _statusBanner.value = "Added manual endpoint ${peer.endpointHost}:${peer.port}"
            }
            .onFailure { err ->
                _statusBanner.value = err.message ?: "Invalid manual endpoint"
            }
    }

    fun blockPeer(deviceId: String) {
        discoveryAdapter.blockPeer(deviceId)
        _statusBanner.value = "Device blocked from nearby discovery."
    }

    fun unblockPeer(deviceId: String) {
        discoveryAdapter.unblockPeer(deviceId)
        _statusBanner.value = "Device unblocked."
    }

    fun generatePairingQr() {
        val prefs = preferences.value
        discoveryAdapter.refreshLocalNetwork()
        val token = OspProtocol.generateShortToken(4)
        val expiresAt = (System.currentTimeMillis() / 1000L) + 600L
        val uri = OspProtocol.buildPairingUri(
            deviceId = prefs.deviceId.ifBlank { "00000000" },
            deviceName = prefs.deviceName.ifBlank {
                AndroidDiscoveryAdapter.defaultDeviceDisplayName()
            },
            token = token,
            host = discovery.value.localIpv4,
            expiresAtEpochSec = expiresAt
        )
        _activePairing.value = PairingPayloadState(uri, token, expiresAt)
    }

    fun dismissPairingQr() {
        _activePairing.value = null
    }

    fun importPairingUri(raw: String): Result<ParsedPairingUri> {
        val parsed = OspProtocol.parsePairingUri(raw)
        parsed.onSuccess { invite ->
            if (invite.isExpired()) {
                _statusBanner.value = "Pairing URI has expired."
            } else {
                viewModelScope.launch {
                    repository.addTrustedDevice(
                        deviceId = invite.deviceIdPrefix,
                        displayName = invite.deviceName,
                        platform = "peer",
                        tokenPrefix = invite.ephemeralToken,
                        endpoint = invite.endpoint
                    )
                    refreshPermissions()
                    _statusBanner.value = "Added ${invite.deviceName} to local trusted devices."
                }
            }
        }.onFailure {
            _statusBanner.value = "Invalid pairing URI: ${it.message}"
        }
        return parsed
    }

    fun importMediaUris(uris: List<Uri>, forcedCategory: LibraryCategory? = null) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            var imported = 0
            for (uri in uris) {
                runCatching {
                    getApplication<Application>().contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                }
                repository.importContentUri(uri, forcedCategory).onSuccess { imported++ }
            }
            refreshPermissions()
            refreshStorage()
            if (imported > 0) {
                _statusBanner.value = "Added $imported item${if (imported == 1) "" else "s"} to local Library."
            }
        }
    }

    fun toggleFavorite(entry: LibraryEntryEntity) {
        viewModelScope.launch {
            repository.toggleFavorite(entry.uriString, entry.isFavorite)
        }
    }

    fun markLibraryOpened(entry: LibraryEntryEntity) {
        viewModelScope.launch {
            repository.markOpened(entry.uriString)
        }
    }

    fun removeLibraryEntry(entry: LibraryEntryEntity) {
        viewModelScope.launch {
            repository.removeLibraryEntry(entry.uriString)
            refreshPermissions()
        }
    }

    fun batchFavorite(uris: List<String>) {
        viewModelScope.launch {
            uris.forEach { repository.setFavoriteValue(it, true) }
            _statusBanner.value = "Marked ${uris.size} item(s) as favorite."
        }
    }

    fun batchRemove(uris: List<String>) {
        viewModelScope.launch {
            uris.forEach { repository.removeLibraryEntry(it) }
            refreshPermissions()
            _statusBanner.value = "Removed ${uris.size} item(s) from Library."
        }
    }

    fun batchPlanHyperSplit(uris: List<String>) {
        viewModelScope.launch {
            _isPlanning.value = true
            val prefs = preferences.value
            var ok = 0
            for (uriStr in uris) {
                repository.planAndVerifyUri(
                    uri = Uri.parse(uriStr),
                    chunkSizeBytes = prefs.chunkSizeBytes,
                    maxHyperFlowStreams = prefs.maxHyperFlowStreams
                ).onSuccess { ok++ }
            }
            _statusBanner.value = "Verified $ok of ${uris.size} manifest(s) via HyperSplit."
            _isPlanning.value = false
        }
    }

    fun planAndVerifyUri(uri: Uri) {
        viewModelScope.launch {
            _isPlanning.value = true
            val prefs = preferences.value
            repository.planAndVerifyUri(
                uri = uri,
                chunkSizeBytes = prefs.chunkSizeBytes,
                maxHyperFlowStreams = prefs.maxHyperFlowStreams
            ).onSuccess { entity ->
                _statusBanner.value =
                    "Planned ${entity.chunkCount} chunks · SHA-256 verified for ${entity.fileName}"
            }.onFailure { err ->
                _statusBanner.value = "Could not inspect file: ${err.message}"
            }
            _isPlanning.value = false
        }
    }

    fun deleteManifest(id: String) {
        viewModelScope.launch { repository.deleteManifest(id) }
    }

    fun createSharingRoom() {
        viewModelScope.launch {
            val prefs = preferences.value
            val room = repository.createSharingRoom(
                hostDeviceId = prefs.deviceId,
                hostDisplayName = prefs.deviceName.ifBlank {
                    AndroidDiscoveryAdapter.defaultDeviceDisplayName()
                },
                hostIpv4 = discovery.value.localIpv4,
                approvalRequired = prefs.requireApproval
            )
            groupRoomCoordinator.initRoom(
                sessionId = room.sessionId,
                hostDeviceId = prefs.deviceId,
                hostDisplayName = room.hostDisplayName
            )
            _statusBanner.value = "Created room ${room.roomCode} (expires in 15 min)."
        }
    }

    fun deleteSharingRoom(sessionId: String) {
        groupRoomCoordinator.closeRoom(sessionId)
        viewModelScope.launch { repository.deleteSharingRoom(sessionId) }
    }

    fun setDeviceRevoked(deviceId: String, revoked: Boolean) {
        viewModelScope.launch {
            repository.setDeviceRevoked(deviceId, revoked)
            _statusBanner.value = if (revoked) {
                "Trust revoked. Future OSP handshakes from this device will be rejected."
            } else {
                "Trust restored for paired device."
            }
        }
    }

    fun deleteTrustedDevice(deviceId: String) {
        viewModelScope.launch { repository.deleteTrustedDevice(deviceId) }
    }

    fun rotateIdentityKey() {
        val next = identityKeyManager.rotateIdentity()
        _deviceIdentity.value = next
        onlineController.identityChanged()
        _cryptoSelfCheck.value = null
        _statusBanner.value = "Rotated device identity key (${next.shortFingerprint})."
    }

    fun runCryptoSelfCheck() {
        val result = OspHandshakeSession.runLocalCryptoSelfCheck(identityKeyManager)
        _cryptoSelfCheck.value = result
        _statusBanner.value = if (result.passed) {
            "Local OSP security check passed (ECDSA, replay cache, TLS 1.3)."
        } else {
            "Local OSP security check reported an issue; review details in Security."
        }
    }

    fun setTransportMode(mode: OspTransportMode) {
        _transportMode.value = mode
        _statusBanner.value = "Transport mode set to ${mode.label}."
    }

    fun setAllowRelayFallback(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setAllowRelayFallback(enabled) }
        _statusBanner.value = if (enabled) {
            "Encrypted relay fallback enabled for online sessions."
        } else {
            "Direct encrypted transport only (relay disabled)."
        }
    }

    fun createQrTurboSession() {
        discoveryAdapter.refreshLocalNetwork()
        val payload = QrTurboSessionManager.createSession(
            localFingerprintSha256 = _deviceIdentity.value.fingerprintSha256,
            localIpv4 = discovery.value.localIpv4
        )
        _activeQrTurbo.value = payload
        _statusBanner.value = "Created QR Turbo session ${payload.roomCode} (expires in 10 min)."
    }

    fun dismissQrTurboSession() {
        _activeQrTurbo.value = null
    }

    fun validateSignalingEndpoint(rawUrl: String) {
        SignalingEndpointValidator.validateRemoteSignalingUrl(rawUrl)
            .onSuccess { uri ->
                _signalingValidationNote.value = "VALID · Encrypted WSS endpoint accepted (${uri.host})."
            }
            .onFailure { err ->
                _signalingValidationNote.value = "BLOCKED · ${err.message}"
            }
    }

    fun prepareOutgoingOffer(
        peerDeviceId: String,
        peerDisplayName: String,
        peerPlatform: String,
        items: List<LibraryEntryEntity>
    ) {
        val trusted = trustedDevices.value.firstOrNull { it.deviceId == peerDeviceId && !it.isRevoked }
        val offer = nearbyShareCoordinator.prepareOutgoingOffer(
            peerDeviceId = peerDeviceId,
            peerDisplayName = peerDisplayName,
            peerPlatform = peerPlatform,
            peerFingerprintPrefix = trusted?.publicKeyFingerprint.orEmpty(),
            isPeerTrusted = trusted != null,
            rawFileNames = items.map { it.displayName },
            totalSizeBytes = items.sumOf { it.sizeBytes }
        )
        syncOfferState()

        val peer = discovery.value.peers.firstOrNull { it.deviceId == peerDeviceId }
        val host = peer?.endpointHost
        val port = peer?.port ?: LanWireProtocol.DEFAULT_PORT

        if (!host.isNullOrBlank() && items.isNotEmpty()) {
            sendItemsOverLan(host, port, peerDisplayName, items)
        } else {
            _statusBanner.value = "Prepared OSP v1.0 offer for ${offer.peerDisplayName} (connect on same Wi-Fi or add peer IP to send live)."
        }
    }

    private fun sendItemsOverLan(
        host: String,
        port: Int,
        peerDisplayName: String,
        items: List<LibraryEntryEntity>
    ) {
        activeSendJob?.cancel()
        cancelActiveFlag.set(false)
        _isTransferActive.value = true
        _statusBanner.value = "Connecting via TLS 1.3 to $peerDisplayName…"
        val prefs = preferences.value
        val resolver = getApplication<Application>().contentResolver
        activeSendJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                for (item in items) {
                    if (cancelActiveFlag.get()) break
                    val uri = Uri.parse(item.uriString)
                    val hash = resolver.openInputStream(uri)?.use { HyperVerify.computeSha256(it) }
                        ?: throw IllegalStateException("Cannot read ${item.displayName}")
                    val result = LanTransferClient.sendStream(
                        host = host,
                        port = port,
                        localDeviceId = prefs.deviceId.ifBlank { "og-local" },
                        localDisplayName = prefs.deviceName.ifBlank {
                            AndroidDiscoveryAdapter.defaultDeviceDisplayName()
                        },
                        localOsVersion = "Android ${android.os.Build.VERSION.RELEASE}",
                        identityProvider = identityKeyManager,
                        fileName = item.displayName,
                        mimeType = item.mimeType,
                        totalSizeBytes = item.sizeBytes,
                        sha256Hex = hash,
                        chunkSizeBytes = prefs.chunkSizeBytes,
                        openInputStream = {
                            resolver.openInputStream(uri)
                                ?: throw IllegalStateException("Cannot reopen ${item.displayName}")
                        },
                        isCancelled = { cancelActiveFlag.get() },
                        onTelemetryUpdate = { tel -> _lanTelemetry.value = tel },
                        onSasReady = { sas ->
                            _statusBanner.value = "Sending ${item.displayName} to $peerDisplayName (SAS $sas)…"
                        }
                    )
                    result.onSuccess { sent ->
                        val manifest = com.example.core.protocol.OspTransferManifest(
                            transferId = sent.transferId,
                            fileName = sent.fileName,
                            mimeType = item.mimeType,
                            totalSizeBytes = sent.totalSizeBytes,
                            chunkSizeBytes = prefs.chunkSizeBytes,
                            chunkCount = com.example.core.engine.HyperSplitPlanner.planChunks(
                                sent.totalSizeBytes,
                                prefs.chunkSizeBytes
                            ).size,
                            sha256Hex = sent.sha256Hex,
                            chunks = com.example.core.engine.HyperSplitPlanner.planChunks(
                                sent.totalSizeBytes,
                                prefs.chunkSizeBytes
                            )
                        )
                        repository.recordTransferManifest(manifest, "SENT")
                        _statusBanner.value = "Sent & verified ${sent.fileName} to $peerDisplayName."
                    }.onFailure { err ->
                        _statusBanner.value = "Transfer failed: ${err.message ?: "unknown error"}"
                    }
                }
            } finally {
                _isTransferActive.value = false
            }
        }
    }

    fun acceptIncomingOffer(offerId: String) {
        val pending = pendingLanApprovals[offerId]
        if (pending != null) {
            pending.complete(true)
            _statusBanner.value = "Accepted incoming encrypted transfer."
            return
        }
        nearbyShareCoordinator.acceptOffer(offerId)
        syncOfferState()
        _statusBanner.value = "Accepted incoming share request."
    }

    fun declineIncomingOffer(offerId: String) {
        val pending = pendingLanApprovals[offerId]
        if (pending != null) {
            pending.complete(false)
            _statusBanner.value = "Declined incoming encrypted transfer."
            return
        }
        nearbyShareCoordinator.declineOffer(offerId)
        syncOfferState()
        _statusBanner.value = "Declined incoming share request."
    }

    fun cancelOutgoingOffer(offerId: String) {
        nearbyShareCoordinator.cancelOffer(offerId)
        syncOfferState()
    }

    private fun syncOfferState() {
        _nearbyOffers.value = nearbyShareCoordinator.allOffers()
        _pendingIncomingOffer.value = nearbyShareCoordinator.pendingIncoming()
    }

    fun setEdgeDropZone(zone: EdgeZone) {
        _edgeDropZone.value = zone
        _statusBanner.value = "EdgeDrop zone set to ${zone.label}."
    }

    fun setEdgeDropDirection(direction: EdgeDropDirection) {
        _edgeDropDirection.value = direction
        _statusBanner.value = "EdgeDrop direction set to ${direction.label}."
    }

    fun updateInteractionSettings(next: SharingInteractionSettings) {
        _interactionSettings.value = next
        _physicalCapabilities.value = inspectPhysicalCapabilities(getApplication())
    }

    fun onTapConnectIntroReceived(intro: TapConnectIntroPayload, viaRealNfc: Boolean) {
        val base = _tapConnectSession.value ?: tapConnectCoordinator.beginReady(
            direction = intro.direction,
            method = interactionSelection.value.primaryMethod,
            brandProfile = brandProfile.value
        )
        tapConnectCoordinator.onRealProximityIntroReceived(base, intro, viaRealNfc)
            .onSuccess { updated ->
                _tapConnectSession.value = updated
                _statusBanner.value = updated.statusMessage
            }
            .onFailure { err ->
                _statusBanner.value = err.message ?: "TapConnect introduction rejected."
            }
    }

    private fun inspectPhysicalCapabilities(app: Application): HardwareCapabilitySnapshot =
        PhysicalCapabilityDetector.inspect(
            context = app,
            localLanReady = discovery.value.localIpv4 != null,
            localNetworkPermissionGranted = _permissions.value.any {
                it.id.contains("nearby", ignoreCase = true) && it.status.name == "GRANTED"
            } || android.os.Build.VERSION.SDK_INT < 33,
            trustedPeerAvailable = trustedDevices.value.any { !it.isRevoked }
        )

    fun createWebReceiverSession() {
        discoveryAdapter.refreshLocalNetwork()
        val session = WebReceiverSessionManager.createSession(
            localIpv4 = discovery.value.localIpv4
        )
        _activeWebSession.value = session
        _statusBanner.value = if (session.lanHost != null) {
            "Created browser receiver session ${session.sessionId} (expires in 10 min)."
        } else {
            "Created offline browser session link (connect Wi-Fi for direct LAN URL)."
        }
    }

    fun dismissWebReceiverSession() {
        _activeWebSession.value = null
    }

    fun setUniversalClipboardEnabled(enabled: Boolean) {
        _universalClipboardEnabled.value = enabled
        if (!enabled) {
            _stagedClipboard.value = null
            _statusBanner.value = "Universal Clipboard disabled and staged text cleared."
        } else {
            _statusBanner.value = "Universal Clipboard enabled (explicit tap only; no background reads)."
        }
    }

    fun stageClipboardText(rawText: String) {
        val prefs = preferences.value
        UniversalClipboardGuard.preparePacket(
            optInEnabled = _universalClipboardEnabled.value,
            sourceDeviceId = prefs.deviceId,
            sourceDeviceName = prefs.deviceName.ifBlank {
                AndroidDiscoveryAdapter.defaultDeviceDisplayName()
            },
            rawText = rawText
        ).onSuccess { packet ->
            _stagedClipboard.value = packet
            _statusBanner.value = if (packet.isSensitiveMasked) {
                "Staged clipboard packet (masked: sensitive pattern detected)."
            } else {
                "Staged clipboard packet (expires in 3 min)."
            }
        }.onFailure { err ->
            _statusBanner.value = err.message ?: "Could not stage clipboard text."
        }
    }

    fun clearClipboardPacket() {
        _stagedClipboard.value = null
    }

    fun stageMediaHandoff(title: String, uri: String, positionSeconds: Long) {
        val prefs = preferences.value
        MediaHandoffValidator.create(
            mediaTitle = title,
            targetUri = uri,
            positionSeconds = positionSeconds,
            sourceDeviceName = prefs.deviceName.ifBlank {
                AndroidDiscoveryAdapter.defaultDeviceDisplayName()
            }
        ).onSuccess { payload ->
            _stagedHandoff.value = payload
            _statusBanner.value = "Prepared media handoff '${payload.mediaTitle}' at ${payload.formattedPosition()}."
        }.onFailure { err ->
            _statusBanner.value = err.message ?: "Could not prepare media handoff."
        }
    }

    fun clearMediaHandoff() {
        _stagedHandoff.value = null
    }

    fun setSmartSharingConsent(enabled: Boolean) {
        _smartSharingConsent.value = enabled
        _statusBanner.value = if (enabled) {
            "Local Smart Sharing enabled (on-device metadata rules only)."
        } else {
            "Local Smart Sharing disabled."
        }
    }

    fun setRemoteAccessEnabled(enabled: Boolean) {
        _remoteAccessEnabled.value = enabled
        _statusBanner.value = if (enabled) {
            "Remote Access armed (explicit per-peer grant required; read-only default)."
        } else {
            "Remote Access disabled."
        }
    }

    fun setAutomationRuleEnabled(ruleId: String, enabled: Boolean) {
        _automationRules.value = _automationRules.value.map { rule ->
            if (rule.id == ruleId) rule.copy(enabled = enabled) else rule
        }
    }

    fun validateEcosystemRelayUrl(rawUrl: String) {
        CloudRelayDeploymentPolicy.validateCustomRelayUrl(rawUrl)
            .onSuccess { validated ->
                _ecosystemRelayNote.value = "VALID · Dedicated WSS relay format accepted ($validated)."
            }
            .onFailure { err ->
                _ecosystemRelayNote.value = "BLOCKED · ${err.message}"
            }
    }

    fun setOnlineModeEnabled(enabled: Boolean) {
        onlineConnectionNote.value = null
        viewModelScope.launch { prefsRepo.setOnlineEnabled(enabled) }
    }

    /** Saves a valid address; the online client then connects to it by itself. */
    fun validateOnlineSignalingUrl(rawUrl: String) {
        val clean = rawUrl.trim()
        onlineConnectionNote.value = null
        onlineSignalingNote.value = if (clean.isEmpty()) {
            viewModelScope.launch { prefsRepo.setOnlineServerUrl("") }
            null
        } else {
            SignalingEndpointValidator.validateRemoteSignalingUrl(clean).fold(
                onSuccess = { uri ->
                    viewModelScope.launch { prefsRepo.setOnlineServerUrl(clean) }
                    "VALID · Saved (${uri.host})."
                },
                onFailure = { "BLOCKED · ${it.message}" }
            )
        }
    }

    /** An empty address means the main server also relays. */
    fun validateOnlineRelayUrl(rawUrl: String) {
        val clean = rawUrl.trim()
        onlineRelayNote.value = if (clean.isEmpty()) {
            viewModelScope.launch { prefsRepo.setOnlineRelayUrl("") }
            null
        } else {
            CloudRelayDeploymentPolicy.validateCustomRelayUrl(clean).fold(
                onSuccess = {
                    viewModelScope.launch { prefsRepo.setOnlineRelayUrl(clean) }
                    "VALID · Saved. Used when a direct connection is not possible."
                },
                onFailure = { "BLOCKED · ${it.message}" }
            )
        }
    }

    fun checkOnlineBackendStatus() {
        viewModelScope.launch {
            onlineConnectionNote.value = "Checking the server…"
            onlineConnectionNote.value = onlineController.checkServer(preferences.value.onlineServerUrl)
        }
    }

    /** Runs a user action on the online client and shows its error, if any. */
    fun runOnline(action: suspend OnlineClient.() -> Unit) {
        viewModelScope.launch {
            try {
                onlineController.client().action()
            } catch (error: OnlineException) {
                if (error.code != "CANCELLED") _statusBanner.value = error.message
            } catch (_: IOException) {
                _statusBanner.value = "The online server could not be reached."
            }
        }
    }

    fun sendOnline(peerId: String, uris: List<Uri>) {
        if (uris.isNotEmpty()) runOnline { send(peerId, onlineController.open(uris)) }
    }

    /** Lets one verified device browse and download exactly these files for ten minutes. */
    fun shareOnline(peerId: String, uris: List<Uri>) {
        if (uris.isNotEmpty()) runOnline { shareFiles(peerId, onlineController.open(uris), ttlSeconds = 600) }
    }

    fun browseOnline(peerId: String) = runOnline { _onlineCatalogs.value += peerId to browse(peerId) }

    fun joinOnlineInvite() {
        val invite = onlineInvite.value ?: return
        onlineController.clearInvite()
        runOnline { joinWithInvite(invite) }
    }

    fun dismissOnlineInvite() = onlineController.clearInvite()

    private fun inspectHardwareEcosystem(app: Application): HardwareEcosystemStatus {
        val nfcAdapter = runCatching { NfcAdapter.getDefaultAdapter(app) }.getOrNull()
        val (status, note) = when {
            nfcAdapter == null -> NfcHardwareStatus.NOT_PRESENT to "No NFC radio detected on this device"
            nfcAdapter.isEnabled -> NfcHardwareStatus.AVAILABLE_ENABLED to "NFC radio enabled (tap-to-pair awaits hardware exchange)"
            else -> NfcHardwareStatus.AVAILABLE_DISABLED to "NFC hardware present but turned off in system settings"
        }
        return HardwareEcosystemStatus(
            nfcStatus = status,
            nfcNote = note,
            gestureNote = "EdgeDrop drag gestures active in Sharing tab (no background sensor hooks)"
        )
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { prefsRepo.setThemeMode(mode) }
    }

    fun setAccentPreset(preset: AccentPreset) {
        viewModelScope.launch { prefsRepo.setAccentPreset(preset) }
    }

    fun setHighContrast(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setHighContrast(enabled) }
    }

    fun setReducedMotion(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setReducedMotion(enabled) }
    }

    fun setFloatingIslands(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setFloatingIslands(enabled) }
    }

    fun setRequireApproval(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setRequireApproval(enabled) }
    }

    fun setVisibleOnLan(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setVisibleOnLan(enabled) }
    }

    fun setChunkSizeBytes(sizeBytes: Long) {
        viewModelScope.launch { prefsRepo.setChunkSizeBytes(sizeBytes) }
    }

    fun setMaxHyperFlowStreams(streams: Int) {
        viewModelScope.launch { prefsRepo.setMaxHyperFlowStreams(streams) }
    }

    fun setDeviceName(name: String) {
        viewModelScope.launch { prefsRepo.setDeviceName(name) }
    }

    override fun onCleared() {
        cancelActiveFlag.set(true)
        activeSendJob?.cancel()
        stopLanServer()
        discoveryAdapter.stopDiscovery()
        super.onCleared()
    }
}

class OgShareViewModelFactory(
    private val application: Application
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        require(modelClass.isAssignableFrom(OgShareViewModel::class.java)) {
            "Unknown ViewModel class: ${modelClass.name}"
        }
        return OgShareViewModel(application, DefaultOgAppContainer(application)) as T
    }
}
