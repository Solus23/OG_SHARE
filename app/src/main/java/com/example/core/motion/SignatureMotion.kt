package com.example.core.motion

enum class MotionTier(val label: String) {
    FULL("FULL MOTION"),
    THERMAL_CONSERVED("CONSERVED"),
    REDUCED("REDUCED")
}

enum class SignatureAnimationCategory(val label: String) {
    DISCOVERY("Discovery"),
    ISLAND("Islands"),
    SHARING("Sharing"),
    TRANSFER("Transfer"),
    SECURITY("Security"),
    CONTINUITY("Continuity")
}

data class SignatureAnimationSpec(
    val id: String,
    val name: String,
    val triggerState: String,
    val category: SignatureAnimationCategory,
    val baseDurationMs: Int,
    val reducedFallback: String
)

object MotionPolicy {
    fun resolveTier(reducedMotion: Boolean, effectsDowngraded: Boolean): MotionTier = when {
        reducedMotion -> MotionTier.REDUCED
        effectsDowngraded -> MotionTier.THERMAL_CONSERVED
        else -> MotionTier.FULL
    }

    fun effectiveDurationMs(baseMs: Int, tier: MotionTier): Int {
        val safeBase = baseMs.coerceAtLeast(0)
        return when (tier) {
            MotionTier.FULL -> safeBase
            MotionTier.THERMAL_CONSERVED -> (safeBase / 2).coerceAtMost(180)
            MotionTier.REDUCED -> 0
        }
    }

    fun allowsContinuousPulse(tier: MotionTier): Boolean = tier == MotionTier.FULL
}

/**
 * Registry of all 14 state-driven signature animations for OG Share's Three Islands
 * and transfer/security lifecycle.
 */
object SignatureAnimationRegistry {
    val all: List<SignatureAnimationSpec> = listOf(
        SignatureAnimationSpec(
            id = "radar_sweep",
            name = "Radar Sweep Arc",
            triggerState = "Scanning for nearby peers",
            category = SignatureAnimationCategory.DISCOVERY,
            baseDurationMs = 2400,
            reducedFallback = "Static concentric rings"
        ),
        SignatureAnimationSpec(
            id = "peer_blip_lock",
            name = "Peer Blip Lock-In",
            triggerState = "New real peer discovered",
            category = SignatureAnimationCategory.DISCOVERY,
            baseDurationMs = 260,
            reducedFallback = "Instant badge appear"
        ),
        SignatureAnimationSpec(
            id = "island_pulse_halo",
            name = "Island Active Halo",
            triggerState = "Island enters active state",
            category = SignatureAnimationCategory.ISLAND,
            baseDurationMs = 1200,
            reducedFallback = "Solid accent border"
        ),
        SignatureAnimationSpec(
            id = "island_expand_spring",
            name = "Island Expand / Collapse",
            triggerState = "User taps any of the 3 Islands",
            category = SignatureAnimationCategory.ISLAND,
            baseDurationMs = 280,
            reducedFallback = "Instant height toggle"
        ),
        SignatureAnimationSpec(
            id = "qr_shutter_reveal",
            name = "QR Turbo Matrix Reveal",
            triggerState = "Pairing or Web Receiver QR opened",
            category = SignatureAnimationCategory.SHARING,
            baseDurationMs = 220,
            reducedFallback = "Immediate QR display"
        ),
        SignatureAnimationSpec(
            id = "handshake_sas_verify",
            name = "Handshake SAS Lock",
            triggerState = "ECDSA handshake & 6-digit SAS match",
            category = SignatureAnimationCategory.SECURITY,
            baseDurationMs = 300,
            reducedFallback = "Static verified shield"
        ),
        SignatureAnimationSpec(
            id = "offer_ring_bloom",
            name = "Incoming Offer Ring",
            triggerState = "Incoming share approval prompt",
            category = SignatureAnimationCategory.SHARING,
            baseDurationMs = 360,
            reducedFallback = "Static approval dialog"
        ),
        SignatureAnimationSpec(
            id = "edgedrop_magnetic_edge",
            name = "EdgeDrop Edge Glow",
            triggerState = "Zone selected or handoff armed",
            category = SignatureAnimationCategory.SHARING,
            baseDurationMs = 260,
            reducedFallback = "Solid active edge line"
        ),
        SignatureAnimationSpec(
            id = "hypersplit_slice_cascade",
            name = "HyperSplit Slice Cascade",
            triggerState = "File chunk manifest planned",
            category = SignatureAnimationCategory.TRANSFER,
            baseDurationMs = 320,
            reducedFallback = "Static chunk count chip"
        ),
        SignatureAnimationSpec(
            id = "hyperflow_stream_bar",
            name = "HyperFlow Stream Cadence",
            triggerState = "Parallel streams transferring",
            category = SignatureAnimationCategory.TRANSFER,
            baseDurationMs = 900,
            reducedFallback = "Stepped linear progress"
        ),
        SignatureAnimationSpec(
            id = "hyperresume_reconnect",
            name = "HyperResume Reconnect Snap",
            triggerState = "Resumed from saved chunk bitmap",
            category = SignatureAnimationCategory.TRANSFER,
            baseDurationMs = 240,
            reducedFallback = "Instant resume status"
        ),
        SignatureAnimationSpec(
            id = "hypermerge_reassemble",
            name = "HyperMerge Reassembly",
            triggerState = "Parts merging into target file",
            category = SignatureAnimationCategory.TRANSFER,
            baseDurationMs = 340,
            reducedFallback = "Static merge progress"
        ),
        SignatureAnimationSpec(
            id = "hyperverify_digest_check",
            name = "HyperVerify Digest Seal",
            triggerState = "SHA-256 verification succeeded",
            category = SignatureAnimationCategory.SECURITY,
            baseDurationMs = 280,
            reducedFallback = "Solid check badge"
        ),
        SignatureAnimationSpec(
            id = "continuity_handoff_slide",
            name = "Continuity Handoff Slide",
            triggerState = "Clipboard or media pointer staged",
            category = SignatureAnimationCategory.CONTINUITY,
            baseDurationMs = 220,
            reducedFallback = "Instant staged card"
        )
    )

    fun resolveDuration(specId: String, tier: MotionTier): Int {
        val spec = all.firstOrNull { it.id == specId } ?: return 0
        return MotionPolicy.effectiveDurationMs(spec.baseDurationMs, tier)
    }
}
