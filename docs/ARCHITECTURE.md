# OG Share — System Architecture Specification

> **Status**: Planning & Specification Update Only (`Approved` / `Proposed` / `Needs validation` — **no M2+ production code started**)
> **Branding Alignment**: Uses **OG Share** and **OSP** (OG Share Protocol), superseding earlier draft names (`NEXUS Share` / `NSP`).

## 1. Core Architectural Correction: Separate Installable Editions

OG Share is **one product ecosystem** sharing a unified protocol and core transfer engine, distributed as **distinct, separately packaged installable application editions** tailored to platform, OS version, and hardware capability.

> **Mandatory Override**: Android visual editions (**OG Share Premium**, **OG Share Performance**, **OG Share Compatibility**) are **NOT** treated as major visual-identity toggles inside a single universal APK. Users choose the appropriate edition through the OG Share website's intelligent download selector.

| Edition | Platform | Package / Bundle ID (Proposed) | Primary Visual Architecture | Target Hardware | Status |
| --- | --- | --- | --- | --- | --- |
| **OG Share Premium** | Android | `com.ogshare.app.premium` | Realistic GPU liquid glass, reflections, refraction, subtle chromatic edge effects | High-performance GPUs, Android 12+ (`AGSL`/Vulkan capable) | `Proposed` |
| **OG Share Performance** | Android | `com.ogshare.app.performance` | Neomorphism primary, lightweight glass, restrained blur, blue/cyan edge glow | Mid-range/entry-level (**Samsung Galaxy A14 5G** ref.) | `Approved` (current M1 baseline visual direction) |
| **OG Share Compatibility** | Android | `com.ogshare.app.compat` | Minimal GPU overhead, high-contrast flat/light-depth surfaces, efficient animations | Older/low-resource devices | `Proposed` |
| **OG Share for iOS / iPadOS** | Apple | `com.ogshare.apple` | Native-inspired liquid glass (verified against actual iOS SDK availability) | iPhone / iPad via App Store / TestFlight | `Platform restricted` |
| **OG Share for Windows** | Windows | `OGShare.Windows` (MSIX) | Windows-native Mica / Acrylic materials where supported | Windows 10/11 x64 & ARM64 | `Preview: local network only, unsigned (Electron)` |
| **OG Share for macOS** | macOS | `com.ogshare.macos` (DMG/App) | Native macOS material rendering & sidebar conventions | Apple Silicon / Intel macOS | `Preview: local network only, unsigned (Electron)` |
| **OG Share for Linux** | Linux | AppImage / Flatpak / DEB / RPM | Graceful transparency fallback across GNOME/KDE/Wayland/X11 | x64 / ARM64 Linux | `Preview: local network only, unsigned (Electron)` |
| **OG Share Web Portal** | Web | Static site in `web/` | Glass-style CSS & intelligent download selector | Chrome tested; Firefox and Safari not tested | `Implemented, not deployed` |

*(Note: Current M1 prototype package ID `com.aistudio.ogshare.kvrxnp` remains untouched until M2 edition-packaging authorization.)*

## 2. Shared Core vs. Platform Presentation

```text
+-------------------------------------------------------------------------+
|                    OG SHARE SHARED PRODUCT CORE                         |
|  OSP v1.0 Protocol | HyperSplit | HyperFlow | HyperResume | HyperMerge  |
|  HyperVerify (SHA-256) | Auth/Trust | Manifest | TransferTelemetry      |
+-------------------------------------------------------------------------+
            |                      |                       |
   +--------v--------+    +--------v--------+     +--------v--------+
   | Android Core    |    | Apple Core      |     | Desktop & Web   |
   | (Kotlin/Compose)|    | (Swift/Flutter*)|     | Renderers       |
   +-----------------+    +-----------------+     +-----------------+
    |  - Premium GPU       - iOS Liquid Glass      - Windows Mica
    |  - Performance Neo   - iPadOS Adaptive       - macOS Materials
    |  - Compatibility                             - Linux Fallback
                                                   - Web CSS Glass
```

`*` *Decision pending validation (`Needs validation`): Current M1 workspace on disk is native Android (Kotlin + Jetpack Compose). Cross-platform Flutter/Dart vs. KMP/shared-core strategy must be validated before M2 implementation starts.*

## 3. Infrastructure Separation

```text
[OG Share Website — static files]
   - Product portal, docs, demos, screenshots, release history
   - Intelligent platform detection & edition download selector
   - Fetches release metadata from GitHub Releases / Release API
   - NEVER acts as the primary large-file relay

[Signaling & Session Service — Dedicated Backend]
   - WebSocket session creation, QR/code matching, ephemeral key exchange
   - Capability negotiation, approval confirmation, TTL expiration

[Encrypted Transfer Relay — High-Bandwidth Infrastructure]
   - Optional fallback when direct LAN / P2P fails
   - Forwards end-to-end encrypted chunks with bounded buffers & backpressure
   - Zero-knowledge (no decryption keys), zero unnecessary retention
```

## 4. Current M1 Reality (Preserved Baseline)

Implemented today in this Android workspace (unchanged by this spec update):
- Single Android Jetpack Compose app (`com.aistudio.ogshare.kvrxnp`) with 5 tabs (`Discover`, `Library`, `Transfers`, `Sharing`, `Settings`).
- Performance-style Neomorphic AMOLED Dark + Light themes, restricted glass on bottom nav & 3 Islands (`Discover`, `Transfer`, `Sharing`).
- Real `NsdManager` mDNS discovery (`_ogshare._tcp.`), real pure-Kotlin ISO QR encoder, Photo Picker/SAF Library, Room + DataStore persistence, active HyperSplit chunk planner & SHA-256 HyperVerify digest tool.
- Automated unit & Robolectric tests passing.

See [FEATURE_PARITY_TRACKER.md](FEATURE_PARITY_TRACKER.md) and [ONLINE_STATUS.md](ONLINE_STATUS.md) for the current state.
