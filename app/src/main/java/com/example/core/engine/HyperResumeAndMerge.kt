package com.example.core.engine

import com.example.core.protocol.OspChunkDescriptor
import com.example.core.protocol.OspProtocol
import com.example.core.protocol.OspResumeState
import com.example.core.protocol.OspTransferManifest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile

object StorageConfinement {
    /**
     * Resolves a child file strictly inside [baseDir] after sanitizing the name
     * and checking the canonical path boundary to prevent directory traversal.
     */
    fun resolveConfinedFile(baseDir: File, rawName: String): File {
        val safeName = OspProtocol.sanitizeFileName(rawName)
        if (!baseDir.exists()) baseDir.mkdirs()
        val canonicalBase = baseDir.canonicalPath
        val candidate = File(baseDir, safeName)
        val canonicalCandidate = candidate.canonicalPath
        require(canonicalCandidate.startsWith(canonicalBase + File.separator)) {
            "Resolved path escapes confined directory"
        }
        return candidate
    }

    fun sanitizeTransferId(rawId: String): String {
        val cleaned = rawId.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(64)
        require(cleaned.isNotEmpty()) { "Invalid transferId" }
        return cleaned
    }
}

/**
 * Splits a file by target part count (e.g., 50 or 100 parts) while enforcing
 * a minimum chunk floor and deterministic byte-offset coverage.
 */
fun HyperSplitPlanner.planByPartCount(
    totalSizeBytes: Long,
    targetParts: Int,
    minChunkBytes: Long = 256L * 1024L
): List<OspChunkDescriptor> {
    require(totalSizeBytes >= 0L) { "totalSizeBytes must be >= 0" }
    require(targetParts in 1..256) { "targetParts must be between 1 and 256" }
    if (totalSizeBytes == 0L) return emptyList()

    val idealChunk = ((totalSizeBytes + targetParts - 1) / targetParts).coerceAtLeast(minChunkBytes)
    return planChunks(totalSizeBytes, idealChunk)
}

/**
 * Atomic file-backed HyperResume state store confined inside [baseDir].
 */
class FileHyperResumeStore(
    private val baseDir: File
) : HyperResumeStore {

    private val adapter by lazy { OspProtocol.moshi.adapter(OspResumeState::class.java) }

    override suspend fun saveState(state: OspResumeState) {
        withContext(Dispatchers.IO) {
            val safeId = StorageConfinement.sanitizeTransferId(state.transferId)
            val target = StorageConfinement.resolveConfinedFile(baseDir, "$safeId.resume.json")
            val temp = StorageConfinement.resolveConfinedFile(baseDir, "$safeId.resume.tmp")
            val json = adapter.toJson(state)
            FileOutputStream(temp).use { out ->
                out.write(json.toByteArray(Charsets.UTF_8))
                out.fd.sync()
            }
            if (target.exists()) target.delete()
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
        }
    }

    override suspend fun loadState(transferId: String): OspResumeState? =
        withContext(Dispatchers.IO) {
            runCatching {
                val safeId = StorageConfinement.sanitizeTransferId(transferId)
                val target = StorageConfinement.resolveConfinedFile(baseDir, "$safeId.resume.json")
                if (!target.exists()) return@withContext null
                adapter.fromJson(target.readText(Charsets.UTF_8))
            }.getOrNull()
        }

    override suspend fun clearState(transferId: String) {
        withContext(Dispatchers.IO) {
            val safeId = StorageConfinement.sanitizeTransferId(transferId)
            val target = StorageConfinement.resolveConfinedFile(baseDir, "$safeId.resume.json")
            if (target.exists()) target.delete()
        }
    }
}

/**
 * Streaming offset-based HyperMerge engine supporting large (4GB+) files without
 * loading entire files into RAM.
 *
 * Guarantees:
 * - Free-space preflight check before writing
 * - Strict path confinement inside [tempDir] and [outputDir]
 * - Full-file streaming SHA-256 verification before atomic commit
 * - Automatic temp cleanup on error or checksum mismatch
 */
class StreamingHyperMergeEngine(
    private val tempDir: File,
    private val outputDir: File,
    private val availableBytesProvider: (File) -> Long = { dir ->
        if (!dir.exists()) dir.mkdirs()
        dir.usableSpace
    }
) : HyperMergeEngine {

    override suspend fun mergeIntoTarget(
        manifest: OspTransferManifest,
        chunkProvider: suspend (OspChunkDescriptor) -> ByteArray
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            require(HyperSplitPlanner.verifyChunkIntegrity(manifest.chunks, manifest.totalSizeBytes)) {
                "Manifest chunk layout failed byte-offset integrity check"
            }

            if (!tempDir.exists()) tempDir.mkdirs()
            if (!outputDir.exists()) outputDir.mkdirs()

            val usable = availableBytesProvider(outputDir)
            require(usable >= manifest.totalSizeBytes) {
                "Insufficient storage space: need ${manifest.totalSizeBytes} bytes, have $usable bytes"
            }

            val safeId = StorageConfinement.sanitizeTransferId(manifest.transferId)
            val tempFile = StorageConfinement.resolveConfinedFile(tempDir, "$safeId.merge.part")
            val finalFile = StorageConfinement.resolveConfinedFile(outputDir, manifest.fileName)

            try {
                RandomAccessFile(tempFile, "rw").use { raf ->
                    raf.setLength(manifest.totalSizeBytes)
                    for (chunk in manifest.chunks) {
                        val bytes = chunkProvider(chunk)
                        require(bytes.size.toLong() == chunk.byteLength) {
                            "Chunk #${chunk.index} length mismatch: expected ${chunk.byteLength}, got ${bytes.size}"
                        }
                        raf.seek(chunk.byteOffset)
                        raf.write(bytes)
                    }
                    raf.fd.sync()
                }

                val actualSha256 = FileInputStream(tempFile).use { HyperVerify.computeSha256(it) }
                if (!HyperVerify.verifyMatch(manifest.sha256Hex, actualSha256)) {
                    tempFile.delete()
                    error("HyperVerify SHA-256 mismatch: expected ${manifest.sha256Hex}, got $actualSha256")
                }

                if (finalFile.exists()) finalFile.delete()
                if (!tempFile.renameTo(finalFile)) {
                    tempFile.copyTo(finalFile, overwrite = true)
                    tempFile.delete()
                }
                finalFile.canonicalPath
            } catch (t: Throwable) {
                if (tempFile.exists()) tempFile.delete()
                throw t
            }
        }
    }
}
