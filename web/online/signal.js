/** Backend access: REST calls, device sign-in and the self-healing signaling socket. */
export class Emitter {
  #handlers = new Map();

  on(type, handler) {
    if (!this.#handlers.has(type)) this.#handlers.set(type, new Set());
    this.#handlers.get(type).add(handler);
    return () => this.#handlers.get(type).delete(handler);
  }

  emit(type, detail) {
    for (const handler of [...(this.#handlers.get(type) ?? [])]) handler(detail);
  }
}

export class ApiError extends Error {
  constructor(code, message) {
    super(message);
    this.code = code;
  }
}

export class Api {
  constructor(baseUrl) {
    this.base = new URL(baseUrl);
    this.token = null;
  }

  async call(method, path, body) {
    const response = await fetch(new URL(path, this.base), {
      method,
      headers: {
        ...(body ? { 'Content-Type': 'application/json' } : {}),
        ...(this.token ? { Authorization: `Bearer ${this.token}` } : {}),
      },
      body: body ? JSON.stringify(body) : undefined,
      signal: AbortSignal.timeout(15_000),
      referrerPolicy: 'no-referrer',
    });
    const data = response.status === 204 ? null : await response.json().catch(() => null);
    if (!response.ok) throw new ApiError(data?.error?.code ?? 'INTERNAL', data?.error?.message ?? `Server answered ${response.status}`);
    return data;
  }

  async signIn(identity, device) {
    this.token = null;
    const { challenge } = await this.call('POST', '/v1/auth/challenge');
    const signatureBase64 = await identity.sign(`OSP-ONLINE-AUTH-V1|${this.base.host}|${challenge}|${identity.id}`);
    const result = await this.call('POST', '/v1/auth/register', { ...device, publicKeyBase64: identity.publicKey, challenge, signatureBase64 });
    this.token = result.accessToken;
  }

  socketUrl(path) {
    const url = new URL(path, this.base);
    url.protocol = url.protocol === 'https:' ? 'wss:' : 'ws:';
    return url.href;
  }
}

const PING_MS = 20_000;

/** Emits 'message' for pushes and 'state' with 'online' | 'connecting' | 'replaced' | 'closed'. */
export class Signal extends Emitter {
  constructor({ api, identity, device, WebSocket }) {
    super();
    Object.assign(this, { api, identity, device, WebSocket });
    this.state = 'closed';
    this.retryTimer = null;
    this.pending = new Map();
    this.nextId = 0;
    this.retries = 0;
  }

  setState(state) {
    if (this.state === state) return;
    this.state = state;
    this.emit('state', state);
  }

  /** Resolves once online. Later drops reconnect on their own. */
  async connect() {
    this.stopped = false;
    try {
      await this.open();
    } catch (error) {
      if (!this.retryTimer) this.retry();
      throw error;
    }
  }

  async open() {
    this.setState('connecting');
    if (!this.api.token) await this.api.signIn(this.identity, this.device);
    const socket = new this.WebSocket(this.api.socketUrl('/v1/signal'));
    this.socket = socket;
    await new Promise((resolve, reject) => {
      const timer = setTimeout(() => socket.close(), 15_000);
      socket.onopen = () => socket.send(this.encode('HELLO', '-', { accessToken: this.api.token }));
      socket.onmessage = (event) => {
        const message = JSON.parse(event.data);
        if (message.type === 'WELCOME') {
          clearTimeout(timer);
          this.welcome = message.payload;
          this.retries = 0;
          this.heartbeat = setInterval(() => this.ping(socket), PING_MS);
          this.setState('online');
          resolve();
        } else this.receive(message);
      };
      socket.onclose = (event) => {
        clearTimeout(timer);
        clearInterval(this.heartbeat);
        reject(new ApiError('OFFLINE', 'Could not reach the OG Share server'));
        this.dropped(socket, event.code);
      };
      socket.onerror = () => {};
    });
  }

  ping(socket) {
    this.request('PING').catch(() => socket.close());
  }

  dropped(socket, code) {
    if (this.socket !== socket) return;
    this.socket = null;
    for (const { reject } of this.pending.values()) reject(new ApiError('OFFLINE', 'The server connection was interrupted'));
    this.pending.clear();
    if (code === 4401) this.api.token = null;
    if (this.stopped) return this.setState('closed');
    // Another tab or device instance took over this identity; fighting over it would loop forever.
    if (code === 4409) return this.setState('replaced');
    this.retry();
  }

  retry() {
    this.setState('connecting');
    const delay = Math.min(30_000, 500 * 2 ** this.retries++) * (0.5 + Math.random() / 2);
    clearTimeout(this.retryTimer);
    this.retryTimer = setTimeout(() => {
      this.retryTimer = null;
      this.open().catch(() => { if (!this.retryTimer && !this.stopped && this.state !== 'replaced') this.retry(); });
    }, delay);
  }

  encode(type, sessionId, payload, extra) {
    return JSON.stringify({ protocol: 'OSP', version: '1.0.0', type, sessionId, timestampMs: Date.now(), payload, ...extra });
  }

  receive(message) {
    const waiting = message.requestId && this.pending.get(message.requestId);
    if (!waiting) return this.emit('message', message);
    this.pending.delete(message.requestId);
    clearTimeout(waiting.timer);
    if (message.type === 'ERROR') waiting.reject(new ApiError(message.payload.code, message.payload.message));
    else waiting.resolve(message);
  }

  send(type, sessionId, payload) {
    if (this.state !== 'online') return false;
    this.socket.send(this.encode(type, sessionId, payload));
    return true;
  }

  request(type, sessionId = '-', payload = {}, extra = {}) {
    if (this.state !== 'online') return Promise.reject(new ApiError('OFFLINE', 'Not connected to the OG Share server'));
    const requestId = String(++this.nextId);
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => {
        this.pending.delete(requestId);
        reject(new ApiError('OFFLINE', 'The server did not answer in time'));
      }, 10_000);
      this.pending.set(requestId, { resolve, reject, timer });
      this.socket.send(this.encode(type, sessionId, payload, { requestId, ...extra }));
    });
  }

  close() {
    this.stopped = true;
    clearTimeout(this.retryTimer);
    if (this.socket) this.socket.close(1000);
    else this.setState('closed');
  }
}
