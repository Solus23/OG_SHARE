/**
 * Real server plus the website's client, driven by JSON lines on stdin. The Android JVM test
 * (OnlineInteropTest) runs this script to prove that both implementations speak the same protocol.
 */
import { createHash, randomBytes } from 'node:crypto';
import { createInterface } from 'node:readline';
import { boot } from './helpers.ts';
import { buildInvite, OnlineClient, parseInvite } from '../../web/online/client.js';

const server = await boot();
const say = (event: string, data: object = {}) => console.log(JSON.stringify({ event, ...data }));
const sha256 = (bytes: Buffer) => createHash('sha256').update(bytes).digest('hex');
const values = new Map<string, unknown>();

const client: any = await OnlineClient.create({
  baseUrl: server.http,
  device: { displayName: 'Website', platform: 'web' },
  options: {},
  platform: {
    WebSocket,
    store: { get: async (k: string) => values.get(k), set: async (k: string, v: unknown) => { values.set(k, v); } },
    prepare: async () => async (file: any) => {
      const buffer = Buffer.alloc(file.size);
      return {
        write: async (offset: number, bytes: Uint8Array) => { buffer.set(bytes, offset); },
        close: async () => { say('received', { name: file.name, size: file.size, sha256: sha256(buffer) }); return null; },
        abort: async () => {},
      };
    },
  },
});

let session: any;
let peer: any;
let dropAt = Infinity;

function watch(next: any) {
  session = next;
  const found = (p: any) => {
    peer = p;
    if (p.link.state === 'connected') say('linked', { sas: p.link.sas, verified: p.verified, path: p.link.path });
  };
  for (const p of session.peers.values()) found(p);
  session.on('peer', found);
  session.on('transfer', ({ transfer }: any) => { if (transfer.direction === 'receive') peer.transfers.accept(transfer); });
  session.on('progress', ({ transfer }: any) => {
    if (transfer.done < dropAt) return;
    dropAt = Infinity;
    peer.link.lost(new Error('Test: connection cut'));
    say('dropped', { done: transfer.done });
  });
  session.on('transferChange', ({ transfer }: any) => { if (transfer.finished) say('finished', { status: transfer.status, done: transfer.done, error: String(transfer.error ?? '') }); });
  session.on('joinRequest', (p: any) => session.approve(p.deviceId, true));
  session.on('closed', (reason: string) => say('closed', { reason }));
}

const makeFiles = (list: any[]) => list.map(({ name, size }) => {
  const bytes = randomBytes(size);
  return { file: new File([bytes as any], name), sha256: sha256(bytes) };
});

const commands: Record<string, (c: any) => unknown> = {
  async create({ kind }) {
    watch(await client.createSession({ kind, approvalRequired: true }));
    const { token, secret, numericCode } = session.invite;
    say('created', { link: buildInvite('https://site.example/connect', { sessionId: session.id, token, secret }), code: numericCode });
  },
  async join({ link, code }) { watch(await client.join(link ? parseInvite(link) : { code })); },
  confirm() { session.confirm(peer); },
  send({ files }) {
    const made = makeFiles(files);
    say('sending', { files: made.map((m) => ({ name: m.file.name, sha256: m.sha256 })) });
    peer.transfers.send(made.map((m) => m.file));
  },
  cut() { peer.link.lost(new Error('Test: connection cut')); },
  /** What a reloaded page does to its files. */
  reload() {
    peer.transfers.transfers.clear();
    peer.link.lost(new Error('Test: page reloaded'));
  },
  dropAt({ bytes }) { dropAt = bytes; },
  share({ files }) { peer.transfers.share(makeFiles(files).map((m) => m.file), 60); say('shared'); },
  async leave() { await session.leave(); },
};

createInterface({ input: process.stdin })
  .on('line', async (line) => {
    const command = JSON.parse(line);
    try {
      await commands[command.cmd]!(command);
    } catch (error) {
      say('error', { cmd: command.cmd, message: (error as Error).message });
    }
  })
  .on('close', () => process.exit(0));

await client.connect();
say('ready', { url: server.ws });
