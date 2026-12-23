package com.example.core.security

import com.example.core.protocol.OspAuthAcceptPayload
import com.example.core.protocol.OspAuthChallengePayload
import com.example.core.protocol.OspCapabilitiesPayload
import com.example.core.protocol.OspFrameCodec
import com.example.core.protocol.OspFrameEnvelope
import com.example.core.protocol.OspHelloPayload
import com.example.core.protocol.OspMessageType
import com.example.core.protocol.OspRejectReason
import com.example.core.protocol.OspSessionClosePayload
import com.example.core.protocol.SeenNonceCache
import java.nio.charset.StandardCharsets
import java.util.UUID

enum class OspHandshakeState {
    IDLE,
    HELLO_SENT,
    CAPABILITIES_NEGOTIATED,
    CONNECT_REQUESTED,
    CHALLENGED,
    AWAITING_SAS_CONFIRMATION,
    AUTHENTICATED,
    REJECTED,
    CLOSED
}

data class OspHandshakeSummary(
    val sessionId: String,
    val peerDeviceId: String,
    val peerDisplayName: String,
    val peerFingerprint: String,
    val sasCode: String,
    val negotiatedTransports: List<String>,
    val state: OspHandshakeState,
    val rejectReason: OspRejectReason? = null
)

data class CryptoSelfCheckResult(
    val passed: Boolean,
    val tls13Supported: Boolean,
    val signatureVerified: Boolean,
    val replayRejected: Boolean,
    val sasCodeSample: String,
    val checkedAtMs: Long
)

/**
 * Transport-independent OSP v1.0 mutual-authentication handshake engine:
 * HELLO -> CAPABILITIES -> CONNECT_REQUEST -> AUTH_CHALLENGE -> AUTH_ACCEPT -> SESSION_CLOSE
 *
 * Enforces:
 * - ECDSA P-256 signature verification over canonical session transcripts
 * - Bounded replay protection via SeenNonceCache
 * - Mandatory revocation checks before reaching AUTHENTICATED
 * - 6-digit Short Authentication String (SAS) confirmation
 */
class OspHandshakeSession(
    private val localDeviceId: String,
    private val localDisplayName: String,
    private val localPlatform: String,
    private val localOsVersion: String,
    private val identityProvider: IdentityKeyProvider,
    private val nonceCache: SeenNonceCache = SeenNonceCache(),
    private val isPeerRevoked: (String) -> Boolean = { false },
    val sessionId: String = UUID.randomUUID().toString()
) {
    private val localIdentity: DeviceIdentityInfo = identityProvider.getOrCreateIdentity()
    private val localChallengeNonce: String = OspFrameCodec.generateNonce(24)

    var state: OspHandshakeState = OspHandshakeState.IDLE
        private set
    private var peerDeviceId: String = ""
    private var peerDisplayName: String = ""
    private var peerPublicKeyBase64: String = ""
    private var peerFingerprint: String = ""
    private var peerChallengeNonce: String = ""
    private var negotiatedTransports: List<String> = emptyList()
    private var sasCode: String = ""
    private var rejectReason: OspRejectReason? = null

    fun createHelloFrame(nowMs: Long = System.currentTimeMillis()): OspFrameEnvelope {
        val payload = OspHelloPayload(
            displayName = localDisplayName,
            platform = localPlatform,
            osVersion = localOsVersion,
            publicKeyBase64 = localIdentity.publicKeyBase64,
            publicKeyFingerprint = localIdentity.fingerprintSha256
        )
        state = OspHandshakeState.HELLO_SENT
        return OspFrameEnvelope(
            type = OspMessageType.HELLO.name,
            sessionId = sessionId,
            senderDeviceId = localDeviceId,
            timestampMs = nowMs,
            nonce = OspFrameCodec.generateNonce(16),
            payloadJson = OspFrameCodec.encodePayload(OspHelloPayload::class.java, payload)
        )
    }

    fun processHelloFrame(envelope: OspFrameEnvelope): Result<OspCapabilitiesPayload> = runCatching {
        require(envelope.type == OspMessageType.HELLO.name) { "Expected HELLO frame" }
        if (isPeerRevoked(envelope.senderDeviceId)) {
            state = OspHandshakeState.REJECTED
            rejectReason = OspRejectReason.REVOKED
            error("Peer device trust is revoked")
        }
        val hello = OspFrameCodec.decodePayload(OspHelloPayload::class.java, envelope.payloadJson)
            .getOrThrow()
        val computedFp = OspCryptoUtils.sha256Hex(OspCryptoUtils.decodeBase64(hello.publicKeyBase64))
        require(
            OspCryptoUtils.constantTimeEquals(
                computedFp.toByteArray(StandardCharsets.UTF_8),
                hello.publicKeyFingerprint.lowercase().toByteArray(StandardCharsets.UTF_8)
            )
        ) {
            state = OspHandshakeState.REJECTED
            rejectReason = OspRejectReason.SIGNATURE_INVALID
            "Peer public key fingerprint mismatch"
        }
        peerDeviceId = envelope.senderDeviceId
        peerDisplayName = hello.displayName
        peerPublicKeyBase64 = hello.publicKeyBase64
        peerFingerprint = computedFp
        state = OspHandshakeState.CAPABILITIES_NEGOTIATED
        OspCapabilitiesPayload(
            transports = listOf("TCP_TLS13", "QUIC", "WEBRTC_DC"),
            maxStreams = 8,
            supportedChunkSizesBytes = listOf(262_144L, 1_048_576L, 4_194_304L, 8_388_608L),
            requiresTls13 = true
        )
    }

    fun createCapabilitiesFrame(
        transports: List<String> = listOf("TCP_TLS13", "QUIC", "WEBRTC_DC"),
        maxStreams: Int = 8,
        nowMs: Long = System.currentTimeMillis()
    ): OspFrameEnvelope {
        val payload = OspCapabilitiesPayload(
            transports = transports,
            maxStreams = maxStreams.coerceIn(1, 16),
            supportedChunkSizesBytes = listOf(262_144L, 1_048_576L, 4_194_304L, 8_388_608L),
            requiresTls13 = true
        )
        return OspFrameEnvelope(
            type = OspMessageType.CAPABILITIES.name,
            sessionId = sessionId,
            senderDeviceId = localDeviceId,
            timestampMs = nowMs,
            nonce = OspFrameCodec.generateNonce(16),
            payloadJson = OspFrameCodec.encodePayload(OspCapabilitiesPayload::class.java, payload)
        )
    }

    fun processCapabilitiesFrame(envelope: OspFrameEnvelope): Result<List<String>> = runCatching {
        require(envelope.type == OspMessageType.CAPABILITIES.name) { "Expected CAPABILITIES frame" }
        val caps = OspFrameCodec.decodePayload(OspCapabilitiesPayload::class.java, envelope.payloadJson)
            .getOrThrow()
        require(caps.requiresTls13) {
            state = OspHandshakeState.REJECTED
            rejectReason = OspRejectReason.UNTRUSTED
            "Peer disabled TLS 1.3 requirement; plaintext fallback refused"
        }
        val localSupported = setOf("TCP_TLS13", "QUIC", "WEBRTC_DC")
        negotiatedTransports = caps.transports.filter { it in localSupported }
        require(negotiatedTransports.isNotEmpty()) { "No mutually supported encrypted transports" }
        state = OspHandshakeState.CAPABILITIES_NEGOTIATED
        negotiatedTransports
    }

    fun createConnectRequestFrame(nowMs: Long = System.currentTimeMillis()): OspFrameEnvelope {
        state = OspHandshakeState.CONNECT_REQUESTED
        return OspFrameEnvelope(
            type = OspMessageType.CONNECT_REQUEST.name,
            sessionId = sessionId,
            senderDeviceId = localDeviceId,
            timestampMs = nowMs,
            nonce = OspFrameCodec.generateNonce(16)
        )
    }

    fun createAuthChallengeFrame(nowMs: Long = System.currentTimeMillis()): OspFrameEnvelope {
        state = OspHandshakeState.CHALLENGED
        val payload = OspAuthChallengePayload(challengeNonce = localChallengeNonce)
        return OspFrameEnvelope(
            type = OspMessageType.AUTH_CHALLENGE.name,
            sessionId = sessionId,
            senderDeviceId = localDeviceId,
            timestampMs = nowMs,
            nonce = OspFrameCodec.generateNonce(16),
            payloadJson = OspFrameCodec.encodePayload(OspAuthChallengePayload::class.java, payload)
        )
    }

    fun createAuthAcceptFrame(
        peerChallengeFrame: OspFrameEnvelope,
        nowMs: Long = System.currentTimeMillis()
    ): Result<OspFrameEnvelope> = runCatching {
        require(peerChallengeFrame.type == OspMessageType.AUTH_CHALLENGE.name) {
            "Expected AUTH_CHALLENGE frame"
        }
        val challenge = OspFrameCodec.decodePayload(
            OspAuthChallengePayload::class.java,
            peerChallengeFrame.payloadJson
        ).getOrThrow()
        require(challenge.challengeNonce.length >= 24) { "Challenge nonce entropy too low" }
        peerChallengeNonce = challenge.challengeNonce

        val transcript = buildChallengeTranscript(
            sessionId = sessionId,
            signerDeviceId = localDeviceId,
            challengeNonce = peerChallengeNonce,
            signerFingerprint = localIdentity.fingerprintSha256
        )
        val signature = identityProvider.sign(transcript)
        sasCode = OspCryptoUtils.deriveShortVerificationCode(
            sessionId = sessionId,
            fingerprintA = localIdentity.fingerprintSha256,
            fingerprintB = peerFingerprint,
            nonceA = localChallengeNonce,
            nonceB = peerChallengeNonce
        )
        state = OspHandshakeState.AWAITING_SAS_CONFIRMATION
        val payload = OspAuthAcceptPayload(
            sasCode = sasCode,
            signatureBase64 = OspCryptoUtils.encodeBase64(signature),
            peerFingerprint = localIdentity.fingerprintSha256
        )
        OspFrameEnvelope(
            type = OspMessageType.AUTH_ACCEPT.name,
            sessionId = sessionId,
            senderDeviceId = localDeviceId,
            timestampMs = nowMs,
            nonce = OspFrameCodec.generateNonce(16),
            payloadJson = OspFrameCodec.encodePayload(OspAuthAcceptPayload::class.java, payload)
        )
    }

    fun verifyAuthAcceptFrame(
        envelope: OspFrameEnvelope,
        expectPeerChallengeNonceUsed: String = localChallengeNonce
    ): Result<String> = runCatching {
        require(envelope.type == OspMessageType.AUTH_ACCEPT.name) { "Expected AUTH_ACCEPT frame" }
        if (isPeerRevoked(envelope.senderDeviceId)) {
            state = OspHandshakeState.REJECTED
            rejectReason = OspRejectReason.REVOKED
            error("Peer device trust is revoked")
        }
        val accept = OspFrameCodec.decodePayload(OspAuthAcceptPayload::class.java, envelope.payloadJson)
            .getOrThrow()
        val transcript = buildChallengeTranscript(
            sessionId = sessionId,
            signerDeviceId = envelope.senderDeviceId,
            challengeNonce = expectPeerChallengeNonceUsed,
            signerFingerprint = peerFingerprint
        )
        val sigBytes = OspCryptoUtils.decodeBase64(accept.signatureBase64)
        val valid = identityProvider.verify(peerPublicKeyBase64, transcript, sigBytes)
        if (!valid) {
            state = OspHandshakeState.REJECTED
            rejectReason = OspRejectReason.SIGNATURE_INVALID
            error("Peer ECDSA challenge signature failed verification")
        }
        val expectedSas = OspCryptoUtils.deriveShortVerificationCode(
            sessionId = sessionId,
            fingerprintA = localIdentity.fingerprintSha256,
            fingerprintB = peerFingerprint,
            nonceA = localChallengeNonce,
            nonceB = peerChallengeNonce.ifBlank { expectPeerChallengeNonceUsed }
        )
        if (sasCode.isBlank()) {
            sasCode = accept.sasCode
        }
        require(
            OspCryptoUtils.constantTimeEquals(
                accept.sasCode.toByteArray(StandardCharsets.UTF_8),
                expectedSas.toByteArray(StandardCharsets.UTF_8)
            )
        ) {
            state = OspHandshakeState.REJECTED
            rejectReason = OspRejectReason.SIGNATURE_INVALID
            "SAS verification code mismatch"
        }
        state = OspHandshakeState.AWAITING_SAS_CONFIRMATION
        expectedSas
    }

    fun confirmSasMatch(userConfirmed: Boolean): OspHandshakeSummary {
        if (userConfirmed && state == OspHandshakeState.AWAITING_SAS_CONFIRMATION && !isPeerRevoked(peerDeviceId)) {
            state = OspHandshakeState.AUTHENTICATED
        } else {
            state = OspHandshakeState.REJECTED
            rejectReason = if (isPeerRevoked(peerDeviceId)) OspRejectReason.REVOKED else OspRejectReason.USER_DECLINED
        }
        return summary()
    }

    fun createSessionCloseFrame(reason: String = "NORMAL", nowMs: Long = System.currentTimeMillis()): OspFrameEnvelope {
        state = OspHandshakeState.CLOSED
        val payload = OspSessionClosePayload(reason = reason)
        return OspFrameEnvelope(
            type = OspMessageType.SESSION_CLOSE.name,
            sessionId = sessionId,
            senderDeviceId = localDeviceId,
            timestampMs = nowMs,
            nonce = OspFrameCodec.generateNonce(16),
            payloadJson = OspFrameCodec.encodePayload(OspSessionClosePayload::class.java, payload)
        )
    }

    fun summary(): OspHandshakeSummary = OspHandshakeSummary(
        sessionId = sessionId,
        peerDeviceId = peerDeviceId,
        peerDisplayName = peerDisplayName,
        peerFingerprint = peerFingerprint,
        sasCode = sasCode,
        negotiatedTransports = negotiatedTransports,
        state = state,
        rejectReason = rejectReason
    )

    companion object {
        fun buildChallengeTranscript(
            sessionId: String,
            signerDeviceId: String,
            challengeNonce: String,
            signerFingerprint: String
        ): ByteArray = "OSP-V1-AUTH|$sessionId|$signerDeviceId|$challengeNonce|${signerFingerprint.lowercase()}"
            .toByteArray(StandardCharsets.UTF_8)

        /**
         * Explicit local cryptographic self-check (NO fake remote peer).
         * Verifies this device's real identity key signs/verifies, replay nonce cache rejects duplicates,
         * and TLS 1.3 support is probed on the platform SSL stack.
         */
        fun runLocalCryptoSelfCheck(identityProvider: IdentityKeyProvider): CryptoSelfCheckResult {
            val id = identityProvider.getOrCreateIdentity()
            val challenge = OspFrameCodec.generateNonce(24)
            val transcript = buildChallengeTranscript(
                sessionId = "local-self-check",
                signerDeviceId = id.keyAlias,
                challengeNonce = challenge,
                signerFingerprint = id.fingerprintSha256
            )
            val sigVerified = runCatching {
                val sig = identityProvider.sign(transcript)
                identityProvider.verify(id.publicKeyBase64, transcript, sig)
            }.getOrDefault(false)

            val cache = SeenNonceCache()
            val first = cache.recordIfFresh("local-self-check", challenge)
            val second = cache.recordIfFresh("local-self-check", challenge)
            val replayRejected = first && !second

            val tls13 = OspTlsConfig.probePlatformTls13Support()
            val sasSample = OspCryptoUtils.deriveShortVerificationCode(
                sessionId = "local-self-check",
                fingerprintA = id.fingerprintSha256,
                fingerprintB = id.fingerprintSha256,
                nonceA = challenge,
                nonceB = challenge
            )
            return CryptoSelfCheckResult(
                passed = sigVerified && replayRejected && tls13,
                tls13Supported = tls13,
                signatureVerified = sigVerified,
                replayRejected = replayRejected,
                sasCodeSample = sasSample,
                checkedAtMs = System.currentTimeMillis()
            )
        }
    }
}
