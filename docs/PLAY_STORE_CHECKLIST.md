# OG Share v1.0.0 — Google Play & Release Checklist

## Completed in This Project
- [x] `applicationId`: `com.aistudio.ogshare.kvrxnp` (`versionName = "1.0.0"`, `versionCode = 1`).
- [x] Custom adaptive launcher icon configured.
- [x] Zero broad storage permissions (uses Android Photo Picker & SAF `OpenDocument`).
- [x] Least-privilege `FileProvider` scoped only to `ogshare/received/`.
- [x] `android:allowBackup="false"` and `android:usesCleartextTraffic="false"`.
- [x] `android.hardware.nfc` marked `required="false"` (works on phones without NFC).
- [x] Live LAN TCP + TLS 1.3 transfer engine (`LanTransferServer` + `LanTransferClient`) with mutual ECDSA P-256 auth, 6-digit SAS code, explicit receiver approval, path-traversal protection, and streaming SHA-256 `HyperVerify`.
- [x] Online P2P & Cloud Relay UI clearly marked unconnected (no fake servers or simulated links).
- [x] ProGuard/R8 keep rules prepared in `app/proguard-rules.pro`.
- [x] Privacy Policy template created at `docs/PRIVACY_POLICY.md`.
- [x] Static `/web/` Download Centre & GitHub Actions workflow (`.github/workflows/build-and-release.yml`).

## Manual Steps You Complete Before Public Launch
1. **Upload Keystore & Signing:** Generate/configure your release keystore (`KEYSTORE_PATH`, `STORE_PASSWORD`, `KEY_PASSWORD` in GitHub Secrets / CI — never commit `.jks` files).
2. **Two-Device Physical QA:** Install the release/debug APK on two real phones on the same Wi-Fi (including a low/mid-range phone such as Galaxy A14 5G), tap **Start Scan** on both, add peer via mDNS or manual IP:port, send a file, verify the 6-digit SAS code matches, approve, and confirm the received file opens via **Share**.
3. **Host Privacy Policy URL:** Publish `docs/PRIVACY_POLICY.md` at a public HTTPS URL (e.g., on your Vercel portal or GitHub Pages) and replace the placeholder contact email.
4. **Google Play Console Listing:**
   - Upload 2–8 phone screenshots + 1024×500 feature graphic + 512×512 hi-res icon.
   - Complete **Data Safety** form (no data collected or shared with developer servers; local-only sharing).
   - Complete **Content Rating**, **App Access** (no login required), and **Target Audience**.
5. **Release Tag:** Push a `v1.0.0` tag to trigger `.github/workflows/build-and-release.yml` and populate real SHA-256 checksums + GitHub Release assets.
