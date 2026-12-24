import { Identity, randomId } from './crypto.js';
import { PeerLink } from './link.js';
import { Api, Emitter, Signal } from './signal.js';
import { TransferManager } from './transfer.js';

/** Invitation links keep everything after '#', which browsers never send to a server. */
export function buildInvite(baseUrl, { sessionId, token, secret }) {
  return `${baseUrl}#s=${sessionId}&t=${token}&k=${secret}`;
}

export function parseInvite(text) {
  const hash = String(text).split('#')[1];
  if (!hash) return null;
  const p = new URLSearchParams(hash);
  const invite = { sessionId: p.get('s'), token: p.get('t'), secret: p.get('k') };
  const valid = /^[\w-]{6,64}$/.test(invite.sessionId ?? '') && /^[\w-]{8,64}$/.test(invite.token ?? '') && /^[\w-]{22,64}$/.test(invite.secret ?? '');
  return valid ? invite : null;
}

/** A session as this device sees it. Emits 'change', 'peer', 'closed' and re-emits transfer events with the peer. */
class Session extends Emitter {
  constructor(client, id, inviteSecret, { invite, confirmed = [] } = {}) {
    super();
    Object.assign(this, { client, id, inviteSecret, invite });
    this.confirmed = new Set(confirmed);
    this.peers = new Map();
    this.pending = [];
    this.closedReason = null;
  }

  update({ kind, role, hostDeviceId, peers, pending, expiresAtMs, ...invite }) {
    Object.assign(this, { kind, role, hostDeviceId, expiresAtMs, pending: pending ?? [] });
    if (invite.numericCode) this.invite = { ...invite, secret: this.inviteSecret };
    else if (this.invite) this.invite.inviteExpiresAtMs = invite.inviteExpiresAtMs;
    const present = new Set(peers.map((p) => p.deviceId));
    for (const id of this.peers.keys()) if (!present.has(id)) this.dropPeer(id);
    for (const peer of peers) this.addPeer(peer);
    this.emit('change', this);
  }

  /** What a reloaded page needs to return with restore(). Contains the invitation secret, so keep it on this device. */
  saved() {
    return { id: this.id, secret: this.inviteSecret, invite: this.invite, confirmed: [...this.confirmed] };
  }

  get isManager() {
    return this.role === 'HOST' || this.role === 'CO_HOST';
  }

  addPeer(info) {
    const existing = this.peers.get(info.deviceId);
    if (existing) {
      Object.assign(existing, { role: info.role });
      return existing.link.reachable(info.online);
    }
    const { client } = this;
    const link = new PeerLink({
      signal: client.signal, identity: client.identity, sessionId: this.id, peerId: info.deviceId,
      inviteSecret: this.inviteSecret, platform: client.platform, options: client.options, peerTransports: info.transports,
    });
    const peer = { id: info.deviceId, name: info.displayName, platform: info.platform, role: info.role, link, confirmed: client.trusted.has(info.deviceId) || this.confirmed.has(info.deviceId) };
    Object.defineProperty(peer, 'verified', { get: () => peer.confirmed || link.inviteVerified });
    peer.transfers = new TransferManager({
      link,
      prepare: client.platform.prepare,
      maySend: () => this.role !== 'VIEWER',
      peerMaySend: () => peer.role !== 'VIEWER',
      trusted: () => peer.verified,
    });
    this.peers.set(peer.id, peer);
    link.on('state', () => this.emit('peer', peer));
    for (const type of ['transfer', 'change', 'progress']) {
      peer.transfers.on(type, (transfer) => this.emit(type === 'change' ? 'transferChange' : type, { peer, transfer }));
    }
    peer.transfers.on('change', (transfer) => client.record(peer, transfer));
    this.emit('peer', peer);
    link.reachable(info.online);
  }

  dropPeer(id) {
    const peer = this.peers.get(id);
    if (!peer) return;
    this.peers.delete(id);
    peer.link.close();
    this.emit('peer', peer);
  }

  /** The user compared the security code on both screens. */
  confirm(peer) {
    peer.confirmed = true;
    this.confirmed.add(peer.id);
    this.emit('peer', peer);
  }

  approve(deviceId, approved, role = 'SENDER') {
    return this.client.signal.request('APPROVAL_CONFIRM', this.id, { deviceId, approved, role }).finally(() => {
      this.pending = this.pending.filter((p) => p.deviceId !== deviceId);
      this.emit('change', this);
    });
  }

  setRole(deviceId, role) {
    return this.client.signal.request('SET_ROLE', this.id, { deviceId, role });
  }

  removePeer(deviceId) {
    return this.client.signal.request('REMOVE_PEER', this.id, { deviceId });
  }

  inviteDevice(deviceId) {
    return this.client.signal.request('INVITE_DEVICE', this.id, { deviceId });
  }

  async leave() {
    await this.client.signal.request('LEAVE_SESSION', this.id).catch(() => {});
    this.end('LEFT');
  }

  end(reason) {
    if (this.closedReason) return;
    this.closedReason = reason;
    this.client.sessions.delete(this.id);
    for (const id of [...this.peers.keys()]) this.dropPeer(id);
    this.emit('closed', reason);
  }

  handle({ type, payload }) {
    switch (type) {
      case 'PEER_JOINED':
        this.addPeer(payload.peer);
        this.pending = this.pending.filter((p) => p.deviceId !== payload.peer.deviceId);
        return this.emit('change', this);
      case 'PEER_LEFT':
        this.dropPeer(payload.deviceId);
        return this.emit('change', this);
      case 'PEER_STATE':
        return this.peers.get(payload.deviceId)?.link.reachable(payload.online);
      case 'JOIN_REQUEST':
        this.pending = [...this.pending.filter((p) => p.deviceId !== payload.peer.deviceId), payload.peer];
        this.emit('change', this);
        return this.emit('joinRequest', payload.peer);
      case 'ROLE_CHANGED':
        if (payload.deviceId === this.client.identity.id) this.role = payload.role;
        else if (this.peers.has(payload.deviceId)) this.peers.get(payload.deviceId).role = payload.role;
        return this.emit('change', this);
      case 'ICE_HINT':
        return this.peers.get(payload.from)?.link.receiveSignal(payload.data);
      case 'RELAY_TICKET':
        return this.peers.get(payload.peerDeviceId)?.link.receiveTicket(payload);
      case 'SESSION_CLOSED':
      case 'SESSION_EXPIRED':
        return this.end(type === 'SESSION_EXPIRED' ? 'EXPIRED' : payload.reason);
    }
  }
}

/**
 * OG Share online client. Emits 'state', 'invite' (from a contact), 'presence' and 'session'.
 *
 * platform: { WebSocket, RTCPeerConnection, store: { get, set }, prepare }
 * options:  { direct?: boolean, relay?: boolean, history?: boolean }
 */
export class OnlineClient extends Emitter {
  static async create({ baseUrl, device, platform, options = {} }) {
    const client = new OnlineClient();
    client.platform = platform;
    client.options = options;
    client.identity = await Identity.load(platform.store);
    client.trusted = new Set((await platform.store.get('trusted')) ?? []);
    client.api = new Api(baseUrl);
    client.sessions = new Map();
    client.waiting = new Map();
    client.expected = new Set(); // Sessions being joined or restored: messages may arrive before they are open.
    client.signal = new Signal({
      api: client.api, identity: client.identity, WebSocket: platform.WebSocket,
      device: { ...device, capabilities: ['ONLINE_V1', ...client.transports] },
    });
    client.signal.on('message', (message) => client.handle(message));
    client.signal.on('state', (state) => client.signalChanged(state));
    return client;
  }

  get transports() {
    return [...(this.platform.RTCPeerConnection && this.options.direct !== false ? ['WEBRTC_DC'] : []), 'RELAY'];
  }

  get participant() {
    return { transports: this.transports, allowRelay: this.options.relay !== false };
  }

  connect() {
    return this.signal.connect();
  }

  signalChanged(state) {
    this.emit('state', state);
    if (state !== 'online') return;
    for (const session of [...this.sessions.values()]) this.resume(session);
    for (const wait of [...this.waiting.values()]) wait.retry();
  }

  async resume(session) {
    try {
      const reply = await this.signal.request('RESUME_SESSION', session.id);
      session.update(reply.payload);
    } catch (error) {
      if (error.code === 'SESSION_NOT_FOUND') session.end('EXPIRED');
    }
  }

  /** Returns to a session after the page was reloaded. */
  async restore(saved) {
    this.expected.add(saved.id);
    try {
      const reply = await this.signal.request('RESUME_SESSION', saved.id);
      return this.open(saved.id, reply.payload, saved.secret, saved);
    } finally {
      this.expected.delete(saved.id);
    }
  }

  /** This device is still a member of a session it lost, for example with a closed tab. Tells the others instead of leaving them waiting. */
  async abandon(id) {
    if (this.expected.has(id)) return;
    this.expected.add(id);
    try {
      const { payload } = await this.signal.request('RESUME_SESSION', id);
      // Leaving as the host would end a room that others are still using.
      if (payload.kind === 'pair' || payload.role !== 'HOST') await this.signal.request('LEAVE_SESSION', id);
    } catch {
      // Already over.
    } finally {
      this.expected.delete(id);
    }
  }

  open(id, payload, inviteSecret, restored) {
    const known = this.sessions.get(id);
    if (known) {
      known.update(payload);
      return known;
    }
    const session = new Session(this, id, inviteSecret, restored);
    this.sessions.set(id, session);
    session.update(payload);
    this.emit('session', session);
    return session;
  }

  /** @param {{kind?: 'pair'|'room', approvalRequired?: boolean, ttlSeconds?: number}} settings */
  async createSession(settings = {}) {
    const secret = randomId(16); // Known only to people who see the link or QR code, never to the server.
    const reply = await this.signal.request('CREATE_SESSION', '-', { ...settings, ...this.participant });
    return this.open(reply.sessionId, reply.payload, secret);
  }

  /** Joins by link, by code, or by accepting a contact's invitation. Resolves once the host has let us in. */
  async join({ sessionId = '-', token, secret, code }, { onPending, signal } = {}) {
    const attempt = () => this.signal.request('JOIN_SESSION', sessionId, { ...this.participant, code }, token ? { oneTimeToken: token } : {});
    this.expected.add(sessionId);
    const reply = await attempt().finally(() => this.expected.delete(sessionId));
    if (signal?.aborted) {
      if (reply.type === 'SESSION_READY') this.abandon(reply.sessionId);
      throw signal.reason;
    }
    if (reply.type === 'SESSION_READY') return this.open(reply.sessionId, reply.payload, secret);
    onPending?.();
    return new Promise((resolve, reject) => {
      const id = reply.sessionId;
      const finish = (settle, value) => { this.waiting.delete(id); settle(value); };
      const ready = (payload) => finish(resolve, this.open(id, payload, secret));
      const fail = (reason) => finish(reject, new Error(reason === 'DECLINED' ? 'The host declined this device' : 'The invitation has expired'));
      this.waiting.set(id, {
        ready,
        fail,
        retry: () => attempt().then((again) => { if (again.type === 'SESSION_READY') ready(again.payload); }, (error) => finish(reject, error)),
      });
      signal?.addEventListener('abort', () => finish(reject, signal.reason), { once: true });
    });
  }

  handle(message) {
    const { type, sessionId, payload } = message;
    const wait = this.waiting.get(sessionId);
    if (wait) {
      if (type === 'SESSION_READY') return wait.ready(payload);
      if (type === 'SESSION_CLOSED' || type === 'SESSION_EXPIRED') return wait.fail(payload.reason);
    }
    if (type === 'SESSION_INVITE') return this.emit('invite', { sessionId, ...payload });
    if (type === 'PRESENCE') return this.emit('presence', payload);
    const session = this.sessions.get(sessionId);
    if (session) return session.handle(message);
    if (type === 'SESSION_READY' || type === 'ICE_HINT') this.abandon(sessionId);
  }

  // Contacts are remembered as verified identities, so later sessions need no code comparison.

  async addContact(peer) {
    if (!peer.verified) throw new Error('Verify the security code before saving this device');
    await this.api.call('PUT', `/v1/contacts/${peer.id}`);
    this.trusted.add(peer.id);
    await this.platform.store.set('trusted', [...this.trusted]);
  }

  async removeContact(id) {
    await this.api.call('DELETE', `/v1/contacts/${id}`);
    this.trusted.delete(id);
    await this.platform.store.set('trusted', [...this.trusted]);
  }

  async contacts() {
    return (await this.api.call('GET', '/v1/contacts')).contacts;
  }

  /** Optional history: sizes and outcome only, never file names. */
  record(peer, transfer) {
    if (!this.options.history || !transfer.finished) return;
    this.api.call('PUT', `/v1/transfers/${transfer.id}`, {
      peerDeviceId: peer.id,
      direction: transfer.direction,
      route: transfer.route ?? 'direct',
      status: transfer.status,
      totalBytes: transfer.bytes,
      transferredBytes: Math.min(transfer.bytes, transfer.done),
      averageBps: Math.round(transfer.averageBytesPerSecond),
    }).catch(() => {});
  }

  history() {
    return this.api.call('GET', '/v1/transfers').then((r) => r.transfers);
  }

  clearHistory() {
    return this.api.call('DELETE', '/v1/transfers');
  }

  async close() {
    for (const session of [...this.sessions.values()]) session.end('LEFT');
    this.signal.close();
  }
}
