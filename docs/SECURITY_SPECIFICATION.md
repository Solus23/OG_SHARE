# OG Share — Security Specification (OWASP MASVS / MASTG Aligned)

> **Status**: M1–M5 Android Core controls implemented (M6–M14 live transport/relay/QA controls remain `Proposed`)
> **Verification Standards**:
> - [OWASP MASVS](https://github.com/OWASP/masvs) (CC BY-SA 4.0 — verified)
> - [OWASP MASTG](https://github.com/OWASP/mastg) (CC BY-SA 4.0 — verified)

## 1. Current M1–M5 Security Controls (Implemented)

- Zero broad storage permissions (`READ_EXTERNAL_STORAGE`, `READ_MEDIA_IMAGES`, `READ_MEDIA_VIDEO`, `REQUEST_INSTALL_PACKAGES`, `SYSTEM_ALERT_WINDOW`).
- Android Photo Picker & SAF persistable read URIs only.
- `NEARBY_WIFI_DEVICES` scoped with `neverForLocation`.
- Safe filename sanitizer (`OspProtocol.sanitizeFileName`) blocking path traversal, null bytes, and reserved filesystem symbols.
- `SecureRandom` ephemeral pairing tokens and room codes; zero permanent secrets in discovery (`NearbyPeerRegistry.sanitizeDiscoveryAttributes`).
- Streaming SHA-256 (`HyperVerify`) verification.
- **M5**: `AndroidKeystoreIdentityManager` non-exportable EC P-256 key + rotation; `OspFrameCodec` (13 frame types, 64 KB cap, version check, clock-skew check, `SeenNonceCache` replay defense); `OspHandshakeSession` (mutual ECDSA signatures, constant-time 6-digit SAS verification, revocation gate); `OspTlsConfig` (`TLSv1.3`-only policy, zero plaintext fallback); Room `Migration(1,2)` storing peer fingerprint & SAS verification status.

## 2. Planned M6–M14 Security Requirements (`Proposed`)

- **Transport Encryption**: TLS 1.3 (or QUIC native TLS 1.3 / WebRTC DTLS-SRTP) on every transfer mode (`Turbo`, `Balanced`, `Compatibility`). No plaintext fallback.
- **Device Identity & Key Storage**: Android Keystore / iOS Keychain / Windows DPAPI / macOS Keychain / Linux Secret Service. Never store private keys in source code, `DataStore`, or `SharedPreferences`.
- **Mutual Authentication & Approval**: Short-lived verification codes + mandatory explicit receiver approval for unknown peers.
- **Trust Revocation**: Immediate local revocation stops future auto-accept and closes active sessions.
- **Relay Security**: Zero-knowledge E2EE chunk payloads, per-IP rate limiting, strict TTL expiration, abuse protection, no unnecessary retention.
- **Storage Safety**: Free-space preflight check before HyperMerge, atomic temp-to-final move only after SHA-256 passes, isolated temp directory cleanup on failure.
- **Privacy**: No silent clipboard monitoring, no automatic cloud media upload, consent required before any optional AI cloud processing.
- **Protocol Validation**: Reject oversized, malformed, replayed, or incompatible-version OSP frames immediately.
