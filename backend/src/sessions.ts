import { createHash, randomBytes, randomInt, timingSafeEqual } from 'node:crypto';
import type { Database } from './db.ts';
import { ApiError } from './errors.ts';

/** Mirrors ParticipantRole in the Android app (core/continuity/GroupAndContinuity.kt). */
export type Role = 'HOST' | 'CO_HOST' | 'SENDER' | 'VIEWER';
export const ASSIGNABLE_ROLES = ['CO_HOST', 'SENDER', 'VIEWER'] as const;
export type SessionKind = 'pair' | 'room';

export const MAX_ROOM_PEERS = 16;
const MAX_SESSIONS_PER_HOST = 10;
const MAX_PENDING = 16;
const SESSION_LIFETIME_MS = 24 * 3_600_000;
const EMPTY_GRACE_MS = 10 * 60_000;
const ROOM_ALPHABET = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';

export interface Member {
  deviceId: string;
  displayName: string;
  platform: string;
  role: Role;
  transports: string[];
  allowRelay: boolean;
}

export interface Session {
  id: string;
  kind: SessionKind;
  hostId: string;
  tokenHash: string;
  roomCode: string;
  numericCode: string;
  createdAtMs: number;
  inviteExpiresAtMs: number;
  hardExpiresAtMs: number;
  approvalRequired: boolean;
  maxPeers: number;
  members: Member[];
  pending: Member[];
  /** Devices the host invited directly; they may join without the token or another approval. */
  invited: string[];
  rejected: string[];
  relayBytes: number;
  emptySinceMs: number | null;
}

export interface SessionEvents {
  /** Delivers an event to one device if it is connected. */
  send(deviceId: string, type: string, session: Session, payload: Record<string, unknown>): void;
  isOnline(deviceId: string): boolean;
  /** Called when a peer loses its right to exchange data with another, or the whole session ends. */
  severRelay(sessionId: string, deviceId?: string): void;
}

const hash = (value: string) => createHash('sha256').update(value).digest('hex');
const isManager = (role: Role) => role === 'HOST' || role === 'CO_HOST';

export function normalizeCode(raw: string): string {
  return raw.toUpperCase().replace(/[\s-]/g, '');
}

/** Session membership, invitations, roles and expiry. Holds no file data, names or keys. */
export class Sessions {
  private readonly db: Database;
  private readonly events: SessionEvents;
  private readonly now: () => number;
  private readonly sessions = new Map<string, Session>();
  private readonly codes = new Map<string, string>();

  constructor(db: Database, events: SessionEvents, now: () => number = Date.now) {
    this.db = db;
    this.events = events;
    this.now = now;
    // Restoring after a deploy lets reconnecting devices resume instead of starting over.
    for (const row of db.all('SELECT state FROM sessions WHERE expires_at > ?', now())) {
      const session = JSON.parse(String(row.state)) as Session;
      this.sessions.set(session.id, session);
      if (session.numericCode) this.codes.set(session.numericCode, session.id);
      if (session.roomCode) this.codes.set(normalizeCode(session.roomCode), session.id);
    }
  }

  get size(): number {
    return this.sessions.size;
  }

  save(session: Session): void {
    this.db.run(
      'INSERT INTO sessions (id, state, expires_at) VALUES (?, ?, ?) ON CONFLICT(id) DO UPDATE SET state = excluded.state, expires_at = excluded.expires_at',
      session.id, JSON.stringify(session), session.hardExpiresAtMs,
    );
  }

  private uniqueCode(generate: () => string): string {
    for (let i = 0; i < 20; i++) {
      const code = generate();
      if (!this.codes.has(normalizeCode(code))) return code;
    }
    throw new ApiError('LIMIT_REACHED', 'Could not allocate an invitation code, try again');
  }

  create(host: Omit<Member, 'role'>, options: { kind: SessionKind; ttlSeconds: number; approvalRequired: boolean; maxPeers: number }) {
    const hosted = [...this.sessions.values()].filter((s) => s.hostId === host.deviceId).length;
    if (hosted >= MAX_SESSIONS_PER_HOST) throw new ApiError('LIMIT_REACHED', 'Close an existing session before creating another');
    const now = this.now();
    const token = randomBytes(12).toString('base64url');
    const roomCode = this.uniqueCode(() => {
      const chars = Array.from({ length: 6 }, () => ROOM_ALPHABET[randomInt(ROOM_ALPHABET.length)]).join('');
      return `${chars.slice(0, 3)}-${chars.slice(3)}`;
    });
    const numericCode = this.uniqueCode(() => String(randomInt(100_000_000)).padStart(8, '0'));
    const session: Session = {
      id: randomBytes(9).toString('base64url'),
      kind: options.kind,
      hostId: host.deviceId,
      tokenHash: hash(token),
      roomCode,
      numericCode,
      createdAtMs: now,
      inviteExpiresAtMs: now + options.ttlSeconds * 1000,
      hardExpiresAtMs: now + SESSION_LIFETIME_MS,
      approvalRequired: options.approvalRequired,
      maxPeers: options.kind === 'pair' ? 2 : options.maxPeers,
      members: [{ ...host, role: 'HOST' }],
      pending: [],
      invited: [],
      rejected: [],
      relayBytes: 0,
      emptySinceMs: null,
    };
    this.sessions.set(session.id, session);
    this.codes.set(normalizeCode(roomCode), session.id);
    this.codes.set(numericCode, session.id);
    this.save(session);
    return { session, token };
  }

  /** Returns the session if the device belongs to it. Non-members cannot tell a private session from a missing one. */
  require(sessionId: string, deviceId: string): { session: Session; member: Member } {
    const session = this.sessions.get(sessionId);
    const member = session?.members.find((m) => m.deviceId === deviceId);
    if (!session || !member) throw new ApiError('SESSION_NOT_FOUND', 'This session has ended or you are not part of it');
    return { session, member };
  }

  private requireManager(sessionId: string, deviceId: string) {
    const found = this.require(sessionId, deviceId);
    if (!isManager(found.member.role)) throw new ApiError('FORBIDDEN', 'Only the host or a co-host can do that');
    return found;
  }

  /** Resolves an invitation. Every failure is the same error, so callers cannot probe which part was wrong. */
  join(joiner: Omit<Member, 'role'>, invite: { sessionId?: string; token?: string; code?: string }): { session: Session; status: 'ready' | 'pending' } {
    const id = invite.code !== undefined ? this.codes.get(normalizeCode(invite.code)) : invite.sessionId;
    const session = id === undefined ? undefined : this.sessions.get(id);
    if (session?.members.some((m) => m.deviceId === joiner.deviceId)) return { session, status: 'ready' };

    const invited = session?.invited.includes(joiner.deviceId) ?? false;
    const authorized =
      session !== undefined &&
      session.inviteExpiresAtMs > this.now() &&
      !session.rejected.includes(joiner.deviceId) &&
      (invited ||
        invite.code !== undefined ||
        (invite.token !== undefined && timingSafeEqual(Buffer.from(hash(invite.token)), Buffer.from(session.tokenHash))));
    if (!authorized) throw new ApiError('INVITE_INVALID', 'This invitation is wrong, expired or already used');
    if (session.members.length >= session.maxPeers) throw new ApiError('SESSION_FULL', 'This session is already full');

    const member: Member = { ...joiner, role: 'SENDER' };
    if (session.approvalRequired && !invited) {
      session.pending = session.pending.filter((p) => p.deviceId !== joiner.deviceId);
      if (session.pending.length >= MAX_PENDING) throw new ApiError('SESSION_FULL', 'Too many devices are waiting for approval');
      session.pending.push(member);
      this.save(session);
      for (const manager of session.members.filter((m) => isManager(m.role))) {
        this.events.send(manager.deviceId, 'JOIN_REQUEST', session, { peer: this.view(member) });
      }
      return { session, status: 'pending' };
    }
    this.admit(session, member);
    return { session, status: 'ready' };
  }

  private admit(session: Session, member: Member): void {
    const others = [...session.members];
    session.members.push(member);
    session.invited = session.invited.filter((id) => id !== member.deviceId);
    if (session.kind === 'pair') this.closeInvitation(session); // One-time: a used pair invitation can never be replayed.
    this.save(session);
    for (const other of others) this.events.send(other.deviceId, 'PEER_JOINED', session, { peer: this.view(member) });
  }

  private closeInvitation(session: Session): void {
    this.codes.delete(session.numericCode);
    this.codes.delete(normalizeCode(session.roomCode));
    session.numericCode = '';
    session.roomCode = '';
    session.inviteExpiresAtMs = 0;
    for (const waiting of session.pending) {
      this.events.send(waiting.deviceId, 'SESSION_EXPIRED', session, { reason: 'INVITE_CLOSED' });
    }
    session.pending = [];
  }

  decide(sessionId: string, managerId: string, deviceId: string, approved: boolean, role: Role): { session: Session; admitted: boolean } {
    const { session } = this.requireManager(sessionId, managerId);
    const waiting = session.pending.find((p) => p.deviceId === deviceId);
    if (!waiting) throw new ApiError('NOT_FOUND', 'That device is no longer waiting to join');
    session.pending = session.pending.filter((p) => p !== waiting);
    if (!approved) {
      session.rejected.push(deviceId);
      this.save(session);
      this.events.send(deviceId, 'SESSION_CLOSED', session, { reason: 'DECLINED' });
      return { session, admitted: false };
    }
    if (session.members.length >= session.maxPeers) throw new ApiError('SESSION_FULL', 'This session is already full');
    this.admit(session, { ...waiting, role });
    return { session, admitted: true };
  }

  invite(sessionId: string, managerId: string, deviceId: string): Session {
    const { session } = this.requireManager(sessionId, managerId);
    if (session.inviteExpiresAtMs <= this.now()) throw new ApiError('INVITE_INVALID', 'This session no longer accepts new devices');
    if (session.invited.length >= MAX_ROOM_PEERS) throw new ApiError('LIMIT_REACHED', 'Too many open invitations');
    if (!session.invited.includes(deviceId)) session.invited.push(deviceId);
    session.rejected = session.rejected.filter((id) => id !== deviceId);
    this.save(session);
    return session;
  }

  openInvitesFor(deviceId: string): Session[] {
    return [...this.sessions.values()].filter((s) => s.invited.includes(deviceId) && s.inviteExpiresAtMs > this.now());
  }

  setRole(sessionId: string, managerId: string, deviceId: string, role: Role): void {
    const { session, member: actor } = this.requireManager(sessionId, managerId);
    const target = session.members.find((m) => m.deviceId === deviceId);
    if (!target) throw new ApiError('NOT_FOUND', 'That device is not in this session');
    if (target.role === 'HOST') throw new ApiError('FORBIDDEN', 'The host role cannot be changed');
    if (actor.role === 'CO_HOST' && target.role === 'CO_HOST') throw new ApiError('FORBIDDEN', 'Only the host can change a co-host');
    target.role = role;
    this.save(session);
    this.broadcast(session, 'ROLE_CHANGED', { deviceId, role });
  }

  remove(sessionId: string, actorId: string, deviceId: string): void {
    const { session, member: actor } = this.require(sessionId, actorId);
    const target = session.members.find((m) => m.deviceId === deviceId);
    if (!target) throw new ApiError('NOT_FOUND', 'That device is not in this session');
    const self = actorId === deviceId;
    if (!self && (!isManager(actor.role) || target.role === 'HOST' || (actor.role === 'CO_HOST' && target.role === 'CO_HOST'))) {
      throw new ApiError('FORBIDDEN', 'You cannot remove that device');
    }
    if (target.role === 'HOST') return this.close(session, 'HOST_LEFT');
    session.members = session.members.filter((m) => m !== target);
    if (!self) session.rejected.push(deviceId);
    this.events.severRelay(session.id, deviceId);
    this.events.send(deviceId, 'SESSION_CLOSED', session, { reason: self ? 'LEFT' : 'REMOVED' });
    this.broadcast(session, 'PEER_LEFT', { deviceId });
    if (session.kind === 'pair') return this.close(session, 'PEER_LEFT');
    this.save(session);
  }

  close(session: Session, reason: string, type = 'SESSION_CLOSED'): void {
    if (!this.sessions.delete(session.id)) return;
    this.codes.delete(session.numericCode);
    this.codes.delete(normalizeCode(session.roomCode));
    this.db.run('DELETE FROM sessions WHERE id = ?', session.id);
    this.events.severRelay(session.id);
    for (const member of [...session.members, ...session.pending]) this.events.send(member.deviceId, type, session, { reason });
  }

  /** Ends every session the device takes part in; used when its identity is erased. */
  removeDevice(deviceId: string): void {
    for (const session of [...this.sessions.values()]) {
      session.pending = session.pending.filter((p) => p.deviceId !== deviceId);
      if (session.members.some((m) => m.deviceId === deviceId)) this.remove(session.id, deviceId, deviceId);
    }
  }

  presenceChanged(deviceId: string, online: boolean): void {
    for (const session of this.sessions.values()) {
      if (!session.members.some((m) => m.deviceId === deviceId)) continue;
      for (const other of session.members) {
        if (other.deviceId !== deviceId) this.events.send(other.deviceId, 'PEER_STATE', session, { deviceId, online });
      }
    }
  }

  broadcast(session: Session, type: string, payload: Record<string, unknown>): void {
    for (const member of session.members) this.events.send(member.deviceId, type, session, payload);
  }

  view(member: Member): Record<string, unknown> {
    return { ...member, online: this.events.isOnline(member.deviceId) };
  }

  pendingViews(session: Session): Record<string, unknown>[] {
    return session.pending.map((p) => this.view(p));
  }

  sweep(): void {
    const now = this.now();
    for (const session of [...this.sessions.values()]) {
      const anyoneOnline = session.members.some((m) => this.events.isOnline(m.deviceId));
      if (anyoneOnline) session.emptySinceMs = null;
      else session.emptySinceMs ??= now;
      const abandoned = session.emptySinceMs !== null && now - session.emptySinceMs > EMPTY_GRACE_MS;
      const neverUsed = session.members.length < 2 && session.inviteExpiresAtMs <= now;
      if (session.hardExpiresAtMs <= now || neverUsed || abandoned) this.close(session, 'EXPIRED', 'SESSION_EXPIRED');
      else if (session.inviteExpiresAtMs <= now && session.roomCode) {
        this.closeInvitation(session);
        this.save(session);
      }
    }
    this.db.run('DELETE FROM sessions WHERE expires_at <= ?', now);
  }
}
