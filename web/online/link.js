import { Emitter } from './signal.js';
import { Handshake, fromBase64, randomId, toBase64, utf8 } from './crypto.js';

const HANDSHAKE_TIMEOUT_MS = 10_000;
const DIRECT_TIMEOUT_MS = 12_000;
const RELAY_TIMEOUT_MS = 15_000;
const RELAY_DATA_LANES = 4;
const DC_HIGH_WATER = 4 * 1024 * 1024;
const DC_LOW_WATER = 1024 * 1024;
const decoder = new TextDecoder();

/** One ordered, encrypted stream over a data channel or a relay socket. */
class Lane {
  constructor(records, transport) {
    this.records = records;
    this.transport = transport;
    this.sending = Promise.resolve();
    this.receiving = Promise.resolve();
  }

  /** Encrypts eagerly, transmits in order, and resolves when more data may be queued. */
  send(plain) {
    const sealed = this.records.seal(plain);
    sealed.catch(() => {});
    this.sending = this.sending.then(async () => {
      const record = await sealed;
      this.transport.send(record);
      if (this.transport.drained) await this.transport.drained();
    });
    return this.sending;
  }
}

/**
 * Encrypted link to one peer: handshake over signaling, then WebRTC, then the relay when a direct path is
 * impossible. Reconnects by itself while the session lasts.
 *
 * Emits: 'state' ('connecting' | 'connected' | 'waiting' | 'failed' | 'closed'), 'control' (object), 'data' (bytes).
 */
export class PeerLink extends Emitter {
  constructor({ signal, identity, sessionId, peerId, inviteSecret, platform, options, peerTransports }) {
    super();
    Object.assign(this, { signal, identity, sessionId, peerId, inviteSecret, platform, options, peerTransports });
    this.initiator = identity.id < peerId;
    this.state = 'connecting';
    this.path = null;
    this.error = null;
    this.peerOnline = true;
    this.failures = 0;
    this.sas = null;
    this.inviteVerified = false;
    this.lanes = [];
    this.inbox = Promise.resolve();
  }

  setState(state, error = null) {
    this.error = error;
    if (this.state === state && !error) return;
    this.state = state;
    this.emit('state', state);
  }

  signalPeer(message) {
    return this.signal.send('ICE_HINT', this.sessionId, { to: this.peerId, data: JSON.stringify(message) });
  }

  /** Starts, or restarts, the connection. */
  start() {
    if (this.state === 'closed') return;
    this.teardown();
    this.setState('connecting');
    if (!this.initiator) {
      this.signalPeer({ t: 'want' });
      this.expect(HANDSHAKE_TIMEOUT_MS, 'The other device did not answer');
      return;
    }
    const attempt = this.begin(randomId(9));
    attempt.handshake.start().then((message) => { if (this.attempt === attempt) this.signalPeer(message); }, (e) => this.lost(e));
    this.expect(HANDSHAKE_TIMEOUT_MS, 'The other device did not answer');
  }

  begin(id) {
    let markReady;
    const ready = new Promise((resolve) => { markReady = resolve; });
    this.attempt = {
      id,
      ready,
      markReady,
      startedAt: Date.now(),
      handshake: new Handshake({
        identity: this.identity, peerId: this.peerId, sessionId: this.sessionId, attempt: id,
        initiator: this.initiator, inviteSecret: this.inviteSecret,
      }),
    };
    return this.attempt;
  }

  expect(ms, message) {
    clearTimeout(this.timer);
    this.timer = setTimeout(() => this.lost(new Error(message)), ms);
  }

  /** Handles peer signaling strictly in order. */
  receiveSignal(data) {
    this.inbox = this.inbox.then(() => this.handleSignal(JSON.parse(data))).catch((error) => this.lost(error));
  }

  async handleSignal(message) {
    if (this.state === 'closed') return;
    if (message.t === 'want') {
      const busy = this.attempt && this.state === 'connecting' && Date.now() - this.attempt.startedAt < 2000;
      if (this.initiator && !busy) this.start();
      return;
    }
    if (message.t === 'h1') {
      if (this.initiator) return;
      this.teardown();
      this.setState('connecting');
      this.begin(String(message.a));
      this.expect(HANDSHAKE_TIMEOUT_MS, 'The other device stopped answering');
    }
    const attempt = this.attempt;
    if (!attempt || message.a !== attempt.id) return; // Left over from an earlier attempt.
    if (message.t === 's') {
      const inner = JSON.parse(decoder.decode(await attempt.signal.open(fromBase64(message.d))));
      if (this.attempt === attempt) await this.orRelay(attempt, () => this.handleNegotiation(attempt, inner));
      return;
    }
    const reply = await attempt.handshake.receive(message);
    if (this.attempt !== attempt) return;
    if (attempt.handshake.authenticated) {
      attempt.signal = await attempt.handshake.channel('signal');
      this.sas = attempt.handshake.sas;
      this.inviteVerified ||= attempt.handshake.inviteVerified;
    }
    if (reply) this.signalPeer(reply);
    if (attempt.handshake.authenticated) await this.choosePath(attempt);
  }

  async negotiate(attempt, message) {
    // Sealing in a chain keeps record order identical to send order.
    attempt.outbox = (attempt.outbox ?? Promise.resolve()).then(async () => {
      const record = await attempt.signal.seal(utf8(JSON.stringify(message)));
      if (this.attempt === attempt) this.signalPeer({ t: 's', a: attempt.id, d: toBase64(record) });
    });
    return attempt.outbox;
  }

  get canTryDirect() {
    return Boolean(this.platform.RTCPeerConnection) && this.options.direct !== false && this.peerTransports.includes('WEBRTC_DC');
  }

  async choosePath(attempt) {
    if (this.canTryDirect) {
      this.expect(DIRECT_TIMEOUT_MS + RELAY_TIMEOUT_MS, 'No route to the other device');
      await this.orRelay(attempt, () => this.connectDirectly(attempt));
    } else if (this.initiator) await this.requestRelay(attempt);
    else this.expect(RELAY_TIMEOUT_MS, 'No route to the other device');
  }

  /** WebRTC can also fail with an exception, for example when an extension blocks it. The relay does not need it. */
  async orRelay(attempt, step) {
    try {
      await step();
    } catch {
      if (this.attempt !== attempt || attempt.relaySockets) return;
      this.dropDirect(attempt);
      if (this.initiator) await this.requestRelay(attempt); // Otherwise the other side asks for it once its own attempt times out.
    }
  }

  async connectDirectly(attempt) {
    const pc = new this.platform.RTCPeerConnection({ iceServers: this.signal.welcome.iceServers });
    attempt.pc = pc;
    pc.onicecandidate = ({ candidate }) => {
      if (candidate) this.negotiate(attempt, { k: 'ice', candidate: candidate.candidate, sdpMid: candidate.sdpMid, sdpMLineIndex: candidate.sdpMLineIndex });
    };
    pc.onconnectionstatechange = () => {
      if (this.attempt !== attempt || attempt.pc !== pc || !['failed', 'closed'].includes(pc.connectionState)) return;
      if (this.state === 'connected') this.lost(new Error('The direct connection dropped'));
      else if (this.initiator) this.requestRelay(attempt);
    };
    // Lane 0 carries control messages so they never wait behind bulk data.
    const channels = [0, 1].map((id) => pc.createDataChannel(`og-${id}`, { negotiated: true, id, ordered: true }));
    const records = await Promise.all(channels.map((_, i) => attempt.handshake.channel(`direct|${i}`)));
    if (this.attempt !== attempt) return;
    attempt.directLanes = channels.map((channel, i) => {
      channel.binaryType = 'arraybuffer';
      channel.bufferedAmountLowThreshold = DC_LOW_WATER;
      const lane = new Lane(records[i], {
        send: (record) => channel.send(record),
        drained: () => channel.bufferedAmount < DC_HIGH_WATER || channel.readyState !== 'open' ? undefined
          : new Promise((resolve) => {
            channel.addEventListener('bufferedamountlow', resolve, { once: true });
            channel.addEventListener('close', resolve, { once: true });
          }),
      });
      channel.onmessage = ({ data }) => this.receive(attempt, 'direct', lane, i, data);
      channel.onclose = () => { if (attempt.pc === pc) this.pathClosed(attempt, 'direct'); };
      return lane;
    });
    const ready = () => {
      if (channels.every((c) => c.readyState === 'open') && attempt.pc === pc) this.greet(attempt, 'direct', attempt.directLanes);
    };
    for (const channel of channels) channel.onopen = ready;
    ready();
    if (this.initiator) {
      attempt.directTimer = setTimeout(() => {
        if (this.attempt === attempt && this.state !== 'connected') this.requestRelay(attempt);
      }, DIRECT_TIMEOUT_MS);
      await pc.setLocalDescription(await pc.createOffer());
      await this.negotiate(attempt, { k: 'sdp', type: 'offer', sdp: pc.localDescription.sdp });
    }
  }

  async handleNegotiation(attempt, message) {
    const { pc } = attempt;
    if (!pc) return;
    if (message.k === 'sdp') {
      await pc.setRemoteDescription({ type: message.type, sdp: message.sdp });
      if (message.type === 'offer') {
        await pc.setLocalDescription(await pc.createAnswer());
        await this.negotiate(attempt, { k: 'sdp', type: 'answer', sdp: pc.localDescription.sdp });
      }
    } else if (message.k === 'ice') {
      await pc.addIceCandidate({ candidate: message.candidate, sdpMid: message.sdpMid, sdpMLineIndex: message.sdpMLineIndex }).catch(() => {});
    }
  }

  dropDirect(attempt) {
    clearTimeout(attempt.directTimer);
    const { pc } = attempt;
    attempt.pc = null;
    attempt.directLanes = null;
    pc?.close();
  }

  async requestRelay(attempt) {
    if (attempt.relayRequested) return;
    attempt.relayRequested = true;
    this.dropDirect(attempt);
    try {
      if (this.options.relay === false) throw new Error('A direct connection is not possible on this network and relay is turned off');
      const reply = await this.signal.request('REQUEST_RELAY', this.sessionId, { to: this.peerId });
      await this.openRelay(reply.payload);
    } catch (error) {
      if (this.attempt === attempt) this.lost(error);
    }
  }

  /** The peer asked for the relay. Queued behind any handshake step that is still running. */
  receiveTicket(payload) {
    this.inbox = this.inbox.then(() => this.openRelay(payload)).catch((error) => this.lost(error));
  }

  async openRelay({ ticket }) {
    const attempt = this.attempt;
    if (!attempt?.handshake.authenticated || attempt.relaySockets) return;
    this.dropDirect(attempt);
    this.setState('connecting');
    attempt.relaySockets = [];
    this.expect(RELAY_TIMEOUT_MS, 'The encrypted relay did not connect');
    const numbers = Array.from({ length: RELAY_DATA_LANES + 1 }, (_, i) => i);
    const records = await Promise.all(numbers.map((i) => attempt.handshake.channel(`relay|${i}`)));
    if (this.attempt !== attempt) return;
    let open = 0;
    const lanes = numbers.map((i) => {
      const socket = new this.platform.WebSocket(this.signal.api.socketUrl('/v1/relay'));
      socket.binaryType = 'arraybuffer';
      attempt.relaySockets.push(socket);
      const lane = new Lane(records[i], { send: (record) => { if (socket.readyState === 1) socket.send(record); } });
      socket.onopen = () => socket.send(JSON.stringify({ ticket, lane: i }));
      socket.onmessage = ({ data }) => {
        if (typeof data !== 'string') return this.receive(attempt, 'relay', lane, i, data);
        if (++open === lanes.length) this.greet(attempt, 'relay', lanes);
      };
      socket.onerror = () => {};
      socket.onclose = ({ code }) => this.pathClosed(attempt, 'relay', code === 4429 ? new Error('The relay data allowance is used up') : null);
      return lane;
    });
  }

  /** Both sides must exchange an encrypted hello before the link counts as connected. */
  greet(attempt, path, lanes) {
    if (this.attempt !== attempt || attempt.greeted === path) return;
    attempt.greeted = path;
    attempt.lanes = lanes;
    lanes[0].send(Uint8Array.of(0, ...utf8(JSON.stringify({ t: 'hello', v: 1 })))).catch(() => {});
    if (attempt.heard === path) this.connected(attempt, path);
  }

  receive(attempt, path, lane, index, data) {
    const opened = lane.records.open(data);
    opened.catch(() => {});
    lane.receiving = lane.receiving.then(async () => {
      const plain = await opened;
      if (this.attempt !== attempt) return;
      if (plain[0] === 0 && index === 0 && attempt.heard !== path) {
        if (JSON.parse(decoder.decode(plain.subarray(1))).t !== 'hello') throw new Error('Expected hello');
        attempt.heard = path;
        if (attempt.greeted === path) this.connected(attempt, path);
        return;
      }
      await attempt.ready; // The peer may already be sending while this side finishes connecting.
      if (this.attempt !== attempt) return;
      if (plain[0] === 1 && index > 0) this.emit('data', plain);
      else if (plain[0] === 0 && index === 0) this.emit('control', JSON.parse(decoder.decode(plain.subarray(1))));
      else throw new Error('Unknown record type');
    }).catch((error) => { if (this.attempt === attempt) this.lost(error); });
  }

  async connected(attempt, path) {
    clearTimeout(this.timer);
    clearTimeout(attempt.directTimer);
    this.failures = 0;
    this.lanes = attempt.lanes;
    this.path = path;
    // A TURN server also counts as relayed: never present it as a direct connection.
    if (path === 'direct' && (await usesTurn(attempt.pc))) this.path = 'relay';
    if (this.attempt !== attempt || attempt.greeted !== path) return;
    this.setState('connected');
    attempt.markReady();
  }

  pathClosed(attempt, path, error) {
    if (this.attempt !== attempt) return;
    if (this.state === 'connected') return this.lost(error ?? new Error('The connection dropped'));
    if (path === 'relay') this.lost(error ?? new Error('The encrypted relay closed'));
  }

  teardown() {
    clearTimeout(this.timer);
    clearTimeout(this.retryTimer);
    const attempt = this.attempt;
    this.attempt = null;
    this.lanes = [];
    this.path = null;
    if (!attempt) return;
    this.dropDirect(attempt);
    for (const socket of attempt.relaySockets ?? []) if (socket.readyState <= 1) socket.close();
  }

  /** Drops the current attempt and schedules another one while the peer is reachable. */
  lost(error) {
    if (this.state === 'closed') return;
    this.teardown();
    this.failures++;
    if (!this.peerOnline || this.signal.state !== 'online') return this.setState('waiting', error);
    this.setState(this.failures >= 3 ? 'failed' : 'connecting', error);
    this.retryTimer = setTimeout(() => this.start(), Math.min(15_000, 500 * 2 ** this.failures));
  }

  /** The peer or our own signaling came back, or went away. A working direct link is left alone. */
  reachable(online) {
    this.peerOnline = online;
    if (this.state === 'closed' || this.state === 'connected') return;
    if (online && this.signal.state === 'online') {
      this.failures = 0;
      this.start();
    } else {
      this.teardown();
      this.setState('waiting');
    }
  }

  sendControl(message) {
    if (this.state !== 'connected') return Promise.resolve(false);
    const body = utf8(JSON.stringify(message));
    const plain = new Uint8Array(body.length + 1);
    plain.set(body, 1);
    return this.lanes[0].send(plain).then(() => true, () => false);
  }

  close() {
    this.teardown();
    this.setState('closed');
  }
}

async function usesTurn(pc) {
  try {
    const stats = await pc.getStats();
    const entries = new Map();
    stats.forEach((s) => entries.set(s.id, s));
    for (const s of entries.values()) {
      if (s.type !== 'candidate-pair' || !s.nominated || s.state !== 'succeeded') continue;
      if ([s.localCandidateId, s.remoteCandidateId].some((id) => entries.get(id)?.candidateType === 'relay')) return true;
    }
  } catch {
    // Statistics are informational only.
  }
  return false;
}
