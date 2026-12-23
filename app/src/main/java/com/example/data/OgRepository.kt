package com.example.data

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.example.core.engine.DefaultHyperFlowPolicy
import com.example.core.engine.HyperSplitPlanner
import com.example.core.protocol.OspProtocol
import com.example.data.local.LibraryCategory
import com.example.data.local.LibraryEntryEntity
import com.example.data.local.OgDao
import com.example.data.local.SharingRoomEntity
import com.example.data.local.TransferManifestEntity
import com.example.data.local.TrustedDeviceEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.util.UUID

class OgRepository(
    private val context: Context,
    private val dao: OgDao
) {
    val libraryEntries: Flow<List<LibraryEntryEntity>> = dao.observeLibraryEntries()
    val manifests: Flow<List<TransferManifestEntity>> = dao.observeManifests()
    val trustedDevices: Flow<List<TrustedDeviceEntity>> = dao.observeTrustedDevices()
    val sharingRooms: Flow<List<SharingRoomEntity>> = dao.observeSharingRooms()

    suspend fun importContentUri(uri: Uri, forcedCategory: LibraryCategory? = null): Result<LibraryEntryEntity> =
        withContext(Dispatchers.IO) {
            runCatching {
                val resolver: ContentResolver = context.contentResolver
                val mimeType = resolver.getType(uri) ?: "application/octet-stream"
                var displayName = "imported_file"
                var sizeBytes = 0L

                resolver.query(uri, null, null, null, null)?.use { cursor ->
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (cursor.moveToFirst()) {
                        if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                            displayName = cursor.getString(nameIdx)
                        }
                        if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                            sizeBytes = cursor.getLong(sizeIdx)
                        }
                    }
                }

                val category = forcedCategory ?: when {
                    mimeType.startsWith("image/") -> LibraryCategory.PHOTOS
                    mimeType.startsWith("video/") -> LibraryCategory.VIDEOS
                    mimeType.startsWith("audio/") -> LibraryCategory.AUDIO
                    else -> LibraryCategory.FILES
                }

                val entry = LibraryEntryEntity(
                    uriString = uri.toString(),
                    displayName = OspProtocol.sanitizeFileName(displayName),
                    mimeType = mimeType,
                    sizeBytes = sizeBytes,
                    category = category.name,
                    isFavorite = false,
                    addedAtMs = System.currentTimeMillis(),
                    lastOpenedAtMs = System.currentTimeMillis()
                )
                dao.upsertLibraryEntry(entry)
                entry
            }
        }

    suspend fun toggleFavorite(uriString: String, currentlyFavorite: Boolean) {
        dao.setFavorite(uriString, !currentlyFavorite)
    }

    suspend fun setFavoriteValue(uriString: String, favorite: Boolean) {
        dao.setFavorite(uriString, favorite)
    }

    suspend fun markOpened(uriString: String) {
        dao.updateLastOpened(uriString, System.currentTimeMillis())
    }

    suspend fun removeLibraryEntry(uriString: String) {
        dao.deleteLibraryEntry(uriString)
    }

    suspend fun planAndVerifyUri(
        uri: Uri,
        chunkSizeBytes: Long,
        maxHyperFlowStreams: Int
    ): Result<TransferManifestEntity> = withContext(Dispatchers.IO) {
        runCatching {
            val resolver = context.contentResolver
            val mimeType = resolver.getType(uri) ?: "application/octet-stream"
            var rawName = "selected_file.bin"
            resolver.query(uri, null, null, null, null)?.use { cursor ->
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (cursor.moveToFirst() && nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                    rawName = cursor.getString(nameIdx)
                }
            }
            val input = resolver.openInputStream(uri)
                ?: error("Unable to open content URI for reading")

            val manifest = HyperSplitPlanner.buildManifestFromStream(
                inputStream = input,
                rawFileName = rawName,
                mimeType = mimeType,
                chunkSizeBytes = chunkSizeBytes
            )
            val recommended = DefaultHyperFlowPolicy.recommendedStreamCount(
                totalSizeBytes = manifest.totalSizeBytes,
                configuredMaxStreams = maxHyperFlowStreams,
                isMeteredConnection = false
            )
            val entity = TransferManifestEntity(
                transferId = manifest.transferId,
                fileName = manifest.fileName,
                mimeType = manifest.mimeType,
                totalSizeBytes = manifest.totalSizeBytes,
                chunkSizeBytes = manifest.chunkSizeBytes,
                chunkCount = manifest.chunkCount,
                sha256Hex = manifest.sha256Hex,
                recommendedStreams = recommended,
                manifestJson = OspProtocol.manifestToJson(manifest),
                status = "VERIFIED",
                createdAtMs = manifest.createdAtMs
            )
            dao.upsertManifest(entity)
            entity
        }
    }

    suspend fun recordTransferManifest(
        manifest: com.example.core.protocol.OspTransferManifest,
        status: String
    ) {
        dao.upsertManifest(
            TransferManifestEntity(
                transferId = manifest.transferId,
                fileName = manifest.fileName,
                mimeType = manifest.mimeType,
                totalSizeBytes = manifest.totalSizeBytes,
                chunkSizeBytes = manifest.chunkSizeBytes,
                chunkCount = manifest.chunkCount,
                sha256Hex = manifest.sha256Hex,
                recommendedStreams = 1,
                manifestJson = OspProtocol.manifestToJson(manifest),
                status = status,
                createdAtMs = manifest.createdAtMs
            )
        )
    }

    suspend fun deleteManifest(id: String) {
        dao.deleteManifest(id)
    }

    suspend fun addTrustedDevice(
        deviceId: String,
        displayName: String,
        platform: String,
        tokenPrefix: String,
        endpoint: String?,
        publicKeyFingerprint: String = "",
        verifiedViaSas: Boolean = false
    ) {
        dao.upsertTrustedDevice(
            TrustedDeviceEntity(
                deviceId = deviceId,
                displayName = displayName,
                platform = platform,
                pairingTokenPrefix = tokenPrefix.take(6),
                endpoint = endpoint,
                publicKeyFingerprint = publicKeyFingerprint,
                verifiedViaSas = verifiedViaSas
            )
        )
    }

    suspend fun markDeviceVerified(deviceId: String, fingerprint: String) {
        dao.updateTrustedDeviceVerification(deviceId, fingerprint, verifiedViaSas = true)
    }

    suspend fun setDeviceRevoked(deviceId: String, revoked: Boolean) {
        dao.setDeviceRevoked(deviceId, revoked)
    }

    suspend fun deleteTrustedDevice(deviceId: String) {
        dao.deleteTrustedDevice(deviceId)
    }

    suspend fun createSharingRoom(
        hostDeviceId: String,
        hostDisplayName: String,
        hostIpv4: String?,
        approvalRequired: Boolean,
        ttlMinutes: Long = 15L
    ): SharingRoomEntity {
        val now = System.currentTimeMillis()
        val expiresAtMs = now + ttlMinutes * 60_000L
        val roomCode = OspProtocol.generateRoomCode()
        val inviteUri = OspProtocol.buildPairingUri(
            deviceId = hostDeviceId.ifBlank { UUID.randomUUID().toString() },
            deviceName = hostDisplayName,
            token = roomCode.replace("-", ""),
            host = hostIpv4,
            expiresAtEpochSec = expiresAtMs / 1000L
        )
        val room = SharingRoomEntity(
            sessionId = UUID.randomUUID().toString(),
            roomCode = roomCode,
            hostDisplayName = hostDisplayName,
            inviteUri = inviteUri,
            approvalRequired = approvalRequired,
            createdAtMs = now,
            expiresAtMs = expiresAtMs
        )
        dao.upsertSharingRoom(room)
        return room
    }

    suspend fun deleteSharingRoom(sessionId: String) {
        dao.deleteSharingRoom(sessionId)
    }
}
