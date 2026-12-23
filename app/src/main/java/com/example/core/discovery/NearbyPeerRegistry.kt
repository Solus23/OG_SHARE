package com.example.core.discovery

import java.security.SecureRandom

enum class DiscoverySource(val label: String) {
    MDNS_NSD("mDNS/NSD"),
    QR_INVITE("QR Invite"),
    MANUAL("Manual")
}

data class NearbyPeerRecord(
    val deviceId: String,
    val temporaryAlias: String,
    val displayName: String,
    val platform: String,
    val osVersion: String,
    val endpointHost: String?,
    val port: Int,
    val capabilities: List<String>,
    val source: DiscoverySource,
    val lastSeenMs: Long,
    val isOnline: Boolean = true,
    val isBlocked: Boolean = false
)

data class ManualEndpoint(
    val host: String,
    val port: Int
)

/**
 * Pure, testable discovery registry implementing M4 requirements:
 * - Duplicate detection by deviceId or host:port
 * - Offline timeout & stale pruning
 * - Peer blocking / unblocking
 * - Ephemeral anonymous discovery alias rotation
 * - Manual host:port validation
 * - Zero-secret metadata filtering
 */
class NearbyPeerRegistry(
    private val offlineTimeoutMs: Long = 45_000L,
    private val pruneTimeoutMs: Long = 180_000L
) {
    private val peersById = LinkedHashMap<String, NearbyPeerRecord>()
    private val blockedIds = LinkedHashSet<String>()

    fun upsertPeer(candidate: NearbyPeerRecord): NearbyPeerRecord {
        // Deduplicate by deviceId OR matching endpoint host:port
        val existingKey = peersById.entries.firstOrNull { (id, existing) ->
            id == candidate.deviceId || (
                !candidate.endpointHost.isNullOrBlank() &&
                    existing.endpointHost == candidate.endpointHost &&
                    existing.port == candidate.port
                )
        }?.key

        val resolvedId = existingKey ?: candidate.deviceId
        val sanitized = candidate.copy(
            deviceId = resolvedId,
            isBlocked = resolvedId in blockedIds,
            isOnline = true
        )
        peersById[resolvedId] = sanitized
        return sanitized
    }

    fun markOfflineById(deviceId: String) {
        val current = peersById[deviceId] ?: return
        peersById[deviceId] = current.copy(isOnline = false)
    }

    fun refreshTimeouts(nowMs: Long = System.currentTimeMillis()) {
        val iterator = peersById.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            val age = nowMs - entry.value.lastSeenMs
            when {
                age >= pruneTimeoutMs && !entry.value.isBlocked -> iterator.remove()
                age >= offlineTimeoutMs && entry.value.isOnline ->
                    entry.setValue(entry.value.copy(isOnline = false))
            }
        }
    }

    fun blockPeer(deviceId: String) {
        blockedIds.add(deviceId)
        peersById[deviceId]?.let {
            peersById[deviceId] = it.copy(isBlocked = true)
        }
    }

    fun unblockPeer(deviceId: String) {
        blockedIds.remove(deviceId)
        peersById[deviceId]?.let {
            peersById[deviceId] = it.copy(isBlocked = false)
        }
    }

    fun isBlocked(deviceId: String): Boolean = deviceId in blockedIds

    fun visiblePeers(): List<NearbyPeerRecord> =
        peersById.values.filter { !it.isBlocked }.sortedByDescending { it.lastSeenMs }

    fun blockedPeerIds(): Set<String> = blockedIds.toSet()

    fun blockedPeers(): List<NearbyPeerRecord> =
        peersById.values.filter { it.isBlocked }

    fun clear() {
        peersById.clear()
    }

    companion object {
        private val secureRandom = SecureRandom()
        private val forbiddenKeys = setOf("secret", "key", "private", "password", "token", "filename")

        fun rotateDiscoveryAlias(prefix: String = "OGShare"): String {
            val bytes = ByteArray(3)
            secureRandom.nextBytes(bytes)
            val suffix = bytes.joinToString("") { "%02X".format(it) }
            return "$prefix-$suffix"
        }

        fun sanitizeDiscoveryAttributes(raw: Map<String, String>): Map<String, String> {
            return raw.filterKeys { key ->
                val lower = key.lowercase()
                forbiddenKeys.none { lower.contains(it) }
            }
        }

        fun validateManualEndpoint(rawHost: String, rawPort: String): Result<ManualEndpoint> =
            runCatching {
                val host = rawHost.trim()
                require(host.isNotEmpty()) { "Host or IP address cannot be empty" }
                require(!host.contains(" ") && !host.contains("/") && !host.contains("\\")) {
                    "Enter a valid IPv4 address or hostname without spaces or slashes"
                }
                require(host.matches(Regex("^[a-zA-Z0-9._-]+$"))) {
                    "Host contains unsupported characters"
                }
                val port = rawPort.trim().toIntOrNull()
                    ?: error("Port must be a number between 1 and 65535")
                require(port in 1..65535) { "Port must be between 1 and 65535" }
                ManualEndpoint(host = host, port = port)
            }
    }
}
