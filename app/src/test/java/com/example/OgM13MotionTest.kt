package com.example

import com.example.core.motion.MotionPolicy
import com.example.core.motion.MotionTier
import com.example.core.motion.SignatureAnimationCategory
import com.example.core.motion.SignatureAnimationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OgM13MotionTest {

    @Test
    fun registry_containsExactly14UniqueSignatureAnimations() {
        val all = SignatureAnimationRegistry.all
        assertEquals(14, all.size)
        assertEquals(14, all.map { it.id }.toSet().size)
        assertTrue(all.all { it.name.isNotBlank() && it.triggerState.isNotBlank() && it.reducedFallback.isNotBlank() })
        assertTrue(all.all { it.baseDurationMs > 0 })
        assertTrue(all.any { it.category == SignatureAnimationCategory.ISLAND })
        assertTrue(all.any { it.category == SignatureAnimationCategory.TRANSFER })
        assertTrue(all.any { it.category == SignatureAnimationCategory.SECURITY })
        assertTrue(all.any { it.category == SignatureAnimationCategory.CONTINUITY })
    }

    @Test
    fun motionPolicy_resolvesFullConservedAndReducedTiers() {
        assertEquals(MotionTier.FULL, MotionPolicy.resolveTier(reducedMotion = false, effectsDowngraded = false))
        assertEquals(MotionTier.THERMAL_CONSERVED, MotionPolicy.resolveTier(reducedMotion = false, effectsDowngraded = true))
        assertEquals(MotionTier.REDUCED, MotionPolicy.resolveTier(reducedMotion = true, effectsDowngraded = false))
        assertEquals(MotionTier.REDUCED, MotionPolicy.resolveTier(reducedMotion = true, effectsDowngraded = true))

        assertTrue(MotionPolicy.allowsContinuousPulse(MotionTier.FULL))
        assertFalse(MotionPolicy.allowsContinuousPulse(MotionTier.THERMAL_CONSERVED))
        assertFalse(MotionPolicy.allowsContinuousPulse(MotionTier.REDUCED))

        assertEquals(280, MotionPolicy.effectiveDurationMs(280, MotionTier.FULL))
        assertEquals(140, MotionPolicy.effectiveDurationMs(280, MotionTier.THERMAL_CONSERVED))
        assertEquals(180, MotionPolicy.effectiveDurationMs(1200, MotionTier.THERMAL_CONSERVED))
        assertEquals(0, MotionPolicy.effectiveDurationMs(280, MotionTier.REDUCED))
    }

    @Test
    fun registry_resolveDurationMatchesActiveTier() {
        assertEquals(2400, SignatureAnimationRegistry.resolveDuration("radar_sweep", MotionTier.FULL))
        assertEquals(180, SignatureAnimationRegistry.resolveDuration("radar_sweep", MotionTier.THERMAL_CONSERVED))
        assertEquals(0, SignatureAnimationRegistry.resolveDuration("radar_sweep", MotionTier.REDUCED))
        assertEquals(0, SignatureAnimationRegistry.resolveDuration("missing_id", MotionTier.FULL))
    }
}
