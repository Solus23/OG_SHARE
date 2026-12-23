package com.example

import com.example.core.engine.DefaultHyperFlowPolicy
import com.example.core.engine.FileHyperResumeStore
import com.example.core.engine.HyperFlowEngine
import com.example.core.engine.HyperSplitPlanner
import com.example.core.engine.HyperVerify
import com.example.core.engine.StorageConfinement
import com.example.core.engine.StreamingHyperMergeEngine
import com.example.core.engine.planByPartCount
import com.example.core.protocol.OspResumeState
import com.example.core.protocol.OspTransferManifest
import com.example.core.telemetry.ConnectionStatus
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

class OgM7HyperFlowTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun storageConfinement_blocksTraversalAndSanitizesNames() {
        val base = tempFolder.newFolder("confined")
        val safe = StorageConfinement.resolveConfinedFile(base, "../../etc/passwd")
        assertEquals(base.canonicalPath, safe.parentFile?.canonicalPath)
        assertEquals("passwd", safe.name)
    }

    @Test
    fun planByPartCount_coversExactTotalBytesFor50And100Parts() {
        val total = 100L * 1024L * 1024L
        val fifty = HyperSplitPlanner.planByPartCount(total, targetParts = 50)
        assertEquals(50, fifty.size)
        assertTrue(HyperSplitPlanner.verifyChunkIntegrity(fifty, total))

        val hundred = HyperSplitPlanner.planByPartCount(total, targetParts = 100)
        assertEquals(100, hundred.size)
        assertTrue(HyperSplitPlanner.verifyChunkIntegrity(hundred, total))

        // DefaultHyperFlowPolicy now allows up to 16 streams on large files
        assertEquals(16, DefaultHyperFlowPolicy.recommendedStreamCount(512L * 1024L * 1024L, 16, false))
    }

    @Test
    fun fileHyperResumeStore_savesLoadsAndClearsAtomically() = runTest {
        val store = FileHyperResumeStore(tempFolder.newFolder("resume"))
        val state = OspResumeState(
            transferId = "tx-123",
            completedChunkIndices = setOf(0, 2, 4),
            totalChunks = 5
        )
        store.saveState(state)
        val loaded = store.loadState("tx-123")
        assertEquals(setOf(0, 2, 4), loaded?.completedChunkIndices)
        assertEquals(listOf(1, 3), loaded?.missingChunkIndices)

        store.clearState("tx-123")
        assertNull(store.loadState("tx-123"))
    }

    @Test
    fun streamingHyperMerge_commitsOnValidSha256AndCleansUpOnMismatch() = runTest {
        val data = ByteArray(1_500_000) { (it % 251).toByte() }
        val manifest = HyperSplitPlanner.buildManifestFromStream(
            inputStream = ByteArrayInputStream(data),
            rawFileName = "../unsafe/video.bin",
            mimeType = "application/octet-stream",
            chunkSizeBytes = 256L * 1024L
        )
        val mergeTemp = tempFolder.newFolder("merge_temp")
        val mergeOut = tempFolder.newFolder("merge_out")
        val engine = StreamingHyperMergeEngine(mergeTemp, mergeOut)

        val result = engine.mergeIntoTarget(manifest) { chunk ->
            data.copyOfRange(chunk.byteOffset.toInt(), (chunk.byteOffset + chunk.byteLength).toInt())
        }.getOrThrow()
        val outFile = File(result)
        assertEquals("video.bin", outFile.name)
        assertArrayEquals(data, outFile.readBytes())

        // Corrupt chunk -> SHA-256 mismatch -> temp file cleaned up
        val badResult = engine.mergeIntoTarget(manifest.copy(transferId = "bad-tx")) { chunk ->
            val slice = data.copyOfRange(chunk.byteOffset.toInt(), (chunk.byteOffset + chunk.byteLength).toInt())
            if (chunk.index == 0) slice[0] = (slice[0].toInt() xor 0xFF).toByte()
            slice
        }
        assertTrue(badResult.isFailure)
        assertTrue(mergeTemp.listFiles().orEmpty().isEmpty())

        // Insufficient space preflight rejected
        val noSpaceEngine = StreamingHyperMergeEngine(
            tempFolder.newFolder("ns_tmp"),
            tempFolder.newFolder("ns_out"),
            availableBytesProvider = { 10L }
        )
        assertTrue(noSpaceEngine.mergeIntoTarget(manifest) { ByteArray(it.byteLength.toInt()) }.isFailure)
    }

    @Test
    fun hyperFlowEngine_executesConcurrentlyRetriesResumesAndEmitsTelemetry() = runTest {
        val payload = ByteArray(1_200_000) { ((it * 7) % 253).toByte() }
        val manifest = HyperSplitPlanner.buildManifestFromStream(
            inputStream = ByteArrayInputStream(payload),
            rawFileName = "archive.tar",
            mimeType = "application/x-tar",
            chunkSizeBytes = 200_000L
        )
        val resumeDir = tempFolder.newFolder("hf_resume")
        val stagingDir = tempFolder.newFolder("hf_staging")
        val outDir = tempFolder.newFolder("hf_out")
        val resumeStore = FileHyperResumeStore(resumeDir)

        val engine = HyperFlowEngine(
            resumeStore = resumeStore,
            chunkTempDir = stagingDir,
            outputDir = outDir,
            maxRetriesPerChunk = 2,
            retryBackoffBaseMs = 5L
        )

        val chunk0Attempts = AtomicInteger(0)
        val result = engine.executeTransfer(
            manifest = manifest,
            maxStreams = 4
        ) { chunk ->
            if (chunk.index == 0 && chunk0Attempts.getAndIncrement() == 0) {
                throw RuntimeException("Transient network reset")
            }
            payload.copyOfRange(chunk.byteOffset.toInt(), (chunk.byteOffset + chunk.byteLength).toInt())
        }.getOrThrow()

        assertEquals(manifest.chunkCount, result.completedChunks)
        assertTrue(result.totalRetries >= 1)
        assertTrue(HyperVerify.verifyMatch(manifest.sha256Hex, result.sha256Hex))
        assertArrayEquals(payload, File(result.outputPath).readBytes())
        assertEquals(ConnectionStatus.COMPLETED, engine.telemetry.value.connectionStatus)
        assertEquals(payload.size.toLong(), engine.telemetry.value.completedBytes)
        assertNull(resumeStore.loadState(manifest.transferId))
    }
}
