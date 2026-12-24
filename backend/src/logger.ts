import { createHmac, randomBytes } from 'node:crypto';

type Level = 'info' | 'warn' | 'error';
export type Logger = (level: Level, event: string, fields?: Record<string, unknown>) => void;

let salt: Buffer | undefined;

/** Client addresses are only ever logged as a hash salted per process, so logs cannot be joined to a person. */
export const hashIp = (ip: string): string => createHmac('sha256', (salt ??= randomBytes(16))).update(ip).digest('hex').slice(0, 12);

export const jsonLogger: Logger = (level, event, fields = {}) => {
  process.stdout.write(`${JSON.stringify({ time: new Date().toISOString(), level, event, ...fields })}\n`);
};

export const silentLogger: Logger = () => {};
