package com.example.core.ecosystem

import com.example.core.protocol.OspProtocol
import com.example.core.security.OspCryptoUtils
import com.example.core.transport.SignalingEndpointValidator
import java.nio.charset.StandardCharsets
import java.util.UUID

enum class SyncDirection(val label: String) {
    SEND_ONLY("Send Only"),
    RECEIVE_ONLY("Receive Only"),
    TWO_WAY("Two-Way")
}

enum class ConflictPolicy(val label: String) {
    KEEP_BOTH("Keep Both"),
    NEWER_WINS("Newer Wins"),
    SKIP("Skip")
}

data class SyncFileSnapshot(
    val relativePath: String,
    val sizeBytes: Long,
    val modifiedEpochSec: Long,
    val sha256Hex: String
)

enum class SyncActionKind {
    COPY_TO_PEER,
    COPY_FROM_PEER,
    CONFLICT_RENAME,
    SKIP
}

data class SyncPlanItem(
    val relativePath: String,
    val action: SyncActionKind,
    val reason: String
)

/**
 * Deterministic, traversal-safe Folder Sync diff planner.
 * Never schedules destructive deletes automatically.
 */
object FolderSyncPlanner {

    fun sanitizeRelativePath(raw: String): Result<String> {
        val normalized = raw.replace('\\', '/').trim()
        if (normalized.isEmpty()) {
            return Result.failure(IllegalArgumentException("Relative path cannot be empty"))
        }
        if (normalized.contains('\u0000')) {
            return Result.failure(SecurityException("Null byte blocked in path"))
        }
        if (normalized.startsWith("/") || Regex("^[A-Za-z]:").containsMatchIn(normalized)) {
            return Result.failure(SecurityException("Absolute paths are not allowed"))
        }
        val segments = normalized.split('/').filter { it.isNotEmpty() }
        if (segments.isEmpty() || segments.any { it == "." || it == ".." }) {
            return Result.failure(SecurityException("Path traversal segments are blocked"))
        }
        return Result.success(segments.joinToString("/"))
    }

    fun buildPlan(
        localFiles: List<SyncFileSnapshot>,
        remoteFiles: List<SyncFileSnapshot>,
        direction: SyncDirection,
        conflictPolicy: ConflictPolicy = ConflictPolicy.KEEP_BOTH
    ): Result<List<SyncPlanItem>> {
        val localMap = linkedMapOf<String, SyncFileSnapshot>()
        val remoteMap = linkedMapOf<String, SyncFileSnapshot>()

        for (file in localFiles) {
            val safe = sanitizeRelativePath(file.relativePath).getOrElse { return Result.failure(it) }
            localMap[safe] = file.copy(relativePath = safe)
        }
        for (file in remoteFiles) {
            val safe = sanitizeRelativePath(file.relativePath).getOrElse { return Result.failure(it) }
            remoteMap[safe] = file.copy(relativePath = safe)
        }

        val allPaths = (localMap.keys + remoteMap.keys).sorted()
        val plan = mutableListOf<SyncPlanItem>()

        for (path in allPaths) {
            val local = localMap[path]
            val remote = remoteMap[path]
            when {
                local != null && remote == null -> {
                    if (direction == SyncDirection.SEND_ONLY || direction == SyncDirection.TWO_WAY) {
                        plan += SyncPlanItem(path, SyncActionKind.COPY_TO_PEER, "Present locally only")
                    }
                }
                local == null && remote != null -> {
                    if (direction == SyncDirection.RECEIVE_ONLY || direction == SyncDirection.TWO_WAY) {
                        plan += SyncPlanItem(path, SyncActionKind.COPY_FROM_PEER, "Present on peer only")
                    }
                }
                local != null && remote != null -> {
                    if (local.sha256Hex.equals(remote.sha256Hex, ignoreCase = true)) {
                        plan += SyncPlanItem(path, SyncActionKind.SKIP, "Identical SHA-256")
                    } else {
                        val item = when (conflictPolicy) {
                            ConflictPolicy.KEEP_BOTH -> SyncPlanItem(
                                path,
                                SyncActionKind.CONFLICT_RENAME,
                                "Digest mismatch — preserve both copies"
                            )
                            ConflictPolicy.SKIP -> SyncPlanItem(
                                path,
                                SyncActionKind.SKIP,
                                "Digest mismatch — skipped by policy"
                            )
                            ConflictPolicy.NEWER_WINS -> when {
                                local.modifiedEpochSec > remote.modifiedEpochSec && direction != SyncDirection.RECEIVE_ONLY ->
                                    SyncPlanItem(path, SyncActionKind.COPY_TO_PEER, "Local copy newer")
                                remote.modifiedEpochSec > local.modifiedEpochSec && direction != SyncDirection.SEND_ONLY ->
                                    SyncPlanItem(path, SyncActionKind.COPY_FROM_PEER, "Peer copy newer")
                                else -> SyncPlanItem(path, SyncActionKind.CONFLICT_RENAME, "Tie timestamp — keep both")
                            }
                        }
                        plan += item
                    }
                }
            }
        }
        return Result.success(plan)
    }
}

data class RemoteAccessGrant(
    val grantId: String,
    val peerDeviceId: String,
    val peerDisplayName: String,
    val sessionToken: String,
    val readOnly: Boolean,
    val createdAtEpochSec: Long,
    val expiresAtEpochSec: Long,
    val revoked: Boolean = false
) {
    fun isExpired(nowEpochSec: Long = System.currentTimeMillis() / 1000L): Boolean =
        nowEpochSec > expiresAtEpochSec
}

object RemoteAccessGate {
    const val DEFAULT_TTL_SECONDS = 600L
    const val MIN_TTL_SECONDS = 60L
    const val MAX_TTL_SECONDS = 1800L

    fun issueGrant(
        remoteAccessEnabled: Boolean,
        peerDeviceId: String,
        peerDisplayName: String,
        readOnly: Boolean = true,
        ttlSeconds: Long = DEFAULT_TTL_SECONDS,
        nowEpochSec: Long = System.currentTimeMillis() / 1000L
    ): Result<RemoteAccessGrant> {
        if (!remoteAccessEnabled) {
            return Result.failure(SecurityException("Remote Access is disabled"))
        }
        val cleanPeerId = peerDeviceId.trim()
        if (cleanPeerId.isEmpty()) {
            return Result.failure(IllegalArgumentException("Select a verified peer device"))
        }
        val clampedTtl = ttlSeconds.coerceIn(MIN_TTL_SECONDS, MAX_TTL_SECONDS)
        return Result.success(
            RemoteAccessGrant(
                grantId = UUID.randomUUID().toString().take(12),
                peerDeviceId = cleanPeerId.take(64),
                peerDisplayName = peerDisplayName.trim().ifBlank { "Peer" }.take(64),
                sessionToken = OspProtocol.generateShortToken(12), // 96-bit SecureRandom
                readOnly = readOnly,
                createdAtEpochSec = nowEpochSec,
                expiresAtEpochSec = nowEpochSec + clampedTtl,
                revoked = false
            )
        )
    }

    fun verifyAccess(
        grant: RemoteAccessGrant,
        candidateToken: String,
        wantsWrite: Boolean,
        nowEpochSec: Long = System.currentTimeMillis() / 1000L
    ): Result<Unit> {
        if (grant.revoked) return Result.failure(SecurityException("Remote access grant was revoked"))
        if (grant.isExpired(nowEpochSec)) return Result.failure(SecurityException("Remote access grant expired"))
        val tokenOk = OspCryptoUtils.constantTimeEquals(
            grant.sessionToken.toByteArray(StandardCharsets.UTF_8),
            candidateToken.toByteArray(StandardCharsets.UTF_8)
        )
        if (!tokenOk) return Result.failure(SecurityException("Invalid remote access token"))
        if (wantsWrite && grant.readOnly) {
            return Result.failure(SecurityException("Grant is read-only; write rejected"))
        }
        return Result.success(Unit)
    }

    fun revoke(grant: RemoteAccessGrant): RemoteAccessGrant = grant.copy(revoked = true)
}

object CloudRelayDeploymentPolicy {
    fun validateCustomRelayUrl(rawUrl: String): Result<String> =
        SignalingEndpointValidator.validateRemoteSignalingUrl(rawUrl).map { it.toString() }
}

data class SmartShareMetadataItem(
    val name: String,
    val category: String,
    val sizeBytes: Long
)

data class SmartShareSuggestion(
    val id: String,
    val title: String,
    val rationale: String,
    val recommendedStreams: Int
)

/**
 * Consent-gated, 100% local metadata-only Smart Sharing advisor.
 * No files or filenames leave the device and no cloud AI service is called.
 */
object SmartSharingAdvisor {
    fun recommend(
        consentEnabled: Boolean,
        items: List<SmartShareMetadataItem>
    ): List<SmartShareSuggestion> {
        if (!consentEnabled || items.isEmpty()) return emptyList()
        val suggestions = mutableListOf<SmartShareSuggestion>()
        val totalBytes = items.sumOf { it.sizeBytes.coerceAtLeast(0L) }
        val recommendedStreams = when {
            totalBytes >= 100L * 1024 * 1024 -> 8
            totalBytes >= 10L * 1024 * 1024 -> 4
            else -> 2
        }

        if (items.size >= 2) {
            val topCategory = items.groupingBy { it.category }.eachCount().maxByOrNull { it.value }
            if (topCategory != null && topCategory.value >= 2) {
                suggestions += SmartShareSuggestion(
                    id = "group_${topCategory.key.lowercase()}",
                    title = "Group ${topCategory.value} ${topCategory.key} items",
                    rationale = "Local metadata rule: bundle similar items into one OSP batch manifest.",
                    recommendedStreams = recommendedStreams
                )
            }
        }

        val duplicateKeys = items.groupingBy { "${it.name.lowercase()}:${it.sizeBytes}" }
            .eachCount()
            .filterValues { it > 1 }
        if (duplicateKeys.isNotEmpty()) {
            suggestions += SmartShareSuggestion(
                id = "dedupe_warning",
                title = "Possible duplicate item(s) detected",
                rationale = "${duplicateKeys.size} matching name/size pair(s) found locally before sending.",
                recommendedStreams = recommendedStreams
            )
        }

        if (suggestions.isEmpty()) {
            suggestions += SmartShareSuggestion(
                id = "stream_tuning",
                title = "Use $recommendedStreams HyperFlow stream(s)",
                rationale = "Local size-based heuristic for ${(totalBytes / 1024L).coerceAtLeast(1L)} KB payload.",
                recommendedStreams = recommendedStreams
            )
        }

        return suggestions
    }
}

data class AutomationRuleState(
    val id: String,
    val title: String,
    val description: String,
    val enabled: Boolean
)

object AutomationCatalog {
    val defaultRules: List<AutomationRuleState> = listOf(
        AutomationRuleState(
            id = "auto_verify_sha256",
            title = "Auto-Verify SHA-256",
            description = "Run HyperVerify digest check after every completed merge",
            enabled = true
        ),
        AutomationRuleState(
            id = "auto_pause_low_battery",
            title = "Pause on Low Battery",
            description = "Throttle multi-stream transfers under 15% charge",
            enabled = true
        ),
        AutomationRuleState(
            id = "auto_wifi_only_large",
            title = "Wi-Fi Only Above 50 MB",
            description = "Prevent large relay transfers over metered cellular links",
            enabled = false
        ),
        AutomationRuleState(
            id = "auto_expire_rooms",
            title = "Auto-Expire Idle Rooms",
            description = "Close unjoined group rooms after 15 minutes",
            enabled = true
        )
    )
}

enum class NfcHardwareStatus(val label: String) {
    AVAILABLE_ENABLED("READY"),
    AVAILABLE_DISABLED("OFF"),
    NOT_PRESENT("NOT PRESENT")
}

data class HardwareEcosystemStatus(
    val nfcStatus: NfcHardwareStatus,
    val nfcNote: String,
    val gestureNote: String
)
