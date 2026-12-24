import assert from 'node:assert/strict';
import { randomBytes } from 'node:crypto';
import { mkdirSync, mkdtempSync, readFileSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';
import { after, before, test } from 'node:test';
import jsQR from 'jsqr';
import type { Download, Page, WebSocketRoute } from 'playwright-core';
import { until, type Booted } from '../helpers.ts';
import { close, connected, digest, engine, invite, NO_RTC, open, pairUp, problems, receive, save, send, shot, start, stop } from './pages.ts';

// Everything a person does on the online page, in a real browser.
let server: Booted;
before(async () => { server = await start(); });
after(stop);

const text = (name: string, content: string | Buffer) => ({ name, mimeType: 'text/plain', buffer: Buffer.from(content) });
const press = (page: Page, name: string) => page.getByRole('button', { name, exact: true }).first().click();
const see = (page: Page, what: string | RegExp) => page.getByText(what).first().waitFor();

/** Drops real files at a point of the page, as the operating system does. */
async function dropAt(page: Page, x: number, y: number, files: string[]) {
  const cdp = await page.context().newCDPSession(page);
  const data = { items: [], files, dragOperationsMask: 1 };
  for (const type of ['dragEnter', 'dragOver', 'drop'] as const) await cdp.send('Input.dispatchDragEvent', { type, x, y, data });
}

test('received files can still be saved after the other device leaves', async () => {
  const [host, guest] = await pairUp();
  const data = randomBytes(2_000_000);
  await send(host, [text('keep.txt', data)]);
  await press(guest, 'Accept');
  await see(host, /Sent and verified/);
  await press(host, 'End session');
  await see(guest, 'The host ended the session.');
  await shot(guest, 'received');
  assert.equal(digest(await save(guest)), digest(data));
  await close(host, guest);
});

test('many files with the same name all arrive intact', async () => {
  const [host, guest] = await pairUp();
  const files = [randomBytes(3_500_000), ...Array.from({ length: 12 }, (_, i) => randomBytes(100 + i))];
  await send(host, files.map((data) => text('index.html', data)));
  await press(guest, 'Accept');
  await see(host, /Sent and verified/);
  // Clicking 13 times within a second would hit the browser's own limit of 10 downloads, which "Save all" must avoid.
  const downloads: Download[] = [];
  guest.on('download', (download) => downloads.push(download));
  await press(guest, 'Save all');
  await until(() => downloads.length === files.length, 'all downloads');
  const saved = await Promise.all(downloads.map(async (download) => digest(readFileSync((await download.path())!))));
  assert.deepEqual(saved.sort(), files.map(digest).sort());
  await close(host, guest);
});

test('files and folders can be dropped, and a missed drop does not leave the page', { skip: engine !== 'chromium' }, async () => {
  const folder = mkdtempSync(path.join(tmpdir(), 'og-'));
  mkdirSync(path.join(folder, 'album', 'inner'), { recursive: true });
  writeFileSync(path.join(folder, 'one.txt'), 'one');
  writeFileSync(path.join(folder, 'album', 'two.txt'), 'two');
  writeFileSync(path.join(folder, 'album', 'inner', 'three.txt'), 'three');
  const [host, guest] = await pairUp();
  const prevented = host.evaluate(() => new Promise((resolve) => { addEventListener('drop', (event) => resolve(event.defaultPrevented)); }));
  await dropAt(host, 5, 5, [path.join(folder, 'one.txt')]);
  assert.equal(await prevented, true);
  const zone = (await host.locator('.drop').boundingBox())!;
  await dropAt(host, zone.x + zone.width / 2, zone.y + zone.height / 2, [path.join(folder, 'one.txt'), path.join(folder, 'album')]);
  await see(guest, '3 files');
  await press(guest, 'Accept');
  await see(guest, /Received and verified/);
  const saved = [];
  for (let i = 0; i < 3; i++) saved.push(String(await save(guest, i)));
  assert.deepEqual(saved.sort(), ['one', 'three', 'two']);
  await close(host, guest);
});

test('the QR code opens the invitation', async () => {
  const host = await open();
  const link = await invite(host);
  const before = problems.length;
  const picture = (await host.locator('svg.qr').screenshot()).toString('base64');
  if (engine === 'webkit') problems.length = before; // Playwright adds a <style> for WebKit screenshots, which the page's policy rightly refuses.
  const { data, width, height } = await host.evaluate(async (png) => {
    const image = new Image();
    image.src = `data:image/png;base64,${png}`;
    await image.decode();
    const canvas = Object.assign(document.createElement('canvas'), { width: image.width, height: image.height });
    const context = canvas.getContext('2d')!;
    context.drawImage(image, 0, 0);
    return { data: [...context.getImageData(0, 0, image.width, image.height).data], width: image.width, height: image.height };
  }, picture);
  const scanned = (jsQR as unknown as typeof jsQR.default)(Uint8ClampedArray.from(data), width, height)?.data;
  assert.equal(scanned, link);
  const guest = await open(scanned);
  await press(host, 'Let in');
  await connected(host, guest);
  assert.equal(await guest.getByText('Codes match').count(), 0, 'a scanned invitation needs no code comparison');
  await close(host, guest);
});

test('reloading either page returns to the session', async () => {
  const [host, guest] = await pairUp(NO_RTC);
  for (const page of [guest, host]) {
    await page.reload();
    await connected(host, guest);
  }
  const data = randomBytes(1_500_000);
  await send(guest, [text('after.txt', data)]);
  assert.equal(digest(await receive(host)), digest(data));
  await press(guest, 'Leave');
  await see(host, 'The other device left.');
  await guest.reload();
  await guest.locator('#create-pair:enabled').waitFor();
  await close(host, guest);
});

test('a second tab takes over, and reloading the first one brings the session back', async () => {
  const [host, guest] = await pairUp(NO_RTC);
  const second = await guest.context().newPage();
  await second.goto(`${server.http}/connect`);
  await second.locator('#create-pair:enabled').waitFor();
  await see(guest, /open in another tab/);
  await second.close();
  await guest.reload();
  await connected(host, guest);
  await send(host, [text('back.txt', 'back')]);
  assert.equal(String(await receive(guest)), 'back');
  await close(host, guest);
});

test('an open invitation survives a reload', async () => {
  const host = await open();
  const link = await invite(host);
  await host.reload();
  assert.equal(await host.getAttribute('#copy-link', 'data-link'), link);
  const guest = await open(link);
  await press(host, 'Let in');
  await connected(host, guest);
  await close(host, guest);
});

test('a dropped connection is shown and the transfer continues', async () => {
  const sockets: WebSocketRoute[] = [];
  const host = await open(undefined, NO_RTC);
  const link = await invite(host);
  const guest = await open(`${server.http}/`, NO_RTC);
  let slow = true;
  await guest.routeWebSocket(/\/v1\/relay/, (route) => {
    sockets.push(route);
    const upstream = route.connectToServer();
    upstream.onMessage(async (message) => { if (slow) await new Promise((r) => setTimeout(r, 400)); route.send(message); });
  });
  await guest.goto(link);
  await press(host, 'Let in');
  await connected(host, guest);
  const data = randomBytes(30_000_000);
  await send(host, [text('long.bin', data)]);
  await press(guest, 'Accept');
  await host.waitForFunction(() => Number(document.querySelector('progress')?.value) > 2_000_000);
  for (const socket of sockets.splice(0)) await socket.close();
  await see(host, /Connection lost at/);
  slow = false;
  await see(host, /Sent and verified/);
  assert.equal(digest(await save(guest)), digest(data));
  await close(host, guest);
});

test('transfers can be paused, resumed, cancelled and declined', async () => {
  const [host, guest] = await pairUp(NO_RTC);
  await host.evaluate(() => { const { slice } = Blob.prototype; Blob.prototype.slice = function (...args) { const part = slice.apply(this, args); const { arrayBuffer } = part; part.arrayBuffer = async () => { await new Promise((r) => setTimeout(r, 60)); return arrayBuffer.call(part); }; return part; }; });
  await send(host, [text('slow.bin', randomBytes(45_000_000))]);
  await press(guest, 'Accept');
  await press(guest, 'Pause');
  await see(host, /Paused by the other device/);
  await see(guest, /Paused by you/);
  assert.equal(await host.getByRole('button', { name: 'Resume' }).count(), 0);
  await press(guest, 'Resume');
  await see(host, /MB\/s/);
  await press(host, 'Cancel');
  await Promise.all([see(host, 'Cancelled'), see(guest, 'Cancelled')]);
  await send(host, [text('no.txt', 'no')]);
  await press(guest, 'Decline');
  await see(host, 'Declined by the other device');
  await close(host, guest);
});

test('several files can be saved at once, and into a folder', async () => {
  // The system folder dialog cannot be automated, so the browser's private folder stands in for the chosen one.
  const picker = 'window.showDirectoryPicker = async () => (await navigator.storage.getDirectory()).getDirectoryHandle("picked", { create: true });';
  const host = await open();
  const guest = await open(await invite(host), picker);
  await press(host, 'Let in');
  await connected(host, guest);
  await send(host, [text('a.txt', 'A'), text('b.txt', 'B')]);
  await press(guest, 'Accept');
  const names: string[] = [];
  guest.on('download', (download) => names.push(download.suggestedFilename()));
  await press(guest, 'Save all');
  await guest.waitForTimeout(1500);
  assert.deepEqual(names.sort(), ['a.txt', 'b.txt']);
  if (engine === 'webkit') return close(host, guest); // Safari has no folder picker, so the page does not offer it there.
  await send(host, [text('a.txt', 'one'), text('a.txt', 'two')]);
  await press(guest, 'Save to folder');
  await see(host, /Sent and verified, 6 B/);
  const stored = await guest.evaluate(async () => {
    const directory = await (await navigator.storage.getDirectory()).getDirectoryHandle('picked');
    const files: string[] = [];
    for await (const handle of (directory as any).values()) files.push(`${handle.name}=${await (await handle.getFile()).text()}`);
    return files.sort();
  });
  assert.deepEqual(stored.map((entry) => entry.split('=')[0]), ['a (1).txt', 'a.txt']);
  assert.deepEqual(stored.map((entry) => entry.split('=')[1]).sort(), ['one', 'two']);
  await close(host, guest);
});

test('wrong codes, damaged links and declined requests are explained', async () => {
  const page = await open();
  await page.locator('#create-pair:enabled').waitFor();
  await page.fill('#join-code', '00000000');
  await press(page, 'Join');
  await see(page, 'This invitation is wrong, expired or already used');
  await page.goto('about:blank');
  await page.goto(`${server.http}/connect#s=broken`);
  await see(page, /invitation link is incomplete/);
  assert.ok(!page.url().includes('#'));

  const host = await open();
  await invite(host);
  const code = (await host.textContent('#invite-code'))!;
  await page.fill('#join-code', code);
  await press(page, 'Join');
  await see(page, /Waiting for the other device/);
  await press(page, 'Cancel');
  await page.getByText(/Waiting for the other device/).waitFor({ state: 'hidden' });
  await page.fill('#join-code', code);
  await press(page, 'Join');
  await press(host, 'Decline');
  await see(page, 'The host declined this device');
  await close(page, host);
});

test('a room links three devices, and the host controls who may send', async () => {
  const host = await open();
  await host.click('#create-room:enabled');
  const link = (await host.getAttribute('#copy-link', 'data-link'))!;
  const guest = await open(link);
  await press(host, 'Let in');
  await connected(host, guest);
  const viewer = await open(link);
  await press(host, 'View only');
  await see(viewer, 'Room with 3 devices');
  await Promise.all([host, guest, viewer].map((p) => p.waitForFunction(() => [...document.querySelectorAll('.peer .badge')].filter((b) => b.textContent!.startsWith('Connected')).length === 2)));
  assert.equal(await viewer.locator('.send-files').count(), 0);
  assert.equal(await viewer.getByRole('button', { name: 'Let this device browse files' }).count(), 0);
  await shot(host, 'room');
  await press(host, 'Allow sending');
  await viewer.locator('.send-files').first().waitFor();
  const last = host.locator('.peer').last();
  await last.getByRole('button', { name: 'Remove' }).click();
  await see(viewer, 'The host removed this device.');
  await see(host, 'Room with 2 devices');
  await close(host, guest, viewer);
});

test('chosen files can be browsed and downloaded until sharing stops', async () => {
  const [host, guest] = await pairUp();
  const [chooser] = await Promise.all([host.waitForEvent('filechooser'), press(host, 'Let this device browse files')]);
  await chooser.setFiles([text('shared.txt', 'shared content')]);
  await see(host, 'Stop sharing 1 file');
  await press(guest, 'See shared files');
  await press(guest, 'Download');
  assert.equal(String(await save(guest)), 'shared content');
  await press(host, 'Stop sharing 1 file');
  await press(guest, 'See shared files');
  await see(guest, 'The other device is not sharing files right now');
  await close(host, guest);
});

test('saved devices, direct invitations, settings and history work', async () => {
  const host = await open();
  await host.click('summary');
  await host.fill('#device-name', 'Studio');
  await host.check('#keep-history');
  await press(host, 'Save settings');
  const guest = await open(await invite(host));
  await press(host, 'Let in');
  await connected(host, guest);
  await see(guest, 'Studio');
  for (const page of [host, guest]) { await press(page, 'Save device'); await see(page, /is saved/); }
  await send(host, [text('private-name.txt', 'x')]);
  await press(guest, 'Accept');
  await see(host, /Sent and verified/);
  await press(host, 'End session');
  await host.getByRole('button', { name: 'Invite', exact: true }).click();
  await see(guest, /Studio invites you to connect/);
  await guest.locator('#notice').getByRole('button', { name: 'Join' }).click();
  await connected(host, guest);
  assert.equal(await guest.getByText('Codes match').count(), 0);
  await press(guest, 'Leave');
  await see(host, 'The other device left.');
  await host.click('summary');
  await see(host, /sent 1 B, completed/);
  await press(host, 'Forget');
  await host.locator('#contacts').waitFor({ state: 'hidden' });
  await close(host, guest);
});

test('no page reported a script or security policy error', () => {
  assert.deepEqual(problems, []);
});
