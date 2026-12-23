package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.FolderCopy
import androidx.compose.material.icons.filled.Nfc
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import com.example.core.ecosystem.AutomationRuleState
import com.example.core.ecosystem.HardwareEcosystemStatus
import com.example.core.ecosystem.NfcHardwareStatus
import com.example.core.ecosystem.SmartShareSuggestion
import com.example.ui.components.NeoCard
import com.example.ui.components.NeoInsetPanel
import com.example.ui.components.OgPrimaryButton
import com.example.ui.components.OgSectionHeader
import com.example.ui.components.StatusBadge
import com.example.ui.components.StatusTone
import com.example.ui.theme.OgTheme

@Composable
fun EcosystemSection(
    smartSharingConsent: Boolean,
    smartSuggestions: List<SmartShareSuggestion>,
    remoteAccessEnabled: Boolean,
    automationRules: List<AutomationRuleState>,
    hardwareStatus: HardwareEcosystemStatus,
    relayValidationNote: String?,
    onToggleSmartSharingConsent: (Boolean) -> Unit,
    onToggleRemoteAccess: (Boolean) -> Unit,
    onToggleAutomationRule: (String, Boolean) -> Unit,
    onValidateRelayUrl: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val og = OgTheme.colors
    val cs = MaterialTheme.colorScheme
    var relayUrlDraft by remember { mutableStateOf("") }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("ecosystem_section"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        OgSectionHeader(
            title = "Advanced Ecosystem",
            badge = "M12 CORE",
            badgeTone = StatusTone.INFO
        )

        // Folder Sync + Optional E2EE Relay status
        NeoCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.FolderCopy,
                    contentDescription = null,
                    tint = og.cyan
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Folder Sync & E2EE Cloud Relay",
                        style = MaterialTheme.typography.titleSmall,
                        color = cs.onSurface
                    )
                    Text(
                        text = "Conflict-safe SHA-256 diff planner (Keep Both default; traversal blocked)",
                        style = MaterialTheme.typography.bodySmall,
                        color = og.mutedText
                    )
                }
                StatusBadge(label = "UNCONFIGURED", tone = StatusTone.WARNING)
            }
            Spacer(modifier = Modifier.height(10.dp))
            OutlinedTextField(
                value = relayUrlDraft,
                onValueChange = { relayUrlDraft = it },
                label = { Text("Custom encrypted relay (wss://)") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("ecosystem_relay_input")
            )
            Spacer(modifier = Modifier.height(8.dp))
            OgPrimaryButton(
                text = "Validate Relay Endpoint",
                icon = Icons.Filled.CloudOff,
                onClick = { onValidateRelayUrl(relayUrlDraft) },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("ecosystem_relay_validate_btn")
            )
            if (relayValidationNote != null) {
                Spacer(modifier = Modifier.height(8.dp))
                NeoInsetPanel(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(10.dp)) {
                    Text(
                        text = relayValidationNote,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (relayValidationNote.startsWith("VALID")) og.success else og.warning
                    )
                }
            }
        }

        // Explicit Remote Access (Default OFF)
        NeoCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Security,
                    contentDescription = null,
                    tint = if (remoteAccessEnabled) og.warning else og.mutedText
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Explicit Remote Access",
                        style = MaterialTheme.typography.titleSmall,
                        color = cs.onSurface
                    )
                    Text(
                        text = "Default OFF · short-lived 96-bit token, read-only default, instant revoke",
                        style = MaterialTheme.typography.bodySmall,
                        color = og.mutedText
                    )
                }
                Switch(
                    checked = remoteAccessEnabled,
                    onCheckedChange = onToggleRemoteAccess,
                    modifier = Modifier.testTag("ecosystem_remote_access_switch")
                )
            }
        }

        // Consent-Gated Local Smart Sharing
        NeoCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.AutoAwesome,
                    contentDescription = null,
                    tint = if (smartSharingConsent) og.cyan else og.mutedText
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Smart Sharing (Local Rules Only)",
                        style = MaterialTheme.typography.titleSmall,
                        color = cs.onSurface
                    )
                    Text(
                        text = "Consent-gated on-device grouping; no cloud AI or file upload",
                        style = MaterialTheme.typography.bodySmall,
                        color = og.mutedText
                    )
                }
                Switch(
                    checked = smartSharingConsent,
                    onCheckedChange = onToggleSmartSharingConsent,
                    modifier = Modifier.testTag("ecosystem_smart_consent_switch")
                )
            }

            if (smartSharingConsent) {
                Spacer(modifier = Modifier.height(10.dp))
                if (smartSuggestions.isEmpty()) {
                    NeoInsetPanel(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(10.dp)) {
                        Text(
                            text = "Add items to your Library to see local grouping and stream-count tips.",
                            style = MaterialTheme.typography.bodySmall,
                            color = og.mutedText
                        )
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        smartSuggestions.forEach { tip ->
                            NeoInsetPanel(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(10.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = tip.title,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = cs.onSurface
                                        )
                                        Text(
                                            text = tip.rationale,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = og.mutedText
                                        )
                                    }
                                    StatusBadge(
                                        label = "${tip.recommendedStreams} STREAMS",
                                        tone = StatusTone.INFO
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Automation Rules
        NeoCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Tune,
                    contentDescription = null,
                    tint = og.cyan
                )
                Text(
                    text = "Local Automation Rules",
                    style = MaterialTheme.typography.titleSmall,
                    color = cs.onSurface
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                automationRules.forEach { rule ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = rule.title,
                                style = MaterialTheme.typography.labelMedium,
                                color = cs.onSurface
                            )
                            Text(
                                text = rule.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = og.mutedText
                            )
                        }
                        Switch(
                            checked = rule.enabled,
                            onCheckedChange = { onToggleAutomationRule(rule.id, it) }
                        )
                    }
                }
            }
        }

        // NFC & Gesture Readiness (honest device check)
        NeoCard(modifier = Modifier.fillMaxWidth()) {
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
                        imageVector = Icons.Filled.Nfc,
                        contentDescription = null,
                        tint = og.cyan
                    )
                    Column {
                        Text(
                            text = "NFC & Gesture Triggers",
                            style = MaterialTheme.typography.titleSmall,
                            color = cs.onSurface
                        )
                        Text(
                            text = hardwareStatus.nfcNote,
                            style = MaterialTheme.typography.bodySmall,
                            color = og.mutedText
                        )
                        Text(
                            text = hardwareStatus.gestureNote,
                            style = MaterialTheme.typography.bodySmall,
                            color = og.mutedText
                        )
                    }
                }
                StatusBadge(
                    label = hardwareStatus.nfcStatus.label,
                    tone = when (hardwareStatus.nfcStatus) {
                        NfcHardwareStatus.AVAILABLE_ENABLED -> StatusTone.SUCCESS
                        NfcHardwareStatus.AVAILABLE_DISABLED -> StatusTone.WARNING
                        NfcHardwareStatus.NOT_PRESENT -> StatusTone.NEUTRAL
                    }
                )
            }
        }
    }
}
