package com.example.ui.screens

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.bridge.WebReceiverSession
import com.example.core.continuity.ClipboardSyncPacket
import com.example.core.continuity.MediaHandoffPayload
import com.example.core.edgedrop.EdgeDropDirection
import com.example.core.edgedrop.EdgeDropSessionState
import com.example.core.edgedrop.EdgeZone
import com.example.core.transport.OspTransportMode
import com.example.core.transport.QrTurboPayload
import com.example.core.online.OnlineCatalog
import com.example.core.online.OnlineInvite
import com.example.core.online.OnlineServerState
import com.example.core.online.OnlineSnapshot
import com.example.core.transport.RelayStatusSnapshot
import com.example.data.local.OgPreferences
import com.example.data.local.SharingRoomEntity
import com.example.data.local.TrustedDeviceEntity
import com.example.ui.components.IslandKind
import com.example.ui.components.NeoCard
import com.example.ui.components.NeoInsetPanel
import com.example.ui.components.OgEmptyStateCard
import com.example.ui.components.OgPrimaryButton
import com.example.ui.components.OgSectionHeader
import com.example.ui.components.OgStatusIsland
import com.example.ui.components.QrCodeView
import com.example.ui.components.StatusBadge
import com.example.ui.components.StatusTone
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.OgTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SharingScreen(
    prefs: OgPreferences,
    rooms: List<SharingRoomEntity>,
    trustedDevices: List<TrustedDeviceEntity>,
    transportMode: OspTransportMode,
    allowRelayFallback: Boolean,
    relayStatus: RelayStatusSnapshot,
    activeQrTurbo: QrTurboPayload?,
    signalingValidationNote: String?,
    onSetTransportMode: (OspTransportMode) -> Unit,
    onSetAllowRelayFallback: (Boolean) -> Unit,
    onCreateQrTurbo: () -> Unit,
    onDismissQrTurbo: () -> Unit,
    onValidateSignalingUrl: (String) -> Unit,
    edgeDropZone: EdgeZone,
    edgeDropDirection: EdgeDropDirection,
    edgeDropSession: EdgeDropSessionState?,
    onSelectEdgeDropZone: (EdgeZone) -> Unit,
    onSelectEdgeDropDirection: (EdgeDropDirection) -> Unit,
    activeWebSession: WebReceiverSession?,
    onCreateWebSession: () -> Unit,
    onDismissWebSession: () -> Unit,
    universalClipboardEnabled: Boolean,
    stagedClipboard: ClipboardSyncPacket?,
    stagedHandoff: MediaHandoffPayload?,
    onToggleUniversalClipboard: (Boolean) -> Unit,
    onStageClipboardText: (String) -> Unit,
    onClearClipboardPacket: () -> Unit,
    onStageMediaHandoff: (String, String, Long) -> Unit,
    onClearMediaHandoff: () -> Unit,
    onlineModeState: OnlineModeUiState,
    onToggleOnlineMode: (Boolean) -> Unit,
    onValidateOnlineSignalingUrl: (String) -> Unit,
    onValidateOnlineRelayUrl: (String) -> Unit,
    onCheckOnlineBackendStatus: () -> Unit,
    onlineSession: OnlineSnapshot,
    onlineInvite: OnlineInvite?,
    onlineCatalogs: Map<String, OnlineCatalog>,
    onlineActions: OnlineSessionActions,
    onCreateRoom: () -> Unit,
    onDeleteRoom: (String) -> Unit,
    onToggleApproval: (Boolean) -> Unit,
    onCopyNotice: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val og = OgTheme.colors
    val cs = MaterialTheme.colorScheme
    var qrRoom by remember { mutableStateOf<SharingRoomEntity?>(null) }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("sharing_list"),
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
                        text = stringResource(R.string.sharing_title),
                        style = MaterialTheme.typography.headlineLarge,
                        color = cs.onBackground
                    )
                    Text(
                        text = stringResource(R.string.sharing_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = og.mutedText
                    )
                }
                StatusBadge(
                    label = "${rooms.size} ROOMS",
                    tone = if (rooms.isNotEmpty()) StatusTone.WARNING else StatusTone.NEUTRAL
                )
            }
        }

        // Dynamic/Floating Sharing Island (restricted glass surface #3)
        item {
            OgStatusIsland(
                kind = IslandKind.SHARING,
                title = if (rooms.isEmpty()) "Sharing Island" else "Room ${rooms.first().roomCode} Active",
                subtitle = if (prefs.requireApproval) {
                    "Explicit receiver approval enabled"
                } else {
                    "Auto-accept policy set (trusted devices only)"
                },
                isActive = rooms.isNotEmpty(),
                floatingMode = prefs.floatingIslands,
                detailLine = "Rooms: ${rooms.size} · Trusted devices: ${trustedDevices.count { !it.isRevoked }}",
                onClick = {}
            )
        }

        // Create Room Card
        item {
            NeoCard(elevated = true, modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Group Sharing Rooms",
                            style = MaterialTheme.typography.titleMedium,
                            color = cs.onSurface
                        )
                        Text(
                            text = "Generates a short-lived OSP v1 invite code and scannable QR token using SecureRandom.",
                            style = MaterialTheme.typography.bodySmall,
                            color = og.mutedText
                        )
                    }
                }
                Spacer(modifier = Modifier.height(14.dp))
                OgPrimaryButton(
                    text = stringResource(R.string.sharing_create_room),
                    icon = Icons.Filled.Add,
                    onClick = onCreateRoom,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("sharing_create_room_btn")
                )
            }
        }

        // Incoming Approval Gate
        item {
            NeoCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(14.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(og.inset),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Security,
                            contentDescription = null,
                            tint = og.success,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Require Receiver Approval",
                            style = MaterialTheme.typography.titleMedium,
                            color = cs.onSurface
                        )
                        Text(
                            text = "Prompt explicitly before accepting incoming items or room joins",
                            style = MaterialTheme.typography.bodySmall,
                            color = og.mutedText
                        )
                    }
                    Switch(
                        checked = prefs.requireApproval,
                        onCheckedChange = onToggleApproval,
                        modifier = Modifier.testTag("sharing_approval_switch")
                    )
                }
            }
        }

        item {
            OgSectionHeader(
                title = "Active Invitations",
                badge = if (rooms.isNotEmpty()) "OSP V1" else "EMPTY",
                badgeTone = if (rooms.isNotEmpty()) StatusTone.INFO else StatusTone.NEUTRAL
            )
        }

        if (rooms.isEmpty()) {
            item {
                OgEmptyStateCard(
                    icon = Icons.Filled.Groups,
                    title = stringResource(R.string.sharing_empty_rooms),
                    body = stringResource(R.string.sharing_empty_rooms_body)
                )
            }
        } else {
            items(rooms, key = { it.sessionId }) { room ->
                RoomCard(
                    room = room,
                    onShowQr = { qrRoom = room },
                    onDelete = { onDeleteRoom(room.sessionId) },
                    onCopyNotice = onCopyNotice
                )
            }
        }

        // M6 Transport, Signaling & QR Turbo
        item {
            TransportSection(
                mode = transportMode,
                allowRelayFallback = allowRelayFallback,
                relayStatus = relayStatus,
                activeQrTurbo = activeQrTurbo,
                signalingValidationNote = signalingValidationNote,
                onSetTransportMode = onSetTransportMode,
                onSetAllowRelayFallback = onSetAllowRelayFallback,
                onCreateQrTurbo = onCreateQrTurbo,
                onDismissQrTurbo = onDismissQrTurbo,
                onValidateSignalingUrl = onValidateSignalingUrl,
                onCopyNotice = onCopyNotice
            )
        }

        // M9 EdgeDrop Spatial Phone-to-Computer Bridge
        item {
            EdgeDropSection(
                selectedZone = edgeDropZone,
                selectedDirection = edgeDropDirection,
                activeSession = edgeDropSession,
                onSelectZone = onSelectEdgeDropZone,
                onSelectDirection = onSelectEdgeDropDirection
            )
        }

        // M10 Desktop & Browser Bridge
        item {
            DesktopBridgeSection(
                activeWebSession = activeWebSession,
                onCreateWebSession = onCreateWebSession,
                onDismissWebSession = onDismissWebSession,
                onCopyNotice = onCopyNotice
            )
        }

        // M11 Group Roles & Device Continuity
        item {
            ContinuitySection(
                activeRoomCount = rooms.size,
                universalClipboardEnabled = universalClipboardEnabled,
                stagedClipboard = stagedClipboard,
                stagedHandoff = stagedHandoff,
                onToggleUniversalClipboard = onToggleUniversalClipboard,
                onStageClipboardText = onStageClipboardText,
                onClearClipboardPacket = onClearClipboardPacket,
                onStageMediaHandoff = onStageMediaHandoff,
                onClearMediaHandoff = onClearMediaHandoff,
                onCopyNotice = onCopyNotice
            )
        }

        // Online P2P & Cloud Relay UI/UX (offline-first; connects only when enabled)
        item {
            OnlineModeSection(
                state = onlineModeState,
                onToggleOnlineMode = onToggleOnlineMode,
                onValidateSignalingUrl = onValidateOnlineSignalingUrl,
                onValidateRelayUrl = onValidateOnlineRelayUrl,
                onCheckBackendStatus = onCheckOnlineBackendStatus
            )
        }

        if (onlineInvite != null || (onlineModeState.onlineModeEnabled && onlineSession.server == OnlineServerState.ONLINE) || onlineSession.session != null) {
            item {
                OnlineSessionSection(
                    state = onlineSession,
                    invite = onlineInvite,
                    onlineReady = onlineSession.server == OnlineServerState.ONLINE,
                    catalogs = onlineCatalogs,
                    actions = onlineActions,
                    onCopyNotice = onCopyNotice
                )
            }
        }
    }

    if (qrRoom != null) {
        val room = qrRoom!!
        val context = LocalContext.current
        AlertDialog(
            onDismissRequest = { qrRoom = null },
            containerColor = cs.surface,
            title = {
                Text(text = "Room ${room.roomCode}", color = cs.onSurface)
            },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    QrCodeView(payload = room.inviteUri, size = 200.dp)
                    StatusBadge(
                        label = if (room.approvalRequired) "APPROVAL REQUIRED" else "TRUSTED AUTO",
                        tone = StatusTone.INFO
                    )
                    TextButton(
                        onClick = {
                            copyToClipboard(context, "OG Share Room Invite", room.inviteUri)
                            onCopyNotice("Room invite URI copied")
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.size(6.dp))
                        Text("Copy Invite URI")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { qrRoom = null }) {
                    Text(stringResource(R.string.action_close))
                }
            }
        )
    }
}

@Composable
private fun RoomCard(
    room: SharingRoomEntity,
    onShowQr: () -> Unit,
    onDelete: () -> Unit,
    onCopyNotice: (String) -> Unit
) {
    val og = OgTheme.colors
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val expired = System.currentTimeMillis() > room.expiresAtMs
    val timeLabel = remember(room.expiresAtMs) {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(room.expiresAtMs))
    }

    NeoCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(14.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = room.roomCode,
                    style = MaterialTheme.typography.headlineMedium.copy(
                        fontFamily = JetBrainsMono,
                        fontWeight = FontWeight.Bold
                    ),
                    color = if (expired) og.mutedText else og.cyan
                )
                Text(
                    text = "Host: ${room.hostDisplayName} · Expires $timeLabel",
                    style = MaterialTheme.typography.bodySmall,
                    color = og.mutedText
                )
            }
            IconButton(onClick = onShowQr) {
                Icon(
                    imageVector = Icons.Filled.QrCode2,
                    contentDescription = "Show room QR code",
                    tint = cs.onSurface
                )
            }
            IconButton(
                onClick = {
                    copyToClipboard(context, "OG Share Room Code", room.inviteUri)
                    onCopyNotice("Room invite copied")
                }
            ) {
                Icon(
                    imageVector = Icons.Filled.ContentCopy,
                    contentDescription = stringResource(R.string.action_copy),
                    tint = cs.onSurface
                )
            }
            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Filled.DeleteOutline,
                    contentDescription = stringResource(R.string.action_delete),
                    tint = og.error
                )
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        NeoInsetPanel(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = if (expired) "EXPIRED" else "WAITING FOR PEERS",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (expired) og.error else og.warning
                )
                StatusBadge(
                    label = if (room.approvalRequired) "APPROVAL GATE" else "TRUSTED",
                    tone = StatusTone.INFO
                )
            }
        }
    }
}
