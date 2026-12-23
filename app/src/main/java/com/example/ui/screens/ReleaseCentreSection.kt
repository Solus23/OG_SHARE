package com.example.ui.screens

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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.core.edition.EditionId
import com.example.core.edition.OgEditionRegistry
import com.example.core.release.ClientEnvironmentHint
import com.example.core.release.DownloadCentreSelector
import com.example.ui.components.NeoCard
import com.example.ui.components.NeoInsetPanel
import com.example.ui.components.OgSectionHeader
import com.example.ui.components.StatusBadge
import com.example.ui.components.StatusTone
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.OgTheme

@Composable
fun ReleaseCentreSection(
    androidApiLevel: Int,
    isLowRam: Boolean,
    isHighPerformanceGpu: Boolean,
    modifier: Modifier = Modifier
) {
    val og = OgTheme.colors
    val cs = MaterialTheme.colorScheme
    val recommendation = remember(androidApiLevel, isLowRam, isHighPerformanceGpu) {
        DownloadCentreSelector.recommend(
            ClientEnvironmentHint(
                userAgent = "Android",
                isLowRam = isLowRam,
                androidApiLevel = androidApiLevel,
                isHighPerformanceGpu = isHighPerformanceGpu
            )
        )
    }
    var selectedId by remember(recommendation.recommendedEditionId) {
        mutableStateOf(recommendation.recommendedEditionId)
    }
    val selectedSpec = remember(selectedId) {
        OgEditionRegistry.allEditions.firstOrNull { it.id == selectedId }
            ?: OgEditionRegistry.allEditions.first()
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("release_centre_section"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        OgSectionHeader(
            title = "Release & Download Centre",
            badge = "M15 SPEC",
            badgeTone = StatusTone.INFO
        )

        NeoCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.CloudDownload,
                    contentDescription = null,
                    tint = og.cyan
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Intelligent Edition Selector",
                        style = MaterialTheme.typography.titleSmall,
                        color = cs.onSurface
                    )
                    Text(
                        text = recommendation.reason,
                        style = MaterialTheme.typography.bodySmall,
                        color = og.mutedText
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(OgEditionRegistry.allEditions, key = { it.id.slug }) { edition ->
                    val isSelected = edition.id == selectedId
                    val isRec = edition.id == recommendation.recommendedEditionId
                    Box(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (isSelected) cs.primary else og.inset)
                            .border(
                                width = 1.dp,
                                color = if (isSelected) og.cyan.copy(alpha = 0.65f) else cs.outlineVariant,
                                shape = RoundedCornerShape(12.dp)
                            )
                            .clickable { selectedId = edition.id }
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                            .testTag("release_chip_${edition.id.slug}"),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (isRec) "${edition.platform} · REC" else edition.displayName.removePrefix("OG Share "),
                            style = MaterialTheme.typography.labelMedium,
                            color = if (isSelected) cs.onPrimary else cs.onSurface
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            NeoInsetPanel(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(12.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = selectedSpec.displayName,
                            style = MaterialTheme.typography.titleSmall,
                            color = cs.onSurface
                        )
                        StatusBadge(
                            label = if (selectedSpec.id == EditionId.ANDROID_PERFORMANCE) "DEV BASELINE" else "EXTERNAL CI",
                            tone = if (selectedSpec.id == EditionId.ANDROID_PERFORMANCE) StatusTone.INFO else StatusTone.WARNING
                        )
                    }
                    Text(
                        text = "${selectedSpec.packageFormat} · ${selectedSpec.minOs}",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMono),
                        color = og.cyan
                    )
                    Text(
                        text = selectedSpec.releaseStatus,
                        style = MaterialTheme.typography.bodySmall,
                        color = og.mutedText
                    )
                    Text(
                        text = "No live installer URL published yet — signed binaries distribute via GitHub Releases with SHA-256 verification.",
                        style = MaterialTheme.typography.bodySmall,
                        color = og.mutedText
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = "Vercel hosts the official website & download selector ONLY — never WebSocket signaling or file relay.",
                style = MaterialTheme.typography.labelSmall,
                color = og.mutedText
            )
        }
    }
}
