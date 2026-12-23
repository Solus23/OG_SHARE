package com.example.core.engine

import com.example.core.protocol.OspChunkDescriptor
import com.example.core.protocol.OspProtocol
import com.example.core.protocol.OspResumeState
import com.example.core.protocol.OspTransferManifest
import java.io.InputStream
import java.security.MessageDigest

/**
 * HyperSplit: Deterministic file chunk planner & byte-offset verifier.
 * Active in M1 for local manifest generation and verification.
 */
object HyperSplitPlanner {

    val supportedChunkSizesBytes: List<Long> = listOf(
        256L * 1024L,       // 256 KB
        512L * 1024L,       // 512 KB
        1024L * 1024L,      // 1 MB
        2L * 1024L * 1024L, // 2 MB
        4L * 1024L * 1024L, // 4 MB
        8L * 1024L * 1024L  // 8 MB
    )

    fun planChunks(totalSizeBytes: Long, chunkSizeBytes: Long): List<OspChunkDescriptor> {
        require(totalSizeBytes >= 0L) { "totalSizeBytes must be >= 0" }
        require(chunkSizeBytes > 0L) { "chunkSizeBytes must be > 0" }
        if (totalSizeBytes == 0L) return emptyList()

        val result = ArrayList<OspChunkDescriptor>()
        var offset = 0L
        var index = 0
        while (offset < totalSizeBytes) {
            val remaining = totalSizeBytes - offset
            val length = minOf(chunkSizeBytes, remaining)
            result.add(
                OspChunkDescriptor(
                    index = index,
                    byteOffset = offset,
                    byteLength = length,
                    completed = false
                )
            )
            offset += length
            index++
        }
        return result
    }

    /**
     * Builds an OSP v1.0.0 manifest from a real local InputStream by computing its SHA-256 digest
     * and HyperSplit chunk layout without loading the entire file into memory.
     */
    fun buildManifestFromStream(
        inputStream: InputStream,
        rawFileName: String,
        mimeType: String,
        chunkSizeBytes: Long
    ): OspTransferManifest {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        var totalRead = 0L
        inputStream.use { stream ->
            while (true) {
                val read = stream.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
                totalRead += read
            }
        }
        val sha256Hex = digest.digest().joinToString("") { "%02x".format(it) }
        val chunks = planChunks(totalRead, chunkSizeBytes)
        return OspTransferManifest(
            fileName = OspProtocol.sanitizeFileName(rawFileName),
            mimeType = mimeType.ifBlank { "application/octet-stream" },
            totalSizeBytes = totalRead,
            chunkSizeBytes = chunkSizeBytes,
            chunkCount = chunks.size,
            sha256Hex = sha256Hex,
            chunks = chunks
        )
    }

    fun verifyChunkIntegrity(chunks: List<OspChunkDescriptor>, expectedTotalBytes: Long): Boolean {
        if (expectedTotalBytes == 0L) return chunks.isEmpty()
        var cursor = 0L
        for ((idx, chunk) in chunks.withIndex()) {
            if (chunk.index != idx) return false
            if (chunk.byteOffset != cursor) return false
            if (chunk.byteLength <= 0L) return false
            cursor += chunk.byteLength
        }
        return cursor == expectedTotalBytes
    }
}

/**
 * HyperFlow: Multi-stream scheduling interface & resource policy (multi-stream sockets scheduled for M2).
 */
interface HyperFlowScheduler {
    fun recommendedStreamCount(
        totalSizeBytes: Long,
        configuredMaxStreams: Int,
        isMeteredConnection: Boolean
    ): Int
}

object DefaultHyperFlowPolicy : HyperFlowScheduler {
    override fun recommendedStreamCount(
        totalSizeBytes: Long,
        configuredMaxStreams: Int,
        isMeteredConnection: Boolean
    ): Int {
        val safeMax = configuredMaxStreams.coerceIn(1, 16)
        if (isMeteredConnection) return 1
        return when {
            totalSizeBytes < 2L * 1024L * 1024L -> 1
            totalSizeBytes < 32L * 1024L * 1024L -> minOf(2, safeMax)
            totalSizeBytes < 256L * 1024L * 1024L -> minOf(4, safeMax)
            else -> safeMax
        }
    }
}

/**
 * HyperVerify: SHA-256 streaming verifier.
 */
object HyperVerify {
    fun computeSha256(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun computeSha256(inputStream: InputStream): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        inputStream.use { stream ->
            while (true) {
                val read = stream.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun verifyMatch(expectedHex: String, actualHex: String): Boolean {
        return expectedHex.equals(actualHex, ignoreCase = true)
    }
}

/**
 * HyperResume & HyperMerge interfaces prepared for M2 multi-stream transport.
 */
interface HyperResumeStore {
    suspend fun saveState(state: OspResumeState)
    suspend fun loadState(transferId: String): OspResumeState?
    suspend fun clearState(transferId: String)
}

interface HyperMergeEngine {
    suspend fun mergeIntoTarget(
        manifest: OspTransferManifest,
        chunkProvider: suspend (OspChunkDescriptor) -> ByteArray
    ): Result<String>
}

/**
 * EdgeDrop architecture contracts (planned software-coordinated session model for Windows/macOS/Linux).
 */
enum class EdgeDropStatus {
    ARCHITECTED_M1,
    WAITING_DESKTOP_RECEIVER,
    SESSION_ACTIVE,
    RELEASING_REQUEST
}

data class EdgeDropCapability(
    val platform: String,
    val transport: String,
    val status: String,
    val limitations: String
)
