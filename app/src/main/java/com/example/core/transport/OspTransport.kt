package com.example.core.transport

import com.example.core.protocol.OspFrameCodec
import com.example.core.protocol.OspFrameEnvelope
import com.example.core.protocol.OspFrameValidationException
import com.example.core.protocol.SeenNonceCache
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets

enum class OspTransportType(val wireId: String, val label: String) {
    QUIC("QUIC", "QUIC (UDP/TLS 1.3)"),
    TCP_TLS13("TCP_TLS13", "TCP + TLS 1.3"),
    WEBRTC_DC("WEBRTC_DC", "WebRTC DataChannel"),
    ENCRYPTED_RELAY("RELAY", "Encrypted Relay")
}

enum class OspTransportMode(val label: String, val description: String) {
    TURBO("Turbo", "Prefers QUIC or TCP+TLS 1.3 with maximum allowed streams"),
    BALANCED("Balanced", "Prefers TCP+TLS 1.3 for reliable speed and battery balance"),
    COMPATIBILITY("Compatibility", "Conservative stream count over TCP+TLS 1.3 or WebRTC")
}

enum class OspTransportRoute(val disclosureLabel: String) {
    DIRECT_LAN("Direct LAN (Encrypted)"),
    DIRECT_WAN("Direct P2P (Encrypted)"),
    ENCRYPTED_RELAY("Via Encrypted Relay (E2EE)")
}

enum class OspConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    FAILED
}

data class NegotiatedTransport(
    val type: OspTransportType,
    val route: OspTransportRoute,
    val disclosure: String
)

interface OspTransportAdapter {
    val type: OspTransportType
    val route: OspTransportRoute
    val state: OspConnectionState

    fun sendFrame(envelope: OspFrameEnvelope)
    fun receiveFrame(nonceCache: SeenNonceCache? = null): Result<OspFrameEnvelope>
    fun close()
}

/**
 * Deterministic transport negotiator enforcing encryption-only routing and honest relay disclosure.
 */
object OspTransportSelector {
    fun selectTransport(
        mode: OspTransportMode,
        localAvailable: Set<OspTransportType>,
        peerAdvertisedWireIds: List<String>,
        allowRelayFallback: Boolean,
        directReachable: Boolean
    ): Result<NegotiatedTransport> = runCatching {
        val peerSet = peerAdvertisedWireIds.toSet()
        val preferredOrder = when (mode) {
            OspTransportMode.TURBO -> listOf(
                OspTransportType.QUIC,
                OspTransportType.TCP_TLS13,
                OspTransportType.WEBRTC_DC
            )
            OspTransportMode.BALANCED -> listOf(
                OspTransportType.TCP_TLS13,
                OspTransportType.QUIC,
                OspTransportType.WEBRTC_DC
            )
            OspTransportMode.COMPATIBILITY -> listOf(
                OspTransportType.TCP_TLS13,
                OspTransportType.WEBRTC_DC,
                OspTransportType.QUIC
            )
        }

        if (directReachable) {
            val directMatch = preferredOrder.firstOrNull {
                it in localAvailable && it.wireId in peerSet
            }
            if (directMatch != null) {
                return@runCatching NegotiatedTransport(
                    type = directMatch,
                    route = OspTransportRoute.DIRECT_LAN,
                    disclosure = OspTransportRoute.DIRECT_LAN.disclosureLabel
                )
            }
        }

        if (allowRelayFallback &&
            OspTransportType.ENCRYPTED_RELAY in localAvailable &&
            OspTransportType.ENCRYPTED_RELAY.wireId in peerSet
        ) {
            return@runCatching NegotiatedTransport(
                type = OspTransportType.ENCRYPTED_RELAY,
                route = OspTransportRoute.ENCRYPTED_RELAY,
                disclosure = OspTransportRoute.ENCRYPTED_RELAY.disclosureLabel
            )
        }

        error(
            if (!directReachable && !allowRelayFallback) {
                "Direct peer route unreachable and encrypted relay fallback is disabled."
            } else {
                "No mutually supported encrypted transport available."
            }
        )
    }
}

/**
 * Safe 4-byte big-endian length-prefixed framing for OSP v1.0 control envelopes.
 * Rejects invalid/oversized lengths BEFORE allocating frame byte arrays to prevent OOM DoS.
 */
object OspLengthPrefixedCodec {
    fun writeFrame(output: OutputStream, envelope: OspFrameEnvelope) {
        val jsonBytes = OspFrameCodec.encode(envelope).toByteArray(StandardCharsets.UTF_8)
        if (jsonBytes.size > OspFrameCodec.MAX_FRAME_BYTES) {
            throw OspFrameValidationException.OversizedFrame(jsonBytes.size)
        }
        val dataOut = DataOutputStream(output)
        dataOut.writeInt(jsonBytes.size)
        dataOut.write(jsonBytes)
        dataOut.flush()
    }

    fun readFrame(
        input: InputStream,
        nowMs: Long = System.currentTimeMillis(),
        nonceCache: SeenNonceCache? = null
    ): Result<OspFrameEnvelope> = runCatching {
        val dataIn = DataInputStream(input)
        val length = dataIn.readInt()
        if (length <= 0) {
            throw OspFrameValidationException.MalformedFrame("Invalid frame length: $length")
        }
        if (length > OspFrameCodec.MAX_FRAME_BYTES) {
            throw OspFrameValidationException.OversizedFrame(length)
        }
        val buffer = ByteArray(length)
        dataIn.readFully(buffer)
        val rawJson = String(buffer, StandardCharsets.UTF_8)
        OspFrameCodec.decodeAndValidate(rawJson, nowMs = nowMs, nonceCache = nonceCache).getOrThrow()
    }
}
