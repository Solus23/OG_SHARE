package com.example.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Nfc
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.core.motion.CoordinatedAnimationState
import com.example.core.motion.InteractionStage
import com.example.core.tapconnect.BrandExperienceProfile
import com.example.core.tapconnect.ConnectionMethod
import com.example.core.tapconnect.InteractionSelection
import com.example.ui.theme.OgTheme

@Composable
fun CoordinatedTapConnectCard(
    selection: InteractionSelection,
    brandProfile: BrandExperienceProfile,
    animState: CoordinatedAnimationState,
    reducedMotion: Boolean,
    onOpenQrFallback: () -> Unit,
    modifier: Modifier = Modifier
) {
    val og = OgTheme.colors
    val cs = MaterialTheme.colorScheme
    val cyan = og.cyan
    val success = og.success
    val muted = og.mutedText
    val inset = og.inset
    val outline = cs.outlineVariant

    val flowOffset = if (animState.showFlowingParticles && !reducedMotion) {
        val transition = rememberInfiniteTransition(label = "tapconnect_flow")
        val value by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 900, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "flow_phase"
        )
        value
    } else {
        0f
    }

    NeoCard(
        modifier = modifier
            .fillMaxWidth()
            .testTag("tapconnect_card")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = Icons.Filled.Nfc,
                    contentDescription = null,
                    tint = if (selection.primaryMethod == ConnectionMethod.NFC_TAP) cyan else muted
                )
                Column {
                    Text(
                        text = "OG TapConnect",
                        style = MaterialTheme.typography.titleMedium,
                        color = cs.onSurface
                    )
                    Text(
                        text = "${animState.stage.stepNumber}/7 · ${animState.stage.label}",
                        style = MaterialTheme.typography.bodySmall,
                        color = og.mutedText
                    )
                }
            }
            StatusBadge(
                label = if (selection.isFallback) "FALLBACK" else "READY",
                tone = if (selection.isFallback) StatusTone.WARNING else StatusTone.SUCCESS
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Device convergence & real-state bridge visualization
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(82.dp)
        ) {
            val phoneW = size.width * 0.14f
            val phoneH = size.height * 0.72f
            val topY = (size.height - phoneH) / 2f
            val spread = when (animState.stage) {
                InteractionStage.READY -> size.width * 0.24f
                InteractionStage.PHYSICAL_INTERACTION -> size.width * 0.14f
                InteractionStage.CONVERGENCE,
                InteractionStage.AUTHENTICATION,
                InteractionStage.CONNECTION,
                InteractionStage.TRANSFER,
                InteractionStage.COMPLETION -> size.width * 0.10f
                InteractionStage.ERROR_RETRY -> size.width * 0.22f
            }
            val cx = size.width / 2f
            val leftX = cx - spread - phoneW
            val rightX = cx + spread

            val bridgeColor = when {
                animState.showVerifiedCompletion -> success
                animState.showAuthenticatedShield -> cyan
                animState.showPhysicalContactEffect -> cyan.copy(alpha = 0.7f)
                else -> outline
            }

            // Local device silhouette
            drawRoundRect(
                color = inset,
                topLeft = Offset(leftX, topY),
                size = Size(phoneW, phoneH),
                cornerRadius = CornerRadius(14f, 14f)
            )
            drawRoundRect(
                color = cyan.copy(alpha = 0.75f),
                topLeft = Offset(leftX, topY),
                size = Size(phoneW, phoneH),
                cornerRadius = CornerRadius(14f, 14f),
                style = Stroke(width = 2.5f)
            )

            // Peer silhouette (dimmed honestly until real peer connects)
            drawRoundRect(
                color = inset,
                topLeft = Offset(rightX, topY),
                size = Size(phoneW, phoneH),
                cornerRadius = CornerRadius(14f, 14f)
            )
            drawRoundRect(
                color = if (animState.showAuthenticatedShield || animState.showPhysicalContactEffect) cyan else muted.copy(alpha = 0.45f),
                topLeft = Offset(rightX, topY),
                size = Size(phoneW, phoneH),
                cornerRadius = CornerRadius(14f, 14f),
                style = Stroke(width = 2.5f)
            )

            // Bridge line between devices
            val startX = leftX + phoneW + 6f
            val endX = rightX - 6f
            val midY = size.height / 2f
            drawLine(
                color = bridgeColor,
                start = Offset(startX, midY),
                end = Offset(endX, midY),
                strokeWidth = 3f,
                cap = StrokeCap.Round
            )

            // Particles move ONLY when real authenticated transfer is active
            if (animState.showFlowingParticles) {
                for (i in 0 until 3) {
                    val t = (flowOffset + i * 0.33f) % 1f
                    val px = startX + (endX - startX) * t
                    drawCircle(color = success, radius = 5f, center = Offset(px, midY))
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        NeoInsetPanel(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(10.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = selection.explanation,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurface
                )
                Text(
                    text = "Antenna guide: ${brandProfile.antennaGuide}",
                    style = MaterialTheme.typography.labelSmall,
                    color = og.mutedText
                )
                Text(
                    text = "${brandProfile.styleTitle} · ${brandProfile.nativeIntegrationNote}",
                    style = MaterialTheme.typography.labelSmall,
                    color = og.cyan
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        OgPrimaryButton(
            text = if (selection.primaryMethod == ConnectionMethod.NFC_TAP) "QR Backup Pairing" else "Pair via QR Code",
            icon = Icons.Filled.QrCode2,
            onClick = onOpenQrFallback,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("tapconnect_qr_fallback_btn")
        )
    }
}
