'use strict';

const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');

const PROTOCOL_NAME = 'OSP';
const PROTOCOL_VERSION = '1.0.0';
const MDNS_SERVICE_TYPE = '_ogshare._tcp.';
const DEFAULT_PORT = 47821;
const MAX_FRAME_BYTES = 262_144;
const MAX_WIRE_CHUNK_BYTES = 1_048_576;
const CHUNK_MAGIC = 0x4f474348; // "OGCH"
const MAX_FILE_SIZE_BYTES = 16 * 1024 * 1024 * 1024;
const MAX_CLOCK_SKEW_MS = 5 * 60 * 1000;

const MESSAGE_TYPES = Object.freeze({
  HELLO: 'HELLO',
  CAPABILITIES: 'CAPABILITIES',
  CONNECT_REQUEST: 'CONNECT_REQUEST',
  AUTH_CHALLENGE: 'AUTH_CHALLENGE',
  AUTH_ACCEPT: 'AUTH_ACCEPT',
  TRANSFER_OFFER: 'TRANSFER_OFFER',
  TRANSFER_ACCEPT: 'TRANSFER_ACCEPT',
  TRANSFER_REJECT: 'TRANSFER_REJECT',
  TRANSFER_COMPLETE: 'TRANSFER_COMPLETE'
});

function sha256Hex(bufferOrString) {
  return crypto.createHash('sha256').update(bufferOrString).digest('hex');
}

function constantTimeEqualsStr(a, b) {
  const bufA = Buffer.from(String(a), 'utf8');
  const bufB = Buffer.from(String(b), 'utf8');
  if (bufA.length !== bufB.length) return false;
  return crypto.timingSafeEqual(bufA, bufB);
}

function sanitizeFileName(raw) {
  const base = String(raw || '')
    .replace(/\\/g, '/')
    .split('/')
    .pop()
    .replace(/[\u0000-\u001f<>:"/|?*]/g, '_')
    .trim()
    .replace(/^\.+/, '');
  return base.length === 0 ? 'shared_file.bin' : base.slice(0, 180);
}

function sanitizeTransferId(raw) {
  const cleaned = String(raw || '').replace(/[^a-zA-Z0-9_-]/g, '');
  return cleaned.length === 0 ? crypto.randomUUID() : cleaned.slice(0, 64);
}

function resolveConfinedFile(baseDir, fileName) {
  const safeName = path.basename(String(fileName || ''));
  if (!safeName || safeName === '.' || safeName === '..') {
    throw new Error('Invalid confined filename');
  }
  const baseResolved = path.resolve(baseDir);
  const targetResolved = path.resolve(baseResolved, safeName);
  const prefix = baseResolved.endsWith(path.sep) ? baseResolved : baseResolved + path.sep;
  if (!targetResolved.startsWith(prefix)) {
    throw new Error('Blocked path traversal outside confined directory');
  }
  return targetResolved;
}

function generateNonce(byteLength = 16) {
  return crypto.randomBytes(byteLength).toString('base64url');
}

function createIdentityKeyPair() {
  const { publicKey, privateKey } = crypto.generateKeyPairSync('ec', { namedCurve: 'prime256v1' });
  const spkiDer = publicKey.export({ type: 'spki', format: 'der' });
  const publicKeyBase64 = spkiDer.toString('base64');
  const fingerprintSha256 = sha256Hex(spkiDer);
  return {
    publicKey,
    privateKey,
    publicKeyBase64,
    fingerprintSha256,
    sign(bytes) {
      const s = crypto.createSign('SHA256');
      s.update(bytes);
      s.end();
      return s.sign(privateKey);
    },
    verify(peerPublicKeyBase64, bytes, signatureBytes) {
      const peerKey = crypto.createPublicKey({
        key: Buffer.from(peerPublicKeyBase64, 'base64'),
        format: 'der',
        type: 'spki'
      });
      const v = crypto.createVerify('SHA256');
      v.update(bytes);
      v.end();
      return v.verify(peerKey, signatureBytes);
    }
  };
}

function buildChallengeTranscript(sessionId, signerDeviceId, challengeNonce, signerFingerprint) {
  return Buffer.from(
    `OSP-V1-AUTH|${sessionId}|${signerDeviceId}|${challengeNonce}|${String(signerFingerprint).toLowerCase()}`,
    'utf8'
  );
}

/**
 * Matches Android OspCryptoUtils.deriveShortVerificationCode byte-for-byte.
 */
function deriveShortVerificationCode(sessionId, fingerprintA, fingerprintB, nonceA, nonceB) {
  const sortedFp = [String(fingerprintA).toLowerCase(), String(fingerprintB).toLowerCase()].sort();
  const sortedNonces = [String(nonceA), String(nonceB)].sort();
  const transcript = `OSP-V1-SAS|${sessionId}|${sortedFp[0]}|${sortedFp[1]}|${sortedNonces[0]}|${sortedNonces[1]}`;
  const digest = crypto.createHash('sha256').update(transcript, 'utf8').digest();
  const value = ((digest[0] & 0x7f) << 24) | (digest[1] << 16) | (digest[2] << 8) | digest[3];
  return String(value % 1_000_000).padStart(6, '0');
}

function formatShortFingerprint(fullHex) {
  return String(fullHex).toUpperCase().slice(0, 16).match(/.{1,4}/g).join(' ');
}

function computeFileSha256(filePath) {
  return new Promise((resolve, reject) => {
    const hash = crypto.createHash('sha256');
    const stream = fs.createReadStream(filePath);
    stream.on('data', (chunk) => hash.update(chunk));
    stream.on('end', () => resolve(hash.digest('hex')));
    stream.on('error', reject);
  });
}

class SeenNonceCache {
  constructor(maxEntries = 1024) {
    this.maxEntries = maxEntries;
    this.seen = new Set();
  }

  checkAndRecord(nonce) {
    if (!nonce || typeof nonce !== 'string' || nonce.length < 8) {
      return false;
    }
    if (this.seen.has(nonce)) {
      return false;
    }
    if (this.seen.size >= this.maxEntries) {
      const first = this.seen.values().next().value;
      this.seen.delete(first);
    }
    this.seen.add(nonce);
    return true;
  }
}

function encodeEnvelopeFrame(envelope) {
  const payload = Buffer.from(JSON.stringify(envelope), 'utf8');
  if (payload.length === 0 || payload.length > MAX_FRAME_BYTES) {
    throw new Error(`Invalid frame size: ${payload.length}`);
  }
  const header = Buffer.allocUnsafe(4);
  header.writeInt32BE(payload.length, 0);
  return Buffer.concat([header, payload]);
}

function encodeChunkFrame(chunkIndex, data) {
  if (chunkIndex < 0) throw new Error('Negative chunk index');
  if (data.length > MAX_WIRE_CHUNK_BYTES) {
    throw new Error(`Chunk exceeds ${MAX_WIRE_CHUNK_BYTES} bytes`);
  }
  const header = Buffer.allocUnsafe(12);
  header.writeInt32BE(CHUNK_MAGIC, 0);
  header.writeInt32BE(chunkIndex, 4);
  header.writeInt32BE(data.length, 8);
  return Buffer.concat([header, data]);
}

function validateEnvelope(envelope, nonceCache, nowMs = Date.now()) {
  if (!envelope || envelope.protocol !== PROTOCOL_NAME || envelope.version !== PROTOCOL_VERSION) {
    throw new Error('Unsupported OSP protocol/version');
  }
  if (!envelope.type || !envelope.sessionId || !envelope.senderDeviceId || !envelope.nonce) {
    throw new Error('Missing required OSP envelope fields');
  }
  if (typeof envelope.timestampMs === 'number' && Math.abs(nowMs - envelope.timestampMs) > MAX_CLOCK_SKEW_MS) {
    throw new Error('Stale OSP frame timestamp');
  }
  if (nonceCache && !nonceCache.checkAndRecord(envelope.nonce)) {
    throw new Error('Replayed OSP nonce rejected');
  }
  return envelope;
}

class SocketFrameReader {
  constructor(socket) {
    this.socket = socket;
    this.buffer = Buffer.alloc(0);
    this.ended = false;
    this.error = null;
    this.waiters = [];

    socket.on('data', (chunk) => {
      this.buffer = Buffer.concat([this.buffer, chunk]);
      this.#flush();
    });
    socket.on('end', () => {
      this.ended = true;
      this.#flush();
    });
    socket.on('error', (err) => {
      this.error = err;
      this.ended = true;
      this.#flush();
    });
  }

  #flush() {
    while (this.waiters.length > 0) {
      const waiter = this.waiters[0];
      if (this.buffer.length >= waiter.length) {
        this.waiters.shift();
        const slice = this.buffer.subarray(0, waiter.length);
        this.buffer = this.buffer.subarray(waiter.length);
        waiter.resolve(slice);
      } else if (this.ended) {
        this.waiters.shift();
        waiter.reject(this.error || new Error('Unexpected EOF from peer'));
      } else {
        break;
      }
    }
  }

  readExact(length) {
    if (length === 0) return Promise.resolve(Buffer.alloc(0));
    if (this.buffer.length >= length) {
      const slice = this.buffer.subarray(0, length);
      this.buffer = this.buffer.subarray(length);
      return Promise.resolve(slice);
    }
    if (this.ended) {
      return Promise.reject(this.error || new Error('Unexpected EOF from peer'));
    }
    return new Promise((resolve, reject) => {
      this.waiters.push({ length, resolve, reject });
    });
  }

  async readEnvelope(nonceCache) {
    const lenBuf = await this.readExact(4);
    const len = lenBuf.readInt32BE(0);
    if (len <= 0 || len > MAX_FRAME_BYTES) {
      throw new Error(`Rejected frame length: ${len}`);
    }
    const raw = await this.readExact(len);
    const envelope = JSON.parse(raw.toString('utf8'));
    return validateEnvelope(envelope, nonceCache);
  }

  async readChunk() {
    const hdr = await this.readExact(12);
    const magic = hdr.readInt32BE(0);
    if (magic !== CHUNK_MAGIC) throw new Error('Invalid chunk magic header');
    const chunkIndex = hdr.readInt32BE(4);
    const length = hdr.readInt32BE(8);
    if (chunkIndex < 0) throw new Error('Negative chunk index');
    if (length < 0 || length > MAX_WIRE_CHUNK_BYTES) {
      throw new Error(`Oversized chunk frame: ${length}`);
    }
    const data = await this.readExact(length);
    return { chunkIndex, data };
  }
}

function planChunks(totalSizeBytes, chunkSizeBytes = 262_144) {
  const size = Math.max(0, totalSizeBytes);
  const chunkSize = Math.max(1024, Math.min(MAX_WIRE_CHUNK_BYTES, chunkSizeBytes));
  if (size === 0) return [];
  const chunks = [];
  let offset = 0;
  let index = 0;
  while (offset < size) {
    const len = Math.min(chunkSize, size - offset);
    chunks.push({ index, offsetBytes: offset, lengthBytes: len });
    offset += len;
    index++;
  }
  return chunks;
}

module.exports = {
  PROTOCOL_NAME,
  PROTOCOL_VERSION,
  MDNS_SERVICE_TYPE,
  DEFAULT_PORT,
  MAX_FRAME_BYTES,
  MAX_WIRE_CHUNK_BYTES,
  CHUNK_MAGIC,
  MAX_FILE_SIZE_BYTES,
  MESSAGE_TYPES,
  sha256Hex,
  constantTimeEqualsStr,
  sanitizeFileName,
  sanitizeTransferId,
  resolveConfinedFile,
  generateNonce,
  createIdentityKeyPair,
  buildChallengeTranscript,
  deriveShortVerificationCode,
  formatShortFingerprint,
  computeFileSha256,
  SeenNonceCache,
  encodeEnvelopeFrame,
  encodeChunkFrame,
  validateEnvelope,
  SocketFrameReader,
  planChunks
};
