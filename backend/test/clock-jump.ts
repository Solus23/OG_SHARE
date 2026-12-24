import { EventEmitter } from 'node:events';
import type { Config } from '../src/config.ts';
import type { Database } from '../src/db.ts';
import { Metrics } from '../src/metrics.ts';
import { Relay } from '../src/relay.ts';
import type { Session } from '../src/sessions.ts';
import type { PeerSocket } from '../src/socket.ts';

export const RATE = 1_000_000;
const FRAME = Buffer.alloc(100_000);

/**
 * Sends as fast as the relay allows while the clock changes by `jumpMs` four times a second. Runs in Node and inside
 * workerd, so it uses no test helpers. Returns the bytes forwarded and the longest wait of the sender.
 */
export async function sendWhileClockJumps(jumpMs: number, seconds: number): Promise<{ bytes: number; longestWaitMs: number }> {
  let bytes = 0;
  const socket = (): PeerSocket & EventEmitter => Object.assign(new EventEmitter(), {
    readyState: 1,
    bufferedAmount: 0,
    isPaused: false,
    send(data: string | Buffer) { if (typeof data !== 'string') bytes += data.length; },
    close() {},
    terminate() {},
    ping() {},
    pause() { this.isPaused = true; },
    resume() { this.isPaused = false; },
  });
  const limits = { relayEnabled: true, relayMaxLinks: 1, relayMaxBytesPerSecond: RATE, relaySessionQuotaBytes: 1e9, relayDeviceDailyQuotaBytes: 1e9, relayDailyQuotaBytes: 1e9 };
  const db: Database = { run() {}, get: () => undefined, all: () => [], close() {} };
  const relay = new Relay(limits as Config, db, new Metrics(), () => {});

  const clocks = { date: Date.now, performance: performance.now.bind(performance) };
  let offset = 0;
  Date.now = () => clocks.date() + offset;
  // On Cloudflare performance.now() is the same clock as Date.now(), so it jumps too.
  if (performance.timeOrigin === 0) Object.defineProperty(performance, 'now', { configurable: true, value: () => clocks.performance() + offset });
  try {
    const { tickets } = relay.open({ id: 's', relayBytes: 0 } as Session, 'a', 'b');
    const [from, to] = [socket(), socket()];
    relay.attach(from, tickets.get('a'), 0);
    relay.attach(to, tickets.get('b'), 0);
    const started = clocks.performance();
    let [jumps, sentAt, longestWaitMs] = [0, started, 0];
    for (;;) {
      const now = clocks.performance();
      longestWaitMs = Math.max(longestWaitMs, now - sentAt);
      if (now - started >= seconds * 1000) return { bytes, longestWaitMs };
      if (now - started >= (jumps + 1) * 250) {
        jumps++;
        offset += jumpMs;
      }
      if (!from.isPaused) {
        from.emit('message', FRAME, true);
        sentAt = now;
      }
      await new Promise((resolve) => setTimeout(resolve, 5));
    }
  } finally {
    Date.now = clocks.date;
    if (performance.timeOrigin === 0) Object.defineProperty(performance, 'now', { configurable: true, value: clocks.performance });
  }
}
