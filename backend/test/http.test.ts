import assert from 'node:assert/strict';
import { sign } from 'node:crypto';
import { after, before, test } from 'node:test';
import { loadConfig } from '../src/config.ts';
import { authTranscript } from '../src/devices.ts';
import { boot, call, newIdentity, register, TestPeer, type Booted } from './helpers.ts';

let server: Booted;
before(async () => { server = await boot({ ALLOWED_ORIGINS: 'https://site.example', METRICS_TOKEN: 'm'.repeat(24) }); });
after(() => server.close());

test('hosted environments refuse unsafe configuration', () => {
  const good = { APP_ENV: 'production', PUBLIC_URL: 'https://api.example', ALLOWED_ORIGINS: 'https://site.example', STUN_URLS: 'none', DATA_DIR: '/tmp/x' };
  assert.equal(loadConfig(good).env, 'production');
  assert.throws(() => loadConfig({ ...good, PUBLIC_URL: 'http://api.example' }), /https/);
  assert.throws(() => loadConfig({ ...good, PUBLIC_URL: 'https://x.vercel.app' }), /Vercel/);
  assert.throws(() => loadConfig({ ...good, DATA_DIR: '' }), /DATA_DIR/);
  assert.throws(() => loadConfig({ ...good, ALLOWED_ORIGINS: 'https://site.example/path' }), /bare origin/);
  assert.throws(() => loadConfig({ ...good, TURN_URLS: 'turn:t.example' }), /TURN_SHARED_SECRET/);
  assert.equal(loadConfig({ ...good, RATE_LIMIT_FACTOR: '100' }).rateLimitFactor, 1);
});

test('health is public and metrics need a token', async () => {
  const health = await call(server, 'GET', '/healthz');
  assert.equal(health.status, 200);
  assert.equal(health.body.status, 'ok');
  assert.equal((await call(server, 'GET', '/metrics')).status, 404);
  const metrics = await call(server, 'GET', '/metrics', undefined, 'm'.repeat(24));
  assert.match(metrics.body, /ogshare_sockets 0/);
});

test('a device registers by proving possession of its key', async () => {
  const device = await register(server);
  assert.equal(device.result.status, 200);
  assert.equal(device.result.body.deviceId, device.id);
  assert.equal((await call(server, 'GET', '/v1/me', undefined, device.token)).body.id, device.id);
});

test('forged, replayed and foreign-host signatures are rejected', async () => {
  const mine = newIdentity();
  const other = newIdentity();
  const attempt = async (host: string, signer = mine) => {
    const { challenge } = (await call(server, 'POST', '/v1/auth/challenge')).body;
    const signature = sign('sha256', authTranscript(host, challenge, mine.id), signer.privateKey).toString('base64');
    const body = { publicKeyBase64: mine.spki.toString('base64'), challenge, signatureBase64: signature, platform: 'linux' };
    return { body, status: (await call(server, 'POST', '/v1/auth/register', body)).status };
  };
  assert.equal((await attempt(server.host, other)).status, 401);
  assert.equal((await attempt('evil.example')).status, 401);
  const good = await attempt(server.host);
  assert.equal(good.status, 200);
  assert.equal((await call(server, 'POST', '/v1/auth/register', good.body)).status, 401, 'challenge is single use');
  assert.equal((await register(server, newIdentity('secp384r1'))).result.status, 401, 'only P-256');
});

test('tokens can be revoked and erasing a device removes its data', async () => {
  const device = await register(server);
  await call(server, 'POST', '/v1/auth/revoke', undefined, device.token);
  assert.equal((await call(server, 'GET', '/v1/me', undefined, device.token)).status, 401);
  const again = await register(server, device.identity);
  assert.equal((await call(server, 'DELETE', '/v1/me', undefined, again.token)).status, 204);
  assert.equal((await call(server, 'GET', '/v1/me', undefined, again.token)).status, 401);
});

test('only allowed origins may use the API', async () => {
  const ok = await call(server, 'POST', '/v1/auth/challenge', undefined, undefined, { Origin: 'https://site.example' });
  assert.equal(ok.headers.get('access-control-allow-origin'), 'https://site.example');
  assert.equal((await call(server, 'POST', '/v1/auth/challenge', undefined, undefined, { Origin: 'https://evil.example' })).status, 403);
});

test('presence is only visible between mutual contacts', async () => {
  const a = await TestPeer.connect(server);
  const b = await TestPeer.connect(server);
  const contacts = async () => (await call(server, 'GET', '/v1/contacts', undefined, a.token)).body.contacts;
  assert.equal((await call(server, 'PUT', `/v1/contacts/${b.id}`, undefined, a.token)).body.mutual, false);
  assert.deepEqual(await contacts(), []);
  assert.equal((await call(server, 'PUT', `/v1/contacts/${a.id}`, undefined, b.token)).body.mutual, true);
  assert.equal((await contacts())[0].online, true);
  b.socket.close();
  assert.equal((await a.until((m) => m.type === 'PRESENCE')).payload.online, false);
  assert.equal((await contacts())[0].online, false);
  await call(server, 'DELETE', `/v1/contacts/${a.id}`, undefined, b.token);
  assert.deepEqual(await contacts(), []);
});

test('transfer history is private to its owner and rejects file details', async () => {
  const [a, b] = await Promise.all([register(server), register(server)]);
  const record = { peerDeviceId: b.id, direction: 'send', route: 'direct', status: 'completed', totalBytes: 10, transferredBytes: 10 };
  assert.equal((await call(server, 'PUT', '/v1/transfers/transfer-1', record, a.token)).status, 204);
  assert.equal((await call(server, 'PUT', '/v1/transfers/transfer-2', { ...record, fileName: 'tax.pdf' }, a.token)).status, 400);
  const list = await call(server, 'GET', '/v1/transfers', undefined, a.token);
  assert.equal(list.body.transfers.length, 1);
  assert.equal(list.body.transfers[0].status, 'completed');
  assert.deepEqual((await call(server, 'GET', '/v1/transfers', undefined, b.token)).body.transfers, []);
  await call(server, 'DELETE', '/v1/transfers/transfer-1', undefined, a.token);
  assert.deepEqual((await call(server, 'GET', '/v1/transfers', undefined, a.token)).body.transfers, []);
});

test('malformed input is refused without an internal error', async () => {
  const bad = await fetch(`${server.http}/v1/auth/register`, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: '{oops' });
  assert.equal(bad.status, 400);
  const huge = await fetch(`${server.http}/v1/auth/register`, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: `{"a":"${'x'.repeat(40_000)}"}` });
  assert.equal(huge.status, 400);
  assert.equal((await call(server, 'GET', '/v1/nope')).status, 401);
  assert.equal((await call(server, 'GET', '/../../etc/passwd')).status, 404);
});

test('authentication attempts are rate limited per address', async () => {
  const strict = await boot({ RATE_LIMIT_FACTOR: '1' });
  try {
    const statuses = [];
    for (let i = 0; i < 25; i++) statuses.push((await call(strict, 'POST', '/v1/auth/challenge')).status);
    assert.equal(statuses[0], 200);
    assert.equal(statuses.at(-1), 429);
  } finally {
    await strict.close();
  }
});

test('TURN credentials are time limited and STUN is passed through', async () => {
  const turn = await boot({ STUN_URLS: 'stun:s.example:3478', TURN_URLS: 'turn:t.example:3478', TURN_SHARED_SECRET: 's'.repeat(32) });
  try {
    const device = await register(turn);
    const { iceServers } = (await call(turn, 'GET', '/v1/ice', undefined, device.token)).body;
    assert.deepEqual(iceServers[0], { urls: ['stun:s.example:3478'] });
    assert.ok(Number(iceServers[1].username.split(':')[0]) > Date.now() / 1000);
    assert.equal(Buffer.from(iceServers[1].credential, 'base64').length, 20);
    assert.ok(!JSON.stringify(iceServers).includes('ssss'));
  } finally {
    await turn.close();
  }
});

test('release metadata is normalized, cached and limited to this repository', async () => {
  let calls = 0;
  const asset = (url: string) => ({ name: 'a.apk', browser_download_url: url, size: 5, digest: `sha256:${'a'.repeat(64)}`, state: 'uploaded' });
  const fake = (async () => {
    calls++;
    return Response.json([
      { tag_name: 'v1', name: '', published_at: '2026-01-01', html_url: 'https://github.com/Solus23/OG_SHARE/releases/v1', assets: [asset('https://github.com/Solus23/OG_SHARE/releases/download/v1/a.apk'), asset('https://evil.example/a.apk')] },
      { tag_name: 'v2', draft: true, assets: [] },
    ]);
  }) as unknown as typeof fetch;
  const s = await boot({}, fake);
  try {
    // The test's own requests use the global fetch; only the GitHub call is stubbed.
    const [one] = await Promise.all([call(s, 'GET', '/v1/releases'), call(s, 'GET', '/v1/releases')]);
    assert.equal(one.body.releases.length, 1);
    assert.deepEqual(one.body.releases[0].assets.map((a: any) => a.sha256), ['a'.repeat(64)]);
    assert.equal(calls, 1);
  } finally {
    await s.close();
  }
});
