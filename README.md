# OG Share

**OG Share** is an independent, local-first universal file-sharing ecosystem.

This repository currently hosts **Milestone 1 (M1)** of the **native Android application** built with Kotlin, Jetpack Compose, Material 3, Room, DataStore, and Moshi.

## What Is Implemented in M1

- **Approved Visual Identity**: Neomorphic AMOLED Dark (`#080B12` Void, `#151F30` Surface, `#287BFF` Electric Blue, `#29D9F2` Cyan) + separate Light theme, custom `Plus Jakarta Sans` / `Inter` / `JetBrains Mono` typography, custom adaptive launcher icon, and restricted glass chrome for Bottom Navigation and the **Three Islands** (`Discover`, `Transfer`, `Sharing`).
- **5 Navigation Destinations**: Discover, Library (6 sections), Transfers, Sharing, Settings (6 sections).
- **Real Platform Integrations**:
  - Zero-permission Android Photo Picker & Storage Access Framework (`OpenMultipleDocuments`) with Coil thumbnails.
  - Real `NsdManager` mDNS LAN discovery (`_ogshare._tcp.local`).
  - Pure Kotlin ISO/IEC 18004 QR Code encoder for real scannable pairing & room invite codes.
  - Active **HyperSplit** chunk offset planner & **HyperVerify** streaming SHA-256 verifier persisted as OSP v1.0.0 JSON manifests in Room.
- **No Fake Data**: No fabricated nearby peers, no fake transfer progress, no bundled mock library files.

See `/docs/` for architecture, OSP protocol specification, security posture, and device compatibility.

## Online Sharing

Devices on different networks can share through a link, QR code or room code. Files go directly between devices when possible and otherwise through a relay that sees only encrypted data. Offline sharing works without it.

- `backend/`: signaling, encrypted relay and API (Node.js)
- `web/`: download page and the browser version of OG Share
- `app/src/main/java/com/example/core/online/`: Android client

To try it locally with Node 22.18 or newer: `cd backend && npm ci && npm run dev`, then open <http://localhost:8787/connect> in two browser windows.

The online services are not deployed yet. See [what was tested](docs/ONLINE_STATUS.md), [the protocol](docs/ONLINE_PROTOCOL.md) and [deployment](docs/DEPLOYMENT.md).
