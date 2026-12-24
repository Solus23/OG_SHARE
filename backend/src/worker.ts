import { EventEmitter } from 'node:events';
import { createApp, MAX_MESSAGE, type App } from './app.ts';
import { loadConfig } from './config.ts';
import { MIGRATIONS, type Database, type Row, type Value } from './db.ts';
import type { Logger } from './logger.ts';
import type { PeerSocket } from './socket.ts';

// The few Cloudflare types used here; the full package conflicts with @types/node.
interface CfSocket {
  binaryType: string;
  readonly bufferedAmount?: number;
  accept(): void;
  send(data: string | ArrayBufferView): void;
  close(code?: number, reason?: string): void;
  addEventListener(type: string, listener: (event: { data?: string | ArrayBuffer }) => void): void;
}
declare const WebSocketPair: new () => { 0: CfSocket; 1: CfSocket };
interface Storage {
  sql: { exec(sql: string, ...params: Value[]): { toArray(): Row[] } };
  transactionSync(work: () => void): void;
}
interface Env {
  SERVER: { idFromName(name: string): unknown; get(id: unknown, options?: { locationHint?: string }): { fetch(request: Request): Promise<Response> } };
  LOCATION?: string;
  [setting: string]: unknown;
}

const log: Logger = (level, event, fields = {}) => console.log(JSON.stringify({ level, event, ...fields }));

class DurableDatabase implements Database {
  private readonly storage: Storage;

  constructor(storage: Storage) {
    this.storage = storage;
    storage.sql.exec('CREATE TABLE IF NOT EXISTS schema_version (version INTEGER NOT NULL)');
    const version = Number(this.get('SELECT MAX(version) AS version FROM schema_version')?.version ?? 0);
    for (let i = version; i < MIGRATIONS.length; i++) {
      storage.transactionSync(() => {
        storage.sql.exec(MIGRATIONS[i]!);
        storage.sql.exec('INSERT INTO schema_version (version) VALUES (?)', i + 1);
      });
    }
  }

  run(sql: string, ...params: Value[]): void {
    this.storage.sql.exec(sql, ...params);
  }

  get(sql: string, ...params: Value[]): Row | undefined {
    return this.all(sql, ...params)[0];
  }

  all(sql: string, ...params: Value[]): Row[] {
    return this.storage.sql.exec(sql, ...params).toArray();
  }

  close(): void {}
}

const CLOSE_TIMEOUT_MS = 5000;
const DRAIN_CHECK_MS = 20;
const DRAINED_BYTES = 256 * 1024;
/** Limits what is held while a socket is paused. The instance has 128 MB in total. */
const MAX_HELD_PER_SOCKET = 20 * 1024 * 1024;
const MAX_HELD_TOTAL = 64 * 1024 * 1024;
let heldTotal = 0;

/**
 * Gives a Cloudflare socket the "ws" behaviour the server expects. Cloudflare cannot stop reading, so messages that
 * arrive while paused are held here up to a limit. bufferedAmount can read 0 although the receiver is stalled, so it
 * does not protect memory by itself: RELAY_MAX_LINKS must stay low.
 */
class Socket extends EventEmitter implements PeerSocket {
  readyState = 1;
  isPaused = false;
  private readonly raw: CfSocket;
  private heard = true;
  private held: { bytes: Buffer; binary: boolean }[] = [];
  private heldBytes = 0;
  private drained: (() => void) | undefined;
  private drainTimer: ReturnType<typeof setInterval> | undefined;

  constructor(raw: CfSocket, maxMessage: number) {
    super();
    this.raw = raw;
    raw.binaryType = 'arraybuffer';
    raw.addEventListener('message', ({ data }) => {
      this.heard = true;
      if (this.readyState !== 1) return;
      const binary = typeof data !== 'string';
      const bytes = binary ? Buffer.from(data!) : Buffer.from(data, 'utf8');
      if (bytes.length > maxMessage) return this.close(1009, 'TOO_LARGE');
      if (!this.isPaused) return void this.emit('message', bytes, binary);
      if (this.heldBytes + bytes.length > MAX_HELD_PER_SOCKET || heldTotal + bytes.length > MAX_HELD_TOTAL) return this.close(1013, 'TOO_FAR_BEHIND');
      this.held.push({ bytes, binary });
      this.hold(bytes.length);
    });
    raw.addEventListener('close', () => this.ended());
    raw.addEventListener('error', () => this.ended());
    raw.accept();
  }

  get bufferedAmount(): number {
    return this.raw.bufferedAmount ?? 0;
  }

  private hold(bytes: number): void {
    this.heldBytes += bytes;
    heldTotal += bytes;
  }

  private release(): void {
    clearInterval(this.drainTimer);
    this.drainTimer = undefined;
    this.held = [];
    this.hold(-this.heldBytes);
  }

  private ended(code?: number, reason?: string): void {
    if (this.readyState === 3) return;
    this.readyState = 3;
    this.release();
    try {
      this.raw.close(code, reason);
    } catch {
      // Already closed.
    }
    this.emit('close');
  }

  send(data: string | Buffer, _options?: object, done?: () => void): void {
    if (this.readyState !== 1) return;
    try {
      this.raw.send(data);
    } catch {
      return this.ended();
    }
    if (!done) return;
    if (this.bufferedAmount <= DRAINED_BYTES) return done();
    // The relay passes the same callback for every message on a socket, so only the latest one matters.
    this.drained = done;
    this.drainTimer ??= setInterval(() => {
      if (this.bufferedAmount > DRAINED_BYTES) return;
      clearInterval(this.drainTimer);
      this.drainTimer = undefined;
      this.drained?.();
    }, DRAIN_CHECK_MS);
  }

  close(code = 1000, reason = ''): void {
    if (this.readyState !== 1) return;
    this.readyState = 2;
    this.release();
    try {
      this.raw.close(code, reason);
    } catch {
      return this.ended();
    }
    setTimeout(() => this.ended(), CLOSE_TIMEOUT_MS);
  }

  terminate(): void {
    this.ended(1011, 'TERMINATED');
  }

  /** Cloudflare sends no pings of its own. Clients send PING every 20 s, so anything heard since the last check counts. */
  ping(): void {
    if (this.heard) this.emit('pong');
    this.heard = false;
  }

  pause(): void {
    this.isPaused = true;
  }

  resume(): void {
    this.isPaused = false;
    // Handling a message may pause again.
    while (!this.isPaused && this.readyState === 1) {
      const next = this.held.shift();
      if (!next) return;
      this.hold(-next.bytes.length);
      this.emit('message', next.bytes, next.binary);
    }
  }
}

/** The single instance that holds every session, like the single Node process. */
export class OgShareServer {
  private readonly storage: Storage;
  private readonly env: Env;
  private app: App | null = null;

  constructor(state: { storage: Storage }, env: Env) {
    this.storage = state.storage;
    this.env = env;
  }

  private start(origin: string): App {
    const settings = Object.fromEntries(Object.entries(this.env).filter((e): e is [string, string] => typeof e[1] === 'string'));
    const publicUrl = settings.PUBLIC_URL || origin;
    const config = loadConfig({
      WEB_URL: publicUrl,
      ...settings,
      PUBLIC_URL: publicUrl,
      // The website is served from the same address.
      ALLOWED_ORIGINS: [new URL(publicUrl).origin, settings.ALLOWED_ORIGINS].filter(Boolean).join(','),
      DATA_DIR: 'durable-object',
    });
    return createApp(config, new DurableDatabase(this.storage), log);
  }

  async fetch(request: Request): Promise<Response> {
    const url = new URL(request.url);
    const app = (this.app ??= this.start(url.origin));
    const header = (name: string) => request.headers.get(name) ?? undefined;
    const ip = header('cf-connecting-ip') ?? 'unknown';

    if (header('upgrade')?.toLowerCase() === 'websocket') {
      const upgrade = app.upgrade(url.pathname, header('origin'), url.host, ip);
      if ('refused' in upgrade) return new Response(null, { status: upgrade.refused });
      const pair = new WebSocketPair();
      upgrade.accept(new Socket(pair[1], MAX_MESSAGE[upgrade.kind]));
      return new Response(null, { status: 101, webSocket: pair[0] } as ResponseInit);
    }
    const response = await app.handle({
      method: request.method,
      url,
      host: url.host,
      ip,
      header,
      body: request.body as AsyncIterable<Uint8Array> | null,
    });
    return new Response(response.status === 204 ? null : response.body, response);
  }
}

export default {
  fetch(request: Request, env: Env): Promise<Response> {
    return env.SERVER.get(env.SERVER.idFromName('main'), { locationHint: env.LOCATION }).fetch(request);
  },
};
