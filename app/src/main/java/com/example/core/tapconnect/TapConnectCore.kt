package com.example.core.tapconnect

import com.example.core.protocol.OspProtocol
import com.example.core.security.OspCryptoUtils
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.UUID

enum class BrandFamily(val displayName: String, val inspiredLabel: String) {
    SAMSUNG("Samsung Galaxy", "One UI-inspired OG Share style"),
    APPLE("Apple iPhone / iPad", "Apple-inspired OG Share style"),
    GOOGLE_PIXEL("Google Pixel", "Pixel-inspired OG Share style"),
    OPPO("OPPO", "OPPO-inspired OG Share style"),
    VIVO("Vivo", "Vivo-inspired OG Share style"),
    XIAOMI("Xiaomi", "Xiaomi-inspired OG Share style"),
    GENERIC("Device", "Unified OG Share style")
}

data class BrandExperienceProfile(
    val isSameBrand: Boolean,
    val localBrand: BrandFamily,
    val peerBrand: BrandFamily,
    val localModelLabel: String,
    val peerModelLabel: String,
    val styleTitle: String,
    val visualTreatmentNote: String,
    val nativeIntegrationNote: String,
    val antennaGuide: String
)

/**
 * Identifies manufacturer-inspired visual treatments and honest native integration notes.
 * Never claims recreated animations are native OS system animations.
 */
object BrandExperienceEngine {

    fun detectBrand(manufacturer: String?): BrandFamily {
        val m = manufacturer?.trim()?.lowercase().orEmpty()
        return when {
            m.contains("samsung") -> BrandFamily.SAMSUNG
            m.contains("apple") -> BrandFamily.APPLE
            m.contains("google") -> BrandFamily.GOOGLE_PIXEL
            m.contains("oppo") || m.contains("oneplus") -> BrandFamily.OPPO
            m.contains("vivo") || m.contains("iqoo") -> BrandFamily.VIVO
            m.contains("xiaomi") || m.contains("redmi") || m.contains("poco") -> BrandFamily.XIAOMI
            else -> BrandFamily.GENERIC
        }
    }

    fun nfcAntennaHint(brand: BrandFamily): String = when (brand) {
        BrandFamily.SAMSUNG -> "Typically centered near the upper-middle back panel below the cameras."
        BrandFamily.APPLE -> "Located along the top edge behind the rear camera housing."
        BrandFamily.GOOGLE_PIXEL -> "Typically centered on the middle back panel."
        BrandFamily.OPPO -> "Usually positioned in the upper-middle rear area near the camera island."
        BrandFamily.VIVO -> "Usually near the top-center back area; remove thick metal cases."
        BrandFamily.XIAOMI -> "Typically near the upper-center back next to the camera module."
        BrandFamily.GENERIC -> "Antenna placement varies — align rear camera/center areas or use QR pairing."
    }

    fun resolveExperience(
        localManufacturer: String?,
        localModel: String?,
        peerManufacturer: String?,
        peerModel: String?
    ): BrandExperienceProfile {
        val localBrand = detectBrand(localManufacturer)
        val peerBrand = detectBrand(peerManufacturer)
        val sameBrand = localBrand != BrandFamily.GENERIC && localBrand == peerBrand
        val localLabel = localModel?.trim().takeUnless { it.isNullOrBlank() } ?: localBrand.displayName
        val peerLabel = peerModel?.trim().takeUnless { it.isNullOrBlank() } ?: peerBrand.displayName

        val nativeNote = when {
            sameBrand && localBrand == BrandFamily.APPLE ->
                "System AirDrop is a separate Apple-managed path. OG Secure governs OG Share transfers."
            sameBrand && localBrand == BrandFamily.GOOGLE_PIXEL ->
                "System Quick Share is separate from OG Secure. OG TapConnect keeps full E2EE control."
            sameBrand && localBrand == BrandFamily.SAMSUNG ->
                "OG Share provides its own Samsung-inspired visual bridge (not a native One UI system animation)."
            sameBrand ->
                "OG Share provides its own ${localBrand.inspiredLabel} (official OS share sheet stays separate)."
            else ->
                "Cross-brand unified OG Share animation with identical OG Secure & HyperFlow engine."
        }

        return BrandExperienceProfile(
            isSameBrand = sameBrand,
            localBrand = localBrand,
            peerBrand = peerBrand,
            localModelLabel = localLabel,
            peerModelLabel = peerLabel,
            styleTitle = if (sameBrand) localBrand.inspiredLabel else "Unified OG Share bridge",
            visualTreatmentNote = if (sameBrand) {
                "Same-brand convergence styling ($localLabel ↔ $peerLabel) — OG Share custom UI."
            } else {
                "Different-brand convergence styling ($localLabel ↔ $peerLabel)."
            },
            nativeIntegrationNote = nativeNote,
            antennaGuide = nfcAntennaHint(localBrand)
        )
    }
}

enum class ConnectionMethod(val label: String) {
    NFC_TAP("NFC TapConnect"),
    WIFI_AWARE("Wi-Fi Aware"),
    WIFI_DIRECT("Wi-Fi Direct"),
    BLE_ASSISTED("Bluetooth LE Assisted"),
    LOCAL_LAN_MDNS("Local Wi-Fi / mDNS"),
    QR_PAIRING("QR Code Pairing"),
    MANUAL_ENDPOINT("Manual IP / Trusted Peer")
}

data class HardwareCapabilitySnapshot(
    val nfcAvailable: Boolean,
    val nfcEnabled: Boolean,
    val wifiDirectSupported: Boolean,
    val wifiAwareSupported: Boolean,
    val bleSupported: Boolean,
    val localLanReady: Boolean,
    val localNetworkPermissionGranted: Boolean,
    val osApiLevel: Int,
    val manufacturer: String,
    val model: String,
    val desktopCompanionDetected: Boolean = false,
    val trustedPeerAvailable: Boolean = false
)

data class InteractionSelection(
    val primaryMethod: ConnectionMethod,
    val fallbackMethods: List<ConnectionMethod>,
    val isFallback: Boolean,
    val explanation: String
)

/**
 * Capability-aware interaction selector. Never promises unsupported hardware.
 */
object CapabilityAwareSelector {

    fun selectBest(
        caps: HardwareCapabilitySnapshot,
        preferred: ConnectionMethod? = null,
        tapConnectEnabled: Boolean = true,
        nfcPairingEnabled: Boolean = true
    ): InteractionSelection {
        val available = mutableListOf<ConnectionMethod>()
        if (tapConnectEnabled && nfcPairingEnabled && caps.nfcAvailable && caps.nfcEnabled) {
            available += ConnectionMethod.NFC_TAP
        }
        if (caps.localNetworkPermissionGranted && caps.wifiAwareSupported) {
            available += ConnectionMethod.WIFI_AWARE
        }
        if (caps.localNetworkPermissionGranted && caps.wifiDirectSupported) {
            available += ConnectionMethod.WIFI_DIRECT
        }
        if (caps.localLanReady) {
            available += ConnectionMethod.LOCAL_LAN_MDNS
        }
        if (caps.bleSupported && caps.localNetworkPermissionGranted) {
            available += ConnectionMethod.BLE_ASSISTED
        }
        available += ConnectionMethod.QR_PAIRING
        available += ConnectionMethod.MANUAL_ENDPOINT

        if (preferred != null && preferred in available) {
            val isFallback = preferred != ConnectionMethod.NFC_TAP && (!caps.nfcAvailable || !caps.nfcEnabled)
            return InteractionSelection(
                primaryMethod = preferred,
                fallbackMethods = available.filterNot { it == preferred },
                isFallback = isFallback,
                explanation = if (isFallback) {
                    "Using ${preferred.label} (NFC unavailable or disabled on this device)."
                } else {
                    "Using preferred method: ${preferred.label}."
                }
            )
        }

        val best = available.first()
        val usingFallback = best != ConnectionMethod.NFC_TAP
        val reason = when {
            best == ConnectionMethod.NFC_TAP ->
                "NFC hardware enabled for physical TapConnect introduction (OG Secure negotiates data link)."
            !tapConnectEnabled ->
                "TapConnect disabled in settings; using ${best.label}."
            !caps.nfcAvailable ->
                "No NFC hardware detected; falling back cleanly to ${best.label}."
            !caps.nfcEnabled ->
                "NFC is turned off in system settings; falling back to ${best.label}."
            else ->
                "Using ${best.label} based on current device capabilities."
        }
        return InteractionSelection(
            primaryMethod = best,
            fallbackMethods = available.filterNot { it == best },
            isFallback = usingFallback,
            explanation = reason
        )
    }
}

enum class TapConnectDirection(val label: String) {
    PHONE_TO_PHONE("Phone ↔ Phone"),
    PHONE_TO_PC("Phone → Computer"),
    PC_TO_PHONE("Computer → Phone")
}

enum class TapConnectPhase(val label: String) {
    READY("Ready"),
    PROXIMITY_DETECTED("Proximity Detected"),
    CONVERGING("Connecting"),
    AUTHENTICATING("Authenticating"),
    AWAITING_APPROVAL("Awaiting Approval"),
    TRANSFERRING("Transferring"),
    VERIFYING("Verifying"),
    COMPLETED("Completed"),
    FAILED("Failed"),
    CANCELLED("Cancelled")
}

data class TapConnectIntroPayload(
    val sessionId: String,
    val senderDeviceId: String,
    val senderManufacturer: String,
    val senderModel: String,
    val fingerprintPrefix: String,
    val ephemeralToken: String,
    val direction: TapConnectDirection,
    val expiresAtEpochSec: Long
) {
    fun isExpired(nowEpochSec: Long = System.currentTimeMillis() / 1000L): Boolean =
        nowEpochSec > expiresAtEpochSec
}

/**
 * Compact NDEF/URI codec for NFC-assisted TapConnect introductions.
 * Physical tap is strictly an initiation hint — NEVER an authentication substitute.
 */
object TapConnectNdefCodec {
    const val SCHEME = "ogshare"
    const val HOST = "tap"
    const val DEFAULT_TTL_SECONDS = 90L

    fun encodeUri(payload: TapConnectIntroPayload): String {
        fun enc(v: String) = URLEncoder.encode(v, StandardCharsets.UTF_8.name())
        return "$SCHEME://$HOST?sid=${enc(payload.sessionId)}" +
            "&did=${enc(payload.senderDeviceId)}" +
            "&mfr=${enc(payload.senderManufacturer)}" +
            "&mdl=${enc(payload.senderModel)}" +
            "&fp=${enc(payload.fingerprintPrefix)}" +
            "&tok=${enc(payload.ephemeralToken)}" +
            "&dir=${enc(payload.direction.name)}" +
            "&exp=${payload.expiresAtEpochSec}"
    }

    fun decodeUri(rawUri: String, nowEpochSec: Long = System.currentTimeMillis() / 1000L): Result<TapConnectIntroPayload> =
        runCatching {
            val clean = rawUri.trim()
            require(clean.startsWith("$SCHEME://$HOST?")) { "Unsupported TapConnect URI" }
            val query = clean.substringAfter('?')
            val params = query.split('&').mapNotNull { pair ->
                val idx = pair.indexOf('=')
                if (idx <= 0) null else {
                    URLDecoder.decode(pair.substring(0, idx), StandardCharsets.UTF_8.name()) to
                        URLDecoder.decode(pair.substring(idx + 1), StandardCharsets.UTF_8.name())
                }
            }.toMap()

            val sid = params["sid"].orEmpty()
            val did = params["did"].orEmpty()
            val tok = params["tok"].orEmpty()
            val exp = params["exp"]?.toLongOrNull() ?: throw IllegalArgumentException("Missing expiry")
            require(sid.isNotBlank() && did.isNotBlank()) { "Missing TapConnect identity fields" }
            require(tok.length >= 12) { "TapConnect token too short" }
            require(nowEpochSec <= exp) { "TapConnect introduction expired" }

            val direction = runCatching {
                TapConnectDirection.valueOf(params["dir"].orEmpty())
            }.getOrDefault(TapConnectDirection.PHONE_TO_PHONE)

            TapConnectIntroPayload(
                sessionId = sid.take(64),
                senderDeviceId = did.take(64),
                senderManufacturer = params["mfr"].orEmpty().take(32),
                senderModel = params["mdl"].orEmpty().take(48),
                fingerprintPrefix = params["fp"].orEmpty().take(32),
                ephemeralToken = tok.take(64),
                direction = direction,
                expiresAtEpochSec = exp
            )
        }
}

data class TapConnectSessionState(
    val sessionId: String,
    val direction: TapConnectDirection,
    val phase: TapConnectPhase,
    val initiationMethod: ConnectionMethod,
    val physicalContactConfirmed: Boolean,
    val ogSecureAuthenticated: Boolean,
    val receiverApproved: Boolean,
    val integrityVerified: Boolean,
    val brandProfile: BrandExperienceProfile,
    val statusMessage: String,
    val lastIntroToken: String? = null
)

/**
 * State machine enforcing strict security gating:
 * - Physical proximity NEVER substitutes for OG Secure handshake authentication.
 * - Cannot enter TRANSFERRING without both authentication and receiver approval.
 * - Cannot enter COMPLETED without real HyperVerify SHA-256 verification.
 */
class TapConnectCoordinator {
    private val seenTokens = linkedSetOf<String>()

    fun beginReady(
        direction: TapConnectDirection,
        method: ConnectionMethod,
        brandProfile: BrandExperienceProfile
    ): TapConnectSessionState = TapConnectSessionState(
        sessionId = UUID.randomUUID().toString().take(12),
        direction = direction,
        phase = TapConnectPhase.READY,
        initiationMethod = method,
        physicalContactConfirmed = false,
        ogSecureAuthenticated = false,
        receiverApproved = false,
        integrityVerified = false,
        brandProfile = brandProfile,
        statusMessage = if (method == ConnectionMethod.NFC_TAP) {
            "Ready for NFC proximity tap — no contact detected yet."
        } else {
            "Ready via ${method.label} (no fake NFC contact reported)."
        }
    )

    fun createIntroductionPayload(
        session: TapConnectSessionState,
        senderDeviceId: String,
        senderManufacturer: String,
        senderModel: String,
        fingerprintPrefix: String,
        nowEpochSec: Long = System.currentTimeMillis() / 1000L
    ): TapConnectIntroPayload = TapConnectIntroPayload(
        sessionId = session.sessionId,
        senderDeviceId = senderDeviceId.ifBlank { "local" },
        senderManufacturer = senderManufacturer,
        senderModel = senderModel,
        fingerprintPrefix = fingerprintPrefix,
        ephemeralToken = OspProtocol.generateShortToken(12), // 96-bit SecureRandom
        direction = session.direction,
        expiresAtEpochSec = nowEpochSec + TapConnectNdefCodec.DEFAULT_TTL_SECONDS
    )

    fun onRealProximityIntroReceived(
        session: TapConnectSessionState,
        intro: TapConnectIntroPayload,
        viaRealNfc: Boolean,
        nowEpochSec: Long = System.currentTimeMillis() / 1000L
    ): Result<TapConnectSessionState> {
        if (intro.isExpired(nowEpochSec)) {
            return Result.failure(IllegalStateException("Expired TapConnect introduction"))
        }
        val replayKey = "${intro.sessionId}:${intro.ephemeralToken}"
        if (!seenTokens.add(replayKey)) {
            return Result.failure(SecurityException("Duplicate TapConnect pairing event rejected"))
        }
        val updatedBrand = BrandExperienceEngine.resolveExperience(
            localManufacturer = session.brandProfile.localBrand.displayName,
            localModel = session.brandProfile.localModelLabel,
            peerManufacturer = intro.senderManufacturer,
            peerModel = intro.senderModel
        )
        return Result.success(
            session.copy(
                phase = TapConnectPhase.AUTHENTICATING,
                physicalContactConfirmed = viaRealNfc,
                ogSecureAuthenticated = false,
                receiverApproved = false,
                integrityVerified = false,
                brandProfile = updatedBrand,
                lastIntroToken = intro.ephemeralToken,
                statusMessage = if (viaRealNfc) {
                    "NFC proximity received — starting OG Secure handshake."
                } else {
                    "Introduction received — starting OG Secure handshake."
                }
            )
        )
    }

    fun onHandshakeVerified(
        session: TapConnectSessionState,
        tokenToMatch: String
    ): Result<TapConnectSessionState> {
        val expected = session.lastIntroToken
            ?: return Result.failure(SecurityException("No active introduction token"))
        val ok = OspCryptoUtils.constantTimeEquals(
            expected.toByteArray(StandardCharsets.UTF_8),
            tokenToMatch.toByteArray(StandardCharsets.UTF_8)
        )
        if (!ok) {
            return Result.failure(SecurityException("TapConnect session token mismatch"))
        }
        return Result.success(
            session.copy(
                phase = TapConnectPhase.AWAITING_APPROVAL,
                ogSecureAuthenticated = true,
                statusMessage = "Authenticated via OG Secure. Waiting for receiver approval."
            )
        )
    }

    fun onReceiverDecision(
        session: TapConnectSessionState,
        approved: Boolean
    ): Result<TapConnectSessionState> {
        if (!session.ogSecureAuthenticated) {
            return Result.failure(SecurityException("Cannot approve unauthenticated TapConnect session"))
        }
        return Result.success(
            if (approved) {
                session.copy(
                    phase = TapConnectPhase.TRANSFERRING,
                    receiverApproved = true,
                    statusMessage = "Approved — HyperFlow encrypted transfer active."
                )
            } else {
                session.copy(
                    phase = TapConnectPhase.CANCELLED,
                    receiverApproved = false,
                    statusMessage = "Transfer declined by receiver."
                )
            }
        )
    }

    fun onTransferVerifiedComplete(
        session: TapConnectSessionState,
        sha256Verified: Boolean
    ): Result<TapConnectSessionState> {
        if (!session.ogSecureAuthenticated || !session.receiverApproved) {
            return Result.failure(SecurityException("Cannot complete unauthenticated or unapproved transfer"))
        }
        if (!sha256Verified) {
            return Result.success(
                session.copy(
                    phase = TapConnectPhase.FAILED,
                    integrityVerified = false,
                    statusMessage = "HyperVerify SHA-256 mismatch — transfer rejected."
                )
            )
        }
        return Result.success(
            session.copy(
                phase = TapConnectPhase.COMPLETED,
                integrityVerified = true,
                statusMessage = "Verified complete via HyperVerify SHA-256."
            )
        )
    }
}
