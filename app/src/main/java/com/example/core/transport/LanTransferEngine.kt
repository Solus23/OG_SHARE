package com.example.core.transport

import com.example.core.engine.HyperSplitPlanner
import com.example.core.engine.HyperVerify
import com.example.core.engine.StorageConfinement
import com.example.core.protocol.OspFrameCodec
import com.example.core.protocol.OspMessageType
import com.example.core.protocol.OspProtocol
import com.example.core.protocol.OspRejectReason
import com.example.core.protocol.OspTransferManifest
import com.example.core.protocol.OspTransferRejectPayload
import com.example.core.protocol.SeenNonceCache
import com.example.core.security.IdentityKeyProvider
import com.example.core.security.OspHandshakeSession
import com.example.core.security.OspTlsConfig
import com.example.core.telemetry.ConnectionStatus
import com.example.core.telemetry.EwmaSpeedEstimator
import com.example.core.telemetry.StreamStatus
import com.example.core.telemetry.StreamTelemetry
import com.example.core.telemetry.TransferTelemetry
import com.example.core.telemetry.TransportType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.RandomAccessFile
import java.net.InetSocketAddress
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket

data class IncomingLanOfferRequest(
    val offerId: String,
    val peerDeviceId: String,
    val peerDisplayName: String,
    val peerFingerprintPrefix: String,
    val sasCode: String,
    val fileName: String,
    val mimeType: String,
    val totalSizeBytes: Long,
    val isPeerTrusted: Boolean
)

data class ReceivedLanFile(
    val transferId: String,
    val peerDeviceId: String,
    val peerDisplayName: String,
    val manifest: OspTransferManifest,
    val savedFile: File,
    val sha256Hex: String
)

data class LanSendResult(
    val transferId: String,
    val fileName: String,
    val totalSizeBytes: Long,
    val sha256Hex: String,
    val sasCode: String
)

data class LanServerStatus(
    val isRunning: Boolean = false,
    val boundPort: Int = 0,
    val lastError: String? = null
)

object LanWireProtocol {
    const val DEFAULT_PORT = 47821
    const val MAX_WIRE_CHUNK_BYTES = 1_048_576 // 1 MB hard cap per binary chunk frame
    const val CHUNK_MAGIC = 0x4F474348 // "OGCH"
    const val MAX_FILE_SIZE_BYTES = 16L * 1024L * 1024L * 1024L // 16 GB safety cap

    fun writeChunkFrame(out: DataOutputStream, chunkIndex: Int, data: ByteArray, length: Int = data.size) {
        require(length in 0..MAX_WIRE_CHUNK_BYTES) { "Chunk frame exceeds $MAX_WIRE_CHUNK_BYTES bytes" }
        out.writeInt(CHUNK_MAGIC)
        out.writeInt(chunkIndex)
        out.writeInt(length)
        if (length > 0) out.write(data, 0, length)
        out.flush()
    }

    fun readChunkFrame(input: DataInputStream): Pair<Int, ByteArray> {
        val magic = input.readInt()
        require(magic == CHUNK_MAGIC) { "Invalid chunk magic header" }
        val chunkIndex = input.readInt()
        val length = input.readInt()
        require(chunkIndex >= 0) { "Negative chunk index" }
        require(length in 0..MAX_WIRE_CHUNK_BYTES) { "Oversized chunk frame: $length" }
        val buf = ByteArray(length)
        if (length > 0) input.readFully(buf)
        return chunkIndex to buf
    }
}

/**
 * Real TCP + TLS 1.3 LAN receiver server enforcing:
 * - Strict TLS 1.3 socket configuration (OspTlsConfig)
 * - Mutual ECDSA P-256 authentication + 6-digit SAS code (OspHandshakeSession)
 * - Explicit receiver approval before accepting bytes
 * - Confined staging & atomic commit with streaming HyperVerify SHA-256 check
 */
class LanTransferServer(
    private val localDeviceId: String,
    private val localDisplayName: String,
    private val localPlatform: String = "android",
    private val localOsVersion: String,
    private val identityProvider: IdentityKeyProvider,
    private val stagingDir: File,
    private val outputDir: File,
    private val isPeerTrusted: (String) -> Boolean = { false },
    private val isPeerRevoked: (String) -> Boolean = { false },
    private val onApprovalRequest: suspend (IncomingLanOfferRequest) -> Boolean,
    private val onFileReceived: suspend (ReceivedLanFile) -> Unit,
    private val onTelemetryUpdate: (TransferTelemetry) -> Unit = {},
    private val sslContextProvider: () -> SSLContext = { LanTlsContextFactory.createServerSslContext() }
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _status = MutableStateFlow(LanServerStatus())
    val status: StateFlow<LanServerStatus> = _status.asStateFlow()

    @Volatile
    private var serverSocket: SSLServerSocket? = null
    private var acceptJob: Job? = null

    fun start(preferredPort: Int = LanWireProtocol.DEFAULT_PORT): Int {
        if (serverSocket != null && serverSocket?.isClosed == false) {
            return _status.value.boundPort
        }
        return try {
            val ctx = sslContextProvider()
            val ss = try {
                (ctx.serverSocketFactory.createServerSocket(preferredPort, 16) as SSLServerSocket)
            } catch (_: Throwable) {
                (ctx.serverSocketFactory.createServerSocket(0, 16) as SSLServerSocket)
            }
            val tlsParams = OspTlsConfig.createStrictSslParameters(
                supportedProtocols = ss.supportedProtocols,
                supportedCiphers = ss.supportedCipherSuites,
                restrictCiphers = !OspTlsConfig.isConscryptSocket(ss)
            )
            ss.sslParameters = tlsParams
            ss.enabledProtocols = arrayOf(OspTlsConfig.REQUIRED_PROTOCOL)
            ss.reuseAddress = true
            serverSocket = ss
            val boundPort = ss.localPort
            _status.value = LanServerStatus(isRunning = true, boundPort = boundPort, lastError = null)

            acceptJob = scope.launch {
                while (isActive && !ss.isClosed) {
                    val clientSocket = try {
                        ss.accept() as SSLSocket
                    } catch (_: Throwable) {
                        if (ss.isClosed) break else continue
                    }
                    launch { handleClient(clientSocket) }
                }
            }
            boundPort
        } catch (t: Throwable) {
            _status.value = LanServerStatus(isRunning = false, boundPort = 0, lastError = t.message)
            0
        }
    }

    fun stop() {
        runCatching { serverSocket?.close() }
        serverSocket = null
        acceptJob?.cancel()
        acceptJob = null
        _status.value = LanServerStatus(isRunning = false, boundPort = 0, lastError = null)
    }

    private suspend fun handleClient(socket: SSLSocket) {
        var stagingFile: File? = null
        try {
            socket.soTimeout = 30_000
            OspTlsConfig.applyStrictPolicy(socket)
            socket.startHandshake()
            OspTlsConfig.verifyNegotiatedSession(socket)

            val inStream = socket.inputStream
            val outStream = socket.outputStream
            val dataIn = DataInputStream(inStream)
            val dataOut = DataOutputStream(outStream)
            val nonceCache = SeenNonceCache()

            // 1. Receive client HELLO and adopt shared sessionId for mutual transcript + SAS derivation
            val clientHello = OspLengthPrefixedCodec.readFrame(inStream, nonceCache = nonceCache).getOrThrow()
            val session = OspHandshakeSession(
                localDeviceId = localDeviceId,
                localDisplayName = localDisplayName,
                localPlatform = localPlatform,
                localOsVersion = localOsVersion,
                identityProvider = identityProvider,
                nonceCache = nonceCache,
                isPeerRevoked = isPeerRevoked,
                sessionId = clientHello.sessionId
            )
            session.processHelloFrame(clientHello).getOrThrow()

            // 2. Send server HELLO + AUTH_CHALLENGE
            OspLengthPrefixedCodec.writeFrame(outStream, session.createHelloFrame())
            val serverChallenge = session.createAuthChallengeFrame()
            OspLengthPrefixedCodec.writeFrame(outStream, serverChallenge)

            // 3. Receive client AUTH_CHALLENGE + AUTH_ACCEPT
            val clientChallenge = OspLengthPrefixedCodec.readFrame(inStream, nonceCache = nonceCache).getOrThrow()
            val clientAccept = OspLengthPrefixedCodec.readFrame(inStream, nonceCache = nonceCache).getOrThrow()

            // 4. Prepare server AUTH_ACCEPT first (sets peerChallengeNonce), then verify client's signature & SAS
            val serverAccept = session.createAuthAcceptFrame(clientChallenge).getOrThrow()
            val sasCode = session.verifyAuthAcceptFrame(clientAccept).getOrThrow()
            OspLengthPrefixedCodec.writeFrame(outStream, serverAccept)

            // Authenticate after mutual signature + SAS verification (explicit approval gate follows below)
            val summary = session.confirmSasMatch(true)

            // 5. Receive TRANSFER_OFFER
            val offerFrame = OspLengthPrefixedCodec.readFrame(inStream, nonceCache = nonceCache).getOrThrow()
            require(offerFrame.type == OspMessageType.TRANSFER_OFFER.name) { "Expected TRANSFER_OFFER" }
            val manifest = OspProtocol.manifestFromJson(offerFrame.payloadJson)
                ?: error("Malformed transfer manifest")
            require(manifest.totalSizeBytes in 0L..LanWireProtocol.MAX_FILE_SIZE_BYTES) {
                "Transfer exceeds maximum allowed file size"
            }
            require(HyperSplitPlanner.verifyChunkIntegrity(manifest.chunks, manifest.totalSizeBytes)) {
                "Manifest chunk layout failed integrity check"
            }
            val safeFileName = OspProtocol.sanitizeFileName(manifest.fileName)
            val safeManifest = manifest.copy(fileName = safeFileName)

            val request = IncomingLanOfferRequest(
                offerId = UUID.randomUUID().toString(),
                peerDeviceId = summary.peerDeviceId,
                peerDisplayName = summary.peerDisplayName,
                peerFingerprintPrefix = summary.peerFingerprint.take(12).uppercase(),
                sasCode = sasCode,
                fileName = safeFileName,
                mimeType = safeManifest.mimeType,
                totalSizeBytes = safeManifest.totalSizeBytes,
                isPeerTrusted = isPeerTrusted(summary.peerDeviceId)
            )

            // 6. Explicit receiver approval
            val approved = onApprovalRequest(request)
            if (!approved) {
                sendReject(outStream, session, OspRejectReason.USER_DECLINED, "Receiver declined transfer")
                return
            }

            if (!stagingDir.exists()) stagingDir.mkdirs()
            if (!outputDir.exists()) outputDir.mkdirs()
            if (outputDir.usableSpace < safeManifest.totalSizeBytes) {
                sendReject(outStream, session, OspRejectReason.LOW_STORAGE, "Insufficient storage space")
                return
            }

            OspLengthPrefixedCodec.writeFrame(
                outStream,
                com.example.core.protocol.OspFrameEnvelope(
                    type = OspMessageType.TRANSFER_ACCEPT.name,
                    sessionId = session.sessionId,
                    senderDeviceId = localDeviceId,
                    timestampMs = System.currentTimeMillis(),
                    nonce = OspFrameCodec.generateNonce(16),
                    payloadJson = "{\"transferId\":\"${safeManifest.transferId}\"}"
                )
            )

            // 7. Receive bounded binary chunk frames into confined staging file
            val safeId = StorageConfinement.sanitizeTransferId(safeManifest.transferId)
            stagingFile = StorageConfinement.resolveConfinedFile(stagingDir, "$safeId.incoming.part")
            val estimator = EwmaSpeedEstimator()
            var receivedBytes = 0L

            RandomAccessFile(stagingFile, "rw").use { raf ->
                raf.setLength(safeManifest.totalSizeBytes)
                var receivedFrames = 0
                while (receivedBytes < safeManifest.totalSizeBytes) {
                    val startMs = System.currentTimeMillis()
                    val (frameIdx, chunkBytes) = LanWireProtocol.readChunkFrame(dataIn)
                    val offset = receivedBytes
                    require(offset + chunkBytes.size <= safeManifest.totalSizeBytes) {
                        "Sender exceeded declared file size"
                    }
                    raf.seek(offset)
                    raf.write(chunkBytes)
                    receivedBytes += chunkBytes.size
                    receivedFrames++
                    val elapsedMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                    estimator.recordSample(chunkBytes.size.toLong(), elapsedMs, isPaused = false)
                    onTelemetryUpdate(
                        TransferTelemetry(
                            transferId = safeManifest.transferId,
                            totalBytes = safeManifest.totalSizeBytes,
                            completedBytes = receivedBytes,
                            remainingBytes = (safeManifest.totalSizeBytes - receivedBytes).coerceAtLeast(0L),
                            currentSpeedBps = estimator.currentSmoothedBps,
                            averageSpeedBps = estimator.averageSpeedBps,
                            peakSpeedBps = estimator.peakSpeedBps,
                            estimatedRemainingMs = estimator.estimateRemainingMs(safeManifest.totalSizeBytes - receivedBytes),
                            activeStreams = 1,
                            idleStreams = 0,
                            failedStreams = 0,
                            transportType = TransportType.TCP_TLS13,
                            connectionStatus = ConnectionStatus.DIRECT_CONNECTED,
                            activeElapsedMs = estimator.totalActiveElapsedMs,
                            streamDetails = listOf(
                                StreamTelemetry(
                                    streamId = 1,
                                    chunkId = "#$frameIdx",
                                    bytesTransferred = receivedBytes,
                                    chunkSize = safeManifest.totalSizeBytes,
                                    currentSpeedBps = estimator.currentSmoothedBps,
                                    status = StreamStatus.ACTIVE,
                                    retryCount = 0
                                )
                            )
                        )
                    )
                    if (receivedFrames > 1_000_000) error("Exceeded frame limit")
                }
                raf.fd.sync()
            }

            // 8. Full-file streaming HyperVerify SHA-256 check
            onTelemetryUpdate(
                TransferTelemetry(
                    transferId = safeManifest.transferId,
                    totalBytes = safeManifest.totalSizeBytes,
                    completedBytes = safeManifest.totalSizeBytes,
                    remainingBytes = 0L,
                    currentSpeedBps = 0.0,
                    averageSpeedBps = estimator.averageSpeedBps,
                    peakSpeedBps = estimator.peakSpeedBps,
                    estimatedRemainingMs = null,
                    activeStreams = 0,
                    idleStreams = 0,
                    failedStreams = 0,
                    transportType = TransportType.TCP_TLS13,
                    connectionStatus = ConnectionStatus.VERIFYING,
                    activeElapsedMs = estimator.totalActiveElapsedMs
                )
            )
            val actualHash = FileInputStream(stagingFile).use { HyperVerify.computeSha256(it) }
            if (!HyperVerify.verifyMatch(safeManifest.sha256Hex, actualHash)) {
                stagingFile.delete()
                sendReject(outStream, session, OspRejectReason.SIGNATURE_INVALID, "SHA-256 verification failed")
                onTelemetryUpdate(TransferTelemetry.Idle.copy(connectionStatus = ConnectionStatus.FAILED))
                return
            }

            val finalFile = StorageConfinement.resolveConfinedFile(outputDir, safeFileName)
            if (finalFile.exists()) finalFile.delete()
            if (!stagingFile.renameTo(finalFile)) {
                stagingFile.copyTo(finalFile, overwrite = true)
                stagingFile.delete()
            }
            stagingFile = null

            OspLengthPrefixedCodec.writeFrame(
                outStream,
                com.example.core.protocol.OspFrameEnvelope(
                    type = OspMessageType.TRANSFER_COMPLETE.name,
                    sessionId = session.sessionId,
                    senderDeviceId = localDeviceId,
                    timestampMs = System.currentTimeMillis(),
                    nonce = OspFrameCodec.generateNonce(16),
                    payloadJson = "{\"sha256Hex\":\"$actualHash\"}"
                )
            )

            onTelemetryUpdate(
                TransferTelemetry(
                    transferId = safeManifest.transferId,
                    totalBytes = safeManifest.totalSizeBytes,
                    completedBytes = safeManifest.totalSizeBytes,
                    remainingBytes = 0L,
                    currentSpeedBps = 0.0,
                    averageSpeedBps = estimator.averageSpeedBps,
                    peakSpeedBps = estimator.peakSpeedBps,
                    estimatedRemainingMs = 0L,
                    activeStreams = 0,
                    idleStreams = 0,
                    failedStreams = 0,
                    transportType = TransportType.TCP_TLS13,
                    connectionStatus = ConnectionStatus.COMPLETED,
                    activeElapsedMs = estimator.totalActiveElapsedMs
                )
            )

            onFileReceived(
                ReceivedLanFile(
                    transferId = safeManifest.transferId,
                    peerDeviceId = summary.peerDeviceId,
                    peerDisplayName = summary.peerDisplayName,
                    manifest = safeManifest,
                    savedFile = finalFile,
                    sha256Hex = actualHash
                )
            )
        } catch (t: Throwable) {
            stagingFile?.delete()
            _status.value = _status.value.copy(
                lastError = "${t.javaClass.simpleName}: ${t.message ?: "session failed"}"
            )
        } finally {
            runCatching { socket.close() }
        }
    }

    private fun sendReject(
        out: java.io.OutputStream,
        session: OspHandshakeSession,
        reason: OspRejectReason,
        detail: String
    ) {
        runCatching {
            OspLengthPrefixedCodec.writeFrame(
                out,
                com.example.core.protocol.OspFrameEnvelope(
                    type = OspMessageType.TRANSFER_REJECT.name,
                    sessionId = session.sessionId,
                    senderDeviceId = localDeviceId,
                    timestampMs = System.currentTimeMillis(),
                    nonce = OspFrameCodec.generateNonce(16),
                    payloadJson = OspFrameCodec.encodePayload(
                        OspTransferRejectPayload::class.java,
                        OspTransferRejectPayload(reason = reason.name, detail = detail)
                    )
                )
            )
        }
    }
}

/**
 * Real TCP + TLS 1.3 LAN sender client completing mutual ECDSA P-256 auth + bounded chunk streaming.
 */
object LanTransferClient {
    suspend fun sendStream(
        host: String,
        port: Int,
        localDeviceId: String,
        localDisplayName: String,
        localPlatform: String = "android",
        localOsVersion: String,
        identityProvider: IdentityKeyProvider,
        fileName: String,
        mimeType: String,
        totalSizeBytes: Long,
        sha256Hex: String,
        chunkSizeBytes: Long,
        openInputStream: () -> InputStream,
        isCancelled: () -> Boolean = { false },
        onTelemetryUpdate: (TransferTelemetry) -> Unit = {},
        onSasReady: (String) -> Unit = {},
        sslContext: SSLContext = LanTlsContextFactory.createPeerToPeerClientSslContext(),
        connectTimeoutMs: Int = 8_000,
        readTimeoutMs: Int = 30_000,
        corruptFirstByteForTest: Boolean = false
    ): Result<LanSendResult> = withContext(Dispatchers.IO) {
        var socket: SSLSocket? = null
        runCatching {
            require(host.isNotBlank()) { "Peer host cannot be blank" }
            require(port in 1..65535) { "Invalid peer port" }
            require(totalSizeBytes in 0L..LanWireProtocol.MAX_FILE_SIZE_BYTES) {
                "File exceeds max transferable size"
            }

            val safeName = OspProtocol.sanitizeFileName(fileName)
            val chunks = HyperSplitPlanner.planChunks(totalSizeBytes, chunkSizeBytes)
            val transferId = UUID.randomUUID().toString()
            val manifest = OspTransferManifest(
                transferId = transferId,
                fileName = safeName,
                mimeType = mimeType.ifBlank { "application/octet-stream" },
                totalSizeBytes = totalSizeBytes,
                chunkSizeBytes = chunkSizeBytes,
                chunkCount = chunks.size,
                sha256Hex = sha256Hex,
                chunks = chunks
            )

            val s = sslContext.socketFactory.createSocket() as SSLSocket
            socket = s
            s.soTimeout = readTimeoutMs
            OspTlsConfig.applyStrictPolicy(s)
            s.connect(InetSocketAddress(host, port), connectTimeoutMs)
            s.startHandshake()
            OspTlsConfig.verifyNegotiatedSession(s)

            val inStream = s.inputStream
            val outStream = s.outputStream
            val dataOut = DataOutputStream(outStream)
            val nonceCache = SeenNonceCache()

            val session = OspHandshakeSession(
                localDeviceId = localDeviceId,
                localDisplayName = localDisplayName,
                localPlatform = localPlatform,
                localOsVersion = localOsVersion,
                identityProvider = identityProvider,
                nonceCache = nonceCache
            )

            // 1. Send client HELLO
            OspLengthPrefixedCodec.writeFrame(outStream, session.createHelloFrame())

            // 2. Receive server HELLO + AUTH_CHALLENGE
            val serverHello = OspLengthPrefixedCodec.readFrame(inStream, nonceCache = nonceCache).getOrThrow()
            session.processHelloFrame(serverHello).getOrThrow()
            val serverChallenge = OspLengthPrefixedCodec.readFrame(inStream, nonceCache = nonceCache).getOrThrow()

            // 3. Send client AUTH_CHALLENGE + AUTH_ACCEPT
            val clientChallenge = session.createAuthChallengeFrame()
            OspLengthPrefixedCodec.writeFrame(outStream, clientChallenge)
            val clientAccept = session.createAuthAcceptFrame(serverChallenge).getOrThrow()
            OspLengthPrefixedCodec.writeFrame(outStream, clientAccept)

            // 4. Receive server AUTH_ACCEPT
            val serverAccept = OspLengthPrefixedCodec.readFrame(inStream, nonceCache = nonceCache).getOrThrow()
            val sasCode = session.verifyAuthAcceptFrame(serverAccept).getOrThrow()
            onSasReady(sasCode)
            session.confirmSasMatch(true)

            // 5. Send TRANSFER_OFFER
            OspLengthPrefixedCodec.writeFrame(
                outStream,
                com.example.core.protocol.OspFrameEnvelope(
                    type = OspMessageType.TRANSFER_OFFER.name,
                    sessionId = session.sessionId,
                    senderDeviceId = localDeviceId,
                    timestampMs = System.currentTimeMillis(),
                    nonce = OspFrameCodec.generateNonce(16),
                    payloadJson = OspProtocol.manifestToJson(manifest)
                )
            )

            // 6. Wait for TRANSFER_ACCEPT or TRANSFER_REJECT
            val decision = OspLengthPrefixedCodec.readFrame(inStream, nonceCache = nonceCache).getOrThrow()
            if (decision.type == OspMessageType.TRANSFER_REJECT.name) {
                val rej = OspFrameCodec.decodePayload(OspTransferRejectPayload::class.java, decision.payloadJson)
                    .getOrNull()
                error(rej?.detail?.ifBlank { rej.reason } ?: "Receiver declined transfer")
            }
            require(decision.type == OspMessageType.TRANSFER_ACCEPT.name) {
                "Unexpected response: ${decision.type}"
            }

            // 7. Stream real bytes in bounded frames
            val estimator = EwmaSpeedEstimator()
            val buf = ByteArray(LanWireProtocol.MAX_WIRE_CHUNK_BYTES.coerceAtMost(262_144))
            var sentBytes = 0L
            var frameIndex = 0
            val flipped = AtomicBoolean(false)

            openInputStream().use { src ->
                while (true) {
                    if (isCancelled()) throw CancellationException("Transfer cancelled by sender")
                    val startMs = System.currentTimeMillis()
                    val read = src.read(buf)
                    if (read <= 0) break
                    if (corruptFirstByteForTest && flipped.compareAndSet(false, true)) {
                        buf[0] = (buf[0].toInt() xor 0xFF).toByte()
                    }
                    LanWireProtocol.writeChunkFrame(dataOut, frameIndex, buf, read)
                    sentBytes += read
                    frameIndex++
                    val elapsedMs = (System.currentTimeMillis() - startMs).coerceAtLeast(1L)
                    estimator.recordSample(read.toLong(), elapsedMs, isPaused = false)
                    onTelemetryUpdate(
                        TransferTelemetry(
                            transferId = transferId,
                            totalBytes = totalSizeBytes,
                            completedBytes = sentBytes,
                            remainingBytes = (totalSizeBytes - sentBytes).coerceAtLeast(0L),
                            currentSpeedBps = estimator.currentSmoothedBps,
                            averageSpeedBps = estimator.averageSpeedBps,
                            peakSpeedBps = estimator.peakSpeedBps,
                            estimatedRemainingMs = estimator.estimateRemainingMs((totalSizeBytes - sentBytes).coerceAtLeast(0L)),
                            activeStreams = 1,
                            idleStreams = 0,
                            failedStreams = 0,
                            transportType = TransportType.TCP_TLS13,
                            connectionStatus = ConnectionStatus.DIRECT_CONNECTED,
                            activeElapsedMs = estimator.totalActiveElapsedMs,
                            streamDetails = listOf(
                                StreamTelemetry(
                                    streamId = 1,
                                    chunkId = "#$frameIndex",
                                    bytesTransferred = sentBytes,
                                    chunkSize = totalSizeBytes,
                                    currentSpeedBps = estimator.currentSmoothedBps,
                                    status = StreamStatus.ACTIVE,
                                    retryCount = 0
                                )
                            )
                        )
                    )
                }
            }

            // 8. Confirm remote HyperVerify SHA-256 completion
            val finish = OspLengthPrefixedCodec.readFrame(inStream, nonceCache = nonceCache).getOrThrow()
            if (finish.type == OspMessageType.TRANSFER_REJECT.name) {
                val rej = OspFrameCodec.decodePayload(OspTransferRejectPayload::class.java, finish.payloadJson)
                    .getOrNull()
                error(rej?.detail?.ifBlank { rej.reason } ?: "Remote integrity check failed")
            }
            require(finish.type == OspMessageType.TRANSFER_COMPLETE.name) {
                "Transfer did not receive completion confirmation"
            }

            onTelemetryUpdate(
                TransferTelemetry(
                    transferId = transferId,
                    totalBytes = totalSizeBytes,
                    completedBytes = totalSizeBytes,
                    remainingBytes = 0L,
                    currentSpeedBps = 0.0,
                    averageSpeedBps = estimator.averageSpeedBps,
                    peakSpeedBps = estimator.peakSpeedBps,
                    estimatedRemainingMs = 0L,
                    activeStreams = 0,
                    idleStreams = 0,
                    failedStreams = 0,
                    transportType = TransportType.TCP_TLS13,
                    connectionStatus = ConnectionStatus.COMPLETED,
                    activeElapsedMs = estimator.totalActiveElapsedMs
                )
            )

            LanSendResult(
                transferId = transferId,
                fileName = safeName,
                totalSizeBytes = totalSizeBytes,
                sha256Hex = sha256Hex,
                sasCode = sasCode
            )
        }.also {
            runCatching { socket?.close() }
        }
    }
}
