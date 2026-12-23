# OG Share Download Centre (`/web`)

Static, platform-aware web portal for **unofficial, third-party, direct-install builds** of **OG Share (OSP v1.0.0)**.

## Distribution Model
- Served directly from GitHub Releases with SHA-256 checksums (no app stores required).
- Includes direct sideload instructions for Android (`.apk`), Windows (`.exe`), macOS (`.dmg`/`.zip`), Linux (`.AppImage`/`.deb`), and iPhone/iPad (unsigned `.ipa` via AltStore, SideStore, or Sideloadly).

## Hosting Boundary
- Deploy **Root Directory: `web`** on Vercel (zero build step required).
- Vercel hosts this static Download Centre **only** — never WebSocket signaling, STUN/TURN, or encrypted file relays (those remain reserved for dedicated external infrastructure in Arena.ai).

## Release Manifest Sync
- `releases.json` ships with `url: null` for every unpublished edition so zero fabricated links are displayed.
- When a tag matching `v*` is pushed, `.github/workflows/build-and-release.yml` builds real artifacts for all platforms, computes `SHA256SUMS.txt`, and publishes an updated `releases.json` to GitHub Releases.
- `app.js` enforces HTTPS and allows download links strictly from `github.com`, `api.github.com`, and `objects.githubusercontent.com`.
