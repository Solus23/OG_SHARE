package com.example.core.sharing

import com.example.core.protocol.OspProtocol
import com.example.core.protocol.OspRejectReason
import java.util.UUID

enum class NearbyOfferDirection {
    OUTGOING,
    INCOMING
}

enum class NearbyOfferState(val label: String) {
    PREPARING("Preparing"),
    WAITING_APPROVAL("Waiting Approval"),
    ACCEPTED("Accepted"),
    DECLINED("Declined"),
    CANCELLED("Cancelled"),
    FAILED("Failed")
}

enum class IncomingOfferDecision {
    REQUIRE_EXPLICIT_APPROVAL,
    ALLOW_AUTO_ACCEPT,
    AUTO_REJECT_REVOKED,
    AUTO_REJECT_LOW_STORAGE,
    AUTO_REJECT_EXPIRED
}

data class NearbyShareOffer(
    val offerId: String = UUID.randomUUID().toString(),
    val peerDeviceId: String,
    val peerDisplayName: String,
    val peerPlatform: String,
    val peerFingerprintPrefix: String = "",
    val isPeerTrusted: Boolean = false,
    val sasCode: String = "",
    val fileNames: List<String>,
    val totalSizeBytes: Long,
    val direction: NearbyOfferDirection,
    val state: NearbyOfferState = NearbyOfferState.WAITING_APPROVAL,
    val rejectReason: OspRejectReason? = null,
    val createdAtMs: Long = System.currentTimeMillis(),
    val expiresAtMs: Long = createdAtMs + DEFAULT_OFFER_TTL_MS
) {
    fun isExpired(nowMs: Long = System.currentTimeMillis()): Boolean = nowMs > expiresAtMs

    companion object {
        const val DEFAULT_OFFER_TTL_MS = 120_000L
    }
}

object NearbySharePolicy {
    fun evaluateIncomingOffer(
        offer: NearbyShareOffer,
        requireApprovalForAll: Boolean,
        isPeerTrusted: Boolean,
        isPeerRevoked: Boolean,
        availableBytes: Long,
        nowMs: Long = System.currentTimeMillis()
    ): IncomingOfferDecision = when {
        isPeerRevoked -> IncomingOfferDecision.AUTO_REJECT_REVOKED
        offer.isExpired(nowMs) -> IncomingOfferDecision.AUTO_REJECT_EXPIRED
        offer.totalSizeBytes > availableBytes -> IncomingOfferDecision.AUTO_REJECT_LOW_STORAGE
        !isPeerTrusted || requireApprovalForAll -> IncomingOfferDecision.REQUIRE_EXPLICIT_APPROVAL
        else -> IncomingOfferDecision.ALLOW_AUTO_ACCEPT
    }

    fun formatPlatformBadge(platform: String): String = when (platform.lowercase()) {
        "android" -> "Android"
        "ios", "ipados" -> "iOS / iPadOS"
        "macos" -> "macOS"
        "windows" -> "Windows"
        "linux" -> "Linux"
        "web" -> "Web"
        else -> "OSP Peer"
    }

    fun sanitizeOfferFileNames(rawNames: List<String>): List<String> =
        rawNames.map { OspProtocol.sanitizeFileName(it) }.ifEmpty { listOf("shared_file.bin") }
}

/**
 * Pure coordinator for AirDrop-inspired phone-to-phone send/receive offers.
 * Strictly sanitizes filenames, enforces expiry, and gates unknown peers behind explicit approval.
 */
class NearbyShareCoordinator {
    private val offers = LinkedHashMap<String, NearbyShareOffer>()

    fun prepareOutgoingOffer(
        peerDeviceId: String,
        peerDisplayName: String,
        peerPlatform: String,
        peerFingerprintPrefix: String = "",
        isPeerTrusted: Boolean = false,
        rawFileNames: List<String>,
        totalSizeBytes: Long,
        nowMs: Long = System.currentTimeMillis()
    ): NearbyShareOffer {
        require(peerDeviceId.isNotBlank()) { "Peer device ID cannot be blank" }
        require(totalSizeBytes >= 0L) { "totalSizeBytes must be >= 0" }
        val offer = NearbyShareOffer(
            peerDeviceId = peerDeviceId,
            peerDisplayName = peerDisplayName.ifBlank { "Nearby Device" },
            peerPlatform = peerPlatform,
            peerFingerprintPrefix = peerFingerprintPrefix.take(12).uppercase(),
            isPeerTrusted = isPeerTrusted,
            fileNames = NearbySharePolicy.sanitizeOfferFileNames(rawFileNames),
            totalSizeBytes = totalSizeBytes,
            direction = NearbyOfferDirection.OUTGOING,
            state = NearbyOfferState.WAITING_APPROVAL,
            createdAtMs = nowMs
        )
        offers[offer.offerId] = offer
        return offer
    }

    fun receiveIncomingOffer(
        offer: NearbyShareOffer,
        requireApprovalForAll: Boolean,
        isPeerTrusted: Boolean,
        isPeerRevoked: Boolean,
        availableBytes: Long,
        nowMs: Long = System.currentTimeMillis()
    ): NearbyShareOffer {
        val sanitized = offer.copy(
            fileNames = NearbySharePolicy.sanitizeOfferFileNames(offer.fileNames),
            direction = NearbyOfferDirection.INCOMING,
            isPeerTrusted = isPeerTrusted && !isPeerRevoked
        )
        val decision = NearbySharePolicy.evaluateIncomingOffer(
            offer = sanitized,
            requireApprovalForAll = requireApprovalForAll,
            isPeerTrusted = isPeerTrusted,
            isPeerRevoked = isPeerRevoked,
            availableBytes = availableBytes,
            nowMs = nowMs
        )
        val resolved = when (decision) {
            IncomingOfferDecision.ALLOW_AUTO_ACCEPT -> sanitized.copy(state = NearbyOfferState.ACCEPTED)
            IncomingOfferDecision.REQUIRE_EXPLICIT_APPROVAL -> sanitized.copy(state = NearbyOfferState.WAITING_APPROVAL)
            IncomingOfferDecision.AUTO_REJECT_REVOKED -> sanitized.copy(
                state = NearbyOfferState.DECLINED,
                rejectReason = OspRejectReason.REVOKED
            )
            IncomingOfferDecision.AUTO_REJECT_LOW_STORAGE -> sanitized.copy(
                state = NearbyOfferState.DECLINED,
                rejectReason = OspRejectReason.LOW_STORAGE
            )
            IncomingOfferDecision.AUTO_REJECT_EXPIRED -> sanitized.copy(
                state = NearbyOfferState.DECLINED,
                rejectReason = OspRejectReason.USER_DECLINED
            )
        }
        offers[resolved.offerId] = resolved
        return resolved
    }

    fun acceptOffer(offerId: String, nowMs: Long = System.currentTimeMillis()): NearbyShareOffer? {
        val existing = offers[offerId] ?: return null
        val next = if (existing.isExpired(nowMs)) {
            existing.copy(state = NearbyOfferState.DECLINED, rejectReason = OspRejectReason.USER_DECLINED)
        } else {
            existing.copy(state = NearbyOfferState.ACCEPTED)
        }
        offers[offerId] = next
        return next
    }

    fun declineOffer(
        offerId: String,
        reason: OspRejectReason = OspRejectReason.USER_DECLINED
    ): NearbyShareOffer? {
        val existing = offers[offerId] ?: return null
        val next = existing.copy(state = NearbyOfferState.DECLINED, rejectReason = reason)
        offers[offerId] = next
        return next
    }

    fun cancelOffer(offerId: String): NearbyShareOffer? {
        val existing = offers[offerId] ?: return null
        val next = existing.copy(state = NearbyOfferState.CANCELLED)
        offers[offerId] = next
        return next
    }

    fun allOffers(): List<NearbyShareOffer> = offers.values.sortedByDescending { it.createdAtMs }

    fun pendingIncoming(): NearbyShareOffer? =
        offers.values.firstOrNull {
            it.direction == NearbyOfferDirection.INCOMING && it.state == NearbyOfferState.WAITING_APPROVAL
        }
}
