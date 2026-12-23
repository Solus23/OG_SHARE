package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.core.transport.OspTransportMode
import com.example.core.transport.QrTurboPayload
import com.example.core.transport.QrTurboSessionManager
import com.example.core.transport.RelayStatusSnapshot
import com.example.ui.components.NeoCard
import com.example.ui.components.NeoInsetPanel
import com.example.ui.components.OgPrimaryButton
import com.example.ui.components.OgSecondaryButton
import com.example.ui.components.OgSectionHeader
import com.example.ui.components.QrCodeView
import com.example.ui.components.StatusBadge
import com.example.ui.components.StatusTone
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.OgTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun TransportSection(
    mode: OspTransportMode,
    allowRelayFallback: Boolean,
    relayStatus: RelayStatusSnapshot,
    activeQrTurbo: QrTurboPayload?,
    signalingValidationNote: String?,
    onSetTransportMode: (OspTransportMode) -> Unit,
    onSetAllowRelayFallback: (Boolean) -> Unit,
    onCreateQrTurbo: () -> Unit,
    onDismissQrTurbo: () -> Unit,
    onValidateSignalingUrl: (String) -> Unit,
    onCopyNotice: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val og = OgTheme.colors
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    var showSignalingDialog by remember { mutableStateOf(false) }
    var signalingDraft by remember { mutableStateOf("wss://signal.example.org/osp") }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        OgSectionHeader(
            title = "Transport & Signaling",
            badge = "M6 CORE",
            badgeTone = StatusTone.INFO
        )

        NeoCard(modifier = Modifier.fillMaxWidth().testTag("transport_mode_card")) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Filled.Speed,
                    contentDescription = null,
                    tint = og.cyan
                )
                Text(
                    text = "Preferred Transport Mode",
                    style = MaterialTheme.typography.titleSmall,
                    color = cs.onSurface
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OspTransportMode.entries.forEach { entry ->
                    val selected = entry == mode
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (selected) cs.primary else og.inset)
                            .border(
                                1.dp,
                                if (selected) og.cyan.copy(alpha = 0.6f) else cs.outlineVariant,
                                RoundedCornerShape(14.dp)
                            )
                            .clickable { onSetTransportMode(entry) }
                            .testTag("transport_mode_${entry.name.lowercase()}"),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = entry.label,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (selected) cs.onPrimary else cs.onSurface
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = mode.description,
                style = MaterialTheme.typography.bodySmall,
                color = og.mutedText
            )
            Spacer(modifier = Modifier.height(10.dp))
            NeoInsetPanel(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(10.dp)) {
                TransportStatusRow("TCP + TLS 1.3", "READY · LAN", StatusTone.SUCCESS)
                Spacer(modifier = Modifier.height(6.dp))
                TransportStatusRow("QUIC (UDP/TLS 1.3)", "PLANNED · NATIVE LIB", StatusTone.NEUTRAL)
                Spacer(modifier = Modifier.height(6.dp))
                TransportStatusRow("WebRTC DataChannel", "PLANNED · M10", StatusTone.NEUTRAL)
                Spacer(modifier = Modifier.height(6.dp))
                TransportStatusRow(
                    "Encrypted Relay",
                    if (relayStatus.serverConfigured) "CONFIGURED" else "NOT DEPLOYED",
                    if (relayStatus.serverConfigured) StatusTone.INFO else StatusTone.WARNING
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        text = "Allow Encrypted Relay Fallback",
                        style = MaterialTheme.typography.labelLarge,
                        color = cs.onSurface
                    )
                    Text(
                        text = if (allowRelayFallback) {
                            "Will disclose 'Via Encrypted Relay' before transfer"
                        } else {
                            "Direct encrypted LAN / P2P only"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = og.mutedText
                    )
                }
                Switch(
                    checked = allowRelayFallback,
                    onCheckedChange = onSetAllowRelayFallback,
                    modifier = Modifier.testTag("transport_relay_switch")
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Filled.CloudOff,
                    contentDescription = null,
                    tint = og.mutedText,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = relayStatus.note,
                    style = MaterialTheme.typography.bodySmall,
                    color = og.mutedText
                )
            }
        }

        // QR Turbo Instant Session + Signaling URL Check
        NeoCard(modifier = Modifier.fillMaxWidth().testTag("qr_turbo_card")) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Filled.Hub,
                    contentDescription = null,
                    tint = og.cyan
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "QR Turbo & Signaling",
                        style = MaterialTheme.typography.titleSmall,
                        color = cs.onSurface
                    )
                    Text(
                        text = "Short-lived session URI (zero permanent secrets) · Dedicated WSS signaling only",
                        style = MaterialTheme.typography.bodySmall,
                        color = og.mutedText
                    )
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OgPrimaryButton(
                    text = "QR Turbo",
                    icon = Icons.Filled.QrCode2,
                    onClick = onCreateQrTurbo,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("qr_turbo_create_btn")
                )
                OgSecondaryButton(
                    text = "Check WSS",
                    icon = Icons.Filled.Hub,
                    onClick = { showSignalingDialog = true },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("signaling_validate_btn")
                )
            }
            if (!signalingValidationNote.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(10.dp))
                NeoInsetPanel(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(10.dp)) {
                    Text(
                        text = signalingValidationNote,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMono),
                        color = if (signalingValidationNote.startsWith("VALID")) og.success else og.warning
                    )
                }
            }
        }
    }

    if (activeQrTurbo != null) {
        val uri = remember(activeQrTurbo) { QrTurboSessionManager.buildUri(activeQrTurbo) }
        val expiresLabel = remember(activeQrTurbo.expiresAtEpochSec) {
            SimpleDateFormat("HH:mm", Locale.getDefault())
                .format(Date(activeQrTurbo.expiresAtEpochSec * 1000L))
        }
        AlertDialog(
            onDismissRequest = onDismissQrTurbo,
            containerColor = cs.surface,
            title = { Text("QR Turbo · ${activeQrTurbo.roomCode}", color = cs.onSurface) },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    QrCodeView(payload = uri, size = 200.dp)
                    StatusBadge(
                        label = "EXPIRES $expiresLabel · NO SECRETS",
                        tone = StatusTone.INFO
                    )
                    Text(
                        text = "FP ${activeQrTurbo.pubKeyFingerprintPrefix} · ${activeQrTurbo.endpointHint ?: "Signaling hint"}",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMono),
                        color = og.mutedText
                    )
                    TextButton(
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            if (cm != null) {
                                cm.setPrimaryClip(ClipData.newPlainText("OG Share QR Turbo", uri))
                                onCopyNotice("QR Turbo URI copied")
                            } else {
                                onCopyNotice("Clipboard unavailable on this profile")
                            }
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.size(6.dp))
                        Text("Copy Session URI")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = onDismissQrTurbo) {
                    Text("Close")
                }
            }
        )
    }

    if (showSignalingDialog) {
        AlertDialog(
            onDismissRequest = { showSignalingDialog = false },
            containerColor = cs.surface,
            title = { Text("Validate Signaling Endpoint", color = cs.onSurface) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Verifies WSS encryption and enforces separation from Vercel/private metadata hosts.",
                        style = MaterialTheme.typography.bodySmall,
                        color = og.mutedText
                    )
                    OutlinedTextField(
                        value = signalingDraft,
                        onValueChange = { signalingDraft = it },
                        label = { Text("Signaling URL (wss://...)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onValidateSignalingUrl(signalingDraft)
                        showSignalingDialog = false
                    }
                ) {
                    Text("Validate")
                }
            },
            dismissButton = {
                TextButton(onClick = { showSignalingDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun TransportStatusRow(label: String, status: String, tone: StatusTone) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface
        )
        StatusBadge(label = status, tone = tone)
    }
}
