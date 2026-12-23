# OG Share — Transfer Protocol Specification (OSP v1.0)

> **Status**: M5 implemented on Android (`OspFrameCodec` registers all 13 frame types; `OspHandshakeSession` implements `HELLO` → `CAPABILITIES` → `CONNECT_REQUEST` → `AUTH_CHALLENGE` → `AUTH_ACCEPT` → `SESSION_CLOSE`). Live transfer framing (`TRANSFER_OFFER`–`TRANSFER_COMPLETE`) wires in **M6–M7**.

## 1. Protocol Message Types (OSP v1.0 Envelope)

All messages are versioned, transport-independent frames validated against strict schemas (malformed messages rejected immediately):

| Message Type | Purpose | Direction | Milestone |
| --- | --- | --- | --- |
| `HELLO` | Protocol version, ephemeral public key hint, temporary session ID | Both | M5 |
| `CAPABILITIES` | Supported transports (`QUIC`, `TCP_TLS13`, `WEBRTC_DC`, `RELAY`), max streams, chunk sizes | Both | M5 |
| `CONNECT_REQUEST` | Request authenticated session establishment | Sender → Receiver | M5 |
| `AUTH_CHALLENGE` | Nonce challenge for peer identity signature verification | Receiver → Sender | M5 |
| `AUTH_ACCEPT` | Confirmation with short verification code | Both | M5 |
| `TRANSFER_OFFER` | `OspTransferManifest` metadata (sanitized names, size, chunks, SHA-256) | Sender → Receiver | M7 |
| `TRANSFER_ACCEPT` | Explicit receiver approval + accepted resume bitmap | Receiver → Sender | M7 |
| `TRANSFER_REJECT` | Decline reason (`USER_DECLINED`, `LOW_STORAGE`, `UNTRUSTED`) | Receiver → Sender | M7 |
| `TRANSFER_PROGRESS` | Verified chunk completion updates & telemetry ack | Receiver → Sender | M7 |
| `TRANSFER_COMPLETE` | Final SHA-256 confirmation & safe destination commit | Both | M7 |
| `GROUP_INVITE` | Expiring multi-recipient room invitation | Host → Peer | M11 |
| `CLIPBOARD_OFFER` | Explicit user-initiated clipboard item offer | Sender → Receiver | M11 |
| `SESSION_CLOSE` | Graceful teardown & ephemeral key zeroization | Both | M5 |

## 2. Transfer State Machine

```text
IDLE
 -> OFFERING (manifest prepared via HyperSplit)
 -> AWAITING_APPROVAL (receiver policy check; mandatory for unknown devices)
 -> NEGOTIATING_TRANSPORT (QUIC / TCP+TLS1.3 / WebRTC / Encrypted Relay)
 -> TRANSFERRING (HyperFlow concurrent chunk scheduler + HyperTelemetry)
 -> PAUSED (active elapsed timer frozen; state persisted by HyperResume)
 -> RECOVERING (reconnect + verify partial chunks + retry missing/corrupt)
 -> MERGING (HyperMerge offset verification)
 -> VERIFYING (HyperVerify full-file SHA-256)
 -> COMPLETED (atomic move to final destination)
 |-> FAILED / REJECTED / CANCELLED (temp files cleaned or retained per resume policy)
```

## 3. Stream Lifecycle

```text
IDLE -> ASSIGNED(chunkId) -> ACTIVE -> COMPLETED
                              |-> RETRYING (backoff + retryCount++) -> ACTIVE
                              |-> FAILED (chunk returned to scheduler pool)
```

## 4. Compatibility Across Editions

All three Android editions (**Premium**, **Performance**, **Compatibility**), iOS/iPadOS, Windows, macOS, Linux, and Web Receiver **MUST** speak compatible OSP v1.x schemas with explicit `version` negotiation.
