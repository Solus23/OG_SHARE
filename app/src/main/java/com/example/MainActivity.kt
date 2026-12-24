package com.example

import android.app.Application
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.core.edition.VisualEditionProfile
import com.example.core.online.OnlineController
import com.example.core.platform.OgTapConnectNfcReader
import com.example.ui.OgShareViewModel
import com.example.ui.OgShareViewModelFactory
import com.example.ui.components.OgDestination
import com.example.ui.components.OgGlassBottomNav
import com.example.ui.components.OgNavRail
import com.example.ui.screens.DiscoverScreen
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.OnlineSessionActions
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.SharingScreen
import com.example.ui.screens.TransfersScreen
import com.example.ui.theme.OgShareTheme
import com.example.ui.theme.OgTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) openInvite(intent)
        enableEdgeToEdge()
        setContent {
            OgShareApp()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        openInvite(intent)
    }

    private fun openInvite(intent: Intent) {
        if (intent.action == Intent.ACTION_VIEW && intent.data?.scheme == "ogshare") OnlineController.get(this).offerInvite(intent.dataString)
    }
}

@Composable
fun OgShareApp(
    viewModel: OgShareViewModel = viewModel(
        factory = OgShareViewModelFactory(
            LocalContext.current.applicationContext as Application
        )
    )
) {
    val prefs by viewModel.preferences.collectAsStateWithLifecycle()
    val discovery by viewModel.discovery.collectAsStateWithLifecycle()
    val relayStatus by viewModel.relayStatus.collectAsStateWithLifecycle()
    val libraryEntries by viewModel.libraryEntries.collectAsStateWithLifecycle()
    val manifests by viewModel.manifests.collectAsStateWithLifecycle()
    val trustedDevices by viewModel.trustedDevices.collectAsStateWithLifecycle()
    val sharingRooms by viewModel.sharingRooms.collectAsStateWithLifecycle()
    val permissions by viewModel.permissions.collectAsStateWithLifecycle()
    val capabilities by viewModel.capabilities.collectAsStateWithLifecycle()
    val storageSummary by viewModel.storageSummary.collectAsStateWithLifecycle()
    val telemetry by viewModel.telemetry.collectAsStateWithLifecycle()
    val activePairing by viewModel.activePairing.collectAsStateWithLifecycle()
    val isPlanning by viewModel.isPlanning.collectAsStateWithLifecycle()
    val statusBanner by viewModel.statusBanner.collectAsStateWithLifecycle()
    val deviceIdentity by viewModel.deviceIdentity.collectAsStateWithLifecycle()
    val cryptoSelfCheck by viewModel.cryptoSelfCheck.collectAsStateWithLifecycle()
    val transportMode by viewModel.transportMode.collectAsStateWithLifecycle()
    val allowRelayFallback by viewModel.allowRelayFallback.collectAsStateWithLifecycle()
    val activeQrTurbo by viewModel.activeQrTurbo.collectAsStateWithLifecycle()
    val signalingValidationNote by viewModel.signalingValidationNote.collectAsStateWithLifecycle()
    val pendingIncomingOffer by viewModel.pendingIncomingOffer.collectAsStateWithLifecycle()
    val edgeDropZone by viewModel.edgeDropZone.collectAsStateWithLifecycle()
    val edgeDropDirection by viewModel.edgeDropDirection.collectAsStateWithLifecycle()
    val edgeDropSession by viewModel.edgeDropSession.collectAsStateWithLifecycle()
    val activeWebSession by viewModel.activeWebSession.collectAsStateWithLifecycle()
    val universalClipboardEnabled by viewModel.universalClipboardEnabled.collectAsStateWithLifecycle()
    val stagedClipboard by viewModel.stagedClipboard.collectAsStateWithLifecycle()
    val stagedHandoff by viewModel.stagedHandoff.collectAsStateWithLifecycle()
    val smartSharingConsent by viewModel.smartSharingConsent.collectAsStateWithLifecycle()
    val smartSuggestions by viewModel.smartSuggestions.collectAsStateWithLifecycle()
    val remoteAccessEnabled by viewModel.remoteAccessEnabled.collectAsStateWithLifecycle()
    val automationRules by viewModel.automationRules.collectAsStateWithLifecycle()
    val hardwareEcosystemStatus by viewModel.hardwareEcosystemStatus.collectAsStateWithLifecycle()
    val ecosystemRelayNote by viewModel.ecosystemRelayNote.collectAsStateWithLifecycle()
    val interactionSettings by viewModel.interactionSettings.collectAsStateWithLifecycle()
    val physicalCapabilities by viewModel.physicalCapabilities.collectAsStateWithLifecycle()
    val interactionSelection by viewModel.interactionSelection.collectAsStateWithLifecycle()
    val brandProfile by viewModel.brandProfile.collectAsStateWithLifecycle()
    val coordinatedAnimState by viewModel.coordinatedAnimState.collectAsStateWithLifecycle()
    val onlineModeState by viewModel.onlineModeState.collectAsStateWithLifecycle()
    val onlineSession by viewModel.onlineSession.collectAsStateWithLifecycle()
    val onlineInvite by viewModel.onlineInvite.collectAsStateWithLifecycle()
    val onlineCatalogs by viewModel.onlineCatalogs.collectAsStateWithLifecycle()
    val onlineActions = remember(viewModel) {
        OnlineSessionActions(
            run = viewModel::runOnline,
            send = viewModel::sendOnline,
            share = viewModel::shareOnline,
            browse = viewModel::browseOnline,
            joinInvite = viewModel::joinOnlineInvite,
            dismissInvite = viewModel::dismissOnlineInvite
        )
    }
    val receivedFiles by viewModel.receivedFiles.collectAsStateWithLifecycle()
    val isTransferActive by viewModel.isTransferActive.collectAsStateWithLifecycle()

    val lifecycleOwner = LocalLifecycleOwner.current
    val currentActivity = LocalContext.current as? android.app.Activity
    DisposableEffect(
        lifecycleOwner,
        currentActivity,
        interactionSettings.tapConnectEnabled,
        interactionSettings.nfcPairingEnabled
    ) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    viewModel.onAppResumed()
                    currentActivity?.let { act ->
                        OgTapConnectNfcReader.enableIfAvailable(
                            activity = act,
                            enabled = interactionSettings.tapConnectEnabled && interactionSettings.nfcPairingEnabled,
                            onIntroDetected = { intro ->
                                viewModel.onTapConnectIntroReceived(intro, viaRealNfc = true)
                            }
                        )
                    }
                }
                Lifecycle.Event.ON_PAUSE -> {
                    currentActivity?.let { OgTapConnectNfcReader.disable(it) }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            currentActivity?.let { OgTapConnectNfcReader.disable(it) }
        }
    }

    var currentDestination by rememberSaveable { mutableStateOf(OgDestination.DISCOVER) }
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(onlineInvite) {
        if (onlineInvite != null) currentDestination = OgDestination.SHARING
    }

    LaunchedEffect(statusBanner) {
        val message = statusBanner ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        viewModel.clearBanner()
    }

    OgShareTheme(
        themeMode = prefs.themeMode,
        accentPreset = prefs.accentPreset,
        highContrast = prefs.highContrast,
        reducedMotion = prefs.reducedMotion,
        visualProfile = VisualEditionProfile.PERFORMANCE_NEOMORPHIC,
        effectsDowngraded = capabilities.shouldReduceEffectsNow
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
        ) {
            val useRail = maxWidth >= 840.dp

            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                snackbarHost = {
                    SnackbarHost(
                        hostState = snackbarHostState,
                        modifier = Modifier.padding(bottom = if (useRail) 16.dp else 92.dp)
                    )
                }
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    if (useRail) {
                        OgNavRail(
                            current = currentDestination,
                            onSelect = { currentDestination = it },
                            modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing)
                        )
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxSize(),
                        contentAlignment = Alignment.TopCenter
                    ) {
                        Crossfade(
                            targetState = currentDestination,
                            animationSpec = tween(durationMillis = if (OgTheme.reducedMotion) 0 else 200),
                            modifier = Modifier
                                .fillMaxSize()
                                .widthIn(max = 760.dp)
                                .windowInsetsPadding(WindowInsets.safeDrawing),
                            label = "og_destination"
                        ) { destination ->
                            when (destination) {
                                OgDestination.DISCOVER -> DiscoverScreen(
                                    prefs = prefs,
                                    discovery = discovery,
                                    activePairing = activePairing,
                                    libraryEntries = libraryEntries,
                                    pendingIncomingOffer = pendingIncomingOffer,
                                    onSendToPeer = { peer, items ->
                                        viewModel.prepareOutgoingOffer(
                                            peerDeviceId = peer.deviceId,
                                            peerDisplayName = peer.displayName,
                                            peerPlatform = peer.platform,
                                            items = items
                                        )
                                    },
                                    onAcceptOffer = viewModel::acceptIncomingOffer,
                                    onDeclineOffer = viewModel::declineIncomingOffer,
                                    onToggleDiscovery = viewModel::toggleDiscovery,
                                    onToggleVisibleOnLan = viewModel::setVisibleOnLan,
                                    onOpenQrPair = viewModel::generatePairingQr,
                                    onDismissQr = viewModel::dismissPairingQr,
                                    onImportPairingUri = { viewModel.importPairingUri(it) },
                                    onAddManualPeer = viewModel::addManualPeer,
                                    onBlockPeer = viewModel::blockPeer,
                                    onUnblockPeer = viewModel::unblockPeer,
                                    onCopyText = { _, notice -> viewModel.postBanner(notice) },
                                    tapConnectSelection = interactionSelection,
                                    brandProfile = brandProfile,
                                    coordinatedAnimState = coordinatedAnimState,
                                    ogGravityEnabled = interactionSettings.ogGravityEnabled
                                )

                                OgDestination.LIBRARY -> LibraryScreen(
                                    entries = libraryEntries,
                                    storageSummary = storageSummary,
                                    onImportUris = viewModel::importMediaUris,
                                    onToggleFavorite = viewModel::toggleFavorite,
                                    onRemoveEntry = viewModel::removeLibraryEntry,
                                    onMarkOpened = viewModel::markLibraryOpened,
                                    onPlanHyperSplit = { uri ->
                                        viewModel.planAndVerifyUri(uri)
                                        currentDestination = OgDestination.TRANSFERS
                                    },
                                    onBatchFavorite = viewModel::batchFavorite,
                                    onBatchRemove = viewModel::batchRemove,
                                    onBatchPlanHyperSplit = { uris ->
                                        viewModel.batchPlanHyperSplit(uris)
                                        currentDestination = OgDestination.TRANSFERS
                                    },
                                    onPostMessage = viewModel::postBanner
                                )

                                OgDestination.TRANSFERS -> TransfersScreen(
                                    prefs = prefs,
                                    telemetry = telemetry,
                                    manifests = manifests,
                                    receivedFiles = receivedFiles,
                                    isTransferActive = isTransferActive,
                                    isPlanning = isPlanning,
                                    onPlanFile = viewModel::planAndVerifyUri,
                                    onCancelTransfer = viewModel::cancelActiveTransfer,
                                    onDeleteManifest = viewModel::deleteManifest,
                                    onCopyText = { viewModel.postBanner("OSP JSON manifest copied") }
                                )

                                OgDestination.SHARING -> SharingScreen(
                                    prefs = prefs,
                                    rooms = sharingRooms,
                                    trustedDevices = trustedDevices,
                                    transportMode = transportMode,
                                    allowRelayFallback = allowRelayFallback,
                                    relayStatus = relayStatus,
                                    activeQrTurbo = activeQrTurbo,
                                    signalingValidationNote = signalingValidationNote,
                                    onSetTransportMode = viewModel::setTransportMode,
                                    onSetAllowRelayFallback = viewModel::setAllowRelayFallback,
                                    onCreateQrTurbo = viewModel::createQrTurboSession,
                                    onDismissQrTurbo = viewModel::dismissQrTurboSession,
                                    onValidateSignalingUrl = viewModel::validateSignalingEndpoint,
                                    edgeDropZone = edgeDropZone,
                                    edgeDropDirection = edgeDropDirection,
                                    edgeDropSession = edgeDropSession,
                                    onSelectEdgeDropZone = viewModel::setEdgeDropZone,
                                    onSelectEdgeDropDirection = viewModel::setEdgeDropDirection,
                                    activeWebSession = activeWebSession,
                                    onCreateWebSession = viewModel::createWebReceiverSession,
                                    onDismissWebSession = viewModel::dismissWebReceiverSession,
                                    universalClipboardEnabled = universalClipboardEnabled,
                                    stagedClipboard = stagedClipboard,
                                    stagedHandoff = stagedHandoff,
                                    onToggleUniversalClipboard = viewModel::setUniversalClipboardEnabled,
                                    onStageClipboardText = viewModel::stageClipboardText,
                                    onClearClipboardPacket = viewModel::clearClipboardPacket,
                                    onStageMediaHandoff = viewModel::stageMediaHandoff,
                                    onClearMediaHandoff = viewModel::clearMediaHandoff,
                                    onlineModeState = onlineModeState,
                                    onToggleOnlineMode = viewModel::setOnlineModeEnabled,
                                    onValidateOnlineSignalingUrl = viewModel::validateOnlineSignalingUrl,
                                    onValidateOnlineRelayUrl = viewModel::validateOnlineRelayUrl,
                                    onCheckOnlineBackendStatus = viewModel::checkOnlineBackendStatus,
                                    onlineSession = onlineSession,
                                    onlineInvite = onlineInvite,
                                    onlineCatalogs = onlineCatalogs,
                                    onlineActions = onlineActions,
                                    onCreateRoom = viewModel::createSharingRoom,
                                    onDeleteRoom = viewModel::deleteSharingRoom,
                                    onToggleApproval = viewModel::setRequireApproval,
                                    onCopyNotice = viewModel::postBanner
                                )

                                OgDestination.SETTINGS -> SettingsScreen(
                                    prefs = prefs,
                                    capabilities = capabilities,
                                    permissions = permissions,
                                    trustedDevices = trustedDevices,
                                    deviceIdentity = deviceIdentity,
                                    cryptoSelfCheck = cryptoSelfCheck,
                                    onRotateIdentityKey = viewModel::rotateIdentityKey,
                                    onRunCryptoSelfCheck = viewModel::runCryptoSelfCheck,
                                    onCopyNotice = viewModel::postBanner,
                                    onRefreshPermissions = viewModel::refreshPermissions,
                                    onSetThemeMode = viewModel::setThemeMode,
                                    onSetAccentPreset = viewModel::setAccentPreset,
                                    onSetHighContrast = viewModel::setHighContrast,
                                    onSetReducedMotion = viewModel::setReducedMotion,
                                    onSetFloatingIslands = viewModel::setFloatingIslands,
                                    onSetRequireApproval = viewModel::setRequireApproval,
                                    onSetVisibleOnLan = viewModel::setVisibleOnLan,
                                    onSetChunkSize = viewModel::setChunkSizeBytes,
                                    onSetMaxStreams = viewModel::setMaxHyperFlowStreams,
                                    onSetDeviceName = viewModel::setDeviceName,
                                    onSetDeviceRevoked = viewModel::setDeviceRevoked,
                                    onDeleteTrustedDevice = viewModel::deleteTrustedDevice,
                                    smartSharingConsent = smartSharingConsent,
                                    smartSuggestions = smartSuggestions,
                                    remoteAccessEnabled = remoteAccessEnabled,
                                    automationRules = automationRules,
                                    hardwareEcosystemStatus = hardwareEcosystemStatus,
                                    ecosystemRelayNote = ecosystemRelayNote,
                                    onToggleSmartSharingConsent = viewModel::setSmartSharingConsent,
                                    onToggleRemoteAccess = viewModel::setRemoteAccessEnabled,
                                    onToggleAutomationRule = viewModel::setAutomationRuleEnabled,
                                    onValidateEcosystemRelayUrl = viewModel::validateEcosystemRelayUrl,
                                    interactionSettings = interactionSettings,
                                    physicalCapabilities = physicalCapabilities,
                                    interactionSelection = interactionSelection,
                                    onUpdateInteractionSettings = viewModel::updateInteractionSettings
                                )
                            }
                        }

                        if (!useRail) {
                            OgGlassBottomNav(
                                current = currentDestination,
                                onSelect = { currentDestination = it },
                                modifier = Modifier.align(Alignment.BottomCenter)
                            )
                        }
                    }
                }
            }
        }
    }
}
