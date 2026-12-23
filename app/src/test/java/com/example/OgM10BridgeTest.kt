package com.example

import com.example.core.bridge.DesktopBridgeCatalog
import com.example.core.bridge.DesktopBridgeManifest
import com.example.core.bridge.WebReceiverSessionManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OgM10BridgeTest {

    @Test
    fun desktopCatalog_listsAllTargetPlatformsHonestly() {
        val targets = DesktopBridgeCatalog.targets
        assertEquals(4, targets.size)
        val platforms = targets.map { it.platform }
        assertTrue(platforms.any { it.contains("Windows") })
        assertTrue(platforms.any { it.contains("macOS") })
        assertTrue(platforms.any { it.contains("Linux") })
        assertTrue(platforms.any { it.contains("Web Receiver") })
        assertTrue(targets.all { it.honestNote.isNotBlank() && it.statusBadge.isNotBlank() })
        assertEquals("SESSION READY", targets.first { it.platform == "Web Receiver" }.statusBadge)
        assertTrue(targets.filterNot { it.platform == "Web Receiver" }.all { it.statusBadge == "EXTERNAL CI" })
    }

    @Test
    fun webSession_createsLanUrlAndOfflineFallback() {
        val now = 1_700_000_000L
        val lan = WebReceiverSessionManager.createSession(
            localIpv4 = "192.168.1.42",
            port = 47830,
            ttlSeconds = 600L,
            nowEpochSec = now
        )
        assertEquals("192.168.1.42", lan.lanHost)
        assertTrue(lan.shareUrl.startsWith("http://192.168.1.42:47830/r/${lan.sessionId}?t="))
        assertTrue(lan.shareUrl.endsWith(lan.accessToken))
        assertEquals(now + 600L, lan.expiresAtEpochSec)

        val offline = WebReceiverSessionManager.createSession(
            localIpv4 = null,
            nowEpochSec = now
        )
        assertNull(offline.lanHost)
        assertTrue(offline.shareUrl.startsWith("ogshare://web?sid=${offline.sessionId}&t="))
        assertTrue(offline.accessToken.length >= 16)
    }

    @Test
    fun webSession_verifyTokenEnforcesExactMatchAndExpiry() {
        val now = 1_700_000_000L
        val session = WebReceiverSessionManager.createSession(
            localIpv4 = "10.0.0.12",
            ttlSeconds = 120L,
            nowEpochSec = now
        )
        assertTrue(session.verifyToken(session.accessToken, now + 60L))
        assertFalse(session.verifyToken("WRONGTOKEN000000", now + 60L))
        assertFalse(session.verifyToken(session.accessToken, now + 121L))
        assertTrue(session.isExpired(now + 121L))
        assertFalse(session.isExpired(now + 120L))
    }

    @Test
    fun securityHeaders_andHtmlEscapingAreStrict() {
        val headers = WebReceiverSessionManager.securityHeaders
        assertEquals("nosniff", headers["X-Content-Type-Options"])
        assertEquals("no-referrer", headers["Referrer-Policy"])
        assertEquals("DENY", headers["X-Frame-Options"])
        assertNotNull(headers["Cache-Control"])
        assertTrue(headers["Cache-Control"]!!.contains("no-store"))
        assertTrue(headers["Content-Security-Policy"]!!.contains("script-src 'none'"))

        val escaped = WebReceiverSessionManager.escapeHtml("<script>alert(\"x&'y\")</script>")
        assertFalse(escaped.contains("<"))
        assertFalse(escaped.contains(">"))
        assertTrue(escaped.contains("&lt;script&gt;"))
        assertTrue(escaped.contains("&amp;"))
        assertTrue(escaped.contains("&quot;"))
        assertTrue(escaped.contains("&#39;"))
    }

    @Test
    fun manifest_encodesValidOspBridgeJson() {
        val json = WebReceiverSessionManager.encodeManifest(
            DesktopBridgeManifest(
                sessionId = "abc123def456",
                hostDeviceName = "Pixel Test",
                expiresAtEpochSec = 1_700_000_600L
            )
        )
        assertTrue(json.contains("\"protocol\":\"OSP\""))
        assertTrue(json.contains("\"EDGEDROP_SENDER\""))
        assertTrue(json.contains("\"sessionId\":\"abc123def456\""))
        assertTrue(json.contains("\"hostDeviceName\":\"Pixel Test\""))
    }
}
