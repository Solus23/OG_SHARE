import { createHmac } from 'node:crypto';
import type { Config } from './config.ts';

export interface IceServer {
  urls: string[];
  username?: string;
  credential?: string;
}

/**
 * ICE servers for one device. TURN credentials follow the time-limited "TURN REST API" scheme that coturn
 * implements as use-auth-secret, so the shared secret never leaves the backend.
 */
export function iceServers(config: Config, deviceId: string, nowMs = Date.now()): IceServer[] {
  const servers: IceServer[] = [];
  if (config.stunUrls.length > 0) servers.push({ urls: config.stunUrls });
  if (config.turnUrls.length > 0 && config.turnSecret) {
    const username = `${Math.floor(nowMs / 1000) + config.turnTtlSeconds}:${deviceId.slice(0, 16)}`;
    const credential = createHmac('sha1', config.turnSecret).update(username).digest('base64');
    servers.push({ urls: config.turnUrls, username, credential });
  }
  return servers;
}
