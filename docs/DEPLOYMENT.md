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

Do these in order. The token comes last, because a new token expires within days.

1. **Cloudflare account.** Create a free account at [cloudflare.com](https://dash.cloudflare.com/sign-up) and stay on the Free plan. Open **Workers & Pages** once, so that the account gets its `workers.dev` address, and copy the **Account ID** shown there.
2. **Code on `main`.** Production deploys from `main` only.
3. **GitHub environment.** Open **Settings > Environments > New environment** and name it `production`. Under **Deployment branches and tags**, choose **Selected branches and tags** and allow only `main`.
4. **Account ID.** In that environment, under **Environment variables**, add `CLOUDFLARE_ACCOUNT_ID`. It is not a password, so it must be a variable, not a secret. The workflow stops without it. With it, the token needs no permission to look up accounts.
5. **Token.** Create the first token as described below. In the same environment, under **Environment secrets**, add it as `CLOUDFLARE_API_TOKEN`.
6. **Deploy.** Run **Actions > OG Share Deploy Online Services** with `production`. It runs all tests, deploys, and then two temporary devices sign in, pair and send 5 MB through the live relay. The run's summary shows the addresses.
7. **App.** Add the repository variable `OG_ONLINE_SERVER_URL` with the `wss://` address from the summary, under **Settings > Secrets and variables > Actions > Variables**. The next app build then contains it. Without it, Online Mode stays off until the user enters an address.
8. **Smaller token.** Replace the first token as described below.

### Token permissions

Do not use the **Edit Cloudflare Workers** template. It gives access to storage, Pages, zones and more that OG Share does not use.

| | First deploy | Every later deploy |
| --- | --- | --- |
| Permission | **Workers: Admin**, for all Workers | **Workers: Editor**, for the Worker `og-share` only, and **Workers: Metadata Read-Only**, for all Workers |
| Why | [Only Admin can create a Worker](https://developers.cloudflare.com/workers/authorization/workers/), and a role for one Worker needs a Worker that exists | Editor updates `og-share`. The second one is for reading the account's `workers.dev` address |
| Account | Only the account with OG Share | The same |
| Zone and User permissions | None | None |
| Expiration | 7 days | 90 days or less |
| IP filter | None: GitHub's addresses change | The same |

KV, R2, D1, Pages, Containers, Workers Routes, DNS, Account Settings, User Details and Memberships are not needed. The Durable Object, its database and the static files belong to the Worker.

To [create the token](https://developers.cloudflare.com/fundamentals/api/get-started/create-token/), open **API tokens** in the Cloudflare settings and select **Create token > Start from scratch > Start with an Account policy**. Choose the account and the permission, and set **Token expiration**.

- If the dashboard shows only the older permission **Workers Scripts: Edit**, use that one alone. Cloudflare lists it as equal to Editor, so it may be refused when the Worker is first created.
- The permissions come from Cloudflare's documentation and from the calls that `wrangler deploy` makes to a test server. They have not been tried on a real account. If the smaller token is refused, use **Workers: Editor** for all Workers.
- `staging` is a separate Worker, `og-share-staging`. It needs its own GitHub environment, variable and secret, and Admin again for its first deploy.

### Keeping the token safe

- Cloudflare shows the token once. Paste it straight into the GitHub environment secret. Never put it in a chat, an issue, a file in the repository, a screenshot or a variable: GitHub shows variables to people who can write to the repository and does not hide them in logs.
- Use an environment secret, not a repository secret. Only deployments from `main` can then read it. A workflow on any other branch could read a repository secret.
- In the workflow, only the steps **Find the workers.dev address** and **Deploy** receive it. Installing packages, tests, the build and the checks after the deploy do not. **Deploy** runs Cloudflare's `wrangler`, which only uploads what was built before.
- After a successful first deploy, create the smaller token, replace the secret, and delete the first token in Cloudflare.
- An expired token stops deployments, not the running server. To renew it, create a new token, replace the secret and delete the old one.
- If the token may have been seen by someone else, delete or roll it in Cloudflare at once. Then check **Workers & Pages > og-share > Deployments** for uploads you did not make.

From your own machine, `cd backend && npm ci && npx wrangler login && npm run deploy` works without this token, but `wrangler login` gives that machine wide access to the account. Run `npx wrangler logout` afterwards.

## 4. Development

Node 22.18 or newer.

| Command in `backend/` | What it does |
| --- | --- |
| `npm run dev` | Node server and website on <http://localhost:8787/connect> |
| `npm run dev:worker` | The same on Cloudflare's runtime. Restart it after changing `web/` |
| `npm run build` | Checks the Cloudflare settings and prepares the files to deploy. Needs no account |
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
