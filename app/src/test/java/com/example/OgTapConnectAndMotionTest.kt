package com.example

import com.example.core.edgedrop.EdgeDropCoordinator
import com.example.core.edgedrop.EdgeDropDirection
import com.example.core.edgedrop.EdgeDropPhase
import com.example.core.edgedrop.EdgeZone
import com.example.core.gravity.GravityPhase
import com.example.core.gravity.GravityTarget
import com.example.core.gravity.OgGravityCoordinator
import com.example.core.motion.CoordinatedAnimationEngine
import com.example.core.motion.InteractionStage
import com.example.core.motion.MotionProfile
import com.example.core.motion.OgMotionCatalog
import com.example.core.tapconnect.BrandExperienceEngine
import com.example.core.tapconnect.BrandFamily
import com.example.core.tapconnect.CapabilityAwareSelector
import com.example.core.tapconnect.ConnectionMethod
import com.example.core.tapconnect.HardwareCapabilitySnapshot
import com.example.core.tapconnect.TapConnectCoordinator
import com.example.core.tapconnect.TapConnectDirection
import com.example.core.tapconnect.TapConnectNdefCodec
import com.example.core.tapconnect.TapConnectPhase
import com.example.core.telemetry.ConnectionStatus
import com.example.core.telemetry.TransferTelemetry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OgTapConnectAndMotionTest {

    @Test
    fun brandEngine_detectsAllManufacturersAndStaysHonest() {
        assertEquals(BrandFamily.SAMSUNG, BrandExperienceEngine.detectBrand("Samsung"))
        assertEquals(BrandFamily.APPLE, BrandExperienceEngine.detectBrand("Apple"))
        assertEquals(BrandFamily.GOOGLE_PIXEL, BrandExperienceEngine.detectBrand("Google"))
        assertEquals(BrandFamily.OPPO, BrandExperienceEngine.detectBrand("OPPO"))
        assertEquals(BrandFamily.VIVO, BrandExperienceEngine.detectBrand("vivo"))
        assertEquals(BrandFamily.XIAOMI, BrandExperienceEngine.detectBrand("Xiaomi"))
        assertEquals(BrandFamily.GENERIC, BrandExperienceEngine.detectBrand("OtherOEM"))

        val sameSamsung = BrandExperienceEngine.resolveExperience("Samsung", "Galaxy A14 5G", "Samsung", "Galaxy S24")
        assertTrue(sameSamsung.isSameBrand)
        assertTrue(sameSamsung.nativeIntegrationNote.contains("not a native"))

        val crossBrand = BrandExperienceEngine.resolveExperience("Samsung", "Galaxy A14", "Apple", "iPhone 15")
        assertFalse(crossBrand.isSameBrand)
        assertTrue(crossBrand.styleTitle.contains("Unified"))
    }

    @Test
    fun capabilitySelector_neverPromisesUnavailableNfcAndExplainsFallback() {
        val noNfc = HardwareCapabilitySnapshot(
            nfcAvailable = false,
            nfcEnabled = false,
            wifiDirectSupported = false,
            wifiAwareSupported = false,
            bleSupported = true,
            localLanReady = true,
            localNetworkPermissionGranted = true,
            osApiLevel = 33,
            manufacturer = "Samsung",
            model = "SM-A146B"
        )
        val fallback = CapabilityAwareSelector.selectBest(noNfc)
        assertEquals(ConnectionMethod.LOCAL_LAN_MDNS, fallback.primaryMethod)
        assertTrue(fallback.isFallback)
        assertTrue(fallback.explanation.contains("No NFC hardware"))

        val withNfc = noNfc.copy(nfcAvailable = true, nfcEnabled = true)
        val nfcSelected = CapabilityAwareSelector.selectBest(withNfc)
        assertEquals(ConnectionMethod.NFC_TAP, nfcSelected.primaryMethod)
        assertFalse(nfcSelected.isFallback)
    }

    @Test
    fun tapConnect_enforcesAuthApprovalVerifyAndReplayDefense() {
        val coord = TapConnectCoordinator()
        val brand = BrandExperienceEngine.resolveExperience("Samsung", "A14", "Samsung", "S24")
        val now = 1_700_000_000L

        val ready = coord.beginReady(TapConnectDirection.PHONE_TO_PC, ConnectionMethod.NFC_TAP, brand)
        assertEquals(TapConnectPhase.READY, ready.phase)
        assertFalse(ready.physicalContactConfirmed)

        // Cannot approve or complete before authentication
        assertTrue(coord.onReceiverDecision(ready, approved = true).isFailure)
        assertTrue(coord.onTransferVerifiedComplete(ready, sha256Verified = true).isFailure)

        val intro = coord.createIntroductionPayload(
            session = ready,
            senderDeviceId = "dev-1",
            senderManufacturer = "Samsung",
            senderModel = "Galaxy S24",
            fingerprintPrefix = "ABCD1234",
            nowEpochSec = now
        )
        val encoded = TapConnectNdefCodec.encodeUri(intro)
        val decoded = TapConnectNdefCodec.decodeUri(encoded, now + 10L).getOrThrow()
        assertEquals(intro.ephemeralToken, decoded.ephemeralToken)
        assertTrue(TapConnectNdefCodec.decodeUri(encoded, now + 120L).isFailure)

        val afterIntro = coord.onRealProximityIntroReceived(ready, decoded, viaRealNfc = true, now + 10L).getOrThrow()
        assertEquals(TapConnectPhase.AUTHENTICATING, afterIntro.phase)
        assertTrue(afterIntro.physicalContactConfirmed)
        assertFalse(afterIntro.ogSecureAuthenticated)

        // Duplicate tap replay blocked
        assertTrue(coord.onRealProximityIntroReceived(afterIntro, decoded, viaRealNfc = true, now + 11L).isFailure)

        // Mismatched token blocked
        assertTrue(coord.onHandshakeVerified(afterIntro, "WRONGTOKEN123456").isFailure)

        val authed = coord.onHandshakeVerified(afterIntro, decoded.ephemeralToken).getOrThrow()
        assertEquals(TapConnectPhase.AWAITING_APPROVAL, authed.phase)
        assertTrue(authed.ogSecureAuthenticated)

        val transferring = coord.onReceiverDecision(authed, approved = true).getOrThrow()
        assertEquals(TapConnectPhase.TRANSFERRING, transferring.phase)

        // Failed SHA-256 -> FAILED, never COMPLETED
        val failedVerify = coord.onTransferVerifiedComplete(transferring, sha256Verified = false).getOrThrow()
        assertEquals(TapConnectPhase.FAILED, failedVerify.phase)
        assertFalse(failedVerify.integrityVerified)

        val completed = coord.onTransferVerifiedComplete(transferring, sha256Verified = true).getOrThrow()
        assertEquals(TapConnectPhase.COMPLETED, completed.phase)
        assertTrue(completed.integrityVerified)
    }

    @Test
    fun coordinatedAnimation_andOgMotion_neverFakeStateAndScaleByProfile() {
        val idle = CoordinatedAnimationEngine.deriveState(null, TransferTelemetry.Idle, reducedMotion = false)
        assertEquals(InteractionStage.READY, idle.stage)
        assertFalse(idle.showPhysicalContactEffect)
        assertFalse(idle.showAuthenticatedShield)
        assertFalse(idle.showFlowingParticles)
        assertFalse(idle.showVerifiedCompletion)

        val coord = TapConnectCoordinator()
        val brand = BrandExperienceEngine.resolveExperience("Google", "Pixel 8", "Google", "Pixel 9")
        val ready = coord.beginReady(TapConnectDirection.PHONE_TO_PHONE, ConnectionMethod.NFC_TAP, brand)
        val intro = coord.createIntroductionPayload(ready, "p1", "Google", "Pixel 9", "1122", 1000L)
        val authed = coord.onHandshakeVerified(
            coord.onRealProximityIntroReceived(ready, intro, viaRealNfc = true, 1001L).getOrThrow(),
            intro.ephemeralToken
        ).getOrThrow()
        val transferring = coord.onReceiverDecision(authed, approved = true).getOrThrow()

        val activeTelemetry = TransferTelemetry(
            totalBytes = 1000L,
            completedBytes = 500L,
            activeStreams = 4,
            connectionStatus = ConnectionStatus.DIRECT_CONNECTED
        )
        val liveAnim = CoordinatedAnimationEngine.deriveState(transferring, activeTelemetry, reducedMotion = false)
        assertEquals(InteractionStage.TRANSFER, liveAnim.stage)
        assertTrue(liveAnim.showFlowingParticles)
        assertEquals(0.5f, liveAnim.progressFraction, 0.001f)

        val reducedAnim = CoordinatedAnimationEngine.deriveState(transferring, activeTelemetry, reducedMotion = true)
        assertFalse(reducedAnim.showFlowingParticles)

        assertEquals(17, OgMotionCatalog.primitives.size)
        assertEquals(0, OgMotionCatalog.durationFor(400, MotionProfile.CINEMATIC, reducedMotion = true, effectsDowngraded = false))
        assertEquals(180, OgMotionCatalog.durationFor(400, MotionProfile.CINEMATIC, reducedMotion = false, effectsDowngraded = true))
        assertTrue(OgMotionCatalog.durationFor(400, MotionProfile.LOW, false, false) < OgMotionCatalog.durationFor(400, MotionProfile.CINEMATIC, false, false))
    }

    @Test
    fun ogGravity_andBidirectionalEdgeDrop_handleLiftSnapCancelAndReverse() {
        val gravity = OgGravityCoordinator()
        assertTrue(gravity.liftItems(emptyList(), 0L).isFailure)

        val target = GravityTarget("peer-9", "Laptop", "Windows", isTrusted = true)
        assertEquals(GravityPhase.LIFTED, gravity.liftItems(listOf("photo.jpg", "doc.pdf"), 2048L).getOrThrow().phase)
        assertEquals(GravityPhase.MAGNETIC_HOVER, gravity.updateProximity(target, 0.2f).phase)
        assertEquals(target, gravity.release().getOrThrow())

        // Cancel restores cleanly
        gravity.liftItems(listOf("clip.mp4"), 5000L)
        val cancelled = gravity.cancel()
        assertEquals(GravityPhase.CANCELLED, cancelled.phase)
        assertTrue(cancelled.selectedItemNames.isEmpty())
        assertNull(gravity.release().getOrThrow())

        // Bidirectional EdgeDrop with Dock/Desktop zones
        val edge = EdgeDropCoordinator()
        val reverse = edge.armSession(
            targetDesktopId = "win-1",
            targetDesktopName = "Studio PC",
            targetPlatform = "Windows",
            edgeZone = EdgeZone.FLOATING_DOCK,
            rawFileNames = listOf("../escape.zip"),
            totalSizeBytes = 1024L,
            direction = EdgeDropDirection.COMPUTER_TO_PHONE
        )
        assertEquals(EdgeDropDirection.COMPUTER_TO_PHONE, reverse.direction)
        assertEquals(EdgeZone.FLOATING_DOCK, reverse.edgeZone)
        assertEquals(EdgeDropPhase.ARMED, reverse.phase)
        assertNotNull(edge.encodeFramePayload(reverse))
        assertTrue(edge.encodeFramePayload(reverse).contains("COMPUTER_TO_PHONE"))
    }
}
