import { execFileSync } from 'node:child_process';
import { build } from 'esbuild';
import { convertV4MiniflareOptions, Miniflare } from 'miniflare';
import type { LimitName } from '../src/ratelimit.ts';
import type { sendWhileClockJumps } from './clock-jump.ts';
import { addresses } from './helpers.ts';

const compile = async (entry: object) => (await build({
  ...entry, bundle: true, format: 'esm', target: 'es2024', external: ['node:*'], write: false,
})).outputFiles![0]!.text;
let script: Promise<string> | undefined;
const bundle = () => (script ??= compile({ entryPoints: [new URL('../src/worker.ts', import.meta.url).pathname] }));
const RUNTIME = { modules: true, compatibilityDate: '2026-12-01', compatibilityFlags: ['nodejs_compat'], host: '127.0.0.1', port: 0 };

/** Starts the Cloudflare build locally in workerd, with the same durable storage API as in production. */
export async function bootWorker(env: Record<string, string>, fetcher?: typeof fetch) {
  const { DATA_DIR, STATIC_DIR, ...settings } = env;
  const token = settings.METRICS_TOKEN ?? 't'.repeat(24);
  const root = new URL('..', import.meta.url).pathname;
  if (STATIC_DIR) execFileSync(process.execPath, ['site.mjs'], { cwd: root });
  const assets = { directory: `${root}.site`, routerConfig: { has_user_worker: true, static_routing: { user_worker: ['/v1/*', '/healthz', '/metrics'] } } };
  const host = new Miniflare({ ...convertV4MiniflareOptions({
    ...RUNTIME,
    script: await bundle(),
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

/** Runs a scenario inside workerd, whose clocks and timers differ from Node's. */
async function runInWorkerd(contents: string, args: unknown): Promise<unknown> {
  const host = new Miniflare(convertV4MiniflareOptions({ ...RUNTIME, script: await compile({ stdin: { contents, resolveDir: import.meta.dirname } }) } as any));
  try {
    const response = await fetch(await host.ready, { method: 'POST', body: JSON.stringify(args) });
    return await response.json();
  } finally {
    await host.dispose();
  }
}

/** Runs clock-jump.ts inside workerd, whose clocks and timers differ from Node's. */
export async function sendWhileClockJumpsInWorkerd(...args: Parameters<typeof sendWhileClockJumps>): ReturnType<typeof sendWhileClockJumps> {
  const contents = `import { sendWhileClockJumps } from './clock-jump.ts';
    export default { fetch: async (request) => Response.json(await sendWhileClockJumps(...(await request.json()))) };`;
  return runInWorkerd(contents, args) as ReturnType<typeof sendWhileClockJumps>;
}

export type LimiterScenario = 'forward' | 'backward' | 'newAddress' | 'refill';

/** Runs one limiter-clock-jump.ts scenario inside workerd. Returns the attempts the limiter allowed, or seconds. */
export async function limiterScenarioInWorkerd(scenario: LimiterScenario, name: LimitName, attempts: number, jumpMs: number): Promise<number> {
  const contents = `import { attemptsAfterForwardJump, attemptsAfterBackwardJump, attemptsOfNewAddressAfterBackwardJump, secondsUntilRefill } from './limiter-clock-jump.ts';
    export default { fetch: async (request) => {
      const [scenario, name, attempts, jumpMs] = await request.json();
      const run = {
        forward: () => attemptsAfterForwardJump(name, attempts, jumpMs),
        backward: () => attemptsAfterBackwardJump(name, attempts, jumpMs),
        newAddress: () => attemptsOfNewAddressAfterBackwardJump(name, jumpMs),
        refill: () => secondsUntilRefill(name, attempts),
      }[scenario];
      return Response.json(await run());
    } };`;
  return runInWorkerd(contents, [scenario, name, attempts, jumpMs]) as Promise<number>;
}
