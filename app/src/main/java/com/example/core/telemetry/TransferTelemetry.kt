package com.example.core.telemetry

/**
 * Shared Live Transfer Intelligence telemetry model for HyperFlow (M7).
 * UI strictly subscribes to real engine emissions — never fabricated speed or ETA.
 */
enum class TransportType(val label: String) {
    NONE("Idle"),
    QUIC("QUIC"),
    TCP_TLS13("TCP + TLS 1.3"),
    WEBRTC_DC("WebRTC DataChannel"),
    ENCRYPTED_RELAY("Encrypted Relay")
}

enum class ConnectionStatus {
    IDLE,
    NEGOTIATING,
    DIRECT_CONNECTED,
    RELAY_CONNECTED,
    RECONNECTING,
    PAUSED,
    VERIFYING,
    COMPLETED,
    FAILED
}

enum class StreamStatus {
    ACTIVE,
    IDLE,
    WAITING,
    RETRYING,
    FAILED,
    COMPLETED
}

data class StreamTelemetry(
    val streamId: Int,
    val chunkId: String,
    val bytesTransferred: Long,
    val chunkSize: Long,
    val currentSpeedBps: Double,
    val status: StreamStatus,
    val retryCount: Int
)

data class TransferTelemetry(
    val transferId: String? = null,
    val totalBytes: Long = 0L,
    val completedBytes: Long = 0L,
    val remainingBytes: Long = 0L,
    val currentSpeedBps: Double = 0.0,
    val averageSpeedBps: Double = 0.0,
    val peakSpeedBps: Double = 0.0,
    val estimatedRemainingMs: Long? = null,
    val activeStreams: Int = 0,
    val idleStreams: Int = 0,
    val failedStreams: Int = 0,
    val transportType: TransportType = TransportType.NONE,
    val connectionStatus: ConnectionStatus = ConnectionStatus.IDLE,
    val activeElapsedMs: Long = 0L,
    val streamDetails: List<StreamTelemetry> = emptyList()
) {
    val progressFraction: Float
        get() = if (totalBytes <= 0L) 0f else (completedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)

    companion object {
        val Idle = TransferTelemetry()
    }
}

/**
 * Exponentially Weighted Moving Average (EWMA) throughput & ETA estimator.
 * Freezes elapsed time when paused and returns null ETA when unstable or insufficient samples exist.
 */
class EwmaSpeedEstimator(
    private val alpha: Double = 0.25,
    private val minSamplesForEta: Int = 3
) {
    private var smoothedBps: Double = 0.0
    private var sampleCount: Int = 0
    private var peakBps: Double = 0.0
    private var totalBytesSampled: Long = 0L
    private var activeElapsedMs: Long = 0L

    val currentSmoothedBps: Double get() = smoothedBps
    val peakSpeedBps: Double get() = peakBps
    val totalActiveElapsedMs: Long get() = activeElapsedMs
    val averageSpeedBps: Double
        get() = if (activeElapsedMs <= 0L) 0.0 else (totalBytesSampled * 1000.0) / activeElapsedMs

    fun recordSample(bytesDelta: Long, elapsedDeltaMs: Long, isPaused: Boolean = false) {
        if (isPaused || elapsedDeltaMs <= 0L || bytesDelta < 0L) return
        val instantBps = (bytesDelta * 1000.0) / elapsedDeltaMs
        activeElapsedMs += elapsedDeltaMs
        totalBytesSampled += bytesDelta
        if (instantBps > peakBps) peakBps = instantBps
        smoothedBps = if (sampleCount == 0) {
            instantBps
        } else {
            alpha * instantBps + (1.0 - alpha) * smoothedBps
        }
        sampleCount++
    }

    /**
     * ETA = Remaining Bytes / Smoothed Effective Throughput.
     * Returns null when sample count is too low or throughput collapses near zero.
     */
    fun estimateRemainingMs(remainingBytes: Long): Long? {
        if (remainingBytes <= 0L) return 0L
        if (sampleCount < minSamplesForEta) return null
        if (smoothedBps < 1024.0) return null // unstable / stalled link
        return ((remainingBytes / smoothedBps) * 1000.0).toLong().coerceAtLeast(0L)
    }

    fun reset() {
        smoothedBps = 0.0
        sampleCount = 0
        peakBps = 0.0
        totalBytesSampled = 0L
        activeElapsedMs = 0L
    }
}
