'use strict';

const crypto = require('node:crypto');
const fs = require('node:fs');
const http = require('node:http');
const os = require('node:os');
const path = require('node:path');
const { LanTransferServer, sendLanFile, listLocalLanAddresses } = require('./lan-engine');
const { detectEdgeDrop } = require('./edgedrop-autodetect');
const { DEFAULT_PORT, formatShortFingerprint } = require('./osp-protocol');

const UI_DIR = path.join(__dirname, 'ui');
const MIME = {
  '.html': 'text/html; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.js': 'text/javascript; charset=utf-8',
  '.json': 'application/json; charset=utf-8'
};

function readJsonBody(req, maxBytes = 64 * 1024) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    let total = 0;
    req.on('data', (chunk) => {
      total += chunk.length;
      if (total > maxBytes) {
        reject(new Error('Request body too large'));
        req.destroy();
        return;
      }
      chunks.push(chunk);
    });
    req.on('end', () => {
      try {
        resolve(chunks.length ? JSON.parse(Buffer.concat(chunks).toString('utf8')) : {});
      } catch (err) {
        reject(err);
      }
    });
    req.on('error', reject);
  });
}

function sendJson(res, status, data) {
  const body = JSON.stringify(data);
  res.writeHead(status, {
    'Content-Type': 'application/json; charset=utf-8',
    'Cache-Control': 'no-store',
    'X-Content-Type-Options': 'nosniff',
    'X-Frame-Options': 'DENY'
  });
  res.end(body);
}

/**
 * Starts the loopback-only (127.0.0.1) desktop companion UI server plus the real
 * LAN TLS 1.3 receiver server. Strict CSP, CSRF token, zero innerHTML, offline-first.
 */
async function startDesktopCompanion(options = {}) {
  const platformName = options.platformName || (
    process.platform === 'win32' ? 'Windows' :
      process.platform === 'darwin' ? 'macOS' : 'Linux'
  );
  const csrfToken = crypto.randomBytes(24).toString('hex');
  const pendingOffers = new Map();
  const receivedFiles = [];
  let lastProgress = null;
  let lastEdgeDetection = null;

  const lanServer = new LanTransferServer({
    localDisplayName: options.displayName || `${os.hostname()} (${platformName})`,
    localPlatform: process.platform,
    onApprovalRequest: (req) => new Promise((resolve) => {
      pendingOffers.set(req.offerId, { request: req, resolve });
    }),
    onFileReceived: (file) => {
      receivedFiles.unshift({
        transferId: file.transferId,
        fileName: file.fileName,
        peerDisplayName: file.peerDisplayName,
        totalSizeBytes: file.totalSizeBytes,
        sha256Hex: file.sha256Hex,
        sasCode: file.sasCode,
        receivedAt: file.receivedAt,
        savedFile: file.savedFile
      });
      if (receivedFiles.length > 50) receivedFiles.pop();
    },
    onProgress: (p) => { lastProgress = p; }
  });

  const lanPort = await lanServer.start(options.lanPort ?? DEFAULT_PORT);

  const server = http.createServer(async (req, res) => {
    const reqUrl = new URL(req.url || '/', 'http://127.0.0.1');
    const route = reqUrl.pathname;

    if (route.startsWith('/api/') && req.method === 'POST') {
      const provided = req.headers['x-ogshare-token'];
      if (provided !== csrfToken) {
        sendJson(res, 403, { error: 'Invalid session token' });
        return;
      }
    }

    if (route === '/api/state' && req.method === 'GET') {
      sendJson(res, 200, {
        platformName,
        deviceName: lanServer.localDisplayName,
        fingerprint: formatShortFingerprint(lanServer.identity.fingerprintSha256),
        lanPort,
        lanAddresses: listLocalLanAddresses(),
        outputDir: lanServer.outputDir,
        pendingOffers: Array.from(pendingOffers.values()).map((o) => o.request),
        receivedFiles,
        lastProgress,
        lastEdgeDetection,
        onlineMode: { connected: false, note: 'No online server connected — reserved for Arena.ai.' },
        token: csrfToken
      });
      return;
    }

    if (route === '/api/offers/decision' && req.method === 'POST') {
      try {
        const body = await readJsonBody(req);
        const entry = pendingOffers.get(body.offerId);
        if (!entry) return sendJson(res, 404, { error: 'Offer not found' });
        pendingOffers.delete(body.offerId);
        entry.resolve(Boolean(body.accept));
        sendJson(res, 200, { ok: true });
      } catch (err) {
        sendJson(res, 400, { error: err.message });
      }
      return;
    }

    if (route === '/api/edgedrop/detect' && req.method === 'POST') {
      try {
        const body = await readJsonBody(req);
        lastEdgeDetection = detectEdgeDrop(body.startX, body.startY, body.endX, body.endY);
        sendJson(res, 200, lastEdgeDetection);
      } catch (err) {
        sendJson(res, 400, { error: err.message });
      }
      return;
    }

    if (route === '/api/send' && req.method === 'POST') {
      try {
        const body = await readJsonBody(req, 32 * 1024);
        if (!body.host || !body.filePath || !fs.existsSync(body.filePath)) {
          return sendJson(res, 400, { error: 'Provide a valid peer host and existing local file path.' });
        }
        const result = await sendLanFile({
          host: String(body.host).trim(),
          port: Number(body.port) || DEFAULT_PORT,
          localDisplayName: lanServer.localDisplayName,
          identity: lanServer.identity,
          filePath: String(body.filePath),
          onProgress: (p) => { lastProgress = p; }
        });
        sendJson(res, 200, { ok: true, result });
      } catch (err) {
        sendJson(res, 500, { error: err.message });
      }
      return;
    }

    // Serve static desktop UI assets
    const fileMap = {
      '/': 'index.html',
      '/index.html': 'index.html',
      '/styles.css': 'styles.css',
      '/app.js': 'app.js'
    };
    const fileName = fileMap[route];
    if (!fileName) {
      res.writeHead(404);
      res.end('Not found');
      return;
    }
    const content = fs.readFileSync(path.join(UI_DIR, fileName));
    const ext = path.extname(fileName);
    res.writeHead(200, {
      'Content-Type': MIME[ext] || 'application/octet-stream',
      'Cache-Control': 'no-store',
      'X-Content-Type-Options': 'nosniff',
      'X-Frame-Options': 'DENY',
      'Content-Security-Policy': "default-src 'self'; script-src 'self'; style-src 'self'; connect-src 'self'; img-src 'self' data:; object-src 'none'; base-uri 'self'; frame-ancestors 'none'"
    });
    res.end(content);
  });

  const uiPort = await new Promise((resolve, reject) => {
    server.once('error', reject);
    server.listen(options.uiPort ?? 0, '127.0.0.1', () => {
      const addr = server.address();
      resolve(addr.port);
    });
  });

  return {
    uiUrl: `http://127.0.0.1:${uiPort}`,
    lanPort,
    lanServer,
    stop: async () => {
      await lanServer.stop();
      await new Promise((resolve) => server.close(() => resolve()));
    }
  };
}

module.exports = { startDesktopCompanion };
