import { createHash } from 'node:crypto';
import { mkdirSync, readFileSync } from 'node:fs';
import { chromium, firefox, webkit, type Browser, type Page } from 'playwright-core';
import { boot, type Booted } from '../helpers.ts';

/** BROWSER=firefox or webkit runs the same tests in those engines (npx playwright-core install <name>). */
export const engine = (process.env.BROWSER ?? 'chromium') as 'chromium' | 'firefox' | 'webkit';
export const NO_RTC = 'delete window.RTCPeerConnection;';
const SHOTS = process.env.SCREENSHOT_DIR;
let server: Booted;
let browser: Browser;
/** Script, security policy and console errors of every page. */
export const problems: string[] = [];

/** `github` answers the release lookup of the download page, so no test depends on the real GitHub. */
export async function start(github = (async () => Response.json([])) as unknown as typeof fetch): Promise<Booted> {
  server = await boot({ STATIC_DIR: new URL('../../../web', import.meta.url).pathname }, github);
  browser = engine === 'chromium' ? await chromium.launch({
    executablePath: process.env.CHROMIUM_PATH,
    channel: process.env.CHROMIUM_PATH ? undefined : 'chrome',
    args: ['--no-sandbox', '--disable-features=WebRtcHideLocalIpsWithMdns'],
  }) : await { firefox, webkit }[engine].launch();
  if (SHOTS) mkdirSync(SHOTS, { recursive: true });
  return server;
}

export async function stop() {
  await browser?.close();
  await server.close();
}

export async function open(url = `${server.http}/connect`, setup?: string): Promise<Page> {
  const context = await browser.newContext({ acceptDownloads: true });
  context.setDefaultTimeout(20_000);
  if (setup) await context.addInitScript(setup);
  const page = await context.newPage();
  page.on('pageerror', (error) => problems.push(String(error)));
  page.on('console', (message) => { if (message.type() === 'error') problems.push(message.text()); });
  await page.goto(url);
  return page;
}

export const close = (...pages: Page[]) => Promise.all(pages.map((page) => page.context().close()));
export const shot = (page: Page, name: string) => (SHOTS ? page.screenshot({ path: `${SHOTS}/${name}.png`, fullPage: true }) : null);
export const digest = (data: Buffer) => createHash('sha256').update(data).digest('hex');

export async function send(from: Page, files: { name: string; mimeType: string; buffer: Buffer }[] | string[]) {
  const [chooser] = await Promise.all([from.waitForEvent('filechooser'), from.click('.send-files')]);
  await chooser.setFiles(files as string[]);
}

export async function invite(host: Page): Promise<string> {
  await host.click('#create-pair:enabled');
  return (await host.getAttribute('#copy-link', 'data-link'))!;
}

export const connected = (...pages: Page[]) => Promise.all(pages.map((page) => page.getByText(/^Connected (directly|through encrypted relay)$/).first().waitFor()));

/** Two pages in one session, connected through an invitation link. */
export async function pairUp(setup?: string): Promise<[Page, Page]> {
  const host = await open(undefined, setup);
  const guest = await open(await invite(host), setup);
  await host.getByRole('button', { name: 'Let in' }).click();
  await connected(host, guest);
  return [host, guest];
}

export async function save(page: Page, index = 0): Promise<Buffer> {
  const button = page.getByRole('button', { name: 'Save', exact: true }).nth(index);
  const [download] = await Promise.all([page.waitForEvent('download'), button.click({ timeout: 60_000 })]);
  return readFileSync((await download.path())!);
}

export async function receive(guest: Page) {
  await guest.getByRole('button', { name: 'Accept' }).click();
  return save(guest);
}
