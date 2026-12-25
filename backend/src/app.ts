import { timingSafeEqual } from 'node:crypto';
import packageJson from '../package.json' with { type: 'json' };
import type { Config } from './config.ts';
import type { Database } from './db.ts';
import { Devices } from './devices.ts';
import { ApiError } from './errors.ts';
import { Hub, type Connection } from './hub.ts';
import { iceServers } from './ice.ts';
import { hashIp, type Logger } from './logger.ts';
import { Metrics } from './metrics.ts';
import { RateLimiter } from './ratelimit.ts';
import { Relay, RELAY_CLOSE } from './relay.ts';
import { Releases } from './releases.ts';
import { Sessions } from './sessions.ts';
import type { PeerSocket } from './socket.ts';
import { Transfers } from './transfers.ts';
import * as v from './validate.ts';

const MAX_BODY = 32 * 1024;
const TICK_MS = 15_000;
/** Database cleanup reads whole tables, and free hosts limit rows read per day. */
const SWEEP_EVERY_TICKS = 40;

/** Largest accepted WebSocket message. */
export const MAX_MESSAGE = { signal: 64 * 1024, relay: 512 * 1024 } as const;

const API_HEADERS = {
  'Cache-Control': 'no-store',
  'Content-Security-Policy': "default-src 'none'; frame-ancestors 'none'",
  'Referrer-Policy': 'no-referrer',
  'X-Content-Type-Options': 'nosniff',
  'X-Frame-Options': 'DENY',
};

export interface ApiRequest {
  method: string;
  url: URL;
  host: string;
  ip: string;
  header(name: string): string | undefined;
  body: AsyncIterable<Uint8Array> | null;
}

export interface ApiResponse {
  status: number;
  headers: Record<string, string>;
  body: string;
}

export type Upgrade = { refused: number } | { kind: 'signal' | 'relay'; accept(socket: PeerSocket): void };

export type App = ReturnType<typeof createApp>;

/** The whole service without a listener. server.ts runs it on Node, worker.ts on Cloudflare. */
export function createApp(config: Config, db: Database, log: Logger, fetcher?: typeof fetch) {
  const metrics = new Metrics();
  const limiter = new RateLimiter(config.rateLimitFactor);
  const devices = new Devices(db, config);
  const transfers = new Transfers(db, config);
  const releases = new Releases(config, log, fetcher);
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

  function originAllowed(origin: string | undefined, host: string): boolean {
    if (origin === undefined || config.allowedOrigins.has(origin)) return true;
    // A site served by this very process (development) is same-origin.
    return config.staticDir !== null && URL.parse(origin)?.host === host;
  }

  function reply(status: number, body: unknown, headers: Record<string, string> = {}): ApiResponse {
    const text = body === undefined ? '' : JSON.stringify(body);
    return { status, headers: { ...API_HEADERS, ...(text ? { 'Content-Type': 'application/json; charset=utf-8' } : {}), ...headers }, body: text };
  }

  async function readJson(req: ApiRequest): Promise<v.Json> {
    if (!/^application\/json\b/.test(req.header('content-type') ?? '')) throw new ApiError('BAD_REQUEST', 'Content-Type must be application/json');
    const chunks: Uint8Array[] = [];
    let size = 0;
    for await (const chunk of req.body ?? []) {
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
    return { status: database && !draining ? 'ok' : 'unavailable', version: packageJson.version, environment: config.env, relayEnabled: config.relayEnabled };
  }

  async function handle(req: ApiRequest): Promise<ApiResponse> {
    const origin = req.header('origin');
    const cors: Record<string, string> =
      origin && req.url.pathname.startsWith('/v1/') && originAllowed(origin, req.host) ? { 'Access-Control-Allow-Origin': origin, Vary: 'Origin' } : {};
    try {
      const response = await route(req);
      return { ...response, headers: { ...response.headers, ...cors } };
    } catch (error) {
      const known = error instanceof ApiError ? error : new ApiError('INTERNAL', 'Something went wrong');
      if (!(error instanceof ApiError)) log('error', 'http.internal_error', { error: String(error) });
      const retry: Record<string, string> = known.code === 'RATE_LIMITED' ? { 'Retry-After': '10' } : {};
      return reply(known.status, { error: { code: known.code, message: known.message } }, { ...retry, ...cors });
    }
  }

  async function route(req: ApiRequest): Promise<ApiResponse> {
    const { method, url } = req;
    const at = `${method} ${url.pathname}`;

    if (at === 'GET /healthz') {
      const body = health();
      return reply(body.status === 'ok' ? 200 : 503, body, { 'Access-Control-Allow-Origin': '*' });
    }
    if (at === 'GET /metrics') {
      const given = Buffer.from(req.header('authorization') ?? '');
      const expected = Buffer.from(`Bearer ${config.metricsToken}`);
      if (!config.metricsToken || given.length !== expected.length || !timingSafeEqual(given, expected)) throw new ApiError('NOT_FOUND', 'Not found');
      return { status: 200, headers: { ...API_HEADERS, 'Content-Type': 'text/plain; version=0.0.4' }, body: metrics.render() };
    }
    if (!url.pathname.startsWith('/v1/')) throw new ApiError('NOT_FOUND', 'Not found');
    if (!originAllowed(req.header('origin'), req.host)) throw new ApiError('FORBIDDEN', 'This website may not use the API');
    if (method === 'OPTIONS') {
      return reply(204, undefined, {
        'Access-Control-Allow-Methods': 'GET, POST, PUT, DELETE',
        'Access-Control-Allow-Headers': 'Authorization, Content-Type',
        'Access-Control-Max-Age': '600',
      });
    }
    const limited = (name: 'http' | 'auth') => {
      if (limiter.take(name, req.ip)) return;
      metrics.inc('rate_limited_total');
      throw new ApiError('RATE_LIMITED', 'Too many requests, slow down');
    };
    limited('http');

    if (at === 'POST /v1/auth/challenge') {
      limited('auth');
      return reply(200, devices.createChallenge());
    }
    if (at === 'POST /v1/auth/register') {
      limited('auth');
      const result = devices.register(await readJson(req), req.host);
      metrics.inc('devices_registered_total');
      return reply(200, result);
    }
    if (at === 'GET /v1/releases') {
      const result = await releases.list();
      if (!result) return reply(503, { error: { code: 'INTERNAL', message: 'Release data is temporarily unavailable' } });
      return reply(200, result, { 'Cache-Control': 'public, max-age=300' });
    }

    const device = devices.authenticate(/^Bearer (.+)$/.exec(req.header('authorization') ?? '')?.[1]);
    const [, , resource, id] = url.pathname.split('/');
    if (at === 'GET /v1/me') return reply(200, device);
    if (at === 'DELETE /v1/me') {
      sessions.removeDevice(device.id);
      hub.disconnect(device.id);
      devices.delete(device.id);
      return reply(204, undefined);
    }
    if (at === 'POST /v1/auth/revoke') {
      devices.revokeTokens(device.id);
      hub.disconnect(device.id);
      return reply(204, undefined);
    }
    if (at === 'GET /v1/ice') return reply(200, { iceServers: iceServers(config, device.id), ttlSeconds: config.turnTtlSeconds });

    if (resource === 'contacts') {
      if (at === 'GET /v1/contacts') {
        return reply(200, { contacts: devices.mutualContacts(device.id).map((c) => ({ ...c, online: connections.has(c.id) })) });
      }
      if (id && v.DEVICE_ID.test(id)) {
        if (method === 'PUT') {
          devices.addContact(device.id, id);
          return reply(200, { mutual: devices.areMutualContacts(device.id, id) });
        }
        if (method === 'DELETE') {
          devices.removeContact(device.id, id);
          return reply(204, undefined);
        }
      }
    }
    if (resource === 'transfers') {
      if (at === 'GET /v1/transfers') {
        const limit = Math.min(100, Math.max(1, Number(url.searchParams.get('limit')) || 50));
        const before = Number(url.searchParams.get('before')) || Number.MAX_SAFE_INTEGER;
        return reply(200, { transfers: transfers.list(device.id, limit, before) });
      }
      if (at === 'DELETE /v1/transfers') {
        transfers.delete(device.id);
        return reply(204, undefined);
      }
      if (id && method === 'PUT') {
        transfers.put(device.id, id, await readJson(req));
        return reply(204, undefined);
      }
      if (id && method === 'DELETE') {
        transfers.delete(device.id, id);
        return reply(204, undefined);
      }
    }
    throw new ApiError('NOT_FOUND', 'Not found');
  }

  /** Decides whether a WebSocket may open. The caller completes the handshake, then calls accept. */
  function upgrade(pathname: string, origin: string | undefined, host: string, ip: string): Upgrade {
    const kind = pathname === '/v1/signal' ? 'signal' : pathname === '/v1/relay' ? 'relay' : null;
    if (!kind) return { refused: 404 };
    if (!originAllowed(origin, host)) return { refused: 403 };
    if (draining || socketCount >= config.maxConnections) return { refused: 503 };
    if (!limiter.take('upgrade', ip) || (socketsByIp.get(ip) ?? 0) >= config.maxConnectionsPerIp) {
      metrics.inc('rate_limited_total');
      log('warn', 'upgrade.rate_limited', { client: hashIp(ip) });
      return { refused: 429 };
    }
    return {
      kind,
      accept(socket) {
        socketCount++;
        socketsByIp.set(ip, (socketsByIp.get(ip) ?? 0) + 1);
        socket.on('close', () => {
          socketCount--;
          const left = (socketsByIp.get(ip) ?? 1) - 1;
          if (left > 0) socketsByIp.set(ip, left);
          else socketsByIp.delete(ip);
        });
        if (kind === 'signal') hub.accept(socket, ip);
        else acceptRelay(socket);
      },
    };
  }

  function acceptRelay(ws: PeerSocket): void {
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
  let ticks = 0;
  const ticker = setInterval(() => {
    if (++ticks % SWEEP_EVERY_TICKS === 0) return sweep();
    sessions.sweep();
    relay.expireTickets();
  }, TICK_MS);

  return {
    metrics,
    handle,
    upgrade,
    sweep,
    /** Stops accepting work. Existing sockets may still close and write to the database. */
    drain() {
      draining = true;
      clearInterval(ticker);
    },
    close() {
      relay.flushUsage();
      limiter.stop();
      db.close();
    },
  };
}
