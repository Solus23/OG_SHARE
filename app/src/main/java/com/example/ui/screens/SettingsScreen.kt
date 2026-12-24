package com.example.ui.screens

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.ecosystem.AutomationRuleState
import com.example.core.ecosystem.HardwareEcosystemStatus
import com.example.core.ecosystem.SmartShareSuggestion
import com.example.core.engine.HyperSplitPlanner
import com.example.core.interactions.SharingInteractionSettings
import com.example.core.tapconnect.HardwareCapabilitySnapshot
import com.example.core.tapconnect.InteractionSelection
import com.example.core.platform.AccessCenterEntry
import com.example.core.platform.DeviceRenderingCapabilities
import com.example.core.platform.PermissionStatus
import com.example.core.protocol.OspDeviceAdvertisement
import com.example.core.protocol.OspProtocol
import com.example.core.security.CryptoSelfCheckResult
import com.example.core.security.DeviceIdentityInfo
import com.example.data.local.OgPreferences
import com.example.data.local.TrustedDeviceEntity
import com.example.ui.components.NeoCard
import com.example.ui.components.NeoInsetPanel
import com.example.ui.components.OgSectionHeader
import com.example.ui.components.StatusBadge
import com.example.ui.components.StatusTone
import com.example.ui.components.formatBytes
import com.example.ui.theme.AccentPreset
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.OgTheme
import com.example.ui.theme.ThemeMode

@Composable
fun SettingsScreen(
    prefs: OgPreferences,
    capabilities: DeviceRenderingCapabilities,
    permissions: List<AccessCenterEntry>,
    trustedDevices: List<TrustedDeviceEntity>,
    deviceIdentity: DeviceIdentityInfo,
    cryptoSelfCheck: CryptoSelfCheckResult?,
    onRotateIdentityKey: () -> Unit,
    onRunCryptoSelfCheck: () -> Unit,
    onCopyNotice: (String) -> Unit,
    onRefreshPermissions: () -> Unit,
    onSetThemeMode: (ThemeMode) -> Unit,
    onSetAccentPreset: (AccentPreset) -> Unit,
    onSetHighContrast: (Boolean) -> Unit,
    onSetReducedMotion: (Boolean) -> Unit,
    onSetFloatingIslands: (Boolean) -> Unit,
    onSetRequireApproval: (Boolean) -> Unit,
    onSetVisibleOnLan: (Boolean) -> Unit,
    onSetChunkSize: (Long) -> Unit,
    onSetMaxStreams: (Int) -> Unit,
    onSetDeviceName: (String) -> Unit,
    onSetDeviceRevoked: (String, Boolean) -> Unit,
    onDeleteTrustedDevice: (String) -> Unit,
    smartSharingConsent: Boolean,
    smartSuggestions: List<SmartShareSuggestion>,
    remoteAccessEnabled: Boolean,
    automationRules: List<AutomationRuleState>,
    hardwareEcosystemStatus: HardwareEcosystemStatus,
    ecosystemRelayNote: String?,
    onToggleSmartSharingConsent: (Boolean) -> Unit,
    onToggleRemoteAccess: (Boolean) -> Unit,
    onToggleAutomationRule: (String, Boolean) -> Unit,
    onValidateEcosystemRelayUrl: (String) -> Unit,
    interactionSettings: SharingInteractionSettings,
    physicalCapabilities: HardwareCapabilitySnapshot,
    interactionSelection: InteractionSelection,
    onUpdateInteractionSettings: (SharingInteractionSettings) -> Unit,
    modifier: Modifier = Modifier
) {
    val og = OgTheme.colors
    val cs = MaterialTheme.colorScheme
    var nameDraft by remember(prefs.deviceName) { mutableStateOf(prefs.deviceName) }
    var showSpec by remember { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        onRefreshPermissions()
    }

    val sampleAdJson = remember(prefs.deviceId, prefs.deviceName) {
        OspProtocol.advertisementToJson(
            OspDeviceAdvertisement(
                deviceId = prefs.deviceId.ifBlank { "initializing" },
                displayName = prefs.deviceName.ifBlank { "Android Device" },
                osVersion = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
            )
        )
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("settings_list"),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 120.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = stringResource(R.string.settings_title),
                        style = MaterialTheme.typography.headlineLarge,
                        color = cs.onBackground
                    )
                    Text(
                        text = stringResource(R.string.settings_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = og.mutedText
                    )
                }
                StatusBadge(label = "v1.0.0", tone = StatusTone.INFO)
            }
        }

        // 1. Appearance
        item { OgSectionHeader(title = stringResource(R.string.settings_appearance)) }
        item {
            NeoCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "Theme Mode",
                    style = MaterialTheme.typography.labelLarge,
                    color = cs.onSurface
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        ThemeMode.DARK_AMOLED to "AMOLED",
                        ThemeMode.LIGHT to "Light",
                        ThemeMode.SYSTEM to "System"
                    ).forEach { (mode, label) ->
                        val selected = prefs.themeMode == mode
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (selected) cs.primary else og.inset)
                                .border(
                                    1.dp,
                                    if (selected) og.cyan.copy(alpha = 0.6f) else cs.outlineVariant,
                                    RoundedCornerShape(14.dp)
                                )
                                .clickable { onSetThemeMode(mode) }
                                .testTag("theme_${mode.name.lowercase()}"),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelLarge,
                                color = if (selected) cs.onPrimary else cs.onSurface
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = "Accent Preset",
                    style = MaterialTheme.typography.labelLarge,
                    color = cs.onSurface
                )
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AccentPreset.entries.forEach { preset ->
                        val selected = prefs.accentPreset == preset
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (selected) preset.darkPrimary else og.inset)
                                .border(
                                    width = if (selected) 1.5.dp else 1.dp,
                                    color = if (selected) cs.onPrimary.copy(alpha = 0.7f) else preset.darkPrimary.copy(alpha = 0.45f),
                                    shape = RoundedCornerShape(14.dp)
                                )
                                .clickable { onSetAccentPreset(preset) }
                                .testTag("accent_${preset.name.lowercase()}"),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = preset.label,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (selected) {
                                    if (preset == AccentPreset.AMBER_PULSE) og.voidBackground else cs.onPrimary
                                } else cs.onSurface
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(14.dp))
                ToggleRow(
                    title = "High Contrast",
                    subtitle = "Strengthens borders, text luminance, and chrome separation",
                    checked = prefs.highContrast,
                    onCheckedChange = onSetHighContrast,
                    testTag = "toggle_high_contrast"
                )
                Spacer(modifier = Modifier.height(10.dp))
                ToggleRow(
                    title = "Reduced Motion",
                    subtitle = "Disables pulsing island animations and spring transitions",
                    checked = prefs.reducedMotion,
                    onCheckedChange = onSetReducedMotion,
                    testTag = "toggle_reduced_motion"
                )
                Spacer(modifier = Modifier.height(10.dp))
                ToggleRow(
                    title = "Floating Island Presentation",
                    subtitle = "Renders the Three Islands as rounded floating capsules in-app",
                    checked = prefs.floatingIslands,
                    onCheckedChange = onSetFloatingIslands,
                    testTag = "toggle_floating_islands"
                )
            }
        }

        // 2. Full 5-Group Access Center (MEDIA, FILES, NEARBY, OTHER, PRIVACY)
        item {
            AccessCenterSection(
                permissions = permissions,
                onRequestPermission = { perm -> permissionLauncher.launch(perm) }
            )
        }

        // 3. Devices & Trust
        item { OgSectionHeader(title = stringResource(R.string.settings_devices)) }
        item {
            NeoCard(modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = nameDraft,
                    onValueChange = { nameDraft = it },
                    label = { Text("Device Display Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    trailingIcon = {
                        TextButton(onClick = { onSetDeviceName(nameDraft) }) {
                            Text("Save")
                        }
                    }
                )
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = "Trusted Devices (${trustedDevices.size})",
                    style = MaterialTheme.typography.labelLarge,
                    color = cs.onSurface
                )
                Spacer(modifier = Modifier.height(6.dp))
                if (trustedDevices.isEmpty()) {
                    Text(
                        text = "No paired devices yet. Paste an OSP URI in Discover to add a device.",
                        style = MaterialTheme.typography.bodySmall,
                        color = og.mutedText
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        trustedDevices.forEach { dev ->
                            NeoInsetPanel(
                                modifier = Modifier.fillMaxWidth(),
                                contentPadding = PaddingValues(10.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = dev.displayName,
                                            style = MaterialTheme.typography.labelLarge,
                                            color = cs.onSurface
                                        )
                                        Text(
                                            text = "ID ${dev.deviceId.take(8)} · ${if (dev.isRevoked) "REVOKED" else if (dev.verifiedViaSas) "SAS VERIFIED" else "QR PAIRED"}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (dev.isRevoked) og.error else og.success
                                        )
                                        if (dev.publicKeyFingerprint.isNotBlank()) {
                                            Text(
                                                text = "FP ${dev.publicKeyFingerprint.take(12).uppercase()}",
                                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMono),
                                                color = og.mutedText
                                            )
                                        }
                                    }
                                    IconButton(
                                        onClick = { onSetDeviceRevoked(dev.deviceId, !dev.isRevoked) }
                                    ) {
                                        Icon(
                                            imageVector = if (dev.isRevoked) Icons.Filled.CheckCircle else Icons.Filled.Block,
                                            contentDescription = if (dev.isRevoked) "Restore trust" else "Revoke trust",
                                            tint = if (dev.isRevoked) og.success else og.warning
                                        )
                                    }
                                    IconButton(onClick = { onDeleteTrustedDevice(dev.deviceId) }) {
                                        Icon(
                                            imageVector = Icons.Filled.DeleteOutline,
                                            contentDescription = stringResource(R.string.action_delete),
                                            tint = og.error
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 4. Privacy & Security
        item { OgSectionHeader(title = stringResource(R.string.settings_privacy)) }
        item {
            NeoCard(modifier = Modifier.fillMaxWidth()) {
                ToggleRow(
                    title = "Explicit Approval Gate",
                    subtitle = "Require confirmation on incoming share requests",
                    checked = prefs.requireApproval,
                    onCheckedChange = onSetRequireApproval,
                    testTag = "toggle_approval_gate"
                )
                Spacer(modifier = Modifier.height(10.dp))
                ToggleRow(
                    title = "Visible on Local Network",
                    subtitle = "Advertise OSP presence via mDNS when scanning",
                    checked = prefs.visibleOnLan,
                    onCheckedChange = onSetVisibleOnLan,
                    testTag = "toggle_lan_visible"
                )
                Spacer(modifier = Modifier.height(10.dp))
                NeoInsetPanel(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(10.dp)) {
                    Text(
                        text = "Security Posture: EC P-256 identity key in AndroidKeyStore · Zero secrets in discovery or DataStore · Safe filename sanitizer active · TLS 1.3 policy enforced (live LAN sockets active).",
                        style = MaterialTheme.typography.bodySmall,
                        color = og.mutedText
                    )
                }
            }
        }

        // 4b. Identity & Protocol Security (M5)
        item {
            SecuritySection(
                identity = deviceIdentity,
                selfCheck = cryptoSelfCheck,
                onRotateKey = onRotateIdentityKey,
                onRunSelfCheck = onRunCryptoSelfCheck,
                onCopyNotice = onCopyNotice
            )
        }

        // 5. Performance (HyperSplit / HyperFlow Preferences)
        item { OgSectionHeader(title = stringResource(R.string.settings_performance)) }
        item {
            NeoCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "HyperSplit Chunk Size",
                    style = MaterialTheme.typography.labelLarge,
                    color = cs.onSurface
                )
                Spacer(modifier = Modifier.height(8.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(HyperSplitPlanner.supportedChunkSizesBytes) { chunkSize ->
                        val selected = prefs.chunkSizeBytes == chunkSize
                        Box(
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (selected) cs.primary else og.inset)
                                .border(
                                    1.dp,
                                    if (selected) og.cyan.copy(alpha = 0.6f) else cs.outlineVariant,
                                    RoundedCornerShape(12.dp)
                                )
                                .clickable { onSetChunkSize(chunkSize) }
                                .padding(horizontal = 14.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = formatBytes(chunkSize),
                                style = MaterialTheme.typography.labelLarge,
                                color = if (selected) cs.onPrimary else cs.onSurface
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "HyperFlow Max Streams",
                            style = MaterialTheme.typography.labelLarge,
                            color = cs.onSurface
                        )
                        Text(
                            text = "HyperFlow concurrent stream limit (1–16)",
                            style = MaterialTheme.typography.bodySmall,
                            color = og.mutedText
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { onSetMaxStreams(prefs.maxHyperFlowStreams - 1) },
                            enabled = prefs.maxHyperFlowStreams > 1
                        ) {
                            Icon(Icons.Filled.Remove, contentDescription = "Decrease streams")
                        }
                        Text(
                            text = prefs.maxHyperFlowStreams.toString(),
                            style = MaterialTheme.typography.titleLarge.copy(fontFamily = JetBrainsMono),
                            color = og.cyan
                        )
                        IconButton(
                            onClick = { onSetMaxStreams(prefs.maxHyperFlowStreams + 1) },
                            enabled = prefs.maxHyperFlowStreams < 16
                        ) {
                            Icon(Icons.Filled.Add, contentDescription = "Increase streams")
                        }
                    }
                }
            }
        }

        // 5b. Separate Installable Editions & Hardware Profile
        item {
            EditionCatalogSection(capabilities = capabilities)
        }

        // 6. Advanced & Protocol Viewer
        item { OgSectionHeader(title = stringResource(R.string.settings_advanced)) }
        item {
            NeoCard(
                onClick = { showSpec = !showSpec },
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Code,
                            contentDescription = null,
                            tint = og.cyan
                        )
                        Column {
                            Text(
                                text = "OSP v${OspProtocol.PROTOCOL_VERSION} Device Advertisement",
                                style = MaterialTheme.typography.labelLarge,
                                color = cs.onSurface
                            )
                            Text(
                                text = "Tap to inspect live serialized discovery JSON",
                                style = MaterialTheme.typography.bodySmall,
                                color = og.mutedText
                            )
                        }
                    }
                    StatusBadge(label = if (showSpec) "HIDE" else "VIEW", tone = StatusTone.INFO)
                }

                AnimatedVisibility(visible = showSpec) {
                    NeoInsetPanel(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp),
                        contentPadding = PaddingValues(12.dp)
                    ) {
                        Text(
                            text = sampleAdJson,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMono),
                            color = og.cyan
                        )
                    }
                }
            }
        }

        item {
            NeoCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "Platform & Compatibility Matrix",
                    style = MaterialTheme.typography.titleMedium,
                    color = cs.onSurface
                )
                Spacer(modifier = Modifier.height(8.dp))
                CompatRow("Android (Kotlin/Compose)", "v1.0.0 CORE", StatusTone.SUCCESS)
                Spacer(modifier = Modifier.height(6.dp))
                CompatRow("Ref Device: Galaxy A14 5G", "TARGET SPEC", StatusTone.INFO)
                Spacer(modifier = Modifier.height(6.dp))
                CompatRow("iOS / iPadOS", "PLANNED", StatusTone.NEUTRAL)
                Spacer(modifier = Modifier.height(6.dp))
                CompatRow("Windows / macOS / Linux", "PLANNED", StatusTone.NEUTRAL)
                Spacer(modifier = Modifier.height(6.dp))
                CompatRow("Web Portal (Static/Vercel)", "PORTAL READY", StatusTone.INFO)
            }
        }

        // 7. M12 Advanced Ecosystem Features
        item {
            EcosystemSection(
                smartSharingConsent = smartSharingConsent,
                smartSuggestions = smartSuggestions,
                remoteAccessEnabled = remoteAccessEnabled,
                automationRules = automationRules,
                hardwareStatus = hardwareEcosystemStatus,
                relayValidationNote = ecosystemRelayNote,
                onToggleSmartSharingConsent = onToggleSmartSharingConsent,
                onToggleRemoteAccess = onToggleRemoteAccess,
                onToggleAutomationRule = onToggleAutomationRule,
                onValidateRelayUrl = onValidateEcosystemRelayUrl
            )
        }

        // 8. M13 Signature Animations & Motion Policy
        item {
            AnimationsSection(
                reducedMotion = prefs.reducedMotion,
                effectsDowngraded = capabilities.shouldReduceEffectsNow
            )
        }

        // 9. M14 Security, Compatibility & QA Readiness Matrix
        item {
            QaReadinessSection()
        }

        // 10. M15 Release & Intelligent Download Centre
        item {
            ReleaseCentreSection(
                androidApiLevel = capabilities.sdkInt,
                isLowRam = capabilities.isLowRamDevice,
                isHighPerformanceGpu = capabilities.supportsAgslShaders
            )
        }

        // 11. Universal Physical Connection & Sharing Interactions Settings
        item {
            SharingInteractionsSection(
                settings = interactionSettings,
                capabilities = physicalCapabilities,
                selection = interactionSelection,
                onUpdateSettings = onUpdateInteractionSettings
            )
        }
    }
}

@Composable
private fun ToggleRow(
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

@Composable
private fun CompatRow(label: String, status: String, tone: StatusTone) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface
        )
        StatusBadge(label = status, tone = tone)
    }
}
