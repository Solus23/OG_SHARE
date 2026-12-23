package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.telemetry.ConnectionStatus
import com.example.core.telemetry.StreamStatus
import com.example.core.telemetry.TransferTelemetry
import com.example.ui.components.NeoCard
import com.example.ui.components.NeoInsetPanel
import com.example.ui.components.StatusBadge
import com.example.ui.components.StatusTone
import com.example.ui.components.formatBytes
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.OgTheme

enum class TelemetryViewMode(val label: String) {
    COMPACT("Compact"),
    DETAILED("Detailed"),
    ADVANCED("Advanced")
}

@Composable
fun LiveTelemetryPanel(
    telemetry: TransferTelemetry,
    modifier: Modifier = Modifier
) {
    val og = OgTheme.colors
    val cs = MaterialTheme.colorScheme
    var viewMode by remember { mutableStateOf(TelemetryViewMode.COMPACT) }

    val statusTone = when (telemetry.connectionStatus) {
        ConnectionStatus.DIRECT_CONNECTED, ConnectionStatus.COMPLETED -> StatusTone.SUCCESS
        ConnectionStatus.RELAY_CONNECTED, ConnectionStatus.RECONNECTING, ConnectionStatus.PAUSED -> StatusTone.WARNING
        ConnectionStatus.FAILED -> StatusTone.ERROR
        ConnectionStatus.NEGOTIATING, ConnectionStatus.VERIFYING -> StatusTone.INFO
        ConnectionStatus.IDLE -> StatusTone.NEUTRAL
    }

    NeoCard(modifier = modifier.fillMaxWidth().testTag("telemetry_panel")) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Live Transfer Intelligence",
                style = MaterialTheme.typography.titleMedium,
                color = cs.onSurface
            )
            StatusBadge(label = telemetry.connectionStatus.name, tone = statusTone)
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Compact / Detailed / Advanced mode switcher
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            TelemetryViewMode.entries.forEach { mode ->
                val selected = mode == viewMode
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (selected) cs.primary else og.inset)
                        .border(
                            1.dp,
                            if (selected) og.cyan.copy(alpha = 0.6f) else cs.outlineVariant,
                            RoundedCornerShape(12.dp)
                        )
                        .clickable { viewMode = mode }
                        .testTag("telemetry_mode_${mode.name.lowercase()}"),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = mode.label,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (selected) cs.onPrimary else cs.onSurface
                    )
                }
            }
        }

        if (telemetry.totalBytes > 0L) {
            Spacer(modifier = Modifier.height(10.dp))
            LinearProgressIndicator(
                progress = { telemetry.progressFraction },
                modifier = Modifier.fillMaxWidth().height(6.dp),
                color = og.cyan,
                trackColor = og.inset
            )
        }

        Spacer(modifier = Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            TelemetryMetricBox("SPEED", "${formatBytes(telemetry.currentSpeedBps.toLong())}/s", Modifier.weight(1f))
            TelemetryMetricBox(
                "STREAMS",
                "${telemetry.activeStreams} act / ${telemetry.idleStreams} idle",
                Modifier.weight(1f)
            )
            TelemetryMetricBox(
                "ETA",
                telemetry.estimatedRemainingMs?.let { "${it / 1000}s" } ?: "N/A",
                Modifier.weight(1f)
            )
        }

        AnimatedVisibility(visible = viewMode == TelemetryViewMode.DETAILED || viewMode == TelemetryViewMode.ADVANCED) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TelemetryMetricBox("AVG SPEED", "${formatBytes(telemetry.averageSpeedBps.toLong())}/s", Modifier.weight(1f))
                    TelemetryMetricBox("PEAK", "${formatBytes(telemetry.peakSpeedBps.toLong())}/s", Modifier.weight(1f))
                    TelemetryMetricBox("ELAPSED", "${telemetry.activeElapsedMs / 1000}s", Modifier.weight(1f))
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TelemetryMetricBox("DONE", formatBytes(telemetry.completedBytes), Modifier.weight(1f))
                    TelemetryMetricBox("LEFT", formatBytes(telemetry.remainingBytes), Modifier.weight(1f))
                    TelemetryMetricBox("FAILED", telemetry.failedStreams.toString(), Modifier.weight(1f))
                }
                Text(
                    text = "Transport: ${telemetry.transportType.label} · Honest live readout (zero simulated speeds)",
                    style = MaterialTheme.typography.bodySmall,
                    color = og.mutedText
                )
            }
        }

        AnimatedVisibility(visible = viewMode == TelemetryViewMode.ADVANCED) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = "Per-Stream Telemetry (${telemetry.streamDetails.size})",
                    style = MaterialTheme.typography.labelLarge,
                    color = cs.onSurface
                )
                if (telemetry.streamDetails.isEmpty()) {
                    NeoInsetPanel(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(10.dp)) {
                        Text(
                            text = "No active HyperFlow streams. Streams appear here only during real file transfers.",
                            style = MaterialTheme.typography.bodySmall,
                            color = og.mutedText
                        )
                    }
                } else {
                    telemetry.streamDetails.forEach { stream ->
                        val tone = when (stream.status) {
                            StreamStatus.COMPLETED, StreamStatus.ACTIVE -> StatusTone.SUCCESS
                            StreamStatus.RETRYING, StreamStatus.WAITING -> StatusTone.WARNING
                            StreamStatus.FAILED -> StatusTone.ERROR
                            StreamStatus.IDLE -> StatusTone.NEUTRAL
                        }
                        NeoInsetPanel(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "S${stream.streamId} · ${stream.chunkId} · ${formatBytes(stream.bytesTransferred)}/${formatBytes(stream.chunkSize)} · r:${stream.retryCount}",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMono),
                                    color = cs.onSurface,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                StatusBadge(label = stream.status.name, tone = tone)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TelemetryMetricBox(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    val og = OgTheme.colors
    val cs = MaterialTheme.colorScheme
    NeoInsetPanel(modifier = modifier, contentPadding = PaddingValues(10.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = og.mutedText,
            maxLines = 1
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.labelLarge.copy(fontFamily = JetBrainsMono),
            color = cs.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
