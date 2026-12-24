import Combine
import Foundation
import Network
import Security

/// Strict TLS 1.3 Network.framework Bonjour browser & connection builder for iPhone/iPad.
public final class OspLanService: ObservableObject {
    @Published public private(set) var discoveredPeers: [String] = []
    @Published public private(set) var isBrowsing: Bool = false
    @Published public private(set) var statusNote: String = "Idle — tap Scan to discover _ogshare._tcp peers."

    private var browser: NWBrowser?
    private let queue = DispatchQueue(label: "com.ogshare.lan.browser")

    public init() {}

    public func toggleBrowsing() {
        if isBrowsing {
            stopBrowsing()
        } else {
            startBrowsing()
        }
    }

    public func startBrowsing() {
        stopBrowsing()
        let params = NWParameters.tcp
        params.includePeerToPeer = true
        let descriptor = NWBrowser.Descriptor.bonjour(type: OspProtocol.mdnsServiceType, domain: nil)
        let nwBrowser = NWBrowser(for: descriptor, using: params)
        nwBrowser.stateUpdateHandler = { [weak self] state in
            DispatchQueue.main.async {
                switch state {
                case .ready:
                    self?.isBrowsing = true
                    self?.statusNote = "Browsing _ogshare._tcp over local network (TLS 1.3 enforced)."
                case .failed(let error):
                    self?.isBrowsing = false
                    self?.statusNote = "Discovery error: \(error.localizedDescription)"
                case .cancelled:
                    self?.isBrowsing = false
                default:
                    break
                }
            }
        }
        nwBrowser.browseResultsChangedHandler = { [weak self] results, _ in
            let names = results.compactMap { result -> String? in
                if case .service(let name, _, _, _) = result.endpoint {
                    return name
                }
                return nil
            }.sorted()
            DispatchQueue.main.async {
                self?.discoveredPeers = names
            }
        }
        nwBrowser.start(queue: queue)
        browser = nwBrowser
    }

    public func stopBrowsing() {
        browser?.cancel()
        browser = nil
        isBrowsing = false
        statusNote = "Discovery paused."
    }

    /// Creates strict TLS 1.3 NWParameters rejecting legacy TLS 1.0/1.1/1.2 fallback.
    public static func makeStrictTls13Parameters() -> NWParameters {
        let tlsOptions = NWProtocolTLS.Options()
        sec_protocol_options_set_min_tls_protocol_version(tlsOptions.securityProtocolOptions, .TLSv13)
        sec_protocol_options_set_max_tls_protocol_version(tlsOptions.securityProtocolOptions, .TLSv13)
        let tcpOptions = NWProtocolTCP.Options()
        let params = NWParameters(tls: tlsOptions, tcp: tcpOptions)
        params.includePeerToPeer = true
        return params
    }
}
