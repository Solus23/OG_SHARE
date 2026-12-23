package com.example

import com.example.core.edgedrop.EdgeDropCatalog
import com.example.core.edgedrop.EdgeDropCoordinator
import com.example.core.edgedrop.EdgeDropPhase
import com.example.core.edgedrop.EdgeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OgM9EdgeDropTest {

    @Test
    fun coordinator_runsFullEdgeDropLifecycleAndThresholdSnapBack() {
        val coord = EdgeDropCoordinator()
        val armed = coord.armSession(
            targetDesktopId = "desk-1",
            targetDesktopName = "Studio PC",
            targetPlatform = "windows",
            edgeZone = EdgeZone.RIGHT,
            rawFileNames = listOf("../../notes/demo.pdf"),
            totalSizeBytes = 2048L,
            nowMs = 1_000L
        )
        assertEquals(EdgeDropPhase.ARMED, armed.phase)
        assertEquals(listOf("demo.pdf"), armed.fileNames)

        val dragging = coord.beginEdgeDrag(armed.sessionId, nowMs = 2_000L)!!
        assertEquals(EdgeDropPhase.DRAGGING_TO_EDGE, dragging.phase)

        // Released short of threshold -> snaps back to ARMED
        val snapBack = coord.releaseAtEdge(armed.sessionId, normalizedProgress = 0.4f, nowMs = 3_000L)!!
        assertEquals(EdgeDropPhase.ARMED, snapBack.phase)

        // Released past threshold -> requests handoff
        val handoff = coord.releaseAtEdge(armed.sessionId, normalizedProgress = 0.9f, nowMs = 4_000L)!!
        assertEquals(EdgeDropPhase.HANDOFF_REQUESTED, handoff.phase)

        val json = coord.encodeFramePayload(handoff, nowMs = 4_000L)
        assertTrue(json.contains("HANDOFF_REQUESTED"))
        assertTrue(json.contains("RIGHT"))

        val arrived = coord.confirmDesktopArrival(armed.sessionId, nowMs = 5_000L)!!
        assertEquals(EdgeDropPhase.ARRIVED_DESKTOP, arrived.phase)
    }

    @Test
    fun coordinator_rejectsRevokedExpiresAndCancelsCleanly() {
        val coord = EdgeDropCoordinator()
        val revoked = coord.armSession(
            targetDesktopId = "desk-bad",
            targetDesktopName = "Revoked Mac",
            targetPlatform = "macos",
            edgeZone = EdgeZone.TOP,
            rawFileNames = listOf("a.jpg"),
            totalSizeBytes = 512L,
            isTargetRevoked = true,
            nowMs = 1_000L
        )
        assertEquals(EdgeDropPhase.REJECTED, revoked.phase)

        val expiring = coord.armSession(
            targetDesktopId = "desk-2",
            targetDesktopName = "Linux Box",
            targetPlatform = "linux",
            edgeZone = EdgeZone.LEFT,
            rawFileNames = listOf("b.txt"),
            totalSizeBytes = 100L,
            nowMs = 1_000L
        )
        val expired = coord.expireIfNeeded(expiring.sessionId, nowMs = 999_000L)!!
        assertEquals(EdgeDropPhase.EXPIRED, expired.phase)

        val active = coord.armSession(
            targetDesktopId = "desk-3",
            targetDesktopName = "Work Laptop",
            targetPlatform = "windows",
            edgeZone = EdgeZone.BOTTOM,
            rawFileNames = listOf("c.zip"),
            totalSizeBytes = 8192L,
            nowMs = 1_000L
        )
        assertEquals(EdgeDropPhase.CANCELLED, coord.cancelSession(active.sessionId)?.phase)
    }

    @Test
    fun platformCapabilities_listsHonestConstraintsForAllPlatforms() {
        val names = EdgeDropCatalog.platformCapabilities.map { it.platform }
        assertTrue(names.any { it.contains("Android") })
        assertTrue(names.any { it.contains("Windows") })
        assertTrue(names.any { it.contains("macOS") })
        assertTrue(names.any { it.contains("Linux") })
    }
}
