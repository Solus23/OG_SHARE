// Prepares ../web for Cloudflare in .site: the page and the API share one address, so no server address is needed.
import { cpSync, readFileSync, rmSync, writeFileSync } from 'node:fs';

const web = new URL('../web/', import.meta.url);
const out = new URL('.site/', import.meta.url);
const skip = ['README.md', 'configure.mjs', 'vercel.json'].map((name) => new URL(name, web).pathname);
rmSync(out, { recursive: true, force: true });
cpSync(web, out, { recursive: true, filter: (from) => !skip.includes(from) });
writeFileSync(new URL('config.json', out), '{"apiBase":""}\n');

const { headers } = JSON.parse(readFileSync(new URL('vercel.json', web), 'utf8'));
const lines = headers.find((h) => h.source === '/(.*)').headers.map(({ key, value }) => {
  // Older browsers do not count wss:// on the same address as 'self'.
  const host = process.env.PUBLIC_URL && new URL(process.env.PUBLIC_URL).host;
  return `  ${key}: ${key === 'Content-Security-Policy' && host ? value.replace("connect-src 'self'", `connect-src 'self' wss://${host}`) : value}`;
});
writeFileSync(new URL('_headers', out), `/*\n${lines.join('\n')}\n`);
