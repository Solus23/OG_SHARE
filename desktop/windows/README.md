# OG Share for Windows

Native Electron desktop wrapper for the shared OSP v1.0.0 TLS 1.3 LAN engine and EdgeDrop Auto-Detect receiver (`../shared/`).

## Build & Package (Windows)
1. Copy `../shared` into `./shared` (automated by `.github/workflows/build-and-release.yml`).
2. `npm install`
3. `npm run dist` (produces NSIS setup `.exe` and portable `.exe` in `dist/`).

## Run Without Packaging
Requires Node.js 20+:
- PowerShell: `.\Start-OG-Share.ps1`
- Or: `npm run start:browser`

## Honest Notes
- Builds produced without Windows Authenticode secrets (`CSC_LINK`, `CSC_KEY_PASSWORD`) are unsigned; Windows SmartScreen may show a warning until signed.
- Online relay features remain unconnected (reserved for Arena.ai).
