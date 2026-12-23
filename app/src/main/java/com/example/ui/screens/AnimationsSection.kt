package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Animation
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.core.motion.MotionPolicy
import com.example.core.motion.MotionTier
import com.example.core.motion.SignatureAnimationRegistry
import com.example.ui.components.NeoCard
import com.example.ui.components.NeoInsetPanel
import com.example.ui.components.OgSectionHeader
import com.example.ui.components.StatusBadge
import com.example.ui.components.StatusTone
import com.example.ui.theme.OgTheme

@Composable
fun AnimationsSection(
    reducedMotion: Boolean,
    effectsDowngraded: Boolean,
    modifier: Modifier = Modifier
) {
    val og = OgTheme.colors
    val cs = MaterialTheme.colorScheme
    val activeTier = MotionPolicy.resolveTier(reducedMotion, effectsDowngraded)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("animations_section"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        OgSectionHeader(
            title = "Signature Animations",
            badge = activeTier.label,
            badgeTone = when (activeTier) {
                MotionTier.FULL -> StatusTone.SUCCESS
                MotionTier.THERMAL_CONSERVED -> StatusTone.WARNING
                MotionTier.REDUCED -> StatusTone.INFO
            }
        )

        NeoCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Animation,
                    contentDescription = null,
                    tint = og.cyan
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${SignatureAnimationRegistry.all.size} State-Driven Transitions",
                        style = MaterialTheme.typography.titleSmall,
                        color = cs.onSurface
                    )
                    Text(
                        text = when (activeTier) {
                            MotionTier.FULL -> "Full motion active across all three islands and transfer states"
                            MotionTier.THERMAL_CONSERVED -> "Thermal or battery-saver downgrade active: pulses paused, durations halved"
                            MotionTier.REDUCED -> "Reduced Motion active: instant static fallbacks for accessibility"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = og.mutedText
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SignatureAnimationRegistry.all.forEach { spec ->
                    val effectiveMs = MotionPolicy.effectiveDurationMs(spec.baseDurationMs, activeTier)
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
                                    text = spec.name,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = cs.onSurface
                                )
                                Text(
                                    text = if (activeTier == MotionTier.REDUCED) {
                                        "Fallback: ${spec.reducedFallback}"
                                    } else {
                                        "${spec.category.label} · ${spec.triggerState}"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = og.mutedText
                                )
                            }
                            StatusBadge(
                                label = if (effectiveMs == 0) "STATIC" else "${effectiveMs}MS",
                                tone = if (effectiveMs == 0) StatusTone.NEUTRAL else StatusTone.INFO
                            )
                        }
                    }
                }
            }
        }
    }
}
