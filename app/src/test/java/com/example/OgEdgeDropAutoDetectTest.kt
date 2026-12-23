package com.example

import com.example.core.edgedrop.EdgeDropAutoDetector
import com.example.core.edgedrop.EdgeDropDirection
import com.example.core.edgedrop.EdgeDropMethod
import com.example.core.edgedrop.EdgeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OgEdgeDropAutoDetectTest {

    @Test
    fun detect_centerToRightFling_returnsRightEdgeFlingPhoneToComputer() {
        val result = EdgeDropAutoDetector.detect(
            startNormX = 0.50f,
            startNormY = 0.50f,
            endNormX = 0.92f,
            endNormY = 0.48f
        )
        assertEquals(EdgeZone.RIGHT, result.zone)
        assertEquals(EdgeDropMethod.EDGE_FLING, result.method)
        assertEquals(EdgeDropDirection.PHONE_TO_COMPUTER, result.direction)
        assertTrue(result.summary.contains("Right edge"))
    }

    @Test
    fun detect_centerToLeftFling_returnsLeftEdgeFlingPhoneToComputer() {
        val result = EdgeDropAutoDetector.detect(
            startNormX = 0.50f,
            startNormY = 0.50f,
            endNormX = 0.08f,
            endNormY = 0.52f
        )
        assertEquals(EdgeZone.LEFT, result.zone)
        assertEquals(EdgeDropMethod.EDGE_FLING, result.method)
        assertEquals(EdgeDropDirection.PHONE_TO_COMPUTER, result.direction)
    }

    @Test
    fun detect_centerToTopFling_returnsTopEdgeFling() {
        val result = EdgeDropAutoDetector.detect(
            startNormX = 0.50f,
            startNormY = 0.50f,
            endNormX = 0.52f,
            endNormY = 0.10f
        )
        assertEquals(EdgeZone.TOP, result.zone)
        assertEquals(EdgeDropMethod.EDGE_FLING, result.method)
        assertEquals(EdgeDropDirection.PHONE_TO_COMPUTER, result.direction)
    }

    @Test
    fun detect_centerToBottomFling_returnsBottomEdgeFling() {
        val result = EdgeDropAutoDetector.detect(
            startNormX = 0.50f,
            startNormY = 0.50f,
            endNormX = 0.49f,
            endNormY = 0.90f
        )
        assertEquals(EdgeZone.BOTTOM, result.zone)
        assertEquals(EdgeDropMethod.EDGE_FLING, result.method)
        assertEquals(EdgeDropDirection.PHONE_TO_COMPUTER, result.direction)
    }

    @Test
    fun detect_bottomCenterCalmDrop_returnsFloatingDock() {
        val result = EdgeDropAutoDetector.detect(
            startNormX = 0.50f,
            startNormY = 0.65f,
            endNormX = 0.50f,
            endNormY = 0.78f
        )
        assertEquals(EdgeZone.FLOATING_DOCK, result.zone)
        assertEquals(EdgeDropMethod.DOCK_DROP, result.method)
        assertEquals(EdgeDropDirection.PHONE_TO_COMPUTER, result.direction)
    }

    @Test
    fun detect_edgeToCenterPullIn_returnsComputerToPhone() {
        val result = EdgeDropAutoDetector.detect(
            startNormX = 0.05f,
            startNormY = 0.50f,
            endNormX = 0.50f,
            endNormY = 0.50f
        )
        assertEquals(EdgeZone.LEFT, result.zone)
        assertEquals(EdgeDropMethod.EDGE_RELEASE, result.method)
        assertEquals(EdgeDropDirection.COMPUTER_TO_PHONE, result.direction)
        assertTrue(result.summary.contains("Pull-In"))
    }

    @Test
    fun detect_shortEdgeRelease_returnsNearestEdgeRelease() {
        val result = EdgeDropAutoDetector.detect(
            startNormX = 0.85f,
            startNormY = 0.50f,
            endNormX = 0.95f,
            endNormY = 0.50f
        )
        assertEquals(EdgeZone.RIGHT, result.zone)
        assertEquals(EdgeDropMethod.EDGE_RELEASE, result.method)
        assertEquals(EdgeDropDirection.PHONE_TO_COMPUTER, result.direction)
    }

    @Test
    fun detect_openWorkspaceDrag_returnsDesktopWorkspace() {
        val result = EdgeDropAutoDetector.detect(
            startNormX = 0.40f,
            startNormY = 0.40f,
            endNormX = 0.52f,
            endNormY = 0.45f
        )
        assertEquals(EdgeZone.DESKTOP_WORKSPACE, result.zone)
        assertEquals(EdgeDropMethod.WORKSPACE_DROP, result.method)
        assertEquals(EdgeDropDirection.PHONE_TO_COMPUTER, result.direction)
    }

    @Test
    fun detect_tinyCenterTap_returnsCenterCancel() {
        val result = EdgeDropAutoDetector.detect(
            startNormX = 0.50f,
            startNormY = 0.50f,
            endNormX = 0.52f,
            endNormY = 0.51f
        )
        assertNull(result.zone)
        assertEquals(EdgeDropMethod.CENTER_CANCEL, result.method)
    }
}
