import PhotosUI
import SwiftUI
import UniformTypeIdentifiers

struct ContentView: View {
    @ObservedObject var lanService: OspLanService
    @Binding var selectedItems: [String]
    @Binding var lastEdgeResult: EdgeDropDetectionResult?
    @Binding var onlineModeEnabled: Bool
    let shortFingerprint: String

    @State private var photoSelection: [PhotosPickerItem] = []
    @State private var showFileImporter = false
    @State private var dragStart: CGPoint?
    @State private var dragCurrent: CGPoint?

    var body: some View {
        TabView {
            discoverTab
                .tabItem { Label("Discover", systemImage: "dot.radiowaves.left.and.right") }

            libraryTab
                .tabItem { Label("Library", systemImage: "folder") }

            sharingTab
                .tabItem { Label("Share", systemImage: "arrow.left.arrow.right") }

            settingsTab
                .tabItem { Label("Settings", systemImage: "gearshape") }
        }
    }

    private var discoverTab: some View {
        NavigationStack {
            List {
                Section("Nearby OSP v1.0.0 Peers") {
                    Text(lanService.statusNote)
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                    Button(lanService.isBrowsing ? "Stop Scanning" : "Scan Local Network") {
                        lanService.toggleBrowsing()
                    }
                    if lanService.discoveredPeers.isEmpty {
                        Text("No _ogshare._tcp peers found yet.")
                            .foregroundStyle(.secondary)
                    } else {
                        ForEach(lanService.discoveredPeers, id: \.self) { peer in
                            Label(peer, systemImage: "iphone.and.arrow.forward")
                        }
                    }
                }
                Section("TapConnect & Apple Ecosystem") {
                    Text("Uses Apple-supported local network & system sharing where available. Hardware NFC availability is checked at runtime — no simulated physical contact.")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
            }
            .navigationTitle("OG Share")
        }
    }

    private var libraryTab: some View {
        NavigationStack {
            List {
                Section("Zero-Permission Selection") {
                    PhotosPicker(selection: $photoSelection, matching: .any(of: [.images, .videos])) {
                        Label("Pick Photos or Videos", systemImage: "photo.on.rectangle")
                    }
                    .onChange(of: photoSelection) { _, newItems in
                        selectedItems.append(contentsOf: newItems.enumerated().map { "Media #\($0.offset + 1)" })
                    }

                    Button {
                        showFileImporter = true
                    } label: {
                        Label("Pick Files", systemImage: "doc")
                    }
                }
                Section("Queued (\(selectedItems.count))") {
                    if selectedItems.isEmpty {
                        Text("No items selected yet.").foregroundStyle(.secondary)
                    } else {
                        ForEach(selectedItems, id: \.self) { item in
                            Text(OspProtocol.sanitizeFileName(item))
                        }
                    }
                }
            }
            .fileImporter(isPresented: $showFileImporter, allowedContentTypes: [.data], allowsMultipleSelection: true) { result in
                if case .success(let urls) = result {
                    selectedItems.append(contentsOf: urls.map(\.lastPathComponent))
                }
            }
            .navigationTitle("Library")
        }
    }

    private var sharingTab: some View {
        NavigationStack {
            List {
                Section("EdgeDrop Auto-Detect") {
                    GeometryReader { geo in
                        ZStack {
                            RoundedRectangle(cornerRadius: 14)
                                .fill(Color.black.opacity(0.45))
                                .overlay(
                                    RoundedRectangle(cornerRadius: 14)
                                        .strokeBorder(style: StrokeStyle(lineWidth: 1, dash: [6]))
                                        .foregroundStyle(.cyan.opacity(0.6))
                                )
                            if let pos = dragCurrent {
                                Circle()
                                    .fill(.cyan)
                                    .frame(width: 16, height: 16)
                                    .position(pos)
                            } else {
                                Text("Drag toward any edge, dock, or workspace")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                        }
                        .gesture(
                            DragGesture(minimumDistance: 0)
                                .onChanged { value in
                                    if dragStart == nil { dragStart = value.startLocation }
                                    dragCurrent = value.location
                                }
                                .onEnded { value in
                                    let s = dragStart ?? value.startLocation
                                    let e = value.location
                                    let w = max(geo.size.width, 1)
                                    let h = max(geo.size.height, 1)
                                    lastEdgeResult = EdgeDropAutoDetector.detect(
                                        startNormX: Double(s.x / w),
                                        startNormY: Double(s.y / h),
                                        endNormX: Double(e.x / w),
                                        endNormY: Double(e.y / h)
                                    )
                                    dragStart = nil
                                    dragCurrent = nil
                                }
                        )
                    }
                    .frame(height: 140)

                    Text(lastEdgeResult?.summary ?? "Pull inward from an edge to detect PC → Phone.")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }

                Section("Online Mode (Arena.ai)") {
                    Toggle("Enable Online Mode (Unconnected)", isOn: $onlineModeEnabled)
                    Text("No online server connected. This UI is offline-first and reserved for Arena.ai signaling and E2EE relay.")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
            }
            .navigationTitle("Share")
        }
    }

    private var settingsTab: some View {
        NavigationStack {
            List {
                Section("Identity & Security") {
                    LabeledContent("Protocol", value: "OSP v1.0.0")
                    LabeledContent("Transport", value: "TLS 1.3 Only")
                    LabeledContent("EC P-256 Key", value: shortFingerprint)
                }
                Section("Compatibility") {
                    LabeledContent("iPhone & iPad", value: "iOS 17+ / iPadOS 17+")
                    LabeledContent("Broad Photo Permissions", value: "None (PhotosPicker)")
                }
            }
            .navigationTitle("Settings")
        }
    }
}
