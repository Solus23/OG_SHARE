package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.core.bridge.DesktopBridgeCatalog
import com.example.core.bridge.WebReceiverSession
import com.example.ui.components.NeoCard
import com.example.ui.components.NeoInsetPanel
import com.example.ui.components.OgPrimaryButton
import com.example.ui.components.OgSectionHeader
import com.example.ui.components.QrCodeView
import com.example.ui.components.StatusBadge
import com.example.ui.components.StatusTone
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.OgTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun DesktopBridgeSection(
    activeWebSession: WebReceiverSession?,
    onCreateWebSession: () -> Unit,
    onDismissWebSession: () -> Unit,
    onCopyNotice: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val og = OgTheme.colors
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("desktop_bridge_section"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        OgSectionHeader(
            title = "Desktop & Browser Bridge",
            badge = "BRIDGE",
            badgeTone = StatusTone.INFO
        )

        NeoCard(modifier = Modifier.fillMaxWidth()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Language,
                    contentDescription = null,
                    tint = og.cyan
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Cross-Platform Companions & Web Receiver",
                        style = MaterialTheme.typography.titleSmall,
                        color = cs.onSurface
                    )
                    Text(
                        text = "No fabricated download links — desktop installers build in external CI",
                        style = MaterialTheme.typography.bodySmall,
                        color = og.mutedText
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DesktopBridgeCatalog.targets.forEach { target ->
                    NeoInsetPanel(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${target.platform} · ${target.packaging}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = cs.onSurface
                                )
                                Text(
                                    text = "${target.materialSystem} — ${target.honestNote}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = og.mutedText
                                )
                            }
                            StatusBadge(
                                label = target.statusBadge,
                                tone = if (target.statusBadge == "SESSION READY") StatusTone.SUCCESS else StatusTone.WARNING
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            OgPrimaryButton(
                text = "Create Web Receiver Session",
                icon = Icons.Filled.QrCode2,
                onClick = onCreateWebSession,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("web_bridge_create_btn")
            )
        }
    }

    if (activeWebSession != null) {
        val expiresAt = remember(activeWebSession.expiresAtEpochSec) {
            SimpleDateFormat("HH:mm", Locale.getDefault())
                .format(Date(activeWebSession.expiresAtEpochSec * 1000L))
        }
        AlertDialog(
            onDismissRequest = onDismissWebSession,
            containerColor = cs.surface,
            title = { Text("Browser Receiver Session", color = cs.onSurface) },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    QrCodeView(payload = activeWebSession.shareUrl, size = 190.dp)
                    StatusBadge(
                        label = "EXPIRES $expiresAt · 96-BIT TOKEN",
                        tone = StatusTone.INFO
                    )
                    Text(
                        text = if (activeWebSession.lanHost != null) {
                            "LAN session link (auto-expires; strict CSP & nosniff headers)"
                        } else {
                            "Connect to Wi-Fi for a direct LAN URL (zero cloud relay)"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = og.mutedText
                    )
                    Text(
                        text = activeWebSession.shareUrl,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMono),
                        color = og.cyan
                    )
                    TextButton(
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            if (cm != null) {
                                cm.setPrimaryClip(ClipData.newPlainText("OG Share Web Receiver", activeWebSession.shareUrl))
                                onCopyNotice("Browser receiver link copied")
                            } else {
                                onCopyNotice("Clipboard unavailable on this profile")
                            }
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.size(6.dp))
                        Text("Copy Link")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = onDismissWebSession) {
                    Text("Close")
                }
            }
        )
    }
}
