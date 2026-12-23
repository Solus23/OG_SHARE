package com.example.core.library

import android.os.StatFs
import com.example.data.local.LibraryCategory
import com.example.data.local.LibraryEntryEntity

enum class LibrarySortOption(val label: String) {
    NEWEST("Newest"),
    OLDEST("Oldest"),
    NAME_ASC("Name A–Z"),
    SIZE_DESC("Largest")
}

enum class LibraryViewMode {
    LIST,
    GRID
}

enum class LibraryFilterTab(val label: String, val tag: String) {
    PHOTOS("Photos", "lib_tab_photos"),
    VIDEOS("Videos", "lib_tab_videos"),
    FILES("Files", "lib_tab_files"),
    AUDIO("Audio", "lib_tab_audio"),
    RECENT("Recent", "lib_tab_recent"),
    FAVORITES("Favorites", "lib_tab_favorites")
}

data class DeviceStorageSummary(
    val freeBytes: Long,
    val totalBytes: Long
) {
    val usedBytes: Long get() = (totalBytes - freeBytes).coerceAtLeast(0L)
    val usedFraction: Float
        get() = if (totalBytes <= 0L) 0f else (usedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
}

object LibraryQueryEngine {

    fun filterAndSort(
        entries: List<LibraryEntryEntity>,
        tab: LibraryFilterTab,
        query: String,
        sort: LibrarySortOption,
        recentLimit: Int = 30
    ): List<LibraryEntryEntity> {
        val byTab = when (tab) {
            LibraryFilterTab.PHOTOS -> entries.filter { it.category == LibraryCategory.PHOTOS.name }
            LibraryFilterTab.VIDEOS -> entries.filter { it.category == LibraryCategory.VIDEOS.name }
            LibraryFilterTab.FILES -> entries.filter { it.category == LibraryCategory.FILES.name }
            LibraryFilterTab.AUDIO -> entries.filter { it.category == LibraryCategory.AUDIO.name }
            LibraryFilterTab.RECENT -> entries.sortedByDescending { it.lastOpenedAtMs }.take(recentLimit)
            LibraryFilterTab.FAVORITES -> entries.filter { it.isFavorite }
        }

        val trimmed = query.trim()
        val searched = if (trimmed.isEmpty()) {
            byTab
        } else {
            byTab.filter {
                it.displayName.contains(trimmed, ignoreCase = true) ||
                    it.mimeType.contains(trimmed, ignoreCase = true)
            }
        }

        return when (sort) {
            LibrarySortOption.NEWEST -> searched.sortedByDescending { it.addedAtMs }
            LibrarySortOption.OLDEST -> searched.sortedBy { it.addedAtMs }
            LibrarySortOption.NAME_ASC -> searched.sortedBy { it.displayName.lowercase() }
            LibrarySortOption.SIZE_DESC -> searched.sortedByDescending { it.sizeBytes }
        }
    }

    fun countForTab(entries: List<LibraryEntryEntity>, tab: LibraryFilterTab): Int {
        return when (tab) {
            LibraryFilterTab.PHOTOS -> entries.count { it.category == LibraryCategory.PHOTOS.name }
            LibraryFilterTab.VIDEOS -> entries.count { it.category == LibraryCategory.VIDEOS.name }
            LibraryFilterTab.FILES -> entries.count { it.category == LibraryCategory.FILES.name }
            LibraryFilterTab.AUDIO -> entries.count { it.category == LibraryCategory.AUDIO.name }
            LibraryFilterTab.RECENT -> entries.size
            LibraryFilterTab.FAVORITES -> entries.count { it.isFavorite }
        }
    }

    fun inspectDeviceStorage(path: String): DeviceStorageSummary {
        return runCatching {
            val stat = StatFs(path)
            DeviceStorageSummary(
                freeBytes = stat.availableBytes,
                totalBytes = stat.totalBytes
            )
        }.getOrDefault(DeviceStorageSummary(0L, 0L))
    }
}
