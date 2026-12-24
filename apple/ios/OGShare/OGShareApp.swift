import SwiftUI

@main
struct OGShareApp: App {
    @StateObject private var lanService = OspLanService()
    @State private var selectedItems: [String] = []
    @State private var lastEdgeResult: EdgeDropDetectionResult?
    @State private var onlineModeEnabled: Bool = false
    private let identity = OspDeviceIdentity()

    var body: some Scene {
        WindowGroup {
            ContentView(
                lanService: lanService,
                selectedItems: $selectedItems,
                lastEdgeResult: $lastEdgeResult,
                onlineModeEnabled: $onlineModeEnabled,
                shortFingerprint: OspProtocol.formatShortFingerprint(identity.fingerprintSha256)
            )
            .preferredColorScheme(.dark)
        }
    }
}
