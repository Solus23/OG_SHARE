import { randomBytes } from 'node:crypto';
import type { Config } from './config.ts';
import type { Database } from './db.ts';
import { ApiError } from './errors.ts';
import type { Logger } from './logger.ts';
import type { Metrics } from './metrics.ts';
import type { Session } from './sessions.ts';
import type { PeerSocket } from './socket.ts';

export const RELAY_MAX_LANES = 8;
const TICKET_TTL_MS = 60_000;
const HIGH_WATER = 2 * 1024 * 1024;
const LOW_WATER = 512 * 1024;
const REFILL_MS = 100;

export const RELAY_CLOSE = { peerClosed: 4410, quota: 4429, badTicket: 4401, revoked: 4403, protocol: 4400 } as const;

type Side = 0 | 1;

interface Lane {
  sockets: [PeerSocket | null, PeerSocket | null];
  open: boolean;
}

interface Link {
  id: string;
  session: Session;
  devices: [string, string];
  tickets: [string, string];
  createdAtMs: number;
  lanes: Map<number, Lane>;
  /** Bytes that may be sent now under the speed limit. Below zero, senders wait. */
  budget: number;
  refill: ReturnType<typeof setTimeout> | undefined;
  /** Senders paused by the speed limit, with the function that lets each continue. */
  waiting: Map<PeerSocket, () => void>;
}

/** Row that counts every device together. Real device IDs are hexadecimal. */
const EVERYONE = '*';
const USAGE_CHECK_BYTES = 8 * 1024 * 1024;

const today = () => new Date().toISOString().slice(0, 10);

/**
 * Zero-knowledge relay. It pairs two authorized sockets per lane and forwards opaque binary frames with
 * backpressure. Frames are AES-256-GCM records sealed by the devices; the relay has no keys, never parses,
 * and never stores them.
 */
export class Relay {
  private readonly config: Config;
  private readonly db: Database;
  private readonly metrics: Metrics;
  private readonly log: Logger;
  private readonly links = new Map<string, Link>();
  private readonly tickets = new Map<string, { link: Link; side: Side }>();
  private readonly usage = new Map<string, number>();

  constructor(config: Config, db: Database, metrics: Metrics, log: Logger) {
    this.config = config;
    this.db = db;
    this.metrics = metrics;
    this.log = log;
  }

  get activeLinks(): number {
    return this.links.size;
  }

  private dailyBytes(deviceId: string): number {
    const row = this.db.get('SELECT bytes FROM relay_usage WHERE device_id = ? AND day = ?', deviceId, today());
    return Number(row?.bytes ?? 0) + (this.usage.get(deviceId) ?? 0);
  }

  remainingBytes(session: Session, deviceId: string): number {
    return Math.max(0, Math.min(
      this.config.relaySessionQuotaBytes - session.relayBytes,
      this.config.relayDeviceDailyQuotaBytes - this.dailyBytes(deviceId),
      this.config.relayDailyQuotaBytes - this.dailyBytes(EVERYONE),
    ));
  }

  /** Authorizes a relay path between two session members and returns one single-purpose ticket for each. */
  open(session: Session, a: string, b: string): { linkId: string; tickets: Map<string, string> } {
    if (!this.config.relayEnabled) throw new ApiError('RELAY_DISABLED', 'This server does not offer an encrypted relay');
    if (this.links.size >= this.config.relayMaxLinks) throw new ApiError('RELAY_BUSY', 'The encrypted relay is at capacity, try again shortly');
    for (const device of [a, b]) {
      if (this.remainingBytes(session, device) === 0) throw new ApiError('RELAY_QUOTA_EXCEEDED', 'The relay data allowance is used up');
    }
    // A new request supersedes any earlier link between the same two devices.
    for (const link of [...this.links.values()]) {
      if (link.session.id === session.id && link.devices.includes(a) && link.devices.includes(b)) this.destroy(link, RELAY_CLOSE.peerClosed, 'SUPERSEDED');
    }
    const link: Link = {
      id: randomBytes(9).toString('base64url'),
      session,
      devices: [a, b],
      tickets: [randomBytes(32).toString('base64url'), randomBytes(32).toString('base64url')],
      createdAtMs: Date.now(),
      lanes: new Map(),
      budget: this.config.relayMaxBytesPerSecond,
      refill: undefined,
      waiting: new Map(),
    };
    this.links.set(link.id, link);
    this.tickets.set(link.tickets[0], { link, side: 0 });
    this.tickets.set(link.tickets[1], { link, side: 1 });
    this.metrics.inc('relay_links_total');
    return { linkId: link.id, tickets: new Map([[a, link.tickets[0]], [b, link.tickets[1]]]) };
  }

  /** Attaches a connected socket after its first message presented a ticket. Returns false when refused. */
  attach(socket: PeerSocket, ticket: unknown, laneNumber: unknown): boolean {
    const grant = typeof ticket === 'string' ? this.tickets.get(ticket) : undefined;
    if (!grant || Date.now() - grant.link.createdAtMs > TICKET_TTL_MS) {
      socket.close(RELAY_CLOSE.badTicket, 'BAD_TICKET');
      return false;
    }
    if (typeof laneNumber !== 'number' || !Number.isInteger(laneNumber) || laneNumber < 0 || laneNumber >= RELAY_MAX_LANES) {
      socket.close(RELAY_CLOSE.protocol, 'BAD_LANE');
      return false;
    }
    const { link, side } = grant;
    const lane: Lane = link.lanes.get(laneNumber) ?? { sockets: [null, null], open: false };
    if (lane.sockets[side]) {
      socket.close(RELAY_CLOSE.protocol, 'LANE_IN_USE');
      return false;
    }
    lane.sockets[side] = socket;
    link.lanes.set(laneNumber, lane);

    socket.on('close', () => {
      const other = lane.sockets[side === 0 ? 1 : 0];
      link.lanes.delete(laneNumber);
      if (other && other.readyState <= 1) other.close(RELAY_CLOSE.peerClosed, 'PEER_CLOSED');
      if (link.lanes.size === 0) this.destroy(link, RELAY_CLOSE.peerClosed, 'ENDED');
    });
    socket.on('message', (data: Buffer, isBinary: boolean) => {
      if (!isBinary || !lane.open) {
        socket.close(RELAY_CLOSE.protocol, 'UNEXPECTED_FRAME');
        return;
      }
      this.forward(link, side, socket, lane.sockets[side === 0 ? 1 : 0]!, data);
    });

    const [first, second] = lane.sockets;
    if (first && second) {
      lane.open = true;
      const notice = JSON.stringify({ type: 'RELAY_OPEN', lane: laneNumber });
      first.send(notice);
      second.send(notice);
    }
    return true;
  }

  private forward(link: Link, side: Side, from: PeerSocket, to: PeerSocket, data: Buffer): void {
    if (to.readyState !== 1) return;
    const sender = link.devices[side];
    link.session.relayBytes += data.length;
    for (const id of [sender, EVERYONE]) this.usage.set(id, (this.usage.get(id) ?? 0) + data.length);
    this.metrics.inc('relay_bytes_total', data.length);
    if (link.session.relayBytes > this.config.relaySessionQuotaBytes) this.overQuota(link, 'session');
    if (this.usage.get(EVERYONE)! > USAGE_CHECK_BYTES) this.enforceDailyQuotas();
    if (!this.links.has(link.id)) return;

    // Backpressure: stop reading from the sender while the receiver is behind, so memory stays bounded.
    const maybeResume = () => {
      if (from.isPaused && !link.waiting.has(from) && to.bufferedAmount < LOW_WATER) from.resume();
    };
    to.send(data, { binary: true, compress: false }, maybeResume);
    if (this.config.relayMaxBytesPerSecond > 0) {
      link.budget -= data.length;
      if (link.budget < 0) link.waiting.set(from, maybeResume);
      this.refill(link);
    }
    if (link.waiting.has(from) || to.bufferedAmount > HIGH_WATER) from.pause();
  }

  private overQuota(link: Link, limit: 'session' | 'device' | 'server'): void {
    this.metrics.inc('relay_quota_exceeded_total');
    this.log('warn', 'relay.quota_exceeded', { linkId: link.id, limit });
    this.destroy(link, RELAY_CLOSE.quota, 'RELAY_QUOTA_EXCEEDED');
  }

  private enforceDailyQuotas(): void {
    this.flushUsage();
    const serverFull = this.dailyBytes(EVERYONE) > this.config.relayDailyQuotaBytes;
    for (const link of [...this.links.values()]) {
      if (serverFull) this.overQuota(link, 'server');
      else if (link.devices.some((id) => this.dailyBytes(id) > this.config.relayDeviceDailyQuotaBytes)) this.overQuota(link, 'device');
    }
  }

  /**
   * Restores the speed limit's budget, up to one second's worth. It counts timer ticks instead of reading a clock: on
   * Cloudflare performance.now() equals Date.now(), so both jump when the server's clock is corrected. Timers do not run
   * early in either runtime.
   */
  private refill(link: Link): void {
    const rate = this.config.relayMaxBytesPerSecond;
    if (link.refill || link.budget >= rate) return;
    link.refill = setTimeout(() => {
      link.refill = undefined;
      link.budget = Math.min(rate, link.budget + (rate * REFILL_MS) / 1000);
      for (const [from, resume] of link.waiting) {
        if (link.budget < 0) break; // Resuming can forward frames that were held back.
        link.waiting.delete(from);
        resume();
      }
      this.refill(link);
    }, REFILL_MS);
  }

  private destroy(link: Link, code: number, reason: string): void {
    if (!this.links.delete(link.id)) return;
    for (const ticket of link.tickets) this.tickets.delete(ticket);
    for (const lane of link.lanes.values()) {
      for (const socket of lane.sockets) if (socket && socket.readyState <= 1) socket.close(code, reason);
    }
  }

  /** Immediately cuts relay paths when a device is removed or the session ends. */
  sever(sessionId: string, deviceId?: string): void {
    for (const link of [...this.links.values()]) {
      if (link.session.id === sessionId && (deviceId === undefined || link.devices.includes(deviceId))) {
        this.destroy(link, RELAY_CLOSE.revoked, 'REVOKED');
      }
    }
  }

  flushUsage(): void {
    for (const [deviceId, bytes] of this.usage) {
      this.db.run(
        'INSERT INTO relay_usage (device_id, day, bytes) VALUES (?, ?, ?) ON CONFLICT(device_id, day) DO UPDATE SET bytes = bytes + excluded.bytes',
        deviceId, today(), bytes,
      );
    }
    this.usage.clear();
  }

  expireTickets(): void {
    for (const link of [...this.links.values()]) {
      if (link.lanes.size === 0 && Date.now() - link.createdAtMs > TICKET_TTL_MS) this.destroy(link, RELAY_CLOSE.badTicket, 'TICKET_EXPIRED');
    }
  }

  sweep(): void {
    this.flushUsage();
    this.db.run('DELETE FROM relay_usage WHERE day < ?', new Date(Date.now() - 2 * 86_400_000).toISOString().slice(0, 10));
    this.expireTickets();
  }
}
