package com.example.core.motion

import com.example.core.tapconnect.TapConnectPhase
import com.example.core.tapconnect.TapConnectSessionState
import com.example.core.telemetry.ConnectionStatus
import com.example.core.telemetry.TransferTelemetry

enum class MotionProfile(val label: String, val speedMultiplier: Float) {
    LOW("Low", 0.5f),
    BALANCED("Balanced", 1.0f),
    CINEMATIC("Cinematic", 1.25f)
}

enum class InteractionStage(val stepNumber: Int, val label: String) {
    READY(1, "Ready"),
    PHYSICAL_INTERACTION(2, "Physical Interaction"),
    CONVERGENCE(3, "Device Convergence"),
    AUTHENTICATION(4, "Authentication"),
    CONNECTION(5, "Connection"),
    TRANSFER(6, "Transfer"),
    COMPLETION(7, "Completion"),
    ERROR_RETRY(0, "Retry / Error")
}

data class CoordinatedAnimationState(
    val stage: InteractionStage,
    val showPhysicalContactEffect: Boolean,
    val showAuthenticatedShield: Boolean,
    val showFlowingParticles: Boolean,
    val showVerifiedCompletion: Boolean,
    val progressFraction: Float,
    val statusCaption: String
)

/**
 * Maps real TapConnect + TransferTelemetry states strictly to the 7 coordinated stages.
 * Never fakes contact, authentication, particle flow, or verified completion.
 */
object CoordinatedAnimationEngine {

    fun deriveState(
        session: TapConnectSessionState?,
        telemetry: TransferTelemetry,
        reducedMotion: Boolean
    ): CoordinatedAnimationState {
        if (session == null) {
            return CoordinatedAnimationState(
                stage = InteractionStage.READY,
                showPhysicalContactEffect = false,
                showAuthenticatedShield = false,
                showFlowingParticles = false,
                showVerifiedCompletion = false,
                progressFraction = 0f,
                statusCaption = "Bring compatible devices together or use QR / Nearby discovery."
            )
        }

        val allowFlow = !reducedMotion &&
            session.ogSecureAuthenticated &&
            session.receiverApproved &&
            (session.phase == TapConnectPhase.TRANSFERRING || telemetry.activeStreams > 0)

        val stage = when (session.phase) {
            TapConnectPhase.READY -> InteractionStage.READY
            TapConnectPhase.PROXIMITY_DETECTED -> InteractionStage.PHYSICAL_INTERACTION
            TapConnectPhase.CONVERGING -> InteractionStage.CONVERGENCE
            TapConnectPhase.AUTHENTICATING, TapConnectPhase.AWAITING_APPROVAL -> InteractionStage.AUTHENTICATION
            TapConnectPhase.TRANSFERRING -> {
                if (telemetry.connectionStatus == ConnectionStatus.NEGOTIATING) {
                    InteractionStage.CONNECTION
                } else {
                    InteractionStage.TRANSFER
                }
            }
            TapConnectPhase.VERIFYING -> InteractionStage.TRANSFER
            TapConnectPhase.COMPLETED -> if (session.integrityVerified) {
                InteractionStage.COMPLETION
            } else {
                InteractionStage.ERROR_RETRY
            }
            TapConnectPhase.FAILED, TapConnectPhase.CANCELLED -> InteractionStage.ERROR_RETRY
        }

        return CoordinatedAnimationState(
            stage = stage,
            showPhysicalContactEffect = session.physicalContactConfirmed,
            showAuthenticatedShield = session.ogSecureAuthenticated,
            showFlowingParticles = allowFlow,
            showVerifiedCompletion = session.integrityVerified && session.phase == TapConnectPhase.COMPLETED,
            progressFraction = if (telemetry.totalBytes > 0L) telemetry.progressFraction else 0f,
            statusCaption = session.statusMessage
        )
    }
}

data class OgMotionPrimitive(
    val id: String,
    val name: String,
    val baseDurationMs: Int
)

/**
 * Shared OG Motion System library covering all 17 physical/UI interaction primitives.
 */
object OgMotionCatalog {
    val primitives: List<OgMotionPrimitive> = listOf(
        OgMotionPrimitive("device_convergence", "Device Convergence", 420),
        OgMotionPrimitive("nfc_detection", "NFC Detection Pulse", 320),
        OgMotionPrimitive("connection_bridge", "Device-to-Device Bridge", 380),
        OgMotionPrimitive("magnetic_snapping", "Magnetic Snapping", 200),
        OgMotionPrimitive("floating_preview", "Floating File Previews", 240),
        OgMotionPrimitive("drag_trails", "Drag Trails", 180),
        OgMotionPrimitive("particle_streams", "Particle Streams", 900),
        OgMotionPrimitive("progress_rings", "Transfer Progress Rings", 280),
        OgMotionPrimitive("liquid_morph_nav", "Liquid Morphing Navigation", 260),
        OgMotionPrimitive("island_expand", "Island Expansion & Collapse", 280),
        OgMotionPrimitive("receiving_anim", "Receiving Animation", 340),
        OgMotionPrimitive("completion_anim", "Completion Transition", 360),
        OgMotionPrimitive("error_retry", "Error & Retry Transition", 240),
        OgMotionPrimitive("page_transition", "Page Transitions", 220),
        OgMotionPrimitive("card_interaction", "Card Interactions", 160),
        OgMotionPrimitive("button_feedback", "Button Feedback", 120),
        OgMotionPrimitive("theme_transition", "Theme Transitions", 300)
    )

    fun durationFor(
        baseMs: Int,
        profile: MotionProfile,
        reducedMotion: Boolean,
        effectsDowngraded: Boolean
    ): Int {
        if (reducedMotion) return 0
        val scaled = (baseMs * profile.speedMultiplier).toInt()
        return if (effectsDowngraded) (scaled / 2).coerceAtMost(180) else scaled.coerceAtLeast(0)
    }
}
