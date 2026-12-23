package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.core.qa.QaReadinessMatrix
import com.example.core.qa.QaStatus
import com.example.ui.components.NeoCard
import com.example.ui.components.NeoInsetPanel
import com.example.ui.components.OgSectionHeader
import com.example.ui.components.StatusBadge
import com.example.ui.components.StatusTone
import com.example.ui.theme.OgTheme

@Composable
fun QaReadinessSection(
    modifier: Modifier = Modifier
) {
    val og = OgTheme.colors
    val cs = MaterialTheme.colorScheme

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("qa_readiness_section"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        OgSectionHeader(
            title = "Security & QA Readiness",
            badge = "M14 AUDIT",
            badgeTone = StatusTone.INFO
        )

        NeoCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.VerifiedUser,
                    contentDescription = null,
                    tint = og.success
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "MASTG, Policy & Device Matrix",
                        style = MaterialTheme.typography.titleSmall,
                        color = cs.onSurface
                    )
                    Text(
                        text = "Automated checks separated honestly from physical-device QA",
                        style = MaterialTheme.typography.bodySmall,
                        color = og.mutedText
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                QaReadinessMatrix.checks.forEach { item ->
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
                                    text = "${item.area} · ${item.title}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = cs.onSurface
                                )
                                Text(
                                    text = item.detail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = og.mutedText
                                )
                            }
                            StatusBadge(
                                label = item.status.label,
                                tone = when (item.status) {
                                    QaStatus.HARDENED, QaStatus.AUTOMATED_PASS -> StatusTone.SUCCESS
                                    QaStatus.DEVICE_PENDING -> StatusTone.WARNING
                                    QaStatus.EXTERNAL_CI -> StatusTone.NEUTRAL
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}
