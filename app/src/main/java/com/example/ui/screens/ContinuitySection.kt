package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shield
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.core.continuity.ClipboardSyncPacket
import com.example.core.continuity.MediaHandoffPayload
import com.example.core.continuity.ParticipantRole
import com.example.ui.components.NeoCard
import com.example.ui.components.NeoInsetPanel
import com.example.ui.components.OgPrimaryButton
import com.example.ui.components.OgSectionHeader
import com.example.ui.components.StatusBadge
import com.example.ui.components.StatusTone
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.OgTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ContinuitySection(
    activeRoomCount: Int,
    universalClipboardEnabled: Boolean,
    stagedClipboard: ClipboardSyncPacket?,
    stagedHandoff: MediaHandoffPayload?,
    onToggleUniversalClipboard: (Boolean) -> Unit,
    onStageClipboardText: (String) -> Unit,
    onClearClipboardPacket: () -> Unit,
    onStageMediaHandoff: (title: String, uri: String, positionSeconds: Long) -> Unit,
    onClearMediaHandoff: () -> Unit,
    onCopyNotice: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val og = OgTheme.colors
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current

    var revealSensitive by remember(stagedClipboard?.packetId) { mutableStateOf(false) }
    var handoffTitle by remember { mutableStateOf("") }
    var handoffUri by remember { mutableStateOf("") }
    var handoffPosText by remember { mutableStateOf("0") }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("continuity_section"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        OgSectionHeader(
            title = "Group Roles & Continuity",
            badge = "M11 CORE",
            badgeTone = StatusTone.INFO
        )

        // Multi-recipient RBAC summary
        NeoCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Groups,
                    contentDescription = null,
                    tint = og.cyan
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Participant Roles ($activeRoomCount active room${if (activeRoomCount == 1) "" else "s"})",
                        style = MaterialTheme.typography.titleSmall,
                        color = cs.onSurface
                    )
                    Text(
                        text = "Verified members appear only after joining with an unexpired invite code",
                        style = MaterialTheme.typography.bodySmall,
                        color = og.mutedText
                    )
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ParticipantRole.entries.forEach { role ->
                    NeoInsetPanel(
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = role.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = cs.onSurface
                                )
                                Text(
                                    text = role.summary,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = og.mutedText
                                )
                            }
                            StatusBadge(
                                label = if (role.canBroadcast) "SEND+RECV" else "RECV ONLY",
                                tone = if (role.canManageMembers) StatusTone.INFO else StatusTone.NEUTRAL
                            )
                        }
                    }
                }
            }
        }

        // Opt-In Universal Clipboard
        NeoCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Shield,
                    contentDescription = null,
                    tint = if (universalClipboardEnabled) og.success else og.mutedText
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Universal Clipboard (Opt-In)",
                        style = MaterialTheme.typography.titleSmall,
                        color = cs.onSurface
                    )
                    Text(
                        text = "No background reading · 16 KB cap · auto-expires in 3 min",
                        style = MaterialTheme.typography.bodySmall,
                        color = og.mutedText
                    )
                }
                Switch(
                    checked = universalClipboardEnabled,
                    onCheckedChange = onToggleUniversalClipboard,
                    modifier = Modifier.testTag("continuity_clipboard_switch")
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            OgPrimaryButton(
                text = "Stage Current Clipboard",
                icon = Icons.Filled.ContentPaste,
                enabled = universalClipboardEnabled,
                onClick = {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    if (cm == null) {
                        onCopyNotice("Clipboard unavailable on this profile")
                        return@OgPrimaryButton
                    }
                    val text = cm.primaryClip?.takeIf { it.itemCount > 0 }
                        ?.getItemAt(0)
                        ?.coerceToText(context)
                        ?.toString()
                        .orEmpty()
                    onStageClipboardText(text)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("continuity_stage_clipboard_btn")
            )

            if (stagedClipboard != null) {
                val expires = remember(stagedClipboard.expiresAtEpochSec) {
                    SimpleDateFormat("HH:mm", Locale.getDefault())
                        .format(Date(stagedClipboard.expiresAtEpochSec * 1000L))
                }
                Spacer(modifier = Modifier.height(10.dp))
                NeoInsetPanel(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(10.dp)) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            StatusBadge(
                                label = if (stagedClipboard.isSensitiveMasked) {
                                    "SENSITIVE · EXP $expires"
                                } else {
                                    "READY · EXP $expires"
                                },
                                tone = if (stagedClipboard.isSensitiveMasked) StatusTone.WARNING else StatusTone.SUCCESS
                            )
                            IconButton(onClick = onClearClipboardPacket) {
                                Icon(
                                    imageVector = Icons.Filled.DeleteOutline,
                                    contentDescription = "Clear staged clipboard",
                                    tint = og.error
                                )
                            }
                        }
                        Text(
                            text = if (stagedClipboard.isSensitiveMasked && !revealSensitive) {
                                stagedClipboard.previewText()
                            } else {
                                stagedClipboard.textPayload.take(140)
                            },
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMono),
                            color = cs.onSurface
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (stagedClipboard.isSensitiveMasked) {
                                TextButton(onClick = { revealSensitive = !revealSensitive }) {
                                    Text(if (revealSensitive) "Hide" else "Reveal")
                                }
                            }
                            TextButton(
                                onClick = {
                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    if (cm != null) {
                                        cm.setPrimaryClip(
                                            ClipData.newPlainText("OG Share Clipboard", stagedClipboard.textPayload)
                                        )
                                        onCopyNotice("Copied staged clipboard packet")
                                    } else {
                                        onCopyNotice("Clipboard unavailable on this profile")
                                    }
                                }
                            ) {
                                Text("Copy Back")
                            }
                        }
                    }
                }
            }
        }

        // Media Handoff Pointer
        NeoCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.PlayArrow,
                    contentDescription = null,
                    tint = og.cyan
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Media Handoff",
                        style = MaterialTheme.typography.titleSmall,
                        color = cs.onSurface
                    )
                    Text(
                        text = "Prepare a resume pointer (https/http/content only; unsafe schemes blocked)",
                        style = MaterialTheme.typography.bodySmall,
                        color = og.mutedText
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            OutlinedTextField(
                value = handoffTitle,
                onValueChange = { handoffTitle = it },
                label = { Text("Media title") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("handoff_title_input")
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = handoffUri,
                    onValueChange = { handoffUri = it },
                    label = { Text("URL or content URI") },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("handoff_uri_input")
                )
                OutlinedTextField(
                    value = handoffPosText,
                    onValueChange = { handoffPosText = it.filter(Char::isDigit).take(6) },
                    label = { Text("Sec") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.width(88.dp)
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            OgPrimaryButton(
                text = "Prepare Media Handoff",
                icon = Icons.Filled.PlayArrow,
                onClick = {
                    val pos = handoffPosText.toLongOrNull() ?: 0L
                    onStageMediaHandoff(handoffTitle, handoffUri, pos)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("handoff_prepare_btn")
            )

            if (stagedHandoff != null) {
                Spacer(modifier = Modifier.height(10.dp))
                NeoInsetPanel(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${stagedHandoff.mediaTitle} · ${stagedHandoff.formattedPosition()}",
                                style = MaterialTheme.typography.labelMedium,
                                color = cs.onSurface
                            )
                            Text(
                                text = stagedHandoff.targetUri,
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMono),
                                color = og.cyan
                            )
                        }
                        IconButton(onClick = onClearMediaHandoff) {
                            Icon(
                                imageVector = Icons.Filled.DeleteOutline,
                                contentDescription = "Clear media handoff",
                                tint = og.error
                            )
                        }
                    }
                }
            }
        }
    }
}
