package com.example

import com.example.core.edition.EditionId
import com.example.core.edition.OgEditionRegistry
import com.example.core.platform.RenderingCapabilityEvaluator
import com.example.core.platform.ThermalStateLabel
import com.example.core.telemetry.EwmaSpeedEstimator
import com.example.core.telemetry.TransferTelemetry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OgM2CoreTest {

    @Test
    fun editionRegistry_hasDistinctPackageIdsAndAllPlatforms() {
        val all = OgEditionRegistry.allEditions
        assertEquals(8, all.size)
        val packageIds = all.map { it.packageId }.toSet()
        assertEquals(all.size, packageIds.size)

        val android = OgEditionRegistry.androidEditions
        assertEquals(3, android.size)
        assertTrue(android.any { it.id == EditionId.ANDROID_PREMIUM })
        assertTrue(android.any { it.id == EditionId.ANDROID_PERFORMANCE })
        assertTrue(android.any { it.id == EditionId.ANDROID_COMPATIBILITY })
    }

    @Test
    fun renderingCapabilities_selectsCorrectEditionAndSafetyDowngrade() {
        val lowRam = RenderingCapabilityEvaluator.evaluate(
            sdkInt = 33,
            totalRamMb = 3072L,
            isLowRamDevice = true,
            isPowerSaveMode = false,
            thermalState = ThermalStateLabel.NORMAL,
            refreshRateHz = 60f
        )
        assertEquals(EditionId.ANDROID_COMPATIBILITY, lowRam.recommendedEdition)
        assertTrue(lowRam.shouldReduceEffectsNow)

        val midRange = RenderingCapabilityEvaluator.evaluate(
            sdkInt = 34,
            totalRamMb = 4096L,
            isLowRamDevice = false,
            isPowerSaveMode = false,
            thermalState = ThermalStateLabel.NORMAL,
            refreshRateHz = 90f
        )
        assertEquals(EditionId.ANDROID_PERFORMANCE, midRange.recommendedEdition)
        assertFalse(midRange.shouldReduceEffectsNow)

        val flagship = RenderingCapabilityEvaluator.evaluate(
            sdkInt = 35,
            totalRamMb = 12288L,
            isLowRamDevice = false,
            isPowerSaveMode = false,
            thermalState = ThermalStateLabel.NORMAL,
            refreshRateHz = 120f
        )
        assertEquals(EditionId.ANDROID_PREMIUM, flagship.recommendedEdition)
        assertTrue(flagship.supportsAgslShaders)

        val throttling = RenderingCapabilityEvaluator.evaluate(
            sdkInt = 35,
            totalRamMb = 12288L,
            isLowRamDevice = false,
            isPowerSaveMode = true,
            thermalState = ThermalStateLabel.SEVERE,
            refreshRateHz = 120f
        )
        assertEquals(EditionId.ANDROID_PERFORMANCE, throttling.recommendedEdition)
        assertTrue(throttling.shouldReduceEffectsNow)
    }

    @Test
    fun ewmaSpeedEstimator_smoothsThroughputFreezesWhenPausedAndGuardsUnstableEta() {
        val estimator = EwmaSpeedEstimator(alpha = 0.5, minSamplesForEta = 3)
        // Insufficient samples -> null ETA
        estimator.recordSample(bytesDelta = 1_000_000L, elapsedDeltaMs = 1000L)
        assertNull(estimator.estimateRemainingMs(10_000_000L))
        estimator.recordSample(bytesDelta = 1_000_000L, elapsedDeltaMs = 1000L)
        assertNull(estimator.estimateRemainingMs(10_000_000L))

        // Paused sample MUST NOT change elapsed time or smoothed speed
        estimator.recordSample(bytesDelta = 0L, elapsedDeltaMs = 5000L, isPaused = true)
        assertEquals(2000L, estimator.totalActiveElapsedMs)

        // Third valid sample enables ETA calculation
        estimator.recordSample(bytesDelta = 1_000_000L, elapsedDeltaMs = 1000L)
        val etaMs = estimator.estimateRemainingMs(10_000_000L)
        assertNotNull(etaMs)
        assertEquals(10_000L, etaMs)

        // Zero remaining bytes returns 0 ETA
        assertEquals(0L, estimator.estimateRemainingMs(0L))

        // Idle telemetry reports zero fake values
        val idle = TransferTelemetry.Idle
        assertEquals(0, idle.activeStreams)
        assertEquals(0.0, idle.currentSpeedBps, 0.0)
        assertNull(idle.estimatedRemainingMs)
    }
}
