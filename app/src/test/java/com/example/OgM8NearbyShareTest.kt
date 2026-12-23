package com.example

import com.example.core.protocol.OspRejectReason
import com.example.core.sharing.IncomingOfferDecision
import com.example.core.sharing.NearbyOfferDirection
import com.example.core.sharing.NearbyOfferState
import com.example.core.sharing.NearbyShareCoordinator
import com.example.core.sharing.NearbyShareOffer
import com.example.core.sharing.NearbySharePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class OgM8NearbyShareTest {

    private fun incomingSample(
        totalSizeBytes: Long = 1_024L,
        expiresAtMs: Long = 200_000L,
        fileNames: List<String> = listOf("../../secret/photo.jpg")
    ) = NearbyShareOffer(
        peerDeviceId = "peer-1",
        peerDisplayName = "iPhone 15",
        peerPlatform = "ios",
        peerFingerprintPrefix = "AABBCCDD1122",
        fileNames = fileNames,
        totalSizeBytes = totalSizeBytes,
        direction = NearbyOfferDirection.INCOMING,
        createdAtMs = 1_000L,
        expiresAtMs = expiresAtMs
    )

    @Test
    fun policy_enforcesRevokedLowStorageExpiredAndApprovalGates() {
        val offer = incomingSample(totalSizeBytes = 10_000L, expiresAtMs = 50_000L)

        assertEquals(
            IncomingOfferDecision.AUTO_REJECT_REVOKED,
            NearbySharePolicy.evaluateIncomingOffer(offer, false, true, true, 100_000L, 10_000L)
        )
        assertEquals(
            IncomingOfferDecision.AUTO_REJECT_EXPIRED,
            NearbySharePolicy.evaluateIncomingOffer(offer, false, true, false, 100_000L, 60_000L)
        )
        assertEquals(
            IncomingOfferDecision.AUTO_REJECT_LOW_STORAGE,
            NearbySharePolicy.evaluateIncomingOffer(offer, false, true, false, 5_000L, 10_000L)
        )
        assertEquals(
            IncomingOfferDecision.REQUIRE_EXPLICIT_APPROVAL,
            NearbySharePolicy.evaluateIncomingOffer(offer, false, false, false, 100_000L, 10_000L)
        )
        assertEquals(
            IncomingOfferDecision.REQUIRE_EXPLICIT_APPROVAL,
            NearbySharePolicy.evaluateIncomingOffer(offer, true, true, false, 100_000L, 10_000L)
        )
        assertEquals(
            IncomingOfferDecision.ALLOW_AUTO_ACCEPT,
            NearbySharePolicy.evaluateIncomingOffer(offer, false, true, false, 100_000L, 10_000L)
        )
    }

    @Test
    fun coordinator_sanitizesFilenamesAndHandlesLifecycle() {
        val coord = NearbyShareCoordinator()
        val outgoing = coord.prepareOutgoingOffer(
            peerDeviceId = "peer-ios",
            peerDisplayName = "Partner iPhone",
            peerPlatform = "ios",
            rawFileNames = listOf("../clip.mp4", "report:final.pdf"),
            totalSizeBytes = 4_096L,
            nowMs = 1_000L
        )
        assertEquals(listOf("clip.mp4", "report_final.pdf"), outgoing.fileNames)
        assertEquals(NearbyOfferState.WAITING_APPROVAL, outgoing.state)

        val cancelled = coord.cancelOffer(outgoing.offerId)
        assertEquals(NearbyOfferState.CANCELLED, cancelled?.state)

        // Unknown incoming offer waits for explicit user approval
        val incoming = coord.receiveIncomingOffer(
            offer = incomingSample(),
            requireApprovalForAll = false,
            isPeerTrusted = false,
            isPeerRevoked = false,
            availableBytes = 100_000L,
            nowMs = 2_000L
        )
        assertEquals(listOf("photo.jpg"), incoming.fileNames)
        assertEquals(NearbyOfferState.WAITING_APPROVAL, incoming.state)
        assertNotNull(coord.pendingIncoming())

        val accepted = coord.acceptOffer(incoming.offerId, nowMs = 3_000L)
        assertEquals(NearbyOfferState.ACCEPTED, accepted?.state)
        assertNull(coord.pendingIncoming())

        // Revoked peer auto-declined with REVOKED reason
        val revoked = coord.receiveIncomingOffer(
            offer = incomingSample(),
            requireApprovalForAll = false,
            isPeerTrusted = true,
            isPeerRevoked = true,
            availableBytes = 100_000L,
            nowMs = 2_000L
        )
        assertEquals(NearbyOfferState.DECLINED, revoked.state)
        assertEquals(OspRejectReason.REVOKED, revoked.rejectReason)
    }

    @Test
    fun formatPlatformBadge_mapsSupportedPlatformsCleanly() {
        assertEquals("Android", NearbySharePolicy.formatPlatformBadge("android"))
        assertEquals("iOS / iPadOS", NearbySharePolicy.formatPlatformBadge("ios"))
        assertEquals("macOS", NearbySharePolicy.formatPlatformBadge("macos"))
        assertEquals("Windows", NearbySharePolicy.formatPlatformBadge("windows"))
        assertEquals("Linux", NearbySharePolicy.formatPlatformBadge("linux"))
        assertEquals("Web", NearbySharePolicy.formatPlatformBadge("web"))
        assertEquals("OSP Peer", NearbySharePolicy.formatPlatformBadge("unknown"))
    }
}
