package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.core.platform.AccessCenterEntry
import com.example.core.platform.AccessCenterGroup
import com.example.core.platform.PermissionStatus
import com.example.ui.components.NeoCard
import com.example.ui.components.NeoInsetPanel
import com.example.ui.components.OgSectionHeader
import com.example.ui.components.StatusBadge
import com.example.ui.components.StatusTone
import com.example.ui.theme.OgTheme

@Composable
fun AccessCenterSection(
    permissions: List<AccessCenterEntry>,
    onRequestPermission: (String) -> Unit
) {
    val og = OgTheme.colors
    val cs = MaterialTheme.colorScheme
    val grouped = remember(permissions) {
        AccessCenterGroup.entries.mapNotNull { group ->
            val items = permissions.filter { it.group == group }
            if (items.isEmpty()) null else group to items
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("access_center_section"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        OgSectionHeader(
            title = "Access Center",
            badge = "5 GROUPS",
            badgeTone = StatusTone.SUCCESS
        )

        NeoCard(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(14.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                grouped.forEach { (group, entries) ->
                    Text(
                        text = group.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = og.cyan,
                        modifier = Modifier.testTag("access_group_${group.name.lowercase()}")
                    )
                    entries.forEach { entry ->
                        NeoInsetPanel(
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(12.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(end = 8.dp)
                                ) {
                                    Text(
                                        text = entry.title,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = cs.onSurface
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = entry.purpose,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = og.mutedText
                                    )
                                }
                                when (entry.status) {
                                    PermissionStatus.GRANTED ->
                                        StatusBadge(label = "GRANTED", tone = StatusTone.SUCCESS)
                                    PermissionStatus.NOT_REQUIRED_ON_API ->
                                        StatusBadge(label = "NO PERM", tone = StatusTone.INFO)
                                    PermissionStatus.OPT_IN_ONLY ->
                                        StatusBadge(label = "OPT-IN", tone = StatusTone.WARNING)
                                    PermissionStatus.DENIED -> {
                                        TextButton(
                                            onClick = {
                                                entry.androidPermission?.let(onRequestPermission)
                                            },
                                            modifier = Modifier.heightIn(min = 48.dp)
                                        ) {
                                            Text("Allow")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
