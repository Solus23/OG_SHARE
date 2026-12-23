package com.example

import com.example.core.discovery.DiscoverySource
import com.example.core.discovery.NearbyPeerRecord
import com.example.core.discovery.NearbyPeerRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OgM4DiscoveryTest {

    private fun samplePeer(
        deviceId: String = "dev-1",
        host: String? = "192.168.1.25",
        port: Int = 48120,
        lastSeenMs: Long = 1_000L,
        source: DiscoverySource = DiscoverySource.MDNS_NSD
    ) = NearbyPeerRecord(
        deviceId = deviceId,
        temporaryAlias = "OGShare-A1B2C3",
        displayName = "Galaxy A14 5G",
        platform = "Android",
        osVersion = "14",
        endpointHost = host,
        port = port,
        capabilities = listOf("OSP/1.0"),
        source = source,
        lastSeenMs = lastSeenMs
    )

    @Test
    fun upsertPeer_deduplicatesByDeviceIdAndEndpoint() {
        val registry = NearbyPeerRegistry()
        registry.upsertPeer(samplePeer(deviceId = "dev-1", host = "192.168.1.25", port = 48120, lastSeenMs = 1_000L))
        registry.upsertPeer(samplePeer(deviceId = "dev-1", host = "192.168.1.26", port = 48120, lastSeenMs = 2_000L))
        assertEquals(1, registry.visiblePeers().size)
        assertEquals("192.168.1.26", registry.visiblePeers().first().endpointHost)

        // Same host:port under a different announced ID deduplicates to existing entry
        val merged = registry.upsertPeer(samplePeer(deviceId = "dev-2", host = "192.168.1.26", port = 48120, lastSeenMs = 3_000L))
        assertEquals(1, registry.visiblePeers().size)
        assertEquals("dev-1", merged.deviceId)
        assertEquals(3_000L, registry.visiblePeers().first().lastSeenMs)
    }

    @Test
    fun refreshTimeouts_marksOfflineAndPrunesUnblockedPeersOnly() {
        val registry = NearbyPeerRegistry(offlineTimeoutMs = 45_000L, pruneTimeoutMs = 180_000L)
        registry.upsertPeer(samplePeer(deviceId = "dev-open", host = "192.168.1.10", lastSeenMs = 1_000L))
        registry.upsertPeer(samplePeer(deviceId = "dev-blocked", host = "192.168.1.11", lastSeenMs = 1_000L))
        registry.blockPeer("dev-blocked")

        // Before offline threshold
        registry.refreshTimeouts(nowMs = 40_000L)
        assertTrue(registry.visiblePeers().single().isOnline)

        // After offline threshold (45s)
        registry.refreshTimeouts(nowMs = 46_000L)
        assertFalse(registry.visiblePeers().single().isOnline)

        // After prune threshold (180s): unblocked removed, blocked retained
        registry.refreshTimeouts(nowMs = 182_000L)
        assertTrue(registry.visiblePeers().isEmpty())
        assertEquals(1, registry.blockedPeers().size)
        assertEquals("dev-blocked", registry.blockedPeers().single().deviceId)
    }

    @Test
    fun blockAndUnblockPeer_filtersVisibilityAndPersistsAcrossUpsert() {
        val registry = NearbyPeerRegistry()
        registry.upsertPeer(samplePeer(deviceId = "dev-1"))
        registry.blockPeer("dev-1")

        assertTrue(registry.isBlocked("dev-1"))
        assertTrue(registry.visiblePeers().isEmpty())
        assertEquals(1, registry.blockedPeers().size)

        // Re-discovering a blocked peer keeps it hidden
        val reseen = registry.upsertPeer(samplePeer(deviceId = "dev-1", lastSeenMs = 5_000L))
        assertTrue(reseen.isBlocked)
        assertTrue(registry.visiblePeers().isEmpty())

        registry.unblockPeer("dev-1")
        assertFalse(registry.isBlocked("dev-1"))
        assertEquals(1, registry.visiblePeers().size)
        assertTrue(registry.blockedPeers().isEmpty())
    }

    @Test
    fun rotateDiscoveryAlias_usesPrefixAndHexSuffix() {
        val alias1 = NearbyPeerRegistry.rotateDiscoveryAlias()
        val alias2 = NearbyPeerRegistry.rotateDiscoveryAlias("TestNode")
        assertTrue(alias1.matches(Regex("^OGShare-[0-9A-F]{6}$")))
        assertTrue(alias2.matches(Regex("^TestNode-[0-9A-F]{6}$")))
    }

    @Test
    fun sanitizeDiscoveryAttributes_stripsForbiddenKeys() {
        val raw = mapOf(
            "os" to "Android 14",
            "proto" to "OSP/1.0",
            "shared_secret" to "abc",
            "publicKey" to "xyz",
            "private_id" to "123",
            "password" to "pass",
            "sessionToken" to "tok",
            "filename" to "tax_return.pdf"
        )
        val clean = NearbyPeerRegistry.sanitizeDiscoveryAttributes(raw)
        assertEquals(mapOf("os" to "Android 14", "proto" to "OSP/1.0"), clean)
    }

    @Test
    fun validateManualEndpoint_acceptsValidAndRejectsInvalidInputs() {
        val validIp = NearbyPeerRegistry.validateManualEndpoint(" 192.168.1.42 ", " 48120 ").getOrThrow()
        assertEquals("192.168.1.42", validIp.host)
        assertEquals(48120, validIp.port)

        val validHost = NearbyPeerRegistry.validateManualEndpoint("workstation.local", "65535").getOrThrow()
        assertEquals("workstation.local", validHost.host)
        assertEquals(65535, validHost.port)

        assertTrue(NearbyPeerRegistry.validateManualEndpoint("", "48120").isFailure)
        assertTrue(NearbyPeerRegistry.validateManualEndpoint("192.168.1.1 foo", "48120").isFailure)
        assertTrue(NearbyPeerRegistry.validateManualEndpoint("http://192.168.1.1", "48120").isFailure)
        assertTrue(NearbyPeerRegistry.validateManualEndpoint("192.168.1.1\\share", "48120").isFailure)
        assertTrue(NearbyPeerRegistry.validateManualEndpoint("192.168.1.1", "0").isFailure)
        assertTrue(NearbyPeerRegistry.validateManualEndpoint("192.168.1.1", "70000").isFailure)
        assertTrue(NearbyPeerRegistry.validateManualEndpoint("192.168.1.1", "abc").isFailure)
    }
}
