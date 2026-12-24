'use strict';

const crypto = require('node:crypto');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const tls = require('node:tls');
const { generateEphemeralTlsIdentity } = require('./osp-tls-cert');
const {
  PROTOCOL_NAME,
  PROTOCOL_VERSION,
  DEFAULT_PORT,
  MAX_FILE_SIZE_BYTES,
  MESSAGE_TYPES,
  constantTimeEqualsStr,
  sanitizeFileName,
  sanitizeTransferId,
  resolveConfinedFile,
  generateNonce,
  createIdentityKeyPair,
  buildChallengeTranscript,
  deriveShortVerificationCode,
  computeFileSha256,
  SeenNonceCache,
  encodeEnvelopeFrame,
  encodeChunkFrame,
  SocketFrameReader,
  planChunks
} = require('./osp-protocol');

const ALLOWED_TLS13_CIPHERS = new Set([
  'TLS_AES_256_GCM_SHA384',
  'TLS_CHACHA20_POLY1305_SHA256',
  'TLS_AES_128_GCM_SHA256'
]);

function makeEnvelope(type, sessionId, senderDeviceId, payloadObj = {}) {
  return {
    protocol: PROTOCOL_NAME,
    version: PROTOCOL_VERSION,
    type,
    sessionId,
    senderDeviceId,
    timestampMs: Date.now(),
    nonce: generateNonce(16),
    payloadJson: JSON.stringify(payloadObj)
  };
}

function writeSocketAsync(socket, buf) {
  return new Promise((resolve, reject) => {
    socket.write(buf, (err) => (err ? reject(err) : resolve()));
  });
}

function verifyTls13Session(socket) {
  const proto = socket.getProtocol();
  if (proto !== 'TLSv1.3') {
    throw new Error(`Refused non-TLS 1.3 connection: ${proto}`);
  }
  const cipher = socket.getCipher();
  if (!cipher || !ALLOWED_TLS13_CIPHERS.has(cipher.name)) {
    throw new Error(`Refused disallowed cipher suite: ${cipher && cipher.name}`);
  }
}

function listLocalLanAddresses() {
  const result = [];
  const ifaces = os.networkInterfaces();
  for (const name of Object.keys(ifaces)) {
    for (const info of ifaces[name] || []) {
      if (info.family === 'IPv4' && !info.internal) {
        result.push(info.address);
      }
    }
  }
  return result;
}

class LanTransferServer {
  constructor(options = {}) {
    this.localDeviceId = options.localDeviceId || `desktop-${crypto.randomBytes(4).toString('hex')}`;
    this.localDisplayName = options.localDisplayName || os.hostname() || 'OG Share Desktop';
    this.localPlatform = options.localPlatform || process.platform;
    this.localOsVersion = options.localOsVersion || `${os.type()} ${os.release()}`;
    this.identity = options.identity || createIdentityKeyPair();
    this.baseDir = options.baseDir || path.join(os.homedir(), 'OG Share');
    this.stagingDir = options.stagingDir || path.join(this.baseDir, '.staging');
    this.outputDir = options.outputDir || path.join(this.baseDir, 'Received');
    this.onApprovalRequest = options.onApprovalRequest || (async () => false);
    this.onFileReceived = options.onFileReceived || (() => {});
    this.onProgress = options.onProgress || (() => {});
    this.onError = options.onError || (() => {});
    this.isPeerRevoked = options.isPeerRevoked || (() => false);
    this.server = null;
    this.boundPort = 0;
    this.lastError = null;
  }

  async start(preferredPort = DEFAULT_PORT, host = '0.0.0.0') {
    if (this.server && this.server.listening) return this.boundPort;
    fs.mkdirSync(this.stagingDir, { recursive: true });
    fs.mkdirSync(this.outputDir, { recursive: true });

    const { keyPem, certPem } = generateEphemeralTlsIdentity(this.localDisplayName);
    const tryListen = (port) =>
      new Promise((resolve, reject) => {
        const srv = tls.createServer(
          {
            key: keyPem,
            cert: certPem,
            minVersion: 'TLSv1.3',
            maxVersion: 'TLSv1.3',
            requestCert: false
          },
          (socket) => {
            this.#handleClient(socket).catch((err) => {
              this.lastError = err.message;
              this.onError(err);
              try { socket.destroy(); } catch {}
            });
          }
        );
        srv.once('error', reject);
        srv.listen(port, host, () => {
          srv.removeListener('error', reject);
          resolve(srv);
        });
      });

    try {
      this.server = await tryListen(preferredPort);
    } catch {
      this.server = await tryListen(0);
    }
    const addr = this.server.address();
    this.boundPort = addr && typeof addr === 'object' ? addr.port : preferredPort;
    this.lastError = null;
    return this.boundPort;
  }

  async stop() {
    if (!this.server) return;
    const srv = this.server;
    this.server = null;
    this.boundPort = 0;
    await new Promise((resolve) => srv.close(() => resolve()));
  }

  async #handleClient(socket) {
    let stagingFile = null;
    let sessionId = '';
    try {
      socket.setTimeout(30_000, () => socket.destroy(new Error('LAN session timeout')));
      verifyTls13Session(socket);

      const reader = new SocketFrameReader(socket);
      const nonceCache = new SeenNonceCache();

      // 1. Client HELLO
      const clientHello = await reader.readEnvelope(nonceCache);
      if (clientHello.type !== MESSAGE_TYPES.HELLO) throw new Error('Expected HELLO');
      if (this.isPeerRevoked(clientHello.senderDeviceId)) throw new Error('Peer device trust is revoked');
      sessionId = clientHello.sessionId;
      const peerHello = JSON.parse(clientHello.payloadJson || '{}');
      const computedFp = crypto.createHash('sha256').update(Buffer.from(peerHello.publicKeyBase64 || '', 'base64')).digest('hex');
      if (!constantTimeEqualsStr(computedFp, String(peerHello.publicKeyFingerprint || '').toLowerCase())) {
        throw new Error('Peer public key fingerprint mismatch');
      }

      // 2. Server HELLO + AUTH_CHALLENGE
      const localChallengeNonce = generateNonce(24);
      await writeSocketAsync(socket, encodeEnvelopeFrame(makeEnvelope(MESSAGE_TYPES.HELLO, sessionId, this.localDeviceId, {
        displayName: this.localDisplayName,
        platform: this.localPlatform,
        osVersion: this.localOsVersion,
        publicKeyBase64: this.identity.publicKeyBase64,
        publicKeyFingerprint: this.identity.fingerprintSha256
      })));
      await writeSocketAsync(socket, encodeEnvelopeFrame(makeEnvelope(MESSAGE_TYPES.AUTH_CHALLENGE, sessionId, this.localDeviceId, {
        challengeNonce: localChallengeNonce
      })));

      // 3. Client AUTH_CHALLENGE + AUTH_ACCEPT
      const clientChallengeFrame = await reader.readEnvelope(nonceCache);
      if (clientChallengeFrame.type !== MESSAGE_TYPES.AUTH_CHALLENGE) throw new Error('Expected AUTH_CHALLENGE');
      const clientChallenge = JSON.parse(clientChallengeFrame.payloadJson || '{}');
      if (!clientChallenge.challengeNonce || String(clientChallenge.challengeNonce).length < 24) {
        throw new Error('Peer challenge nonce entropy too low');
      }

      const clientAcceptFrame = await reader.readEnvelope(nonceCache);
      if (clientAcceptFrame.type !== MESSAGE_TYPES.AUTH_ACCEPT) throw new Error('Expected AUTH_ACCEPT');
      const clientAccept = JSON.parse(clientAcceptFrame.payloadJson || '{}');
      const clientTranscript = buildChallengeTranscript(sessionId, clientHello.senderDeviceId, localChallengeNonce, computedFp);
      const clientSigOk = this.identity.verify(
        peerHello.publicKeyBase64,
        clientTranscript,
        Buffer.from(clientAccept.signatureBase64 || '', 'base64')
      );
      if (!clientSigOk) throw new Error('Peer ECDSA challenge signature failed verification');

      const sasCode = deriveShortVerificationCode(
        sessionId,
        this.identity.fingerprintSha256,
        computedFp,
        localChallengeNonce,
        clientChallenge.challengeNonce
      );
      if (!constantTimeEqualsStr(clientAccept.sasCode || '', sasCode)) {
        throw new Error('SAS verification code mismatch');
      }

      // 4. Server AUTH_ACCEPT
      const serverTranscript = buildChallengeTranscript(sessionId, this.localDeviceId, clientChallenge.challengeNonce, this.identity.fingerprintSha256);
      const serverSig = this.identity.sign(serverTranscript).toString('base64');
      await writeSocketAsync(socket, encodeEnvelopeFrame(makeEnvelope(MESSAGE_TYPES.AUTH_ACCEPT, sessionId, this.localDeviceId, {
        sasCode,
        signatureBase64: serverSig,
        peerFingerprint: this.identity.fingerprintSha256
      })));

      // 5. TRANSFER_OFFER
      const offerFrame = await reader.readEnvelope(nonceCache);
      if (offerFrame.type !== MESSAGE_TYPES.TRANSFER_OFFER) throw new Error('Expected TRANSFER_OFFER');
      const manifest = JSON.parse(offerFrame.payloadJson || '{}');
      const totalSizeBytes = Number(manifest.totalSizeBytes || 0);
      if (!Number.isFinite(totalSizeBytes) || totalSizeBytes < 0 || totalSizeBytes > MAX_FILE_SIZE_BYTES) {
        throw new Error('Transfer exceeds allowed file size');
      }
      const safeFileName = sanitizeFileName(manifest.fileName);
      const safeTransferId = sanitizeTransferId(manifest.transferId);

      // 6. Explicit receiver approval
      const approved = await this.onApprovalRequest({
        offerId: crypto.randomUUID(),
        transferId: safeTransferId,
        peerDeviceId: clientHello.senderDeviceId,
        peerDisplayName: peerHello.displayName || 'Peer Device',
        peerPlatform: peerHello.platform || 'unknown',
        peerFingerprintPrefix: computedFp.slice(0, 12).toUpperCase(),
        sasCode,
        fileName: safeFileName,
        mimeType: manifest.mimeType || 'application/octet-stream',
        totalSizeBytes
      });
      if (!approved) {
        await writeSocketAsync(socket, encodeEnvelopeFrame(makeEnvelope(MESSAGE_TYPES.TRANSFER_REJECT, sessionId, this.localDeviceId, {
          reason: 'USER_DECLINED',
          detail: 'Receiver declined transfer'
        })));
        return;
      }

      await writeSocketAsync(socket, encodeEnvelopeFrame(makeEnvelope(MESSAGE_TYPES.TRANSFER_ACCEPT, sessionId, this.localDeviceId, {
        transferId: safeTransferId
      })));

      // 7. Receive bounded binary chunks into confined staging file
      stagingFile = resolveConfinedFile(this.stagingDir, `${safeTransferId}.incoming.part`);
      const outFd = fs.openSync(stagingFile, 'w');
      let receivedBytes = 0;
      try {
        let frames = 0;
        while (receivedBytes < totalSizeBytes) {
          const { data } = await reader.readChunk();
          if (receivedBytes + data.length > totalSizeBytes) {
            throw new Error('Sender exceeded declared file size');
          }
          fs.writeSync(outFd, data, 0, data.length, receivedBytes);
          receivedBytes += data.length;
          frames++;
          this.onProgress({
            transferId: safeTransferId,
            fileName: safeFileName,
            completedBytes: receivedBytes,
            totalBytes: totalSizeBytes,
            status: 'RECEIVING'
          });
          if (frames > 1_000_000) throw new Error('Exceeded frame limit');
        }
        fs.fsyncSync(outFd);
      } finally {
        fs.closeSync(outFd);
      }

      // 8. Full-file HyperVerify SHA-256 check
      const actualHash = await computeFileSha256(stagingFile);
      if (!constantTimeEqualsStr(String(manifest.sha256Hex || '').toLowerCase(), actualHash.toLowerCase())) {
        fs.rmSync(stagingFile, { force: true });
        stagingFile = null;
        await writeSocketAsync(socket, encodeEnvelopeFrame(makeEnvelope(MESSAGE_TYPES.TRANSFER_REJECT, sessionId, this.localDeviceId, {
          reason: 'SIGNATURE_INVALID',
          detail: 'SHA-256 verification failed'
        })));
        return;
      }

      const finalFile = resolveConfinedFile(this.outputDir, safeFileName);
      if (fs.existsSync(finalFile)) fs.rmSync(finalFile, { force: true });
      fs.renameSync(stagingFile, finalFile);
      stagingFile = null;

      await writeSocketAsync(socket, encodeEnvelopeFrame(makeEnvelope(MESSAGE_TYPES.TRANSFER_COMPLETE, sessionId, this.localDeviceId, {
        sha256Hex: actualHash
      })));

      this.onProgress({
        transferId: safeTransferId,
        fileName: safeFileName,
        completedBytes: totalSizeBytes,
        totalBytes: totalSizeBytes,
        status: 'COMPLETED'
      });
      await this.onFileReceived({
        transferId: safeTransferId,
        peerDeviceId: clientHello.senderDeviceId,
        peerDisplayName: peerHello.displayName || 'Peer Device',
        fileName: safeFileName,
        savedFile: finalFile,
        totalSizeBytes,
        sha256Hex: actualHash,
        sasCode,
        receivedAt: new Date().toISOString()
      });
    } catch (err) {
      if (stagingFile) {
        try { fs.rmSync(stagingFile, { force: true }); } catch {}
      }
      this.lastError = err.message;
      this.onError(err);
    } finally {
      try { socket.end(); } catch {}
    }
  }
}

async function sendLanFile(options) {
  const {
    host,
    port = DEFAULT_PORT,
    localDeviceId = `desktop-tx-${crypto.randomBytes(4).toString('hex')}`,
    localDisplayName = os.hostname() || 'OG Share Desktop',
    localPlatform = process.platform,
    localOsVersion = `${os.type()} ${os.release()}`,
    identity = createIdentityKeyPair(),
    fileName,
    mimeType = 'application/octet-stream',
    dataBuffer,
    filePath,
    chunkSizeBytes = 262_144,
    onSasReady = () => {},
    onProgress = () => {},
    corruptFirstByteForTest = false
  } = options;

  if (!host) throw new Error('Peer host cannot be blank');
  const payload = dataBuffer ? Buffer.from(dataBuffer) : fs.readFileSync(filePath);
  const safeName = sanitizeFileName(fileName || (filePath ? path.basename(filePath) : 'shared_file.bin'));
  const sha256Hex = crypto.createHash('sha256').update(payload).digest('hex');
  const chunks = planChunks(payload.length, chunkSizeBytes);
  const transferId = crypto.randomUUID();
  const sessionId = crypto.randomUUID();

  const socket = await new Promise((resolve, reject) => {
    const s = tls.connect({
      host,
      port,
      minVersion: 'TLSv1.3',
      maxVersion: 'TLSv1.3',
      // Ephemeral self-signed peer cert; authenticated immediately below via ECDSA P-256 + SAS.
      rejectUnauthorized: false
    });
    s.setTimeout(30_000, () => s.destroy(new Error('LAN send timeout')));
    s.once('secureConnect', () => resolve(s));
    s.once('error', reject);
  });

  try {
    verifyTls13Session(socket);
    const reader = new SocketFrameReader(socket);
    const nonceCache = new SeenNonceCache();

    // 1. Client HELLO
    await writeSocketAsync(socket, encodeEnvelopeFrame(makeEnvelope(MESSAGE_TYPES.HELLO, sessionId, localDeviceId, {
      displayName: localDisplayName,
      platform: localPlatform,
      osVersion: localOsVersion,
      publicKeyBase64: identity.publicKeyBase64,
      publicKeyFingerprint: identity.fingerprintSha256
    })));

    // 2. Server HELLO + AUTH_CHALLENGE
    const serverHelloFrame = await reader.readEnvelope(nonceCache);
    if (serverHelloFrame.type !== MESSAGE_TYPES.HELLO) throw new Error('Expected server HELLO');
    const serverHello = JSON.parse(serverHelloFrame.payloadJson || '{}');
    const serverFp = crypto.createHash('sha256').update(Buffer.from(serverHello.publicKeyBase64 || '', 'base64')).digest('hex');
    if (!constantTimeEqualsStr(serverFp, String(serverHello.publicKeyFingerprint || '').toLowerCase())) {
      throw new Error('Server public key fingerprint mismatch');
    }
    const serverChallengeFrame = await reader.readEnvelope(nonceCache);
    if (serverChallengeFrame.type !== MESSAGE_TYPES.AUTH_CHALLENGE) throw new Error('Expected server AUTH_CHALLENGE');
    const serverChallenge = JSON.parse(serverChallengeFrame.payloadJson || '{}');

    // 3. Client AUTH_CHALLENGE + AUTH_ACCEPT
    const localChallengeNonce = generateNonce(24);
    const sasCode = deriveShortVerificationCode(
      sessionId,
      identity.fingerprintSha256,
      serverFp,
      localChallengeNonce,
      serverChallenge.challengeNonce
    );
    const clientTranscript = buildChallengeTranscript(sessionId, localDeviceId, serverChallenge.challengeNonce, identity.fingerprintSha256);
    const clientSig = identity.sign(clientTranscript).toString('base64');

    await writeSocketAsync(socket, encodeEnvelopeFrame(makeEnvelope(MESSAGE_TYPES.AUTH_CHALLENGE, sessionId, localDeviceId, {
      challengeNonce: localChallengeNonce
    })));
    await writeSocketAsync(socket, encodeEnvelopeFrame(makeEnvelope(MESSAGE_TYPES.AUTH_ACCEPT, sessionId, localDeviceId, {
      sasCode,
      signatureBase64: clientSig,
      peerFingerprint: identity.fingerprintSha256
    })));

    // 4. Server AUTH_ACCEPT
    const serverAcceptFrame = await reader.readEnvelope(nonceCache);
    if (serverAcceptFrame.type !== MESSAGE_TYPES.AUTH_ACCEPT) throw new Error('Expected server AUTH_ACCEPT');
    const serverAccept = JSON.parse(serverAcceptFrame.payloadJson || '{}');
    const serverTranscript = buildChallengeTranscript(sessionId, serverHelloFrame.senderDeviceId, localChallengeNonce, serverFp);
    if (!identity.verify(serverHello.publicKeyBase64, serverTranscript, Buffer.from(serverAccept.signatureBase64 || '', 'base64'))) {
      throw new Error('Server ECDSA challenge signature failed verification');
    }
    if (!constantTimeEqualsStr(serverAccept.sasCode || '', sasCode)) {
      throw new Error('Server SAS code mismatch');
    }
    onSasReady(sasCode);

    // 5. TRANSFER_OFFER
    const manifest = {
      transferId,
      fileName: safeName,
      mimeType,
      totalSizeBytes: payload.length,
      chunkSizeBytes,
      chunkCount: chunks.length,
      sha256Hex,
      chunks
    };
    await writeSocketAsync(socket, encodeEnvelopeFrame(makeEnvelope(MESSAGE_TYPES.TRANSFER_OFFER, sessionId, localDeviceId, manifest)));

    // 6. Wait for ACCEPT / REJECT
    const decision = await reader.readEnvelope(nonceCache);
    if (decision.type === MESSAGE_TYPES.TRANSFER_REJECT) {
      const rej = JSON.parse(decision.payloadJson || '{}');
      throw new Error(`${rej.reason || 'REJECTED'}: ${rej.detail || 'Receiver declined'}`);
    }
    if (decision.type !== MESSAGE_TYPES.TRANSFER_ACCEPT) {
      throw new Error(`Unexpected response: ${decision.type}`);
    }

    // 7. Stream binary chunks
    let sent = 0;
    for (const chunk of chunks) {
      const slice = Buffer.from(payload.subarray(chunk.offsetBytes, chunk.offsetBytes + chunk.lengthBytes));
      if (corruptFirstByteForTest && chunk.index === 0 && slice.length > 0) {
        slice[0] ^= 0xff;
      }
      await writeSocketAsync(socket, encodeChunkFrame(chunk.index, slice));
      sent += slice.length;
      onProgress({ transferId, fileName: safeName, completedBytes: sent, totalBytes: payload.length, status: 'SENDING' });
    }

    // 8. Await TRANSFER_COMPLETE
    const finalFrame = await reader.readEnvelope(nonceCache);
    if (finalFrame.type === MESSAGE_TYPES.TRANSFER_REJECT) {
      const rej = JSON.parse(finalFrame.payloadJson || '{}');
      throw new Error(`${rej.reason || 'REJECTED'}: ${rej.detail || 'Verification failed'}`);
    }
    if (finalFrame.type !== MESSAGE_TYPES.TRANSFER_COMPLETE) {
      throw new Error(`Expected TRANSFER_COMPLETE, got ${finalFrame.type}`);
    }
    const done = JSON.parse(finalFrame.payloadJson || '{}');
    if (!constantTimeEqualsStr(String(done.sha256Hex || '').toLowerCase(), sha256Hex.toLowerCase())) {
      throw new Error('Receiver reported mismatched SHA-256');
    }

    return { transferId, fileName: safeName, totalSizeBytes: payload.length, sha256Hex, sasCode };
  } finally {
    try { socket.end(); } catch {}
  }
}

module.exports = { LanTransferServer, sendLanFile, listLocalLanAddresses };
