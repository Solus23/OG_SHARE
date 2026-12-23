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
