# OG Share for Windows (Unofficial Direct Install)

Native Electron desktop wrapper for the shared OSP v1.0.0 TLS 1.3 LAN engine and EdgeDrop Auto-Detect receiver (`../shared/`).

## Build & Package (Windows)
1. Copy `../shared` into `./shared` (automated by `.github/workflows/build-and-release.yml`).
2. `npm install`
3. `npm run dist` (produces NSIS setup `.exe` and portable `.exe` in `dist/`).

## Direct Install Notes
- Unsigned direct builds trigger Windows SmartScreen: click **More info → Run anyway** to install or launch.
- Or run standalone without packaging (requires Node.js 20+): `.\Start-OG-Share.ps1` or `npm run start:browser`.
- Online relay features remain unconnected (reserved for Arena.ai).
