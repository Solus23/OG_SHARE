# OG Share — UI/UX & Website Download Centre Specification

> **Status**: Planning & Specification Update Only (**No production code modified**)

## 1. Navigation & Core Destinations (Consistent Across All Editions)

1. **Discover** — Nearby radar, real mDNS/BLE/NSD peers, device identity, QR Turbo entry point, manual pairing URI/code.
2. **Library** — Six independent tabs: **Photos**, **Videos**, **Files**, **Audio**, **Recent**, **Favorites**, plus Access Center links.
3. **Transfers** — HyperSplit/HyperFlow dashboard, active queue, history, manifest & SHA-256 verification, and **three Live Transfer Intelligence views**.
4. **Sharing** — Group rooms, invitations, incoming receiver approval sheet, **EdgeDrop** spatial drag session coordinator, Universal Clipboard.
5. **Settings** — Appearance, Access Center, Devices & Trust, Privacy & Security, Performance, Advanced & Protocol Viewer, Edition Info / Updates.

## 2. Live Transfer Intelligence Views (Mandatory — M7/M13)

### A. Compact Monitoring (Transfer Island)
- Transfer status, overall progress, smoothed effective speed, remaining bytes, EWMA ETA, active stream count, direct vs. relay badge.
- Tap expands inline to stream list.

### B. Detailed Monitoring (Transfers Screen)
- Per-stream cards/rows: Stream ID, assigned Chunk ID, individual throughput, bytes transferred, chunk progress bar, state (`Active`, `Idle`, `Waiting`, `Retrying`, `Failed`, `Completed`), retry count, connection health badge.

### C. Advanced Monitoring (Diagnostics Drawer/Pane)
- Live throughput graph (real samples only), combined effective / average / peak speed, network quality indicator, active vs. idle stream counts, retry/failure event log, transport type (`QUIC`, `TCP+TLS 1.3`, `WebRTC`, `Relay`), chunk scheduling timeline.

## 3. Three Islands & Signature Animations

- **Transfer Island**, **Discover Island**, **Sharing Island** — dynamic inline and floating in-app presentations. System-wide Android overlay requires explicit future permission work and is **not** claimed in M1.
- Signature animations (`OG Gravity`, `Nearby Radar`, `Connection Convergence`, `Aurora Link/Wave/Stream`, `HyperSplit`, `HyperFlow`, `HyperMerge`, `HyperVerify`, `EdgeDrop Arrival`, `Group Aurora`, `Transfer Completion`, `Island Morph`) must strictly mirror real engine states and honor Reduced Motion.

## 4. Official Website — Intelligent Download Centre (Vercel)

Required pages:
1. Homepage, Features, Platform pages (`Android`, `iOS/iPadOS`, `Windows`, `macOS`, `Linux`), Demonstrations, Real Screenshots, Animations, **Intelligent Download Centre**, Documentation, Getting Started, Installation, Privacy, Security, Compatibility, Troubleshooting, Release Notes, Developer Docs, Browser Receiver.

Download Centre UX rules:
- **Auto-detect** OS, browser, architecture hints where reliably exposed.
- **Honestly disclose** when browser privacy prevents GPU/device inspection — prompt manual selection.
- **Recommend** best edition with clear human-readable reasoning (e.g., *Android mid-range → OG Share Performance*).
- **Never hide alternatives**: Full manual selector always exposes all 3 Android editions, iOS/iPadOS channels (App Store/TestFlight only — no sideload claim), Windows, macOS, Linux packages, and Web Receiver.
- **Verified artifacts only**: Display `"Coming soon"` / `"Build not yet published"` until real artifact URL + SHA-256 exist.
- **Screenshot honesty**: Clearly label any conceptual mockup until native screenshots are captured from real builds.
