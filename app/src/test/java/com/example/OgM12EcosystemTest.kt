package com.example

import com.example.core.ecosystem.AutomationCatalog
import com.example.core.ecosystem.CloudRelayDeploymentPolicy
import com.example.core.ecosystem.ConflictPolicy
import com.example.core.ecosystem.FolderSyncPlanner
import com.example.core.ecosystem.RemoteAccessGate
import com.example.core.ecosystem.SmartShareMetadataItem
import com.example.core.ecosystem.SmartSharingAdvisor
import com.example.core.ecosystem.SyncActionKind
import com.example.core.ecosystem.SyncDirection
import com.example.core.ecosystem.SyncFileSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OgM12EcosystemTest {

    @Test
    fun folderSync_blocksTraversalAndPlansConflictsSafely() {
        assertTrue(FolderSyncPlanner.sanitizeRelativePath("../secret.txt").isFailure)
        assertTrue(FolderSyncPlanner.sanitizeRelativePath("/etc/passwd").isFailure)
        assertTrue(FolderSyncPlanner.sanitizeRelativePath("C:\\Windows\\win.ini").isFailure)
        assertTrue(FolderSyncPlanner.sanitizeRelativePath("docs\\sub/file.pdf").isSuccess)

        val local = listOf(
            SyncFileSnapshot("docs/same.txt", 10, 100, "aaa"),
            SyncFileSnapshot("docs/only_local.txt", 20, 100, "bbb"),
            SyncFileSnapshot("docs/conflict.txt", 30, 200, "ccc1")
        )
        val remote = listOf(
            SyncFileSnapshot("docs/same.txt", 10, 100, "aaa"),
            SyncFileSnapshot("docs/only_remote.txt", 25, 100, "ddd"),
            SyncFileSnapshot("docs/conflict.txt", 30, 150, "ccc2")
        )

        val keepBoth = FolderSyncPlanner.buildPlan(local, remote, SyncDirection.TWO_WAY, ConflictPolicy.KEEP_BOTH).getOrThrow()
        assertEquals(SyncActionKind.CONFLICT_RENAME, keepBoth.first { it.relativePath == "docs/conflict.txt" }.action)
        assertEquals(SyncActionKind.SKIP, keepBoth.first { it.relativePath == "docs/same.txt" }.action)
        assertEquals(SyncActionKind.COPY_TO_PEER, keepBoth.first { it.relativePath == "docs/only_local.txt" }.action)
        assertEquals(SyncActionKind.COPY_FROM_PEER, keepBoth.first { it.relativePath == "docs/only_remote.txt" }.action)

        val newerWins = FolderSyncPlanner.buildPlan(local, remote, SyncDirection.TWO_WAY, ConflictPolicy.NEWER_WINS).getOrThrow()
        assertEquals(SyncActionKind.COPY_TO_PEER, newerWins.first { it.relativePath == "docs/conflict.txt" }.action)
    }

    @Test
    fun remoteAccessGate_enforcesDisabledReadOnlyExpiryAndRevoke() {
        val now = 1_700_000_000L
        assertTrue(
            RemoteAccessGate.issueGrant(
                remoteAccessEnabled = false,
                peerDeviceId = "peer-1",
                peerDisplayName = "Laptop",
                nowEpochSec = now
            ).isFailure
        )

        val grant = RemoteAccessGate.issueGrant(
            remoteAccessEnabled = true,
            peerDeviceId = "peer-1",
            peerDisplayName = "Laptop",
            readOnly = true,
            ttlSeconds = 300L,
            nowEpochSec = now
        ).getOrThrow()

        assertTrue(RemoteAccessGate.verifyAccess(grant, grant.sessionToken, wantsWrite = false, now + 30L).isSuccess)
        assertTrue(RemoteAccessGate.verifyAccess(grant, grant.sessionToken, wantsWrite = true, now + 30L).isFailure)
        assertTrue(RemoteAccessGate.verifyAccess(grant, "BADTOKEN", wantsWrite = false, now + 30L).isFailure)
        assertTrue(RemoteAccessGate.verifyAccess(grant, grant.sessionToken, wantsWrite = false, now + 301L).isFailure)

        val revoked = RemoteAccessGate.revoke(grant)
        assertTrue(RemoteAccessGate.verifyAccess(revoked, grant.sessionToken, wantsWrite = false, now + 10L).isFailure)
    }

    @Test
    fun smartSharing_requiresConsentAndUsesLocalRulesOnly() {
        val items = listOf(
            SmartShareMetadataItem("img_1.jpg", "PHOTOS", 4L * 1024 * 1024),
            SmartShareMetadataItem("img_1.jpg", "PHOTOS", 4L * 1024 * 1024)
        )
        assertTrue(SmartSharingAdvisor.recommend(consentEnabled = false, items = items).isEmpty())

        val tips = SmartSharingAdvisor.recommend(consentEnabled = true, items = items)
        assertTrue(tips.any { it.id == "group_photos" })
        assertTrue(tips.any { it.id == "dedupe_warning" })
    }

    @Test
    fun relayPolicy_andAutomationCatalog_areStrict() {
        assertTrue(CloudRelayDeploymentPolicy.validateCustomRelayUrl("ws://relay.example.com").isFailure)
        assertTrue(CloudRelayDeploymentPolicy.validateCustomRelayUrl("wss://my-app.vercel.app").isFailure)
        assertTrue(CloudRelayDeploymentPolicy.validateCustomRelayUrl("wss://relay.ogshare.example:8443/v1").isSuccess)
        assertTrue(AutomationCatalog.defaultRules.any { it.id == "auto_verify_sha256" && it.enabled })
    }
}
