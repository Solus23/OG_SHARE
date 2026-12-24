package com.example.ui.screens

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.material3.Switch
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import com.example.core.edgedrop.EdgeDropAutoDetector
import com.example.core.edgedrop.EdgeDropDetectionResult
import com.example.core.edgedrop.EdgeDropCatalog
import com.example.core.edgedrop.EdgeDropDirection
import com.example.core.edgedrop.EdgeDropPhase
import com.example.core.edgedrop.EdgeDropSessionState
import com.example.core.edgedrop.EdgeZone
import com.example.ui.components.NeoCard
import com.example.ui.components.NeoInsetPanel
import com.example.ui.components.OgSectionHeader
import com.example.ui.components.StatusBadge
import com.example.ui.components.StatusTone
import com.example.ui.theme.OgTheme

@Composable
fun EdgeDropSection(
    selectedZone: EdgeZone,
    selectedDirection: EdgeDropDirection = EdgeDropDirection.PHONE_TO_COMPUTER,
    activeSession: EdgeDropSessionState?,
    onSelectZone: (EdgeZone) -> Unit,
    onSelectDirection: (EdgeDropDirection) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val og = OgTheme.colors
    val cs = MaterialTheme.colorScheme
    val cyan = og.cyan
    val outline = cs.outlineVariant
    val insetColor = og.inset

    var autoDetectEnabled by remember { mutableStateOf(true) }
    var padSize by remember { mutableStateOf(IntSize.Zero) }
    var dragStart by remember { mutableStateOf<Offset?>(null) }
    var dragCurrent by remember { mutableStateOf<Offset?>(null) }
    var lastDetection by remember { mutableStateOf<EdgeDropDetectionResult?>(null) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("edgedrop_section"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        OgSectionHeader(
            title = "EdgeDrop Spatial Bridge",
            badge = activeSession?.phase?.label?.uppercase() ?: if (autoDetectEnabled) "AUTO-DETECT" else "MANUAL",
            badgeTone = when (activeSession?.phase) {
                EdgeDropPhase.ARRIVED_DESKTOP -> StatusTone.SUCCESS
                EdgeDropPhase.HANDOFF_REQUESTED, EdgeDropPhase.DRAGGING_TO_EDGE -> StatusTone.INFO
                EdgeDropPhase.REJECTED, EdgeDropPhase.EXPIRED -> StatusTone.ERROR
                else -> if (autoDetectEnabled) StatusTone.INFO else StatusTone.WARNING
            }
        )

        NeoCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.DesktopWindows,
                        contentDescription = null,
                        tint = og.cyan
                    )
                    Column {
                        Text(
                            text = "Auto-Detect Drop Zone & Direction",
                            style = MaterialTheme.typography.titleSmall,
                            color = cs.onSurface
                        )
                        Text(
                            text = "Drag anywhere on the pad below to detect edge, dock, workspace, or PC → Phone pull-in.",
                            style = MaterialTheme.typography.bodySmall,
                            color = og.mutedText
                        )
                    }
                }
                Switch(
                    checked = autoDetectEnabled,
                    onCheckedChange = { autoDetectEnabled = it },
                    modifier = Modifier.testTag("edgedrop_autodetect_switch")
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Interactive auto-detect schematic drop pad
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(116.dp)
                    .onSizeChanged { padSize = it }
                    .clip(RoundedCornerShape(14.dp))
                    .background(insetColor)
                    .border(1.dp, if (dragCurrent != null) cyan.copy(alpha = 0.6f) else outline, RoundedCornerShape(14.dp))
                    .pointerInput(autoDetectEnabled, padSize) {
                        if (!autoDetectEnabled) return@pointerInput
                        detectDragGestures(
                            onDragStart = { start ->
                                dragStart = start
                                dragCurrent = start
                            },
                            onDrag = { change, _ ->
                                change.consume()
                                dragCurrent = change.position
                                val w = padSize.width.toFloat().coerceAtLeast(1f)
                                val h = padSize.height.toFloat().coerceAtLeast(1f)
                                val s = dragStart ?: change.position
                                val det = EdgeDropAutoDetector.detect(
                                    startNormX = s.x / w,
                                    startNormY = s.y / h,
                                    endNormX = change.position.x / w,
                                    endNormY = change.position.y / h
                                )
                                lastDetection = det
                                det.zone?.let { onSelectZone(it) }
                                onSelectDirection(det.direction)
                            },
                            onDragEnd = {
                                val s = dragStart
                                val e = dragCurrent
                                if (s != null && e != null) {
                                    val w = padSize.width.toFloat().coerceAtLeast(1f)
                                    val h = padSize.height.toFloat().coerceAtLeast(1f)
                                    val det = EdgeDropAutoDetector.detect(
                                        startNormX = s.x / w,
                                        startNormY = s.y / h,
                                        endNormX = e.x / w,
                                        endNormY = e.y / h
                                    )
                                    lastDetection = det
                                    det.zone?.let { onSelectZone(it) }
                                    onSelectDirection(det.direction)
                                }
                                dragStart = null
                                dragCurrent = null
                            },
                            onDragCancel = {
                                dragStart = null
                                dragCurrent = null
                            }
                        )
                    }
                    .testTag("edgedrop_autodetect_pad")
            ) {
                val pad = 16f
                val phoneW = size.width * 0.34f
                val phoneH = size.height - pad * 2
                val phoneLeft = (size.width - phoneW) / 2f
                val phoneTop = pad

                drawRoundRect(
                    color = insetColor,
                    topLeft = Offset(phoneLeft, phoneTop),
                    size = Size(phoneW, phoneH),
                    cornerRadius = CornerRadius(18f, 18f)
                )
                drawRoundRect(
                    color = outline,
                    topLeft = Offset(phoneLeft, phoneTop),
                    size = Size(phoneW, phoneH),
                    cornerRadius = CornerRadius(18f, 18f),
                    style = Stroke(width = 2f)
                )

                val strokeWidth = 8f
                when (selectedZone) {
                    EdgeZone.LEFT -> drawLine(
                        color = cyan,
                        start = Offset(10f, 18f),
                        end = Offset(10f, size.height - 18f),
                        strokeWidth = strokeWidth,
                        cap = StrokeCap.Round
                    )
                    EdgeZone.RIGHT -> drawLine(
                        color = cyan,
                        start = Offset(size.width - 10f, 18f),
                        end = Offset(size.width - 10f, size.height - 18f),
                        strokeWidth = strokeWidth,
                        cap = StrokeCap.Round
                    )
                    EdgeZone.TOP -> drawLine(
                        color = cyan,
                        start = Offset(size.width * 0.2f, 10f),
                        end = Offset(size.width * 0.8f, 10f),
                        strokeWidth = strokeWidth,
                        cap = StrokeCap.Round
                    )
                    EdgeZone.BOTTOM -> drawLine(
                        color = cyan,
                        start = Offset(size.width * 0.2f, size.height - 10f),
                        end = Offset(size.width * 0.8f, size.height - 10f),
                        strokeWidth = strokeWidth,
                        cap = StrokeCap.Round
                    )
                    EdgeZone.FLOATING_DOCK -> drawRoundRect(
                        color = cyan.copy(alpha = 0.9f),
                        topLeft = Offset(size.width * 0.28f, size.height - 24f),
                        size = Size(size.width * 0.44f, 14f),
                        cornerRadius = CornerRadius(8f, 8f),
                        style = Stroke(width = 4f)
                    )
                    EdgeZone.DESKTOP_WORKSPACE -> drawRoundRect(
                        color = cyan.copy(alpha = 0.7f),
                        topLeft = Offset(phoneLeft + 10f, phoneTop + 10f),
                        size = Size(phoneW - 20f, phoneH - 20f),
                        cornerRadius = CornerRadius(12f, 12f),
                        style = Stroke(width = 3f)
                    )
                }

                val s = dragStart
                val e = dragCurrent
                if (s != null && e != null) {
                    drawLine(
                        color = cyan.copy(alpha = 0.65f),
                        start = s,
                        end = e,
                        strokeWidth = 4f,
                        cap = StrokeCap.Round
                    )
                    drawCircle(color = cyan, radius = 10f, center = e)
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                EdgeDropDirection.entries.forEach { dir ->
                    val selected = dir == selectedDirection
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
                            .clickable { onSelectDirection(dir) }
                            .testTag("edgedrop_dir_${dir.name.lowercase()}"),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = dir.label,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (selected) cs.onPrimary else cs.onSurface
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(EdgeZone.entries, key = { it.name }) { zone ->
                    val selected = zone == selectedZone
                    Box(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (selected) cs.primary else og.inset)
                            .border(
                                1.dp,
                                if (selected) og.cyan.copy(alpha = 0.6f) else cs.outlineVariant,
                                RoundedCornerShape(12.dp)
                            )
                            .clickable { onSelectZone(zone) }
                            .padding(horizontal = 14.dp)
                            .testTag("edgedrop_zone_${zone.name.lowercase()}"),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = zone.label,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (selected) cs.onPrimary else cs.onSurface
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            NeoInsetPanel(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(10.dp)) {
                Text(
                    text = lastDetection?.summary
                        ?: activeSession?.statusNote
                        ?: "No desktop EdgeDrop receiver paired yet. Drag on the pad above to test auto-detection.",
                    style = MaterialTheme.typography.bodySmall,
                    color = if (lastDetection?.zone != null) og.cyan else og.mutedText
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                EdgeDropCatalog.platformCapabilities.forEach { cap ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = cap.platform,
                                style = MaterialTheme.typography.labelMedium,
                                color = cs.onSurface
                            )
                            Text(
                                text = cap.honestConstraint,
                                style = MaterialTheme.typography.bodySmall,
                                color = og.mutedText
                            )
                        }
                        StatusBadge(
                            label = cap.receiverStatus,
                            tone = if (cap.receiverStatus == "CORE READY") StatusTone.SUCCESS else StatusTone.NEUTRAL
                        )
                    }
                }
            }
        }
    }
}
