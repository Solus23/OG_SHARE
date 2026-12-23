package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.core.discovery.NearbyPeerRecord
import com.example.ui.theme.OgTheme
import kotlin.math.roundToInt

@Composable
fun OgGravityPad(
    peers: List<NearbyPeerRecord>,
    selectedItemCount: Int,
    enabled: Boolean,
    onDropToPeer: (NearbyPeerRecord) -> Unit,
    modifier: Modifier = Modifier
) {
    val og = OgTheme.colors
    val cs = MaterialTheme.colorScheme
    var offsetX by remember { mutableFloatStateOf(0f) }
    var offsetY by remember { mutableFloatStateOf(0f) }
    var isLifted by remember { mutableStateOf(false) }

    LaunchedEffect(enabled, selectedItemCount) {
        if (!enabled || selectedItemCount <= 0) {
            offsetX = 0f
            offsetY = 0f
            isLifted = false
        }
    }

    val primaryTarget = peers.firstOrNull()
    val nearTarget = isLifted && primaryTarget != null && offsetY < -60f

    NeoCard(
        modifier = modifier
            .fillMaxWidth()
            .testTag("og_gravity_pad")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.TouchApp,
                    contentDescription = null,
                    tint = if (enabled) og.cyan else og.mutedText
                )
                Column {
                    Text(
                        text = "OG Gravity Drag-to-Share",
                        style = MaterialTheme.typography.titleSmall,
                        color = cs.onSurface
                    )
                    Text(
                        text = if (selectedItemCount > 0) {
                            "$selectedItemCount library item(s) ready to lift"
                        } else {
                            "Import items into Library first, then long-press to lift"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = og.mutedText
                    )
                }
            }
            StatusBadge(
                label = when {
                    !enabled -> "OFF"
                    nearTarget -> "SNAPPED"
                    isLifted -> "LIFTED"
                    else -> "READY"
                },
                tone = when {
                    nearTarget -> StatusTone.SUCCESS
                    isLifted -> StatusTone.INFO
                    else -> StatusTone.NEUTRAL
                }
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        NeoInsetPanel(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(12.dp)) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Destination halo (real peers only — never fake targets)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            if (nearTarget) og.success.copy(alpha = 0.18f)
                            else cs.surface.copy(alpha = 0.5f)
                        )
                        .border(
                            1.dp,
                            if (nearTarget) og.success else cs.outlineVariant,
                            RoundedCornerShape(12.dp)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (primaryTarget != null) {
                            "Drop zone: ${primaryTarget.displayName}"
                        } else {
                            "No nearby destinations discovered yet"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (nearTarget) og.success else og.mutedText
                    )
                }

                // Draggable payload puck
                Box(
                    modifier = Modifier
                        .offset { IntOffset(offsetX.roundToInt(), offsetY.roundToInt()) }
                        .size(56.dp)
                        .clip(CircleShape)
                        .background(if (isLifted) og.cyan.copy(alpha = 0.25f) else cs.surface)
                        .border(
                            width = if (isLifted) 2.dp else 1.dp,
                            color = if (isLifted) og.cyan else cs.outlineVariant,
                            shape = CircleShape
                        )
                        .pointerInput(enabled, primaryTarget, selectedItemCount) {
                            if (!enabled || selectedItemCount <= 0) return@pointerInput
                            detectDragGesturesAfterLongPress(
                                onDragStart = { isLifted = true },
                                onDragEnd = {
                                    if (primaryTarget != null && offsetY < -60f) {
                                        onDropToPeer(primaryTarget)
                                    }
                                    offsetX = 0f
                                    offsetY = 0f
                                    isLifted = false
                                },
                                onDragCancel = {
                                    offsetX = 0f
                                    offsetY = 0f
                                    isLifted = false
                                },
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    offsetX = (offsetX + dragAmount.x).coerceIn(-90f, 90f)
                                    offsetY = (offsetY + dragAmount.y).coerceIn(-120f, 24f)
                                }
                            )
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.DragIndicator,
                        contentDescription = "Long-press and drag toward nearby destination",
                        tint = if (enabled && selectedItemCount > 0) og.cyan else og.mutedText
                    )
                }
            }
        }
    }
}
