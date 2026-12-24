/** Append-only. Never edit a migration that has shipped. */
export const MIGRATIONS: string[] = [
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

export type Value = string | number | null;
export type Row = Record<string, Value>;

/** Synchronous SQLite, provided by Node (db-node.ts) or by a Cloudflare Durable Object (worker.ts). */
export interface Database {
  run(sql: string, ...params: Value[]): void;
  get(sql: string, ...params: Value[]): Row | undefined;
  all(sql: string, ...params: Value[]): Row[];
  close(): void;
}
