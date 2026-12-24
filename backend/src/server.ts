import { readFile } from 'node:fs/promises';
import http, { STATUS_CODES, type IncomingMessage, type ServerResponse } from 'node:http';
import type { AddressInfo } from 'node:net';
import path from 'node:path';
import { WebSocketServer } from 'ws';
import { createApp, MAX_MESSAGE } from './app.ts';
import type { Config } from './config.ts';
import { NodeDatabase } from './db-node.ts';
import { jsonLogger, type Logger } from './logger.ts';
import type { Metrics } from './metrics.ts';

const MIME: Record<string, string> = {
  '.html': 'text/html; charset=utf-8',
  '.js': 'text/javascript; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.svg': 'image/svg+xml',
};

export interface RunningServer {
  port: number;
  metrics: Metrics;
  sweep(): void;
  close(): Promise<void>;
}

/** Runs the service on Node: development, tests and self-hosting. */
export async function startServer(config: Config, options: { log?: Logger; fetcher?: typeof fetch } = {}): Promise<RunningServer> {
  const log = options.log ?? jsonLogger;
  const app = createApp(config, new NodeDatabase(config.dbPath), log, options.fetcher);
  app.metrics.gauge('process_resident_bytes', () => process.memoryUsage.rss());

  /** Only the configured number of proxies is trusted, so clients cannot spoof their address. */
  function clientIp(req: IncomingMessage): string {
    const direct = req.socket.remoteAddress ?? 'unknown';
    if (config.trustProxyHops === 0) return direct;
    const hops = String(req.headers['x-forwarded-for'] ?? '').split(',').map((s) => s.trim()).filter(Boolean);
    return hops.at(-config.trustProxyHops) ?? direct;
  }

  async function serveStatic(pathname: string, res: ServerResponse): Promise<boolean> {
    if (!config.staticDir) return false;
    if (pathname === '/config.json') { // The site and API share an origin here, so no address is needed.
      res.writeHead(200, { 'Content-Type': MIME['.json'], 'Cache-Control': 'no-cache' });
      res.end('{"apiBase":""}');
      return true;
    }
    const relative = pathname.endsWith('/') ? `${pathname}index.html` : pathname;
    const candidates = path.extname(relative) ? [relative] : [relative, `${relative}.html`];
    for (const candidate of candidates) {
      const file = path.join(config.staticDir, path.normalize(candidate));
      const type = MIME[path.extname(file)];
      if (!file.startsWith(config.staticDir + path.sep) || !type) continue;
      try {
        const content = await readFile(file);
        res.writeHead(200, { 'Content-Type': type, 'Cache-Control': 'no-cache', ...(await staticHeaders()) });
        res.end(content);
        return true;
      } catch {
        // Not found: try the next candidate.
      }
    }
    return false;
  }

  /** Serves the site with the same security headers it gets in production, so CSP mistakes show up early. */
  async function staticHeaders(): Promise<Record<string, string>> {
    const parsed = JSON.parse(await readFile(path.join(config.staticDir!, 'vercel.json'), 'utf8'));
    const all = (parsed.headers ?? []).find((h: { source: string }) => h.source === '/(.*)');
    return Object.fromEntries((all?.headers ?? []).map((h: { key: string; value: string }) => [h.key, h.value]));
  }

  async function respond(req: IncomingMessage, res: ServerResponse): Promise<void> {
    const url = new URL(req.url ?? '/', 'http://internal');
    const method = req.method ?? 'GET';
    const isApi = url.pathname === '/healthz' || url.pathname === '/metrics' || url.pathname.startsWith('/v1/');
    if (!isApi && method === 'GET' && (await serveStatic(url.pathname, res))) return;
    const response = await app.handle({
      method,
      url,
      host: req.headers.host ?? '',
      ip: clientIp(req),
      header: (name) => req.headers[name] as string | undefined,
      body: req,
    });
    res.writeHead(response.status, response.headers);
    res.end(response.body);
  }

  const server = http.createServer((req, res) => {
    respond(req, res).catch((error: unknown) => {
      log('error', 'http.internal_error', { error: String(error) });
      if (!res.headersSent) res.writeHead(500);
      res.end();
    });
  });
  server.requestTimeout = 15_000;
  server.headersTimeout = 10_000;

  const servers = {
    signal: new WebSocketServer({ noServer: true, maxPayload: MAX_MESSAGE.signal, perMessageDeflate: false }),
    relay: new WebSocketServer({ noServer: true, maxPayload: MAX_MESSAGE.relay, perMessageDeflate: false }),
  };
  server.on('upgrade', (req, socket, head) => {
    socket.on('error', () => socket.destroy());
    const { pathname } = new URL(req.url ?? '/', 'http://internal');
    const upgrade = app.upgrade(pathname, req.headers.origin, req.headers.host ?? '', clientIp(req));
    if ('refused' in upgrade) {
      socket.end(`HTTP/1.1 ${upgrade.refused} ${STATUS_CODES[upgrade.refused]}\r\nConnection: close\r\nContent-Length: 0\r\n\r\n`);
      return;
    }
    servers[upgrade.kind].handleUpgrade(req, socket, head, (ws) => upgrade.accept(ws));
  });

  await new Promise<void>((resolve, reject) => {
    server.once('error', reject);
    server.listen(config.port, config.host, resolve);
  });
  const { port } = server.address() as AddressInfo;
  log('info', 'server.started', { port, environment: config.env });

  return {
    port,
    metrics: app.metrics,
    sweep: app.sweep,
    async close() {
      app.drain();
      const clients = [...servers.signal.clients, ...servers.relay.clients];
      const socketsClosed = Promise.all(clients.map((ws) => new Promise<void>((resolve) => ws.once('close', () => resolve()))));
      for (const ws of clients) ws.close(1012, 'RESTARTING');
      const closed = new Promise<void>((resolve) => server.close(() => resolve()));
      setTimeout(() => {
        for (const ws of clients) ws.terminate();
        server.closeAllConnections();
      }, 2000).unref();
      server.closeIdleConnections();
      await Promise.all([closed, socketsClosed]); // Socket close handlers still write to the database.
      app.close();
      log('info', 'server.stopped');
    },
  };
}
