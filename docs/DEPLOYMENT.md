# Deploying the Online Services

> **Status**: nothing is deployed. The container and the server are tested in CI. The deploy workflow and the Fly.io settings have never been run against a real account.

## 1. Services

| Service | Needed for | Notes |
| --- | --- | --- |
| Container host with a persistent disk | Signaling, relay, API | Settings are provided for Fly.io. Any host that runs `backend/Dockerfile` behind HTTPS with WebSockets works |
| Vercel | Website and browser version | Static files only |
| STUN | Direct connections | Public Cloudflare and Google servers by default |
| TURN | Optional | Not needed: the built-in relay covers networks that block direct connections |

Run exactly **one** instance. Sessions live in memory and are saved to SQLite in `DATA_DIR`, so a restart briefly interrupts transfers, which then resume. More than one instance would need a shared session store.

## 2. Cost

Fly.io prices in US dollars, checked on 2026-12-23: [resource pricing](https://docs.fly.io/about/pricing), [Free plan](https://docs.fly.io/about/free-plan.md).

- **Server**: in Virginia, $2.19 a month for 256 MB (staging) and $3.69 for 512 MB (production). Asian regions cost more.
- **Disk**: $0.15 per GB a month.
- **Relayed traffic**: billed once, when it leaves the server. Per GB: $0.02 in North America and Europe, $0.04 in Singapore, $0.12 in India. Direct transfers cost nothing.
- **Free plan**: $5 of usage a month once a card is added. If a month goes over $5, all of that month's usage is billed.

The settings use Singapore (`sin`). Mumbai (`bom`) is closer to users in India, but its traffic costs three times as much.

`RELAY_DAILY_QUOTA_MB` limits the bill. At 50 GB a day in Singapore, relay traffic cannot exceed about $2 a day. Per-device limits alone cannot do this, because anyone can create new device identities.

## 3. Environments

| | Development | Staging | Production |
| --- | --- | --- | --- |
| Settings | `backend/.env.example` | `backend/deploy/fly.staging.toml` | `backend/deploy/fly.production.toml` |
| Addresses and secrets | Local `.env`, ignored by Git | GitHub environment `staging` | GitHub environment `production` |
| Relay limit per day | 100 GB | 5 GB | 50 GB |
| Deploys from | Your machine | Any branch | `main` only |

Staging and production refuse to start without HTTPS, allowed origins, STUN settings and a data directory.

**Development**: Node 22.18 or newer. `cd backend && npm ci && npm run dev`, then open <http://localhost:8787/connect>. The Android app accepts only `wss://` addresses, so test phones against staging.

## 4. First deployment

Repeat for `staging` and `production` with different names. `gh` needs admin rights on the repository.

1. Create the app and its disk:
   ```sh
   fly apps create <app>
   fly volumes create ogshare_data --app <app> --region sin --size 1
   fly ips allocate-v6 --app <app> && fly ips allocate-v4 --shared --app <app>
   fly secrets set --app <app> --stage METRICS_TOKEN="$(openssl rand -hex 24)"
   ```
   For your own domain, also run `fly certs add <api domain> --app <app>` and add the DNS records it prints.
2. Create an empty Vercel project. Do not connect it to Git: the committed files contain no server address, so an automatic deployment would switch the online page off.
3. Create the GitHub environment under **Settings > Environments** and fill it in. Add required reviewers to `production`.

   | Kind | Name | Example |
   | --- | --- | --- |
   | Variable | `FLY_APP` | `ogshare-staging` |
   | Variable | `PUBLIC_URL` | `https://ogshare-staging.fly.dev`, no trailing slash |
   | Variable | `WEB_URL` | `https://ogshare-staging.vercel.app`, no trailing slash |
   | Variable | `VERCEL_ORG_ID`, `VERCEL_PROJECT_ID` | From the Vercel project settings |
   | Secret | `FLY_API_TOKEN` | `fly tokens create deploy --app <app>` |
   | Secret | `VERCEL_TOKEN` | A Vercel access token |

4. Merge this branch to `main`: GitHub shows the workflow only once it is on the default branch. Then run **Actions > OG Share Deploy Online Services**.

The workflow runs all backend and browser tests, deploys, waits for `/healthz`, and then two temporary devices pair and send 5 MB through the live relay. It then deploys the website and checks its security policy.

5. To build the address into the app, set the repository variable `OG_ONLINE_SERVER_URL` to `wss://<api domain>`. Without it, Online Mode stays off until the user enters an address.

## 5. Running it

- **Monitoring**: point an uptime check at `/healthz`. Scrape `/metrics` with `Authorization: Bearer <METRICS_TOKEN>`; watch `ogshare_relay_bytes_total`, `ogshare_relay_quota_exceeded_total` and `ogshare_rate_limited_total`. Logs are JSON; client addresses in them are hashed.
- **Check a server by hand**: `cd backend && node test/smoke.ts https://<api domain>`.
- **Roll back**: `fly releases --app <app> --image`, then `fly deploy --app <app> --config deploy/fly.<environment>.toml --image <earlier image>` from `backend/`, with the same `--env` values as in `deploy.yml`.
- **Backup**: the disk holds device keys (public), saved devices, history and sessions. Losing it signs everyone out and clears saved devices, but no files are lost.
