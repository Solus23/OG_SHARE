import assert from 'node:assert/strict';
import { createHash, randomBytes } from 'node:crypto';
import { mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { after, before, test } from 'node:test';
import { chromium, type Browser, type Page } from 'playwright-core';
import { boot, type Booted } from '../helpers.ts';

const APK = 'https://github.com/Solus23/OG_SHARE/releases/download/v9.8.7/og-share-android-debug.apk';
const EXE = APK.replace('og-share-android-debug.apk', 'og-share-windows-setup-1.0.0.exe');
const SHOTS = process.env.SCREENSHOT_DIR;
let server: Booted;
let browser: Browser;
const problems: string[] = [];

before(async () => {
  const release = {
    tag_name: 'v9.8.7', name: '', published_at: '2026-01-01', html_url: 'https://github.com/Solus23/OG_SHARE/releases/v9.8.7',
    assets: [APK, EXE].map((url) => ({ name: url.split('/').pop(), browser_download_url: url, size: 5, digest: `sha256:${'a'.repeat(64)}`, state: 'uploaded' })),
  };
  const github = (async () => Response.json([release])) as unknown as typeof fetch;
  server = await boot({ STATIC_DIR: new URL('../../../web', import.meta.url).pathname }, github);
  browser = await chromium.launch({
    executablePath: process.env.CHROMIUM_PATH,
    channel: process.env.CHROMIUM_PATH ? undefined : 'chrome',
    args: ['--no-sandbox', '--disable-features=WebRtcHideLocalIpsWithMdns'],
  });
  if (SHOTS) mkdirSync(SHOTS, { recursive: true });
});
after(async () => {
  await browser?.close();
  await server.close();
});

async function open(url = `${server.http}/connect`, setup?: string): Promise<Page> {
  const context = await browser.newContext({ acceptDownloads: true });
  if (setup) await context.addInitScript(setup);
  const page = await context.newPage();
  page.on('pageerror', (error) => problems.push(String(error)));
  page.on('console', (message) => { if (message.type() === 'error') problems.push(message.text()); });
  await page.goto(url);
  return page;
}

const shot = (page: Page, name: string) => (SHOTS ? page.screenshot({ path: `${SHOTS}/${name}.png`, fullPage: true }) : null);

async function send(from: Page, files: { name: string; mimeType: string; buffer: Buffer }[]) {
  const [chooser] = await Promise.all([from.waitForEvent('filechooser'), from.click('.send-files')]);
  await chooser.setFiles(files);
}

async function invite(host: Page): Promise<string> {
  await host.click('#create-pair:enabled');
  return (await host.getAttribute('#copy-link', 'data-link'))!;
}

async function receive(guest: Page) {
  await guest.getByRole('button', { name: 'Accept' }).click();
  const [download] = await Promise.all([guest.waitForEvent('download'), guest.getByRole('button', { name: 'Save', exact: true }).click({ timeout: 60_000 })]);
  return readFileSync((await download.path())!);
}

const digest = (data: Buffer) => createHash('sha256').update(data).digest('hex');

test('two browsers share a file directly through an invitation link', async () => {
  const host = await open();
  await shot(host, 'home');
  const link = await invite(host);
  await shot(host, 'invite');
  const guest = await open(link);
  await guest.getByText('Waiting for the other device').waitFor();
  await shot(host, 'request');
  await host.getByRole('button', { name: 'Let in' }).click();
  await Promise.all([host, guest].map((p) => p.getByText('Connected directly').waitFor()));
  assert.ok(!guest.url().includes('#'), 'the secret leaves the address bar');
  const data = randomBytes(20 * 1024 * 1024 + 7);
  await send(host, [{ name: 'holiday.mov', mimeType: 'video/quicktime', buffer: data }]);
  await guest.getByText('holiday.mov').waitFor();
  await shot(guest, 'offer');
  assert.equal(digest(await receive(guest)), digest(data));
  await host.getByText('Sent and verified').waitFor();
  await shot(host, 'sent');
  assert.equal(await server.metric('relay_bytes_total'), 0);
  await Promise.all([host.context().close(), guest.context().close()]);
});

test('without WebRTC a typed code works over the relay after comparing codes', async () => {
  const noRtc = 'delete window.RTCPeerConnection;';
  const [host, guest] = await Promise.all([open(undefined, noRtc), open(undefined, noRtc)]);
  await invite(host);
  await guest.fill('#join-code', (await host.textContent('#invite-code'))!);
  await guest.getByRole('button', { name: 'Join', exact: true }).click();
  await host.getByRole('button', { name: 'Let in' }).click();
  await Promise.all([host, guest].map((p) => p.getByText('Connected through encrypted relay').waitFor()));
  const codes = await Promise.all([host, guest].map((p) => p.textContent('.verify .big-code')));
  assert.equal(codes[0], codes[1]);
  assert.equal(await host.locator('.send-files').count(), 0, 'nothing can be sent before verification');
  await shot(host, 'verify');
  for (const page of [host, guest]) await page.getByRole('button', { name: 'Codes match' }).click();
  const data = randomBytes(5 * 1024 * 1024);
  await send(guest, [{ name: 'notes.pdf', mimeType: 'application/pdf', buffer: data }]);
  assert.equal(digest(await receive(host)), digest(data));
  await host.getByRole('button', { name: 'End session' }).click();
  await guest.getByText('The host ended the session').waitFor();
  await Promise.all([host.context().close(), guest.context().close()]);
});

test('the page fits a phone and the download centre still works', async () => {
  const page = await open();
  await page.setViewportSize({ width: 360, height: 740 });
  await invite(page);
  const overflow = await page.evaluate('document.documentElement.scrollWidth - document.documentElement.clientWidth');
  await shot(page, 'phone');
  assert.equal(overflow, 0);
  await page.goto(server.http);
  await page.locator('#editions-grid article').first().waitFor();
  assert.equal(await page.locator('#editions-grid article').count(), 8);
  await page.getByText('SERVER ONLINE').first().waitFor();
  for (const href of [APK, EXE]) assert.equal(await page.locator(`#editions-grid a[href="${href}"]`).count(), 1);
  await shot(page, 'download');
  await page.locator('#editions-grid').getByRole('link', { name: 'Open Web Receiver' }).click();
  await page.locator('#create-pair:enabled').waitFor();
  await page.context().close();
});

test('no page reported a script or security policy error', () => {
  assert.deepEqual(problems, []);
});

test('measured throughput', { skip: !process.env.BENCH }, async () => {
  const results: Record<string, string> = {};
  for (const [name, setup] of [['direct', undefined], ['relay', 'delete window.RTCPeerConnection;']] as const) {
    const host = await open(undefined, setup);
    const guest = await open(await invite(host), setup);
    await host.getByRole('button', { name: 'Let in' }).click();
    await host.getByText(/^Connected (directly|through)/).waitFor();
    writeFileSync('/tmp/bench.bin', Buffer.alloc(100 * 1024 * 1024, 7));
    const [chooser] = await Promise.all([host.waitForEvent('filechooser'), host.click('.send-files')]);
    await chooser.setFiles('/tmp/bench.bin');
    await guest.getByRole('button', { name: 'Accept' }).click();
    await host.getByText('Sent and verified').waitFor({ timeout: 120_000 });
    results[name] = (await host.getByText('Sent and verified').textContent())!;
    await Promise.all([host.context().close(), guest.context().close()]);
  }
  console.log(results);
});
