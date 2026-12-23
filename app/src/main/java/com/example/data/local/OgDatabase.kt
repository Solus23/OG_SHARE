package com.example.data.local

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

enum class LibraryCategory {
    PHOTOS,
    VIDEOS,
    FILES,
    AUDIO
}

@Entity(tableName = "library_entries")
data class LibraryEntryEntity(
    @PrimaryKey val uriString: String,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val category: String,
    val isFavorite: Boolean = false,
    val addedAtMs: Long = System.currentTimeMillis(),
    val lastOpenedAtMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "transfer_manifests")
data class TransferManifestEntity(
    @PrimaryKey val transferId: String,
    val fileName: String,
    val mimeType: String,
    val totalSizeBytes: Long,
    val chunkSizeBytes: Long,
    val chunkCount: Int,
    val sha256Hex: String,
    val recommendedStreams: Int,
    val manifestJson: String,
    val status: String, // "PLANNED", "VERIFIED"
    val createdAtMs: Long = System.currentTimeMillis()
)

@Entity(tableName = "trusted_devices")
data class TrustedDeviceEntity(
    @PrimaryKey val deviceId: String,
    val displayName: String,
    val platform: String,
    val pairingTokenPrefix: String,
    val endpoint: String?,
    val trustedAtMs: Long = System.currentTimeMillis(),
    val isRevoked: Boolean = false,
    val publicKeyFingerprint: String = "",
    val verifiedViaSas: Boolean = false
)

@Entity(tableName = "sharing_rooms")
data class SharingRoomEntity(
    @PrimaryKey val sessionId: String,
    val roomCode: String,
    val hostDisplayName: String,
    val inviteUri: String,
    val approvalRequired: Boolean,
    val createdAtMs: Long,
    val expiresAtMs: Long
)

@Dao
interface OgDao {
    @Query("SELECT * FROM library_entries ORDER BY addedAtMs DESC")
    fun observeLibraryEntries(): Flow<List<LibraryEntryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertLibraryEntry(entry: LibraryEntryEntity)

    @Query("UPDATE library_entries SET isFavorite = :favorite WHERE uriString = :uri")
    suspend fun setFavorite(uri: String, favorite: Boolean)

    @Query("UPDATE library_entries SET lastOpenedAtMs = :timestampMs WHERE uriString = :uri")
    suspend fun updateLastOpened(uri: String, timestampMs: Long)

    @Query("DELETE FROM library_entries WHERE uriString = :uri")
    suspend fun deleteLibraryEntry(uri: String)

    @Query("SELECT * FROM transfer_manifests ORDER BY createdAtMs DESC")
    fun observeManifests(): Flow<List<TransferManifestEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertManifest(manifest: TransferManifestEntity)

    @Query("DELETE FROM transfer_manifests WHERE transferId = :id")
    suspend fun deleteManifest(id: String)

    @Query("SELECT * FROM trusted_devices ORDER BY trustedAtMs DESC")
    fun observeTrustedDevices(): Flow<List<TrustedDeviceEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTrustedDevice(device: TrustedDeviceEntity)

    @Query("UPDATE trusted_devices SET isRevoked = :revoked WHERE deviceId = :deviceId")
    suspend fun setDeviceRevoked(deviceId: String, revoked: Boolean)

    @Query("UPDATE trusted_devices SET publicKeyFingerprint = :fingerprint, verifiedViaSas = :verifiedViaSas WHERE deviceId = :deviceId")
    suspend fun updateTrustedDeviceVerification(deviceId: String, fingerprint: String, verifiedViaSas: Boolean)

    @Query("DELETE FROM trusted_devices WHERE deviceId = :deviceId")
    suspend fun deleteTrustedDevice(deviceId: String)

    @Query("SELECT * FROM sharing_rooms ORDER BY createdAtMs DESC")
    fun observeSharingRooms(): Flow<List<SharingRoomEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSharingRoom(room: SharingRoomEntity)

    @Query("DELETE FROM sharing_rooms WHERE sessionId = :sessionId")
    suspend fun deleteSharingRoom(sessionId: String)
}

@Database(
    entities = [
        LibraryEntryEntity::class,
        TransferManifestEntity::class,
        TrustedDeviceEntity::class,
        SharingRoomEntity::class
    ],
    version = 2,
    exportSchema = false
)
abstract class OgDatabase : RoomDatabase() {
    abstract fun ogDao(): OgDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE trusted_devices ADD COLUMN publicKeyFingerprint TEXT NOT NULL DEFAULT ''"
                )
                db.execSQL(
                    "ALTER TABLE trusted_devices ADD COLUMN verifiedViaSas INTEGER NOT NULL DEFAULT 0"
                )
            }
        }

        @Volatile
        private var instance: OgDatabase? = null

        fun getInstance(context: Context): OgDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    OgDatabase::class.java,
                    "og_share_local.db"
                ).addMigrations(MIGRATION_1_2).build().also { instance = it }
            }
        }
    }
}
