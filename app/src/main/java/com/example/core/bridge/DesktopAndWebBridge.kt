package com.example.core.bridge

import com.example.core.discovery.NearbyPeerRegistry
import com.example.core.protocol.OspProtocol
import com.example.core.security.OspCryptoUtils
import com.squareup.moshi.JsonClass
import java.nio.charset.StandardCharsets
import java.util.UUID

data class DesktopBridgeTarget(
    val platform: String,
    val packaging: String,
    val materialSystem: String,
    val statusBadge: String,
    val honestNote: String
)

object DesktopBridgeCatalog {
    val targets: List<DesktopBridgeTarget> = listOf(
        DesktopBridgeTarget(
            platform = "Windows 10/11",
            packaging = "MSIX / EXE",
            materialSystem = "Mica / Acrylic",
            statusBadge = "EXTERNAL CI",
            honestNote = "Native Windows build & EdgeDrop tray app require Windows CI runner"
        ),
        DesktopBridgeTarget(
            platform = "macOS 13+",
            packaging = "DMG / Universal",
            materialSystem = "Native Vibrancy",
            statusBadge = "EXTERNAL CI",
            honestNote = "Signed DMG notarization requires macOS Xcode toolchain"
        ),
        DesktopBridgeTarget(
            platform = "Linux",
            packaging = "AppImage / Flatpak / DEB / RPM",
            materialSystem = "GTK / Qt Adaptive",
            statusBadge = "EXTERNAL CI",
            honestNote = "Desktop packaging awaits Linux CI matrix; Wayland notes documented"
        ),
        DesktopBridgeTarget(
            platform = "Web Receiver",
            packaging = "Browser Session (Zero Install)",
            materialSystem = "WebRTC / OSP Session",
            statusBadge = "SESSION READY",
            honestNote = "One-time LAN token & security headers active; Next.js shell deploys separately"
        )
    )
}

@JsonClass(generateAdapter = true)
data class DesktopBridgeManifest(
    val protocol: String = OspProtocol.PROTOCOL_NAME,
    val version: String = OspProtocol.PROTOCOL_VERSION,
    val sessionId: String,
    val hostDeviceName: String,
    val hostPlatform: String = "android",
    val capabilities: List<String> = listOf(
        "OSP_V1",
        "HYPERSPLIT",
        "HYPERVERIFY_SHA256",
        "EDGEDROP_SENDER",
        "WEB_RECEIVER_TOKEN"
    ),
    val expiresAtEpochSec: Long
)

data class WebReceiverSession(
    val sessionId: String,
    val accessToken: String,
    val lanHost: String?,
    val port: Int,
    val expiresAtEpochSec: Long,
    val shareUrl: String
) {
    fun isExpired(nowEpochSec: Long = System.currentTimeMillis() / 1000L): Boolean =
        nowEpochSec > expiresAtEpochSec

    fun verifyToken(candidateToken: String, nowEpochSec: Long = System.currentTimeMillis() / 1000L): Boolean {
        if (isExpired(nowEpochSec)) return false
        return OspCryptoUtils.constantTimeEquals(
            accessToken.toByteArray(StandardCharsets.UTF_8),
            candidateToken.toByteArray(StandardCharsets.UTF_8)
        )
    }
}

object WebReceiverSessionManager {
    const val DEFAULT_PORT = 47830
    const val DEFAULT_TTL_SECONDS = 600L

    /**
     * Mandatory strict response headers for any embedded or companion browser receiver.
     */
    val securityHeaders: Map<String, String> = mapOf(
        "X-Content-Type-Options" to "nosniff",
        "Referrer-Policy" to "no-referrer",
        "Cache-Control" to "no-store, max-age=0",
        "X-Frame-Options" to "DENY",
        "Content-Security-Policy" to "default-src 'self'; script-src 'none'; object-src 'none'; frame-ancestors 'none'"
    )

    fun createSession(
        localIpv4: String?,
        port: Int = DEFAULT_PORT,
        ttlSeconds: Long = DEFAULT_TTL_SECONDS,
        nowEpochSec: Long = System.currentTimeMillis() / 1000L
    ): WebReceiverSession {
        val safeHost = localIpv4?.takeIf {
            it.isNotBlank() && NearbyPeerRegistry.validateManualEndpoint(it, port.toString()).isSuccess
        }
        val sessionId = UUID.randomUUID().toString().take(12)
        val token = OspProtocol.generateShortToken(12) // 96-bit SecureRandom token
        val url = if (safeHost != null) {
            "http://$safeHost:$port/r/$sessionId?t=$token"
        } else {
            "ogshare://web?sid=$sessionId&t=$token&e=${nowEpochSec + ttlSeconds}"
        }
        return WebReceiverSession(
            sessionId = sessionId,
            accessToken = token,
            lanHost = safeHost,
            port = port,
            expiresAtEpochSec = nowEpochSec + ttlSeconds,
            shareUrl = url
        )
    }

    /**
     * Escapes untrusted file names or device labels before embedding in any browser-rendered markup.
     */
    fun escapeHtml(raw: String): String = buildString(raw.length) {
        for (ch in raw) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(ch)
            }
        }
    }

    fun encodeManifest(manifest: DesktopBridgeManifest): String =
        OspProtocol.moshi.adapter(DesktopBridgeManifest::class.java).toJson(manifest)
}
