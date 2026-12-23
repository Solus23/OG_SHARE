package com.example.ui.components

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PhoneIphone
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.discovery.NearbyPeerRecord
import com.example.core.sharing.NearbySharePolicy
import com.example.ui.theme.OgTheme

@Composable
fun NearbyAvatarStrip(
    peers: List<NearbyPeerRecord>,
    onSelectPeer: (NearbyPeerRecord) -> Unit,
    modifier: Modifier = Modifier
) {
    val og = OgTheme.colors
    val cs = MaterialTheme.colorScheme

    NeoCard(
        modifier = modifier
            .fillMaxWidth()
            .testTag("nearby_avatar_section"),
        contentPadding = PaddingValues(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Quick Phone-to-Phone Send",
                    style = MaterialTheme.typography.titleMedium,
                    color = cs.onSurface
                )
                Text(
                    text = "Tap a nearby peer avatar to send via OSP v1.0 (Android ↔ iOS compatible)",
                    style = MaterialTheme.typography.bodySmall,
                    color = og.mutedText
                )
            }
            StatusBadge(
                label = if (peers.isEmpty()) "0 PEERS" else "${peers.size} READY",
                tone = if (peers.isEmpty()) StatusTone.NEUTRAL else StatusTone.SUCCESS
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        if (peers.isEmpty()) {
            NeoInsetPanel(modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(12.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Send,
                        contentDescription = null,
                        tint = og.mutedText,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "No nearby phones detected yet. Avatars appear only for real discovered LAN or manual peers.",
                        style = MaterialTheme.typography.bodySmall,
                        color = og.mutedText
                    )
                }
            }
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                items(peers, key = { it.deviceId }) { peer ->
                    val isApple = peer.platform.lowercase().contains("ios") ||
                        peer.platform.lowercase().contains("ipad")
                    val ringColor = if (peer.isOnline) og.cyan else og.mutedText.copy(alpha = 0.4f)

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .width(76.dp)
                            .clip(MaterialTheme.shapes.medium)
                            .clickable { onSelectPeer(peer) }
                            .padding(vertical = 4.dp)
                            .testTag("nearby_avatar_${peer.deviceId}")
                    ) {
                        Box(
                            modifier = Modifier
                                .size(56.dp)
                                .clip(CircleShape)
                                .background(og.inset)
                                .border(width = 2.dp, color = ringColor, shape = CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = when {
                                    isApple -> Icons.Filled.PhoneIphone
                                    peer.platform.lowercase() == "android" -> Icons.Filled.PhoneAndroid
                                    else -> Icons.Filled.Devices
                                },
                                contentDescription = "Send to ${peer.displayName}",
                                tint = ringColor,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = peer.displayName,
                            style = MaterialTheme.typography.labelMedium,
                            color = cs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = NearbySharePolicy.formatPlatformBadge(peer.platform),
                            style = MaterialTheme.typography.labelSmall,
                            color = og.mutedText,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}
