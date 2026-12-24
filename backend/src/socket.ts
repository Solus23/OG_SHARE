/** The part of a "ws" socket that the server uses. worker.ts provides the same on Cloudflare. */
export interface PeerSocket {
  readonly readyState: number;
  readonly bufferedAmount: number;
  readonly isPaused: boolean;
  send(data: string | Buffer, options?: { binary?: boolean; compress?: boolean }, done?: () => void): void;
  close(code?: number, reason?: string): void;
  terminate(): void;
  ping(): void;
  pause(): void;
  resume(): void;
  on(event: 'message', listener: (data: Buffer, isBinary: boolean) => void): unknown;
  on(event: 'close' | 'pong' | 'error', listener: () => void): unknown;
  once(event: 'message', listener: (data: Buffer, isBinary: boolean) => void): unknown;
  once(event: 'close', listener: () => void): unknown;
}
