import { createHash, createPublicKey, randomBytes, verify } from 'node:crypto';
import type { Config } from './config.ts';
import type { Database, Row } from './db.ts';
import { ApiError } from './errors.ts';
import * as v from './validate.ts';

const CHALLENGE_TTL_MS = 120_000;
const MAX_CHALLENGES = 20_000;
const CAPABILITY = /^[A-Z0-9_]{1,40}$/;

export interface Device {
  id: string;
  displayName: string;
  platform: string;
  osVersion: string;
  capabilities: string[];
}

const sha256 = (data: string | Buffer) => createHash('sha256').update(data).digest('hex');

/** The exact bytes a device signs to prove possession of its identity key. Binding the host stops cross-server replay. */
export function authTranscript(host: string, challenge: string, deviceId: string): Buffer {
  return Buffer.from(`OSP-ONLINE-AUTH-V1|${host}|${challenge}|${deviceId}`, 'utf8');
}

function toDevice(row: Row): Device {
  return {
    id: String(row.id),
    displayName: String(row.display_name),
    platform: String(row.platform),
    osVersion: String(row.os_version),
    capabilities: JSON.parse(String(row.capabilities)) as string[],
  };
}

/**
 * Device registry. A device id is the SHA-256 fingerprint of its EC P-256 public key (the same value the
 * app shows as its OG Secure fingerprint), so ids are self-certifying and there are no passwords to leak.
 */
export class Devices {
  private readonly db: Database;
  private readonly config: Config;
  private readonly challenges = new Map<string, number>();

  constructor(db: Database, config: Config) {
    this.db = db;
    this.config = config;
  }

  createChallenge(): { challenge: string; expiresAtMs: number } {
    if (this.challenges.size >= MAX_CHALLENGES) this.sweep();
    if (this.challenges.size >= MAX_CHALLENGES) throw new ApiError('RATE_LIMITED', 'Too many pending sign-ins');
    const challenge = randomBytes(32).toString('hex');
    const expiresAtMs = Date.now() + CHALLENGE_TTL_MS;
    this.challenges.set(challenge, expiresAtMs);
    return { challenge, expiresAtMs };
  }

  register(body: v.Json, requestHost: string): { deviceId: string; accessToken: string; expiresAtMs: number } {
    const publicKey = v.string(body, 'publicKeyBase64', 512, /^[A-Za-z0-9+/]+=*$/);
    const challenge = v.string(body, 'challenge', 64, /^[0-9a-f]{64}$/);
    const signature = v.string(body, 'signatureBase64', 256, /^[A-Za-z0-9+/]+=*$/);
    const displayName = v.label(body, 'displayName', 64, 'OG Device');
    const platform = v.oneOf(body, 'platform', ['android', 'ios', 'windows', 'macos', 'linux', 'web'] as const);
    const osVersion = v.label(body, 'osVersion', 64, 'unknown');
    const capabilities = v.stringList(body, 'capabilities', 32, CAPABILITY);

    const expiresAt = this.challenges.get(challenge);
    this.challenges.delete(challenge); // Single use, whether or not the signature turns out to be valid.
    if (!expiresAt || expiresAt < Date.now()) throw new ApiError('UNAUTHENTICATED', 'Sign-in challenge expired, request a new one');

    const der = Buffer.from(publicKey, 'base64');
    const deviceId = sha256(der);
    const host = this.config.publicUrl?.host ?? requestHost;
    let valid = false;
    try {
      const key = createPublicKey({ key: der, format: 'der', type: 'spki' });
      const canonical = key.export({ format: 'der', type: 'spki' }).equals(der);
      valid =
        canonical &&
        key.asymmetricKeyType === 'ec' &&
        key.asymmetricKeyDetails?.namedCurve === 'prime256v1' &&
        verify('sha256', authTranscript(host, challenge, deviceId), key, Buffer.from(signature, 'base64'));
    } catch {
      valid = false;
    }
    if (!valid) throw new ApiError('UNAUTHENTICATED', 'Device identity signature was rejected');

    const now = Date.now();
    this.db.run(
      `INSERT INTO devices (id, public_key, display_name, platform, os_version, capabilities, created_at, last_seen_at)
       VALUES (?, ?, ?, ?, ?, ?, ?, ?)
       ON CONFLICT(id) DO UPDATE SET display_name = excluded.display_name, platform = excluded.platform,
         os_version = excluded.os_version, capabilities = excluded.capabilities, last_seen_at = excluded.last_seen_at`,
      deviceId, publicKey, displayName, platform, osVersion, JSON.stringify(capabilities), now, now,
    );
    const accessToken = randomBytes(32).toString('base64url');
    const expiresAtMs = now + this.config.accessTokenTtlMs;
    this.db.run('INSERT INTO tokens (hash, device_id, expires_at) VALUES (?, ?, ?)', sha256(accessToken), deviceId, expiresAtMs);
    return { deviceId, accessToken, expiresAtMs };
  }

  authenticate(accessToken: unknown): Device {
    if (typeof accessToken === 'string' && accessToken.length === 43) {
      const row = this.db.get(
        'SELECT d.* FROM tokens t JOIN devices d ON d.id = t.device_id WHERE t.hash = ? AND t.expires_at > ?',
        sha256(accessToken), Date.now(),
      );
      if (row) return toDevice(row);
    }
    throw new ApiError('UNAUTHENTICATED', 'Access token is missing, expired or revoked');
  }

  touch(deviceId: string): void {
    this.db.run('UPDATE devices SET last_seen_at = ? WHERE id = ?', Date.now(), deviceId);
  }

  revokeTokens(deviceId: string): void {
    this.db.run('DELETE FROM tokens WHERE device_id = ?', deviceId);
  }

  /** Erases the device and, through foreign keys, its tokens, contacts and transfer history. */
  delete(deviceId: string): void {
    this.db.run('DELETE FROM contacts WHERE peer_id = ?', deviceId);
    this.db.run('DELETE FROM relay_usage WHERE device_id = ?', deviceId);
    this.db.run('DELETE FROM devices WHERE id = ?', deviceId);
  }

  // Contacts: remote discovery only ever reveals a device to peers it has also added.

  addContact(ownerId: string, peerId: string): void {
    if (ownerId === peerId) throw new ApiError('BAD_REQUEST', 'A device cannot add itself');
    const count = Number(this.db.get('SELECT COUNT(*) AS n FROM contacts WHERE owner_id = ?', ownerId)!.n);
    if (count >= 200) throw new ApiError('LIMIT_REACHED', 'Contact limit reached');
    this.db.run('INSERT OR IGNORE INTO contacts (owner_id, peer_id, created_at) VALUES (?, ?, ?)', ownerId, peerId, Date.now());
  }

  removeContact(ownerId: string, peerId: string): void {
    this.db.run('DELETE FROM contacts WHERE owner_id = ? AND peer_id = ?', ownerId, peerId);
  }

  mutualContacts(ownerId: string): (Device & { lastSeenAtMs: number })[] {
    return this.db
      .all(
        `SELECT d.* FROM contacts a
         JOIN contacts b ON b.owner_id = a.peer_id AND b.peer_id = a.owner_id
         JOIN devices d ON d.id = a.peer_id
         WHERE a.owner_id = ? ORDER BY d.display_name`,
        ownerId,
      )
      .map((row) => ({ ...toDevice(row), lastSeenAtMs: Number(row.last_seen_at) }));
  }

  areMutualContacts(a: string, b: string): boolean {
    return Number(
      this.db.get(
        'SELECT COUNT(*) AS n FROM contacts WHERE (owner_id = ? AND peer_id = ?) OR (owner_id = ? AND peer_id = ?)',
        a, b, b, a,
      )!.n,
    ) === 2;
  }

  sweep(): void {
    const now = Date.now();
    for (const [challenge, expiresAt] of this.challenges) if (expiresAt < now) this.challenges.delete(challenge);
    this.db.run('DELETE FROM tokens WHERE expires_at < ?', now);
    // Devices idle for a year are forgotten; reinstalling simply registers again.
    this.db.run('DELETE FROM devices WHERE last_seen_at < ?', now - 365 * 86_400_000);
  }
}
