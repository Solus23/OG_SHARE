package com.example.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.core.discovery.NearbyPeerRecord
import com.example.ui.theme.OgTheme
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Nearby Radar canvas visualization strictly bound to real discovery state:
 * - Sweeps smoothly ONLY while actively scanning AND Reduced Motion is off.
 * - Plots ONLY genuine discovered peers — never fake/placeholder blips.
 */
@Composable
fun NearbyRadarView(
    isScanning: Boolean,
    peers: List<NearbyPeerRecord>,
    modifier: Modifier = Modifier
) {
    val og = OgTheme.colors
    val cs = MaterialTheme.colorScheme
    val reducedMotion = OgTheme.reducedMotion

    val sweepAngle = if (isScanning && !reducedMotion) {
        val transition = rememberInfiniteTransition(label = "radar_sweep")
        val angle by transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 3600, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "radar_angle"
        )
        angle
    } else {
        0f
    }

    val onlineCount = peers.count { it.isOnline }
    val desc = if (isScanning) {
        "Nearby radar scanning. $onlineCount real device(s) online."
    } else {
        "Nearby radar idle. $onlineCount known device(s)."
    }

    Box(
        modifier = modifier
            .size(210.dp)
            .testTag("nearby_radar_view")
            .semantics { contentDescription = desc },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val maxRadius = size.minDimension / 2f - 6.dp.toPx()

            // Concentric rings
            val ringColor = if (isScanning) og.cyan.copy(alpha = 0.28f) else cs.outlineVariant.copy(alpha = 0.55f)
            listOf(0.34f, 0.66f, 1.0f).forEach { factor ->
                drawCircle(
                    color = ringColor,
                    radius = maxRadius * factor,
                    center = center,
                    style = Stroke(width = 1.dp.toPx())
                )
            }

            // Crosshair axes
            drawLine(
                color = ringColor.copy(alpha = 0.35f),
                start = Offset(center.x - maxRadius, center.y),
                end = Offset(center.x + maxRadius, center.y),
                strokeWidth = 0.75.dp.toPx()
            )
            drawLine(
                color = ringColor.copy(alpha = 0.35f),
                start = Offset(center.x, center.y - maxRadius),
                end = Offset(center.x, center.y + maxRadius),
                strokeWidth = 0.75.dp.toPx()
            )

            // Active sweep sector
            if (isScanning) {
                rotate(degrees = sweepAngle, pivot = center) {
                    drawArc(
                        brush = Brush.sweepGradient(
                            0.0f to Color.Transparent,
                            0.72f to Color.Transparent,
                            0.92f to cs.primary.copy(alpha = 0.22f),
                            1.0f to og.cyan.copy(alpha = 0.52f),
                            center = center
                        ),
                        startAngle = 0f,
                        sweepAngle = 360f,
                        useCenter = true,
                        topLeft = Offset(center.x - maxRadius, center.y - maxRadius),
                        size = Size(maxRadius * 2f, maxRadius * 2f)
                    )
                }
            }

            // Plot ONLY genuine resolved peers
            peers.forEachIndexed { index, peer ->
                val hash = peer.deviceId.hashCode()
                val angleRad = (((hash and 0x7FFFFFFF) % 360) * PI / 180.0)
                val ringFactor = 0.44f + ((index % 3) * 0.20f)
                val px = center.x + (cos(angleRad) * maxRadius * ringFactor).toFloat()
                val py = center.y + (sin(angleRad) * maxRadius * ringFactor).toFloat()
                val blipColor = if (peer.isOnline) og.success else og.mutedText
                drawCircle(
                    color = blipColor.copy(alpha = 0.25f),
                    radius = 12.dp.toPx(),
                    center = Offset(px, py)
                )
                drawCircle(
                    color = blipColor,
                    radius = 5.5.dp.toPx(),
                    center = Offset(px, py)
                )
            }

            // Center device halo
            drawCircle(
                color = cs.primary.copy(alpha = 0.22f),
                radius = 24.dp.toPx(),
                center = center
            )
            drawCircle(
                color = if (isScanning) og.cyan else cs.primary,
                radius = 24.dp.toPx(),
                center = center,
                style = Stroke(width = 1.25.dp.toPx())
            )
        }

        Icon(
            imageVector = Icons.Outlined.Smartphone,
            contentDescription = null,
            tint = if (isScanning) og.cyan else cs.onSurface,
            modifier = Modifier.size(22.dp)
        )
    }
}
