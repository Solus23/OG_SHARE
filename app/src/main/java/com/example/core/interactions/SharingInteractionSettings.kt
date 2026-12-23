package com.example.core.interactions

import com.example.core.motion.MotionProfile
import com.example.core.tapconnect.ConnectionMethod

/**
 * User-configurable settings for Section 11: Sharing Interactions.
 * Receiver approval & OG Secure cannot be bypassed silently.
 */
data class SharingInteractionSettings(
    val tapConnectEnabled: Boolean = true,
    val nfcPairingEnabled: Boolean = true,
    val edgeDropEnabled: Boolean = true,
    val ogGravityEnabled: Boolean = true,
    val preferredMethod: ConnectionMethod? = null,
    val brandAwareAnimations: Boolean = true,
    val connectionSoundEnabled: Boolean = false,
    val hapticFeedbackEnabled: Boolean = true,
    val motionProfile: MotionProfile = MotionProfile.BALANCED,
    val autoAcceptTrustedOnly: Boolean = false
)
