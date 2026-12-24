# OG Share Website (`/web`)

Static site with no build step: the download page (`index.html`) and the browser version of OG Share (`connect.html`, `online/`). It offers **unofficial, third-party, direct-install builds** of **OG Share (OSP v1.0.0)**.

## Distribution Model
- Served directly from GitHub Releases with SHA-256 checksums (no app stores required).
- Includes direct sideload instructions for Android (`.apk`), Windows (`.exe`), macOS (`.dmg`/`.zip`), Linux (`.AppImage`/`.deb`), and iPhone/iPad (unsigned `.ipa` via AltStore, SideStore, or Sideloadly).

## Hosting
- The free Cloudflare deployment serves these files and the online server from one address ([DEPLOYMENT.md](../docs/DEPLOYMENT.md)). On Vercel only these static files can run; the online server in `backend/` cannot.
- The committed `config.json` has no server address, so the online page says it is not available. `node configure.mjs https://<online server>` sets the address and allows it in the Content Security Policy. The Cloudflare deployment needs neither step: `backend/site.mjs` prepares its copy.
- During development `npm run dev` in `backend/` serves this folder.

## Releases
- `releases.json` ships with `url: null` for every unpublished edition, so no invented links appear.
- With a server configured, `app.js` reads its GitHub release feed and links the newest Android, Windows, macOS, Linux and iOS builds.
- When a tag matching `v*` is pushed, `.github/workflows/build-and-release.yml` builds the artifacts, computes `SHA256SUMS.txt` and publishes an updated `releases.json` to GitHub Releases.
- Download links must use HTTPS and point to `github.com`, `api.github.com` or `objects.githubusercontent.com`.

## Rules for `online/`
- No dependencies apart from `vendor/qrcode.js` (MIT).
- `online/` is the reference for the Android client. Keep `docs/ONLINE_PROTOCOL.md` and `core/online/` in step with it.
