package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.SyncAlt
import androidx.compose.material3.Icon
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.ui.components.NeoCard
import com.example.ui.components.NeoInsetPanel
import com.example.ui.components.OgPrimaryButton
import com.example.ui.components.OgSectionHeader
import com.example.ui.components.StatusBadge
import com.example.ui.components.StatusTone
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.OgTheme

data class OnlineModeUiState(
    val onlineModeEnabled: Boolean = false,
    val signalingUrl: String = "",
    val relayUrl: String = "",
    val signalingNote: String? = null,
    val relayNote: String? = null,
    val connectionNote: String = "Offline-first mode active. No online server connected (ready for Arena.ai)."
)

/**
 * UI/UX surface for Online P2P, Signaling, and Zero-Knowledge Encrypted Relay.
 * Intentionally does NOT create, connect, or simulate any live online backend.
 * Real signaling/relay connectivity will be wired externally in Arena.ai.
 */
@Composable
fun OnlineModeSection(
    state: OnlineModeUiState,
    onToggleOnlineMode: (Boolean) -> Unit,
    onValidateSignalingUrl: (String) -> Unit,
    onValidateRelayUrl: (String) -> Unit,
    onCheckBackendStatus: () -> Unit,
    modifier: Modifier = Modifier
) {
    val og = OgTheme.colors
    val cs = MaterialTheme.colorScheme
    var signalingDraft by remember(state.signalingUrl) { mutableStateOf(state.signalingUrl) }
    var relayDraft by remember(state.relayUrl) { mutableStateOf(state.relayUrl) }

    val signalingValid = state.signalingNote?.startsWith("VALID") == true
    val relayValid = state.relayNote?.startsWith("VALID") == true

    val headerBadge = when {
        !state.onlineModeEnabled -> "OFFLINE ONLY"
        signalingValid && relayValid -> "UNCONNECTED · READY"
        else -> "AWAITING BACKEND"
    }
    val headerTone = when {
        !state.onlineModeEnabled -> StatusTone.NEUTRAL
        signalingValid && relayValid -> StatusTone.INFO
        else -> StatusTone.WARNING
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("online_mode_section"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        OgSectionHeader(
            title = "Online P2P & Cloud Relay",
            badge = headerBadge,
            badgeTone = headerTone
        )

        NeoCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = if (state.onlineModeEnabled) Icons.Filled.CloudQueue else Icons.Filled.CloudOff,
                        contentDescription = null,
                        tint = if (state.onlineModeEnabled) og.cyan else og.mutedText
                    )
                    Column {
                        Text(
                            text = "Enable Online Mode (UI Preview)",
                            style = MaterialTheme.typography.titleSmall,
                            color = cs.onSurface
                        )
                        Text(
                            text = "Offline LAN & TapConnect stay active without internet. Online signaling/relay connects via Arena.ai.",
                            style = MaterialTheme.typography.bodySmall,
                            color = og.mutedText
                        )
                    }
                }
                Switch(
                    checked = state.onlineModeEnabled,
                    onCheckedChange = onToggleOnlineMode,
                    modifier = Modifier.testTag("online_mode_switch")
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            NeoInsetPanel(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "BACKEND STATUS",
                            style = MaterialTheme.typography.labelSmall,
                            color = og.mutedText
                        )
                        Text(
                            text = state.connectionNote,
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurface
                        )
                    }
                    StatusBadge(
                        label = "NO SERVER",
                        tone = StatusTone.WARNING
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            OutlinedTextField(
                value = signalingDraft,
                onValueChange = { signalingDraft = it },
                label = { Text("Signaling Server (wss://)") },
                placeholder = { Text("wss://signal.example.org/osp") },
                singleLine = true,
                enabled = state.onlineModeEnabled,
                trailingIcon = {
                    TextButton(
                        onClick = { onValidateSignalingUrl(signalingDraft) },
                        enabled = state.onlineModeEnabled,
                        modifier = Modifier
                            .widthIn(min = 48.dp)
                            .testTag("online_validate_signaling_btn")
                    ) {
                        Text("Check")
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("online_signaling_input")
            )
            state.signalingNote?.let { note ->
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = note,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMono),
                    color = if (signalingValid) og.success else og.warning
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            OutlinedTextField(
                value = relayDraft,
                onValueChange = { relayDraft = it },
                label = { Text("Encrypted Relay Server (wss://)") },
                placeholder = { Text("wss://relay.example.org/osp") },
                singleLine = true,
                enabled = state.onlineModeEnabled,
                trailingIcon = {
                    TextButton(
                        onClick = { onValidateRelayUrl(relayDraft) },
                        enabled = state.onlineModeEnabled,
                        modifier = Modifier
                            .widthIn(min = 48.dp)
                            .testTag("online_validate_relay_btn")
                    ) {
                        Text("Check")
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("online_relay_input")
            )
            state.relayNote?.let { note ->
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = note,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMono),
                    color = if (relayValid) og.success else og.warning
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            OgPrimaryButton(
                text = "Check Backend Status (Offline)",
                icon = Icons.Filled.SyncAlt,
                enabled = state.onlineModeEnabled,
                onClick = onCheckBackendStatus,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("online_check_backend_btn")
            )

            Spacer(modifier = Modifier.height(12.dp))

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OnlineCapabilityRow(
                    icon = Icons.Filled.Public,
                    title = "Cross-Network P2P (STUN/TURN)",
                    detail = "WebRTC / direct hole-punching negotiation UI ready",
                    badge = "AWAITING BACKEND"
                )
                OnlineCapabilityRow(
                    icon = Icons.Filled.Lock,
                    title = "Zero-Knowledge Encrypted Relay",
                    detail = "End-to-end AES-256-GCM ciphertext only; no plaintext visible to relay",
                    badge = "AWAITING BACKEND"
                )
                OnlineCapabilityRow(
                    icon = Icons.Filled.Hub,
                    title = "Remote Room Codes & Approval Gate",
                    detail = "Vercel hosts web downloads only — never signaling or file relay",
                    badge = "ARENA.AI SCOPE"
                )
            }
        }
    }
}

@Composable
private fun OnlineCapabilityRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    detail: String,
    badge: String
) {
    val og = OgTheme.colors
    val cs = MaterialTheme.colorScheme
    NeoInsetPanel(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = og.cyan
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurface
                )
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = og.mutedText
                )
            }
            StatusBadge(
                label = badge,
                tone = StatusTone.NEUTRAL
            )
        }
    }
}
