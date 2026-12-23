import { timingSafeEqual } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { readFile } from 'node:fs/promises';
import http, { type IncomingMessage, type ServerResponse } from 'node:http';
import type { AddressInfo } from 'node:net';
import path from 'node:path';
import type { Duplex } from 'node:stream';
import { WebSocketServer, type WebSocket } from 'ws';
import type { Config } from './config.ts';
import { Database } from './db.ts';
import { Devices } from './devices.ts';
import { ApiError } from './errors.ts';
import { Hub, type Connection } from './hub.ts';
import { iceServers } from './ice.ts';
import { hashIp, jsonLogger, type Logger } from './logger.ts';
import { Metrics } from './metrics.ts';
import { RateLimiter } from './ratelimit.ts';
import { Relay, RELAY_CLOSE } from './relay.ts';
import { Releases } from './releases.ts';
import { Sessions } from './sessions.ts';
import { Transfers } from './transfers.ts';
import * as v from './validate.ts';

const VERSION = (JSON.parse(readFileSync(new URL('../package.json', import.meta.url), 'utf8')) as { version: string }).version;
const MAX_BODY = 32 * 1024;
const SWEEP_MS = 15_000;

const API_HEADERS = {
  'Cache-Control': 'no-store',
  'Content-Security-Policy': "default-src 'none'; frame-ancestors 'none'",
  'Referrer-Policy': 'no-referrer',
  'X-Content-Type-Options': 'nosniff',
  'X-Frame-Options': 'DENY',
};

const MIME: Record<string, string> = {
  '.html': 'text/html; charset=utf-8',
  '.js': 'text/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.svg': 'image/svg+xml',
};

export interface RunningServer {
  port: number;
  metrics: Metrics;
  sweep(): void;
  close(): Promise<void>;
}

export async function startServer(config: Config, options: { log?: Logger; fetcher?: typeof fetch } = {}): Promise<RunningServer> {
  const log = options.log ?? jsonLogger;
  const db = new Database(config.dbPath);
  const metrics = new Metrics();
  const limiter = new RateLimiter(config.rateLimitFactor);
  const devices = new Devices(db, config);
  const transfers = new Transfers(db, config);
  const releases = new Releases(config, log, options.fetcher);
  const relay = new Relay(config, db, metrics, log);
  const connections = new Map<string, Connection>();
  const sessions = new Sessions(db, {
    send: (deviceId, type, session, payload) => { hub.sendTo(deviceId, type, session.id, payload); },
    isOnline: (deviceId) => connections.has(deviceId),
    severRelay: (sessionId, deviceId) => relay.sever(sessionId, deviceId),
  });
  const hub: Hub = new Hub({ config, devices, sessions, relay, limiter, metrics, log, connections });

  const socketsByIp = new Map<string, number>();
  let socketCount = 0;
  let draining = false;
  metrics.gauge('sockets', () => socketCount);
  metrics.gauge('devices_online', () => connections.size);
  metrics.gauge('sessions_active', () => sessions.size);
  metrics.gauge('relay_links_active', () => relay.activeLinks);
  metrics.gauge('process_resident_bytes', () => process.memoryUsage.rss());

  /** Only the configured number of proxies is trusted, so clients cannot spoof their address. */
  function clientIp(req: IncomingMessage): string {
    const direct = req.socket.remoteAddress ?? 'unknown';
    if (config.trustProxyHops === 0) return direct;
    const hops = String(req.headers['x-forwarded-for'] ?? '').split(',').map((s) => s.trim()).filter(Boolean);
    return hops.at(-config.trustProxyHops) ?? direct;
  }

  function originAllowed(req: IncomingMessage): boolean {
    const origin = req.headers.origin;
    if (origin === undefined || config.allowedOrigins.has(origin)) return true;
    // A site served by this very process (development) is same-origin.
    return config.staticDir !== null && URL.parse(origin)?.host === req.headers.host;
  }

  function send(res: ServerResponse, status: number, body: unknown, headers: Record<string, string> = {}): void {
    const text = body === undefined ? '' : JSON.stringify(body);
    res.writeHead(status, { ...API_HEADERS, ...(text ? { 'Content-Type': 'application/json; charset=utf-8' } : {}), ...headers });
    res.end(text);
  }

  async function readJson(req: IncomingMessage): Promise<v.Json> {
    if (!/^application\/json\b/.test(req.headers['content-type'] ?? '')) throw new ApiError('BAD_REQUEST', 'Content-Type must be application/json');
    const chunks: Buffer[] = [];
    let size = 0;
    for await (const chunk of req as AsyncIterable<Buffer>) {
      size += chunk.length;
      if (size > MAX_BODY) throw new ApiError('BAD_REQUEST', 'Request body is too large');
      chunks.push(chunk);
    }
    try {
      return v.object(JSON.parse(Buffer.concat(chunks).toString('utf8')));
    } catch (error) {
      if (error instanceof ApiError) throw error;
      throw new ApiError('BAD_REQUEST', 'Request body is not valid JSON');
    }
  }

  function health() {
    let database = true;
    try {
      db.get('SELECT 1 AS ok');
    } catch {
      database = false;
    }
    return { status: database && !draining ? 'ok' : 'unavailable', version: VERSION, environment: config.env, relayEnabled: config.relayEnabled };
  }

  async function serveStatic(pathname: string, res: ServerResponse): Promise<boolean> {
    if (!config.staticDir) return false;
    if (pathname === '/config.json') { // The site and API share an origin here, so no address is needed.
      res.writeHead(200, { 'Content-Type': MIME['.json'], 'Cache-Control': 'no-cache' });
      res.end('{"apiBase":""}');
      return true;
    }
    const relative = pathname.endsWith('/') ? `${pathname}index.html` : pathname;
    const candidates = path.extname(relative) ? [relative] : [relative, `${relative}.html`];
    for (const candidate of candidates) {
      const file = path.join(config.staticDir, path.normalize(candidate));
      const type = MIME[path.extname(file)];
      if (!file.startsWith(config.staticDir + path.sep) || !type) continue;
      try {
        const content = await readFile(file);
        res.writeHead(200, { 'Content-Type': type, 'Cache-Control': 'no-cache', ...(await staticHeaders()) });
        res.end(content);
        return true;
      } catch {
        // Not found: try the next candidate.
      }
    }
    return false;
  }

  /** Serves the site with the same security headers it gets in production, so CSP mistakes show up early. */
  async function staticHeaders(): Promise<Record<string, string>> {
    const parsed = JSON.parse(await readFile(path.join(config.staticDir!, 'vercel.json'), 'utf8'));
    const all = (parsed.headers ?? []).find((h: { source: string }) => h.source === '/(.*)');
    return Object.fromEntries((all?.headers ?? []).map((h: { key: string; value: string }) => [h.key, h.value]));
  }

  async function route(req: IncomingMessage, res: ServerResponse): Promise<void> {
    const url = new URL(req.url ?? '/', 'http://internal');
    const method = req.method ?? 'GET';
    const at = `${method} ${url.pathname}`;

    if (at === 'GET /healthz') {
      const body = health();
      return send(res, body.status === 'ok' ? 200 : 503, body, { 'Access-Control-Allow-Origin': '*' });
    }
    if (at === 'GET /metrics') {
      const given = Buffer.from(req.headers.authorization ?? '');
      const expected = Buffer.from(`Bearer ${config.metricsToken}`);
      if (!config.metricsToken || given.length !== expected.length || !timingSafeEqual(given, expected)) throw new ApiError('NOT_FOUND', 'Not found');
      res.writeHead(200, { ...API_HEADERS, 'Content-Type': 'text/plain; version=0.0.4' });
      res.end(metrics.render());
      return;
    }
    if (!url.pathname.startsWith('/v1/')) {
      if (method === 'GET' && (await serveStatic(url.pathname, res))) return;
      throw new ApiError('NOT_FOUND', 'Not found');
    }

    if (!originAllowed(req)) throw new ApiError('FORBIDDEN', 'This website may not use the API');
    if (req.headers.origin) {
      res.setHeader('Access-Control-Allow-Origin', req.headers.origin);
      res.setHeader('Vary', 'Origin');
    }
    if (method === 'OPTIONS') {
      return send(res, 204, undefined, {
        'Access-Control-Allow-Methods': 'GET, POST, PUT, DELETE',
        'Access-Control-Allow-Headers': 'Authorization, Content-Type',
        'Access-Control-Max-Age': '600',
      });
    }
    const ip = clientIp(req);
    const limited = (name: 'http' | 'auth') => {
      if (limiter.take(name, ip)) return;
      metrics.inc('rate_limited_total');
      throw new ApiError('RATE_LIMITED', 'Too many requests, slow down');
    };
    limited('http');

    if (at === 'POST /v1/auth/challenge') {
      limited('auth');
      return send(res, 200, devices.createChallenge());
    }
    if (at === 'POST /v1/auth/register') {
      limited('auth');
      const result = devices.register(await readJson(req), req.headers.host ?? '');
      metrics.inc('devices_registered_total');
      return send(res, 200, result);
    }
    if (at === 'GET /v1/releases') {
      const result = await releases.list();
      if (!result) return send(res, 503, { error: { code: 'INTERNAL', message: 'Release data is temporarily unavailable' } });
      return send(res, 200, result, { 'Cache-Control': 'public, max-age=300' });
    }

    const device = devices.authenticate(/^Bearer (.+)$/.exec(req.headers.authorization ?? '')?.[1]);
    const [, , resource, id] = url.pathname.split('/');
    if (at === 'GET /v1/me') return send(res, 200, device);
    if (at === 'DELETE /v1/me') {
      sessions.removeDevice(device.id);
      hub.disconnect(device.id);
      devices.delete(device.id);
      return send(res, 204, undefined);
    }
    if (at === 'POST /v1/auth/revoke') {
      devices.revokeTokens(device.id);
      hub.disconnect(device.id);
      return send(res, 204, undefined);
    }
    if (at === 'GET /v1/ice') return send(res, 200, { iceServers: iceServers(config, device.id), ttlSeconds: config.turnTtlSeconds });

    if (resource === 'contacts') {
      if (at === 'GET /v1/contacts') {
        return send(res, 200, { contacts: devices.mutualContacts(device.id).map((c) => ({ ...c, online: connections.has(c.id) })) });
      }
      if (id && v.DEVICE_ID.test(id)) {
        if (method === 'PUT') {
          devices.addContact(device.id, id);
          return send(res, 200, { mutual: devices.areMutualContacts(device.id, id) });
        }
        if (method === 'DELETE') {
          devices.removeContact(device.id, id);
          return send(res, 204, undefined);
        }
      }
    }
    if (resource === 'transfers') {
      if (at === 'GET /v1/transfers') {
        const limit = Math.min(100, Math.max(1, Number(url.searchParams.get('limit')) || 50));
        const before = Number(url.searchParams.get('before')) || Number.MAX_SAFE_INTEGER;
        return send(res, 200, { transfers: transfers.list(device.id, limit, before) });
      }
      if (at === 'DELETE /v1/transfers') {
        transfers.delete(device.id);
        return send(res, 204, undefined);
      }
      if (id && method === 'PUT') {
        transfers.put(device.id, id, await readJson(req));
        return send(res, 204, undefined);
      }
      if (id && method === 'DELETE') {
        transfers.delete(device.id, id);
        return send(res, 204, undefined);
      }
    }
    throw new ApiError('NOT_FOUND', 'Not found');
  }

  const server = http.createServer((req, res) => {
    route(req, res).catch((error: unknown) => {
      const known = error instanceof ApiError ? error : new ApiError('INTERNAL', 'Something went wrong');
      if (!(error instanceof ApiError)) log('error', 'http.internal_error', { error: String(error) });
      if (known.code === 'RATE_LIMITED') res.setHeader('Retry-After', '10');
      if (!res.headersSent) send(res, known.status, { error: { code: known.code, message: known.message } });
      else res.end();
    });
  });
  server.requestTimeout = 15_000;
  server.headersTimeout = 10_000;

  const signalServer = new WebSocketServer({ noServer: true, maxPayload: 64 * 1024, perMessageDeflate: false });
  const relayServer = new WebSocketServer({ noServer: true, maxPayload: 512 * 1024, perMessageDeflate: false });

  function refuse(socket: Duplex, status: string): void {
    socket.end(`HTTP/1.1 ${status}\r\nConnection: close\r\nContent-Length: 0\r\n\r\n`);
  }

  server.on('upgrade', (req, socket, head) => {
    socket.on('error', () => socket.destroy());
    const pathname = new URL(req.url ?? '/', 'http://internal').pathname;
    const target = pathname === '/v1/signal' ? signalServer : pathname === '/v1/relay' ? relayServer : null;
    const ip = clientIp(req);
    if (!target) return refuse(socket, '404 Not Found');
    if (!originAllowed(req)) return refuse(socket, '403 Forbidden');
    if (draining || socketCount >= config.maxConnections) return refuse(socket, '503 Service Unavailable');
    if (!limiter.take('upgrade', ip) || (socketsByIp.get(ip) ?? 0) >= config.maxConnectionsPerIp) {
      metrics.inc('rate_limited_total');
      log('warn', 'upgrade.rate_limited', { client: hashIp(ip) });
      return refuse(socket, '429 Too Many Requests');
    }
    target.handleUpgrade(req, socket, head, (ws) => {
      socketCount++;
      socketsByIp.set(ip, (socketsByIp.get(ip) ?? 0) + 1);
      ws.on('close', () => {
        socketCount--;
        const left = (socketsByIp.get(ip) ?? 1) - 1;
        if (left > 0) socketsByIp.set(ip, left);
        else socketsByIp.delete(ip);
      });
      if (target === signalServer) hub.accept(ws, ip);
      else acceptRelay(ws);
    });
  });

  function acceptRelay(ws: WebSocket): void {
    ws.on('error', () => ws.terminate());
    const timer = setTimeout(() => ws.close(RELAY_CLOSE.badTicket, 'TICKET_TIMEOUT'), 10_000);
    ws.once('close', () => clearTimeout(timer));
    ws.once('message', (data: Buffer, isBinary: boolean) => {
      clearTimeout(timer);
      let body: { ticket?: unknown; lane?: unknown } = {};
      try {
        if (!isBinary && data.length < 1024) body = JSON.parse(data.toString('utf8')) ?? {};
      } catch {
        // Falls through to the bad-ticket close below.
      }
      relay.attach(ws, body.ticket, body.lane);
    });
  }

  function sweep(): void {
    devices.sweep();
    sessions.sweep();
    transfers.sweep();
    relay.sweep();
    limiter.sweep();
  }
  const sweeper = setInterval(sweep, SWEEP_MS);

  await new Promise<void>((resolve, reject) => {
    server.once('error', reject);
    server.listen(config.port, config.host, resolve);
  });
  const { port } = server.address() as AddressInfo;
  log('info', 'server.started', { port, environment: config.env, version: VERSION });

  return {
    port,
    metrics,
    sweep,
    async close() {
      draining = true;
      clearInterval(sweeper);
      const clients = [...signalServer.clients, ...relayServer.clients];
      const socketsClosed = Promise.all(clients.map((ws) => new Promise<void>((resolve) => ws.once('close', () => resolve()))));
      for (const ws of clients) ws.close(1012, 'RESTARTING');
      const closed = new Promise<void>((resolve) => server.close(() => resolve()));
      setTimeout(() => {
        for (const ws of clients) ws.terminate();
        server.closeAllConnections();
      }, 2000).unref();
      server.closeIdleConnections();
      await Promise.all([closed, socketsClosed]); // Socket close handlers still write to the database.
      relay.flushUsage();
      db.close();
      log('info', 'server.stopped');
    },
  };
}
