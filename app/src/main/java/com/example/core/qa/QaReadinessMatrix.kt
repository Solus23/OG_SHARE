package com.example.core.qa

enum class QaStatus(val label: String) {
    HARDENED("HARDENED"),
    AUTOMATED_PASS("UNIT VERIFIED"),
    DEVICE_PENDING("DEVICE PENDING"),
    EXTERNAL_CI("EXTERNAL CI")
}

data class QaCheckItem(
    val id: String,
    val area: String,
    val title: String,
    val status: QaStatus,
    val detail: String
)

object SecurityPolicyAuditor {
    val forbiddenPermissions: Set<String> = setOf(
        "android.permission.READ_EXTERNAL_STORAGE",
        "android.permission.WRITE_EXTERNAL_STORAGE",
        "android.permission.MANAGE_EXTERNAL_STORAGE",
        "android.permission.READ_MEDIA_IMAGES",
        "android.permission.READ_MEDIA_VIDEO",
        "android.permission.READ_MEDIA_AUDIO",
        "android.permission.REQUEST_INSTALL_PACKAGES",
        "android.permission.SYSTEM_ALERT_WINDOW"
    )

    fun findForbiddenPermissions(declaredPermissions: Collection<String>): List<String> =
        declaredPermissions.filter { it in forbiddenPermissions }.sorted()
}

object QaReadinessMatrix {
    val checks: List<QaCheckItem> = listOf(
        QaCheckItem(
            id = "masvs_storage",
            area = "MASVS-STORAGE",
            title = "Backup Disabled & Path Confinement",
            status = QaStatus.HARDENED,
            detail = "allowBackup=false, cloud/transfer exclusions active, canonical path checks enforced"
        ),
        QaCheckItem(
            id = "masvs_network",
            area = "MASVS-NETWORK",
            title = "No Cleartext Egress & Strict TLS 1.3",
            status = QaStatus.AUTOMATED_PASS,
            detail = "usesCleartextTraffic=false, TLSv1.3-only policy, wss:// & SSRF/Vercel host blocking"
        ),
        QaCheckItem(
            id = "masvs_crypto",
            area = "MASVS-CRYPTO",
            title = "EC P-256 Identity & Constant-Time Verify",
            status = QaStatus.AUTOMATED_PASS,
            detail = "Android Keystore keypair, 6-digit SAS derivation, SHA-256 HyperVerify digests"
        ),
        QaCheckItem(
            id = "masvs_auth",
            area = "MASVS-AUTH",
            title = "Replay Defense, Revocation & 96-Bit Tokens",
            status = QaStatus.AUTOMATED_PASS,
            detail = "SeenNonceCache, clock-skew check, RBAC room roles, instant revoke for remote/peer grants"
        ),
        QaCheckItem(
            id = "play_perms",
            area = "PLAY POLICY",
            title = "Least-Privilege Permissions Audit",
            status = QaStatus.AUTOMATED_PASS,
            detail = "Zero broad storage, overlay, or APK-install permissions; Photo Picker & SAF only"
        ),
        QaCheckItem(
            id = "a11y_motion",
            area = "A11Y & MOTION",
            title = "Touch Targets & Reduced Motion",
            status = QaStatus.AUTOMATED_PASS,
            detail = "48dp interactive controls, High Contrast mode, thermal downgrade, static Reduced Motion fallbacks"
        ),
        QaCheckItem(
            id = "real_device_matrix",
            area = "HARDWARE QA",
            title = "Galaxy A14 5G & Multi-OEM Benchmark",
            status = QaStatus.DEVICE_PENDING,
            detail = "Requires physical devices for live LAN/BLE/NFC throughput, battery, and thermal validation"
        ),
        QaCheckItem(
            id = "multi_platform_ci",
            area = "RELEASE CI",
            title = "Signed Multi-APK & Non-Android Builds",
            status = QaStatus.EXTERNAL_CI,
            detail = "Android flavor APKs, iOS/iPadOS, Windows/macOS/Linux installers, and Next.js portal build externally"
        )
    )
}
