package com.example.core.continuity

import com.example.core.protocol.OspProtocol
import com.example.core.security.OspCryptoUtils
import com.squareup.moshi.JsonClass
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.UUID

enum class ParticipantRole(
    val label: String,
    val canBroadcast: Boolean,
    val canManageMembers: Boolean,
    val summary: String
) {
    HOST("Host", true, true, "Owns room policy, roles, and revocation"),
    CO_HOST("Co-Host", true, true, "Approves joins and sends files"),
    SENDER("Sender", true, false, "Sends and receives room items"),
    VIEWER("Viewer", false, false, "Receive-only participant")
}

data class RoomParticipant(
    val deviceId: String,
    val displayName: String,
    val role: ParticipantRole,
    val joinedAtEpochSec: Long,
    val isVerified: Boolean,
    val isRevoked: Boolean = false
)

/**
 * Multi-recipient group room coordinator enforcing strict role-based access control (RBAC)
 * and honest membership (never pre-populates simulated peers).
 */
class GroupRoomCoordinator {
    private val rooms = mutableMapOf<String, LinkedHashMap<String, RoomParticipant>>()

    fun initRoom(
        sessionId: String,
        hostDeviceId: String,
        hostDisplayName: String,
        nowEpochSec: Long = System.currentTimeMillis() / 1000L
    ): RoomParticipant {
        val cleanSession = sessionId.trim()
        val host = RoomParticipant(
            deviceId = hostDeviceId.ifBlank { "local-host" },
            displayName = hostDisplayName.ifBlank { "This Device" }.take(64),
            role = ParticipantRole.HOST,
            joinedAtEpochSec = nowEpochSec,
            isVerified = true,
            isRevoked = false
        )
        val map = rooms.getOrPut(cleanSession) { LinkedHashMap() }
        map[host.deviceId] = host
        return host
    }

    fun joinParticipant(
        sessionId: String,
        deviceId: String,
        displayName: String,
        role: ParticipantRole = ParticipantRole.SENDER,
        isVerified: Boolean = false,
        isRevoked: Boolean = false,
        nowEpochSec: Long = System.currentTimeMillis() / 1000L
    ): Result<RoomParticipant> {
        if (isRevoked) {
            return Result.failure(SecurityException("Revoked device cannot join group room"))
        }
        val cleanSession = sessionId.trim()
        val cleanId = deviceId.trim()
        if (cleanSession.isEmpty() || cleanId.isEmpty()) {
            return Result.failure(IllegalArgumentException("Session ID and device ID are required"))
        }
        val map = rooms.getOrPut(cleanSession) { LinkedHashMap() }
        if (map.containsKey(cleanId)) {
            return Result.success(map.getValue(cleanId))
        }
        if (map.size >= MAX_PARTICIPANTS) {
            return Result.failure(IllegalStateException("Room reached $MAX_PARTICIPANTS participant limit"))
        }
        val assignedRole = if (role == ParticipantRole.HOST) ParticipantRole.CO_HOST else role
        val participant = RoomParticipant(
            deviceId = cleanId,
            displayName = displayName.trim().ifBlank { "Peer" }.take(64),
            role = assignedRole,
            joinedAtEpochSec = nowEpochSec,
            isVerified = isVerified,
            isRevoked = false
        )
        map[cleanId] = participant
        return Result.success(participant)
    }

    fun updateRole(
        sessionId: String,
        actorDeviceId: String,
        targetDeviceId: String,
        newRole: ParticipantRole
    ): Result<RoomParticipant> {
        val map = rooms[sessionId] ?: return Result.failure(IllegalArgumentException("Unknown room"))
        val actor = map[actorDeviceId]
            ?: return Result.failure(SecurityException("Actor is not in this room"))
        if (!actor.role.canManageMembers || actor.isRevoked) {
            return Result.failure(SecurityException("Role ${actor.role.label} cannot change member roles"))
        }
        val target = map[targetDeviceId]
            ?: return Result.failure(IllegalArgumentException("Target participant not found"))
        if (target.role == ParticipantRole.HOST) {
            return Result.failure(IllegalStateException("Room host role cannot be reassigned"))
        }
        if (newRole == ParticipantRole.HOST) {
            return Result.failure(IllegalArgumentException("Cannot promote another member to Host"))
        }
        if (actor.role == ParticipantRole.CO_HOST && target.role == ParticipantRole.CO_HOST) {
            return Result.failure(SecurityException("Only the Host can modify another Co-Host"))
        }
        val updated = target.copy(role = newRole)
        map[targetDeviceId] = updated
        return Result.success(updated)
    }

    fun removeParticipant(
        sessionId: String,
        actorDeviceId: String,
        targetDeviceId: String
    ): Result<Unit> {
        val map = rooms[sessionId] ?: return Result.failure(IllegalArgumentException("Unknown room"))
        val actor = map[actorDeviceId]
            ?: return Result.failure(SecurityException("Actor is not in this room"))
        val target = map[targetDeviceId]
            ?: return Result.failure(IllegalArgumentException("Target participant not found"))
        if (target.role == ParticipantRole.HOST) {
            return Result.failure(IllegalStateException("Host cannot be removed from own room"))
        }
        val selfLeave = actorDeviceId == targetDeviceId
        if (!selfLeave && (!actor.role.canManageMembers || actor.isRevoked)) {
            return Result.failure(SecurityException("Only Host or Co-Host can remove other members"))
        }
        map.remove(targetDeviceId)
        return Result.success(Unit)
    }

    fun eligibleBroadcastRecipients(
        sessionId: String,
        senderDeviceId: String
    ): List<RoomParticipant> {
        val map = rooms[sessionId] ?: return emptyList()
        val sender = map[senderDeviceId] ?: return emptyList()
        if (!sender.role.canBroadcast || sender.isRevoked) return emptyList()
        return map.values.filter { it.deviceId != senderDeviceId && !it.isRevoked }
    }

    fun participantsFor(sessionId: String): List<RoomParticipant> =
        rooms[sessionId]?.values?.toList().orEmpty()

    fun closeRoom(sessionId: String) {
        rooms.remove(sessionId)
    }

    companion object {
        const val MAX_PARTICIPANTS = 16
    }
}

@JsonClass(generateAdapter = true)
data class ClipboardSyncPacket(
    val packetId: String,
    val sourceDeviceId: String,
    val sourceDeviceName: String,
    val textPayload: String,
    val sha256Hex: String,
    val createdAtEpochSec: Long,
    val expiresAtEpochSec: Long,
    val isSensitiveMasked: Boolean
) {
    fun isExpired(nowEpochSec: Long = System.currentTimeMillis() / 1000L): Boolean =
        nowEpochSec > expiresAtEpochSec

    fun previewText(): String = if (isSensitiveMasked) {
        "[Sensitive text hidden — ${textPayload.length} chars]"
    } else {
        textPayload.take(140)
    }
}

/**
 * Opt-in Universal Clipboard guard. Never polls the clipboard in the background:
 * callers must pass text captured from an explicit user action while opt-in is enabled.
 */
object UniversalClipboardGuard {
    const val MAX_CLIPBOARD_BYTES = 16 * 1024
    const val DEFAULT_TTL_SECONDS = 180L

    private val sensitivePatterns = listOf(
        Regex("(?i)begin\\s+(rsa|ec|openssh|private)\\s+key"),
        Regex("(?i)\\bbearer\\s+[A-Za-z0-9\\-._~+/]+=*"),
        Regex("\\bgh[pousr]_[A-Za-z0-9]{20,}\\b"),
        Regex("\\bAKIA[0-9A-Z]{16}\\b"),
        Regex("(?i)(password|secret|api[_-]?key|token)\\s*[:=]\\s*\\S+"),
        Regex("\\b(?:\\d[ -]*?){13,19}\\b")
    )

    fun looksSensitive(text: String): Boolean =
        sensitivePatterns.any { it.containsMatchIn(text) }

    fun preparePacket(
        optInEnabled: Boolean,
        sourceDeviceId: String,
        sourceDeviceName: String,
        rawText: String,
        ttlSeconds: Long = DEFAULT_TTL_SECONDS,
        nowEpochSec: Long = System.currentTimeMillis() / 1000L
    ): Result<ClipboardSyncPacket> {
        if (!optInEnabled) {
            return Result.failure(SecurityException("Enable Universal Clipboard opt-in before sharing"))
        }
        val clean = rawText.trim()
        if (clean.isEmpty()) {
            return Result.failure(IllegalArgumentException("Clipboard is empty"))
        }
        val bytes = clean.toByteArray(StandardCharsets.UTF_8)
        if (bytes.size > MAX_CLIPBOARD_BYTES) {
            return Result.failure(IllegalArgumentException("Clipboard exceeds 16 KB safety limit"))
        }
        val digest = OspCryptoUtils.sha256Hex(bytes)
        return Result.success(
            ClipboardSyncPacket(
                packetId = UUID.randomUUID().toString().take(12),
                sourceDeviceId = sourceDeviceId.ifBlank { "local" },
                sourceDeviceName = sourceDeviceName.ifBlank { "This Device" }.take(64),
                textPayload = clean,
                sha256Hex = digest,
                createdAtEpochSec = nowEpochSec,
                expiresAtEpochSec = nowEpochSec + ttlSeconds.coerceIn(30L, 600L),
                isSensitiveMasked = looksSensitive(clean)
            )
        )
    }

    fun validateIncoming(
        packet: ClipboardSyncPacket,
        optInEnabled: Boolean,
        nowEpochSec: Long = System.currentTimeMillis() / 1000L
    ): Result<ClipboardSyncPacket> {
        if (!optInEnabled) {
            return Result.failure(SecurityException("Universal Clipboard is turned off"))
        }
        if (packet.isExpired(nowEpochSec)) {
            return Result.failure(IllegalStateException("Clipboard packet has expired"))
        }
        val bytes = packet.textPayload.toByteArray(StandardCharsets.UTF_8)
        if (bytes.isEmpty() || bytes.size > MAX_CLIPBOARD_BYTES) {
            return Result.failure(IllegalArgumentException("Clipboard payload size out of bounds"))
        }
        val computed = OspCryptoUtils.sha256Hex(bytes)
        val matches = OspCryptoUtils.constantTimeEquals(
            computed.lowercase().toByteArray(StandardCharsets.UTF_8),
            packet.sha256Hex.lowercase().toByteArray(StandardCharsets.UTF_8)
        )
        if (!matches) {
            return Result.failure(SecurityException("Clipboard integrity digest mismatch"))
        }
        return Result.success(packet)
    }

    fun encodePacket(packet: ClipboardSyncPacket): String =
        OspProtocol.moshi.adapter(ClipboardSyncPacket::class.java).toJson(packet)

    fun decodePacket(json: String): Result<ClipboardSyncPacket> = runCatching {
        OspProtocol.moshi.adapter(ClipboardSyncPacket::class.java).fromJson(json)
            ?: throw IllegalArgumentException("Empty clipboard packet")
    }
}

@JsonClass(generateAdapter = true)
data class MediaHandoffPayload(
    val handoffId: String,
    val mediaTitle: String,
    val mimeType: String,
    val positionMs: Long,
    val durationMs: Long?,
    val sourceDeviceName: String,
    val targetUri: String,
    val createdAtEpochSec: Long,
    val expiresAtEpochSec: Long
) {
    fun isExpired(nowEpochSec: Long = System.currentTimeMillis() / 1000L): Boolean =
        nowEpochSec > expiresAtEpochSec

    fun formattedPosition(): String {
        val totalSec = (positionMs / 1000L).coerceAtLeast(0L)
        val mins = totalSec / 60L
        val secs = totalSec % 60L
        return "%d:%02d".format(mins, secs)
    }
}

/**
 * Validates cross-device media resume pointers and blocks unsafe URI schemes.
 */
object MediaHandoffValidator {
    const val DEFAULT_TTL_SECONDS = 300L
    private val allowedSchemes = setOf("https", "http", "content")

    fun create(
        mediaTitle: String,
        targetUri: String,
        positionSeconds: Long,
        durationSeconds: Long? = null,
        mimeType: String = "video/*",
        sourceDeviceName: String = "This Device",
        ttlSeconds: Long = DEFAULT_TTL_SECONDS,
        nowEpochSec: Long = System.currentTimeMillis() / 1000L
    ): Result<MediaHandoffPayload> {
        val cleanTitle = mediaTitle.trim()
        if (cleanTitle.isEmpty()) {
            return Result.failure(IllegalArgumentException("Enter a media title for handoff"))
        }
        val cleanUri = targetUri.trim()
        val parsed = runCatching { URI(cleanUri) }.getOrNull()
            ?: return Result.failure(IllegalArgumentException("Enter a valid media URL or URI"))
        val scheme = parsed.scheme?.lowercase().orEmpty()
        if (scheme !in allowedSchemes) {
            return Result.failure(
                SecurityException("Blocked URI scheme '$scheme' (only https, http, or content allowed)")
            )
        }
        if (scheme != "content" && parsed.host.isNullOrBlank()) {
            return Result.failure(IllegalArgumentException("Media URL must include a valid host"))
        }
        if (positionSeconds < 0L) {
            return Result.failure(IllegalArgumentException("Position cannot be negative"))
        }
        if (durationSeconds != null && durationSeconds < positionSeconds) {
            return Result.failure(IllegalArgumentException("Duration must be greater than or equal to position"))
        }
        return Result.success(
            MediaHandoffPayload(
                handoffId = UUID.randomUUID().toString().take(12),
                mediaTitle = cleanTitle.take(120),
                mimeType = mimeType.trim().ifBlank { "application/octet-stream" }.take(64),
                positionMs = positionSeconds * 1000L,
                durationMs = durationSeconds?.times(1000L),
                sourceDeviceName = sourceDeviceName.ifBlank { "This Device" }.take(64),
                targetUri = cleanUri,
                createdAtEpochSec = nowEpochSec,
                expiresAtEpochSec = nowEpochSec + ttlSeconds.coerceIn(60L, 1800L)
            )
        )
    }

    fun encode(payload: MediaHandoffPayload): String =
        OspProtocol.moshi.adapter(MediaHandoffPayload::class.java).toJson(payload)

    fun decode(json: String): Result<MediaHandoffPayload> = runCatching {
        OspProtocol.moshi.adapter(MediaHandoffPayload::class.java).fromJson(json)
            ?: throw IllegalArgumentException("Empty media handoff payload")
    }
}
