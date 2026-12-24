# OG Share — Feature Parity Tracker

> **Status Definitions**: `Planned` · `In development` · `Implemented` · `Unit tested` · `Integration tested` · `Device verified` · `Released` · `Unsupported` · `Platform restricted`
>
> *Compilation ≠ installation. Implementation ≠ verification. Simulation ≠ physical device test.*

| ID | Feature | Android Perf (M1 Base) | Android Prem | Android Compat | iOS/iPadOS | Windows | macOS | Linux | Web | Notes / Blockers |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| F01 | App Shell & 5 Main Tabs | Unit tested | Planned | Planned | Planned | Planned | Planned | Planned | Planned | Robolectric verified in M1 (`com.aistudio.ogshare.kvrxnp`) |
| F02 | Separate Installable Editions | Implemented (Registry/UI) | Planned | Planned | Platform restricted | Planned | Planned | Planned | Planned | Catalog & hardware recommendation active; Gradle flavor split awaits external CI (single-APK container rule) |
| F03 | Liquid Glass GPU Edition | Unsupported | Planned | Unsupported | Platform restricted | Planned (Mica) | Planned | Planned (fallback) | Planned (CSS) | Android Premium requires `AGSL`/GPU evaluation |
| F04 | Neomorphic Theme + Light / Accent / High Contrast | Unit tested | Planned | Planned | Planned | Planned | Planned | Planned | Planned | Approved palette `#080B12`..`#FF6474`, 4 accents, high contrast, thermal downgrade |
| F05 | 3 Islands & 14 Signature Animations | Unit tested | Planned | Planned | Planned | Planned | Planned | Planned | Planned | `OgStatusIsland` + `MotionPolicy` + `SignatureAnimationRegistry` (14 specs, Reduced Motion + thermal downgrade); system-wide overlay NOT implemented |
| F06 | Library (6 Independent Tabs) | Unit tested (Search/Sort/Grid/Preview/Multi-select) | Planned | Planned | Planned | Planned | Planned | Planned | Planned | Zero `READ_MEDIA_*` perms; Photo Picker + SAF + real `StatFs` storage card |
| F07 | Access Center (5 Groups) | Unit tested | Planned | Planned | Planned | Planned | Planned | Planned | Planned | `MEDIA`, `FILES`, `NEARBY`, `OTHER`, `PRIVACY` live audits + `ON_RESUME` refresh |
| F08 | Nearby Discovery (mDNS/NSD, QR, Manual, Radar) | Unit tested | Planned | Planned | Planned | Planned | Planned | Planned | Unsupported | `NearbyPeerRegistry` dedup/timeouts/alias rotation/blocking, `NearbyRadarView`, listen-only mode, manual IP validation; BLE hardware pending & not yet 2-device LAN tested |
| F09 | QR Code Encoder (ISO V1–V6) | Unit tested | Planned | Planned | Planned | Planned | Planned | Planned | Planned | Pure Kotlin; camera scanner planned M6 |
| F10 | OSP v1.0 13-Message Codec & Handshake | Unit tested | Planned | Planned | Planned | Planned | Planned | Planned | Planned | `OspFrameCodec` (13 types, 64KB cap, replay cache) + `OspHandshakeSession` (ECDSA, SAS, revocation) |
| F11 | TLS 1.3 Policy & Keystore Identity Keys | Unit tested | Planned | Planned | Planned | Planned | Planned | Planned | Planned | `AndroidKeystoreIdentityManager` (EC P-256) + `OspTlsConfig` (TLSv1.3-only); live sockets wire in M6 |
| F12 | Transport, Signaling Validator, Relay Contract & QR Turbo | Unit tested | Planned | Planned | Planned | Planned | Planned | Planned | Planned | `TcpTls13Transport`, `OspTransportSelector`, `wss://` validator, `QrTurboSessionManager`; QUIC pending; WebRTC and relay are covered by F29 |
| F13 | HyperSplit Planner (Offsets) | Unit tested | Planned | Planned | Planned | Planned | Planned | Planned | Planned | Active streaming planner in M1 |
| F14 | HyperVerify (SHA-256) | Unit tested | Planned | Planned | Planned | Planned | Planned | Planned | Planned | Active streaming verifier in M1 |
| F15 | HyperFlow Multi-Stream Engine | Unit tested | Planned | Planned | Planned | Planned | Planned | Planned | Planned | `HyperFlowEngine` (1–16 streams, retry backoff, pause/resume); 2-device benchmarks pending hardware |
| F16 | HyperResume & HyperMerge | Unit tested | Planned | Planned | Planned | Planned | Planned | Planned | Planned | `FileHyperResumeStore` + `StreamingHyperMergeEngine` (preflight, path confinement, SHA-256 atomic commit) |
| F17 | Live Transfer Intelligence + ETA | Unit tested | Planned | Planned | Planned | Planned | Planned | Planned | Planned | Wired to `HyperFlowEngine.telemetry`; Compact / Detailed / Advanced views |
| F18 | Phone-to-Phone Nearby UX | Unit tested | Planned | Planned | Planned | Unsupported | Unsupported | Unsupported | Unsupported | `NearbyAvatarStrip`, `QuickSendPeerDialog`, `IncomingOfferDialog`, `NearbySharePolicy`; iOS client pending |
| F19 | EdgeDrop Spatial Sessions | Unit tested | Planned | Planned | Planned | Planned | Planned | Planned | Unsupported | `EdgeDropCoordinator` + `EdgeDropSection` (software-coordinated; desktop receivers M10) |
| F20 | Desktop & Browser Bridge | Unit tested | Planned | Planned | Planned | Planned | Planned | Planned | Planned | `WebReceiverSessionManager` + `DesktopBridgeCatalog` + `DesktopBridgeSection`; native desktop & Next.js builds pending external CI |
| F21 | Group Rooms (Local Invite) | Unit tested | Planned | Planned | Planned | Planned | Planned | Planned | Planned | `GroupRoomCoordinator` RBAC (`Host`/`Co-Host`/`Sender`/`Viewer`) + Room/QR invites; live multi-device broadcast pending hardware |
| F22 | Universal Clipboard / Handoff | Unit tested | Planned | Planned | Planned | Planned | Planned | Planned | Planned | Opt-in only (`UniversalClipboardGuard` + `MediaHandoffValidator` + `ContinuitySection`); no background clipboard reading |
| F23 | Folder Sync / Automation / Smart Sharing | Unit tested | Planned | Planned | Planned | Planned | Planned | Planned | Planned | `FolderSyncPlanner`, `RemoteAccessGate`, `SmartSharingAdvisor` (local rules only), `AutomationCatalog`, `NfcAdapter` check; cloud relay server & NFC tap pending |
| F24 | Vercel Intelligent Download Centre | Unit tested (Selector) | — | — | — | — | — | — | Spec Ready | `DownloadCentreSelector` + `ReleaseFeedValidator` + `ReleaseCentreSection` + `VERCEL_DOWNLOAD_CENTRE.md`; live Vercel/GitHub deployment pending external CI |
| F25 | OG TapConnect (Phone↔Phone & Phone↔PC) | Unit tested | Planned | Planned | Planned | Planned | Planned | Planned | Unsupported | `TapConnectCoordinator`, `TapConnectNdefCodec`, `OgTapConnectNfcReader`; physical NFC tap testing pending hardware |
| F26 | Brand Experience Engine | Unit tested | Planned | Planned | Planned | Planned | Planned | Planned | Planned | Honest manufacturer-inspired OG Share UI styles (`Samsung`/`Apple`/`Pixel`/`OPPO`/`Vivo`/`Xiaomi`/`Generic`); not native OS animations |
| F27 | OG Gravity Magnetic Drag-to-Share | Unit tested | Planned | Planned | Planned | Planned | Planned | Planned | Unsupported | `OgGravityCoordinator` + `OgGravityPad`; real nearby peers only, clean cancel restore |
| F28 | Coordinated 7-Stage Animation & OG Motion | Unit tested | Planned | Planned | Planned | Planned | Planned | Planned | Planned | `CoordinatedAnimationEngine` (strict real-state gating) + `OgMotionCatalog` (17 primitives, `Low`/`Balanced`/`Cinematic`) |
| F29 | Online Sharing (sessions, rooms, relay, remote access) | Unit tested | Planned | Planned | Planned | Planned | Planned | Planned | Integration tested | Backend, Android client and browser client implemented; not deployed or device verified. Details in `ONLINE_STATUS.md` |
