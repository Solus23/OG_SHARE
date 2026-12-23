# OG Share for iPhone & iPad

Universal native SwiftUI app (iOS 17+ / iPadOS 17+) generated via XcodeGen (`project.yml`) for OSP v1.0.0 strict TLS 1.3 LAN discovery, CryptoKit EC P-256 authentication, zero-permission `PhotosPicker`/`fileImporter`, and EdgeDrop Auto-Detect.

## Build on macOS (or GitHub Actions `macos-latest`)
```bash
brew install xcodegen
cd apple/ios
xcodegen generate
xcodebuild test -project OGShare.xcodeproj -scheme OGShare -destination 'platform=iOS Simulator,name=iPhone 16' CODE_SIGNING_ALLOWED=NO
```

## App Store / TestFlight Notes
- CI builds an unsigned app bundle (`CODE_SIGNING_ALLOWED=NO`).
- Publishing to TestFlight or the App Store requires your Apple Developer Team ID, distribution certificate, and provisioning profile.
- Physical NFC TapConnect and Local Network discovery must be verified on real iPhone/iPad hardware.
- Online relay features remain unconnected (reserved for Arena.ai).
