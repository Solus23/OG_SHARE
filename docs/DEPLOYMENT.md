# Deploying the Online Services for Free

> **Status**: nothing is deployed. The Cloudflare build passes the full test suite in Cloudflare's runtime (`workerd`) on a test machine. It has never run on a real Cloudflare account.

## 1. What runs where

One Cloudflare Worker on the **Workers Free plan** holds everything at one address, `https://og-share.<your name>.workers.dev`:

| Part | How | Files |
| --- | --- | --- |
| Website and browser version | Static files | `web/`, prepared by `backend/site.mjs` |
| API, signaling and encrypted relay | One Durable Object with its own SQLite database | `backend/src/worker.ts` |
| Direct connections | Public STUN servers from Cloudflare and Google | |

No domain, paid server, TURN server or Vercel project is needed.

## 2. Free limits

The Free plan does not bill for extra use. When a daily limit is reached, online features fail until 00:00 UTC (05:30 in India). Offline sharing is not affected. Limits checked on 2026-12-24: [Workers](https://developers.cloudflare.com/workers/platform/pricing/), [Durable Objects](https://developers.cloudflare.com/durable-objects/platform/pricing/).

| Free limit per day | What it means here |
| --- | --- |
| 13,000 GB-s of running time | Enough: one server running all day uses about 11,060. Do not leave a busy staging copy running next to production |
| 100,000 requests to the server | API calls and connections count as 1, WebSocket messages as 1/20. A device that stays online all day uses about 220 |
| 100,000 database rows written | A few rows for each sign-in, session or saved device |
| Static files | Unlimited |

The server's own limits are in `backend/wrangler.jsonc`:

- **Relay**: 5 GB a day in total, 2 GB per session, 6 pairs of devices at once. More pairs get "relay is at capacity". Direct transfers do not count.
- **Memory**: the server has 128 MB. This is why the number of relay pairs is low. How it behaves with many slow receivers has not been measured on Cloudflare.

## 3. Set it up

1. Create a free account at [cloudflare.com](https://dash.cloudflare.com/sign-up). Open **Workers & Pages** once, so that the account gets its `workers.dev` address. Stay on the Free plan.
2. Under **My Profile > API Tokens**, create a token from the template **Edit Cloudflare Workers**.
3. In GitHub, open **Settings > Secrets and variables > Actions** and add the secret `CLOUDFLARE_API_TOKEN`. If the token can reach more than one account, also add the variable `CLOUDFLARE_ACCOUNT_ID`.
4. Merge this branch to `main`: GitHub shows the workflow only once it is on the default branch.
5. Run **Actions > OG Share Deploy Online Services** with `production`. It runs all tests, deploys, and then two temporary devices sign in, pair and send 5 MB through the live relay. The run's summary shows the addresses.
6. Add the repository variable `OG_ONLINE_SERVER_URL` with the `wss://` address from the summary. The next app build then contains it. Without it, Online Mode stays off until the user enters an address.

From your own machine: `cd backend && npm ci && npx wrangler login && npm run deploy`.

## 4. Development

Node 22.18 or newer.

| Command in `backend/` | What it does |
| --- | --- |
| `npm run dev` | Node server and website on <http://localhost:8787/connect> |
| `npm run dev:worker` | The same on Cloudflare's runtime |
| `npm test`, `npm run test:e2e` | Tests on Node |
| `npm run test:worker`, `npm run test:worker:e2e` | The same tests on Cloudflare's runtime |

The Android app accepts only `wss://` addresses, so test phones against a deployed server.

## 5. Running it

- **Check a server by hand**: `node test/smoke.ts https://<address>`.
- **Monitoring**: `/healthz` is public. Usage is under **Workers & Pages > og-share** in the dashboard. For `/metrics`, set a token of at least 24 characters with `npx wrangler secret put METRICS_TOKEN`. Logs contain no plain client addresses.
- **Updating** disconnects everyone for a moment. Apps reconnect and transfers continue.
- **Roll back**: `npx wrangler rollback`.
- **Data**: public device keys, saved devices, opt-in history and sessions. Losing it signs everyone out and clears saved devices, but no files are lost.
- **Location**: `LOCATION` in `wrangler.jsonc` is `apac`. It is read only when the server is first created.

## 6. Hosting it yourself

`backend/Dockerfile` runs the same service on any machine behind HTTPS. It needs exactly one instance and a persistent disk at `/data`. Settings are described in `backend/.env.example`. To host the website elsewhere, run `node web/configure.mjs https://<server>` on a copy of `web/` and add its address to `ALLOWED_ORIGINS`.
