# OG Share — Privacy Policy (Offline-First Release v1.0.0)

**Last updated:** 2026-12-23  
**Contact:** Replace with your public support email before publishing on Google Play.

## Summary
OG Share is an offline-first peer-to-peer file-sharing app. Your files, contacts, and metadata stay on your devices and are **not** uploaded to any developer server, advertising SDK, or analytics platform.

## Data We Process Locally
- **Selected files & media:** Read strictly through the Android Photo Picker or Storage Access Framework (`OpenDocument`) when you explicitly choose an item. OG Share does **not** request broad storage permissions (`READ_MEDIA_*`, `READ_EXTERNAL_STORAGE`, or `MANAGE_EXTERNAL_STORAGE`).
- **Received files:** Stored strictly inside OG Share's app-private `ogshare/received/` directory and verified with SHA-256 before committing. Shared externally only when you tap **Share** via Android's `FileProvider`.
- **Device identity & pairing trust:** An ECDSA P-256 device identity key is generated locally on-device. Short-lived pairing tokens and trusted peer records are stored locally with Android backups disabled (`android:allowBackup="false"`).
- **Local network discovery (LAN):** When you tap **Start Scan**, OG Share advertises and listens via mDNS/NSD (`_ogshare._tcp.local`) on your local Wi-Fi network. Transfers are encrypted with TLS 1.3 and mutually authenticated with a 6-digit SAS code and explicit receiver approval.
- **NFC TapConnect (optional):** Only reads NDEF introduction URIs while the app is open in the foreground on devices with NFC enabled.
- **Clipboard (optional):** Universal Clipboard is off by default and reads clipboard text only when you explicitly tap **Stage Current Clipboard**. Sensitive patterns are masked automatically.

## Online Mode (Not Active in v1.0.0)
The Online P2P & Cloud Relay UI is included as an unconnected configuration preview. No remote signaling server, cloud relay, or analytics backend is connected in this release.

## Data Deletion
Uninstall OG Share or clear app storage in Android Settings to permanently delete all local library references, transfer history, received files, and device keys.

## Children's Privacy
OG Share does not knowingly collect personal information from children or any users.
