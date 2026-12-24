import type { Config } from './config.ts';
import type { Device, Devices } from './devices.ts';
import { ApiError } from './errors.ts';
import { iceServers } from './ice.ts';
import type { Logger } from './logger.ts';
import type { Metrics } from './metrics.ts';
import type { RateLimiter } from './ratelimit.ts';
import { RELAY_MAX_LANES, type Relay } from './relay.ts';
import { ASSIGNABLE_ROLES, MAX_ROOM_PEERS, type Member, type Session, type Sessions } from './sessions.ts';
import type { PeerSocket } from './socket.ts';
import * as v from './validate.ts';

/** Envelope sessionId for messages that do not belong to a session; the Android codec rejects a blank value. */
const NO_SESSION = '-';
const HELLO_TIMEOUT_MS = 10_000;
const HEARTBEAT_MS = 25_000;
const MAX_BUFFERED = 4 * 1024 * 1024;
const TRANSPORT = /^[A-Z0-9_]{1,24}$/;
const SESSION_ID = /^[A-Za-z0-9_-]{6,64}$/;

export const SIGNAL_CLOSE = { protocol: 4400, unauthenticated: 4401, replaced: 4409, rateLimited: 4429 } as const;

interface Connection {
  socket: PeerSocket;
  device: Device;
  ip: string;
  accessToken: string;
}

interface Envelope {
  type: string;
  sessionId: string;
  oneTimeToken?: string;
  requestId?: string;
  payload: v.Json;
}

function parseEnvelope(text: string): Envelope {
  let raw: unknown;
  try {
    raw = JSON.parse(text);
  } catch {
    throw new ApiError('BAD_REQUEST', 'Message is not valid JSON');
  }
  const message = v.object(raw, 'message');
  if (message.protocol !== 'OSP' || typeof message.version !== 'string' || !/^1\.\d+\.\d+$/.test(message.version)) {
    throw new ApiError('BAD_REQUEST', 'Unsupported protocol version');
  }
  return {
    type: v.string(message, 'type', 40),
    sessionId: v.string(message, 'sessionId', 64),
    oneTimeToken: message.oneTimeToken == null ? undefined : v.string(message, 'oneTimeToken', 64),
    requestId: message.requestId == null ? undefined : v.string(message, 'requestId', 64),
    payload: message.payload == null ? {} : v.object(message.payload, 'payload'),
  };
}

/** Authenticated WebSocket signaling: presence, sessions, invitations and opaque peer-to-peer messages. */
export class Hub {
  private readonly config: Config;
  private readonly devices: Devices;
  private readonly sessions: Sessions;
  private readonly relay: Relay;
  private readonly limiter: RateLimiter;
  private readonly metrics: Metrics;
  private readonly log: Logger;
  private readonly connections: Map<string, Connection>;

  constructor(deps: {
    config: Config;
    devices: Devices;
    sessions: Sessions;
    relay: Relay;
    limiter: RateLimiter;
    metrics: Metrics;
    log: Logger;
    connections: Map<string, Connection>;
  }) {
    this.config = deps.config;
    this.devices = deps.devices;
    this.sessions = deps.sessions;
    this.relay = deps.relay;
    this.limiter = deps.limiter;
    this.metrics = deps.metrics;
    this.log = deps.log;
    this.connections = deps.connections;
  }

  accept(socket: PeerSocket, ip: string): void {
    let connection: Connection | null = null;
    let alive = true;
    const helloTimer = setTimeout(() => socket.close(SIGNAL_CLOSE.unauthenticated, 'HELLO_TIMEOUT'), HELLO_TIMEOUT_MS);
    const heartbeat = setInterval(() => {
      if (!alive) return socket.terminate();
      alive = false;
      socket.ping();
    }, HEARTBEAT_MS);
    socket.on('pong', () => { alive = true; });
    socket.on('error', () => socket.terminate());

    socket.on('close', () => {
      clearTimeout(helloTimer);
      clearInterval(heartbeat);
      if (connection && this.connections.get(connection.device.id) === connection) {
        this.connections.delete(connection.device.id);
        this.devices.touch(connection.device.id);
        this.presenceChanged(connection.device.id, false);
      }
    });

    socket.on('message', (data: Buffer, isBinary: boolean) => {
      alive = true;
      if (isBinary) return socket.close(SIGNAL_CLOSE.protocol, 'TEXT_ONLY');
      if (connection && !this.limiter.take('message', connection.device.id)) {
        this.metrics.inc('rate_limited_total');
        return socket.close(SIGNAL_CLOSE.rateLimited, 'RATE_LIMITED');
      }
      let envelope: Envelope | undefined;
      try {
        envelope = parseEnvelope(data.toString('utf8'));
        if (!connection) {
          connection = this.hello(socket, ip, envelope);
          clearTimeout(helloTimer);
        } else {
          this.handle(connection, envelope);
        }
      } catch (error) {
        const known = error instanceof ApiError ? error : new ApiError('INTERNAL', 'Something went wrong');
        if (!(error instanceof ApiError)) this.log('error', 'signal.internal_error', { error: String(error) });
        this.metrics.inc('signal_errors_total');
        this.write(socket, 'ERROR', envelope?.sessionId ?? NO_SESSION, { code: known.code, message: known.message }, envelope?.requestId);
        if (!connection) socket.close(SIGNAL_CLOSE.unauthenticated, 'HELLO_REQUIRED');
      }
    });
  }

  private hello(socket: PeerSocket, ip: string, envelope: Envelope): Connection {
    if (envelope.type !== 'HELLO') throw new ApiError('UNAUTHENTICATED', 'The first message must be HELLO');
    const accessToken = v.string(envelope.payload, 'accessToken', 64);
    const device = this.devices.authenticate(accessToken);
    const connection: Connection = { socket, device, ip, accessToken };
    const previous = this.connections.get(device.id);
    this.connections.set(device.id, connection);
    previous?.socket.close(SIGNAL_CLOSE.replaced, 'REPLACED');
    this.devices.touch(device.id);
    this.write(socket, 'WELCOME', NO_SESSION, {
      deviceId: device.id,
      iceServers: iceServers(this.config, device.id),
      relayEnabled: this.config.relayEnabled,
      maxRelayLanes: RELAY_MAX_LANES,
      relaySessionQuotaMb: Math.floor(this.config.relaySessionQuotaBytes / (1024 * 1024)),
      ...(this.config.webUrl ? { webUrl: this.config.webUrl } : {}),
      serverTimeMs: Date.now(),
    }, envelope.requestId);
    if (!previous) this.presenceChanged(device.id, true);
    for (const session of this.sessions.openInvitesFor(device.id)) this.sendInvite(session, device.id);
    this.metrics.inc('signal_connections_total');
    return connection;
  }

  private presenceChanged(deviceId: string, online: boolean): void {
    this.sessions.presenceChanged(deviceId, online);
    for (const contact of this.devices.mutualContacts(deviceId)) {
      this.sendTo(contact.id, 'PRESENCE', NO_SESSION, { deviceId, online });
    }
  }

  private write(socket: PeerSocket, type: string, sessionId: string, payload: v.Json, requestId?: string): void {
    if (socket.readyState !== 1) return;
    if (socket.bufferedAmount > MAX_BUFFERED) return socket.terminate();
    socket.send(JSON.stringify({ protocol: 'OSP', version: '1.0.0', type, sessionId, timestampMs: Date.now(), requestId, payload }));
  }

  sendTo(deviceId: string, type: string, sessionId: string, payload: v.Json): boolean {
    const connection = this.connections.get(deviceId);
    if (!connection) return false;
    this.write(connection.socket, type, sessionId, payload);
    return true;
  }

  private sendInvite(session: Session, deviceId: string): void {
    const host = session.members.find((m) => m.role === 'HOST');
    this.sendTo(deviceId, 'SESSION_INVITE', session.id, {
      kind: session.kind,
      hostDeviceId: session.hostId,
      hostName: host?.displayName,
      expiresAtMs: session.inviteExpiresAtMs,
    });
  }

  private readyPayload(session: Session, deviceId: string): v.Json {
    const self = session.members.find((m) => m.deviceId === deviceId);
    return {
      kind: session.kind,
      role: self?.role,
      hostDeviceId: session.hostId,
      expiresAtMs: session.hardExpiresAtMs,
      inviteExpiresAtMs: session.inviteExpiresAtMs,
      peers: session.members.filter((m) => m.deviceId !== deviceId).map((m) => this.sessions.view(m)),
      pending: self?.role === 'HOST' || self?.role === 'CO_HOST' ? this.sessions.pendingViews(session) : [],
    };
  }

  private handle(connection: Connection, envelope: Envelope): void {
    const { device, socket, ip } = connection;
    const { payload, requestId } = envelope;
    const reply = (type: string, sessionId: string, body: v.Json) => this.write(socket, type, sessionId, body, requestId);
    const limit = (name: 'createSession' | 'joinSession' | 'invite') => {
      if (!this.limiter.take(name, device.id)) throw new ApiError('RATE_LIMITED', 'Too many attempts, wait a moment and try again');
    };
    const participant = (): Omit<Member, 'role'> => ({
      deviceId: device.id,
      displayName: device.displayName,
      platform: device.platform,
      transports: v.stringList(payload, 'transports', 8, TRANSPORT),
      allowRelay: v.boolean(payload, 'allowRelay', true),
    });
    this.metrics.inc('signal_messages_total');

    switch (envelope.type) {
      case 'PING':
        return reply('PONG', NO_SESSION, {});

      case 'CREATE_SESSION': {
        limit('createSession');
        const { session, token } = this.sessions.create(participant(), {
          kind: v.oneOf(payload, 'kind', ['pair', 'room'] as const, 'pair'),
          ttlSeconds: v.integer(payload, 'ttlSeconds', 60, 3600, 600),
          approvalRequired: v.boolean(payload, 'approvalRequired', true),
          maxPeers: v.integer(payload, 'maxPeers', 2, MAX_ROOM_PEERS, MAX_ROOM_PEERS),
        });
        this.metrics.inc(`sessions_created_total{kind="${session.kind}"}`);
        return reply('SESSION_CREATED', session.id, {
          ...this.readyPayload(session, device.id),
          token,
          roomCode: session.roomCode,
          numericCode: session.numericCode,
          approvalRequired: session.approvalRequired,
        });
      }

      case 'JOIN_SESSION': {
        limit('joinSession');
        if (!this.limiter.peek('badCode', ip)) throw new ApiError('RATE_LIMITED', 'Too many wrong codes, try again in a few minutes');
        const code = payload.code === undefined ? undefined : v.string(payload, 'code', 16);
        try {
          const { session, status } = this.sessions.join(participant(), { sessionId: envelope.sessionId, token: envelope.oneTimeToken, code });
          if (status === 'pending') return reply('JOIN_PENDING', session.id, { hostDeviceId: session.hostId });
          return reply('SESSION_READY', session.id, this.readyPayload(session, device.id));
        } catch (error) {
          if (error instanceof ApiError && error.code === 'INVITE_INVALID') {
            this.limiter.take('badCode', ip);
            this.metrics.inc('invite_rejected_total');
          }
          throw error;
        }
      }

      case 'APPROVAL_CONFIRM': {
        const target = v.string(payload, 'deviceId', 64, v.DEVICE_ID);
        const approved = v.boolean(payload, 'approved', false);
        const role = v.oneOf(payload, 'role', ASSIGNABLE_ROLES, 'SENDER');
        const { session, admitted } = this.sessions.decide(envelope.sessionId, device.id, target, approved, role);
        if (admitted) this.sendTo(target, 'SESSION_READY', session.id, this.readyPayload(session, target));
        return reply('OK', session.id, {});
      }

      case 'RESUME_SESSION': {
        const { session } = this.sessions.require(envelope.sessionId, device.id);
        return reply('SESSION_READY', session.id, this.readyPayload(session, device.id));
      }

      case 'LEAVE_SESSION':
        this.sessions.remove(envelope.sessionId, device.id, device.id);
        return reply('OK', envelope.sessionId, {});

      case 'REMOVE_PEER':
        this.sessions.remove(envelope.sessionId, device.id, v.string(payload, 'deviceId', 64, v.DEVICE_ID));
        return reply('OK', envelope.sessionId, {});

      case 'SET_ROLE':
        this.sessions.setRole(envelope.sessionId, device.id, v.string(payload, 'deviceId', 64, v.DEVICE_ID), v.oneOf(payload, 'role', ASSIGNABLE_ROLES));
        return reply('OK', envelope.sessionId, {});

      case 'INVITE_DEVICE': {
        limit('invite');
        const target = v.string(payload, 'deviceId', 64, v.DEVICE_ID);
        // Only mutual contacts can be invited directly, so strangers cannot send unsolicited requests.
        if (!this.devices.areMutualContacts(device.id, target)) {
          throw new ApiError('NOT_A_CONTACT', 'Both devices must save each other before sending direct invitations');
        }
        const session = this.sessions.invite(envelope.sessionId, device.id, target);
        this.sendInvite(session, target);
        return reply('OK', session.id, { online: this.connections.has(target) });
      }

      case 'ICE_HINT': {
        // Opaque handshake and WebRTC negotiation data. Peers authenticate and encrypt it end to end.
        const target = v.string(payload, 'to', 64, v.DEVICE_ID);
        v.string(payload, 'data', 60_000);
        const { session } = this.sessions.require(envelope.sessionId, device.id);
        this.sessions.require(envelope.sessionId, target);
        if (!this.sendTo(target, 'ICE_HINT', session.id, { from: device.id, data: payload.data })) {
          throw new ApiError('PEER_OFFLINE', 'That device is offline');
        }
        return;
      }

      case 'REQUEST_RELAY': {
        const target = v.string(payload, 'to', 64, v.DEVICE_ID);
        if (target === device.id) throw new ApiError('BAD_REQUEST', 'A relay needs two different devices');
        const { session, member } = this.sessions.require(envelope.sessionId, device.id);
        const peer = this.sessions.require(envelope.sessionId, target).member;
        if (!member.allowRelay || !peer.allowRelay) throw new ApiError('RELAY_NOT_ALLOWED', 'One of the devices has turned relay off');
        if (!this.connections.has(target)) throw new ApiError('PEER_OFFLINE', 'That device is offline');
        const { linkId, tickets } = this.relay.open(session, device.id, target);
        const ticketFor = (self: string, other: string): v.Json => ({
          linkId,
          peerDeviceId: other,
          ticket: tickets.get(self),
          remainingBytes: this.relay.remainingBytes(session, self),
        });
        this.sendTo(target, 'RELAY_TICKET', session.id, ticketFor(target, device.id));
        return reply('RELAY_TICKET', session.id, ticketFor(device.id, target));
      }

      default:
        throw new ApiError('BAD_REQUEST', 'Unknown message type');
    }
  }

  disconnect(deviceId: string): void {
    this.connections.get(deviceId)?.socket.close(SIGNAL_CLOSE.unauthenticated, 'REVOKED');
  }
}

export type { Connection };
