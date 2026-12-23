package com.example

import com.example.core.protocol.OspCapabilitiesPayload
import com.example.core.protocol.OspFrameCodec
import com.example.core.protocol.OspFrameEnvelope
import com.example.core.protocol.OspFrameValidationException
import com.example.core.protocol.OspMessageType
import com.example.core.protocol.OspRejectReason
import com.example.core.protocol.SeenNonceCache
import com.example.core.security.OspCryptoUtils
import com.example.core.security.OspHandshakeSession
import com.example.core.security.OspHandshakeState
import com.example.core.security.OspTlsConfig
import com.example.core.security.SoftwareEcdsaIdentityProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OgM5SecurityTest {

    @Test
    fun frameCodec_registersAll13TypesAndRoundTripsValidEnvelope() {
        assertEquals(13, OspMessageType.entries.size)
        val now = 1_750_000_000_000L
        val cache = SeenNonceCache()

        val env = OspFrameEnvelope(
            type = OspMessageType.HELLO.name,
            sessionId = "sess-1",
            senderDeviceId = "dev-a",
            timestampMs = now,
            nonce = OspFrameCodec.generateNonce(16),
            payloadJson = """{"hello":true}"""
        )
        val json = OspFrameCodec.encode(env)
        val decoded = OspFrameCodec.decodeAndValidate(json, nowMs = now, nonceCache = cache).getOrThrow()
        assertEquals(env.sessionId, decoded.sessionId)
        assertEquals(env.nonce, decoded.nonce)

        // Immediate replay is rejected
        val replay = OspFrameCodec.decodeAndValidate(json, nowMs = now, nonceCache = cache)
        assertTrue(replay.exceptionOrNull() is OspFrameValidationException.ReplayDetected)
    }

    @Test
    fun frameCodec_rejectsOversizedIncompatibleUnknownSkewedAndMalformedFrames() {
        val now = 1_750_000_000_000L
        val bigPayload = "a".repeat(OspFrameCodec.MAX_FRAME_BYTES + 10)
        assertTrue(
            OspFrameCodec.decodeAndValidate(bigPayload, now).exceptionOrNull()
                is OspFrameValidationException.OversizedFrame
        )

        val badVersion = OspFrameEnvelope(
            version = "2.0.0",
            type = OspMessageType.HELLO.name,
            sessionId = "s1",
            senderDeviceId = "d1",
            timestampMs = now,
            nonce = OspFrameCodec.generateNonce(16)
        )
        assertTrue(
            OspFrameCodec.decodeAndValidate(OspFrameCodec.encode(badVersion), now).exceptionOrNull()
                is OspFrameValidationException.IncompatibleVersion
        )

        val badType = OspFrameEnvelope(
            type = "UNKNOWN_CMD",
            sessionId = "s1",
            senderDeviceId = "d1",
            timestampMs = now,
            nonce = OspFrameCodec.generateNonce(16)
        )
        assertTrue(
            OspFrameCodec.decodeAndValidate(OspFrameCodec.encode(badType), now).exceptionOrNull()
                is OspFrameValidationException.UnknownMessageType
        )

        val skewed = OspFrameEnvelope(
            type = OspMessageType.HELLO.name,
            sessionId = "s1",
            senderDeviceId = "d1",
            timestampMs = now - OspFrameCodec.MAX_CLOCK_SKEW_MS - 5_000L,
            nonce = OspFrameCodec.generateNonce(16)
        )
        assertTrue(
            OspFrameCodec.decodeAndValidate(OspFrameCodec.encode(skewed), now).exceptionOrNull()
                is OspFrameValidationException.ClockSkewExceeded
        )

        assertTrue(
            OspFrameCodec.decodeAndValidate("{not json", now).exceptionOrNull()
                is OspFrameValidationException.MalformedFrame
        )
    }

    @Test
    fun seenNonceCache_expiresAfterTtl() {
        val cache = SeenNonceCache(ttlMs = 1_000L)
        assertTrue(cache.recordIfFresh("s1", "nonce123456789012", nowMs = 100L))
        assertFalse(cache.recordIfFresh("s1", "nonce123456789012", nowMs = 500L))
        assertTrue(cache.recordIfFresh("s1", "nonce123456789012", nowMs = 1_200L))
    }

    @Test
    fun mutualHandshake_authenticatesWithMatchingSasAndClosesCleanly() {
        val providerA = SoftwareEcdsaIdentityProvider("key-a")
        val providerB = SoftwareEcdsaIdentityProvider("key-b")
        val sessionId = "shared-session-42"

        val peerA = OspHandshakeSession("dev-a", "Phone A", "android", "14", providerA, sessionId = sessionId)
        val peerB = OspHandshakeSession("dev-b", "Phone B", "android", "14", providerB, sessionId = sessionId)

        val helloA = peerA.createHelloFrame()
        val helloB = peerB.createHelloFrame()
        assertTrue(peerB.processHelloFrame(helloA).isSuccess)
        assertTrue(peerA.processHelloFrame(helloB).isSuccess)

        val capsA = peerA.createCapabilitiesFrame()
        val capsB = peerB.createCapabilitiesFrame()
        assertTrue(peerB.processCapabilitiesFrame(capsA).getOrThrow().contains("TCP_TLS13"))
        assertTrue(peerA.processCapabilitiesFrame(capsB).getOrThrow().contains("TCP_TLS13"))

        peerA.createConnectRequestFrame()
        val challengeA = peerA.createAuthChallengeFrame()
        val challengeB = peerB.createAuthChallengeFrame()

        val acceptB = peerB.createAuthAcceptFrame(challengeA).getOrThrow()
        val acceptA = peerA.createAuthAcceptFrame(challengeB).getOrThrow()

        val sasSeenByA = peerA.verifyAuthAcceptFrame(acceptB).getOrThrow()
        val sasSeenByB = peerB.verifyAuthAcceptFrame(acceptA).getOrThrow()
        assertEquals(sasSeenByA, sasSeenByB)
        assertTrue(sasSeenByA.matches(Regex("^\\d{6}$")))

        val summaryA = peerA.confirmSasMatch(true)
        val summaryB = peerB.confirmSasMatch(true)
        assertEquals(OspHandshakeState.AUTHENTICATED, summaryA.state)
        assertEquals(OspHandshakeState.AUTHENTICATED, summaryB.state)

        peerA.createSessionCloseFrame()
        assertEquals(OspHandshakeState.CLOSED, peerA.state)
    }

    @Test
    fun handshake_rejectsRevokedPeerAndPlaintextCapabilities() {
        val providerA = SoftwareEcdsaIdentityProvider("key-a")
        val providerB = SoftwareEcdsaIdentityProvider("key-b")

        val peerBRevoking = OspHandshakeSession(
            "dev-b", "Phone B", "android", "14", providerB,
            isPeerRevoked = { it == "dev-a" }
        )
        val peerA = OspHandshakeSession("dev-a", "Phone A", "android", "14", providerA)

        val result = peerBRevoking.processHelloFrame(peerA.createHelloFrame())
        assertTrue(result.isFailure)
        assertEquals(OspHandshakeState.REJECTED, peerBRevoking.state)
        assertEquals(OspRejectReason.REVOKED, peerBRevoking.summary().rejectReason)

        // Plaintext capability downgrade refused
        val peerC = OspHandshakeSession("dev-c", "Phone C", "android", "14", providerB)
        val badCaps = OspFrameEnvelope(
            type = OspMessageType.CAPABILITIES.name,
            sessionId = peerC.sessionId,
            senderDeviceId = "dev-a",
            timestampMs = System.currentTimeMillis(),
            nonce = OspFrameCodec.generateNonce(16),
            payloadJson = OspFrameCodec.encodePayload(
                OspCapabilitiesPayload::class.java,
                OspCapabilitiesPayload(
                    transports = listOf("TCP_PLAINTEXT"),
                    maxStreams = 4,
                    supportedChunkSizesBytes = listOf(1_048_576L),
                    requiresTls13 = false
                )
            )
        )
        assertTrue(peerC.processCapabilitiesFrame(badCaps).isFailure)
        assertEquals(OspRejectReason.UNTRUSTED, peerC.summary().rejectReason)
    }

    @Test
    fun tlsPolicyAndLocalCryptoSelfCheck_enforceTls13Only() {
        assertTrue(OspTlsConfig.isProtocolAllowed("TLSv1.3"))
        assertFalse(OspTlsConfig.isProtocolAllowed("TLSv1.2"))
        assertFalse(OspTlsConfig.isProtocolAllowed("TLSv1.1"))
        assertFalse(OspTlsConfig.isProtocolAllowed("TLSv1"))
        assertFalse(OspTlsConfig.isProtocolAllowed("SSLv3"))

        val provider = SoftwareEcdsaIdentityProvider()
        val fpBefore = provider.getOrCreateIdentity().fingerprintSha256
        val check = OspHandshakeSession.runLocalCryptoSelfCheck(provider)
        assertTrue(check.signatureVerified)
        assertTrue(check.replayRejected)
        assertTrue(check.sasCodeSample.matches(Regex("^\\d{6}$")))

        val fpAfterRotate = provider.rotateIdentity().fingerprintSha256
        assertFalse(
            OspCryptoUtils.constantTimeEquals(fpBefore.toByteArray(), fpAfterRotate.toByteArray())
        )
    }
}
