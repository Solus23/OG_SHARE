package com.example.core.transport

import com.example.core.protocol.OspProtocol
import com.squareup.moshi.JsonClass
import java.net.InetAddress
import java.net.URI

enum class SignalingMessageType {
    CREATE_SESSION,
    SESSION_CREATED,
    JOIN_SESSION,
    ICE_HINT,
    APPROVAL_CONFIRM,
    SESSION_READY,
    SESSION_EXPIRED,
    ERROR
}

@JsonClass(generateAdapter = true)
data class SignalingEnvelope(
    val protocol: String = OspProtocol.PROTOCOL_NAME,
    val version: String = OspProtocol.PROTOCOL_VERSION,
    val type: String,
    val sessionId: String,
    val oneTimeToken: String? = null,
    val pubKeyHint: String? = null,
    val endpointHint: String? = null,
    val ttlSeconds: Int = 600,
    val timestampMs: Long = System.currentTimeMillis()
)

/**
 * Strict URL validator for dedicated WebSocket Signaling endpoints.
 * Enforces architectural boundary:
 * - Must use encrypted wss:// (no plaintext ws:// or http://)
 * - No embedded credentials (user:pass@)
 * - Rejects Vercel hosts (Vercel hosts the website & download selector ONLY)
 * - Blocks loopback, link-local metadata, and private RFC1918 addresses for remote signaling
 */
object SignalingEndpointValidator {
    fun validateRemoteSignalingUrl(rawUrl: String): Result<URI> = runCatching {
        val trimmed = rawUrl.trim()
        require(trimmed.isNotEmpty()) { "Signaling URL cannot be empty" }
        val uri = URI(trimmed)
        require(uri.scheme.equals("wss", ignoreCase = true)) {
            "Signaling endpoint must use encrypted wss:// (plaintext ws:// is forbidden)"
        }
        require(uri.rawUserInfo.isNullOrEmpty()) {
            "Embedded credentials in signaling URL are not permitted"
        }
        val host = uri.host?.lowercase()
            ?: error("Signaling URL must include a valid host")
        require(!host.endsWith(".vercel.app") && host != "vercel.app") {
            "Vercel hosts website/downloads only — use a dedicated signaling server"
        }
        require(host != "localhost" && !host.endsWith(".local")) {
            "Loopback or link-local host is blocked for remote signaling"
        }
        val ipLiteral = host.matches(Regex("^\\d{1,3}(\\.\\d{1,3}){3}$"))
        if (ipLiteral) {
            val addr = InetAddress.getByName(host)
            require(!addr.isLoopbackAddress && !addr.isSiteLocalAddress && !addr.isLinkLocalAddress && !addr.isAnyLocalAddress) {
                "Private, loopback, or metadata IP addresses are blocked for remote signaling"
            }
        }
        uri
    }

    fun encode(envelope: SignalingEnvelope): String =
        OspProtocol.moshi.adapter(SignalingEnvelope::class.java).toJson(envelope)

    fun decode(rawJson: String): Result<SignalingEnvelope> = runCatching {
        val parsed = OspProtocol.moshi.adapter(SignalingEnvelope::class.java).fromJson(rawJson)
            ?: error("Empty signaling message")
        require(parsed.protocol == OspProtocol.PROTOCOL_NAME) { "Invalid signaling protocol" }
        SignalingMessageType.valueOf(parsed.type)
        require(parsed.sessionId.isNotBlank()) { "Missing sessionId" }
        parsed
    }
}

/**
 * Zero-knowledge encrypted relay contract (server deployment scheduled for M12 / external host).
 * Keeps plaintext data completely inaccessible to the relay.
 */
data class RelayStatusSnapshot(
    val serverConfigured: Boolean,
    val endpointLabel: String,
    val maxSessionQuotaMb: Int = 512,
    val zeroKnowledgeE2eeRequired: Boolean = true,
    val note: String
)

interface EncryptedRelayClient {
    fun status(): RelayStatusSnapshot
    fun openEncryptedStream(sessionId: String, oneTimeToken: String): Result<OspTransportAdapter>
}

class UnconfiguredEncryptedRelayClient : EncryptedRelayClient {
    override fun status(): RelayStatusSnapshot = RelayStatusSnapshot(
        serverConfigured = false,
        endpointLabel = "Not deployed",
        note = "Optional fallback only. Local LAN & QR direct transfers work with zero cloud server."
    )

    override fun openEncryptedStream(sessionId: String, oneTimeToken: String): Result<OspTransportAdapter> =
        Result.failure(
            IllegalStateException("No encrypted relay server is configured. Use direct LAN or configure a dedicated relay host.")
        )
}
