# OG Share — Device Compatibility & Installable Editions Matrix

> **Status**: Planning & Specification Update Only (**No new builds compiled in this turn**)

| Edition / Platform | Distribution Channel | Min OS | Architecture | Status |
| --- | --- | --- | --- | --- |
| **OG Share Premium** (Android) | Website / GitHub Releases APK (Play optional) | Android 12+ (`API 31+` / `AGSL` on `33+`) | `arm64-v8a` | `Not implemented` |
| **OG Share Performance** (Android) | Website / GitHub Releases APK (Play optional) | Android 8.0+ (`API 26+` target; M1 minSdk 24) | `arm64-v8a`, `armeabi-v7a` | `Build-only (M1 baseline)` |
| **OG Share Compatibility** (Android) | Website / GitHub Releases APK | Android 7.0+ (`API 24+`) | `arm64-v8a`, `armeabi-v7a` | `Not implemented` |
| **Samsung Galaxy A14 5G** (Ref. Device) | Target for **Performance** edition | Android 13–15 | `arm64-v8a` | `Not tested` (no physical hardware in cloud container) |
| **iOS / iPadOS** | App Store / TestFlight only *(no direct web sideload claim)* | TBD (`Needs validation`) | `arm64` | `Platform restricted` |
| **Windows** | MSIX / Installer / Portable | Windows 10/11 | `x64`, `ARM64` | `Not implemented` |
| **macOS** | Signed/Notarized DMG / App Bundle | TBD (`Needs validation`) | `arm64`, `x64` | `Not implemented` |
| **Linux** | AppImage / Flatpak / DEB / RPM | TBD (`Needs validation`) | `x64`, `arm64` | `Not implemented` |
| **Web Portal & Receiver** | Vercel (Next.js) | Modern evergreen browsers | Browser | `Not implemented` |

## Milestone Boundary Confirmation

- **M1 Baseline**: Preserved intact (`com.aistudio.ogshare.kvrxnp`, Robolectric/JVM tests passed previously).
- **M2–M15**: Not started. Awaiting explicit authorization.
