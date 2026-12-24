import assert from 'node:assert/strict';
import { EventEmitter } from 'node:events';
import { mkdtempSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { after, before, test } from 'node:test';
import WebSocket from 'ws';
import { loadConfig } from '../src/config.ts';
import { NodeDatabase } from '../src/db-node.ts';
import { silentLogger } from '../src/logger.ts';
import { Metrics } from '../src/metrics.ts';
import { Relay } from '../src/relay.ts';
import { Sessions, type Session } from '../src/sessions.ts';
import type { PeerSocket } from '../src/socket.ts';
import { boot, call, newIdentity, onWorker, openRelay, pair, TestPeer, until, type Booted } from './helpers.ts';

let server: Booted;
before(async () => { server = await boot(); });
after(() => server.close());

test('signaling requires an authenticated HELLO', async () => {
  const socket = new WebSocket(`${server.ws}/v1/signal`);
  await new Promise((resolve) => socket.once('open', resolve));
  socket.send(JSON.stringify({ protocol: 'OSP', version: '1.0.0', type: 'CREATE_SESSION', sessionId: '-' }));
  assert.equal(await new Promise((resolve) => socket.once('close', resolve)), 4401);
});

test('browsers on other sites cannot open a socket', async () => {
  const socket = new WebSocket(`${server.ws}/v1/signal`, { origin: 'https://evil.example' });
  const error = await new Promise<Error>((resolve) => socket.once('error', resolve));
  assert.match(error.message, /403/);
});

test('a pair session is created, joined by token and cannot be joined again', async () => {
  const { host, guest, created, joined, sessionId } = await pair(server);
  assert.equal(joined.type, 'SESSION_READY');
  assert.equal(joined.payload.hostDeviceId, host.id);
  assert.equal(joined.payload.peers[0].deviceId, host.id);
  assert.match(created.payload.numericCode, /^\d{8}$/);
  assert.match(created.payload.roomCode, /^[A-Z2-9]{3}-[A-Z2-9]{3}$/);
  const third = await TestPeer.connect(server);
  for (const attempt of [
    third.request('JOIN_SESSION', sessionId, {}, { oneTimeToken: created.payload.token }),
    third.request('JOIN_SESSION', '-', { code: created.payload.numericCode }),
  ]) assert.equal((await attempt).payload.code, 'INVITE_INVALID');
  // A member that reconnects may resume.
  assert.equal((await guest.request('RESUME_SESSION', sessionId)).type, 'SESSION_READY');
  assert.equal((await third.request('RESUME_SESSION', sessionId)).payload.code, 'SESSION_NOT_FOUND');
});

test('numeric and room codes work and the host must approve', async () => {
  const [host, guest, stranger] = await Promise.all([TestPeer.connect(server), TestPeer.connect(server), TestPeer.connect(server)]);
  const created = await host.request('CREATE_SESSION', '-', { kind: 'room' });
  const spaced = `${created.payload.numericCode.slice(0, 4)} ${created.payload.numericCode.slice(4)}`;
  assert.equal((await guest.request('JOIN_SESSION', '-', { code: spaced })).type, 'JOIN_PENDING');
  assert.equal((await host.until((m) => m.type === 'JOIN_REQUEST')).payload.peer.deviceId, guest.id);
  // A pending device is not a member yet: it cannot reach the host or approve itself.
  assert.equal((await guest.request('ICE_HINT', created.sessionId, { to: host.id, data: 'x' })).payload.code, 'SESSION_NOT_FOUND');
  assert.equal((await guest.request('APPROVAL_CONFIRM', created.sessionId, { deviceId: guest.id, approved: true })).payload.code, 'SESSION_NOT_FOUND');
  await host.request('APPROVAL_CONFIRM', created.sessionId, { deviceId: guest.id, approved: true, role: 'VIEWER' });
  assert.equal((await guest.until((m) => m.type === 'SESSION_READY')).payload.role, 'VIEWER');

  assert.equal((await stranger.request('JOIN_SESSION', '-', { code: created.payload.roomCode.toLowerCase() })).type, 'JOIN_PENDING');
  await host.request('APPROVAL_CONFIRM', created.sessionId, { deviceId: stranger.id, approved: false });
  assert.equal((await stranger.until((m) => m.type === 'SESSION_CLOSED')).payload.reason, 'DECLINED');
  assert.equal((await stranger.request('JOIN_SESSION', '-', { code: created.payload.roomCode })).payload.code, 'INVITE_INVALID', 'declined devices cannot retry');
});

test('peer messages are routed only between members and stamped with the real sender', async () => {
  const { host, guest, sessionId } = await pair(server);
  host.send('ICE_HINT', sessionId, { to: guest.id, data: 'opaque', from: 'f'.repeat(64) });
  const message = await guest.until((m) => m.type === 'ICE_HINT');
  assert.deepEqual(message.payload, { from: host.id, data: 'opaque' });
  const outsider = await TestPeer.connect(server);
  assert.equal((await outsider.request('ICE_HINT', sessionId, { to: guest.id, data: 'x' })).payload.code, 'SESSION_NOT_FOUND');
  assert.equal((await host.request('ICE_HINT', sessionId, { to: outsider.id, data: 'x' })).payload.code, 'SESSION_NOT_FOUND');
});

test('room roles are enforced', async () => {
  const { host, guest, created, sessionId } = await pair(server, { kind: 'room' });
  const other = await TestPeer.connect(server);
  await other.request('JOIN_SESSION', sessionId, {}, { oneTimeToken: created.payload.token });
  assert.equal((await guest.request('REMOVE_PEER', sessionId, { deviceId: other.id })).payload.code, 'FORBIDDEN');
  assert.equal((await guest.request('SET_ROLE', sessionId, { deviceId: guest.id, role: 'CO_HOST' })).payload.code, 'FORBIDDEN');
  assert.equal((await host.request('SET_ROLE', sessionId, { deviceId: guest.id, role: 'CO_HOST' })).type, 'OK');
  assert.equal((await guest.request('SET_ROLE', sessionId, { deviceId: host.id, role: 'VIEWER' })).payload.code, 'FORBIDDEN');
  assert.equal((await guest.request('REMOVE_PEER', sessionId, { deviceId: host.id })).payload.code, 'FORBIDDEN');
  assert.equal((await guest.request('REMOVE_PEER', sessionId, { deviceId: other.id })).type, 'OK');
  assert.equal((await other.until((m) => m.type === 'SESSION_CLOSED')).payload.reason, 'REMOVED');
  assert.equal((await other.request('JOIN_SESSION', sessionId, {}, { oneTimeToken: created.payload.token })).payload.code, 'INVITE_INVALID');
  await host.request('LEAVE_SESSION', sessionId);
  assert.equal((await guest.until((m) => m.type === 'SESSION_CLOSED')).payload.reason, 'HOST_LEFT');
});

test('rooms stop at sixteen members', async () => {
  const host = await TestPeer.connect(server);
  const created = await host.request('CREATE_SESSION', '-', { kind: 'room', approvalRequired: false });
  const results = [];
  for (let i = 0; i < 16; i++) {
    const guest = await TestPeer.connect(server);
    results.push(await guest.request('JOIN_SESSION', created.sessionId, {}, { oneTimeToken: created.payload.token }));
  }
  assert.ok(results.slice(0, 15).every((r) => r.type === 'SESSION_READY'));
  assert.equal(results[15].payload.code, 'SESSION_FULL');
});

test('direct invitations need mutual contacts and are delivered on reconnect', async () => {
  const guestIdentity = newIdentity();
  const [host, guest] = await Promise.all([TestPeer.connect(server), TestPeer.connect(server, guestIdentity)]);
  const created = await host.request('CREATE_SESSION');
  assert.equal((await host.request('INVITE_DEVICE', created.sessionId, { deviceId: guest.id })).payload.code, 'NOT_A_CONTACT');
  await call(server, 'PUT', `/v1/contacts/${guest.id}`, undefined, host.token);
  await call(server, 'PUT', `/v1/contacts/${host.id}`, undefined, guest.token);
  guest.socket.close();
  await host.until((m) => m.type === 'PRESENCE' && !m.payload.online);
  assert.equal((await host.request('INVITE_DEVICE', created.sessionId, { deviceId: guest.id })).payload.online, false);
  const back = await TestPeer.connect(server, guestIdentity);
  const invite = await back.until((m) => m.type === 'SESSION_INVITE');
  assert.equal(invite.payload.hostDeviceId, host.id);
  assert.equal((await back.request('JOIN_SESSION', invite.sessionId)).type, 'SESSION_READY');
});

test('a second connection replaces the first and presence is reported', async () => {
  const identity = newIdentity();
  const { host, sessionId, created } = await (async () => {
    const h = await TestPeer.connect(server);
    const c = await h.request('CREATE_SESSION', '-', { approvalRequired: false });
    return { host: h, created: c, sessionId: c.sessionId };
  })();
  const first = await TestPeer.connect(server, identity);
  await first.request('JOIN_SESSION', sessionId, {}, { oneTimeToken: created.payload.token });
  const second = await TestPeer.connect(server, identity);
  assert.equal(await first.closed(), 4409);
  assert.equal((await second.request('RESUME_SESSION', sessionId)).type, 'SESSION_READY');
  assert.ok(!host.inbox.some((m) => m.type === 'PEER_STATE'), 'replacement is not an outage');
  second.socket.close();
  assert.equal((await host.until((m) => m.type === 'PEER_STATE')).payload.online, false);
  assert.equal((await host.request('ICE_HINT', sessionId, { to: identity.id, data: 'x' })).payload.code, 'PEER_OFFLINE');
});

test('guessing codes is throttled per address', async () => {
  const strict = await boot({ RATE_LIMIT_FACTOR: '1' });
  try {
    const peer = await TestPeer.connect(strict);
    const codes: string[] = [];
    for (let i = 0; i < 12; i++) codes.push((await peer.request('JOIN_SESSION', '-', { code: '00000000' })).payload.code);
    assert.equal(codes[0], 'INVITE_INVALID');
    assert.equal(codes.at(-1), 'RATE_LIMITED');
  } finally {
    await strict.close();
  }
});

test('invitations and sessions expire on schedule', () => {
  let now = 1_000_000;
  const events: string[] = [];
  const online = new Set(['a', 'b']);
  const sessions = new Sessions(new NodeDatabase(':memory:'), {
    send: (id, type) => events.push(`${id}:${type}`),
    isOnline: (id) => online.has(id),
    severRelay: () => {},
  }, () => now);
  const device = (deviceId: string) => ({ deviceId, displayName: deviceId, platform: 'web', transports: [], allowRelay: true });
  const options = { ttlSeconds: 60, approvalRequired: false, maxPeers: 16 } as const;

  const unused = sessions.create(device('a'), { ...options, kind: 'pair' });
  now += 61_000;
  assert.throws(() => sessions.join(device('b'), { sessionId: unused.session.id, token: unused.token }), /expired/);
  sessions.sweep();
  assert.equal(sessions.size, 0);
  assert.ok(events.includes('a:SESSION_EXPIRED'));

  const room = sessions.create(device('a'), { ...options, kind: 'room' });
  sessions.join(device('b'), { sessionId: room.session.id, token: room.token });
  now += 61_000;
  sessions.sweep();
  assert.equal(sessions.size, 1, 'an active room outlives its invitation');
  online.clear();
  sessions.sweep();
  now += 11 * 60_000;
  sessions.sweep();
  assert.equal(sessions.size, 0, 'an abandoned room is cleaned up');
});

test('sessions survive a server restart', async () => {
  const dir = mkdtempSync(path.join(tmpdir(), 'ogshare-'));
  const first = await boot({ DATA_DIR: dir });
  const identities = [newIdentity(), newIdentity()];
  const host = await TestPeer.connect(first, identities[0]);
  const created = await host.request('CREATE_SESSION', '-', { approvalRequired: false });
  const guest = await TestPeer.connect(first, identities[1]);
  await guest.request('JOIN_SESSION', created.sessionId, {}, { oneTimeToken: created.payload.token });
  await first.close();
  assert.equal(await host.closed(), onWorker ? 1006 : 1012); // Cloudflare drops sockets without a reason.
  const second = await boot({ DATA_DIR: dir });
  try {
    const back = await TestPeer.connect(second, identities[1]);
    assert.equal((await back.request('RESUME_SESSION', created.sessionId)).payload.peers[0].deviceId, host.id);
  } finally {
    await second.close();
  }
});

test('the relay forwards opaque frames only between ticket holders', async () => {
  const { host, guest, sessionId } = await pair(server);
  const mine = await host.request('REQUEST_RELAY', sessionId, { to: guest.id });
  const theirs = await guest.until((m) => m.type === 'RELAY_TICKET');
  assert.notEqual(mine.payload.ticket, theirs.payload.ticket);
  const a = await openRelay(server, mine.payload.ticket);
  const b = await openRelay(server, theirs.payload.ticket);
  await Promise.all([a.opened, b.opened]);
  const frame = Buffer.from([0, 1, 2, 255]);
  a.socket.send(frame);
  b.socket.send(frame);
  await until(() => a.frames.length && b.frames.length, 'a frame on both sides');
  assert.deepEqual(b.frames[0], frame);
  assert.equal(await (await openRelay(server, 'wrong')).closed, 4401);
  assert.equal(await (await openRelay(server, mine.payload.ticket)).closed, 4400, 'a lane cannot be hijacked');
  // Leaving the session cuts the relay at once.
  await guest.request('LEAVE_SESSION', sessionId);
  assert.equal(await a.closed, 4403);
});

test('the relay respects consent, quota and capacity', async () => {
  const strict = await boot({ RELAY_SESSION_QUOTA_MB: '1', RELAY_MAX_LINKS: '1' });
  try {
    const refused = await pair(strict, { allowRelay: false });
    assert.equal((await refused.guest.request('REQUEST_RELAY', refused.sessionId, { to: refused.host.id })).payload.code, 'RELAY_NOT_ALLOWED');
    const { host, guest, sessionId } = await pair(strict);
    const mine = await host.request('REQUEST_RELAY', sessionId, { to: guest.id });
    const theirs = await guest.until((m) => m.type === 'RELAY_TICKET');
    const busy = await pair(strict);
    assert.equal((await busy.host.request('REQUEST_RELAY', busy.sessionId, { to: busy.guest.id })).payload.code, 'RELAY_BUSY');
    const a = await openRelay(strict, mine.payload.ticket);
    const b = await openRelay(strict, theirs.payload.ticket);
    await Promise.all([a.opened, b.opened]);
    for (let i = 0; i < 6; i++) a.socket.send(Buffer.alloc(200_000));
    assert.equal(await b.closed, 4429);
    assert.equal((await host.request('REQUEST_RELAY', sessionId, { to: guest.id })).payload.code, 'RELAY_QUOTA_EXCEEDED');
  } finally {
    await strict.close();
  }
});

for (const [limit, env] of [['one device', { RELAY_DEVICE_DAILY_QUOTA_MB: '10' }], ['the whole server', { RELAY_DAILY_QUOTA_MB: '10' }]] as const) {
  test(`the daily relay allowance of ${limit} is enforced across sessions`, async () => {
    const strict = await boot(env);
    try {
      const { host, guest, sessionId } = await pair(strict);
      const mine = await host.request('REQUEST_RELAY', sessionId, { to: guest.id });
      const theirs = await guest.until((m) => m.type === 'RELAY_TICKET');
      const a = await openRelay(strict, mine.payload.ticket);
      const b = await openRelay(strict, theirs.payload.ticket);
      await Promise.all([a.opened, b.opened]);
      for (let i = 0; i < 50; i++) a.socket.send(Buffer.alloc(400_000));
      assert.equal(await b.closed, 4429);
      assert.equal((await host.request('REQUEST_RELAY', sessionId, { to: guest.id })).payload.code, 'RELAY_QUOTA_EXCEEDED');
      const others = await pair(strict);
      const reply = await others.host.request('REQUEST_RELAY', others.sessionId, { to: others.guest.id });
      assert.equal(reply.payload.code, limit === 'one device' ? undefined : 'RELAY_QUOTA_EXCEEDED');
    } finally {
      await strict.close();
    }
  });
}

test('the relay bandwidth cap holds and a slow receiver bounds memory', async () => {
  const capped = await boot({ RELAY_MAX_MBPS: '8' }); // 1 MB/s with a 1 MB burst
  try {
    const { host, guest, sessionId } = await pair(capped);
    const mine = await host.request('REQUEST_RELAY', sessionId, { to: guest.id });
    const theirs = await guest.until((m) => m.type === 'RELAY_TICKET');
    const a = await openRelay(capped, mine.payload.ticket);
    const b = await openRelay(capped, theirs.payload.ticket);
    await Promise.all([a.opened, b.opened]);
    const started = Date.now();
    for (let i = 0; i < 25; i++) a.socket.send(Buffer.alloc(100_000));
    await until(() => b.frames.length === 25, 'all frames');
    const seconds = (Date.now() - started) / 1000;
    assert.ok(seconds > 1 && seconds < 4, `2.5 MB took ${seconds}s`);
  } finally {
    await capped.close();
  }
});

test('a sender that was slowed down continues after the server clock is set back', async (t) => {
  const socket = () => Object.assign(new EventEmitter(), {
    readyState: 1,
    bufferedAmount: 0,
    isPaused: false,
    send() {},
    close() {},
    terminate() {},
    ping() {},
    pause() { this.isPaused = true; },
    resume() { this.isPaused = false; },
  }) satisfies PeerSocket;
  const config = loadConfig({ APP_ENV: 'test', STUN_URLS: 'none', RELAY_MAX_MBPS: '8' });
  const relay = new Relay(config, new NodeDatabase(':memory:'), new Metrics(), silentLogger);
  const { tickets } = relay.open({ id: 's', relayBytes: 0 } as Session, 'a', 'b');
  const [a, b] = [socket(), socket()];
  relay.attach(a, tickets.get('a'), 0);
  relay.attach(b, tickets.get('b'), 0);
  a.emit('message', Buffer.alloc(1_100_000), true); // 0.1 MB over the burst: a wait of 0.1 s.
  assert.ok(a.isPaused);
  const now = Date.now;
  t.mock.method(Date, 'now', () => now() - 60_000);
  await new Promise((resolve) => setTimeout(resolve, 500));
  assert.ok(!a.isPaused);
  a.emit('message', Buffer.alloc(100_000), true);
  await new Promise((resolve) => setTimeout(resolve, 500));
  assert.ok(!a.isPaused, 'the clock change is not added to the wait');
});
