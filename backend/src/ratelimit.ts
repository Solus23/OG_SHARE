export interface Limit {
  /** Burst size. */
  capacity: number;
  /** Tokens restored per second. */
  perSecond: number;
}

export const LIMITS = {
  http: { capacity: 120, perSecond: 2 },
  auth: { capacity: 20, perSecond: 0.1 },
  upgrade: { capacity: 60, perSecond: 1 },
  message: { capacity: 400, perSecond: 40 },
  createSession: { capacity: 15, perSecond: 0.05 },
  joinSession: { capacity: 20, perSecond: 0.1 },
  /** Wrong invitation codes, per client address. Keeps 8-digit codes infeasible to enumerate. */
  badCode: { capacity: 10, perSecond: 1 / 60 },
  invite: { capacity: 20, perSecond: 0.1 },
} satisfies Record<string, Limit>;

export type LimitName = keyof typeof LIMITS;

/** In-memory token buckets keyed by (limit, subject). */
export class RateLimiter {
  private readonly buckets = new Map<string, { tokens: number; at: number }>();
  private readonly factor: number;
  private readonly now: () => number;

  constructor(factor = 1, now: () => number = Date.now) {
    this.factor = factor;
    this.now = now;
  }

  private refill(name: LimitName, key: string) {
    const limit = LIMITS[name];
    const now = this.now();
    const id = `${name}:${key}`;
    const capacity = limit.capacity * this.factor;
    const bucket = this.buckets.get(id) ?? { tokens: capacity, at: now };
    bucket.tokens = Math.min(capacity, bucket.tokens + ((now - bucket.at) / 1000) * limit.perSecond * this.factor);
    bucket.at = now;
    this.buckets.set(id, bucket);
    return bucket;
  }

  /** Consumes one token. Returns false when the subject is over its limit. */
  take(name: LimitName, key: string): boolean {
    const bucket = this.refill(name, key);
    if (bucket.tokens < 1) return false;
    bucket.tokens -= 1;
    return true;
  }

  /** True when at least one token remains, without consuming it. */
  peek(name: LimitName, key: string): boolean {
    return this.refill(name, key).tokens >= 1;
  }

  /** Forgets buckets that have fully refilled. */
  sweep(): void {
    const now = this.now();
    for (const [id, bucket] of this.buckets) {
      const limit = LIMITS[id.slice(0, id.indexOf(':')) as LimitName];
      if (bucket.tokens + ((now - bucket.at) / 1000) * limit.perSecond * this.factor >= limit.capacity * this.factor) {
        this.buckets.delete(id);
      }
    }
  }

  get size(): number {
    return this.buckets.size;
  }
}
