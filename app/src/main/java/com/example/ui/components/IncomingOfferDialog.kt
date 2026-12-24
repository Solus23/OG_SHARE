package com.example.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.discovery.NearbyPeerRecord
import com.example.core.sharing.NearbyShareOffer
import com.example.core.sharing.NearbySharePolicy
import com.example.data.local.LibraryEntryEntity
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.OgTheme

@Composable
fun IncomingOfferDialog(
    offer: NearbyShareOffer,
    onAccept: () -> Unit,
    onDecline: () -> Unit
) {
    val og = OgTheme.colors
    val cs = MaterialTheme.colorScheme

    AlertDialog(
        onDismissRequest = onDecline,
        containerColor = cs.surface,
        icon = {
            Icon(
                imageVector = Icons.Filled.VerifiedUser,
                contentDescription = null,
                tint = if (offer.isPeerTrusted) og.success else og.warning,
                modifier = Modifier.size(28.dp)
            )
        },
        title = {
            Text(
                text = "Incoming Share Request",
                style = MaterialTheme.typography.titleLarge,
                color = cs.onSurface
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                NeoInsetPanel(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(12.dp)) {
                    Text(
                        text = offer.peerDisplayName,
                        style = MaterialTheme.typography.titleMedium,
                        color = cs.onSurface
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "${NearbySharePolicy.formatPlatformBadge(offer.peerPlatform)} · ${if (offer.isPeerTrusted) "TRUSTED PEER" else "UNKNOWN PEER"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (offer.isPeerTrusted) og.success else og.warning
                    )
                    if (offer.peerFingerprintPrefix.isNotBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "FP ${offer.peerFingerprintPrefix}",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMono),
                            color = og.mutedText
                        )
                    }
                    if (offer.sasCode.isNotBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "SAS CODE: ${offer.sasCode}",
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMono),
                            color = og.cyan
                        )
                    }
                }
                Text(
                    text = "${offer.fileNames.size} item(s) · ${formatBytes(offer.totalSizeBytes)}",
                    style = MaterialTheme.typography.labelLarge,
                    color = cs.onSurface
                )
                offer.fileNames.take(4).forEach { name ->
                    Text(
                        text = "• $name",
                        style = MaterialTheme.typography.bodySmall,
                        color = og.mutedText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        },
        confirmButton = {
            OgPrimaryButton(
                text = "Accept",
                icon = Icons.Filled.CheckCircle,
                onClick = onAccept,
                modifier = Modifier.testTag("offer_accept_btn")
            )
        },
        dismissButton = {
            OgSecondaryButton(
                text = "Decline",
                icon = Icons.Filled.Close,
                onClick = onDecline,
                modifier = Modifier.testTag("offer_decline_btn")
            )
        }
    )
}

@Composable
fun QuickSendPeerDialog(
    peer: NearbyPeerRecord,
    libraryEntries: List<LibraryEntryEntity>,
    onSendSelected: (List<LibraryEntryEntity>) -> Unit,
    onDismiss: () -> Unit
) {
    val og = OgTheme.colors
    val cs = MaterialTheme.colorScheme
    val selectedUris = remember { mutableStateListOf<String>() }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = cs.surface,
        title = {
            Text(
                text = "Send to ${peer.displayName}",
                style = MaterialTheme.typography.titleLarge,
                color = cs.onSurface
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                StatusBadge(
                    label = "${NearbySharePolicy.formatPlatformBadge(peer.platform)} · OSP v1.0",
                    tone = StatusTone.INFO
                )
                if (libraryEntries.isEmpty()) {
                    Text(
                        text = "Your Library is empty. Import photos, videos, or documents in the Library tab first.",
                        style = MaterialTheme.typography.bodySmall,
                        color = og.mutedText
                    )
                } else {
                    Text(
                        text = "Select files to prepare a transfer offer:",
                        style = MaterialTheme.typography.bodySmall,
                        color = og.mutedText
                    )
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(libraryEntries, key = { it.uriString }) { entry ->
                            val checked = entry.uriString in selectedUris
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clickable {
                                        if (checked) selectedUris.remove(entry.uriString)
                                        else selectedUris.add(entry.uriString)
                                    },
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = {
                                        if (it) selectedUris.add(entry.uriString)
                                        else selectedUris.remove(entry.uriString)
                                    }
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = entry.displayName,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = cs.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = formatBytes(entry.sizeBytes),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = og.mutedText
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            OgPrimaryButton(
                text = "Prepare Offer",
                icon = Icons.Filled.Send,
                enabled = selectedUris.isNotEmpty(),
                onClick = {
                    onSendSelected(libraryEntries.filter { it.uriString in selectedUris })
                },
                modifier = Modifier.testTag("quick_send_confirm_btn")
            )
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
