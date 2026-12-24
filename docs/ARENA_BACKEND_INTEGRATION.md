# OG Share — Arena.ai Online Backend Integration Boundary

> **Status**: the online backend, Android client and browser client are implemented and tested in CI. Nothing is deployed. See [ONLINE_STATUS.md](ONLINE_STATUS.md) for what was tested, [ONLINE_PROTOCOL.md](ONLINE_PROTOCOL.md) for the protocol and [DEPLOYMENT.md](DEPLOYMENT.md) for hosting.
>
> **Separation rule**: AI Studio owns the app, its UI and everything offline. Arena.ai owns `backend/`, `web/online/` and `core/online/`. Offline sharing never depends on the server.

## 1. Ready Offline / Local (Implemented in This Repo)
- Direct LAN mDNS/NSD discovery, QR pairing, manual IP:port endpoints, and `PhysicalCapabilityDetector`.
- Foreground-only NFC ReaderMode introduction (`OgTapConnectNfcReader` + `TapConnectNdefCodec`) strictly initiating **OG Secure** handshakes.
- Mutual EC P-256 identity keys (Android Keystore), 6-digit SAS, `SeenNonceCache`, TLS 1.3-only `TcpTls13Transport`, `HyperSplit` / `HyperFlow` / `HyperResume` / `HyperMerge` / `HyperVerify`.
- `EdgeDropCoordinator` (bidirectional `Phone → PC` / `PC → Phone`, 6 zones), `OgGravityCoordinator`, `GroupRoomCoordinator` RBAC, opt-in `UniversalClipboardGuard`, `MediaHandoffValidator`, `FolderSyncPlanner`, `RemoteAccessGate`.

## 2. Online Integration Points

| Where | Purpose |
| --- | --- |
| `core/online/OnlineController.kt` | Single entry point for the app. Connects only while Online Mode is on and an address is set |
| `OgShareViewModel` (`onlineSession`, `onlineModeState`, `relayStatus`, `runOnline`) | State and actions for the UI |
| `ui/screens/OnlineModeSection.kt`, `OnlineSessionSection.kt` | Online cards on the Sharing screen |
| `OG_ONLINE_SERVER_URL` (build environment) | Server built into the app; empty by default |

## 3. Security Rules for the Shared Interfaces

| Interface / File | Purpose | Rules That Must Hold |
| --- | --- | --- |
| `core/transport/SignalingProtocol.kt` | Online peer discovery & SDP/ICE/OSP introduction signaling | Must use `wss://` only; never host on `*.vercel.app`; authenticate envelopes with ephemeral tokens |
| `core/transport/SignalingProtocol.kt` (`UnconfiguredEncryptedRelayClient`) | Optional E2EE fallback relay when direct P2P NAT traversal fails | Zero-knowledge relay (ciphertext chunks only); server never sees private keys or plaintext filenames |
| `core/ecosystem/EcosystemFeatures.kt` (`CloudRelayDeploymentPolicy`) | Custom relay endpoint validation | Enforces `wss://` and blocks loopback/private/metadata SSRF IPs |
| `core/bridge/DesktopAndWebBridge.kt` (`WebReceiverSessionManager`) | Browser Web Receiver session token & strict header contract | 96-bit tokens, constant-time verify, `nosniff`, `no-referrer`, `no-store`, `DENY`, restrictive CSP |
| `core/release/DownloadCentreSelector.kt` (`ReleaseFeedValidator`) | Vercel Download Centre GitHub Releases JSON feed | HTTPS GitHub Releases allowlist only + 64-hex SHA-256 verification |

## 4. Non-Negotiable Constraints
1. Online failures must never break offline two-device sharing (no internet, no router, no third device).
2. Vercel hosts the website & download selector **only** — never WebSocket signaling or large-file relays.
3. All transfers routed through Arena.ai relays must remain end-to-end encrypted under **OG Secure**.
