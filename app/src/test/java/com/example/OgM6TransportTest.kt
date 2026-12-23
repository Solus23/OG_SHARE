package com.example

import com.example.core.protocol.OspFrameValidationException
import com.example.core.protocol.SeenNonceCache
import com.example.core.security.OspHandshakeSession
import com.example.core.security.SoftwareEcdsaIdentityProvider
import com.example.core.transport.LoopbackStreamTransport
import com.example.core.transport.OspLengthPrefixedCodec
import com.example.core.transport.OspTransportMode
import com.example.core.transport.OspTransportRoute
import com.example.core.transport.OspTransportSelector
import com.example.core.transport.OspTransportType
import com.example.core.transport.QrTurboSessionManager
import com.example.core.transport.SignalingEndpointValidator
import com.example.core.transport.SignalingEnvelope
import com.example.core.transport.SignalingMessageType
import com.example.core.transport.UnconfiguredEncryptedRelayClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import org.junit.Test

class OgM6TransportTest {

    @Test
    fun transportSelector_honorsModesAndRelayDisclosure() {
        val allLocal = OspTransportType.entries.toSet()

        val turbo = OspTransportSelector.selectTransport(
            mode = OspTransportMode.TURBO,
            localAvailable = allLocal,
            peerAdvertisedWireIds = listOf("TCP_TLS13", "QUIC"),
            allowRelayFallback = false,
            directReachable = true
        ).getOrThrow()
        assertEquals(OspTransportType.QUIC, turbo.type)
        assertEquals(OspTransportRoute.DIRECT_LAN, turbo.route)

        val balanced = OspTransportSelector.selectTransport(
            mode = OspTransportMode.BALANCED,
            localAvailable = allLocal,
            peerAdvertisedWireIds = listOf("TCP_TLS13", "QUIC"),
            allowRelayFallback = false,
            directReachable = true
        ).getOrThrow()
        assertEquals(OspTransportType.TCP_TLS13, balanced.type)

        // Direct unreachable + relay disabled -> failure
        val blocked = OspTransportSelector.selectTransport(
            mode = OspTransportMode.COMPATIBILITY,
            localAvailable = allLocal,
            peerAdvertisedWireIds = listOf("TCP_TLS13", "RELAY"),
            allowRelayFallback = false,
            directReachable = false
        )
        assertTrue(blocked.isFailure)

        // Direct unreachable + relay enabled -> explicit disclosure
        val relay = OspTransportSelector.selectTransport(
            mode = OspTransportMode.COMPATIBILITY,
            localAvailable = allLocal,
            peerAdvertisedWireIds = listOf("TCP_TLS13", "RELAY"),
            allowRelayFallback = true,
            directReachable = false
        ).getOrThrow()
        assertEquals(OspTransportType.ENCRYPTED_RELAY, relay.type)
        assertEquals(OspTransportRoute.ENCRYPTED_RELAY, relay.route)
        assertTrue(relay.disclosure.contains("Encrypted Relay"))
    }

    @Test
    fun loopbackTransport_exchangesFramedHandshakeAndRejectsBadLengths() {
        val (chanA, chanB) = LoopbackStreamTransport.createPair()
        val idA = SoftwareEcdsaIdentityProvider("a")
        val idB = SoftwareEcdsaIdentityProvider("b")
        val sessA = OspHandshakeSession("dev-a", "A", "android", "14", idA, sessionId = "s-loop")
        val sessB = OspHandshakeSession("dev-b", "B", "android", "14", idB, sessionId = "s-loop")
        val cache = SeenNonceCache()

        val hello = sessA.createHelloFrame()
        chanA.sendFrame(hello)
        val received = chanB.receiveFrame(nonceCache = cache).getOrThrow()
        assertEquals(hello.nonce, received.nonce)
        assertTrue(sessB.processHelloFrame(received).isSuccess)

        // Replaying the exact same frame over the wire is rejected
        chanA.sendFrame(hello)
        val replay = chanB.receiveFrame(nonceCache = cache)
        assertTrue(replay.exceptionOrNull() is OspFrameValidationException.ReplayDetected)

        // Oversized or negative length prefix rejected before allocation
        val badLenOut = ByteArrayOutputStream()
        DataOutputStream(badLenOut).writeInt(999_999)
        assertTrue(
            OspLengthPrefixedCodec.readFrame(ByteArrayInputStream(badLenOut.toByteArray()))
                .exceptionOrNull() is OspFrameValidationException.OversizedFrame
        )

        val zeroLenOut = ByteArrayOutputStream()
        DataOutputStream(zeroLenOut).writeInt(0)
        assertTrue(
            OspLengthPrefixedCodec.readFrame(ByteArrayInputStream(zeroLenOut.toByteArray()))
                .exceptionOrNull() is OspFrameValidationException.MalformedFrame
        )

        chanA.close()
        chanB.close()
    }

    @Test
    fun signalingValidator_enforcesWssAndBlocksVercelAndSsrfHosts() {
        assertTrue(SignalingEndpointValidator.validateRemoteSignalingUrl("wss://signal.ogshare.org/v1").isSuccess)

        assertTrue(SignalingEndpointValidator.validateRemoteSignalingUrl("ws://signal.ogshare.org/v1").isFailure)
        assertTrue(SignalingEndpointValidator.validateRemoteSignalingUrl("https://signal.ogshare.org/v1").isFailure)
        assertTrue(SignalingEndpointValidator.validateRemoteSignalingUrl("wss://user:pass@signal.ogshare.org/v1").isFailure)
        assertTrue(SignalingEndpointValidator.validateRemoteSignalingUrl("wss://ogshare.vercel.app/ws").isFailure)
        assertTrue(SignalingEndpointValidator.validateRemoteSignalingUrl("wss://localhost:8443/ws").isFailure)
        assertTrue(SignalingEndpointValidator.validateRemoteSignalingUrl("wss://127.0.0.1/ws").isFailure)
        assertTrue(SignalingEndpointValidator.validateRemoteSignalingUrl("wss://169.254.169.254/latest").isFailure)
        assertTrue(SignalingEndpointValidator.validateRemoteSignalingUrl("wss://192.168.1.5/ws").isFailure)
        assertTrue(SignalingEndpointValidator.validateRemoteSignalingUrl("wss://10.0.0.1/ws").isFailure)

        val env = SignalingEnvelope(
            type = SignalingMessageType.CREATE_SESSION.name,
            sessionId = "sig-42",
            oneTimeToken = "ABCDEF123456"
        )
        val decoded = SignalingEndpointValidator.decode(SignalingEndpointValidator.encode(env)).getOrThrow()
        assertEquals("sig-42", decoded.sessionId)
    }

    @Test
    fun qrTurbo_roundTripsValidUriAndRejectsExpiredOrMalformed() {
        val nowSec = 1_750_000_000L
        val session = QrTurboSessionManager.createSession(
            localFingerprintSha256 = "abcdef0123456789abcdef0123456789",
            localIpv4 = "192.168.1.44",
            nowEpochSec = nowSec
        )
        val uri = QrTurboSessionManager.buildUri(session)
        assertTrue(uri.startsWith("ogshare://turbo?"))

        val parsed = QrTurboSessionManager.parseAndValidateUri(uri, nowEpochSec = nowSec + 30L).getOrThrow()
        assertEquals(session.sessionId, parsed.sessionId)
        assertEquals(session.oneTimeToken, parsed.oneTimeToken)
        assertEquals("192.168.1.44:47821", parsed.endpointHint)

        // Expired URI rejected
        assertTrue(QrTurboSessionManager.parseAndValidateUri(uri, nowEpochSec = nowSec + 999L).isFailure)
        // Wrong scheme rejected
        assertTrue(QrTurboSessionManager.parseAndValidateUri("https://example.com/?sid=1").isFailure)
        // Bad endpoint rejected
        val badEndpoint = uri.replace("192.168.1.44%3A47821", "bad%20host%3A99999")
        assertTrue(QrTurboSessionManager.parseAndValidateUri(badEndpoint, nowEpochSec = nowSec).isFailure)
    }

    @Test
    fun unconfiguredRelayClient_reportsHonestUnconfiguredState() {
        val client = UnconfiguredEncryptedRelayClient()
        assertFalse(client.status().serverConfigured)
        assertTrue(client.openEncryptedStream("s1", "tok123456").isFailure)
    }
}
