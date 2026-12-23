/**
 * OG Secure for online links. Standard primitives only, all from the platform's WebCrypto:
 * ECDSA/ECDH P-256, SHA-256, HKDF and AES-256-GCM. The byte-level contract that every client follows is
 * docs/ONLINE_PROTOCOL.md; the Android counterpart is core/online/OnlineCrypto.kt.
 */
const subtle = globalThis.crypto.subtle;
const encoder = new TextEncoder();
const EC = { name: 'ECDSA', namedCurve: 'P-256' };
const DH = { name: 'ECDH', namedCurve: 'P-256' };
const SIGN = { name: 'ECDSA', hash: 'SHA-256' };

export const utf8 = (text) => encoder.encode(text);

export function toBase64(bytes) {
  let text = '';
  for (const byte of new Uint8Array(bytes)) text += String.fromCharCode(byte);
  return btoa(text);
}

export function fromBase64(text) {
  return Uint8Array.from(atob(text), (c) => c.charCodeAt(0));
}

export const toHex = (bytes) => Array.from(new Uint8Array(bytes), (b) => b.toString(16).padStart(2, '0')).join('');
export const randomHex = (length) => toHex(crypto.getRandomValues(new Uint8Array(length)));
export const randomId = (length = 16) =>
  toBase64(crypto.getRandomValues(new Uint8Array(length))).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');

export async function sha256(bytes) {
  return new Uint8Array(await subtle.digest('SHA-256', bytes));
}

/** WebCrypto signs as raw r||s; Java and the backend use ASN.1 DER. */
export function rawToDer(raw) {
  const integer = (bytes) => {
    let start = 0;
    while (start < bytes.length - 1 && bytes[start] === 0) start++;
    const body = bytes.slice(start);
    return body[0] & 0x80 ? [2, body.length + 1, 0, ...body] : [2, body.length, ...body];
  };
  const parts = [...integer(raw.slice(0, 32)), ...integer(raw.slice(32))];
  return Uint8Array.from([0x30, parts.length, ...parts]);
}

export function derToRaw(der) {
  const raw = new Uint8Array(64);
  if (der[0] !== 0x30 || der[1] !== der.length - 2) throw new Error('Malformed signature');
  let at = 2;
  for (const end of [32, 64]) {
    const length = der[at + 1];
    if (der[at] !== 2 || !length || at + 2 + length > der.length) throw new Error('Malformed signature');
    let body = der.slice(at + 2, at + 2 + length);
    while (body.length > 32 && body[0] === 0) body = body.slice(1);
    if (body.length > 32) throw new Error('Malformed signature');
    raw.set(body, end - body.length);
    at += 2 + length;
  }
  return raw;
}

/** This device's long-term identity. The private key is non-extractable and never leaves the browser. */
export class Identity {
  constructor(keys, spki, id) {
    this.keys = keys;
    this.publicKey = toBase64(spki);
    this.id = id;
  }

  static async load(store) {
    let keys = await store.get('identity');
    if (!keys) {
      keys = await subtle.generateKey(EC, false, ['sign', 'verify']);
      await store.set('identity', keys);
    }
    const spki = new Uint8Array(await subtle.exportKey('spki', keys.publicKey));
    return new Identity(keys, spki, toHex(await sha256(spki)));
  }

  async sign(text) {
    return toBase64(rawToDer(new Uint8Array(await subtle.sign(SIGN, this.keys.privateKey, utf8(text)))));
  }
}

async function verifySignature(publicKeyBase64, signatureBase64, text) {
  const key = await subtle.importKey('spki', fromBase64(publicKeyBase64), EC, false, ['verify']);
  return subtle.verify(SIGN, key, derToRaw(fromBase64(signatureBase64)), utf8(text));
}

async function mac(secret, text) {
  const key = await subtle.importKey('raw', utf8(secret), { name: 'HMAC', hash: 'SHA-256' }, false, ['sign', 'verify']);
  return { key, value: () => subtle.sign('HMAC', key, utf8(text)).then(toBase64) };
}

async function verifyMac(secret, macBase64, text) {
  if (!secret || !macBase64) return false;
  const { key } = await mac(secret, text);
  return subtle.verify('HMAC', key, fromBase64(macBase64), utf8(text));
}

/** Same six-digit code as the offline handshake (OspHandshakeEngine.computeSasPin). */
export async function sasCode(sessionId, fingerprints, nonces) {
  const digest = await sha256(utf8(`OSP-V1-SAS|${sessionId}|${[...fingerprints].sort().join('|')}|${[...nonces].sort().join('|')}`));
  const number = new DataView(digest.buffer).getUint32(0) & 0x7fffffff;
  return String(number % 1_000_000).padStart(6, '0');
}

const commitText = (sessionId, h) => `OSP-ONLINE-COMMIT-V1|${sessionId}|${h.key}|${h.eph}|${h.nonce}`;

/**
 * Four-message authenticated key exchange, carried over signaling:
 *   h1 initiator commits to its hello; h2 responder hello; h3 initiator reveals and signs; h4 responder signs.
 * The commitment stops a malicious server from searching for a colliding verification code.
 */
export class Handshake {
  constructor({ identity, peerId, sessionId, attempt, initiator, inviteSecret }) {
    Object.assign(this, { identity, peerId, sessionId, attempt, initiator, inviteSecret });
    this.peer = null;
    this.keys = null;
  }

  async hello() {
    this.dh = await subtle.generateKey(DH, false, ['deriveBits']);
    const eph = toBase64(await subtle.exportKey('raw', this.dh.publicKey));
    this.mine = { key: this.identity.publicKey, eph, nonce: randomHex(16) };
    return this.mine;
  }

  async start() {
    const hello = await this.hello();
    return { t: 'h1', a: this.attempt, c: toHex(await sha256(utf8(commitText(this.sessionId, hello)))) };
  }

  /** Processes one message and returns the reply, or null when the exchange is finished. */
  async receive(message) {
    if (!this.initiator && message.t === 'h1' && !this.mine) {
      this.commit = String(message.c);
      return { t: 'h2', a: this.attempt, ...(await this.hello()) };
    }
    if (this.initiator && message.t === 'h2' && !this.peer) {
      await this.derive(message);
      return { t: 'h3', a: this.attempt, ...this.mine, ...(await this.prove('initiator')) };
    }
    if (!this.initiator && message.t === 'h3' && this.commit && !this.peer) {
      if (toHex(await sha256(utf8(commitText(this.sessionId, message)))) !== this.commit) throw new Error('Handshake commitment mismatch');
      await this.derive(message);
      await this.check(message, 'initiator');
      return { t: 'h4', a: this.attempt, ...(await this.prove('responder')) };
    }
    if (this.initiator && message.t === 'h4' && this.peer && !this.authenticated) {
      await this.check(message, 'responder');
      return null;
    }
    throw new Error('Unexpected handshake message');
  }

  async derive({ key, eph, nonce }) {
    if (toHex(await sha256(fromBase64(key))) !== this.peerId) throw new Error('Peer identity does not match its device ID');
    if (!/^[0-9a-f]{32}$/.test(nonce)) throw new Error('Malformed handshake nonce');
    this.peer = { key, eph, nonce };
    const [i, r] = this.initiator ? [this.mine, this.peer] : [this.peer, this.mine];
    const [iId, rId] = this.initiator ? [this.identity.id, this.peerId] : [this.peerId, this.identity.id];
    const transcript = await sha256(utf8(
      `OSP-ONLINE-KEX-V1|${this.sessionId}|${this.attempt}|${iId}|${rId}|${i.eph}|${r.eph}|${i.nonce}|${r.nonce}`,
    ));
    this.transcript = toHex(transcript);
    // Importing validates that the point is on the curve.
    const peerKey = await subtle.importKey('raw', fromBase64(eph), DH, false, []);
    const shared = await subtle.deriveBits({ name: 'ECDH', public: peerKey }, this.dh.privateKey, 256);
    this.dh = null;
    this.keys = { master: await subtle.importKey('raw', shared, 'HKDF', false, ['deriveKey']), salt: transcript };
    this.sas = await sasCode(this.sessionId, [iId, rId], [i.nonce, r.nonce]);
  }

  async prove(role) {
    const text = `OSP-ONLINE-SIG-V1|${role}|${this.transcript}`;
    return { sig: await this.identity.sign(text), mac: this.inviteSecret ? await (await mac(this.inviteSecret, text)).value() : undefined };
  }

  async check(message, role) {
    const text = `OSP-ONLINE-SIG-V1|${role}|${this.transcript}`;
    if (!(await verifySignature(this.peer.key, message.sig, text))) throw new Error('Peer signature is invalid');
    this.authenticated = true;
    /** True when the peer proved it holds the invitation link, which never reaches the server. */
    this.inviteVerified = await verifyMac(this.inviteSecret, message.mac, text);
  }

  /** Creates the record channel for one ordered path. A label must be used at most once per handshake. */
  async channel(label) {
    const key = (direction, usage) => subtle.deriveKey(
      { name: 'HKDF', hash: 'SHA-256', salt: this.keys.salt, info: utf8(`OSP-ONLINE-KEY-V1|${label}|${direction}`) },
      this.keys.master, { name: 'AES-GCM', length: 256 }, false, [usage],
    );
    const [out, incoming] = this.initiator ? ['i2r', 'r2i'] : ['r2i', 'i2r'];
    return new RecordChannel(await key(out, 'encrypt'), await key(incoming, 'decrypt'));
  }
}

/** AES-256-GCM records: 8-byte big-endian sequence, then ciphertext and tag. Gaps and replays are fatal. */
export class RecordChannel {
  constructor(sendKey, receiveKey) {
    this.sendKey = sendKey;
    this.receiveKey = receiveKey;
    this.sendSeq = 0;
    this.receiveSeq = 0;
  }

  static iv(seq) {
    const iv = new Uint8Array(12);
    new DataView(iv.buffer).setBigUint64(4, BigInt(seq));
    return iv;
  }

  async seal(plain) {
    const iv = RecordChannel.iv(this.sendSeq++);
    const sealed = new Uint8Array(await subtle.encrypt({ name: 'AES-GCM', iv }, this.sendKey, plain));
    const record = new Uint8Array(8 + sealed.length);
    record.set(iv.subarray(4));
    record.set(sealed, 8);
    return record;
  }

  /** The sequence is checked synchronously, so callers may open records concurrently. */
  async open(record) {
    const bytes = new Uint8Array(record);
    if (bytes.length < 24) throw new Error('Truncated record');
    const seq = Number(new DataView(bytes.buffer, bytes.byteOffset).getBigUint64(0));
    if (seq !== this.receiveSeq) throw new Error('Record replayed or missing');
    this.receiveSeq++;
    return new Uint8Array(await subtle.decrypt({ name: 'AES-GCM', iv: RecordChannel.iv(seq) }, this.receiveKey, bytes.subarray(8)));
  }
}
