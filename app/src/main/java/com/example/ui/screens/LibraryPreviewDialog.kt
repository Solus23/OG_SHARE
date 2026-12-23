package com.example.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.local.LibraryCategory
import com.example.data.local.LibraryEntryEntity
import com.example.ui.components.NeoInsetPanel
import com.example.ui.components.OgPrimaryButton
import com.example.ui.components.OgSecondaryButton
import com.example.ui.components.StatusBadge
import com.example.ui.components.StatusTone
import com.example.ui.components.formatBytes
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.OgTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun LibraryPreviewDialog(
    entry: LibraryEntryEntity,
    onDismiss: () -> Unit,
    onPlanHyperSplit: () -> Unit,
    onMessage: (String) -> Unit
) {
    val og = OgTheme.colors
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val isVisual = entry.category == LibraryCategory.PHOTOS.name ||
        entry.category == LibraryCategory.VIDEOS.name
    val addedLabel = remember(entry.addedAtMs) {
        SimpleDateFormat("MMM d, yyyy · HH:mm", Locale.getDefault()).format(Date(entry.addedAtMs))
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = cs.surface,
        title = {
            Text(
                text = entry.displayName,
                style = MaterialTheme.typography.titleLarge,
                color = cs.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (isVisual) {
                    AsyncImage(
                        model = entry.uriString,
                        contentDescription = entry.displayName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(176.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(og.inset)
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(110.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(og.inset),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (entry.category == LibraryCategory.AUDIO.name) {
                                Icons.Filled.AudioFile
                            } else {
                                Icons.Filled.Description
                            },
                            contentDescription = null,
                            tint = og.cyan,
                            modifier = Modifier.size(44.dp)
                        )
                    }
                }

                NeoInsetPanel(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        StatusBadge(label = entry.category, tone = StatusTone.INFO)
                        if (entry.isFavorite) {
                            StatusBadge(label = "FAVORITE", tone = StatusTone.WARNING)
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Size: ${formatBytes(entry.sizeBytes)} · ${entry.mimeType}",
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurface
                    )
                    Text(
                        text = "Added: $addedLabel",
                        style = MaterialTheme.typography.bodySmall,
                        color = og.mutedText
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Filename sanitized · Zero broad storage permission",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMono),
                        color = og.success
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OgSecondaryButton(
                        text = "Open",
                        icon = Icons.AutoMirrored.Filled.OpenInNew,
                        onClick = {
                            launchViewIntent(context, entry, onMessage)
                        },
                        modifier = Modifier.weight(1f)
                    )
                    OgSecondaryButton(
                        text = "Share",
                        icon = Icons.Filled.Share,
                        onClick = {
                            launchShareIntent(context, entry, onMessage)
                        },
                        modifier = Modifier.weight(1f)
                    )
                }

                OgPrimaryButton(
                    text = "Plan & Verify in HyperSplit",
                    icon = Icons.Filled.VerifiedUser,
                    onClick = {
                        onPlanHyperSplit()
                        onDismiss()
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_close))
            }
        }
    )
}

private fun launchViewIntent(
    context: Context,
    entry: LibraryEntryEntity,
    onMessage: (String) -> Unit
) {
    runCatching {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse(entry.uriString), entry.mimeType)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(intent)
    }.onFailure {
        onMessage("No compatible viewer app found for ${entry.mimeType}")
    }
}

private fun launchShareIntent(
    context: Context,
    entry: LibraryEntryEntity,
    onMessage: (String) -> Unit
) {
    runCatching {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = entry.mimeType
            putExtra(Intent.EXTRA_STREAM, Uri.parse(entry.uriString))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Share ${entry.displayName}"))
    }.onFailure {
        onMessage("Unable to open Android share sheet")
    }
}
