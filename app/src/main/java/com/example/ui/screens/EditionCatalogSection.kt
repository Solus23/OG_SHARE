package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.core.edition.OgEditionRegistry
import com.example.core.edition.OgEditionSpec
import com.example.core.platform.DeviceRenderingCapabilities
import com.example.ui.components.NeoCard
import com.example.ui.components.NeoInsetPanel
import com.example.ui.components.OgSectionHeader
import com.example.ui.components.StatusBadge
import com.example.ui.components.StatusTone
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.OgTheme

@Composable
fun EditionCatalogSection(
    capabilities: DeviceRenderingCapabilities
) {
    val og = OgTheme.colors
    val cs = MaterialTheme.colorScheme
    val recommendedSpec = remember(capabilities.recommendedEdition) {
        OgEditionRegistry.findById(capabilities.recommendedEdition)
    }
    var showAllEditions by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OgSectionHeader(
            title = "Editions & Hardware Profile",
            badge = if (capabilities.shouldReduceEffectsNow) "SAVING" else "M2 CORE",
            badgeTone = if (capabilities.shouldReduceEffectsNow) StatusTone.WARNING else StatusTone.INFO
        )

        // Live hardware evaluation card
        NeoCard(modifier = Modifier.fillMaxWidth().testTag("edition_recommendation_card")) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Memory,
                    contentDescription = null,
                    tint = og.cyan,
                    modifier = Modifier.size(22.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Recommended: ${recommendedSpec.displayName}",
                        style = MaterialTheme.typography.titleMedium,
                        color = cs.onSurface
                    )
                    Text(
                        text = capabilities.recommendationReason,
                        style = MaterialTheme.typography.bodySmall,
                        color = og.mutedText
                    )
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            NeoInsetPanel(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(10.dp)) {
                Text(
                    text = "API ${capabilities.sdkInt} · ${capabilities.totalRamMb} MB RAM · ${capabilities.refreshRateHz.toInt()} Hz · Thermal: ${capabilities.thermalState.name} · PowerSave: ${if (capabilities.isPowerSaveMode) "ON" else "OFF"} · AGSL: ${if (capabilities.supportsAgslShaders) "Yes" else "No"}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMono),
                    color = og.cyan
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Distribution rule: Android Premium, Performance, and Compatibility ship as separate installable APKs with distinct package IDs selected from the OG Share website — never fake download links or hidden edition switches.",
                style = MaterialTheme.typography.bodySmall,
                color = og.mutedText
            )
        }

        // Expandable catalog browser for all 8 editions
        NeoCard(
            onClick = { showAllEditions = !showAllEditions },
            modifier = Modifier
                .fillMaxWidth()
                .testTag("edition_catalog_toggle")
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Devices,
                        contentDescription = null,
                        tint = og.cyan
                    )
                    Column {
                        Text(
                            text = "All Installable Editions (${OgEditionRegistry.allEditions.size})",
                            style = MaterialTheme.typography.labelLarge,
                            color = cs.onSurface
                        )
                        Text(
                            text = "Inspect package IDs, min OS, visual profiles & migration notes",
                            style = MaterialTheme.typography.bodySmall,
                            color = og.mutedText
                        )
                    }
                }
                StatusBadge(
                    label = if (showAllEditions) "HIDE" else "VIEW",
                    tone = StatusTone.INFO
                )
            }

            AnimatedVisibility(visible = showAllEditions) {
                Column(
                    modifier = Modifier.padding(top = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OgEditionRegistry.allEditions.forEach { spec ->
                        EditionItemRow(
                            spec = spec,
                            isRecommended = spec.id == capabilities.recommendedEdition
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EditionItemRow(
    spec: OgEditionSpec,
    isRecommended: Boolean
) {
    val og = OgTheme.colors
    val cs = MaterialTheme.colorScheme
    NeoInsetPanel(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = spec.displayName,
                style = MaterialTheme.typography.labelLarge,
                color = cs.onSurface,
                modifier = Modifier.weight(1f)
            )
            StatusBadge(
                label = if (isRecommended) "REC" else spec.platform.uppercase(),
                tone = if (isRecommended) StatusTone.SUCCESS else StatusTone.NEUTRAL
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "${spec.packageId} · ${spec.minOs} · ${spec.packageFormat}",
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMono),
            color = og.cyan
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = spec.visualSummary,
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurface
        )
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = "Status: ${spec.releaseStatus}",
            style = MaterialTheme.typography.bodySmall,
            color = og.warning
        )
        Text(
            text = spec.migrationNote,
            style = MaterialTheme.typography.bodySmall,
            color = og.mutedText
        )
    }
}
