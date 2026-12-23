# OG Share for Linux

Native Electron desktop wrapper for the shared OSP v1.0.0 TLS 1.3 LAN engine and EdgeDrop Auto-Detect receiver (`../shared/`).

## Build & Package (Linux)
1. Copy `../shared` into `./shared` (automated by `.github/workflows/build-and-release.yml`).
2. `npm install`
3. `npm run dist` (produces `AppImage` and `.deb` packages in `dist/`).

## Run Without Packaging
Requires Node.js 20+:
- `./start-og-share.sh`
- Or: `npm run start:browser`

## Honest Notes
- Wayland/X11 system-wide edge overlay privileges vary by compositor; EdgeDrop uses the coordinated in-app Auto-Detect drag pad.
- Online relay features remain unconnected (reserved for Arena.ai).
