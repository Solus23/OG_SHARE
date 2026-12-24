import { loadConfig } from './config.ts';
import { jsonLogger } from './logger.ts';
import { startServer } from './server.ts';

try {
  const server = await startServer(loadConfig());
  let stopping = false;
  for (const signal of ['SIGTERM', 'SIGINT'] as const) {
    process.on(signal, () => {
      if (stopping) return;
      stopping = true;
      void server.close().then(() => process.exit(0));
    });
  }
} catch (error) {
  jsonLogger('error', 'server.start_failed', { error: error instanceof Error ? error.message : String(error) });
  process.exit(1);
}
