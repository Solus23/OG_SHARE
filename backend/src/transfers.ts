import type { Config } from './config.ts';
import type { Database, Row } from './db.ts';
import { ApiError } from './errors.ts';
import * as v from './validate.ts';

const TRANSFER_ID = /^[A-Za-z0-9_-]{8,64}$/;
const MAX_BYTES = Number.MAX_SAFE_INTEGER;

const toRecord = (row: Row) => ({
  transferId: row.transfer_id,
  peerDeviceId: row.peer_id,
  direction: row.direction,
  route: row.route,
  status: row.status,
  totalBytes: row.total_bytes,
  transferredBytes: row.transferred_bytes,
  averageBps: row.average_bps,
  createdAtMs: row.created_at,
  updatedAtMs: row.updated_at,
});

/**
 * Optional per-device transfer history. Records carry sizes, route and outcome only: file names, types and
 * hashes are deliberately not accepted, because the server must not learn what was shared.
 */
export class Transfers {
  private readonly db: Database;
  private readonly config: Config;

  constructor(db: Database, config: Config) {
    this.db = db;
    this.config = config;
  }

  put(ownerId: string, transferId: string, body: v.Json): void {
    if (!TRANSFER_ID.test(transferId)) throw new ApiError('BAD_REQUEST', 'transferId has an invalid format');
    const allowed = new Set(['peerDeviceId', 'direction', 'route', 'status', 'totalBytes', 'transferredBytes', 'averageBps']);
    const unexpected = Object.keys(body).find((key) => !allowed.has(key));
    if (unexpected) throw new ApiError('BAD_REQUEST', `Unexpected field "${unexpected}"; file details must stay on the device`);
    const now = Date.now();
    this.db.run(
      `INSERT INTO transfers (owner_id, transfer_id, peer_id, direction, route, status, total_bytes, transferred_bytes, average_bps, created_at, updated_at)
       VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
       ON CONFLICT(owner_id, transfer_id) DO UPDATE SET route = excluded.route, status = excluded.status,
         transferred_bytes = excluded.transferred_bytes, average_bps = excluded.average_bps, updated_at = excluded.updated_at`,
      ownerId,
      transferId,
      v.string(body, 'peerDeviceId', 64, v.DEVICE_ID),
      v.oneOf(body, 'direction', ['send', 'receive'] as const),
      v.oneOf(body, 'route', ['direct', 'relay'] as const),
      v.oneOf(body, 'status', ['active', 'paused', 'completed', 'failed', 'cancelled', 'rejected'] as const),
      v.integer(body, 'totalBytes', 0, MAX_BYTES),
      v.integer(body, 'transferredBytes', 0, MAX_BYTES),
      v.integer(body, 'averageBps', 0, MAX_BYTES, 0),
      now,
      now,
    );
  }

  list(ownerId: string, limit: number, beforeMs: number) {
    return this.db
      .all('SELECT * FROM transfers WHERE owner_id = ? AND created_at < ? ORDER BY created_at DESC LIMIT ?', ownerId, beforeMs, limit)
      .map(toRecord);
  }

  delete(ownerId: string, transferId?: string): void {
    if (transferId === undefined) this.db.run('DELETE FROM transfers WHERE owner_id = ?', ownerId);
    else this.db.run('DELETE FROM transfers WHERE owner_id = ? AND transfer_id = ?', ownerId, transferId);
  }

  sweep(): void {
    this.db.run('DELETE FROM transfers WHERE updated_at < ?', Date.now() - this.config.historyRetentionDays * 86_400_000);
  }
}
