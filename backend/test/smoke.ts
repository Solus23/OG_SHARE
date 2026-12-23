/**
 * Checks a running server end to end: node test/smoke.ts https://api.example.org
 * Two temporary devices sign in, pair through an invitation and send 5 MB over the relay, then erase themselves.
 */
import assert from 'node:assert/strict';
import { randomBytes } from 'node:crypto';
import { buildInvite, OnlineClient, parseInvite } from '../../web/online/client.js';

const baseUrl = process.argv[2];
if (!baseUrl) throw new Error('Usage: node test/smoke.ts <server address>');
const deadline = setTimeout(() => { console.error('Smoke test timed out'); process.exit(1); }, 60_000);

let received = Buffer.alloc(0);
async function device(displayName: string): Promise<any> {
  const store = new Map<string, unknown>();
  const client: any = await OnlineClient.create({
    baseUrl,
    device: { displayName, platform: 'web' },
    options: { direct: false, relay: true, history: false },
    platform: {
      WebSocket,
      store: { get: async (key: string) => store.get(key), set: async (key: string, value: unknown) => { store.set(key, value); } },
      prepare: async () => async (file: any) => {
        received = Buffer.alloc(file.size);
        return { write: async (at: number, bytes: Uint8Array) => { received.set(bytes, at); }, close: async () => null, abort: async () => {} };
      },
    },
  });
  await client.connect();
  return client;
}

const until = async <T>(check: () => T | undefined | false | null): Promise<T> => {
  for (;;) {
    const value = check();
    if (value) return value;
    await new Promise((resolve) => setTimeout(resolve, 20));
  }
};

const [host, guest] = await Promise.all([device('Smoke test A'), device('Smoke test B')]);
try {
  const mine = await host.createSession({ approvalRequired: false });
  const theirs = await guest.join(parseInvite(buildInvite('https://site.example/connect', { sessionId: mine.id, token: mine.invite.token, secret: mine.invite.secret })));
  const toGuest = await until<any>(() => mine.peers.get(guest.identity.id));
  const toHost = await until<any>(() => theirs.peers.get(host.identity.id));
  await until(() => toGuest.link.state === 'connected' && toHost.link.state === 'connected');
  const data = randomBytes(5_000_000);
  const sent = toGuest.transfers.send([new File([data], 'smoke.bin')]);
  const incoming = await until<any>(() => [...toHost.transfers.transfers.values()].find((t: any) => t.known));
  await toHost.transfers.accept(incoming);
  await until(() => sent.finished && incoming.finished);
  assert.equal(sent.status, 'completed');
  assert.ok(received.equals(data));
  console.log(`OK: 5 MB relayed and verified at ${(sent.averageBytesPerSecond / 1e6).toFixed(1)} MB/s`);
} finally {
  await Promise.all([host, guest].map((client) => client.signal.api.call('DELETE', '/v1/me').catch(() => {})));
  await Promise.all([host.close(), guest.close()]);
}
clearTimeout(deadline);
process.exit(0);
