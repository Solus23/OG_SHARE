// Points a copy of this site at an online server: node configure.mjs https://api.example.org
// The deploy workflow runs this, so the committed files never contain an environment's address.
import { readFileSync, writeFileSync } from 'node:fs';

const api = URL.parse(process.argv[2] ?? '');
if (!api || api.protocol !== 'https:' || api.pathname !== '/' || api.search || api.hash || api.username) {
  console.error('Usage: node configure.mjs https://<online server>');
  process.exit(1);
}
const file = (name) => new URL(name, import.meta.url);
writeFileSync(file('config.json'), `${JSON.stringify({ apiBase: api.origin }, null, 2)}\n`);

const vercel = JSON.parse(readFileSync(file('vercel.json'), 'utf8'));
const policy = vercel.headers.flatMap((h) => h.headers).find((h) => h.key === 'Content-Security-Policy');
policy.value = policy.value.replace(/connect-src [^;]*/, `connect-src 'self' ${api.origin} wss://${api.host}`);
writeFileSync(file('vercel.json'), `${JSON.stringify(vercel, null, 2)}\n`);
console.log(`Configured for ${api.origin}`);
