# OG Share for iPhone & iPad (Unofficial Direct Sideload)

Universal native SwiftUI app (iOS 17+ / iPadOS 17+) generated via XcodeGen (`project.yml`) for OSP v1.0.0 strict TLS 1.3 LAN discovery, CryptoKit EC P-256 authentication, zero-permission `PhotosPicker`/`fileImporter`, and EdgeDrop Auto-Detect.

## Build on macOS (or GitHub Actions `macos-latest`)
```bash
brew install xcodegen
cd apple/ios
xcodegen generate
xcodebuild test -project OGShare.xcodeproj -scheme OGShare -destination 'platform=iOS Simulator,name=iPhone 16' CODE_SIGNING_ALLOWED=NO
```

## Direct Sideload Installation (No App Store)
- GitHub Actions produces an unsigned `og-share-ios-unsigned.ipa` bundle (`CODE_SIGNING_ALLOWED=NO`).
- Because iOS restricts direct website installs, sideload the `.ipa` using **AltStore**, **SideStore**, or **Sideloadly**.
- Free Apple IDs require re-signing every 7 days; paid Apple Developer accounts last 1 year.
- Online relay features remain unconnected (reserved for Arena.ai).
