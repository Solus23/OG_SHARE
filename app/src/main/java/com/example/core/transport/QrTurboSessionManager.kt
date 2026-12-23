package com.example.core.transport

import com.example.core.discovery.NearbyPeerRegistry
import com.example.core.protocol.OspProtocol
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.UUID

enum class QrTurboPhase(val label: String) {
    IDLE("Idle"),
    SESSION_CREATED("Session Created"),
    AWAITING_PEER("Awaiting Peer"),
    VERIFYING_SAS("Verifying SAS"),
    NEGOTIATING_TRANSPORT("Negotiating Transport"),
    READY("Ready"),
    EXPIRED("Expired"),
    FAILED("Failed")
}

/**
 * Ephemeral QR Turbo payload containing strictly non-secret connection metadata.
 * Permanent keys and private secrets are NEVER embedded in QR codes.
 */
data class QrTurboPayload(
    val version: String = "1",
    val sessionId: String,
    val oneTimeToken: String,
    val expiresAtEpochSec: Long,
    val pubKeyFingerprintPrefix: String,
    val endpointHint: String? = null,
    val roomCode: String = OspProtocol.generateRoomCode()
) {
    fun isExpired(nowEpochSec: Long = System.currentTimeMillis() / 1000L): Boolean =
        nowEpochSec > expiresAtEpochSec
}

object QrTurboSessionManager {
    const val URI_SCHEME = "ogshare"
    const val TURBO_HOST = "turbo"
    const val DEFAULT_TTL_SECONDS = 600L

    fun createSession(
        localFingerprintSha256: String,
        localIpv4: String?,
        port: Int = 47821,
        ttlSeconds: Long = DEFAULT_TTL_SECONDS,
        nowEpochSec: Long = System.currentTimeMillis() / 1000L
    ): QrTurboPayload {
        val cleanHint = localIpv4?.takeIf { it.isNotBlank() }?.let { "$it:$port" }
        return QrTurboPayload(
            sessionId = UUID.randomUUID().toString().take(12),
            oneTimeToken = OspProtocol.generateShortToken(6),
            expiresAtEpochSec = nowEpochSec + ttlSeconds,
            pubKeyFingerprintPrefix = localFingerprintSha256.take(12).uppercase(),
            endpointHint = cleanHint
        )
    }

    fun buildUri(payload: QrTurboPayload): String {
        val base = StringBuilder()
            .append(URI_SCHEME)
            .append("://")
            .append(TURBO_HOST)
            .append("?v=").append(URLEncoder.encode(payload.version, "UTF-8"))
            .append("&sid=").append(URLEncoder.encode(payload.sessionId, "UTF-8"))
            .append("&t=").append(URLEncoder.encode(payload.oneTimeToken, "UTF-8"))
            .append("&e=").append(payload.expiresAtEpochSec)
            .append("&fp=").append(URLEncoder.encode(payload.pubKeyFingerprintPrefix, "UTF-8"))
            .append("&rc=").append(URLEncoder.encode(payload.roomCode, "UTF-8"))
        if (!payload.endpointHint.isNullOrBlank()) {
            base.append("&h=").append(URLEncoder.encode(payload.endpointHint, "UTF-8"))
        }
        return base.toString()
    }

    fun parseAndValidateUri(
        raw: String,
        nowEpochSec: Long = System.currentTimeMillis() / 1000L
    ): Result<QrTurboPayload> = runCatching {
        val uri = URI(raw.trim())
        require(uri.scheme == URI_SCHEME && uri.host == TURBO_HOST) {
            "Expected ogshare://turbo session URI"
        }
        val params = uri.rawQuery.orEmpty()
            .split("&")
            .filter { it.contains("=") }
            .associate {
                val (k, v) = it.split("=", limit = 2)
                k to URLDecoder.decode(v, "UTF-8")
            }
        val sid = params["sid"]?.takeIf { it.length >= 6 }
            ?: error("Missing or invalid session ID")
        val token = params["t"]?.takeIf { it.length >= 8 }
            ?: error("Missing or short one-time token")
        val expires = params["e"]?.toLongOrNull()
            ?: error("Missing expiry timestamp")
        val fp = params["fp"]?.takeIf { it.length >= 8 }
            ?: error("Missing public key fingerprint hint")
        val roomCode = params["rc"] ?: "------"
        val endpoint = params["h"]?.takeIf { it.isNotBlank() }?.also { hint ->
            val parts = hint.split(":", limit = 2)
            require(parts.size == 2) { "Endpoint hint must be host:port" }
            NearbyPeerRegistry.validateManualEndpoint(parts[0], parts[1]).getOrThrow()
        }
        val payload = QrTurboPayload(
            version = params["v"] ?: "1",
            sessionId = sid,
            oneTimeToken = token,
            expiresAtEpochSec = expires,
            pubKeyFingerprintPrefix = fp.uppercase(),
            endpointHint = endpoint,
            roomCode = roomCode
        )
        require(!payload.isExpired(nowEpochSec)) { "QR Turbo session has expired" }
        payload
    }
}
