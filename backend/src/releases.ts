import type { Config } from './config.ts';
import type { Logger } from './logger.ts';

const CACHE_MS = 10 * 60_000;

export interface Release {
  version: string;
  name: string;
  publishedAt: string;
  prerelease: boolean;
  url: string;
  assets: { name: string; url: string; sizeBytes: number; sha256: string | null }[];
}

/** Published GitHub releases, cached so that visitors never consume the API allowance directly. */
export class Releases {
  private readonly config: Config;
  private readonly log: Logger;
  private readonly fetcher: typeof fetch;
  private cached: { at: number; releases: Release[] } | null = null;
  private pending: Promise<Release[]> | null = null;

  constructor(config: Config, log: Logger, fetcher: typeof fetch = (...request) => fetch(...request)) {
    this.config = config;
    this.log = log;
    this.fetcher = fetcher;
  }

  /** Returns null when GitHub has never answered; stale data is preferred over an error. */
  async list(): Promise<{ fetchedAtMs: number; releases: Release[] } | null> {
    if (!this.cached || Date.now() - this.cached.at > CACHE_MS) {
      this.pending ??= this.load().finally(() => { this.pending = null; });
      try {
        this.cached = { at: Date.now(), releases: await this.pending };
      } catch (error) {
        this.log('warn', 'releases.fetch_failed', { error: String(error) });
        if (this.cached) this.cached.at = Date.now() - CACHE_MS + 60_000;
      }
    }
    return this.cached && { fetchedAtMs: this.cached.at, releases: this.cached.releases };
  }

  private async load(): Promise<Release[]> {
    const response = await this.fetcher(`https://api.github.com/repos/${this.config.githubRepo}/releases?per_page=10`, {
      headers: {
        Accept: 'application/vnd.github+json',
        'User-Agent': 'og-share-backend',
        ...(this.config.githubToken ? { Authorization: `Bearer ${this.config.githubToken}` } : {}),
      },
      signal: AbortSignal.timeout(8000),
    });
    if (!response.ok) throw new Error(`GitHub answered ${response.status}`);
    const prefix = `https://github.com/${this.config.githubRepo}/releases/`;
    const raw = (await response.json()) as any[];
    return raw
      .filter((r) => !r.draft)
      .map((r) => ({
        version: String(r.tag_name),
        name: String(r.name || r.tag_name),
        publishedAt: String(r.published_at),
        prerelease: Boolean(r.prerelease),
        url: String(r.html_url),
        assets: (r.assets as any[])
          .filter((a) => a.state === 'uploaded' && String(a.browser_download_url).startsWith(prefix))
          .map((a) => ({
            name: String(a.name),
            url: String(a.browser_download_url),
            sizeBytes: Number(a.size),
            sha256: /^sha256:([0-9a-f]{64})$/.exec(String(a.digest ?? ''))?.[1] ?? null,
          })),
      }));
  }
}
