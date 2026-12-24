package com.example

import com.example.core.engine.DefaultHyperFlowPolicy
import com.example.core.engine.HyperSplitPlanner
import com.example.core.engine.HyperVerify
import com.example.core.platform.PermissionStateEvaluator
import com.example.core.platform.PermissionStatus
import com.example.core.protocol.OspProtocol
import com.example.core.qr.QrCodeEncoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class OgProtocolAndEngineTest {

    @Test
    fun sanitizeFileName_blocksTraversalAndControlChars() {
        assertEquals("secret.pdf", OspProtocol.sanitizeFileName("../../etc/secret.pdf"))
        assertEquals("file_name_.txt", OspProtocol.sanitizeFileName("file:name*.txt"))
        assertEquals("shared_file.bin", OspProtocol.sanitizeFileName("..."))
    }

    @Test
    fun sanitizeFileName_shortensLongNamesToFitTheDiskAndKeepsTheExtension() {
        fun bytes(name: String) = name.toByteArray().size
        val fits = "a".repeat(176) + ".pdf"
        assertEquals(fits, OspProtocol.sanitizeFileName(fits))
        assertTrue(OspProtocol.sanitizeFileName("a".repeat(250) + ".pdf").matches(Regex("a{167}~[0-9a-f]{8}\\.pdf")))
        for (character in listOf("\u0939", "\u65e5", "\uD83D\uDE00")) { // Hindi, Japanese, emoji
            val name = OspProtocol.sanitizeFileName(character.repeat(100) + ".jpeg")
            assertTrue("${bytes(name)} bytes", bytes(name) in 190..200)
            assertTrue(name, name.matches(Regex("($character)+~[0-9a-f]{8}\\.jpeg")))
            assertEquals("a name is only shortened once", name, OspProtocol.sanitizeFileName(name))
        }
        assertEquals("not an extension", 180, OspProtocol.sanitizeFileName("a." + "b".repeat(250)).length)
        // Names that differ only at the end must not become the same: the second file would replace the first.
        val parts = (1..50).map { OspProtocol.sanitizeFileName("\u0939".repeat(74) + "$it.mp4") }
        assertEquals(50, parts.toSet().size)
    }

    @Test
    fun pairingUri_roundTripAndExpiry() {
        val futureEpoch = (System.currentTimeMillis() / 1000L) + 600L
        val uri = OspProtocol.buildPairingUri(
            deviceId = "12345678-abcd-ef00",
            deviceName = "Galaxy A14",
            token = "AB12CD34",
            host = "192.168.1.42",
            port = 47821,
            expiresAtEpochSec = futureEpoch
        )
        val parsed = OspProtocol.parsePairingUri(uri).getOrThrow()
        assertEquals("12345678", parsed.deviceIdPrefix)
        assertEquals("Galaxy A14", parsed.deviceName)
        assertEquals("AB12CD34", parsed.ephemeralToken)
        assertEquals("192.168.1.42:47821", parsed.endpoint)
        assertFalse(parsed.isExpired())
        assertTrue(parsed.isExpired(futureEpoch + 10L))
    }

    @Test
    fun hyperSplit_plansExactOffsetsAndVerifiesManifestJson() {
        val payload = ByteArray(2500) { (it % 127).toByte() }
        val manifest = HyperSplitPlanner.buildManifestFromStream(
            inputStream = ByteArrayInputStream(payload),
            rawFileName = "../demo/test_video.mp4",
            mimeType = "video/mp4",
            chunkSizeBytes = 1024L
        )
        assertEquals("test_video.mp4", manifest.fileName)
        assertEquals(3, manifest.chunkCount)
        assertEquals(2500L, manifest.totalSizeBytes)
        assertEquals(0L, manifest.chunks[0].byteOffset)
        assertEquals(1024L, manifest.chunks[0].byteLength)
        assertEquals(2048L, manifest.chunks[2].byteOffset)
        assertEquals(452L, manifest.chunks[2].byteLength)
        assertTrue(HyperSplitPlanner.verifyChunkIntegrity(manifest.chunks, 2500L))
        assertTrue(HyperVerify.verifyMatch(HyperVerify.computeSha256(payload), manifest.sha256Hex))

        val json = OspProtocol.manifestToJson(manifest)
        val decoded = OspProtocol.manifestFromJson(json)
        assertNotNull(decoded)
        assertEquals(manifest.sha256Hex, decoded?.sha256Hex)
        assertEquals(manifest.chunkCount, decoded?.chunkCount)
    }

    @Test
    fun hyperFlowPolicy_respectsMeteredAndFileSize() {
        assertEquals(1, DefaultHyperFlowPolicy.recommendedStreamCount(500_000_000L, 8, isMeteredConnection = true))
        assertEquals(1, DefaultHyperFlowPolicy.recommendedStreamCount(512_000L, 8, isMeteredConnection = false))
        assertEquals(2, DefaultHyperFlowPolicy.recommendedStreamCount(10_000_000L, 8, isMeteredConnection = false))
        assertEquals(4, DefaultHyperFlowPolicy.recommendedStreamCount(100_000_000L, 8, isMeteredConnection = false))
        assertEquals(6, DefaultHyperFlowPolicy.recommendedStreamCount(600_000_000L, 6, isMeteredConnection = false))
    }

    @Test
    fun qrCodeEncoder_generatesValidVersionedMatrix() {
        val uri = "ogshare://p?v=1&id=12345678&n=GalaxyA14&t=AB12CD34&e=1800000000"
        val matrix = QrCodeEncoder.encode(uri)
        assertTrue(matrix.size >= 29)
        // Top-left finder corner must be dark
        assertTrue(matrix[0, 0])
        assertTrue(matrix[6, 0])
        assertTrue(matrix[3, 3])
        // Separator ring beside finder must be light
        assertFalse(matrix[7, 0])
    }

    @Test
    fun permissionStateEvaluator_handlesApi31AndApi33() {
        val api31 = PermissionStateEvaluator.evaluate(
            sdkInt = 31,
            hasNearbyWifiDevices = false,
            hasPostNotifications = false
        )
        assertEquals(PermissionStatus.NOT_REQUIRED_ON_API, api31.first { it.id == "nearby_wifi" }.status)
        assertEquals(PermissionStatus.NOT_REQUIRED_ON_API, api31.first { it.id == "notifications" }.status)
        assertEquals(PermissionStatus.NOT_REQUIRED_ON_API, api31.first { it.id == "photo_picker" }.status)
        assertEquals(PermissionStatus.NOT_REQUIRED_ON_API, api31.first { it.id == "saf_documents" }.status)

        val api33 = PermissionStateEvaluator.evaluate(
            sdkInt = 33,
            hasNearbyWifiDevices = true,
            hasPostNotifications = false
        )
        assertEquals(PermissionStatus.GRANTED, api33.first { it.id == "nearby_wifi" }.status)
        assertEquals(PermissionStatus.DENIED, api33.first { it.id == "notifications" }.status)
    }
}
