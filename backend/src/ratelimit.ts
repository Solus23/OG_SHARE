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

/**
 * How often buckets get tokens back. The timer counts ticks instead of reading a clock, like the relay's speed limit:
 * on Cloudflare performance.now() equals Date.now(), so both jump when the server's clock is corrected, and a
 * corrected clock must neither give used attempts back nor take away an allowance that is left. Timers do not run
 * early in either runtime, so a slow or suspended server limits more, never less.
 */
const REFILL_MS = 100;

interface Bucket {
  tokens: number;
  capacity: number;
  /** Tokens restored per timer tick. */
  perTick: number;
}

/** In-memory token buckets keyed by (limit, subject). */
export class RateLimiter {
  private readonly buckets = new Map<string, Bucket>();
  private readonly factor: number;
  private timer: ReturnType<typeof setInterval> | undefined;

  constructor(factor = 1) {
    this.factor = factor;
  }

  /** Consumes one token. Returns false when the subject is over its limit. */
  take(name: LimitName, key: string): boolean {
    const bucket = this.bucket(name, key);
    this.restoreLater();
    if (bucket.tokens < 1) return false;
    bucket.tokens -= 1;
    return true;
  }

  /** True when at least one token remains, without consuming it. */
  peek(name: LimitName, key: string): boolean {
    return this.bucket(name, key).tokens >= 1;
  }

  private bucket(name: LimitName, key: string): Bucket {
    const id = `${name}:${key}`;
    let bucket = this.buckets.get(id);
    if (!bucket) {
      const limit = LIMITS[name];
      const capacity = limit.capacity * this.factor;
      bucket = { tokens: capacity, capacity, perTick: (limit.perSecond * this.factor * REFILL_MS) / 1000 };
      this.buckets.set(id, bucket);
    }
    return bucket;
  }

  /**
   * Starts restoring tokens every REFILL_MS. The timer removes buckets once they are full again — a full bucket is the
   * same as no bucket — and stops when none are left, so an idle server does no work. unref keeps it from holding a
   * Node process open; workerd has no unref and needs none.
   */
  private restoreLater(): void {
    if (this.timer) return;
    this.timer = setInterval(() => {
      for (const [id, bucket] of this.buckets) {
        bucket.tokens = Math.min(bucket.capacity, bucket.tokens + bucket.perTick);
        if (bucket.tokens >= bucket.capacity) this.buckets.delete(id);
      }
      if (this.buckets.size === 0) this.stop();
    }, REFILL_MS);
    this.timer.unref?.();
  }

  /** Stops restoring tokens. The next take starts the timer again. */
  stop(): void {
    clearInterval(this.timer);
    this.timer = undefined;
  }

  /** Forgets buckets that have fully refilled. The timer does this continuously; kept for callers that sweep. */
  sweep(): void {
    for (const [id, bucket] of this.buckets) {
      if (bucket.tokens >= bucket.capacity) this.buckets.delete(id);
    }
  }

  get size(): number {
    return this.buckets.size;
  }
}
