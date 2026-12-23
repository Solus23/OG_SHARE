package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.telemetry.TransferTelemetry
import com.example.data.local.OgPreferences
import com.example.data.local.TransferManifestEntity
import com.example.ui.components.IslandKind
import com.example.ui.components.NeoCard
import com.example.ui.components.NeoInsetPanel
import com.example.ui.components.OgEmptyStateCard
import com.example.ui.components.OgPrimaryButton
import com.example.ui.components.OgSectionHeader
import com.example.ui.components.OgStatusIsland
import com.example.ui.components.StatusBadge
import com.example.ui.components.StatusTone
import com.example.ui.components.formatBytes
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.OgTheme

@Composable
fun TransfersScreen(
    prefs: OgPreferences,
    telemetry: TransferTelemetry,
    manifests: List<TransferManifestEntity>,
    isPlanning: Boolean,
    onPlanFile: (Uri) -> Unit,
    onDeleteManifest: (String) -> Unit,
    onCopyText: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val og = OgTheme.colors
    val cs = MaterialTheme.colorScheme
    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) onPlanFile(uri)
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("transfers_list"),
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
                        text = stringResource(R.string.transfers_title),
                        style = MaterialTheme.typography.headlineLarge,
                        color = cs.onBackground
                    )
                    Text(
                        text = stringResource(R.string.transfers_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = og.mutedText
                    )
                }
                StatusBadge(
                    label = if (isPlanning) "HASHING" else "${manifests.size} LOGS",
                    tone = if (isPlanning) StatusTone.SUCCESS else StatusTone.INFO
                )
            }
        }

        // Dynamic/Floating Transfer Island (restricted glass surface #2)
        item {
            val progress = telemetry.progressFraction.takeIf { telemetry.totalBytes > 0L }
            OgStatusIsland(
                kind = IslandKind.TRANSFER,
                title = if (isPlanning) "Computing SHA-256 & Chunks…" else "Transfer Island",
                subtitle = if (manifests.isEmpty()) {
                    "Streams: ${telemetry.activeStreams} active · ETA: ${telemetry.estimatedRemainingMs?.let { "${it / 1000}s" } ?: "Unavailable"}"
                } else {
                    "Latest: ${manifests.first().fileName} (${manifests.first().chunkCount} chunks) · ${telemetry.activeStreams} active"
                },
                isActive = isPlanning || telemetry.activeStreams > 0,
                floatingMode = prefs.floatingIslands,
                detailLine = "Transport: ${telemetry.transportType.label} · Chunk: ${formatBytes(prefs.chunkSizeBytes)} · Policy max: ${prefs.maxHyperFlowStreams} streams",
                progressFraction = progress,
                expandedContent = {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        StatusBadge(
                            label = "${telemetry.activeStreams}/${prefs.maxHyperFlowStreams} STREAMS",
                            tone = if (telemetry.activeStreams > 0) StatusTone.SUCCESS else StatusTone.NEUTRAL
                        )
                        StatusBadge(
                            label = if (isPlanning) "HASHING" else "HYPERVERIFY",
                            tone = StatusTone.INFO
                        )
                    }
                },
                onClick = {}
            )
        }

        // Live Transfer Intelligence (Compact / Detailed / Advanced — zero simulated speeds)
        item {
            LiveTelemetryPanel(telemetry = telemetry)
        }

        // Primary working M1 engine action
        item {
            NeoCard(elevated = true, modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "HyperSplit Manifest Planner & Verifier",
                    style = MaterialTheme.typography.titleMedium,
                    color = cs.onSurface
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.transfers_engine_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = og.mutedText
                )
                Spacer(modifier = Modifier.height(14.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    OgPrimaryButton(
                        text = if (isPlanning) "Inspecting…" else stringResource(R.string.transfers_inspect_file),
                        icon = Icons.Filled.FileOpen,
                        enabled = !isPlanning,
                        onClick = { filePicker.launch(arrayOf("*/*")) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("transfers_plan_file_btn")
                    )
                    if (isPlanning) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(24.dp),
                            strokeWidth = 2.5.dp,
                            color = og.cyan
                        )
                    }
                }
            }
        }

        // Engine Subsystem Status Matrix
        item {
            OgSectionHeader(title = "Engine Architecture", badge = "M7 CORE ACTIVE", badgeTone = StatusTone.SUCCESS)
        }

        item {
            NeoCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(14.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    EngineRow("HyperSplit", "256KB–8MB chunks · 50/100 part presets", "ACTIVE", StatusTone.SUCCESS)
                    EngineRow("HyperVerify", "Streaming SHA-256 commit gate", "ACTIVE", StatusTone.SUCCESS)
                    EngineRow("HyperFlow", "1–16 concurrent stream scheduler", "ACTIVE", StatusTone.SUCCESS)
                    EngineRow("HyperResume", "Atomic resume state persistence", "ACTIVE", StatusTone.SUCCESS)
                    EngineRow("HyperMerge", "Preflight + offset merge + cleanup", "ACTIVE", StatusTone.SUCCESS)
                }
            }
        }

        // Active Queue empty state (no fake transfers!)
        item {
            OgSectionHeader(title = "Active Queue", badge = "0 ACTIVE", badgeTone = StatusTone.NEUTRAL)
        }

        item {
            OgEmptyStateCard(
                icon = Icons.Filled.SwapVert,
                title = stringResource(R.string.transfers_empty_active),
                body = stringResource(R.string.transfers_empty_active_body)
            )
        }

        // Real Manifest History
        item {
            OgSectionHeader(
                title = stringResource(R.string.transfers_history_title),
                badge = "${manifests.size}",
                badgeTone = if (manifests.isNotEmpty()) StatusTone.SUCCESS else StatusTone.NEUTRAL
            )
        }

        if (manifests.isEmpty()) {
            item {
                NeoInsetPanel(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = stringResource(R.string.transfers_history_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = og.mutedText
                    )
                }
            }
        } else {
            items(manifests, key = { it.transferId }) { manifest ->
                ManifestHistoryCard(
                    manifest = manifest,
                    onDelete = { onDeleteManifest(manifest.transferId) },
                    onCopyJson = {
                        onCopyText(manifest.manifestJson)
                    }
                )
            }
        }
    }
}

@Composable
private fun EngineRow(name: String, description: String, badge: String, tone: StatusTone) {
    val cs = MaterialTheme.colorScheme
    val og = OgTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = name, style = MaterialTheme.typography.labelLarge, color = cs.onSurface)
            Text(text = description, style = MaterialTheme.typography.bodySmall, color = og.mutedText)
        }
        StatusBadge(label = badge, tone = tone)
    }
}

@Composable
private fun ManifestHistoryCard(
    manifest: TransferManifestEntity,
    onDelete: () -> Unit,
    onCopyJson: () -> Unit
) {
    val og = OgTheme.colors
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    var showJson by remember { mutableStateOf(false) }

    NeoCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(14.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.VerifiedUser,
                contentDescription = null,
                tint = og.success,
                modifier = Modifier.size(22.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = manifest.fileName,
                    style = MaterialTheme.typography.titleMedium,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${formatBytes(manifest.totalSizeBytes)} · ${manifest.chunkCount} chunks · ${formatBytes(manifest.chunkSizeBytes)}/part",
                    style = MaterialTheme.typography.bodySmall,
                    color = og.mutedText
                )
            }
            IconButton(onClick = { showJson = !showJson }) {
                Icon(
                    imageVector = Icons.Filled.Code,
                    contentDescription = "Toggle OSP JSON manifest",
                    tint = og.cyan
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

        Spacer(modifier = Modifier.height(8.dp))
        NeoInsetPanel(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "SHA-256 · POLICY ${manifest.recommendedStreams} STREAMS",
                        style = MaterialTheme.typography.labelSmall,
                        color = og.mutedText
                    )
                    Text(
                        text = manifest.sha256Hex,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMono),
                        color = og.success,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = {
                        copyToClipboard(context, "OG Share OSP Manifest", manifest.manifestJson)
                        onCopyJson()
                    }
                ) {
                    Icon(
                        imageVector = Icons.Filled.ContentCopy,
                        contentDescription = stringResource(R.string.action_copy),
                        tint = cs.onSurface,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        AnimatedVisibility(visible = showJson) {
            NeoInsetPanel(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                contentPadding = PaddingValues(10.dp)
            ) {
                Text(
                    text = manifest.manifestJson.take(1800),
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMono),
                    color = og.cyan
                )
            }
        }
    }
}
