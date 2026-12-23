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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.core.interactions.SharingInteractionSettings
import com.example.core.motion.MotionProfile
import com.example.core.motion.OgMotionCatalog
import com.example.core.tapconnect.HardwareCapabilitySnapshot
import com.example.core.tapconnect.InteractionSelection
import com.example.ui.components.NeoCard
import com.example.ui.components.NeoInsetPanel
import com.example.ui.components.OgSectionHeader
import com.example.ui.components.StatusBadge
import com.example.ui.components.StatusTone
import com.example.ui.theme.OgTheme

@Composable
fun SharingInteractionsSection(
    settings: SharingInteractionSettings,
    capabilities: HardwareCapabilitySnapshot,
    selection: InteractionSelection,
    onUpdateSettings: (SharingInteractionSettings) -> Unit,
    modifier: Modifier = Modifier
) {
    val og = OgTheme.colors
    val cs = MaterialTheme.colorScheme

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("sharing_interactions_section"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        OgSectionHeader(
            title = "Sharing Interactions",
            badge = "TAP · GRAVITY · MOTION",
            badgeTone = StatusTone.INFO
        )

        NeoCard(modifier = Modifier.fillMaxWidth()) {
            InteractionToggle(
                title = "OG TapConnect",
                subtitle = "Proximity introduction (requires OG Secure handshake)",
                checked = settings.tapConnectEnabled,
                onCheckedChange = { onUpdateSettings(settings.copy(tapConnectEnabled = it)) },
                testTag = "interaction_tapconnect_switch"
            )
            Spacer(modifier = Modifier.height(8.dp))
            InteractionToggle(
                title = "NFC-Assisted Pairing",
                subtitle = if (capabilities.nfcAvailable) "NFC hardware detected (${if (capabilities.nfcEnabled) "ON" else "OFF"})" else "No NFC radio on device — QR fallback active",
                checked = settings.nfcPairingEnabled,
                onCheckedChange = { onUpdateSettings(settings.copy(nfcPairingEnabled = it)) },
                testTag = "interaction_nfc_switch"
            )
            Spacer(modifier = Modifier.height(8.dp))
            InteractionToggle(
                title = "OG EdgeDrop",
                subtitle = "Bidirectional Phone ↔ Computer edge handoff",
                checked = settings.edgeDropEnabled,
                onCheckedChange = { onUpdateSettings(settings.copy(edgeDropEnabled = it)) },
                testTag = "interaction_edgedrop_switch"
            )
            Spacer(modifier = Modifier.height(8.dp))
            InteractionToggle(
                title = "OG Gravity",
                subtitle = "Long-press magnetic drag-to-share interaction",
                checked = settings.ogGravityEnabled,
                onCheckedChange = { onUpdateSettings(settings.copy(ogGravityEnabled = it)) },
                testTag = "interaction_gravity_switch"
            )
            Spacer(modifier = Modifier.height(8.dp))
            InteractionToggle(
                title = "Brand-Aware Animations",
                subtitle = "Manufacturer-inspired OG Share UI styles (not native OS animations)",
                checked = settings.brandAwareAnimations,
                onCheckedChange = { onUpdateSettings(settings.copy(brandAwareAnimations = it)) },
                testTag = "interaction_brand_switch"
            )
            Spacer(modifier = Modifier.height(8.dp))
            InteractionToggle(
                title = "Haptic Feedback & Sound",
                subtitle = "Gentle feedback on proximity, snap, and verified completion",
                checked = settings.hapticFeedbackEnabled,
                onCheckedChange = { onUpdateSettings(settings.copy(hapticFeedbackEnabled = it)) },
                testTag = "interaction_haptic_switch"
            )
            Spacer(modifier = Modifier.height(8.dp))
            InteractionToggle(
                title = "Trusted-Device Quick Handle",
                subtitle = "Never bypasses OG Secure authentication or unknown-peer prompts",
                checked = settings.autoAcceptTrustedOnly,
                onCheckedChange = { onUpdateSettings(settings.copy(autoAcceptTrustedOnly = it)) },
                testTag = "interaction_trusted_switch"
            )

            Spacer(modifier = Modifier.height(12.dp))
            Text(
                text = "Motion Profile (${OgMotionCatalog.primitives.size} primitives)",
                style = MaterialTheme.typography.labelLarge,
                color = cs.onSurface
            )
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MotionProfile.entries.forEach { profile ->
                    val selected = profile == settings.motionProfile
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
                            .clickable { onUpdateSettings(settings.copy(motionProfile = profile)) }
                            .padding(horizontal = 8.dp)
                            .testTag("motion_profile_${profile.name.lowercase()}"),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = profile.label,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (selected) cs.onPrimary else cs.onSurface
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            NeoInsetPanel(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(10.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Best Method: ${selection.primaryMethod.label}",
                            style = MaterialTheme.typography.labelMedium,
                            color = cs.onSurface
                        )
                        StatusBadge(
                            label = if (selection.isFallback) "FALLBACK" else "OPTIMAL",
                            tone = if (selection.isFallback) StatusTone.WARNING else StatusTone.SUCCESS
                        )
                    }
                    Text(
                        text = selection.explanation,
                        style = MaterialTheme.typography.bodySmall,
                        color = og.mutedText
                    )
                    Text(
                        text = "Hardware: Wi-Fi Direct=${if (capabilities.wifiDirectSupported) "Yes" else "No"} · Wi-Fi Aware=${if (capabilities.wifiAwareSupported) "Yes" else "No"} · BLE=${if (capabilities.bleSupported) "Yes" else "No"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = og.cyan
                    )
                }
            }
        }
    }
}

@Composable
private fun InteractionToggle(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    val cs = MaterialTheme.colorScheme
    val og = OgTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(text = title, style = MaterialTheme.typography.labelLarge, color = cs.onSurface)
            Text(text = subtitle, style = MaterialTheme.typography.bodySmall, color = og.mutedText)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}
