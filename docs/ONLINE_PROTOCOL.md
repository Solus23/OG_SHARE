# OG Share Online Protocol

How devices on different networks find each other, agree on keys and move files. Reference code: `web/online/` (JavaScript) and `app/src/main/java/com/example/core/online/` (Kotlin). `OnlineInteropTest.kt` runs one against the other. A change here must be made in both.

The server introduces devices and can forward their traffic. It never holds a key that decrypts file contents or file names.

## 1. Identity and sign-in

A device has one long-term EC P-256 signing key. On Android it is the Keystore key that offline pairing uses. In a browser it is a non-extractable WebCrypto key. `deviceId` is the lowercase hex SHA-256 of the public key in SPKI form.

1. `POST /v1/auth/challenge` returns `challenge`.
2. `POST /v1/auth/register` sends `publicKeyBase64`, `challenge`, `signatureBase64`, `displayName` and `platform`. The signature is ECDSA/SHA-256 in DER form over `OSP-ONLINE-AUTH-V1|<host>|<challenge>|<deviceId>`.
3. The reply has `accessToken`, valid for 24 hours by default. The server stores only its hash.

| HTTP route | Purpose |
| --- | --- |
| `GET /healthz` | Status, open to every origin |
| `GET /metrics` | Prometheus metrics; needs `METRICS_TOKEN` |
| `GET`, `DELETE /v1/me` | Read this device, or erase it with all its data |
| `POST /v1/auth/revoke` | Sign out |
| `GET /v1/ice` | STUN servers and short-lived TURN credentials |
| `/v1/contacts[/id]` | Saved devices. Presence is visible only when both devices saved each other |
| `/v1/transfers[/id]` | Optional history: sizes, route and outcome. File names are refused |
| `GET /v1/releases` | Published GitHub releases |

## 2. Signaling: `wss://<server>/v1/signal`

Messages are the JSON `SignalingEnvelope` from `SignalingProtocol.kt` plus `payload` and `requestId`. The first is `HELLO` with `accessToken`; the server answers `WELCOME`.

Requests: `PING`, `CREATE_SESSION`, `JOIN_SESSION`, `APPROVAL_CONFIRM`, `RESUME_SESSION`, `LEAVE_SESSION`, `REMOVE_PEER`, `SET_ROLE`, `INVITE_DEVICE`, `ICE_HINT`, `REQUEST_RELAY`.

- **Pair** sessions hold two devices and their invitation works once. **Rooms** hold up to 16, with the roles `HOST`, `CO_HOST`, `SENDER` and `VIEWER`. Viewers cannot send.
- `RESUME_SESSION` returns a member to its session after a dropped connection or a reload. A device that gets messages for a session it no longer has resumes and leaves it, so the other side is not kept waiting.
- An invitation lasts 60 to 3600 seconds, 600 by default. The host approves each device unless that was turned off.
- `ICE_HINT.data` is opaque to the server, which stamps the real sender on it.

**Invitation link**: `<website>/connect#s=<sessionId>&t=<token>&k=<secret>`, or `ogshare://online#…` when the server has no website. Everything after `#` stays on the device, so the server never sees `k`. The alternatives are a room code (`XXX-XXX`) and an 8-digit code.

## 3. Key agreement

Carried in `ICE_HINT.data`. The device with the lower `deviceId` initiates. `a` identifies the attempt; `{"t":"want"}` asks the initiator to start again.

| Message | Content |
| --- | --- |
| `h1` | `c` = SHA-256 of `OSP-ONLINE-COMMIT-V1\|session\|key\|eph\|nonce` |
| `h2` | Responder's `key`, `eph`, `nonce` |
| `h3` | Initiator's `key`, `eph`, `nonce`, `sig`, `mac` |
| `h4` | Responder's `sig`, `mac` |

- `key` is the identity key (SPKI), `eph` a fresh P-256 point, both Base64. `nonce` is 16 random bytes in hex. `key` must hash to the peer's `deviceId`.
- Transcript = SHA-256 of `OSP-ONLINE-KEX-V1|session|attempt|initiatorId|responderId|initiatorEph|responderEph|initiatorNonce|responderNonce`.
- `sig` signs `OSP-ONLINE-SIG-V1|<initiator or responder>|<transcript hex>`. `mac` is HMAC-SHA-256 of the same text keyed with the invitation secret, when the device has it.
- Each key is HKDF-SHA-256 of the ECDH secret, salt = transcript, info = `OSP-ONLINE-KEY-V1|<label>|<i2r or r2i>`.

**Is it the right device?** One of these must hold before anything can be sent:

- the peer proved it has the invitation secret (it joined by link or QR code);
- it is a saved device;
- both people confirmed the same six-digit code. This is the offline code (`OspHandshakeEngine.computeSasPin`), and the `h1` commitment stops a malicious server from searching for a match.

## 4. Records

Every payload is a record: an 8-byte big-endian sequence number, then AES-256-GCM ciphertext and tag. The IV is four zero bytes and the sequence number. A gap, repeat or failed tag ends the connection. Each label (`signal`, `direct|0-1`, `relay|0-4`) has its own key per direction.

## 5. Path

1. SDP and ICE candidates are exchanged inside encrypted `{"t":"s","a":…,"d":…}` messages.
2. Two pre-negotiated ordered WebRTC data channels, ids 0 and 1.
3. If they are not open within 12 seconds, or fail earlier, the initiator sends `REQUEST_RELAY`, provided both devices allow it.
4. Relay: five sockets to `wss://<server>/v1/relay`, each starting with `{"ticket":…,"lane":0-4}`. Binary records follow `RELAY_OPEN`.

A path counts as connected only after both sides exchanged an encrypted `hello`. A path through TURN is reported as relayed. If the connection drops, both sides reconnect with a new handshake and new keys.

| Close code | Meaning |
| --- | --- |
| 4400 | Protocol error or lane in use |
| 4401 | Bad or expired token or ticket |
| 4403 | Removed from the session |
| 4409 | Replaced by a newer connection of the same device |
| 4410 | The other device closed the relay |
| 4429 | Relay allowance used up |
| 1012 | Server restarting |

## 6. Transfers

Lane 0 carries control messages: byte `0`, then JSON. Other lanes carry data: byte `1`, then `ref`, `file`, `block` and `offset` as 32-bit big-endian integers. A block's first slice also carries its SHA-256. Blocks are 1 MiB, slices 60 KiB.

| Control message | Meaning |
| --- | --- |
| `offer`, `files` | New or resumed transfer and its file list, at most 2000 files |
| `accept` | Start; `have` lists block ranges already on disk |
| `reject`, `cancel`, `pause`, `resume` | As named |
| `ack` | Block written and its hash checked |
| `end` | `root` = SHA-256 of all block hashes in order |
| `ok`, `redo` | File verified, or fetch it again because the source changed |
| `browse`, `catalog`, `fetch`, `denied` | Remote file access |

Progress and speed come from acknowledged blocks only. After a reconnect the sender offers again and only missing blocks are sent. Both sides also repeat what the other may have missed: the sender repeats `cancel` for transfers it ended, and the receiver answers an offer with `pause` or `resume`. A receiver that gets no new offer within 10 seconds marks the transfer as failed, because the other device no longer has the files. On the relay, a sender adds lanes while that measurably raises throughput.

**Remote file access** is off until the user picks files and grants access to one verified device for 1 to 30 minutes. It is read-only, limited to those files and can be withdrawn at any time.

## 7. What the server can see

It sees device names and ids, IP addresses, who connects to whom and when, and the size and timing of relayed traffic. With a direct connection the two devices see each other's IP address.

It cannot see file names, contents or keys. A server that swaps identities is stopped by the invitation secret, the six-digit code or the saved device id. It can still refuse service.
