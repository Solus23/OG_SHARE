package com.example.core.edgedrop

import com.example.core.protocol.OspProtocol
import com.squareup.moshi.JsonClass
import java.util.UUID

enum class EdgeZone(val label: String) {
    LEFT("Left"),
    TOP("Top"),
    RIGHT("Right"),
    BOTTOM("Bottom"),
    FLOATING_DOCK("Dock"),
    DESKTOP_WORKSPACE("Desktop")
}

enum class EdgeDropDirection(val label: String) {
    PHONE_TO_COMPUTER("Phone → PC"),
    COMPUTER_TO_PHONE("PC → Phone")
}

enum class EdgeDropPhase(val label: String) {
    IDLE("Idle"),
    ARMED("Armed"),
    DRAGGING_TO_EDGE("Dragging"),
    HANDOFF_REQUESTED("Handoff Sent"),
    ARRIVED_DESKTOP("Arrived"),
    CANCELLED("Cancelled"),
    EXPIRED("Expired"),
    REJECTED("Rejected")
}

data class DesktopEdgeDropCapability(
    val platform: String,
    val receiverStatus: String,
    val honestConstraint: String
)

data class EdgeDropSessionState(
    val sessionId: String = UUID.randomUUID().toString(),
    val targetDesktopId: String,
    val targetDesktopName: String,
    val targetPlatform: String,
    val edgeZone: EdgeZone,
    val fileNames: List<String>,
    val totalSizeBytes: Long,
    val phase: EdgeDropPhase,
    val statusNote: String,
    val direction: EdgeDropDirection = EdgeDropDirection.PHONE_TO_COMPUTER,
    val createdAtMs: Long = System.currentTimeMillis(),
    val expiresAtMs: Long = createdAtMs + DEFAULT_SESSION_TTL_MS
) {
    fun isExpired(nowMs: Long = System.currentTimeMillis()): Boolean = nowMs > expiresAtMs

    companion object {
        const val DEFAULT_SESSION_TTL_MS = 60_000L
    }
}

enum class EdgeDropMethod(val label: String) {
    EDGE_FLING("Edge Fling"),
    EDGE_RELEASE("Edge Release"),
    DOCK_DROP("Dock Drop"),
    WORKSPACE_DROP("Workspace Drop"),
    CENTER_CANCEL("No Drop (Centered)")
}

data class EdgeDropDetectionResult(
    val zone: EdgeZone?,
    val direction: EdgeDropDirection,
    val method: EdgeDropMethod,
    val summary: String
)

/**
 * Pure, deterministic EdgeDrop auto-detector inspecting normalized drag start/end
 * positions (0f..1f) and drag delta to determine HOW and WHERE an item was dropped.
 */
object EdgeDropAutoDetector {
    private const val EDGE_BAND = 0.22f
    private const val MIN_FLING_DELTA = 0.18f
    private const val MIN_INTENTIONAL_DELTA = 0.08f

    fun detect(
        startNormX: Float,
        startNormY: Float,
        endNormX: Float,
        endNormY: Float
    ): EdgeDropDetectionResult {
        val sx = startNormX.coerceIn(0f, 1f)
        val sy = startNormY.coerceIn(0f, 1f)
        val ex = endNormX.coerceIn(0f, 1f)
        val ey = endNormY.coerceIn(0f, 1f)
        val dx = ex - sx
        val dy = ey - sy
        val absDx = kotlin.math.abs(dx)
        val absDy = kotlin.math.abs(dy)
        val distance = kotlin.math.hypot(dx.toDouble(), dy.toDouble()).toFloat()

        val startedAtEdge = sx <= EDGE_BAND || sx >= 1f - EDGE_BAND || sy <= EDGE_BAND || sy >= 1f - EDGE_BAND
        val endedNearCenter = ex in 0.28f..0.72f && ey in 0.28f..0.72f

        val direction = if (startedAtEdge && endedNearCenter && distance >= MIN_INTENTIONAL_DELTA) {
            EdgeDropDirection.COMPUTER_TO_PHONE
        } else {
            EdgeDropDirection.PHONE_TO_COMPUTER
        }

        if (distance < MIN_INTENTIONAL_DELTA && !isOnEdge(ex, ey)) {
            return EdgeDropDetectionResult(
                zone = null,
                direction = direction,
                method = EdgeDropMethod.CENTER_CANCEL,
                summary = "Released near center — drag toward any edge, dock, or workspace to auto-detect."
            )
        }

        // Priority 1: Strong directional fling toward an edge
        if (distance >= MIN_FLING_DELTA && direction == EdgeDropDirection.PHONE_TO_COMPUTER) {
            val flingZone = if (absDx >= absDy) {
                if (dx < 0f) EdgeZone.LEFT else EdgeZone.RIGHT
            } else {
                if (dy < 0f) EdgeZone.TOP else EdgeZone.BOTTOM
            }
            return EdgeDropDetectionResult(
                zone = flingZone,
                direction = direction,
                method = EdgeDropMethod.EDGE_FLING,
                summary = "Auto-detected: ${flingZone.label} edge · Edge Fling · ${direction.label}"
            )
        }

        // Priority 2: Started on an edge and pulled inward (PC -> Phone)
        if (direction == EdgeDropDirection.COMPUTER_TO_PHONE) {
            val originZone = nearestEdge(sx, sy)
            return EdgeDropDetectionResult(
                zone = originZone,
                direction = direction,
                method = EdgeDropMethod.EDGE_RELEASE,
                summary = "Auto-detected: From ${originZone.label} edge · Pull-In · ${direction.label}"
            )
        }

        // Priority 3: Floating dock region (bottom-center)
        if (ey >= 0.68f && ex in 0.25f..0.75f) {
            return EdgeDropDetectionResult(
                zone = EdgeZone.FLOATING_DOCK,
                direction = direction,
                method = EdgeDropMethod.DOCK_DROP,
                summary = "Auto-detected: Floating Dock · Dock Drop · ${direction.label}"
            )
        }

        // Priority 4: Released on an outer edge band
        if (isOnEdge(ex, ey)) {
            val zone = nearestEdge(ex, ey)
            return EdgeDropDetectionResult(
                zone = zone,
                direction = direction,
                method = EdgeDropMethod.EDGE_RELEASE,
                summary = "Auto-detected: ${zone.label} edge · Edge Release · ${direction.label}"
            )
        }

        // Priority 5: Open workspace drop
        return EdgeDropDetectionResult(
            zone = EdgeZone.DESKTOP_WORKSPACE,
            direction = direction,
            method = EdgeDropMethod.WORKSPACE_DROP,
            summary = "Auto-detected: Desktop Workspace · Workspace Drop · ${direction.label}"
        )
    }

    private fun isOnEdge(x: Float, y: Float): Boolean =
        x <= EDGE_BAND || x >= 1f - EDGE_BAND || y <= EDGE_BAND || y >= 1f - EDGE_BAND

    private fun nearestEdge(x: Float, y: Float): EdgeZone {
        val distLeft = x
        val distRight = 1f - x
        val distTop = y
        val distBottom = 1f - y
        val minDist = minOf(distLeft, distRight, distTop, distBottom)
        return when (minDist) {
            distLeft -> EdgeZone.LEFT
            distRight -> EdgeZone.RIGHT
            distTop -> EdgeZone.TOP
            else -> EdgeZone.BOTTOM
        }
    }
}

@JsonClass(generateAdapter = true)
data class OspEdgeDropFramePayload(
    val sessionId: String,
    val edgeZone: String,
    val phase: String,
    val fileNames: List<String>,
    val totalSizeBytes: Long,
    val timestampMs: Long,
    val direction: String = EdgeDropDirection.PHONE_TO_COMPUTER.name
)

object EdgeDropCatalog {
    val platformCapabilities: List<DesktopEdgeDropCapability> = listOf(
        DesktopEdgeDropCapability(
            platform = "Android (Sender)",
            receiverStatus = "CORE READY",
            honestConstraint = "Software-coordinated drag zone; no fake system cursor warping"
        ),
        DesktopEdgeDropCapability(
            platform = "Windows",
            receiverStatus = "EXTERNAL CI",
            honestConstraint = "Edge drop target overlay ships with Windows helper app"
        ),
        DesktopEdgeDropCapability(
            platform = "macOS",
            receiverStatus = "EXTERNAL CI",
            honestConstraint = "Sandboxed drag receiver requires native macOS DMG app"
        ),
        DesktopEdgeDropCapability(
            platform = "Linux",
            receiverStatus = "EXTERNAL CI",
            honestConstraint = "Wayland/X11 edge overlay constraints vary by compositor"
        )
    )
}

/**
 * Software-coordinated cross-device EdgeDrop drag-session state machine.
 * Never fabricates desktop receivers or system-level OS cursor handoff.
 */
class EdgeDropCoordinator {
    private val sessions = LinkedHashMap<String, EdgeDropSessionState>()

    fun armSession(
        targetDesktopId: String,
        targetDesktopName: String,
        targetPlatform: String,
        edgeZone: EdgeZone,
        rawFileNames: List<String>,
        totalSizeBytes: Long,
        isTargetRevoked: Boolean = false,
        direction: EdgeDropDirection = EdgeDropDirection.PHONE_TO_COMPUTER,
        nowMs: Long = System.currentTimeMillis()
    ): EdgeDropSessionState {
        require(targetDesktopId.isNotBlank()) { "targetDesktopId cannot be blank" }
        require(totalSizeBytes >= 0L) { "totalSizeBytes must be >= 0" }
        val sanitizedFiles = rawFileNames
            .map { OspProtocol.sanitizeFileName(it) }
            .ifEmpty { listOf("shared_file.bin") }

        val state = if (isTargetRevoked) {
            EdgeDropSessionState(
                targetDesktopId = targetDesktopId,
                targetDesktopName = targetDesktopName,
                targetPlatform = targetPlatform,
                edgeZone = edgeZone,
                fileNames = sanitizedFiles,
                totalSizeBytes = totalSizeBytes,
                phase = EdgeDropPhase.REJECTED,
                statusNote = "Target desktop trust is revoked",
                direction = direction,
                createdAtMs = nowMs
            )
        } else {
            EdgeDropSessionState(
                targetDesktopId = targetDesktopId,
                targetDesktopName = targetDesktopName,
                targetPlatform = targetPlatform,
                edgeZone = edgeZone,
                fileNames = sanitizedFiles,
                totalSizeBytes = totalSizeBytes,
                phase = EdgeDropPhase.ARMED,
                statusNote = "${direction.label}: drag toward ${edgeZone.label} zone to request handoff",
                direction = direction,
                createdAtMs = nowMs
            )
        }
        sessions[state.sessionId] = state
        return state
    }

    fun beginEdgeDrag(sessionId: String, nowMs: Long = System.currentTimeMillis()): EdgeDropSessionState? {
        val current = sessions[sessionId] ?: return null
        if (current.isExpired(nowMs)) return expire(current)
        if (current.phase != EdgeDropPhase.ARMED) return current
        val next = current.copy(
            phase = EdgeDropPhase.DRAGGING_TO_EDGE,
            statusNote = "Moving toward ${current.edgeZone.label} screen edge…"
        )
        sessions[sessionId] = next
        return next
    }

    fun releaseAtEdge(
        sessionId: String,
        normalizedProgress: Float,
        nowMs: Long = System.currentTimeMillis()
    ): EdgeDropSessionState? {
        val current = sessions[sessionId] ?: return null
        if (current.isExpired(nowMs)) return expire(current)
        if (current.phase != EdgeDropPhase.DRAGGING_TO_EDGE && current.phase != EdgeDropPhase.ARMED) {
            return current
        }
        val next = if (normalizedProgress >= EDGE_RELEASE_THRESHOLD) {
            current.copy(
                phase = EdgeDropPhase.HANDOFF_REQUESTED,
                statusNote = "Coordinated handoff requested for ${current.targetDesktopName}"
            )
        } else {
            current.copy(
                phase = EdgeDropPhase.ARMED,
                statusNote = "Released before ${current.edgeZone.label} edge threshold; returned to armed state"
            )
        }
        sessions[sessionId] = next
        return next
    }

    fun confirmDesktopArrival(sessionId: String, nowMs: Long = System.currentTimeMillis()): EdgeDropSessionState? {
        val current = sessions[sessionId] ?: return null
        if (current.isExpired(nowMs)) return expire(current)
        if (current.phase != EdgeDropPhase.HANDOFF_REQUESTED) return current
        val next = current.copy(
            phase = EdgeDropPhase.ARRIVED_DESKTOP,
            statusNote = "Arrival confirmed by ${current.targetDesktopName}"
        )
        sessions[sessionId] = next
        return next
    }

    fun cancelSession(sessionId: String): EdgeDropSessionState? {
        val current = sessions[sessionId] ?: return null
        val next = current.copy(
            phase = EdgeDropPhase.CANCELLED,
            statusNote = "EdgeDrop session cancelled"
        )
        sessions[sessionId] = next
        return next
    }

    fun expireIfNeeded(sessionId: String, nowMs: Long = System.currentTimeMillis()): EdgeDropSessionState? {
        val current = sessions[sessionId] ?: return null
        return if (current.isExpired(nowMs) && current.phase !in setOf(EdgeDropPhase.ARRIVED_DESKTOP, EdgeDropPhase.CANCELLED)) {
            expire(current)
        } else {
            current
        }
    }

    fun encodeFramePayload(state: EdgeDropSessionState, nowMs: Long = System.currentTimeMillis()): String {
        val payload = OspEdgeDropFramePayload(
            sessionId = state.sessionId,
            edgeZone = state.edgeZone.name,
            phase = state.phase.name,
            fileNames = state.fileNames,
            totalSizeBytes = state.totalSizeBytes,
            timestampMs = nowMs,
            direction = state.direction.name
        )
        return OspProtocol.moshi.adapter(OspEdgeDropFramePayload::class.java).toJson(payload)
    }

    private fun expire(current: EdgeDropSessionState): EdgeDropSessionState {
        val next = current.copy(
            phase = EdgeDropPhase.EXPIRED,
            statusNote = "EdgeDrop session expired"
        )
        sessions[current.sessionId] = next
        return next
    }

    companion object {
        const val EDGE_RELEASE_THRESHOLD = 0.75f
    }
}
