package com.example.core.release

import com.example.core.edition.EditionId
import java.net.URI

data class ClientEnvironmentHint(
    val userAgent: String,
    val isLowRam: Boolean = false,
    val androidApiLevel: Int? = null,
    val isHighPerformanceGpu: Boolean = false
)

data class DownloadRecommendation(
    val recommendedEditionId: EditionId,
    val reason: String,
    val manualOverrideAllowed: Boolean = true
)

/**
 * Pure-Kotlin intelligent download selector matching the external Vercel Download Centre spec.
 * Never locks out manual edition selection.
 */
object DownloadCentreSelector {

    fun recommend(hint: ClientEnvironmentHint): DownloadRecommendation {
        val ua = hint.userAgent.lowercase()
        return when {
            ua.contains("android") -> {
                when {
                    hint.isLowRam || (hint.androidApiLevel != null && hint.androidApiLevel < 26) ->
                        DownloadRecommendation(
                            EditionId.ANDROID_COMPATIBILITY,
                            "Android compatibility edition recommended for older or memory-constrained devices"
                        )
                    (hint.androidApiLevel != null && hint.androidApiLevel >= 31) && hint.isHighPerformanceGpu ->
                        DownloadRecommendation(
                            EditionId.ANDROID_PREMIUM,
                            "Android Premium recommended for Android 12+ devices with capable GPUs"
                        )
                    else ->
                        DownloadRecommendation(
                            EditionId.ANDROID_PERFORMANCE,
                            "Android Performance recommended as the balanced neomorphic baseline"
                        )
                }
            }
            ua.contains("iphone") || ua.contains("ipad") || ua.contains("ipod") ->
                DownloadRecommendation(
                    EditionId.IOS_IPADOS,
                    "Apple App Store / TestFlight distribution only (no direct website sideload)"
                )
            ua.contains("windows") || ua.contains("win64") || ua.contains("win32") ->
                DownloadRecommendation(
                    EditionId.WINDOWS,
                    "Windows desktop installer (MSIX / EXE) recommended"
                )
            ua.contains("macintosh") || ua.contains("mac os x") ->
                DownloadRecommendation(
                    EditionId.MACOS,
                    "macOS Universal DMG recommended"
                )
            ua.contains("linux") || ua.contains("x11") ->
                DownloadRecommendation(
                    EditionId.LINUX,
                    "Linux AppImage / Flatpak / DEB / RPM recommended"
                )
            else ->
                DownloadRecommendation(
                    EditionId.WEB_RECEIVER,
                    "Browser Web Receiver recommended when platform cannot be detected"
                )
        }
    }
}

/**
 * Validates external release-feed URLs and artifact checksums before any release UI can surface them.
 */
object ReleaseFeedValidator {
    private val allowedReleaseHosts = setOf(
        "github.com",
        "api.github.com",
        "objects.githubusercontent.com"
    )
    private val sha256Pattern = Regex("^[0-9a-fA-F]{64}$")

    fun validateReleaseAssetUrl(rawUrl: String): Result<String> {
        val clean = rawUrl.trim()
        if (clean.isEmpty()) {
            return Result.failure(IllegalArgumentException("Release URL cannot be blank"))
        }
        val uri = runCatching { URI(clean) }.getOrNull()
            ?: return Result.failure(IllegalArgumentException("Malformed release URL"))
        if (!uri.scheme.equals("https", ignoreCase = true)) {
            return Result.failure(SecurityException("Release downloads must use HTTPS"))
        }
        if (uri.userInfo != null) {
            return Result.failure(SecurityException("Credentials are blocked in release URLs"))
        }
        val host = uri.host?.lowercase().orEmpty()
        if (host !in allowedReleaseHosts) {
            return Result.failure(SecurityException("Release asset host '$host' is not in GitHub Releases allowlist"))
        }
        return Result.success(uri.toString())
    }

    fun isValidSha256(hex: String): Boolean = sha256Pattern.matches(hex.trim())
}
