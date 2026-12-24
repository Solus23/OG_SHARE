# OG Share — Server & Online Connection Infrastructure Specification

> **Status**: implemented in `backend/` as one service (signaling, relay and API) that runs on the Cloudflare Workers Free plan or on Node.js, and tested on both in CI. **Not deployed.** See [DEPLOYMENT.md](DEPLOYMENT.md) and [ONLINE_PROTOCOL.md](ONLINE_PROTOCOL.md).

## 1. Strict Responsibility Separation

| Service | Recommended Host | Primary Responsibility | Explicitly NOT Responsible For |
| --- | --- | --- | --- |
| **Official Website & Intelligent Download Centre** | Same Cloudflare Worker (static files); Vercel also works | Product showcase, demos, docs, platform detection, edition recommendation, manual selector, release pages, browser receiver UI shell | **NEVER** primary large-file relay or long-lived WebSocket state |
| **Signaling & Session Service** | Cloudflare Durable Object (Free plan), or self-hosted Node.js container | Temporary WebSocket rooms, QR/connection-code matching, capability negotiation, ephemeral public-key relay, approval confirmation, TTL expiry | Decrypted file storage or long-term user media hosting |
| **Encrypted Transfer Relay** | Same service as signaling | Zero-knowledge forwarding of encrypted HyperFlow chunks, bounded memory buffers, backpressure, rate limiting, resume reconnection | Accessing plaintext data or keeping files after delivery |
| **Release Metadata Feed** | **GitHub Releases API** (or signed JSON manifest) | Authoritative artifact list, edition IDs, version codes, sizes, minimum OS, SHA-256 checksums, changelogs | Serving fabricated/unpublished build links |
| **Optional Object Storage** | Explicit opt-in only (`Proposed` — M12+) | Encrypted temporary store-and-forward only when user explicitly consents | Default local LAN sharing |

## 2. Signaling Session Lifecycle

```text
1. Sender -> Signaling: CREATE_SESSION(protocolVersion, ephemeralPubKeyHint, ttl=600s)
2. Signaling -> Sender: SESSION_CREATED(sessionId, oneTimeToken, roomCode)
3. Sender renders QR Turbo / manual code (no permanent secrets!)
4. Receiver -> Signaling: JOIN_SESSION(sessionId, oneTimeToken, receiverPubKeyHint)
5. Both peers exchange ICE/LAN hints + negotiate transport (Direct preferred)
6. Receiver confirms explicit approval
7. Session transitions to DIRECT or RELAY; unused sessions auto-expire
```

## 3. Encrypted Relay Guardrails

- End-to-end encryption (keys stay exclusively on sender & receiver).
- Strict per-session bandwidth quotas, concurrent stream caps, and abuse rate limits.
- Streaming ring buffers with TCP/QUIC backpressure (zero full-file RAM buffering).
- Immediate temporary chunk purge on completion, cancellation, or TTL expiry.
- UI prominently discloses `"Via Encrypted Relay"` vs. `"Direct LAN"` before transfer begins.

## 4. Local-First Independence

Basic LAN discovery (`mDNS`), QR local pairing, and direct transfers MUST continue functioning with **zero mandatory cloud account** and zero dependency on Vercel or the relay server.
