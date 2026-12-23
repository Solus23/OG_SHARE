import path from 'node:path';

export type AppEnv = 'development' | 'test' | 'staging' | 'production';

export interface Config {
  env: AppEnv;
  host: string;
  port: number;
  /** SQLite file path, or ':memory:'. */
  dbPath: string;
  /** Public https origin of this service. Null only in development/test. */
  publicUrl: URL | null;
  allowedOrigins: ReadonlySet<string>;
  /** Public origin of the website whose /connect page opens invitation links. */
  webUrl: string | null;
  trustProxyHops: number;
  stunUrls: string[];
  turnUrls: string[];
  turnSecret: string | null;
  turnTtlSeconds: number;
  relayEnabled: boolean;
  relaySessionQuotaBytes: number;
  relayDeviceDailyQuotaBytes: number;
  /** Whole server. Device identities are free to create, so only this bounds the bandwidth bill. */
  relayDailyQuotaBytes: number;
  relayMaxBytesPerSecond: number;
  relayMaxLinks: number;
  maxConnections: number;
  maxConnectionsPerIp: number;
  metricsToken: string | null;
  githubRepo: string;
  githubToken: string | null;
  staticDir: string | null;
  accessTokenTtlMs: number;
  historyRetentionDays: number;
  /** Multiplies every rate limit. Only for load tests; must be 1 in production. */
  rateLimitFactor: number;
}

const MB = 1024 * 1024;

class ConfigError extends Error {}

function int(env: NodeJS.ProcessEnv, key: string, fallback: number, min: number, max: number): number {
  const raw = env[key];
  if (raw === undefined || raw === '') return fallback;
  const value = Number(raw);
  if (!Number.isInteger(value) || value < min || value > max) {
    throw new ConfigError(`${key} must be an integer between ${min} and ${max}`);
  }
  return value;
}

function list(raw: string | undefined): string[] {
  return (raw ?? '').split(',').map((s) => s.trim()).filter((s) => s !== '' && s !== 'none');
}

function origins(raw: string | undefined): Set<string> {
  const result = new Set<string>();
  for (const entry of list(raw)) {
    const url = URL.parse(entry);
    if (!url || url.origin !== entry) {
      throw new ConfigError(`ALLOWED_ORIGINS entry "${entry}" must be a bare origin such as https://example.org`);
    }
    result.add(entry);
  }
  return result;
}

/** Parses and validates the environment. Hosted environments fail fast on unsafe or missing settings. */
export function loadConfig(env: NodeJS.ProcessEnv = process.env): Config {
  const appEnv = (env.APP_ENV ?? 'development') as AppEnv;
  if (!['development', 'test', 'staging', 'production'].includes(appEnv)) {
    throw new ConfigError('APP_ENV must be development, test, staging or production');
  }
  const hosted = appEnv === 'staging' || appEnv === 'production';

  const publicUrl = env.PUBLIC_URL ? URL.parse(env.PUBLIC_URL) : null;
  if (env.PUBLIC_URL && !publicUrl) throw new ConfigError('PUBLIC_URL is not a valid URL');
  if (hosted) {
    if (!publicUrl || publicUrl.protocol !== 'https:') {
      throw new ConfigError('PUBLIC_URL must be an https:// URL in staging and production');
    }
    if (publicUrl.hostname.endsWith('.vercel.app')) {
      throw new ConfigError('The backend must not run on Vercel; see docs/SERVER_INFRASTRUCTURE.md');
    }
    if (env.ALLOWED_ORIGINS === undefined) throw new ConfigError('ALLOWED_ORIGINS must be set (use "none" to block browsers)');
    if (env.STUN_URLS === undefined) throw new ConfigError('STUN_URLS must be set (use "none" to disable)');
    if (!env.DATA_DIR) throw new ConfigError('DATA_DIR must point at a persistent volume');
  }

  // When this service also serves the website, invitation links can point here.
  const webUrl = env.WEB_URL ? URL.parse(env.WEB_URL) : env.STATIC_DIR ? publicUrl : null;
  if (env.WEB_URL && (!webUrl || (hosted && webUrl.protocol !== 'https:'))) throw new ConfigError('WEB_URL must be an https:// URL');

  const stunUrls = list(env.STUN_URLS ?? 'stun:stun.l.google.com:19302');
  const turnUrls = list(env.TURN_URLS);
  if (!stunUrls.every((u) => /^stuns?:/.test(u))) throw new ConfigError('STUN_URLS entries must start with stun: or stuns:');
  if (!turnUrls.every((u) => /^turns?:/.test(u))) throw new ConfigError('TURN_URLS entries must start with turn: or turns:');
  const turnSecret = env.TURN_SHARED_SECRET || null;
  if (turnUrls.length > 0 && (turnSecret?.length ?? 0) < 32) {
    throw new ConfigError('TURN_SHARED_SECRET must be at least 32 characters when TURN_URLS is set');
  }

  const metricsToken = env.METRICS_TOKEN || null;
  if (metricsToken && metricsToken.length < 24) throw new ConfigError('METRICS_TOKEN must be at least 24 characters');

  const githubRepo = env.GITHUB_REPO ?? 'Solus23/OG_SHARE';
  if (!/^[\w.-]+\/[\w.-]+$/.test(githubRepo)) throw new ConfigError('GITHUB_REPO must look like owner/name');

  return {
    env: appEnv,
    host: env.HOST ?? '0.0.0.0',
    port: int(env, 'PORT', 8787, 0, 65535),
    dbPath: env.DATA_DIR ? path.join(env.DATA_DIR, 'ogshare.sqlite') : ':memory:',
    publicUrl,
    allowedOrigins: origins(env.ALLOWED_ORIGINS),
    webUrl: webUrl?.origin ?? null,
    trustProxyHops: int(env, 'TRUST_PROXY_HOPS', 0, 0, 5),
    stunUrls,
    turnUrls,
    turnSecret,
    turnTtlSeconds: int(env, 'TURN_TTL_SECONDS', 3600, 60, 86400),
    relayEnabled: (env.RELAY_ENABLED ?? 'true') === 'true',
    relaySessionQuotaBytes: int(env, 'RELAY_SESSION_QUOTA_MB', 2048, 1, 10_000_000) * MB,
    relayDeviceDailyQuotaBytes: int(env, 'RELAY_DEVICE_DAILY_QUOTA_MB', 10_240, 1, 10_000_000) * MB,
    relayDailyQuotaBytes: int(env, 'RELAY_DAILY_QUOTA_MB', 102_400, 1, 1_000_000_000) * MB,
    relayMaxBytesPerSecond: Math.floor((int(env, 'RELAY_MAX_MBPS', 0, 0, 100_000) * 1_000_000) / 8),
    relayMaxLinks: int(env, 'RELAY_MAX_LINKS', 200, 1, 100_000),
    maxConnections: int(env, 'MAX_CONNECTIONS', 5000, 1, 1_000_000),
    maxConnectionsPerIp: int(env, 'MAX_CONNECTIONS_PER_IP', 200, 1, 100_000),
    metricsToken,
    githubRepo,
    githubToken: env.GITHUB_TOKEN || null,
    staticDir: env.STATIC_DIR ? path.resolve(env.STATIC_DIR) : null,
    accessTokenTtlMs: int(env, 'ACCESS_TOKEN_TTL_HOURS', 24, 1, 720) * 3_600_000,
    historyRetentionDays: int(env, 'HISTORY_RETENTION_DAYS', 30, 1, 365),
    rateLimitFactor: hosted ? 1 : int(env, 'RATE_LIMIT_FACTOR', 1, 1, 10_000),
  };
}
