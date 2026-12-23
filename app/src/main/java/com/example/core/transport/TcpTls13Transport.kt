package com.example.core.transport

import com.example.core.protocol.OspFrameEnvelope
import com.example.core.protocol.SeenNonceCache
import com.example.core.security.OspTlsConfig
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.net.InetSocketAddress
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket

/**
 * Live TCP + TLS 1.3 socket transport adapter enforcing OspTlsConfig (no plaintext or legacy TLS).
 * Performs length-prefixed OSP v1.0 control frame exchange with strict timeouts.
 */
class TcpTls13Transport(
    private val socket: SSLSocket,
    override val route: OspTransportRoute = OspTransportRoute.DIRECT_LAN
) : OspTransportAdapter {

    override val type: OspTransportType = OspTransportType.TCP_TLS13

    @Volatile
    override var state: OspConnectionState = OspConnectionState.CONNECTED
        private set

    init {
        OspTlsConfig.applyStrictPolicy(socket)
    }

    override fun sendFrame(envelope: OspFrameEnvelope) {
        check(state == OspConnectionState.CONNECTED) { "Transport is not connected" }
        try {
            OspLengthPrefixedCodec.writeFrame(socket.outputStream, envelope)
        } catch (t: Throwable) {
            state = OspConnectionState.FAILED
            throw t
        }
    }

    override fun receiveFrame(nonceCache: SeenNonceCache?): Result<OspFrameEnvelope> {
        if (state != OspConnectionState.CONNECTED) {
            return Result.failure(IllegalStateException("Transport is not connected"))
        }
        return OspLengthPrefixedCodec.readFrame(socket.inputStream, nonceCache = nonceCache)
            .onFailure { state = OspConnectionState.FAILED }
    }

    override fun close() {
        state = OspConnectionState.DISCONNECTED
        runCatching { socket.close() }
    }

    companion object {
        fun connect(
            host: String,
            port: Int,
            sslContext: SSLContext,
            connectTimeoutMs: Int = 8_000,
            readTimeoutMs: Int = 15_000
        ): TcpTls13Transport {
            val rawSocket = sslContext.socketFactory.createSocket() as SSLSocket
            rawSocket.soTimeout = readTimeoutMs
            OspTlsConfig.applyStrictPolicy(rawSocket)
            rawSocket.connect(InetSocketAddress(host, port), connectTimeoutMs)
            rawSocket.startHandshake()
            return TcpTls13Transport(rawSocket, OspTransportRoute.DIRECT_LAN)
        }
    }
}

/**
 * In-memory bidirectional stream transport strictly for JVM unit tests
 * validating length-prefixed framing + M5 handshakes without physical sockets.
 */
class LoopbackStreamTransport(
    private val input: PipedInputStream,
    private val output: PipedOutputStream,
    override val type: OspTransportType = OspTransportType.TCP_TLS13,
    override val route: OspTransportRoute = OspTransportRoute.DIRECT_LAN
) : OspTransportAdapter {

    @Volatile
    override var state: OspConnectionState = OspConnectionState.CONNECTED
        private set

    override fun sendFrame(envelope: OspFrameEnvelope) {
        check(state == OspConnectionState.CONNECTED) { "Loopback transport closed" }
        OspLengthPrefixedCodec.writeFrame(output, envelope)
    }

    override fun receiveFrame(nonceCache: SeenNonceCache?): Result<OspFrameEnvelope> {
        if (state != OspConnectionState.CONNECTED) {
            return Result.failure(IllegalStateException("Loopback transport closed"))
        }
        return OspLengthPrefixedCodec.readFrame(input, nonceCache = nonceCache)
    }

    override fun close() {
        state = OspConnectionState.DISCONNECTED
        runCatching { input.close() }
        runCatching { output.close() }
    }

    companion object {
        fun createPair(): Pair<LoopbackStreamTransport, LoopbackStreamTransport> {
            val aToBOut = PipedOutputStream()
            val aToBIn = PipedInputStream(aToBOut, 131_072)
            val bToAOut = PipedOutputStream()
            val bToAIn = PipedInputStream(bToAOut, 131_072)
            val peerA = LoopbackStreamTransport(bToAIn, aToBOut)
            val peerB = LoopbackStreamTransport(aToBIn, bToAOut)
            return peerA to peerB
        }
    }
}
