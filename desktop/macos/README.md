# OG Share for macOS (Unofficial Direct Install)

Native Electron desktop wrapper for the shared OSP v1.0.0 TLS 1.3 LAN engine and EdgeDrop Auto-Detect receiver (`../shared/`).

## Build & Package (macOS)
1. Copy `../shared` into `./shared` (automated by `.github/workflows/build-and-release.yml`).
2. `npm install`
3. `CSC_IDENTITY_AUTO_DISCOVERY=false npm run dist` (unsigned/ad-hoc `.dmg` & `.zip` for Apple Silicon and Intel).

## Direct Install Notes
- Unsigned/ad-hoc direct builds trigger Gatekeeper on first launch: **right-click the app → Open**. On macOS 15 and newer, try to open it once, then choose **System Settings > Privacy & Security > Open Anyway**.
- Or run standalone without packaging (requires Node.js 20+): `./Start-OG-Share.command` or `npm run start:browser`.
- Online relay features remain unconnected (reserved for Arena.ai).
