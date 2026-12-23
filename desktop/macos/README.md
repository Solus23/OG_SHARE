# OG Share for macOS

Native Electron desktop wrapper for the shared OSP v1.0.0 TLS 1.3 LAN engine and EdgeDrop Auto-Detect receiver (`../shared/`).

## Build & Package (macOS)
1. Copy `../shared` into `./shared` (automated by `.github/workflows/build-and-release.yml`).
2. `npm install`
3. `CSC_IDENTITY_AUTO_DISCOVERY=false npm run dist` (unsigned/ad-hoc `.dmg` & `.zip` for Apple Silicon and Intel).

## Honest Notes
- Public distribution without Gatekeeper warnings requires your Apple Developer ID certificate and notarization secrets in GitHub Actions.
- Online relay features remain unconnected (reserved for Arena.ai).
