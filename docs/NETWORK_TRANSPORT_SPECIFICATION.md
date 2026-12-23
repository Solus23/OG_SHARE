# OG Share — Network Transport Specification & Repository Evaluation

> **Status**: M6 Android Core implemented (`OspTransportAdapter`, `OspTransportSelector`, `OspLengthPrefixedCodec`, `TcpTls13Transport`, `QrTurboSessionManager`). Native QUIC remains `Proposed`. Online connections use WebRTC (`io.github.webrtc-sdk:android`) and an encrypted relay over OkHttp WebSockets; see [ONLINE_PROTOCOL.md](ONLINE_PROTOCOL.md).

## 1. Unified Transport Interface

HyperFlow interacts strictly through a transport-agnostic adapter contract:
1. **QUIC** (`Proposed`): Multiplexed encrypted streams over UDP; ideal for high-speed LAN & lossy mobile links.
2. **TCP + TLS 1.3** (`Proposed`): Broadest LAN compatibility across Android, desktop, and restrictive NATs.
3. **WebRTC DataChannels** (`Implemented` in `core/online/`): direct online connections between phones and browsers.
4. **Encrypted Relay** (`Implemented` in `core/online/` and `backend/`): Optional zero-knowledge fallback when direct NAT traversal / firewall rules block peer connectivity.

*Honesty constraint*: OG Share does **not** guarantee direct P2P connectivity across every symmetric NAT, carrier-grade NAT, or corporate firewall.

## 2. QR Turbo & Connection-Code Flow

1. Host creates short-lived session via Signaling Service (or local LAN IP when offline).
2. Host generates QR / manual code containing **only**: protocol version, temporary session ID, expiry timestamp, one-time token, ephemeral public-key fingerprint/hint, connection hints.
3. Scanner validates expiry, fetches endpoint hints, and initiates mutually authenticated handshake.
4. Both peers confirm verification code / explicit receiver approval.
5. Transport negotiates (`Direct` preferred → `Encrypted Relay` fallback with disclosure).
6. HyperFlow begins concurrent chunk transmission.

## 3. Open-Source Transport Reference Evaluation Table

Verified against public search metadata on `2026-12-23`. None of the projects below were copied or added as dependencies.

| Repository | Verified URL / Identity | License | Maintenance / Notes | Decision |
| --- | --- | --- | --- | --- |
| **aria2** | `https://github.com/aria2/aria2` (verified) | **GPL-2.0** (with OpenSSL exception) | Widely packaged C++ multi-source downloader; sporadic upstream cadence | **Reference only** — Study segmented recovery; **do not embed** (strong GPL-2.0 copyleft incompatible with arbitrary app-store packaging) |
| **libdatachannel** | `https://github.com/paullouisageneau/libdatachannel` (verified) | **MPL-2.0** (v0.18+; older LGPL-2.1+) | Actively maintained standalone C/C++ WebRTC DataChannels + WebSocket library | **Candidate dependency (M6/M10)** — Evaluate FFI bindings for desktop/mobile WebRTC DataChannels |
| **Android-TurboDL** | `https://github.com/Aniyann/Android-TurboDL` (**Not found / unverified**) | Unknown | Exact URL returned no active public index results | **Rejected until verified** — Require valid URL, source audit, and license before evaluation |
| **Shardrop** | `https://github.com/Shardrop` (**Unverified**; likely confused with **ShareDrop**) | Unknown | Public WebRTC AirDrop-style tool is commonly named *ShareDrop* | **Needs validation** — Confirm exact intended repository & license |
| **PonsWarp** | `https://github.com/PonsWarp` (**Not found / unverified**) | Unknown | No widely indexed public repository matched this identifier | **Rejected until verified** — Do not assume availability |
| **quic-send** | `https://github.com/quic-send` (**Ambiguous**; e.g., `maxomatic458/quic-send` exists) | Needs validation | Confirm exact owner, active commits, and license | **Needs validation** — Inspect exact repo before citing design patterns |
| **falcon** | `https://github.com/falcon-downloader/falcon` (**Not found / unverified**) | Unknown | Exact URL returned no active public index results | **Rejected until verified** — Prefer original OG Share HyperFlow scheduler |

> **Engineering Principle**: Prefer original OG Share implementations written to the OSP v1.0 contract over blindly combining unverified repositories.
