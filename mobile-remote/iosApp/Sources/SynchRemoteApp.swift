import Foundation
import Network
import SwiftUI

/// Swift bridge for iOS Personal Hotspot (172.20.10.0/28), UDP 8765 discovery, AirPlay 2 HTTP cast, and Shared KMP UI.
final class IosNetworkBridge: ObservableObject {
    @Published var discoveredHosts: [String] = []
    @Published var pinnedIp: String = UserDefaults.standard.string(forKey: "cytv_pinned_ip") ?? ""

    private let mediaServer = IosHttpMediaServer()

    func startMediaServer() {
        try? mediaServer.start(port: 8080)
    }

    func scanIosHotspotSubnet() {
        // iOS Personal Hotspot always assigns 172.20.10.1/28 (hosts .2 .. .14)
        let candidates = (2...14).map { "172.20.10.\($0)" }
        let group = DispatchGroup()
        var found: [String] = []
        let lock = NSLock()

        for ip in candidates {
            for port: UInt16 in [8765, 8060, 3000, 8001, 7000, 6466] {
                group.enter()
                let conn = NWConnection(host: NWEndpoint.Host(ip), port: NWEndpoint.Port(rawValue: port)!, using: .tcp)
                conn.stateUpdateHandler = { state in
                    switch state {
                    case .ready:
                        lock.lock()
                        if !found.contains(ip) { found.append(ip) }
                        lock.unlock()
                        conn.cancel()
                        group.leave()
                    case .failed, .cancelled:
                        group.leave()
                    default:
                        break
                    }
                }
                conn.start(queue: .global())
                DispatchQueue.global().asyncAfter(deadline: .now() + 0.35) {
                    if conn.state != .ready { conn.cancel() }
                }
            }
        }
        group.notify(queue: .main) {
            self.discoveredHosts = found
        }
    }

    func pushAirPlay2Media(tvIp: String, mediaUrl: String) async throws {
        guard let url = URL(string: "http://\(tvIp):7000/play") else { return }
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.setValue("MediaControl/1.0", forHTTPHeaderField: "User-Agent")
        req.setValue("text/plain", forHTTPHeaderField: "Content-Type")
        req.httpBody = "Content-Location: \(mediaUrl)\nStart-Position: 0.0\n".data(using: .utf8)
        _ = try await URLSession.shared.data(for: req)
    }
}

@main
struct CytvIosRemoteApp: App {
    @StateObject private var bridge = IosNetworkBridge()

    var body: some Scene {
        WindowGroup {
            VStack(spacing: 16) {
                Text("CYTV Universal Remote (iOS)")
                    .font(.headline)
                TextField("Pinned TV IP", text: $bridge.pinnedIp)
                    .textFieldStyle(.roundedBorder)
                    .padding(.horizontal)
                Button("Scan iOS Hotspot (172.20.10.0/28)") {
                    bridge.scanIosHotspotSubnet()
                }
                .buttonStyle(.borderedProminent)
                List(bridge.discoveredHosts, id: \.self) { ip in
                    Button(ip) {
                        bridge.pinnedIp = ip
                        UserDefaults.standard.set(ip, forKey: "cytv_pinned_ip")
                    }
                }
            }
            .preferredColorScheme(.dark)
            .onAppear { bridge.startMediaServer() }
        }
    }
}
