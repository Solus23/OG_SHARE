import { LIMITS, RateLimiter, type LimitName } from '../src/ratelimit.ts';

/**
 * Runs `scenario` with a movable server clock. The clock is in place before the scenario starts, so code that captures
 * Date.now when it is constructed still sees the moves. On Cloudflare performance.now() is the same clock, so it moves
 * too. Runs in Node and inside workerd, so it uses no test helpers.
 */
function withMovableClock<T>(scenario: (move: (ms: number) => void) => T): T {
  const clocks = { date: Date.now, performance: performance.now.bind(performance) };
  let offset = 0;
  Date.now = () => clocks.date() + offset;
  if (performance.timeOrigin === 0) Object.defineProperty(performance, 'now', { configurable: true, value: () => clocks.performance() + offset });
  try {
    return scenario((ms) => { offset += ms; });
  } finally {
    Date.now = clocks.date;
    if (performance.timeOrigin === 0) Object.defineProperty(performance, 'now', { configurable: true, value: clocks.performance });
  }
}

/** How many further takes of `name` succeed when the clock moves forward by `jumpMs` after `attempts` were used. */
export function attemptsAfterForwardJump(name: LimitName, attempts: number, jumpMs: number): number {
  return withMovableClock((move) => {
    const limiter = new RateLimiter(1);
    for (let i = 0; i < attempts; i++) limiter.take(name, 'client');
    move(jumpMs);
    let allowed = 0;
    while (limiter.take(name, 'client')) allowed++;
    return allowed;
  });
}

/**
 * How many takes of `name` succeed for an address the limiter knows (it has a bucket, and `attempts` of its allowance
 * are used) after the clock moves back by `jumpMs`.
 */
export function attemptsAfterBackwardJump(name: LimitName, attempts: number, jumpMs: number): number {
  return withMovableClock((move) => {
    const limiter = new RateLimiter(1);
    limiter.peek(name, 'client'); // Makes the address known without using any of its allowance.
    for (let i = 0; i < attempts; i++) limiter.take(name, 'client');
    move(-jumpMs);
    let allowed = 0;
    while (limiter.take(name, 'client')) allowed++;
    return allowed;
  });
}

/** How many takes of `name` succeed for an address the limiter does not know, after the clock moved back by `jumpMs`. */
export function attemptsOfNewAddressAfterBackwardJump(name: LimitName, jumpMs: number): number {
  return withMovableClock((move) => {
    move(-jumpMs);
    const limiter = new RateLimiter(1);
    let allowed = 0;
    while (limiter.take(name, 'client')) allowed++;
    return allowed;
  });
}

/** Exhausts `name` for one address and returns the real seconds it takes for `tokens` used attempts to come back. */
export async function secondsUntilRefill(name: LimitName, tokens: number): Promise<number> {
  const limiter = new RateLimiter(1);
  for (let i = 0; i < LIMITS[name].capacity; i++) limiter.take(name, 'client');
  let restored = 0;
  const started = Date.now();
  while (restored < tokens) {
    await new Promise((resolve) => setTimeout(resolve, 20));
    while (limiter.take(name, 'client')) restored++;
  }
  return (Date.now() - started) / 1000;
}

export { LIMITS };
