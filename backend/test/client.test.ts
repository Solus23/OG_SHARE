import assert from 'node:assert/strict';
import { randomBytes } from 'node:crypto';
import { after, afterEach, before, test } from 'node:test';
import wrtc from '@roamhq/wrtc';
import { boot, until, type Booted } from './helpers.ts';
// The website's own client library runs unchanged in Node, so these tests cover the shipped code.
import { buildInvite, OnlineClient, parseInvite } from '../../web/online/client.js';
import { derToRaw, rawToDer, RecordChannel } from '../../web/online/crypto.js';
import { safeName } from '../../web/online/transfer.js';

let server: Booted;
before(async () => { server = await boot(); });
after(() => server.close());

/**
 * Reading `localDescription` sometimes crashes the process in this Node library, which only the tests use:
 * https://github.com/WonderInventions/node-webrtc/issues/60. Browsers are covered by test/e2e.
 */
class PeerConnection extends (wrtc.RTCPeerConnection as any) {
  description: any = null;
  async setLocalDescription(description: any) {
    await super.setLocalDescription(description);
    this.description = description;
  }
  get localDescription() { return this.description; }
}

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
      RTCPeerConnection: direct ? PeerConnection : undefined,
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
  assert.equal(safeName('report. .'), 'report', 'Windows folders refuse a trailing dot');
  const long = safeName(`${'日本語'.repeat(80)}.pdf`);
  assert.ok(long.endsWith('.pdf') && Buffer.byteLength(long) <= 240, 'long names keep their type and fit a file system');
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
  class Blocked extends PeerConnection {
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

const offered = (peer: any) => until<any>(() => [...peer.transfers.transfers.values()].find((t: any) => t.direction === 'receive' && t.known), 'offer');

test('a direct connection that drops halfway continues over the relay', async () => {
  let broken = false;
  class Flaky extends PeerConnection {
    async setRemoteDescription(d: any) { return super.setRemoteDescription(broken ? { type: d.type, sdp: d.sdp.replace(/a=candidate.*\r\n/g, '') } : d); }
    async addIceCandidate(c: any) { if (!broken) await super.addIceCandidate(c); }
  }
  const hooks = { write: () => new Promise((r) => setTimeout(r, 10)) };
  const [a, b] = await Promise.all([makeClient('A', { direct: true }), makeClient('B', { direct: true, hooks })]);
  for (const x of [a, b]) x.client.platform.RTCPeerConnection = Flaky;
  const { peerA, peerB } = await link(a, b);
  assert.equal(peerA.link.path, 'direct');
  const data = randomBytes(24 * 1024 * 1024);
  const sent = peerA.transfers.send([file('big', data)]);
  const incoming = await offered(peerB);
  await peerB.transfers.accept(incoming);
  await until(() => incoming.done > 4 * 1024 * 1024, 'progress');
  broken = true;
  peerB.link.attempt.pc.close();
  await until(() => sent.finished && incoming.finished, 'recovery over the relay', 60_000);
  assert.equal(sent.status, 'completed');
  assert.equal(peerA.link.path, 'relay');
  assert.ok(b.received.get('big')!.equals(data));
});

test('a browser whose WebRTC throws still connects over the relay', async () => {
  class Broken { constructor() { throw new Error('WebRTC is blocked'); } }
  for (const broken of ['A', 'B']) {
    const [a, b] = await Promise.all([makeClient('A', { direct: true }), makeClient('B', { direct: true })]);
    (broken === 'A' ? a : b).client.platform.RTCPeerConnection = Broken;
    const { peerA } = await link(a, b);
    assert.equal(peerA.link.path, 'relay');
  }
});

test('a drop while a long file list is sent does not break the link', async () => {
  const [a, b] = await Promise.all([makeClient('A'), makeClient('B')]);
  const { peerA, peerB } = await link(a, b);
  const send = peerA.link.sendControl.bind(peerA.link);
  let lists = 0;
  peerA.link.sendControl = (message: any) => {
    if (message.t !== 'files' || ++lists !== 2) return send(message);
    void until(() => [...peerB.transfers.transfers.values()][0]?.files.length === 100, 'half the list').then(() => {
      for (const s of peerA.link.attempt.relaySockets) s.close();
    });
    return Promise.resolve(false);
  };
  const sent = peerA.transfers.send(Array.from({ length: 150 }, (_, i) => file(`f${i}`, Uint8Array.of(i))));
  const incoming = await offered(peerB);
  await until(() => incoming.status === 'offered' && peerB.link.state === 'connected', 'offer after reconnecting');
  await peerB.transfers.accept(incoming);
  await until(() => sent.finished, 'transfer end');
  assert.equal(sent.status, 'completed');
  assert.equal(b.received.size, 150);
});

test('a transfer the sender no longer has fails instead of waiting forever', async () => {
  const hooks = { write: () => new Promise((r) => setTimeout(r, 20)) };
  const [a, b] = await Promise.all([makeClient('A'), makeClient('B', { hooks })]);
  const { peerA, peerB } = await link(a, b);
  peerB.transfers.reofferMs = 300;
  peerA.transfers.send([file('big', randomBytes(30 * 1024 * 1024))]);
  const incoming = await offered(peerB);
  await peerB.transfers.accept(incoming);
  await until(() => incoming.done > 0, 'progress');
  peerA.transfers.transfers.clear(); // As after reloading the sender's page.
  for (const s of peerA.link.attempt.relaySockets) s.close();
  await until(() => incoming.finished, 'failure');
  assert.equal(incoming.status, 'failed');
  assert.match(incoming.error, /no longer/);
});

test('files that cannot be stored stay on offer, so another place can be chosen', async () => {
  const [a, b] = await Promise.all([makeClient('A'), makeClient('B')]);
  const { peerA, peerB } = await link(a, b);
  const sent = peerA.transfers.send([file('x', Uint8Array.of(1))]);
  const incoming = await offered(peerB);
  const { prepare } = peerB.transfers;
  peerB.transfers.prepare = async () => { throw new Error('Not enough space'); };
  await assert.rejects(peerB.transfers.accept(incoming), /Not enough space/);
  assert.equal(incoming.status, 'offered');
  peerB.transfers.prepare = prepare;
  await peerB.transfers.accept(incoming);
  await until(() => sent.finished, 'transfer end');
  assert.equal(sent.status, 'completed');
});

test('a viewer who shared files is refused without losing the connection', async () => {
  const [a, b] = await Promise.all([makeClient('A'), makeClient('B')]);
  const { mine, theirs, peerA, peerB } = await link(a, b, { kind: 'room' });
  peerB.transfers.share([file('x', Uint8Array.of(1))], 300);
  const { files } = await peerA.transfers.browse();
  await mine.setRole(b.client.identity.id, 'VIEWER');
  await until(() => theirs.role === 'VIEWER', 'role');
  const states: string[] = [];
  peerA.link.on('state', (state: string) => states.push(state));
  await assert.rejects(peerA.transfers.fetch([files[0].id]), /not sharing/);
  assert.deepEqual(states, []);
});

test('waiting for the host can be cancelled, and the host is told if it lets the device in later', async () => {
  const [a, b] = await Promise.all([makeClient('A'), makeClient('B')]);
  const mine = await a.client.createSession({ kind: 'room' });
  const stop = new AbortController();
  const joining = b.client.join({ code: mine.invite.numericCode }, { signal: stop.signal });
  await until(() => mine.pending.length === 1, 'join request');
  stop.abort();
  await assert.rejects(joining, { name: 'AbortError' });
  await mine.approve(b.client.identity.id, true);
  await until(() => mine.peers.size === 0, 'the cancelled device to leave');
  assert.equal(b.client.sessions.size, 0);
});

test('a reloaded page returns to its session and unfinished files are offered again', async () => {
  const [a, b] = await Promise.all([makeClient('A'), makeClient('B')]);
  const { mine, theirs, peerA } = await link(a, b, {}, false);
  const [peerOfB] = theirs.peers.values();
  mine.confirm(peerA);
  theirs.confirm(peerOfB);
  const sent = peerA.transfers.send([file('x', randomBytes(3_000_000))]);
  await offered(peerOfB);
  const saved = JSON.parse(JSON.stringify(theirs.saved()));
  b.client.signal.close(); // The page is gone: no goodbye, and nothing in memory survives.
  for (const s of peerOfB.link.attempt.relaySockets) s.close();
  const again = await makeClient('B', { store: b.store });
  const restored = await again.client.restore(saved);
  const peer = restored.peers.get(a.client.identity.id);
  assert.equal(peer.verified, true);
  const incoming = await offered(peer);
  await peer.transfers.accept(incoming);
  await until(() => sent.finished, 'transfer end');
  assert.equal(sent.status, 'completed');
  await mine.leave();
  await assert.rejects(again.client.restore(saved), { code: 'SESSION_NOT_FOUND' });
});

test('a device that lost its session leaves it, so the other side is not kept waiting', async () => {
  const [a, b] = await Promise.all([makeClient('A'), makeClient('B')]);
  const { mine, peerB } = await link(a, b);
  b.client.signal.close();
  for (const s of peerB.link.attempt.relaySockets) s.close();
  await makeClient('B', { store: b.store });
  await until(() => mine.closedReason === 'PEER_LEFT', 'the session to end');
});

/** A transfer whose receiver writes slowly, so there is time to act on it halfway. */
async function halfway(hooks: any = {}) {
  hooks.write ??= () => new Promise((r) => setTimeout(r, 15));
  const [a, b] = await Promise.all([makeClient('A'), makeClient('B', { hooks })]);
  const { peerA, peerB } = await link(a, b);
  const data = randomBytes(30 * 1024 * 1024);
  const sent = peerA.transfers.send([file('big', data)]);
  const incoming = await offered(peerB);
  await peerB.transfers.accept(incoming);
  await until(() => sent.done > 0, 'progress');
  const drop = async () => {
    for (const s of peerB.link.attempt.relaySockets) s.close();
    await until(() => peerA.link.state !== 'connected' && peerB.link.state !== 'connected', 'the drop');
  };
  return { a, b, peerA, peerB, sent, incoming, data, drop };
}

test('a transfer resumed while the connection is down continues', async () => {
  for (const side of ['receiver', 'sender']) {
    const { b, peerA, peerB, sent, incoming, data, drop } = await halfway();
    const [transfers, mine, other] = side === 'receiver' ? [peerB.transfers, incoming, sent] : [peerA.transfers, sent, incoming];
    transfers.pause(mine);
    await until(() => other.status === 'paused', 'pause');
    await drop();
    transfers.resume(mine);
    await until(() => sent.finished && incoming.finished, `completion after the ${side} resumed`);
    assert.equal(sent.status, 'completed');
    assert.ok(b.received.get('big')!.equals(data));
  }
});

test('a transfer cancelled while the connection is down is cancelled on both sides', async () => {
  for (const side of ['receiver', 'sender']) {
    const { peerA, peerB, sent, incoming, drop } = await halfway();
    await drop();
    if (side === 'receiver') peerB.transfers.cancel(incoming);
    else peerA.transfers.cancel(sent);
    await until(() => sent.finished && incoming.finished, `the ${side}'s cancellation`);
    assert.deepEqual([sent.status, incoming.status], ['cancelled', 'cancelled']);
  }
});

test('a file that cannot be finished on disk fails the transfer, not the connection', async () => {
  const [a, b] = await Promise.all([makeClient('A'), makeClient('B')]);
  const { peerA, peerB } = await link(a, b);
  const states: string[] = [];
  peerB.link.on('state', (state: string) => states.push(state));
  peerB.transfers.prepare = async () => async () => ({ write: async () => {}, close: async () => { throw new Error('Disk full'); }, abort: async () => {} });
  const { sent, incoming } = await transferAll(peerA, peerB, [file('x', Uint8Array.of(1))]);
  assert.deepEqual([sent.status, incoming.status, incoming.error], ['failed', 'failed', 'Disk full']);
  assert.deepEqual(states, []);
});

test('a drop while the receiver prepares does not ask or prepare twice', async () => {
  const [a, b] = await Promise.all([makeClient('A'), makeClient('B')]);
  const { peerA, peerB } = await link(a, b);
  const sent = peerA.transfers.send([file('x', Uint8Array.of(1))]);
  const incoming = await offered(peerB);
  const { prepare } = peerB.transfers;
  let prepared = 0;
  let ready!: () => void;
  const gate = new Promise<void>((resolve) => { ready = resolve; });
  peerB.transfers.prepare = async (t: any) => { prepared++; await gate; return prepare(t); };
  const accepting = peerB.transfers.accept(incoming);
  for (const s of peerB.link.attempt.relaySockets) s.close();
  await until(() => peerB.link.state !== 'connected', 'the drop');
  await until(() => peerB.link.state === 'connected' && incoming.ref !== null, 'the repeated offer');
  assert.equal(incoming.status, 'preparing');
  await peerB.transfers.accept(incoming);
  ready();
  await accepting;
  await until(() => sent.finished, 'transfer end');
  assert.deepEqual([sent.status, prepared], ['completed', 1]);
});
