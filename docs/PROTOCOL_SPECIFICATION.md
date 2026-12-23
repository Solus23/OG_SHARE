# OG Share Protocol Specification (OSP) — v1.0.0

## Principles

1. **Transport-Independent**: Versioned JSON schemas (Moshi-backed in Android) decoupled from TCP/QUIC/WebRTC sockets.
2. **Zero Secret Leakage**: Discovery payloads expose only public capabilities, platform ID, short device prefix, and listening port.
3. **Explicit Trust**: Pairing URIs contain short-lived `SecureRandom` tokens with explicit Unix epoch expiry.

## mDNS / DNS-SD Advertisement

- Service Type: `_ogshare._tcp.`
- TXT Attributes:
  - `v`: Protocol version (`1.0.0`)
  - `id`: Short anonymous device ID prefix (max 12 chars)
  - `n`: Display name (max 24 chars)
  - `p`: Platform tag (`android`, `ios`, `windows`, `macos`, `linux`, `web`)

## Pairing URI Format

```text
ogshare://p?v=1&id=<deviceIdPrefix>&n=<urlEncodedName>&t=<ephemeralToken>&e=<expiresEpochSec>&h=<ipv4>:<port>
```

## Transfer Manifest (`OspTransferManifest`)

```json
{
  "protocol": "OSP",
  "version": "1.0.0",
  "transferId": "uuid",
  "fileName": "sanitized_name.ext",
  "mimeType": "application/octet-stream",
  "totalSizeBytes": 1048576,
  "chunkSizeBytes": 1048576,
  "chunkCount": 1,
  "sha256Hex": "...",
  "chunks": [
    { "index": 0, "byteOffset": 0, "byteLength": 1048576, "completed": false }
  ]
}
```

## Extended Specification

See [`TRANSFER_PROTOCOL.md`](./TRANSFER_PROTOCOL.md) for the full 13-message OSP v1.0 handshake, transfer state machine, stream lifecycle, and mandatory cross-edition interoperability requirements across **OG Share Premium**, **Performance**, **Compatibility**, Apple, Desktop, and Web clients.

