package com.example.core.gravity

enum class GravityPhase(val label: String) {
    IDLE("Idle"),
    LIFTED("Lifted"),
    MAGNETIC_HOVER("Snapped to Destination"),
    RELEASE_CONFIRMED("Offer Dispatched"),
    CANCELLED("Cancelled")
}

data class GravityTarget(
    val deviceId: String,
    val displayName: String,
    val platform: String,
    val isTrusted: Boolean
)

data class GravitySessionState(
    val phase: GravityPhase = GravityPhase.IDLE,
    val selectedItemNames: List<String> = emptyList(),
    val totalSizeBytes: Long = 0L,
    val hoveredTarget: GravityTarget? = null,
    val statusNote: String = "Long-press and drag toward a real nearby device."
)

/**
 * Pure-Kotlin state machine for OG Gravity magnetic drag-to-share.
 * Never fabricates nearby targets; cancelling always restores idle state cleanly.
 */
class OgGravityCoordinator {
    var state: GravitySessionState = GravitySessionState()
        private set

    fun liftItems(itemNames: List<String>, totalSizeBytes: Long): Result<GravitySessionState> {
        if (itemNames.isEmpty()) {
            return Result.failure(IllegalArgumentException("Select at least one item to lift"))
        }
        state = GravitySessionState(
            phase = GravityPhase.LIFTED,
            selectedItemNames = itemNames,
            totalSizeBytes = totalSizeBytes.coerceAtLeast(0L),
            hoveredTarget = null,
            statusNote = "Lifted ${itemNames.size} item(s). Move toward a nearby device."
        )
        return Result.success(state)
    }

    fun updateProximity(target: GravityTarget?, normalizedDistance: Float): GravitySessionState {
        if (state.phase != GravityPhase.LIFTED && state.phase != GravityPhase.MAGNETIC_HOVER) {
            return state
        }
        val snapped = target != null && normalizedDistance <= SNAP_THRESHOLD
        state = if (snapped) {
            state.copy(
                phase = GravityPhase.MAGNETIC_HOVER,
                hoveredTarget = target,
                statusNote = "Release to prepare OG Secure offer for ${target.displayName}."
            )
        } else {
            state.copy(
                phase = GravityPhase.LIFTED,
                hoveredTarget = null,
                statusNote = "Drag closer to a nearby destination or release to cancel."
            )
        }
        return state
    }

    fun release(): Result<GravityTarget?> {
        return when (state.phase) {
            GravityPhase.MAGNETIC_HOVER -> {
                val dest = state.hoveredTarget
                if (dest == null) {
                    cancel()
                    Result.success(null)
                } else {
                    state = state.copy(
                        phase = GravityPhase.RELEASE_CONFIRMED,
                        statusNote = "Prepared OG Secure offer for ${dest.displayName} (approval required)."
                    )
                    Result.success(dest)
                }
            }
            GravityPhase.LIFTED -> {
                cancel()
                Result.success(null)
            }
            else -> Result.success(null)
        }
    }

    fun cancel(): GravitySessionState {
        state = GravitySessionState(
            phase = GravityPhase.CANCELLED,
            selectedItemNames = emptyList(),
            totalSizeBytes = 0L,
            hoveredTarget = null,
            statusNote = "Drag cancelled — items restored."
        )
        return state
    }

    companion object {
        const val SNAP_THRESHOLD = 0.35f
    }
}
