# OG Share v1.0.0 — Direct Install & Release Checklist

OG Share is distributed as an **unofficial, third-party, directly installable app** across Android, Windows, macOS, Linux, and iPhone/iPad via GitHub Releases and the `/web/` Download Centre. App store submission (Google Play / Apple App Store / Microsoft Store) is **not required**.

## Completed in This Project
- [x] **Android (`app/`):** `applicationId = "com.aistudio.ogshare.kvrxnp"`, `versionName = "1.0.0"`, custom adaptive icon, zero broad storage permissions, least-privilege `FileProvider`, `allowBackup="false"`, `usesCleartextTraffic="false"`, live TLS 1.3 LAN engine (Conscrypt verified), EdgeDrop Auto-Detect, and 87/87 tests passing.
- [x] **Desktop Core (`desktop/shared/`):** Zero-dependency OSP v1.0.0 TLS 1.3 LAN engine, EdgeDrop Auto-Detect, loopback-only UI (5/5 Node tests + UI smoke test passing).
- [x] **Windows, macOS & Linux (`desktop/windows/`, `desktop/macos/`, `desktop/linux/`):** Electron wrappers, `electron-builder` configs, and standalone launchers.
- [x] **iPhone & iPad (`apple/ios/`):** Universal SwiftUI iOS/iPadOS 17+ XcodeGen project with strict TLS 1.3 `Network.framework`, `CryptoKit` EC P-256 auth, zero-permission pickers, EdgeDrop Auto-Detect, and XCTest unit tests.
- [x] **Web Download Centre (`web/`):** Platform-aware static portal with direct sideload instructions and strict HTTPS GitHub Releases allowlist.
- [x] **GitHub Actions (`.github/workflows/build-and-release.yml`):** Multi-platform build, test, SHA-256 checksums, and release manifest workflow.
- [x] **Privacy Policy (`docs/PRIVACY_POLICY.md`):** Ready to host as an optional HTTPS reference.

## Remaining Direct-Release Steps
1. **Push & Verify CI:** Push latest commits to GitHub and confirm Windows, macOS, Linux, iOS, Android, and Web jobs complete cleanly.
2. **Android Signing Key (Recommended for Updates):** Add `RELEASE_KEYSTORE_BASE64`, `STORE_PASSWORD`, and `KEY_PASSWORD` in GitHub Secrets so every future sideloaded `.apk` update installs cleanly over older versions.
3. **Tag `v1.0.0`:** Push a `v1.0.0` Git tag to publish real installers and populate `releases.json` with verified GitHub Releases URLs and SHA-256 checksums.
4. **Deploy `/web/` to Vercel:** Set Root Directory to `web` and copy the published `releases.json` when ready.
5. **User Sideload Notes:**
   - **Android:** Install `.apk` and allow *Install unknown apps*.
   - **Windows:** Click *More info → Run anyway* in SmartScreen on unsigned builds.
   - **macOS:** Right-click the app → *Open* to bypass Gatekeeper on unsigned builds.
   - **Linux:** Run `chmod +x` on the `.AppImage` or install the `.deb`.
   - **iPhone/iPad:** Sideload the unsigned `.ipa` using AltStore, SideStore, or Sideloadly (7-day re-sign on free Apple IDs).
6. **Hardware QA & Online Relay:** Verify live LAN transfers across real devices on the same Wi-Fi, and connect Arena.ai whenever you are ready to enable online relay sharing.
