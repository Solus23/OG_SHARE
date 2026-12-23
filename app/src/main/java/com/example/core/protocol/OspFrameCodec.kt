package com.example.core.protocol

import com.squareup.moshi.JsonClass
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import java.util.LinkedHashMap

/**
 * All 13 OSP v1.0 protocol frame types defined in docs/TRANSFER_PROTOCOL.md.
 */
enum class OspMessageType {
    HELLO,
    CAPABILITIES,
    CONNECT_REQUEST,
    AUTH_CHALLENGE,
    AUTH_ACCEPT,
    TRANSFER_OFFER,
    TRANSFER_ACCEPT,
    TRANSFER_REJECT,
    TRANSFER_PROGRESS,
    TRANSFER_COMPLETE,
    GROUP_INVITE,
    CLIPBOARD_OFFER,
    SESSION_CLOSE
}

enum class OspRejectReason {
    USER_DECLINED,
    LOW_STORAGE,
    UNTRUSTED,
    REVOKED,
    SIGNATURE_INVALID,
    REPLAY_DETECTED,
    VERSION_MISMATCH
}

@JsonClass(generateAdapter = true)
data class OspFrameEnvelope(
    val protocol: String = OspProtocol.PROTOCOL_NAME,
    val version: String = OspProtocol.PROTOCOL_VERSION,
    val type: String,
    val sessionId: String,
    val senderDeviceId: String,
    val timestampMs: Long,
    val nonce: String,
    val payloadJson: String = "{}"
)

@JsonClass(generateAdapter = true)
data class OspHelloPayload(
    val displayName: String,
    val platform: String,
    val osVersion: String,
    val publicKeyBase64: String,
    val publicKeyFingerprint: String
)

@JsonClass(generateAdapter = true)
data class OspCapabilitiesPayload(
    val transports: List<String>,
    val maxStreams: Int,
    val supportedChunkSizesBytes: List<Long>,
    val requiresTls13: Boolean = true
)

@JsonClass(generateAdapter = true)
data class OspAuthChallengePayload(
    val challengeNonce: String,
    val signatureBase64: String? = null
)

@JsonClass(generateAdapter = true)
data class OspAuthAcceptPayload(
    val sasCode: String,
    val signatureBase64: String,
    val peerFingerprint: String
)

@JsonClass(generateAdapter = true)
data class OspTransferRejectPayload(
    val reason: String,
    val detail: String = ""
)

@JsonClass(generateAdapter = true)
data class OspSessionClosePayload(
    val reason: String = "NORMAL"
)

/**
 * Bounded replay-protection cache tracking seen (sessionId:nonce) pairs within a strict TTL window.
 */
class SeenNonceCache(
    private val ttlMs: Long = 120_000L,
    private val maxEntries: Int = 2_048
) {
    private val seen = LinkedHashMap<String, Long>(64, 0.75f, true)

    @Synchronized
    fun recordIfFresh(sessionId: String, nonce: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        pruneExpired(nowMs)
        val key = "$sessionId:$nonce"
        if (key in seen) {
            return false
        }
        if (seen.size >= maxEntries) {
            val eldest = seen.entries.iterator()
            if (eldest.hasNext()) {
                eldest.next()
                eldest.remove()
            }
        }
        seen[key] = nowMs
        return true
    }

    @Synchronized
    fun size(): Int = seen.size

    @Synchronized
    fun clear() {
        seen.clear()
    }

    private fun pruneExpired(nowMs: Long) {
        val it = seen.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            if (nowMs - entry.value > ttlMs) {
                it.remove()
            }
        }
    }
}

sealed class OspFrameValidationException(message: String) : IllegalArgumentException(message) {
    class OversizedFrame(bytes: Int) :
        OspFrameValidationException("OSP frame exceeds max size ($bytes > ${OspFrameCodec.MAX_FRAME_BYTES})")
    class MalformedFrame(detail: String) :
        OspFrameValidationException("Malformed OSP frame: $detail")
    class IncompatibleVersion(version: String) :
        OspFrameValidationException("Incompatible OSP version: $version (expected 1.x)")
    class UnknownMessageType(type: String) :
        OspFrameValidationException("Unknown OSP message type: $type")
    class ClockSkewExceeded(skewMs: Long) :
        OspFrameValidationException("OSP frame timestamp skew exceeded (${skewMs}ms)")
    class ReplayDetected :
        OspFrameValidationException("Replayed OSP frame nonce rejected")
}

object OspFrameCodec {
    const val MAX_FRAME_BYTES = 65_536
    const val MAX_CLOCK_SKEW_MS = 120_000L

    private val secureRandom = SecureRandom()
    private val envelopeAdapter by lazy {
        OspProtocol.moshi.adapter(OspFrameEnvelope::class.java)
    }

    fun generateNonce(bytes: Int = 16): String {
        val buf = ByteArray(bytes)
        secureRandom.nextBytes(buf)
        return buf.joinToString("") { "%02x".format(it) }
    }

    fun encode(envelope: OspFrameEnvelope): String {
        val json = envelopeAdapter.toJson(envelope)
        val byteSize = json.toByteArray(StandardCharsets.UTF_8).size
        if (byteSize > MAX_FRAME_BYTES) {
            throw OspFrameValidationException.OversizedFrame(byteSize)
        }
        return json
    }

    fun decodeAndValidate(
        rawJson: String,
        nowMs: Long = System.currentTimeMillis(),
        nonceCache: SeenNonceCache? = null
    ): Result<OspFrameEnvelope> = runCatching {
        val rawBytes = rawJson.toByteArray(StandardCharsets.UTF_8)
        if (rawBytes.size > MAX_FRAME_BYTES) {
            throw OspFrameValidationException.OversizedFrame(rawBytes.size)
        }
        val envelope = runCatching { envelopeAdapter.fromJson(rawJson) }.getOrNull()
            ?: throw OspFrameValidationException.MalformedFrame("Invalid JSON envelope")

        if (envelope.protocol != OspProtocol.PROTOCOL_NAME) {
            throw OspFrameValidationException.MalformedFrame("Unexpected protocol '${envelope.protocol}'")
        }
        if (!envelope.version.startsWith("1.")) {
            throw OspFrameValidationException.IncompatibleVersion(envelope.version)
        }
        runCatching { OspMessageType.valueOf(envelope.type) }.getOrElse {
            throw OspFrameValidationException.UnknownMessageType(envelope.type)
        }
        if (envelope.sessionId.isBlank() || envelope.senderDeviceId.isBlank()) {
            throw OspFrameValidationException.MalformedFrame("Missing sessionId or senderDeviceId")
        }
        if (envelope.nonce.length < 16) {
            throw OspFrameValidationException.MalformedFrame("Nonce too short")
        }
        val skew = kotlin.math.abs(nowMs - envelope.timestampMs)
        if (skew > MAX_CLOCK_SKEW_MS) {
            throw OspFrameValidationException.ClockSkewExceeded(skew)
        }
        if (nonceCache != null && !nonceCache.recordIfFresh(envelope.sessionId, envelope.nonce, nowMs)) {
            throw OspFrameValidationException.ReplayDetected()
        }
        envelope
    }

    fun <T> encodePayload(clazz: Class<T>, payload: T): String =
        OspProtocol.moshi.adapter(clazz).toJson(payload)

    fun <T> decodePayload(clazz: Class<T>, json: String): Result<T> = runCatching {
        OspProtocol.moshi.adapter(clazz).fromJson(json)
            ?: throw OspFrameValidationException.MalformedFrame("Empty payload for ${clazz.simpleName}")
    }
}
