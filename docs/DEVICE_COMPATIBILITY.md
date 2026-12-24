# OG Share — Device Compatibility & Installable Editions Matrix

> **Status**: Planning & Specification Update Only (**No new builds compiled in this turn**)

| Edition / Platform | Distribution Channel | Min OS | Architecture | Status |
| --- | --- | --- | --- | --- |
| **OG Share Premium** (Android) | Website / GitHub Releases APK (Play optional) | Android 12+ (`API 31+` / `AGSL` on `33+`) | `arm64-v8a` | `Not implemented` |
| **OG Share Performance** (Android) | Website / GitHub Releases APK (Play optional) | Android 8.0+ (`API 26+` target; M1 minSdk 24) | `arm64-v8a`, `armeabi-v7a` | `Build-only (M1 baseline)` |
| **OG Share Compatibility** (Android) | Website / GitHub Releases APK | Android 7.0+ (`API 24+`) | `arm64-v8a`, `armeabi-v7a` | `Not implemented` |
| **Samsung Galaxy A14 5G** (Ref. Device) | Target for **Performance** edition | Android 13–15 | `arm64-v8a` | `Not tested` (no physical hardware in cloud container) |
| **iOS / iPadOS** | Unsigned `.ipa`, installed with a sideloading tool | See `apple/ios/project.yml` | `arm64` | `Preview: local network only; built and unit tested in CI, not tested on a device` |
| **Windows** | Unsigned installer / portable `.exe` | Windows 10/11 | `x64` | `Preview: local network only; built in CI, not tested on a PC` |
| **macOS** | Unsigned DMG / ZIP | TBD (`Needs validation`) | `arm64` (DMG and ZIP), `x64` (ZIP) | `Preview: local network only; not tested on a Mac` |
| **Linux** | AppImage / DEB | TBD (`Needs validation`) | `x64` | `Preview: local network only; built in CI, not tested on a PC` |
| **Web Portal & Receiver** | Static site, free Cloudflare plan | Chrome tested; Firefox and Safari not tested | Browser | `Implemented, not deployed` |

## Milestone Boundary Confirmation

- **M1 Baseline**: Preserved intact (`com.aistudio.ogshare.kvrxnp`, Robolectric/JVM tests passed previously).
- **M2–M15**: Not started. Awaiting explicit authorization.
