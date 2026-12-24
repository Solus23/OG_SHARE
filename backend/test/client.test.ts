import assert from 'node:assert/strict';
import { randomBytes } from 'node:crypto';
import { after, afterEach, before, test } from 'node:test';
import wrtc from '@roamhq/wrtc';
import { boot, type Booted } from './helpers.ts';
// The website's own client library runs unchanged in Node, so these tests cover the shipped code.
import { buildInvite, OnlineClient, parseInvite } from '../../web/online/client.js';
import { derToRaw, rawToDer, RecordChannel } from '../../web/online/crypto.js';
import { safeName } from '../../web/online/transfer.js';

let server: Booted;
before(async () => { server = await boot(); });
after(() => server.close());

const open: any[] = [];
afterEach(async () => { for (const client of open.splice(0)) await client.close(); });

class MemoryStore {
  map = new Map();
  async get(key: string) { return this.map.get(key); }
  async set(key: string, value: unknown) { this.map.set(key, value); }
}

function file(name: string, bytes: Uint8Array) {
  return new File([bytes as any], name, { type: 'application/octet-stream' });
}

async function makeClient(name: string, { direct = false, relay = true, history = false, store = new MemoryStore(), hooks = {} as any, on = server } = {}) {
  const received = new Map<string, Buffer>();
  const client: any = await OnlineClient.create({
    baseUrl: on.http,
    device: { displayName: name, platform: 'web' },
    options: { direct, relay, history },
    platform: {
      WebSocket: hooks.WebSocket ?? WebSocket,
      RTCPeerConnection: direct ? wrtc.RTCPeerConnection : undefined,
      store,
      prepare: async () => async (f: any) => {
        const buffer = Buffer.alloc(f.size);
        return {
          write: async (offset: number, bytes: Uint8Array) => { await hooks.write?.(offset); buffer.set(bytes, offset); },
          close: async () => { received.set(f.name, buffer); return null; },
          abort: async () => { hooks.aborted?.(f.name); },
        };
      },
    },
  });
  open.push(client);
  await client.connect();
  return { client, received, store };
}

function until<T>(check: () => T | undefined | false | null, what: string, timeoutMs = 20_000): Promise<T> {
  return new Promise((resolve, reject) => {
    const started = Date.now();
    const poll = () => {
      const value = check();
      if (value) return resolve(value);
      if (Date.now() - started > timeoutMs) return reject(new Error(`Timed out waiting for ${what}`));
      setTimeout(poll, 5);
    };
    poll();
  });
}

async function link(a: any, b: any, settings = {}, viaLink = true) {
  const mine = await a.client.createSession({ approvalRequired: false, ...settings });
  const invite = parseInvite(buildInvite('https://site.example/receive', { sessionId: mine.id, token: mine.invite.token, secret: mine.invite.secret }));
  const theirs = await b.client.join(viaLink ? invite : { code: mine.invite.numericCode });
  const peerA = await until<any>(() => mine.peers.get(b.client.identity.id), 'peer');
  const peerB = theirs.peers.get(a.client.identity.id);
  await until(() => peerA.link.state === 'connected' && peerB.link.state === 'connected', 'link');
  return { mine, theirs, peerA, peerB };
}

async function transferAll(from: any, to: any, files: File[]) {
  const sent = from.transfers.send(files);
  const incoming = await until<any>(() => [...to.transfers.transfers.values()].find((t: any) => t.id === sent.id && t.known), 'offer');
  await to.transfers.accept(incoming);
  await until(() => sent.finished && incoming.finished, 'transfer end');
  return { sent, incoming };
}

test('signature encodings convert both ways', () => {
  for (let i = 0; i < 200; i++) {
    const raw = new Uint8Array(randomBytes(64));
    if (i % 4 === 0) raw[0] = 0;
    if (i % 5 === 0) raw.fill(0, 32, 40);
    assert.deepEqual(derToRaw(rawToDer(raw)), raw);
  }
});

test('records reject replay, reordering and tampering', async () => {
  const key = await crypto.subtle.generateKey({ name: 'AES-GCM', length: 256 }, false, ['encrypt', 'decrypt']);
  const out = new RecordChannel(key, key);
  const incoming = new RecordChannel(key, key);
  const [one, two] = [await out.seal(Uint8Array.of(1)), await out.seal(Uint8Array.of(2))];
  assert.deepEqual(await incoming.open(one), Uint8Array.of(1));
  await assert.rejects(incoming.open(one), /replayed/);
  two[10]! ^= 1;
  await assert.rejects(incoming.open(two));
});

test('received names cannot escape the download folder', () => {
  assert.equal(safeName('../../etc/passwd'), 'passwd');
  assert.equal(safeName('C:\\x\\..\\.bashrc'), 'bashrc');
  assert.equal(safeName('invoice\u202Efdp.exe'), 'invoice_fdp.exe');
  assert.equal(safeName('..'), 'file');
});

test('an invitation link verifies both devices without a code', async () => {
  const [a, b] = await Promise.all([makeClient('A'), makeClient('B')]);
  const { peerA, peerB } = await link(a, b);
  assert.equal(peerA.verified && peerB.verified, true);
  assert.equal(peerA.link.sas, peerB.link.sas);
  assert.equal(peerA.link.path, 'relay');
});

test('a typed code needs the security code to be compared first', async () => {
  const [a, b] = await Promise.all([makeClient('A'), makeClient('B')]);
  const { mine, theirs, peerA, peerB } = await link(a, b, {}, false);
  assert.match(peerA.link.sas, /^\d{6}$/);
  assert.equal(peerA.link.sas, peerB.link.sas);
  assert.throws(() => peerA.transfers.send([file('x', new Uint8Array(1))]), /security code/);
  mine.confirm(peerA);
  theirs.confirm(peerB);
  const { sent } = await transferAll(peerA, peerB, [file('x', Uint8Array.of(7))]);
  assert.equal(sent.status, 'completed');
});

test('files arrive intact over the relay, which only sees ciphertext', async () => {
  const seen: Buffer[] = [];
  class Tap extends WebSocket {
    send(data: any) { if (typeof data !== 'string') seen.push(Buffer.from(data)); super.send(data); }
  }
  const [a, b] = await Promise.all([makeClient('A', { hooks: { WebSocket: Tap } }), makeClient('B')]);
  const { peerA, peerB } = await link(a, b);
  const big = randomBytes(9 * 1024 * 1024 + 123);
  const marker = Buffer.from('TOP-SECRET-MARKER'.repeat(100));
  const { sent, incoming } = await transferAll(peerA, peerB, [file('big.bin', big), file('empty.txt', new Uint8Array(0)), file('secret.txt', marker)]);
  assert.equal(sent.status, 'completed');
  assert.equal(incoming.done, big.length + marker.length);
  assert.ok(b.received.get('big.bin')!.equals(big));
  assert.equal(b.received.get('empty.txt')!.length, 0);
  assert.ok(b.received.get('secret.txt')!.equals(marker));
  const wire = Buffer.concat(seen);
  assert.ok(wire.length > big.length);
  assert.ok(!wire.includes('TOP-SECRET') && !wire.includes('secret.txt'));
});

test('a direct WebRTC path is used when possible and carries simultaneous transfers both ways', async () => {
  const [a, b] = await Promise.all([makeClient('A', { direct: true }), makeClient('B', { direct: true })]);
  const relayedBefore = await server.metric('relay_bytes_total');
  const { peerA, peerB } = await link(a, b);
  assert.equal(peerA.link.path, 'direct');
  const data = [1, 2, 3].map(() => randomBytes(3 * 1024 * 1024));
  const results = await Promise.all([
    transferAll(peerA, peerB, [file('one', data[0]!)]),
    transferAll(peerA, peerB, [file('two', data[1]!)]),
    transferAll(peerB, peerA, [file('three', data[2]!)]),
  ]);
  assert.ok(results.every((r) => r.sent.status === 'completed' && r.incoming.status === 'completed'));
  assert.ok(b.received.get('one')!.equals(data[0]!) && b.received.get('two')!.equals(data[1]!) && a.received.get('three')!.equals(data[2]!));
  assert.equal(await server.metric('relay_bytes_total'), relayedBefore, 'no payload touched the server');
});

test('WebRTC failure falls back to the encrypted relay', async () => {
  // Neither side can exchange usable candidates, as behind symmetric NATs.
  class Blocked extends (wrtc.RTCPeerConnection as any) {
    async setRemoteDescription(d: any) { return super.setRemoteDescription({ type: d.type, sdp: d.sdp.replace(/a=candidate.*\r\n/g, '') }); }
    async addIceCandidate() {}
  }
  const [a, b] = await Promise.all([makeClient('A', { direct: true }), makeClient('B', { direct: true })]);
  a.client.platform.RTCPeerConnection = Blocked;
  b.client.platform.RTCPeerConnection = Blocked;
  const { peerA, peerB } = await link(a, b);
  assert.equal(peerA.link.path, 'relay');
  const { sent } = await transferAll(peerA, peerB, [file('x', randomBytes(100_000))]);
  assert.equal(sent.status, 'completed');
});

test('an interrupted transfer resumes from the blocks already received', async () => {
  let written = 0;
  let cut: (() => void) | null = null;
  const hooks = { write: async () => { if ([5, 12, 19].includes(++written)) cut?.(); await new Promise((r) => setTimeout(r, 5)); } };
  const [a, b] = await Promise.all([makeClient('A'), makeClient('B', { hooks })]);
  const { peerA, peerB } = await link(a, b);
  cut = () => { for (const s of peerB.link.attempt.relaySockets) s.close(); };
  const data = randomBytes(24 * 1024 * 1024);
  const states: string[] = [];
  const sent = peerA.transfers.send([file('big', data)]);
  sent.on('change', () => states.push(sent.status));
  const incoming = await until<any>(() => [...peerB.transfers.transfers.values()].find((t: any) => t.known), 'offer');
  await peerB.transfers.accept(incoming);
  await until(() => sent.finished && incoming.finished, 'recovery', 40_000);
  assert.equal(sent.status, 'completed');
  assert.equal(states.filter((s, i) => s === 'interrupted' && states[i - 1] !== s).length, 3);
  assert.ok(b.received.get('big')!.equals(data));
  assert.equal(written, 24, 'no block was written twice');
});

test('a lost final confirmation is repeated after reconnecting', async () => {
  const [a, b] = await Promise.all([makeClient('A'), makeClient('B')]);
  const { peerA, peerB } = await link(a, b);
  const original = peerB.link.sendControl.bind(peerB.link);
  let dropped = 0;
  peerB.link.sendControl = (message: any) => {
    if (message.t !== 'ok' || dropped++) return original(message);
    for (const s of peerB.link.attempt.relaySockets) s.close();
  };
  const { sent } = await transferAll(peerA, peerB, [file('last.bin', randomBytes(3_000_000))]);
  assert.equal(sent.status, 'completed');
  assert.equal(dropped, 2);
});

test('losing the signaling server does not lose the session', async () => {
  const [a, b] = await Promise.all([makeClient('A'), makeClient('B')]);
  const { peerA, peerB, mine } = await link(a, b);
  b.client.signal.socket.close();
  await until(() => b.client.signal.state === 'online' && peerB.link.state === 'connected', 'resume');
  assert.equal(mine.closedReason, null);
  assert.equal((await transferAll(peerA, peerB, [file('x', randomBytes(10))])).sent.status, 'completed');
});

test('pause, resume, reject and cancel work from either side', async () => {
  const aborted: string[] = [];
  const hooks = { write: () => new Promise((r) => setTimeout(r, 15)), aborted: (n: string) => aborted.push(n) };
  const [a, b] = await Promise.all([makeClient('A'), makeClient('B', { hooks })]);
  const { peerA, peerB } = await link(a, b);
  const offer = async (name: string) => {
    const sent = peerA.transfers.send([file(name, randomBytes(40 * 1024 * 1024))]);
    const incoming = await until<any>(() => [...peerB.transfers.transfers.values()].find((t: any) => t.id === sent.id && t.known), 'offer');
    return { sent, incoming };
  };
  const one = await offer('one');
  await peerB.transfers.accept(one.incoming);
  await until(() => one.sent.done > 0, 'progress');
  assert.ok(one.sent.averageBytesPerSecond > 0);
  peerB.transfers.pause(one.incoming);
  await until(() => one.sent.status === 'paused', 'remote pause');
  await new Promise((r) => setTimeout(r, 500)); // Blocks already in flight may land.
  const frozen = one.incoming.done;
  await new Promise((r) => setTimeout(r, 300));
  assert.equal(one.incoming.done, frozen);
  assert.equal(one.sent.bytesPerSecond, 0);
  peerA.transfers.resume(one.sent);
  assert.equal(one.sent.status, 'paused', 'only the side that paused can resume');
  peerB.transfers.resume(one.incoming);
  await until(() => one.sent.finished, 'completion');
  assert.equal(one.sent.status, 'completed');

  const two = await offer('two');
  peerB.transfers.reject(two.incoming);
  await until(() => two.sent.status === 'rejected', 'rejection');

  const three = await offer('three');
  await peerB.transfers.accept(three.incoming);
  await until(() => three.sent.done > 0, 'progress');
  peerA.transfers.cancel(three.sent);
  await until(() => three.incoming.status === 'cancelled' && aborted.includes('three'), 'cancel');
  // The link stays usable after a cancellation.
  const four = await offer('four');
  await peerB.transfers.accept(four.incoming);
  await until(() => four.sent.finished, 'fourth');
  assert.equal(four.sent.status, 'completed');
});

test('a file that changes between connections is fetched again rather than mixed', async () => {
  const [a, b] = await Promise.all([makeClient('A'), makeClient('B')]);
  const { peerA, peerB } = await link(a, b);
  const first = randomBytes(3 * 1024 * 1024);
  const second = randomBytes(3 * 1024 * 1024);
  const sent = peerA.transfers.send([file('doc', first)]);
  const incoming = await until<any>(() => [...peerB.transfers.transfers.values()].find((t: any) => t.known), 'offer');
  // Simulate a receiver that already stored block 0 of an older version.
  incoming.files[0].have.add(0);
  incoming.files[0].hashes[0] = new Uint8Array(32);
  sent.files[0].blob = file('doc', second);
  await peerB.transfers.accept(incoming);
  await until(() => sent.finished && incoming.finished, 'end');
  assert.equal(sent.status, 'completed');
  assert.ok(b.received.get('doc')!.equals(second));
});

test('remote file access needs an explicit, revocable, limited grant', async () => {
  const [a, b] = await Promise.all([makeClient('A'), makeClient('B')]);
  const { peerA, peerB } = await link(a, b);
  await assert.rejects(peerB.transfers.browse(), /not sharing/);
  const data = randomBytes(5000);
  peerA.transfers.share([file('shared.bin', data)], 60);
  const catalog = await peerB.transfers.browse();
  assert.deepEqual(catalog.files.map((f: any) => f.name), ['shared.bin']);
  await assert.rejects(peerB.transfers.fetch(['nope']), /not sharing/);
  const incoming = await peerB.transfers.fetch([catalog.files[0].id]);
  await until(() => incoming.finished, 'download');
  assert.ok(b.received.get('shared.bin')!.equals(data));
  peerA.transfers.shared.expiresAtMs = Date.now() - 1;
  await assert.rejects(peerB.transfers.browse(), /not sharing/);
  peerA.transfers.share([file('shared.bin', data)], 60);
  peerA.transfers.unshare();
  await assert.rejects(peerB.transfers.fetch([catalog.files[0].id]), /not sharing/);
});

test('rooms link every pair, and viewers cannot send', async () => {
  const [a, b, c] = await Promise.all([makeClient('A'), makeClient('B'), makeClient('C')]);
  const { mine, theirs, peerA } = await link(a, b, { kind: 'room' });
  const third = await c.client.join({ sessionId: mine.id, token: mine.invite.token, secret: mine.invite.secret });
  await until(() => [mine, theirs, third].every((s) => s.peers.size === 2 && [...s.peers.values()].every((p: any) => p.link.state === 'connected')), 'mesh');
  await mine.setRole(b.client.identity.id, 'VIEWER');
  await until(() => theirs.role === 'VIEWER', 'role');
  assert.throws(() => theirs.peers.get(a.client.identity.id).transfers.send([file('x', new Uint8Array(1))]), /role/);
  await mine.removePeer(c.client.identity.id);
  await until(() => third.closedReason === 'REMOVED' && mine.peers.size === 1, 'removal');
  assert.equal(peerA.link.state, 'connected');
});

test('a server that swaps identities is caught', async () => {
  // Mallory controls signaling and answers in B's place with her own key.
  const { Handshake, Identity } = await import('../../web/online/crypto.js');
  const [alice, bob, mallory]: any[] = await Promise.all([0, 1, 2].map(() => Identity.load(new MemoryStore())));
  const make = (identity: any, peerId: string, initiator: boolean, inviteSecret?: string) =>
    new (Handshake as any)({ identity, peerId, sessionId: 'session', attempt: 'a', initiator, inviteSecret });
  // Claiming to be Bob while presenting another key fails outright.
  const a1 = make(alice, bob.id, true);
  const m1 = make(mallory, alice.id, false);
  await assert.rejects(a1.receive(await m1.receive(await a1.start())), /identity/);
  // Being introduced under her own identity never passes the invitation proof.
  const a2 = make(alice, mallory.id, true, 'link-secret-link-secret');
  const m2 = make(mallory, alice.id, false, 'a-guess');
  const h4 = await m2.receive(await a2.receive(await m2.receive(await a2.start())));
  await a2.receive(h4);
  assert.equal(a2.inviteVerified, false);
  // Changing the revealed hello after committing is rejected.
  const a3 = make(alice, bob.id, true);
  const b3 = make(bob, alice.id, false);
  const h3 = await a3.receive(await b3.receive(await a3.start()));
  await assert.rejects(b3.receive({ ...h3, nonce: '0'.repeat(32) }), /commitment/);
});

test('contacts are verified in later sessions and history stores no names', async () => {
  const [a, b] = await Promise.all([makeClient('A', { history: true }), makeClient('B')]);
  const first = await link(a, b);
  await a.client.addContact(first.peerA);
  await b.client.addContact(first.peerB);
  assert.equal((await a.client.contacts())[0].online, true);
  await transferAll(first.peerA, first.peerB, [file('private-name.txt', randomBytes(10))]);
  let history: any[] = [];
  for (let i = 0; i < 50 && history.length === 0; i++) {
    await new Promise((r) => setTimeout(r, 20));
    history = await a.client.history();
  }
  assert.equal(history[0].status, 'completed');
  assert.equal(history[0].route, 'relay');
  assert.ok(!JSON.stringify(history).includes('private-name'));
  await first.mine.leave();

  const invited = new Promise<any>((resolve) => b.client.on('invite', resolve));
  const again = await a.client.createSession({});
  await again.inviteDevice(b.client.identity.id);
  const { sessionId } = await invited;
  const joined = await b.client.join({ sessionId });
  assert.equal(joined.peers.get(a.client.identity.id).verified, true);
});
