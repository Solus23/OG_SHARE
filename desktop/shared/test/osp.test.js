'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const crypto = require('node:crypto');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { LanTransferServer, sendLanFile } = require('../lan-engine');
const { detectEdgeDrop } = require('../edgedrop-autodetect');
const { sanitizeFileName, deriveShortVerificationCode } = require('../osp-protocol');

function makeTempDirs() {
  const root = fs.mkdtempSync(path.join(os.tmpdir(), 'ogshare-desktop-test-'));
  const staging = path.join(root, 'staging');
  const received = path.join(root, 'received');
  fs.mkdirSync(staging, { recursive: true });
  fs.mkdirSync(received, { recursive: true });
  return { root, staging, received };
}

test('TLS 1.3 LAN transfer accepts, streams 600KB, verifies SHA-256, matches SAS, and sanitizes filename', async () => {
  const dirs = makeTempDirs();
  const payload = crypto.randomBytes(600 * 1024);
  const expectedHash = crypto.createHash('sha256').update(payload).digest('hex');
  let serverSas = '';
  let clientSas = '';
  let receivedRecord = null;

  const server = new LanTransferServer({
    localDeviceId: 'desk-rx',
    localDisplayName: 'Desktop Receiver',
    stagingDir: dirs.staging,
    outputDir: dirs.received,
    onApprovalRequest: async (req) => {
      serverSas = req.sasCode;
      assert.equal(req.fileName, 'evil.bin');
      return true;
    },
    onFileReceived: (rec) => {
      receivedRecord = rec;
    }
  });

  const port = await server.start(0, '127.0.0.1');
  try {
    const res = await sendLanFile({
      host: '127.0.0.1',
      port,
      fileName: '../../evil.bin',
      dataBuffer: payload,
      onSasReady: (code) => { clientSas = code; }
    });
    assert.equal(res.fileName, 'evil.bin');
    assert.equal(res.sha256Hex, expectedHash);
    assert.equal(clientSas.length, 6);
    assert.equal(clientSas, serverSas);
    assert.ok(receivedRecord);
    assert.deepEqual(fs.readFileSync(receivedRecord.savedFile), payload);
  } finally {
    await server.stop();
    fs.rmSync(dirs.root, { recursive: true, force: true });
  }
});

test('TLS 1.3 LAN transfer decline writes no file', async () => {
  const dirs = makeTempDirs();
  const server = new LanTransferServer({
    stagingDir: dirs.staging,
    outputDir: dirs.received,
    onApprovalRequest: async () => false
  });
  const port = await server.start(0, '127.0.0.1');
  try {
    await assert.rejects(
      () => sendLanFile({
        host: '127.0.0.1',
        port,
        fileName: 'blocked.txt',
        dataBuffer: Buffer.from('nope')
      }),
      /USER_DECLINED/
    );
    assert.equal(fs.readdirSync(dirs.received).length, 0);
  } finally {
    await server.stop();
    fs.rmSync(dirs.root, { recursive: true, force: true });
  }
});

test('TLS 1.3 LAN transfer corrupted byte fails HyperVerify SHA-256 and deletes staging file', async () => {
  const dirs = makeTempDirs();
  const server = new LanTransferServer({
    stagingDir: dirs.staging,
    outputDir: dirs.received,
    onApprovalRequest: async () => true
  });
  const port = await server.start(0, '127.0.0.1');
  try {
    await assert.rejects(
      () => sendLanFile({
        host: '127.0.0.1',
        port,
        fileName: 'corrupt.bin',
        dataBuffer: Buffer.from('integrity-check-payload'),
        corruptFirstByteForTest: true
      }),
      /SHA-256 verification failed/
    );
    assert.equal(fs.readdirSync(dirs.received).length, 0);
    assert.equal(fs.readdirSync(dirs.staging).length, 0);
  } finally {
    await server.stop();
    fs.rmSync(dirs.root, { recursive: true, force: true });
  }
});

test('SAS derivation is order-independent and filename sanitizer blocks traversal', () => {
  const a = deriveShortVerificationCode('sess-1', 'abcd', 'ef01', 'nonce-1', 'nonce-2');
  const b = deriveShortVerificationCode('sess-1', 'EF01', 'ABCD', 'nonce-2', 'nonce-1');
  assert.equal(a, b);
  assert.match(a, /^\d{6}$/);
  assert.equal(sanitizeFileName('..\\..\\secret?.pdf'), 'secret_.pdf');
});

test('EdgeDrop auto-detect identifies zones, methods, and directions consistently', () => {
  assert.equal(detectEdgeDrop(0.5, 0.5, 0.92, 0.5).zone, 'RIGHT');
  assert.equal(detectEdgeDrop(0.5, 0.5, 0.92, 0.5).method, 'EDGE_FLING');
  assert.equal(detectEdgeDrop(0.5, 0.5, 0.08, 0.5).zone, 'LEFT');
  assert.equal(detectEdgeDrop(0.5, 0.65, 0.5, 0.78).zone, 'FLOATING_DOCK');
  assert.equal(detectEdgeDrop(0.5, 0.65, 0.5, 0.78).method, 'DOCK_DROP');
  assert.equal(detectEdgeDrop(0.05, 0.5, 0.5, 0.5).direction, 'COMPUTER_TO_PHONE');
  assert.equal(detectEdgeDrop(0.4, 0.4, 0.52, 0.45).zone, 'DESKTOP_WORKSPACE');
  assert.equal(detectEdgeDrop(0.5, 0.5, 0.51, 0.51).zone, null);
});
