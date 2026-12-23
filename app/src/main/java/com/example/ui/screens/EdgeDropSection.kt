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

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("edgedrop_section"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        OgSectionHeader(
            title = "EdgeDrop Spatial Bridge",
            badge = activeSession?.phase?.label?.uppercase() ?: "M9 CORE",
            badgeTone = when (activeSession?.phase) {
                EdgeDropPhase.ARRIVED_DESKTOP -> StatusTone.SUCCESS
                EdgeDropPhase.HANDOFF_REQUESTED, EdgeDropPhase.DRAGGING_TO_EDGE -> StatusTone.INFO
                EdgeDropPhase.REJECTED, EdgeDropPhase.EXPIRED -> StatusTone.ERROR
                else -> StatusTone.WARNING
            }
        )

        NeoCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.DesktopWindows,
                    contentDescription = null,
                    tint = og.cyan
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Preferred Edge Drop Zone",
                        style = MaterialTheme.typography.titleSmall,
                        color = cs.onSurface
                    )
                    Text(
                        text = "Bidirectional Phone ↔ PC drag zone via OSP v1.0 (not physical cursor warping)",
                        style = MaterialTheme.typography.bodySmall,
                        color = og.mutedText
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Visual phone-to-edge schematic
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(84.dp)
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
                        start = Offset(phoneLeft, phoneTop + 12f),
                        end = Offset(phoneLeft, phoneTop + phoneH - 12f),
                        strokeWidth = strokeWidth,
                        cap = StrokeCap.Round
                    )
                    EdgeZone.RIGHT -> drawLine(
                        color = cyan,
                        start = Offset(phoneLeft + phoneW, phoneTop + 12f),
                        end = Offset(phoneLeft + phoneW, phoneTop + phoneH - 12f),
                        strokeWidth = strokeWidth,
                        cap = StrokeCap.Round
                    )
                    EdgeZone.TOP -> drawLine(
                        color = cyan,
                        start = Offset(phoneLeft + 16f, phoneTop),
                        end = Offset(phoneLeft + phoneW - 16f, phoneTop),
                        strokeWidth = strokeWidth,
                        cap = StrokeCap.Round
                    )
                    EdgeZone.BOTTOM -> drawLine(
                        color = cyan,
                        start = Offset(phoneLeft + 16f, phoneTop + phoneH),
                        end = Offset(phoneLeft + phoneW - 16f, phoneTop + phoneH),
                        strokeWidth = strokeWidth,
                        cap = StrokeCap.Round
                    )
                    EdgeZone.FLOATING_DOCK, EdgeZone.DESKTOP_WORKSPACE -> drawRoundRect(
                        color = cyan.copy(alpha = 0.85f),
                        topLeft = Offset(phoneLeft + phoneW + 18f, phoneTop + 8f),
                        size = Size(phoneW * 0.65f, phoneH - 16f),
                        cornerRadius = CornerRadius(10f, 10f),
                        style = Stroke(width = 4f)
                    )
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
                    text = activeSession?.statusNote
                        ?: "No desktop EdgeDrop receiver paired yet. Honest mode: no simulated computer targets.",
                    style = MaterialTheme.typography.bodySmall,
                    color = og.mutedText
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
