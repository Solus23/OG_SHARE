# Security & Privacy Baseline — OG Share

- **Least-Privilege Android Permissions**:
  - Zero `READ_EXTERNAL_STORAGE`, `READ_MEDIA_IMAGES`, `READ_MEDIA_VIDEO`, `REQUEST_INSTALL_PACKAGES`, or `SYSTEM_ALERT_WINDOW`.
  - Uses Android Photo Picker (`PickMultipleVisualMedia`) and Storage Access Framework (`OpenMultipleDocuments`) with persistable read URI grants.
  - `NEARBY_WIFI_DEVICES` uses `android:usesPermissionFlags="neverForLocation"`.
- **Safe Filename Handling**: `OspProtocol.sanitizeFileName` strips directory traversal sequences, control characters, and reserved filesystem characters.
- **No Secrets in Source or Discovery**: Device IDs are non-secret random UUIDs; room codes and pairing tokens use `java.security.SecureRandom`.
- **Integrity Verification**: Streaming SHA-256 (`HyperVerify`) verifies files without exhausting heap memory.
- **Hardware-Backed Device Identity (M5)**: `AndroidKeystoreIdentityManager` keeps EC P-256 (`SHA256withECDSA`) private keys non-exportable inside `AndroidKeyStore`; only SHA-256 public-key fingerprints are exposed or stored.
- **OSP v1.0 Handshake & Replay Protection (M5)**: `OspFrameCodec` enforces 13 versioned frame types, 64 KB frame cap, `1.x` major version check, 120s clock-skew check, and bounded `SeenNonceCache`. `OspHandshakeSession` performs mutual ECDSA verification, 6-digit SAS derivation (constant-time compare), and immediate revocation rejection.
- **TLS 1.3 Policy (M5)**: `OspTlsConfig` restricts sockets strictly to `TLSv1.3` with modern AEAD cipher suites (no plaintext fallback or legacy TLS downgrade). Live TCP+TLS 1.3 / QUIC / WebRTC sockets wire in **M6**.
- **Online Sharing**: files, file names and connection details are encrypted end to end with AES-256-GCM. Keys come from a signed ephemeral P-256 exchange and never reach the server. Sending needs an invitation link, a saved device or a confirmed six-digit code. See [ONLINE_PROTOCOL.md](ONLINE_PROTOCOL.md), including what the server can see. The online code has not had an independent security review.
