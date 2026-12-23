import { mkdirSync } from 'node:fs';
import path from 'node:path';
import { DatabaseSync } from 'node:sqlite';

/** Append-only. Never edit a migration that has shipped. */
const MIGRATIONS: string[] = [
  `
  CREATE TABLE devices (
    id TEXT PRIMARY KEY,
    public_key TEXT NOT NULL,
    display_name TEXT NOT NULL,
    platform TEXT NOT NULL,
    os_version TEXT NOT NULL,
    capabilities TEXT NOT NULL,
    created_at INTEGER NOT NULL,
    last_seen_at INTEGER NOT NULL
  ) STRICT;
  CREATE TABLE tokens (
    hash TEXT PRIMARY KEY,
    device_id TEXT NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
    expires_at INTEGER NOT NULL
  ) STRICT;
  CREATE INDEX tokens_device ON tokens(device_id);
  CREATE TABLE contacts (
    owner_id TEXT NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
    peer_id TEXT NOT NULL,
    created_at INTEGER NOT NULL,
    PRIMARY KEY (owner_id, peer_id)
  ) STRICT;
  CREATE INDEX contacts_peer ON contacts(peer_id);
  CREATE TABLE transfers (
    owner_id TEXT NOT NULL REFERENCES devices(id) ON DELETE CASCADE,
    transfer_id TEXT NOT NULL,
    peer_id TEXT NOT NULL,
    direction TEXT NOT NULL,
    route TEXT NOT NULL,
    status TEXT NOT NULL,
    total_bytes INTEGER NOT NULL,
    transferred_bytes INTEGER NOT NULL,
    average_bps INTEGER NOT NULL,
    created_at INTEGER NOT NULL,
    updated_at INTEGER NOT NULL,
    PRIMARY KEY (owner_id, transfer_id)
  ) STRICT;
  CREATE INDEX transfers_recent ON transfers(owner_id, created_at DESC);
  CREATE TABLE sessions (
    id TEXT PRIMARY KEY,
    state TEXT NOT NULL,
    expires_at INTEGER NOT NULL
  ) STRICT;
  CREATE TABLE relay_usage (
    device_id TEXT NOT NULL,
    day TEXT NOT NULL,
    bytes INTEGER NOT NULL,
    PRIMARY KEY (device_id, day)
  ) STRICT;
  `,
];

export type Row = Record<string, string | number | null>;

/** Thin wrapper over the SQLite driver bundled with Node. */
export class Database {
  private readonly db: DatabaseSync;
  private readonly statements = new Map<string, ReturnType<DatabaseSync['prepare']>>();

  constructor(file: string) {
    if (file !== ':memory:') mkdirSync(path.dirname(file), { recursive: true });
    this.db = new DatabaseSync(file);
    this.db.exec('PRAGMA journal_mode = WAL; PRAGMA synchronous = NORMAL; PRAGMA foreign_keys = ON; PRAGMA busy_timeout = 3000;');
    const version = Number((this.db.prepare('PRAGMA user_version').get() as Row).user_version);
    for (let i = version; i < MIGRATIONS.length; i++) {
      this.db.exec(`BEGIN; ${MIGRATIONS[i]}; PRAGMA user_version = ${i + 1}; COMMIT;`);
    }
  }

  private prepare(sql: string) {
    let statement = this.statements.get(sql);
    if (!statement) {
      statement = this.db.prepare(sql);
      this.statements.set(sql, statement);
    }
    return statement;
  }

  run(sql: string, ...params: (string | number | null)[]): number {
    return Number(this.prepare(sql).run(...params).changes);
  }

  get(sql: string, ...params: (string | number | null)[]): Row | undefined {
    return this.prepare(sql).get(...params) as Row | undefined;
  }

  all(sql: string, ...params: (string | number | null)[]): Row[] {
    return this.prepare(sql).all(...params) as Row[];
  }

  close(): void {
    this.statements.clear();
    this.db.close();
  }
}
