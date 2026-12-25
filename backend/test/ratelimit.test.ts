import assert from 'node:assert/strict';
import { test } from 'node:test';
import { LIMITS } from '../src/ratelimit.ts';
import { attemptsAfterBackwardJump, attemptsAfterForwardJump, attemptsOfNewAddressAfterBackwardJump, secondsUntilRefill } from './limiter-clock-jump.ts';
import { boot, call, onWorker, TestPeer } from './helpers.ts';

type LimitName = keyof typeof LIMITS;

/** Runs one limiter-clock-jump.ts scenario in Node, or inside workerd when the Cloudflare build is under test. */
async function limiterScenario(scenario: 'forward' | 'backward' | 'newAddress' | 'refill', name: LimitName, attempts: number, jumpMs: number): Promise<number> {
  if (onWorker) return (await import('./worker-host.ts')).limiterScenarioInWorkerd(scenario, name, attempts, jumpMs);
  if (scenario === 'forward') return attemptsAfterForwardJump(name, attempts, jumpMs);
  if (scenario === 'backward') return attemptsAfterBackwardJump(name, attempts, jumpMs);
  if (scenario === 'newAddress') return attemptsOfNewAddressAfterBackwardJump(name, jumpMs);
  return secondsUntilRefill(name, attempts);
}

// Issue #8: the limiter measured elapsed time with Date.now(), so a change of the server clock changed the limits.
// The rows below are the table measured when the issue was filed; every one of them failed then.

test('the request limits are exactly as documented', () => {
  assert.deepEqual(LIMITS, {
    http: { capacity: 120, perSecond: 2 },
    auth: { capacity: 20, perSecond: 0.1 },
    upgrade: { capacity: 60, perSecond: 1 },
    message: { capacity: 400, perSecond: 40 },
    createSession: { capacity: 15, perSecond: 0.05 },
    joinSession: { capacity: 20, perSecond: 0.1 },
    badCode: { capacity: 10, perSecond: 1 / 60 },
    invite: { capacity: 20, perSecond: 0.1 },
  });
});

for (const [what, name, attempts, jumpMs] of [
  ['ten minutes forward after all wrong codes were used', 'badCode', 10, 600_000],
  ['one minute forward after all wrong codes were used', 'badCode', 10, 60_000],
  ['ten minutes forward after all sign-ins were used', 'auth', 20, 600_000],
] as const) {
  test(`the server clock moving ${what} gives no attempts back`, async () => {
    assert.equal(await limiterScenario('forward', name, attempts, jumpMs), 0);
  });
}

for (const [what, name, attempts, jumpMs] of [
  ['one hour back with no wrong codes used', 'badCode', 0, 3_600_000],
  ['ten minutes back with no sign-ins used', 'auth', 0, 600_000],
  ['two minutes back with no requests used', 'http', 0, 120_000],
  ['two minutes back after one request', 'http', 1, 120_000],
] as const) {
  test(`the server clock moving ${what} takes no allowance away`, async () => {
    assert.equal(await limiterScenario('backward', name, attempts, jumpMs), LIMITS[name].capacity - attempts);
  });
}

test('the server clock moving an hour back takes no allowance from a new address either', async () => {
  assert.equal(await limiterScenario('newAddress', 'http', 0, 3_600_000), LIMITS.http.capacity);
});

test('used attempts come back at the documented rate', async () => {
  // 40 message tokens at 40 per second take about a second; the bounds allow a busy machine.
  const seconds = await limiterScenario('refill', 'message', 40, 0);
  assert.ok(seconds > 0.5 && seconds < 4, `40 message tokens took ${seconds}s to come back`);
});

/** TARGET=worker runs these against the Cloudflare build, whose server runs where its clock cannot be moved from here. */
const notOnWorker = onWorker && 'The server runs inside workerd; the scenarios above cover the limiter there.';

test('a forward clock change does not reopen code guessing on a running server', { skip: notOnWorker }, async () => {
  const clocks = { date: Date.now };
  let offset = 0;
  Date.now = () => clocks.date() + offset;
  try {
    const strict = await boot({ RATE_LIMIT_FACTOR: '1' });
    try {
      const peer = await TestPeer.connect(strict);
      const codes: string[] = [];
      for (let i = 0; i < 12; i++) codes.push((await peer.request('JOIN_SESSION', '-', { code: '00000000' })).payload.code);
      assert.equal(codes[0], 'INVITE_INVALID');
      assert.equal(codes.at(-1), 'RATE_LIMITED');
      offset += 600_000; // The server's clock is corrected ten minutes forward.
      assert.equal((await peer.request('JOIN_SESSION', '-', { code: '00000000' })).payload.code, 'RATE_LIMITED');
    } finally {
      await strict.close();
    }
  } finally {
    Date.now = clocks.date;
  }
});

test('a backward clock change does not refuse a known address on a running server', { skip: notOnWorker }, async () => {
  const clocks = { date: Date.now };
  let offset = 0;
  Date.now = () => clocks.date() + offset;
  try {
    const strict = await boot({ RATE_LIMIT_FACTOR: '1' });
    try {
      assert.equal((await call(strict, 'POST', '/v1/auth/challenge')).status, 200);
      offset -= 600_000; // The server's clock is corrected ten minutes back.
      assert.equal((await call(strict, 'POST', '/v1/auth/challenge')).status, 200);
    } finally {
      await strict.close();
    }
  } finally {
    Date.now = clocks.date;
  }
});
