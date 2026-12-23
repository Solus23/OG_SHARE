package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.core.protocol.OspFrameCodec
import com.example.core.protocol.OspMessageType
import com.example.core.security.CryptoSelfCheckResult
import com.example.core.security.DeviceIdentityInfo
import com.example.core.security.OspTlsConfig
import com.example.ui.components.NeoCard
import com.example.ui.components.NeoInsetPanel
import com.example.ui.components.OgPrimaryButton
import com.example.ui.components.OgSecondaryButton
import com.example.ui.components.OgSectionHeader
import com.example.ui.components.StatusBadge
import com.example.ui.components.StatusTone
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.OgTheme

@Composable
fun SecuritySection(
    identity: DeviceIdentityInfo,
    selfCheck: CryptoSelfCheckResult?,
    onRotateKey: () -> Unit,
    onRunSelfCheck: () -> Unit,
    onCopyNotice: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val og = OgTheme.colors
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    var showRotateDialog by remember { mutableStateOf(false) }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        OgSectionHeader(
            title = "Identity & Protocol Security",
            badge = "OSP v1.0",
            badgeTone = StatusTone.INFO
        )

        NeoCard(modifier = Modifier.fillMaxWidth().testTag("security_identity_card")) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Key,
                        contentDescription = null,
                        tint = og.cyan
                    )
                    Column {
                        Text(
                            text = "Device Identity Key",
                            style = MaterialTheme.typography.titleSmall,
                            color = cs.onSurface
                        )
                        Text(
                            text = "${identity.providerLabel} · ${identity.algorithm}",
                            style = MaterialTheme.typography.bodySmall,
                            color = og.mutedText
                        )
                    }
                }
                StatusBadge(label = "ACTIVE", tone = StatusTone.SUCCESS)
            }

            Spacer(modifier = Modifier.height(10.dp))

            NeoInsetPanel(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "PUBLIC KEY FINGERPRINT (SHA-256)",
                            style = MaterialTheme.typography.labelSmall,
                            color = og.mutedText
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = identity.shortFingerprint,
                            style = MaterialTheme.typography.titleMedium.copy(fontFamily = JetBrainsMono),
                            color = og.cyan
                        )
                    }
                    IconButton(
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            if (cm != null) {
                                cm.setPrimaryClip(
                                    ClipData.newPlainText("OG Share Fingerprint", identity.fingerprintSha256)
                                )
                                onCopyNotice("SHA-256 identity fingerprint copied")
                            } else {
                                onCopyNotice("Clipboard unavailable on this profile")
                            }
                        },
                        modifier = Modifier.testTag("security_copy_fingerprint_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ContentCopy,
                            contentDescription = "Copy SHA-256 identity fingerprint",
                            tint = og.cyan
                        )
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = identity.hardwareBackedNote,
                    style = MaterialTheme.typography.bodySmall,
                    color = og.mutedText
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OgPrimaryButton(
                    text = "Self-Check",
                    icon = Icons.Filled.VerifiedUser,
                    onClick = onRunSelfCheck,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("security_self_check_btn")
                )
                OgSecondaryButton(
                    text = "Rotate Key",
                    icon = Icons.Filled.Refresh,
                    onClick = { showRotateDialog = true },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("security_rotate_key_btn")
                )
            }

            AnimatedVisibility(visible = selfCheck != null) {
                val result = selfCheck
                if (result != null) {
                    NeoInsetPanel(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp)
                            .testTag("security_self_check_result"),
                        contentPadding = PaddingValues(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Local Crypto Self-Check",
                                style = MaterialTheme.typography.labelLarge,
                                color = cs.onSurface
                            )
                            StatusBadge(
                                label = if (result.passed) "PASS" else "CHECK",
                                tone = if (result.passed) StatusTone.SUCCESS else StatusTone.WARNING
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "LOCAL CHECK · NOT A REMOTE PEER",
                            style = MaterialTheme.typography.labelSmall,
                            color = og.mutedText
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        SecurityRow(
                            label = "ECDSA P-256 Sign / Verify",
                            status = if (result.signatureVerified) "VERIFIED" else "FAILED",
                            tone = if (result.signatureVerified) StatusTone.SUCCESS else StatusTone.ERROR
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        SecurityRow(
                            label = "Replay Nonce Rejection",
                            status = if (result.replayRejected) "BLOCKED" else "FAILED",
                            tone = if (result.replayRejected) StatusTone.SUCCESS else StatusTone.ERROR
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        SecurityRow(
                            label = "Platform TLS 1.3 Stack",
                            status = if (result.tls13Supported) "SUPPORTED" else "UNAVAILABLE",
                            tone = if (result.tls13Supported) StatusTone.SUCCESS else StatusTone.WARNING
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        SecurityRow(
                            label = "Sample 6-Digit SAS Code",
                            status = result.sasCodeSample,
                            tone = StatusTone.INFO
                        )
                    }
                }
            }
        }

        NeoCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Filled.Security,
                    contentDescription = null,
                    tint = og.cyan
                )
                Text(
                    text = "OSP v1.0 & OWASP MASVS Posture",
                    style = MaterialTheme.typography.titleSmall,
                    color = cs.onSurface
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            SecurityRow(
                label = "Protocol Frame Types",
                status = "${OspMessageType.entries.size} REGISTERED",
                tone = StatusTone.SUCCESS
            )
            Spacer(modifier = Modifier.height(6.dp))
            SecurityRow(
                label = "Transport Policy",
                status = "${OspTlsConfig.REQUIRED_PROTOCOL} ONLY (SOCKETS M6)",
                tone = StatusTone.INFO
            )
            Spacer(modifier = Modifier.height(6.dp))
            SecurityRow(
                label = "Max Control Frame Size",
                status = "${OspFrameCodec.MAX_FRAME_BYTES / 1024} KB",
                tone = StatusTone.SUCCESS
            )
            Spacer(modifier = Modifier.height(6.dp))
            SecurityRow(
                label = "Replay Protection Window",
                status = "${OspFrameCodec.MAX_CLOCK_SKEW_MS / 1000}S TTL",
                tone = StatusTone.SUCCESS
            )
            Spacer(modifier = Modifier.height(6.dp))
            SecurityRow(
                label = "Discovery Secrets Exposed",
                status = "ZERO",
                tone = StatusTone.SUCCESS
            )
        }
    }

    if (showRotateDialog) {
        AlertDialog(
            onDismissRequest = { showRotateDialog = false },
            title = { Text("Rotate Device Identity Key?") },
            text = {
                Text(
                    "Rotating replaces your local EC P-256 key pair in AndroidKeyStore. Previously paired peers will see a new SHA-256 fingerprint and must re-verify."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showRotateDialog = false
                        onRotateKey()
                    }
                ) {
                    Text("Rotate Key")
                }
            },
            dismissButton = {
                TextButton(onClick = { showRotateDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun SecurityRow(label: String, status: String, tone: StatusTone) {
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
