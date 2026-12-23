package com.example.core.edition

/**
 * Strongly-typed catalog of OG Share's separately packaged installable editions.
 * All editions share the exact same OSP v1.0 protocol and transfer engine — zero
 * artificial feature locks between Android Premium, Performance, and Compatibility.
 */
enum class EditionId(val slug: String) {
    ANDROID_PREMIUM("android-premium"),
    ANDROID_PERFORMANCE("android-performance"),
    ANDROID_COMPATIBILITY("android-compat"),
    IOS_IPADOS("ios-ipados"),
    WINDOWS("windows"),
    MACOS("macos"),
    LINUX("linux"),
    WEB_RECEIVER("web-receiver")
}

enum class VisualEditionProfile {
    PREMIUM_LIQUID_GLASS,
    PERFORMANCE_NEOMORPHIC,
    COMPATIBILITY_LIGHTWEIGHT,
    PLATFORM_NATIVE
}

data class OgEditionSpec(
    val id: EditionId,
    val displayName: String,
    val platform: String,
    val packageId: String,
    val minOs: String,
    val architectures: List<String>,
    val packageFormat: String,
    val visualProfile: VisualEditionProfile,
    val visualSummary: String,
    val targetHardware: String,
    val requiredCapabilities: List<String>,
    val releaseStatus: String,
    val migrationNote: String
)

object OgEditionRegistry {

    const val CURRENT_BASELINE_EDITION_ID = "android-performance"

    val allEditions: List<OgEditionSpec> = listOf(
        OgEditionSpec(
            id = EditionId.ANDROID_PREMIUM,
            displayName = "OG Share Premium",
            platform = "Android",
            packageId = "com.ogshare.app.premium",
            minOs = "Android 12 (API 31+)",
            architectures = listOf("arm64-v8a"),
            packageFormat = "APK / AAB",
            visualProfile = VisualEditionProfile.PREMIUM_LIQUID_GLASS,
            visualSummary = "GPU liquid glass, layered reflections, subtle edge depth (AGSL on API 33+)",
            targetHardware = "High-performance Android phones & tablets with capable GPUs",
            requiredCapabilities = listOf("OpenGL ES 3.2", "AGSL optional (API 33+)", "Non-low-RAM"),
            releaseStatus = "Build not yet published (separate APK planned)",
            migrationNote = "Uses its own package ID. Switching from Performance installs a separate app with sandboxed storage."
        ),
        OgEditionSpec(
            id = EditionId.ANDROID_PERFORMANCE,
            displayName = "OG Share Performance",
            platform = "Android",
            packageId = "com.ogshare.app.performance",
            minOs = "Android 8.0 (API 26+)",
            architectures = listOf("arm64-v8a", "armeabi-v7a"),
            packageFormat = "APK / AAB",
            visualProfile = VisualEditionProfile.PERFORMANCE_NEOMORPHIC,
            visualSummary = "Neomorphism primary, restrained glass islands & bottom dock, crisp blue/cyan glow",
            targetHardware = "Entry-level & mid-range Android devices (Samsung Galaxy A14 5G reference)",
            requiredCapabilities = listOf("OpenGL ES 3.0"),
            releaseStatus = "M1–M16 Android Core active in this dev build (com.aistudio.ogshare.kvrxnp)",
            migrationNote = "Current baseline edition. Preserves full OSP v1.0 & HyperFlow feature parity."
        ),
        OgEditionSpec(
            id = EditionId.ANDROID_COMPATIBILITY,
            displayName = "OG Share Compatibility",
            platform = "Android",
            packageId = "com.ogshare.app.compat",
            minOs = "Android 7.0 (API 24+)",
            architectures = listOf("arm64-v8a", "armeabi-v7a"),
            packageFormat = "APK",
            visualProfile = VisualEditionProfile.COMPATIBILITY_LIGHTWEIGHT,
            visualSummary = "Minimal GPU overhead, accessible high-contrast surfaces, efficient animations",
            targetHardware = "Older or memory-constrained Android devices",
            requiredCapabilities = listOf("Standard Android Canvas / Hardware UI"),
            releaseStatus = "Build not yet published (separate APK planned)",
            migrationNote = "Uses its own package ID. Full protocol compatibility with Premium & Performance."
        ),
        OgEditionSpec(
            id = EditionId.IOS_IPADOS,
            displayName = "OG Share for iOS & iPadOS",
            platform = "Apple",
            packageId = "com.ogshare.apple",
            minOs = "TBD (Needs SDK validation)",
            architectures = listOf("arm64"),
            packageFormat = "App Store / TestFlight",
            visualProfile = VisualEditionProfile.PLATFORM_NATIVE,
            visualSummary = "Native-inspired liquid glass, compact iOS tab bar & public SDK materials",
            targetHardware = "iPhone and iPad via supported Apple channels only",
            requiredCapabilities = listOf("Public Apple SDK materials"),
            releaseStatus = "Coming soon (Apple signing required)",
            migrationNote = "No direct website sideloading claimed outside Apple distribution rules."
        ),
        OgEditionSpec(
            id = EditionId.WINDOWS,
            displayName = "OG Share for Windows",
            platform = "Windows",
            packageId = "OGShare.Windows",
            minOs = "Windows 10 / 11",
            architectures = listOf("x64", "ARM64"),
            packageFormat = "MSIX / Installer",
            visualProfile = VisualEditionProfile.PLATFORM_NATIVE,
            visualSummary = "Windows-native Mica/Acrylic materials, tray & EdgeDrop desktop zones",
            targetHardware = "Windows PCs & tablets",
            requiredCapabilities = listOf("Windows Desktop Bridge"),
            releaseStatus = "Coming soon",
            migrationNote = "Standalone desktop installer; pairs via LAN mDNS or QR Turbo."
        ),
        OgEditionSpec(
            id = EditionId.MACOS,
            displayName = "OG Share for macOS",
            platform = "macOS",
            packageId = "com.ogshare.macos",
            minOs = "TBD (Needs validation)",
            architectures = listOf("arm64", "x64"),
            packageFormat = "DMG / App Bundle",
            visualProfile = VisualEditionProfile.PLATFORM_NATIVE,
            visualSummary = "Native macOS material rendering, compact sidebar & Finder workflows",
            targetHardware = "Apple Silicon & Intel Macs",
            requiredCapabilities = listOf("Notarized bundle / macOS sandbox"),
            releaseStatus = "Coming soon",
            migrationNote = "Requires macOS CI runner and Developer ID signing."
        ),
        OgEditionSpec(
            id = EditionId.LINUX,
            displayName = "OG Share for Linux",
            platform = "Linux",
            packageId = "org.ogshare.linux",
            minOs = "TBD (Needs validation)",
            architectures = listOf("x64", "arm64"),
            packageFormat = "AppImage / Flatpak / DEB / RPM",
            visualProfile = VisualEditionProfile.PLATFORM_NATIVE,
            visualSummary = "Configurable theme with graceful solid/translucent compositor fallback",
            targetHardware = "GNOME, KDE, Wayland & X11 desktops",
            requiredCapabilities = listOf("Desktop compositor fallback"),
            releaseStatus = "Coming soon",
            migrationNote = "Does not assume identical blur support across all Linux DEs."
        ),
        OgEditionSpec(
            id = EditionId.WEB_RECEIVER,
            displayName = "OG Share Web Receiver",
            platform = "Web",
            packageId = "web.ogshare.portal",
            minOs = "Modern evergreen browsers",
            architectures = listOf("Browser"),
            packageFormat = "Web App (Vercel)",
            visualProfile = VisualEditionProfile.PLATFORM_NATIVE,
            visualSummary = "Responsive CSS glass with solid fallback & intelligent download selector",
            targetHardware = "Desktop & mobile browsers (WebRTC DataChannel planned)",
            requiredCapabilities = listOf("Modern browser security sandbox"),
            releaseStatus = "Coming soon (separate Vercel repo)",
            migrationNote = "Browser receiver cannot replace native OS background transfers."
        )
    )

    val androidEditions: List<OgEditionSpec> = allEditions.filter { it.platform == "Android" }

    fun findById(id: EditionId): OgEditionSpec = allEditions.first { it.id == id }
}
