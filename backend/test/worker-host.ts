import { execFileSync } from 'node:child_process';
import { build } from 'esbuild';
import { convertV4MiniflareOptions, Miniflare } from 'miniflare';
import { addresses } from './helpers.ts';

let script: Promise<string> | undefined;
const bundle = () => (script ??= build({
  entryPoints: [new URL('../src/worker.ts', import.meta.url).pathname],
  bundle: true, format: 'esm', target: 'es2024', external: ['node:*'], write: false,
}).then((result) => result.outputFiles[0]!.text));

/** Starts the Cloudflare build locally in workerd, with the same durable storage API as in production. */
export async function bootWorker(env: Record<string, string>, fetcher?: typeof fetch) {
  const { DATA_DIR, STATIC_DIR, ...settings } = env;
  const token = settings.METRICS_TOKEN ?? 't'.repeat(24);
  const root = new URL('..', import.meta.url).pathname;
  if (STATIC_DIR) execFileSync(process.execPath, ['site.mjs'], { cwd: root });
  const assets = { directory: `${root}.site`, routerConfig: { has_user_worker: true, static_routing: { user_worker: ['/v1/*', '/healthz', '/metrics'] } } };
  const host = new Miniflare({ ...convertV4MiniflareOptions({
    modules: true,
    script: await bundle(),
    compatibilityDate: '2026-12-01',
    compatibilityFlags: ['nodejs_compat'],
    host: '127.0.0.1',
    port: 0,
    bindings: { ...settings, METRICS_TOKEN: token },
    durableObjects: { SERVER: { className: 'OgShareServer', useSQLite: true } },
    ...(STATIC_DIR ? { assets } : {}),
    ...(fetcher ? { outboundService: (request: any) => fetcher(request.url, { headers: Object.fromEntries(request.headers) }) as any } : {}),
  } as any), ...(DATA_DIR ? { resourcePersistencePath: DATA_DIR } : {}) });
  const url = await host.ready;
  const at = addresses(`127.0.0.1:${url.port}`);
  return {
    ...at,
    async metric(name: string): Promise<number> {
      const text = await (await fetch(`${at.http}/metrics`, { headers: { Authorization: `Bearer ${token}` } })).text();
      return Number(text.split('\n').find((line) => line.startsWith(`ogshare_${name} `))?.split(' ')[1] ?? 0);
    },
    close: () => host.dispose(),
  };
}
