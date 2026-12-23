package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddLink
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.WifiFind
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.discovery.NearbyPeerRecord
import com.example.core.motion.CoordinatedAnimationState
import com.example.core.platform.DiscoveryPhase
import com.example.core.platform.DiscoverySnapshot
import com.example.core.protocol.OspProtocol
import com.example.core.sharing.NearbyShareOffer
import com.example.core.tapconnect.BrandExperienceProfile
import com.example.core.tapconnect.InteractionSelection
import com.example.data.local.LibraryEntryEntity
import com.example.data.local.OgPreferences
import com.example.ui.PairingPayloadState
import com.example.ui.components.CoordinatedTapConnectCard
import com.example.ui.components.IncomingOfferDialog
import com.example.ui.components.IslandKind
import com.example.ui.components.NearbyAvatarStrip
import com.example.ui.components.NearbyRadarView
import com.example.ui.components.OgGravityPad
import com.example.ui.components.QuickSendPeerDialog
import com.example.ui.components.NeoCard
import com.example.ui.components.NeoInsetPanel
import com.example.ui.components.OgEmptyStateCard
import com.example.ui.components.OgPrimaryButton
import com.example.ui.components.OgSecondaryButton
import com.example.ui.components.OgSectionHeader
import com.example.ui.components.OgStatusIsland
import com.example.ui.components.QrCodeView
import com.example.ui.components.StatusBadge
import com.example.ui.components.StatusTone
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.OgTheme

@Composable
fun DiscoverScreen(
    prefs: OgPreferences,
    discovery: DiscoverySnapshot,
    activePairing: PairingPayloadState?,
    libraryEntries: List<LibraryEntryEntity>,
    pendingIncomingOffer: NearbyShareOffer?,
    onSendToPeer: (NearbyPeerRecord, List<LibraryEntryEntity>) -> Unit,
    onAcceptOffer: (String) -> Unit,
    onDeclineOffer: (String) -> Unit,
    onToggleDiscovery: () -> Unit,
    onToggleVisibleOnLan: (Boolean) -> Unit,
    onOpenQrPair: () -> Unit,
    onDismissQr: () -> Unit,
    onImportPairingUri: (String) -> Unit,
    onAddManualPeer: (String, String, String) -> Unit,
    onBlockPeer: (String) -> Unit,
    onUnblockPeer: (String) -> Unit,
    onCopyText: (String, String) -> Unit,
    tapConnectSelection: InteractionSelection,
    brandProfile: BrandExperienceProfile,
    coordinatedAnimState: CoordinatedAnimationState,
    ogGravityEnabled: Boolean,
    modifier: Modifier = Modifier
) {
    val og = OgTheme.colors
    val cs = MaterialTheme.colorScheme
    val isScanning = discovery.phase == DiscoveryPhase.SCANNING
    var showPasteDialog by remember { mutableStateOf(false) }
    var pasteInput by remember { mutableStateOf("") }
    var showManualDialog by remember { mutableStateOf(false) }
    var manualHost by remember { mutableStateOf("") }
    var manualPort by remember { mutableStateOf("47821") }
    var manualLabel by remember { mutableStateOf("") }
    var showBlocked by remember { mutableStateOf(false) }
    var quickSendPeer by remember { mutableStateOf<NearbyPeerRecord?>(null) }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("discover_list"),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 120.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = stringResource(R.string.discover_title),
                        style = MaterialTheme.typography.headlineLarge,
                        color = cs.onBackground
                    )
                    Text(
                        text = stringResource(R.string.discover_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = og.mutedText
                    )
                }
                StatusBadge(
                    label = "${OspProtocol.PROTOCOL_NAME} v${OspProtocol.PROTOCOL_VERSION}",
                    tone = StatusTone.INFO
                )
            }
        }

        // Dynamic/Floating Discover Island (restricted glass surface #1)
        item {
            OgStatusIsland(
                kind = IslandKind.DISCOVER,
                title = when (discovery.phase) {
                    DiscoveryPhase.SCANNING -> "Scanning Nearby LAN"
                    DiscoveryPhase.ERROR -> "Discovery Unavailable"
                    DiscoveryPhase.IDLE -> "Discover Island"
                },
                subtitle = discovery.statusMessage,
                isActive = isScanning,
                floatingMode = prefs.floatingIslands,
                detailLine = "Alias: ${discovery.activeAlias.ifBlank { "none" }} · Registered: ${if (discovery.isRegistered) "Yes" else "No"} · Peers: ${discovery.peers.size}",
                onClick = {}
            )
        }

        // Hero Device Identity + Mesh Artwork
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .border(
                        width = 1.dp,
                        color = og.cyan.copy(alpha = 0.25f),
                        shape = RoundedCornerShape(24.dp)
                    )
            ) {
                Image(
                    painter = painterResource(id = R.drawable.img_ogshare_mesh),
                    contentDescription = "OG Share local orbital mesh background",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.matchParentSize()
                )
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(
                            Brush.horizontalGradient(
                                listOf(Color(0xD9080B12), Color(0xAA0C1526), Color(0xCC080B12))
                            )
                        )
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(cs.primary.copy(alpha = 0.22f))
                                .border(1.dp, og.cyan.copy(alpha = 0.45f), RoundedCornerShape(14.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Smartphone,
                                contentDescription = null,
                                tint = og.cyan,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "OG SHARE · THIS DEVICE",
                                style = MaterialTheme.typography.labelSmall,
                                color = og.cyan
                            )
                            Text(
                                text = prefs.deviceName.ifBlank { "Android Device" },
                                style = MaterialTheme.typography.titleLarge,
                                color = Color(0xFFEDF4FF),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        IdentityChip(
                            label = "DEVICE ID",
                            value = prefs.deviceId.take(8).uppercase().ifBlank { "INIT" },
                            modifier = Modifier.weight(1f)
                        )
                        IdentityChip(
                            label = "LAN IP",
                            value = discovery.localIpv4 ?: "Offline",
                            modifier = Modifier.weight(1f)
                        )
                        IdentityChip(
                            label = "API",
                            value = "Android ${Build.VERSION.RELEASE}",
                            modifier = Modifier.weight(1f)
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OgPrimaryButton(
                            text = if (isScanning) stringResource(R.string.discover_scan_stop)
                            else stringResource(R.string.discover_scan_start),
                            icon = if (isScanning) Icons.Filled.Stop else Icons.Filled.Radar,
                            onClick = onToggleDiscovery,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("discover_scan_button")
                        )
                        OgSecondaryButton(
                            text = stringResource(R.string.discover_qr_pair),
                            icon = Icons.Filled.QrCode2,
                            onClick = onOpenQrPair,
                            modifier = Modifier.testTag("discover_qr_button")
                        )
                    }
                }
            }
        }

        // M8 AirDrop-inspired Phone-to-Phone Circular Peer Avatars
        item {
            NearbyAvatarStrip(
                peers = discovery.peers,
                onSelectPeer = { quickSendPeer = it }
            )
        }

        // OG TapConnect Coordinated 7-Stage Card (real capability & state only)
        item {
            CoordinatedTapConnectCard(
                selection = tapConnectSelection,
                brandProfile = brandProfile,
                animState = coordinatedAnimState,
                reducedMotion = prefs.reducedMotion,
                onOpenQrFallback = onOpenQrPair
            )
        }

        // OG Gravity Magnetic Drag-to-Share Pad (real nearby peers only)
        item {
            OgGravityPad(
                peers = discovery.peers,
                selectedItemCount = libraryEntries.size,
                enabled = ogGravityEnabled,
                onDropToPeer = { peer ->
                    if (libraryEntries.isNotEmpty()) {
                        onSendToPeer(peer, libraryEntries.take(5))
                    }
                }
            )
        }

        // Nearby Radar Visualization (real state only, zero fake blips)
        item {
            NeoCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Nearby Radar",
                            style = MaterialTheme.typography.titleMedium,
                            color = cs.onSurface
                        )
                        Text(
                            text = if (isScanning) {
                                "Plots only genuine resolved LAN / manual peers"
                            } else {
                                "Start scan to rotate ephemeral alias & listen"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = og.mutedText
                        )
                    }
                    StatusBadge(
                        label = if (isScanning) "SCANNING" else "IDLE",
                        tone = if (isScanning) StatusTone.INFO else StatusTone.NEUTRAL
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    NearbyRadarView(isScanning = isScanning, peers = discovery.peers)
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = "Visible on Local Network",
                            style = MaterialTheme.typography.labelLarge,
                            color = cs.onSurface
                        )
                        Text(
                            text = if (prefs.visibleOnLan) {
                                "Advertises rotated alias (zero secrets)"
                            } else {
                                "Listen-only mode when scanning"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = og.mutedText
                        )
                    }
                    Switch(
                        checked = prefs.visibleOnLan,
                        onCheckedChange = onToggleVisibleOnLan,
                        modifier = Modifier.testTag("discover_visibility_switch")
                    )
                }
            }
        }

        // Discovery Methods status strip
        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item { StatusBadge("mDNS / NSD · ACTIVE", StatusTone.SUCCESS) }
                item { StatusBadge("QR INVITE · ACTIVE", StatusTone.SUCCESS) }
                item { StatusBadge("MANUAL IP · ACTIVE", StatusTone.INFO) }
                item { StatusBadge("BLE · HARDWARE PENDING", StatusTone.WARNING) }
                item { StatusBadge("WIFI DIRECT · M6", StatusTone.NEUTRAL) }
            }
        }

        // Manual IP:Port & Paste Pairing URI actions
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OgSecondaryButton(
                    text = "Manual IP",
                    icon = Icons.Filled.AddLink,
                    onClick = { showManualDialog = true },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("discover_manual_btn")
                )
                OgSecondaryButton(
                    text = "Paste URI",
                    icon = Icons.Filled.Link,
                    onClick = { showPasteDialog = true },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("discover_paste_uri_btn")
                )
            }
        }

        // Nearby Peers section
        item {
            OgSectionHeader(
                title = "Nearby Devices",
                badge = "${discovery.peers.size} FOUND",
                badgeTone = if (discovery.peers.isNotEmpty()) StatusTone.SUCCESS else StatusTone.NEUTRAL,
                trailing = if (discovery.blockedPeers.isNotEmpty()) {
                    {
                        TextButton(onClick = { showBlocked = !showBlocked }) {
                            Text("Blocked (${discovery.blockedPeers.size})")
                        }
                    }
                } else null
            )
        }

        if (discovery.peers.isEmpty()) {
            item {
                OgEmptyStateCard(
                    icon = Icons.Filled.WifiFind,
                    title = stringResource(R.string.discover_empty_title),
                    body = stringResource(R.string.discover_empty_body)
                )
            }
        } else {
            items(discovery.peers, key = { it.deviceId }) { peer ->
                NearbyPeerCard(peer = peer, onBlock = { onBlockPeer(peer.deviceId) })
            }
        }

        // Expandable Blocked Peers section
        item {
            AnimatedVisibility(visible = showBlocked && discovery.blockedPeers.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Blocked Peers",
                        style = MaterialTheme.typography.labelLarge,
                        color = og.error
                    )
                    discovery.blockedPeers.forEach { blocked ->
                        NeoInsetPanel(
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(blocked.displayName, style = MaterialTheme.typography.labelLarge, color = cs.onSurface)
                                    Text(blocked.deviceId.take(16), style = MaterialTheme.typography.labelSmall, color = og.mutedText)
                                }
                                IconButton(onClick = { onUnblockPeer(blocked.deviceId) }) {
                                    Icon(Icons.Filled.CheckCircle, contentDescription = "Unblock peer", tint = og.success)
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            NeoCard(contentPadding = PaddingValues(16.dp)) {
                Text(
                    text = "Local-First Protocol Note",
                    style = MaterialTheme.typography.titleMedium,
                    color = cs.onSurface
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "OG Share never fabricates nearby peers or radar blips. mDNS uses ephemeral alias rotation, deduplicates endpoints, marks stale peers offline after 45s, and blocks forbidden keys (secrets/filenames) from discovery attributes.",
                    style = MaterialTheme.typography.bodySmall,
                    color = og.mutedText
                )
            }
        }
    }

    // Real QR Pairing Modal
    if (activePairing != null) {
        val context = LocalContext.current
        AlertDialog(
            onDismissRequest = onDismissQr,
            containerColor = cs.surface,
            title = { Text("QR Pairing Payload", style = MaterialTheme.typography.titleLarge, color = cs.onSurface) },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    QrCodeView(payload = activePairing.uri, size = 204.dp)
                    StatusBadge("TOKEN ${activePairing.token} · 10 MIN TTL", StatusTone.INFO)
                    NeoInsetPanel(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = activePairing.uri,
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMono),
                                color = og.cyan,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = {
                                    copyToClipboard(context, "OG Share Pairing URI", activePairing.uri)
                                    onCopyText(activePairing.uri, "Pairing URI copied to clipboard")
                                }
                            ) {
                                Icon(Icons.Filled.ContentCopy, contentDescription = stringResource(R.string.action_copy), tint = cs.onSurface)
                            }
                        }
                    }
                    Text(
                        text = "Contains only an ephemeral token and device prefix — zero permanent secrets exposed.",
                        style = MaterialTheme.typography.bodySmall,
                        color = og.mutedText
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = onDismissQr, modifier = Modifier.testTag("qr_dialog_close")) {
                    Text(stringResource(R.string.action_close))
                }
            }
        )
    }

    // Manual IP:Port Endpoint Dialog
    if (showManualDialog) {
        AlertDialog(
            onDismissRequest = { showManualDialog = false },
            containerColor = cs.surface,
            title = { Text("Add Manual Endpoint", color = cs.onSurface) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = manualHost,
                        onValueChange = { manualHost = it },
                        label = { Text("IPv4 or hostname (e.g. 192.168.1.42)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("manual_host_input")
                    )
                    OutlinedTextField(
                        value = manualPort,
                        onValueChange = { manualPort = it },
                        label = { Text("Port (1–65535)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = manualLabel,
                        onValueChange = { manualLabel = it },
                        label = { Text("Label (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onAddManualPeer(manualHost, manualPort, manualLabel)
                        manualHost = ""
                        manualLabel = ""
                        showManualDialog = false
                    },
                    enabled = manualHost.isNotBlank()
                ) {
                    Text(stringResource(R.string.action_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showManualDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    // Paste Pairing URI dialog
    if (showPasteDialog) {
        AlertDialog(
            onDismissRequest = { showPasteDialog = false },
            containerColor = cs.surface,
            title = { Text("Paste OSP Pairing URI", color = cs.onSurface) },
            text = {
                OutlinedTextField(
                    value = pasteInput,
                    onValueChange = { pasteInput = it },
                    label = { Text("ogshare://p?v=1&...") },
                    singleLine = false,
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth().testTag("paste_pairing_input")
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onImportPairingUri(pasteInput)
                        pasteInput = ""
                        showPasteDialog = false
                    },
                    enabled = pasteInput.isNotBlank()
                ) {
                    Text(stringResource(R.string.action_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { showPasteDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    val selectedPeer = quickSendPeer
    if (selectedPeer != null) {
        QuickSendPeerDialog(
            peer = selectedPeer,
            libraryEntries = libraryEntries,
            onSendSelected = { items ->
                onSendToPeer(selectedPeer, items)
                quickSendPeer = null
            },
            onDismiss = { quickSendPeer = null }
        )
    }

    if (pendingIncomingOffer != null) {
        IncomingOfferDialog(
            offer = pendingIncomingOffer,
            onAccept = { onAcceptOffer(pendingIncomingOffer.offerId) },
            onDecline = { onDeclineOffer(pendingIncomingOffer.offerId) }
        )
    }
}

@Composable
private fun IdentityChip(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xAA0A111D))
            .border(0.75.dp, Color(0x3329D9F2), RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = Color(0xFF8795AA), maxLines = 1)
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.labelLarge.copy(fontFamily = JetBrainsMono),
            color = Color(0xFFEDF4FF),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun NearbyPeerCard(peer: NearbyPeerRecord, onBlock: () -> Unit) {
    val og = OgTheme.colors
    val cs = MaterialTheme.colorScheme
    NeoCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(14.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background((if (peer.isOnline) og.success else og.mutedText).copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Filled.Devices,
                    contentDescription = null,
                    tint = if (peer.isOnline) og.success else og.mutedText
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = peer.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${peer.source.label} · ${peer.endpointHost ?: "LAN"}:${peer.port}",
                    style = MaterialTheme.typography.bodySmall,
                    color = og.mutedText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            StatusBadge(
                label = if (peer.isOnline) "ONLINE" else "OFFLINE",
                tone = if (peer.isOnline) StatusTone.SUCCESS else StatusTone.NEUTRAL
            )
            IconButton(onClick = onBlock) {
                Icon(
                    imageVector = Icons.Filled.Block,
                    contentDescription = "Block peer",
                    tint = og.error,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

internal fun copyToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}
