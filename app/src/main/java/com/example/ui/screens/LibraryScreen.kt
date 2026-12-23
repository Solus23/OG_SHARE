package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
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
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PermMedia
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material.icons.filled.ViewList
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.core.library.DeviceStorageSummary
import com.example.core.library.LibraryFilterTab
import com.example.core.library.LibraryQueryEngine
import com.example.core.library.LibrarySortOption
import com.example.core.library.LibraryViewMode
import com.example.data.local.LibraryCategory
import com.example.data.local.LibraryEntryEntity
import com.example.ui.components.NeoCard
import com.example.ui.components.NeoInsetPanel
import com.example.ui.components.OgEmptyStateCard
import com.example.ui.components.OgPrimaryButton
import com.example.ui.components.OgSecondaryButton
import com.example.ui.components.OgSectionHeader
import com.example.ui.components.StatusBadge
import com.example.ui.components.StatusTone
import com.example.ui.components.formatBytes
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.OgTheme

@Composable
fun LibraryScreen(
    entries: List<LibraryEntryEntity>,
    storageSummary: DeviceStorageSummary,
    onImportUris: (List<Uri>, LibraryCategory?) -> Unit,
    onToggleFavorite: (LibraryEntryEntity) -> Unit,
    onRemoveEntry: (LibraryEntryEntity) -> Unit,
    onMarkOpened: (LibraryEntryEntity) -> Unit,
    onPlanHyperSplit: (Uri) -> Unit,
    onBatchFavorite: (List<String>) -> Unit,
    onBatchRemove: (List<String>) -> Unit,
    onBatchPlanHyperSplit: (List<String>) -> Unit,
    onPostMessage: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val og = OgTheme.colors
    val cs = MaterialTheme.colorScheme
    var selectedTab by remember { mutableStateOf(LibraryFilterTab.PHOTOS) }
    val searchQueries = remember { mutableStateMapOf<LibraryFilterTab, String>() }
    val sortOrders = remember { mutableStateMapOf<LibraryFilterTab, LibrarySortOption>() }
    val viewModes = remember { mutableStateMapOf<LibraryFilterTab, LibraryViewMode>() }

    var selectionMode by remember { mutableStateOf(false) }
    var selectedUris by remember { mutableStateOf(setOf<String>()) }
    var previewEntry by remember { mutableStateOf<LibraryEntryEntity?>(null) }

    val currentQuery = searchQueries[selectedTab].orEmpty()
    val currentSort = sortOrders[selectedTab] ?: LibrarySortOption.NEWEST
    val currentViewMode = viewModes[selectedTab] ?: if (
        selectedTab == LibraryFilterTab.PHOTOS || selectedTab == LibraryFilterTab.VIDEOS
    ) LibraryViewMode.GRID else LibraryViewMode.LIST

    val photoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 12)
    ) { uris ->
        onImportUris(uris, null)
    }

    val documentPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        val forced = if (selectedTab == LibraryFilterTab.AUDIO) LibraryCategory.AUDIO else null
        onImportUris(uris, forced)
    }

    val filtered = remember(entries, selectedTab, currentQuery, currentSort) {
        LibraryQueryEngine.filterAndSort(entries, selectedTab, currentQuery, currentSort)
    }
    val importedBytes = remember(entries) { entries.sumOf { it.sizeBytes } }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 120.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = stringResource(R.string.library_title),
                        style = MaterialTheme.typography.headlineLarge,
                        color = cs.onBackground
                    )
                    Text(
                        text = stringResource(R.string.library_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = og.mutedText
                    )
                }
                StatusBadge(label = "${entries.size} ITEMS", tone = StatusTone.INFO)
            }
        }

        // Real StatFs Storage Awareness Card
        item {
            NeoCard(modifier = Modifier.fillMaxWidth().testTag("library_storage_card"), contentPadding = PaddingValues(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Storage,
                            contentDescription = null,
                            tint = og.cyan,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Device Storage",
                            style = MaterialTheme.typography.labelLarge,
                            color = cs.onSurface
                        )
                    }
                    Text(
                        text = "${formatBytes(storageSummary.freeBytes)} free",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMono),
                        color = og.success
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { storageSummary.usedFraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(RoundedCornerShape(4.dp)),
                    color = cs.primary,
                    trackColor = og.inset
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "${formatBytes(storageSummary.usedBytes)} / ${formatBytes(storageSummary.totalBytes)} used · Library indexed: ${formatBytes(importedBytes)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = og.mutedText
                )
            }
        }

        // Add Media / Files Buttons
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OgPrimaryButton(
                    text = stringResource(R.string.library_add_media),
                    icon = Icons.Filled.PermMedia,
                    onClick = {
                        val mediaType = when (selectedTab) {
                            LibraryFilterTab.VIDEOS -> ActivityResultContracts.PickVisualMedia.VideoOnly
                            LibraryFilterTab.PHOTOS -> ActivityResultContracts.PickVisualMedia.ImageOnly
                            else -> ActivityResultContracts.PickVisualMedia.ImageAndVideo
                        }
                        photoPicker.launch(PickVisualMediaRequest(mediaType))
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("library_add_media_btn")
                )
                OgSecondaryButton(
                    text = stringResource(R.string.library_add_file),
                    icon = Icons.Filled.FolderOpen,
                    onClick = {
                        val mime = if (selectedTab == LibraryFilterTab.AUDIO) {
                            arrayOf("audio/*")
                        } else {
                            arrayOf("*/*")
                        }
                        documentPicker.launch(mime)
                    },
                    modifier = Modifier
                        .weight(1f)
                        .testTag("library_add_file_btn")
                )
            }
        }

        // 6 Independent Tabs
        item {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(LibraryFilterTab.entries) { tab ->
                    val selected = tab == selectedTab
                    val count = LibraryQueryEngine.countForTab(entries, tab)
                    Row(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(16.dp))
                            .background(if (selected) cs.primary else cs.surface)
                            .border(
                                width = 1.dp,
                                color = if (selected) og.cyan.copy(alpha = 0.6f) else cs.outlineVariant,
                                shape = RoundedCornerShape(16.dp)
                            )
                            .clickable {
                                selectedTab = tab
                                selectedUris = emptySet()
                                selectionMode = false
                            }
                            .testTag(tab.tag)
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = tab.label,
                            style = MaterialTheme.typography.labelLarge,
                            color = if (selected) cs.onPrimary else cs.onSurface,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                        )
                        if (count > 0) {
                            Text(
                                text = count.toString(),
                                style = MaterialTheme.typography.labelSmall,
                                color = if (selected) og.cyan else og.mutedText
                            )
                        }
                    }
                }
            }
        }

        // Independent Search + Sort + Grid/List + Multi-Select Controls
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = currentQuery,
                    onValueChange = { searchQueries[selectedTab] = it },
                    placeholder = { Text("Search ${selectedTab.label.lowercase()}…") },
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    trailingIcon = {
                        if (currentQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQueries[selectedTab] = "" }) {
                                Icon(Icons.Filled.Close, contentDescription = "Clear search")
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("library_search_input")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(cs.surface)
                                .border(1.dp, cs.outlineVariant, RoundedCornerShape(12.dp))
                                .clickable {
                                    val values = LibrarySortOption.entries
                                    val next = values[(currentSort.ordinal + 1) % values.size]
                                    sortOrders[selectedTab] = next
                                }
                                .testTag("library_sort_btn")
                                .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Sort,
                                contentDescription = null,
                                tint = og.cyan,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = currentSort.label,
                                style = MaterialTheme.typography.labelLarge,
                                color = cs.onSurface
                            )
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = {
                                selectionMode = !selectionMode
                                if (!selectionMode) selectedUris = emptySet()
                            },
                            modifier = Modifier.testTag("library_multiselect_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.SelectAll,
                                contentDescription = "Toggle multi-select",
                                tint = if (selectionMode) og.cyan else og.mutedText
                            )
                        }
                        IconButton(
                            onClick = {
                                viewModes[selectedTab] = if (currentViewMode == LibraryViewMode.GRID) {
                                    LibraryViewMode.LIST
                                } else {
                                    LibraryViewMode.GRID
                                }
                            },
                            modifier = Modifier.testTag("library_viewmode_btn")
                        ) {
                            Icon(
                                imageVector = if (currentViewMode == LibraryViewMode.GRID) {
                                    Icons.Filled.ViewList
                                } else {
                                    Icons.Filled.GridView
                                },
                                contentDescription = "Switch grid or list view",
                                tint = cs.onSurface
                            )
                        }
                    }
                }
            }
        }

        // Batch Multi-Select Action Bar
        item {
            AnimatedVisibility(visible = selectionMode && selectedUris.isNotEmpty()) {
                NeoInsetPanel(
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "${selectedUris.size} selected",
                            style = MaterialTheme.typography.labelLarge,
                            color = og.cyan
                        )
                        Row {
                            IconButton(onClick = {
                                onBatchFavorite(selectedUris.toList())
                                selectionMode = false
                                selectedUris = emptySet()
                            }) {
                                Icon(Icons.Filled.Favorite, contentDescription = "Favorite selected", tint = og.warning)
                            }
                            IconButton(onClick = {
                                onBatchPlanHyperSplit(selectedUris.toList())
                                selectionMode = false
                                selectedUris = emptySet()
                            }) {
                                Icon(Icons.Filled.VerifiedUser, contentDescription = "Verify selected in HyperSplit", tint = og.success)
                            }
                            IconButton(onClick = {
                                onBatchRemove(selectedUris.toList())
                                selectionMode = false
                                selectedUris = emptySet()
                            }) {
                                Icon(Icons.Filled.DeleteOutline, contentDescription = "Remove selected", tint = og.error)
                            }
                        }
                    }
                }
            }
        }

        item {
            OgSectionHeader(
                title = selectedTab.label,
                badge = if (selectedTab == LibraryFilterTab.PHOTOS || selectedTab == LibraryFilterTab.VIDEOS)
                    "PHOTO PICKER" else "SAF",
                badgeTone = StatusTone.SUCCESS
            )
        }

        if (filtered.isEmpty()) {
            item {
                val emptyIcon = when (selectedTab) {
                    LibraryFilterTab.PHOTOS -> Icons.Filled.Image
                    LibraryFilterTab.VIDEOS -> Icons.Filled.VideoFile
                    LibraryFilterTab.AUDIO -> Icons.Filled.AudioFile
                    LibraryFilterTab.FILES -> Icons.Filled.Description
                    LibraryFilterTab.RECENT -> Icons.Filled.Schedule
                    LibraryFilterTab.FAVORITES -> Icons.Filled.FavoriteBorder
                }
                OgEmptyStateCard(
                    icon = emptyIcon,
                    title = if (currentQuery.isNotBlank()) "No matches for \"$currentQuery\"" else "No ${selectedTab.label.lowercase()} yet",
                    body = stringResource(R.string.library_empty_body)
                )
            }
        } else if (currentViewMode == LibraryViewMode.GRID) {
            val rows = filtered.chunked(2)
            items(rows) { rowItems ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    rowItems.forEach { entry ->
                        LibraryGridTile(
                            entry = entry,
                            selectionMode = selectionMode,
                            isSelected = entry.uriString in selectedUris,
                            onTap = {
                                if (selectionMode) {
                                    selectedUris = if (entry.uriString in selectedUris) {
                                        selectedUris - entry.uriString
                                    } else {
                                        selectedUris + entry.uriString
                                    }
                                } else {
                                    onMarkOpened(entry)
                                    previewEntry = entry
                                }
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (rowItems.size == 1) Spacer(modifier = Modifier.weight(1f))
                }
            }
        } else {
            items(filtered, key = { it.uriString }) { item ->
                LibraryEntryRow(
                    entry = item,
                    selectionMode = selectionMode,
                    isSelected = item.uriString in selectedUris,
                    onTap = {
                        if (selectionMode) {
                            selectedUris = if (item.uriString in selectedUris) {
                                selectedUris - item.uriString
                            } else {
                                selectedUris + item.uriString
                            }
                        } else {
                            onMarkOpened(item)
                            previewEntry = item
                        }
                    },
                    onToggleFavorite = { onToggleFavorite(item) },
                    onRemove = { onRemoveEntry(item) },
                    onPlanHyperSplit = { onPlanHyperSplit(Uri.parse(item.uriString)) }
                )
            }
        }
    }

    previewEntry?.let { entry ->
        LibraryPreviewDialog(
            entry = entry,
            onDismiss = { previewEntry = null },
            onPlanHyperSplit = { onPlanHyperSplit(Uri.parse(entry.uriString)) },
            onMessage = onPostMessage
        )
    }
}

@Composable
private fun LibraryGridTile(
    entry: LibraryEntryEntity,
    selectionMode: Boolean,
    isSelected: Boolean,
    onTap: () -> Unit,
    modifier: Modifier = Modifier
) {
    val og = OgTheme.colors
    val cs = MaterialTheme.colorScheme
    val isVisual = entry.category == LibraryCategory.PHOTOS.name ||
        entry.category == LibraryCategory.VIDEOS.name

    NeoCard(
        onClick = onTap,
        modifier = modifier,
        contentPadding = PaddingValues(8.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(112.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(og.inset)
        ) {
            if (isVisual) {
                AsyncImage(
                    model = entry.uriString,
                    contentDescription = entry.displayName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            } else {
                Icon(
                    imageVector = if (entry.category == LibraryCategory.AUDIO.name) {
                        Icons.Filled.AudioFile
                    } else Icons.Filled.Description,
                    contentDescription = null,
                    tint = og.cyan,
                    modifier = Modifier
                        .size(34.dp)
                        .align(Alignment.Center)
                )
            }
            if (selectionMode) {
                Icon(
                    imageVector = if (isSelected) Icons.Filled.CheckBox else Icons.Filled.CheckBoxOutlineBlank,
                    contentDescription = "Select item",
                    tint = if (isSelected) og.cyan else cs.onSurface,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                )
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = entry.displayName,
            style = MaterialTheme.typography.labelLarge,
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

@Composable
private fun LibraryEntryRow(
    entry: LibraryEntryEntity,
    selectionMode: Boolean,
    isSelected: Boolean,
    onTap: () -> Unit,
    onToggleFavorite: () -> Unit,
    onRemove: () -> Unit,
    onPlanHyperSplit: () -> Unit
) {
    val og = OgTheme.colors
    val cs = MaterialTheme.colorScheme
    val isVisual = entry.category == LibraryCategory.PHOTOS.name ||
        entry.category == LibraryCategory.VIDEOS.name

    NeoCard(
        onClick = onTap,
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (selectionMode) {
                Icon(
                    imageVector = if (isSelected) Icons.Filled.CheckBox else Icons.Filled.CheckBoxOutlineBlank,
                    contentDescription = "Select item",
                    tint = if (isSelected) og.cyan else og.mutedText
                )
            }

            if (isVisual) {
                AsyncImage(
                    model = entry.uriString,
                    contentDescription = entry.displayName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(52.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(og.inset)
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(og.inset),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (entry.category == LibraryCategory.AUDIO.name) {
                            Icons.Filled.AudioFile
                        } else Icons.Filled.Description,
                        contentDescription = null,
                        tint = og.cyan
                    )
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${formatBytes(entry.sizeBytes)} · ${entry.mimeType}",
                    style = MaterialTheme.typography.bodySmall,
                    color = og.mutedText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (!selectionMode) {
                IconButton(onClick = onPlanHyperSplit) {
                    Icon(
                        imageVector = Icons.Filled.VerifiedUser,
                        contentDescription = stringResource(R.string.action_verify),
                        tint = og.success,
                        modifier = Modifier.size(20.dp)
                    )
                }
                IconButton(onClick = onToggleFavorite) {
                    Icon(
                        imageVector = if (entry.isFavorite) Icons.Filled.Favorite else Icons.Filled.FavoriteBorder,
                        contentDescription = stringResource(R.string.action_favorite),
                        tint = if (entry.isFavorite) og.warning else og.mutedText,
                        modifier = Modifier.size(20.dp)
                    )
                }
                IconButton(onClick = onRemove) {
                    Icon(
                        imageVector = Icons.Filled.DeleteOutline,
                        contentDescription = stringResource(R.string.action_delete),
                        tint = og.error,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}
