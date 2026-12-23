package com.example.core.engine

import com.example.core.protocol.OspChunkDescriptor
import com.example.core.protocol.OspResumeState
import com.example.core.protocol.OspTransferManifest
import com.example.core.telemetry.ConnectionStatus
import com.example.core.telemetry.EwmaSpeedEstimator
import com.example.core.telemetry.StreamStatus
import com.example.core.telemetry.StreamTelemetry
import com.example.core.telemetry.TransferTelemetry
import com.example.core.telemetry.TransportType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

data class HyperFlowResult(
    val transferId: String,
    val outputPath: String,
    val sha256Hex: String,
    val completedChunks: Int,
    val totalChunks: Int,
    val totalRetries: Int
)

/**
 * HyperFlow concurrent multi-stream chunk scheduler (1–16 parallel streams).
 * Supports pause/resume via HyperResumeStore, retry with exponential backoff,
 * real EWMA throughput/ETA emission, and atomic SHA-256 verified merge commit.
 */
class HyperFlowEngine(
    private val resumeStore: HyperResumeStore,
    private val chunkTempDir: File,
    private val outputDir: File,
    private val maxRetriesPerChunk: Int = 3,
    private val retryBackoffBaseMs: Long = 100L,
    private val availableBytesProvider: (File) -> Long = { dir ->
        if (!dir.exists()) dir.mkdirs()
        dir.usableSpace
    }
) {
    private val _telemetry = MutableStateFlow(TransferTelemetry.Idle)
    val telemetry: StateFlow<TransferTelemetry> = _telemetry.asStateFlow()

    private val isPaused = AtomicBoolean(false)
    private val isCancelled = AtomicBoolean(false)

    fun pause() {
        isPaused.set(true)
        _telemetry.value = _telemetry.value.copy(
            connectionStatus = ConnectionStatus.PAUSED,
            estimatedRemainingMs = null,
            activeStreams = 0
        )
    }

    fun resume() {
        isPaused.set(false)
    }

    fun cancel() {
        isCancelled.set(true)
        isPaused.set(false)
    }

    suspend fun executeTransfer(
        manifest: OspTransferManifest,
        maxStreams: Int,
        transportType: TransportType = TransportType.TCP_TLS13,
        isRelay: Boolean = false,
        chunkFetcher: suspend (OspChunkDescriptor) -> ByteArray
    ): Result<HyperFlowResult> = withContext(Dispatchers.IO) {
        runCatching {
            isPaused.set(false)
            isCancelled.set(false)

            val streamCount = maxStreams.coerceIn(1, 16)
            require(HyperSplitPlanner.verifyChunkIntegrity(manifest.chunks, manifest.totalSizeBytes)) {
                "Manifest chunk layout failed byte-offset integrity check"
            }

            if (!chunkTempDir.exists()) chunkTempDir.mkdirs()
            if (!outputDir.exists()) outputDir.mkdirs()

            val usable = availableBytesProvider(outputDir)
            require(usable >= manifest.totalSizeBytes) {
                "Insufficient storage space: need ${manifest.totalSizeBytes}, have $usable"
            }

            val safeId = StorageConfinement.sanitizeTransferId(manifest.transferId)
            val stagingFile = StorageConfinement.resolveConfinedFile(chunkTempDir, "$safeId.staging.part")
            val finalFile = StorageConfinement.resolveConfinedFile(outputDir, manifest.fileName)

            val existingResume = resumeStore.loadState(manifest.transferId)
            val completedSet = ConcurrentHashMap.newKeySet<Int>()
            if (existingResume != null && stagingFile.exists() && existingResume.totalChunks == manifest.chunkCount) {
                completedSet.addAll(existingResume.completedChunkIndices)
            } else {
                RandomAccessFile(stagingFile, "rw").use { it.setLength(manifest.totalSizeBytes) }
            }

            val estimator = EwmaSpeedEstimator()
            val fileMutex = Mutex()
            val stateMutex = Mutex()
            val semaphore = Semaphore(streamCount)
            val streamSlots = ConcurrentHashMap<Int, StreamTelemetry>()
            val totalRetries = AtomicInteger(0)
            val nextSlot = AtomicInteger(0)
            val failedCount = AtomicInteger(0)

            var completedBytes = manifest.chunks
                .filter { it.index in completedSet }
                .sumOf { it.byteLength }

            val connectedStatus = if (isRelay) ConnectionStatus.RELAY_CONNECTED else ConnectionStatus.DIRECT_CONNECTED

            suspend fun publishTelemetry(status: ConnectionStatus = connectedStatus) {
                val snapshot = streamSlots.values.sortedBy { it.streamId }
                val active = snapshot.count { it.status == StreamStatus.ACTIVE || it.status == StreamStatus.RETRYING }
                val idle = (streamCount - active).coerceAtLeast(0)
                val remaining = (manifest.totalSizeBytes - completedBytes).coerceAtLeast(0L)
                _telemetry.value = TransferTelemetry(
                    transferId = manifest.transferId,
                    totalBytes = manifest.totalSizeBytes,
                    completedBytes = completedBytes,
                    remainingBytes = remaining,
                    currentSpeedBps = if (status == ConnectionStatus.PAUSED) 0.0 else estimator.currentSmoothedBps,
                    averageSpeedBps = estimator.averageSpeedBps,
                    peakSpeedBps = estimator.peakSpeedBps,
                    estimatedRemainingMs = if (status == ConnectionStatus.PAUSED) null else estimator.estimateRemainingMs(remaining),
                    activeStreams = if (status == ConnectionStatus.PAUSED) 0 else active,
                    idleStreams = idle,
                    failedStreams = failedCount.get(),
                    transportType = transportType,
                    connectionStatus = status,
                    activeElapsedMs = estimator.totalActiveElapsedMs,
                    streamDetails = snapshot
                )
            }

            publishTelemetry(connectedStatus)

            val pendingChunks = manifest.chunks.filter { it.index !in completedSet }

            coroutineScope {
                pendingChunks.map { chunk ->
                    async {
                        semaphore.withPermit {
                            val slotId = (nextSlot.getAndIncrement() % streamCount) + 1
                            var attempt = 0
                            var chunkSucceeded = false
                            while (!chunkSucceeded) {
                                if (isCancelled.get()) {
                                    throw CancellationException("Transfer cancelled by user")
                                }
                                while (isPaused.get()) {
                                    publishTelemetry(ConnectionStatus.PAUSED)
                                    delay(50L)
                                    if (isCancelled.get()) {
                                        throw CancellationException("Transfer cancelled while paused")
                                    }
                                }

                                val chunkStartMs = System.currentTimeMillis()
                                streamSlots[slotId] = StreamTelemetry(
                                    streamId = slotId,
                                    chunkId = "#${chunk.index}",
                                    bytesTransferred = 0L,
                                    chunkSize = chunk.byteLength,
                                    currentSpeedBps = 0.0,
                                    status = if (attempt == 0) StreamStatus.ACTIVE else StreamStatus.RETRYING,
                                    retryCount = attempt
                                )
                                publishTelemetry(connectedStatus)

                                try {
                                    val data = chunkFetcher(chunk)
                                    require(data.size.toLong() == chunk.byteLength) {
                                        "Chunk #${chunk.index} size mismatch"
                                    }
                                    fileMutex.withLock {
                                        RandomAccessFile(stagingFile, "rw").use { raf ->
                                            raf.seek(chunk.byteOffset)
                                            raf.write(data)
                                        }
                                    }
                                    val elapsedMs = (System.currentTimeMillis() - chunkStartMs).coerceAtLeast(1L)
                                    val chunkSpeed = (chunk.byteLength * 1000.0) / elapsedMs
                                    stateMutex.withLock {
                                        completedSet.add(chunk.index)
                                        completedBytes += chunk.byteLength
                                        estimator.recordSample(chunk.byteLength, elapsedMs, isPaused = false)
                                        resumeStore.saveState(
                                            OspResumeState(
                                                transferId = manifest.transferId,
                                                completedChunkIndices = completedSet.toSet(),
                                                totalChunks = manifest.chunkCount
                                            )
                                        )
                                    }
                                    streamSlots[slotId] = StreamTelemetry(
                                        streamId = slotId,
                                        chunkId = "#${chunk.index}",
                                        bytesTransferred = chunk.byteLength,
                                        chunkSize = chunk.byteLength,
                                        currentSpeedBps = chunkSpeed,
                                        status = StreamStatus.COMPLETED,
                                        retryCount = attempt
                                    )
                                    publishTelemetry(connectedStatus)
                                    chunkSucceeded = true
                                } catch (ce: CancellationException) {
                                    throw ce
                                } catch (t: Throwable) {
                                    attempt++
                                    totalRetries.incrementAndGet()
                                    if (attempt > maxRetriesPerChunk) {
                                        failedCount.incrementAndGet()
                                        streamSlots[slotId] = StreamTelemetry(
                                            streamId = slotId,
                                            chunkId = "#${chunk.index}",
                                            bytesTransferred = 0L,
                                            chunkSize = chunk.byteLength,
                                            currentSpeedBps = 0.0,
                                            status = StreamStatus.FAILED,
                                            retryCount = attempt - 1
                                        )
                                        publishTelemetry(ConnectionStatus.FAILED)
                                        throw t
                                    }
                                    streamSlots[slotId] = StreamTelemetry(
                                        streamId = slotId,
                                        chunkId = "#${chunk.index}",
                                        bytesTransferred = 0L,
                                        chunkSize = chunk.byteLength,
                                        currentSpeedBps = 0.0,
                                        status = StreamStatus.RETRYING,
                                        retryCount = attempt
                                    )
                                    publishTelemetry(ConnectionStatus.RECONNECTING)
                                    delay(retryBackoffBaseMs * (1L shl (attempt - 1).coerceAtMost(4)))
                                }
                            }
                        }
                    }
                }.awaitAll()
            }

            // Full-file streaming SHA-256 verification before atomic commit
            publishTelemetry(ConnectionStatus.VERIFYING)
            val actualHash = FileInputStream(stagingFile).use { HyperVerify.computeSha256(it) }
            if (!HyperVerify.verifyMatch(manifest.sha256Hex, actualHash)) {
                stagingFile.delete()
                resumeStore.clearState(manifest.transferId)
                publishTelemetry(ConnectionStatus.FAILED)
                error("HyperVerify SHA-256 mismatch: expected ${manifest.sha256Hex}, got $actualHash")
            }

            if (finalFile.exists()) finalFile.delete()
            if (!stagingFile.renameTo(finalFile)) {
                stagingFile.copyTo(finalFile, overwrite = true)
                stagingFile.delete()
            }
            resumeStore.clearState(manifest.transferId)
            publishTelemetry(ConnectionStatus.COMPLETED)

            HyperFlowResult(
                transferId = manifest.transferId,
                outputPath = finalFile.canonicalPath,
                sha256Hex = actualHash,
                completedChunks = completedSet.size,
                totalChunks = manifest.chunkCount,
                totalRetries = totalRetries.get()
            )
        }.onFailure { err ->
            if (err is CancellationException) {
                _telemetry.value = _telemetry.value.copy(
                    connectionStatus = ConnectionStatus.PAUSED,
                    estimatedRemainingMs = null,
                    activeStreams = 0
                )
            } else {
                _telemetry.value = _telemetry.value.copy(
                    connectionStatus = ConnectionStatus.FAILED,
                    estimatedRemainingMs = null,
                    activeStreams = 0
                )
            }
        }
    }
}
