package com.example

import com.example.core.edition.EditionId
import com.example.core.release.ClientEnvironmentHint
import com.example.core.release.DownloadCentreSelector
import com.example.core.release.ReleaseFeedValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OgM15ReleaseCentreTest {

    @Test
    fun selector_recommendsCorrectEditionPerEnvironment() {
        assertEquals(
            EditionId.ANDROID_PREMIUM,
            DownloadCentreSelector.recommend(
                ClientEnvironmentHint("Mozilla/5.0 (Linux; Android 14)", isLowRam = false, androidApiLevel = 34, isHighPerformanceGpu = true)
            ).recommendedEditionId
        )
        assertEquals(
            EditionId.ANDROID_PERFORMANCE,
            DownloadCentreSelector.recommend(
                ClientEnvironmentHint("Mozilla/5.0 (Linux; Android 13)", isLowRam = false, androidApiLevel = 33, isHighPerformanceGpu = false)
            ).recommendedEditionId
        )
        assertEquals(
            EditionId.ANDROID_COMPATIBILITY,
            DownloadCentreSelector.recommend(
                ClientEnvironmentHint("Mozilla/5.0 (Linux; Android 7.1)", isLowRam = true, androidApiLevel = 25)
            ).recommendedEditionId
        )
        assertEquals(
            EditionId.IOS_IPADOS,
            DownloadCentreSelector.recommend(ClientEnvironmentHint("Mozilla/5.0 (iPhone; CPU iPhone OS 17_0)")).recommendedEditionId
        )
        assertEquals(
            EditionId.WINDOWS,
            DownloadCentreSelector.recommend(ClientEnvironmentHint("Mozilla/5.0 (Windows NT 10.0; Win64; x64)")).recommendedEditionId
        )
        assertEquals(
            EditionId.MACOS,
            DownloadCentreSelector.recommend(ClientEnvironmentHint("Mozilla/5.0 (Macintosh; Intel Mac OS X 14_0)")).recommendedEditionId
        )
        assertEquals(
            EditionId.LINUX,
            DownloadCentreSelector.recommend(ClientEnvironmentHint("Mozilla/5.0 (X11; Linux x86_64)")).recommendedEditionId
        )
        assertEquals(
            EditionId.WEB_RECEIVER,
            DownloadCentreSelector.recommend(ClientEnvironmentHint("UnknownBrowser/1.0")).recommendedEditionId
        )
    }

    @Test
    fun releaseFeedValidator_enforcesHttpsGitHubAllowlistAndSha256() {
        assertTrue(
            ReleaseFeedValidator.validateReleaseAssetUrl(
                "https://github.com/ogshare/og-share/releases/download/v1.0.0/og-share-performance.apk"
            ).isSuccess
        )
        assertTrue(
            ReleaseFeedValidator.validateReleaseAssetUrl(
                "https://objects.githubusercontent.com/github-production-release-asset/12345"
            ).isSuccess
        )
        assertTrue(
            ReleaseFeedValidator.validateReleaseAssetUrl("http://github.com/ogshare/og-share/releases/v1.apk").isFailure
        )
        assertTrue(
            ReleaseFeedValidator.validateReleaseAssetUrl("https://evil.example.com/fake.apk").isFailure
        )
        assertTrue(
            ReleaseFeedValidator.validateReleaseAssetUrl("https://user:pass@github.com/repo/app.apk").isFailure
        )

        assertTrue(ReleaseFeedValidator.isValidSha256("a".repeat(64)))
        assertFalse(ReleaseFeedValidator.isValidSha256("z".repeat(64)))
        assertFalse(ReleaseFeedValidator.isValidSha256("abcd"))
    }
}
