package com.example

import com.example.core.bridge.WebReceiverSessionManager
import com.example.core.continuity.MediaHandoffValidator
import com.example.core.continuity.UniversalClipboardGuard
import com.example.core.ecosystem.FolderSyncPlanner
import com.example.core.engine.HyperSplitPlanner
import com.example.core.protocol.OspFrameCodec
import com.example.core.protocol.OspFrameEnvelope
import com.example.core.protocol.OspMessageType
import com.example.core.protocol.SeenNonceCache
import com.example.core.qa.QaReadinessMatrix
import com.example.core.qa.QaStatus
import com.example.core.qa.SecurityPolicyAuditor
import com.example.core.transport.SignalingEndpointValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OgM14SecurityQaTest {

    @Test
    fun faultInjection_ospFrameRejectsMalformedOversizedSkewAndReplay() {
        val nowMs = 1_700_000_000_000L
        val cache = SeenNonceCache()

        // Malformed / truncated JSON
        assertTrue(OspFrameCodec.decodeAndValidate("{truncated", nowMs, cache).isFailure)
        // Oversized (>64 KB)
        val huge = "x".repeat(OspFrameCodec.MAX_FRAME_BYTES + 128)
        assertTrue(OspFrameCodec.decodeAndValidate(huge, nowMs, cache).isFailure)

        // Valid frame passes once, replay fails second time
        val valid = OspFrameEnvelope(
            type = OspMessageType.HELLO.name,
            sessionId = "sess-qa-01",
            senderDeviceId = "dev-qa",
            nonce = "0123456789abcdef0123",
            timestampMs = nowMs,
            payloadJson = "{}"
        )
        val encoded = OspFrameCodec.encode(valid)
        assertTrue(OspFrameCodec.decodeAndValidate(encoded, nowMs, cache).isSuccess)
        assertTrue(OspFrameCodec.decodeAndValidate(encoded, nowMs, cache).isFailure)

        // Excessive clock skew rejected
        val skewed = valid.copy(nonce = "fedcba9876543210fedc", timestampMs = nowMs - 10 * 60_000L)
        assertTrue(OspFrameCodec.decodeAndValidate(OspFrameCodec.encode(skewed), nowMs, cache).isFailure)
    }

    @Test
    fun mastg_blocksSsrfTraversalXssAndUnsafeSchemes() {
        // SSRF / plaintext / Vercel relay bans
        listOf(
            "ws://relay.example.com/ws",
            "wss://og-share.vercel.app/api/ws",
            "wss://127.0.0.1/ws",
            "wss://169.254.169.254/latest/meta-data",
            "wss://user:pass@relay.example.com/ws"
        ).forEach { bad ->
            assertTrue("Expected blocked URL: $bad", SignalingEndpointValidator.validateRemoteSignalingUrl(bad).isFailure)
        }

        // Path traversal bans
        listOf("../evil", "a/../../etc/passwd", "/absolute/file", "C:\\temp\\a", "bad\u0000name").forEach { bad ->
            assertTrue("Expected blocked path: $bad", FolderSyncPlanner.sanitizeRelativePath(bad).isFailure)
        }

        // XSS escaping
        val escaped = WebReceiverSessionManager.escapeHtml("<img src=x onerror=\"alert('1')\">")
        assertFalse(escaped.contains("<"))
        assertFalse(escaped.contains(">"))
        assertFalse(escaped.contains("\""))

        // Unsafe handoff schemes
        assertTrue(MediaHandoffValidator.create("X", "javascript:alert(1)", 0).isFailure)
        assertTrue(MediaHandoffValidator.create("X", "file:///data/data/x", 0).isFailure)

        // Sensitive clipboard secret detection
        assertTrue(UniversalClipboardGuard.looksSensitive("-----BEGIN PRIVATE KEY-----"))
        assertTrue(UniversalClipboardGuard.looksSensitive("password=supersecret"))
    }

    @Test
    fun hyperSplit_integrityCoverageBenchmarkHasZeroGapsOrOverlaps() {
        val sizes = listOf(1L, 512L * 1024L, 10L * 1024L * 1024L, 50L * 1024L * 1024L, 100L * 1024L * 1024L)
        for (size in sizes) {
            val chunks = HyperSplitPlanner.planChunks(size, chunkSizeBytes = 1024L * 1024L)
            assertTrue("Chunks should be non-empty for $size bytes", chunks.isNotEmpty())
            var expectedOffset = 0L
            for (chunk in chunks) {
                assertEquals("Gap/overlap detected for size=$size", expectedOffset, chunk.byteOffset)
                assertTrue(chunk.byteLength > 0L)
                expectedOffset += chunk.byteLength
            }
            assertEquals("Total covered bytes must equal input size", size, expectedOffset)
        }
    }

    @Test
    fun qaMatrix_andPermissionAuditor_stayHonestAndStrict() {
        val bad = SecurityPolicyAuditor.findForbiddenPermissions(
            listOf("android.permission.INTERNET", "android.permission.READ_MEDIA_IMAGES")
        )
        assertEquals(listOf("android.permission.READ_MEDIA_IMAGES"), bad)
        assertTrue(QaReadinessMatrix.checks.any { it.status == QaStatus.DEVICE_PENDING })
        assertTrue(QaReadinessMatrix.checks.any { it.status == QaStatus.EXTERNAL_CI })
    }
}
