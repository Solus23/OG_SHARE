# OG Share — Vercel Intelligent Download Centre & Production Release Blueprint (M15)

> **Architecture Boundary**: **Vercel** hosts the official website and intelligent download selector **ONLY**. It must **never** host WebSocket signaling servers, TURN relays, or large-file transfer traffic (enforced in Android by `SignalingEndpointValidator`).

> **Status**: the site in `web/` is static HTML, not Next.js. It includes the browser version of OG Share at `/connect` and reads releases and server health from the online server when one is configured. Deployment steps are in [DEPLOYMENT.md](DEPLOYMENT.md).

## 1. Intelligent Auto-Detection & Recommendation

The web selector mirrors `com.example.core.release.DownloadCentreSelector` while always keeping a manual override picker accessible:

| Detected Environment | Recommended Edition | Distribution Channel |
| --- | --- | --- |
| Android 12+ (API 31+), capable GPU, non-low-RAM | `android-premium` | Signed APK / AAB via GitHub Releases |
| Android 8.0+ (API 26+) balanced/mid-range | `android-performance` | Signed APK / AAB via GitHub Releases |
| Android < 8.0 or low-RAM | `android-compat` | Signed lightweight APK via GitHub Releases |
| iOS / iPadOS | `ios-ipados` | Apple App Store / TestFlight only |
| Windows 10/11 | `windows` | Signed MSIX / EXE via GitHub Releases |
| macOS 13+ | `macos` | Signed & notarized Universal DMG |
| Linux | `linux` | AppImage / Flatpak / DEB / RPM |
| Unknown / zero-install | `web-receiver` | Browser Web Receiver session |

## 2. GitHub Releases JSON Feed Contract

Only HTTPS assets hosted on `github.com`, `api.github.com`, or `objects.githubusercontent.com` are accepted (`ReleaseFeedValidator`):

```json
{
  "version": "1.0.0",
  "protocol": "OSP/1.0",
  "publishedAt": "2026-12-23T00:00:00Z",
  "assets": [
    {
      "editionId": "android-performance",
      "fileName": "og-share-performance-1.0.0.apk",
      "url": "https://github.com/<org>/<repo>/releases/download/v1.0.0/og-share-performance-1.0.0.apk",
      "sha256": "<64-hex-lowercase-digest>",
      "sizeBytes": 0
    }
  ]
}
```

## 3. External CI Release Checklist (Outside Single-APK Container)

1. Configure separate signed Android package IDs (`com.ogshare.app.premium`, `com.ogshare.app.performance`, `com.ogshare.app.compat`) in the dedicated release branch — never inside the single-APK AI Studio build.
2. Run physical-device QA on reference Samsung Galaxy A14 5G plus multi-OEM devices (LAN mDNS, BLE, NFC, thermals, battery).
3. Publish signed artifacts with matching `.sha256` sidecar files to GitHub Releases.
4. Deploy the website with the deploy workflow ([DEPLOYMENT.md](DEPLOYMENT.md)).
5. Configure strict response headers (`X-Content-Type-Options: nosniff`, `Referrer-Policy: no-referrer`, `X-Frame-Options: DENY`, CSP) on the portal.
