package com.example

import com.example.core.ecosystem.CloudRelayDeploymentPolicy
import com.example.core.edgedrop.EdgeDropCatalog
import com.example.core.edition.EditionId
import com.example.core.edition.OgEditionRegistry
import com.example.core.transport.SignalingEndpointValidator
import com.example.ui.screens.OnlineModeUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OgAuditAndOnlineUiTest {

    @Test
    fun onlineModeDefaults_stayHonestlyOffline() {
        val state = OnlineModeUiState()
        assertFalse(state.onlineModeEnabled)
        assertFalse(state.connectionNote.contains("connected!", ignoreCase = true))
        assertTrue(state.connectionNote.contains("No online server connected", ignoreCase = true))
    }

    @Test
    fun onlineEndpoints_enforceWssAndRejectVercelOrInsecure() {
        assertTrue(SignalingEndpointValidator.validateRemoteSignalingUrl("wss://signal.ogshare.example/osp").isSuccess)
        assertTrue(SignalingEndpointValidator.validateRemoteSignalingUrl("ws://signal.ogshare.example/osp").isFailure)
        assertTrue(SignalingEndpointValidator.validateRemoteSignalingUrl("wss://my-app.vercel.app/ws").isFailure)
        assertTrue(CloudRelayDeploymentPolicy.validateCustomRelayUrl("wss://relay.ogshare.example/osp").isSuccess)
        assertTrue(CloudRelayDeploymentPolicy.validateCustomRelayUrl("https://relay.ogshare.example/osp").isFailure)
    }

    @Test
    fun edgeDropCatalog_usesUpdatedExternalCiStatus() {
        val desktopStatuses = EdgeDropCatalog.platformCapabilities
            .filter { it.platform != "Android (Sender)" }
            .map { it.receiverStatus }
        assertTrue(desktopStatuses.isNotEmpty())
        assertTrue(desktopStatuses.all { it == "EXTERNAL CI" })
    }

    @Test
    fun editionRegistry_performanceStatusUpdatedFromM2() {
        val perf = OgEditionRegistry.findById(EditionId.ANDROID_PERFORMANCE)
        assertFalse(perf.releaseStatus.contains("M2 core active"))
        assertEquals("OG Share Performance", perf.displayName)
        assertTrue(perf.releaseStatus.contains("Android Core v1.0.0"))
    }
}
