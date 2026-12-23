package com.example

import com.example.core.library.LibraryFilterTab
import com.example.core.library.LibraryQueryEngine
import com.example.core.library.LibrarySortOption
import com.example.core.platform.AccessCenterGroup
import com.example.core.platform.PermissionStateEvaluator
import com.example.core.platform.PermissionStatus
import com.example.data.local.LibraryCategory
import com.example.data.local.LibraryEntryEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OgM3LibraryTest {

    private val sampleEntries = listOf(
        LibraryEntryEntity("content://1", "beach.jpg", "image/jpeg", 2_000_000L, LibraryCategory.PHOTOS.name, isFavorite = true, addedAtMs = 100L, lastOpenedAtMs = 500L),
        LibraryEntryEntity("content://2", "alpine.png", "image/png", 5_000_000L, LibraryCategory.PHOTOS.name, isFavorite = false, addedAtMs = 300L, lastOpenedAtMs = 200L),
        LibraryEntryEntity("content://3", "demo.mp4", "video/mp4", 12_000_000L, LibraryCategory.VIDEOS.name, isFavorite = false, addedAtMs = 250L, lastOpenedAtMs = 400L),
        LibraryEntryEntity("content://4", "report.pdf", "application/pdf", 800_000L, LibraryCategory.FILES.name, isFavorite = true, addedAtMs = 150L, lastOpenedAtMs = 600L),
        LibraryEntryEntity("content://5", "track.mp3", "audio/mpeg", 4_200_000L, LibraryCategory.AUDIO.name, isFavorite = false, addedAtMs = 200L, lastOpenedAtMs = 100L)
    )

    @Test
    fun libraryQueryEngine_filtersByTabSearchAndSort() {
        val photosNewest = LibraryQueryEngine.filterAndSort(sampleEntries, LibraryFilterTab.PHOTOS, "", LibrarySortOption.NEWEST)
        assertEquals(listOf("alpine.png", "beach.jpg"), photosNewest.map { it.displayName })

        val photosName = LibraryQueryEngine.filterAndSort(sampleEntries, LibraryFilterTab.PHOTOS, "", LibrarySortOption.NAME_ASC)
        assertEquals(listOf("alpine.png", "beach.jpg"), photosName.map { it.displayName })

        val photosOldest = LibraryQueryEngine.filterAndSort(sampleEntries, LibraryFilterTab.PHOTOS, "", LibrarySortOption.OLDEST)
        assertEquals(listOf("beach.jpg", "alpine.png"), photosOldest.map { it.displayName })

        val photosSearch = LibraryQueryEngine.filterAndSort(sampleEntries, LibraryFilterTab.PHOTOS, "png", LibrarySortOption.NEWEST)
        assertEquals(listOf("alpine.png"), photosSearch.map { it.displayName })

        val favoritesLargest = LibraryQueryEngine.filterAndSort(sampleEntries, LibraryFilterTab.FAVORITES, "", LibrarySortOption.SIZE_DESC)
        assertEquals(listOf("beach.jpg", "report.pdf"), favoritesLargest.map { it.displayName })

        assertEquals(1, LibraryQueryEngine.countForTab(sampleEntries, LibraryFilterTab.VIDEOS))
        assertEquals(1, LibraryQueryEngine.countForTab(sampleEntries, LibraryFilterTab.AUDIO))
        assertEquals(2, LibraryQueryEngine.countForTab(sampleEntries, LibraryFilterTab.FAVORITES))
    }

    @Test
    fun accessCenter_containsAllFiveM3GroupsWithAccurateCounts() {
        val entries = PermissionStateEvaluator.evaluate(
            sdkInt = 34,
            hasNearbyWifiDevices = true,
            hasPostNotifications = false,
            trustedDeviceCount = 2,
            activeRoomCount = 1,
            importedItemCount = 5
        )
        val groups = entries.map { it.group }.toSet()
        assertEquals(AccessCenterGroup.entries.toSet(), groups)
        assertEquals(PermissionStatus.GRANTED, entries.first { it.id == "nearby_wifi" }.status)
        assertEquals(PermissionStatus.DENIED, entries.first { it.id == "notifications" }.status)
        assertTrue(entries.first { it.id == "saf_documents" }.purpose.contains("5 saved"))
        assertTrue(entries.first { it.id == "trusted_devices_audit" }.purpose.contains("2 paired"))
        assertTrue(entries.first { it.id == "active_rooms_audit" }.purpose.contains("1 local"))
    }
}
