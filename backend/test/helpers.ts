import { createHash, generateKeyPairSync, sign, type KeyObject } from 'node:crypto';
import WebSocket from 'ws';
import { loadConfig } from '../src/config.ts';
import { authTranscript } from '../src/devices.ts';
import { silentLogger } from '../src/logger.ts';
import { startServer } from '../src/server.ts';

/** TARGET=worker runs the same tests against the Cloudflare build in Cloudflare's own runtime. */
export const onWorker = process.env.TARGET === 'worker';

export async function boot(env: Record<string, string> = {}, fetcher?: typeof fetch) {
  const settings = { APP_ENV: 'test', STUN_URLS: 'none', RATE_LIMIT_FACTOR: '100', ...env };
  if (onWorker) return (await import('./worker-host.ts')).bootWorker(settings, fetcher);
  const config = loadConfig({ HOST: '127.0.0.1', PORT: '0', ...settings });
  const server = await startServer(config, { log: silentLogger, fetcher });
  return {
    ...addresses(`127.0.0.1:${server.port}`),
    metric: async (name: string) => server.metrics.get(name),
    close: () => server.close(),
  };
}

export const addresses = (host: string) => ({ host, http: `http://${host}`, ws: `ws://${host}` });
export type Booted = Awaited<ReturnType<typeof boot>>;

export interface Identity {
  privateKey: KeyObject;
  spki: Buffer;
  id: string;
}

export function newIdentity(curve = 'prime256v1'): Identity {
  const { privateKey, publicKey } = generateKeyPairSync('ec', { namedCurve: curve });
  const spki = publicKey.export({ format: 'der', type: 'spki' });
  return { privateKey, spki, id: createHash('sha256').update(spki).digest('hex') };
}

export async function call(server: Booted, method: string, path: string, body?: unknown, token?: string, headers: Record<string, string> = {}) {
  const response = await fetch(server.http + path, {
    method,
    headers: { ...(body ? { 'Content-Type': 'application/json' } : {}), ...(token ? { Authorization: `Bearer ${token}` } : {}), ...headers },
    body: body ? JSON.stringify(body) : undefined,
  });
  const text = await response.text();
  return { status: response.status, headers: response.headers, body: text.startsWith('{') ? JSON.parse(text) : text };
}

export async function register(server: Booted, identity = newIdentity(), overrides: Record<string, unknown> = {}) {
  const { body } = await call(server, 'POST', '/v1/auth/challenge');
  const signature = sign('sha256', authTranscript(server.host, body.challenge, identity.id), identity.privateKey);
  const result = await call(server, 'POST', '/v1/auth/register', {
    publicKeyBase64: identity.spki.toString('base64'),
    challenge: body.challenge,
    signatureBase64: signature.toString('base64'),
    displayName: 'Test device',
    platform: 'android',
    ...overrides,
  });
  return { identity, challenge: body.challenge, result, token: result.body.accessToken as string, id: identity.id };
}

/** Raw signaling client that records everything it receives. */
export class TestPeer {
  readonly socket: WebSocket;
  readonly inbox: any[] = [];
  readonly id: string;
  readonly token: string;
  closeCode: number | null = null;
  private waiters: (() => void)[] = [];
  private next = 0;

  private constructor(server: Booted, id: string, token: string) {
    this.id = id;
    this.token = token;
    this.socket = new WebSocket(`${server.ws}/v1/signal`);
    this.socket.on('message', (data) => { this.inbox.push(JSON.parse(String(data))); this.wake(); });
    this.socket.on('close', (code) => { this.closeCode = code; this.wake(); });
    this.socket.on('error', () => {});
  }

  static async connect(server: Booted, identity?: Identity): Promise<TestPeer> {
    const device = await register(server, identity);
    const peer = new TestPeer(server, device.id, device.token);
    await new Promise((resolve) => peer.socket.once('open', resolve));
    peer.send('HELLO', '-', { accessToken: device.token });
    await peer.until((m) => m.type === 'WELCOME');
    return peer;
  }

  private wake() {
    for (const waiter of this.waiters.splice(0)) waiter();
  }

  send(type: string, sessionId = '-', payload: Record<string, unknown> = {}, extra: Record<string, unknown> = {}) {
    this.socket.send(JSON.stringify({ protocol: 'OSP', version: '1.0.0', type, sessionId, payload, ...extra }));
  }

  async request(type: string, sessionId = '-', payload: Record<string, unknown> = {}, extra: Record<string, unknown> = {}) {
    const requestId = `r${this.next++}`;
    this.send(type, sessionId, payload, { requestId, ...extra });
    return this.until((m) => m.requestId === requestId);
  }

  /** Waits for, removes and returns the first matching message. */
  async until(match: (m: any) => boolean, timeoutMs = 3000): Promise<any> {
    const deadline = Date.now() + timeoutMs;
    for (;;) {
      const index = this.inbox.findIndex(match);
      if (index >= 0) return this.inbox.splice(index, 1)[0];
      const left = deadline - Date.now();
      if (left <= 0) throw new Error(`Timed out. Inbox: ${JSON.stringify(this.inbox)}`);
      await new Promise<void>((resolve) => { this.waiters.push(resolve); setTimeout(resolve, left); });
    }
  }

  async closed(): Promise<number> {
    while (this.closeCode === null) await new Promise<void>((resolve) => { this.waiters.push(resolve); setTimeout(resolve, 3000); });
    return this.closeCode;
  }
}

export async function pair(server: Booted, options: Record<string, unknown> = {}) {
  const [host, guest] = await Promise.all([TestPeer.connect(server), TestPeer.connect(server)]);
  const created = await host.request('CREATE_SESSION', '-', { approvalRequired: false, ...options });
  const joined = await guest.request('JOIN_SESSION', created.sessionId, {}, { oneTimeToken: created.payload.token });
  await host.until((m) => m.type === 'PEER_JOINED');
  return { host, guest, created, joined, sessionId: created.sessionId as string };
}

export function openRelay(server: Booted, ticket: string, lane = 0): Promise<{ socket: WebSocket; frames: Buffer[]; opened: Promise<void>; closed: Promise<number> }> {
  const socket = new WebSocket(`${server.ws}/v1/relay`);
  const frames: Buffer[] = [];
  let open!: () => void;
  const opened = new Promise<void>((resolve) => { open = resolve; });
  const closed = new Promise<number>((resolve) => socket.on('close', resolve));
  socket.on('message', (data: Buffer, isBinary) => { if (isBinary) frames.push(data); else open(); });
  socket.on('error', () => {});
  return new Promise((resolve) => socket.on('open', () => {
    socket.send(JSON.stringify({ ticket, lane }));
    resolve({ socket, frames, opened, closed });
  }));
}

/** Waits until `check` returns something, and returns it. */
export function until<T>(check: () => T | undefined | false | null, what: string, timeoutMs = 20_000): Promise<T> {
  return new Promise((resolve, reject) => {
    const started = Date.now();
    const poll = () => {
      const value = check();
      if (value) return resolve(value);
      if (Date.now() - started > timeoutMs) return reject(new Error(`Timed out waiting for ${what}`));
      setTimeout(poll, 5);
    };
    poll();
  });
}
