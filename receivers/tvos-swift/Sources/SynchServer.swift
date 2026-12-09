import CryptoKit
import Foundation
import Network

/// Network.framework HTTP/WebSocket + UDP discovery listener on port 8765 for Apple tvOS 16+.
final class CytvTvOsServer: ObservableObject {
    @Published var strokes: [(id: String, color: String, width: CGFloat, points: [CGPoint])] = []
    @Published var laserPoint: CGPoint = .init(x: 0.5, y: 0.5)
    @Published var laserVisible: Bool = false
    @Published var queue: [QueueItem] = []
    @Published var currentIndex: Int = 0
    @Published var rotationDegrees: Double = 0
    @Published var aspectMode: String = "FIT"
    @Published var isPlaying: Bool = false
    @Published var mirrorStreamUrl: String? = nil

    struct QueueItem: Codable, Equatable {
        let url: String
        let title: String
        let mimeType: String
        let kind: String
    }

    private var tcpListener: NWListener?
    private var udpListener: NWListener?
    private let serverQueue = DispatchQueue(label: "com.synch.tvos.server")

    func start() {
        startTcpAndWs()
        startUdpDiscovery()
    }

    private func startUdpDiscovery() {
        guard let udp = try? NWListener(using: .udp, on: 8765) else { return }
        udpListener = udp
        udp.newConnectionHandler = { conn in
            conn.start(queue: self.serverQueue)
            conn.receiveMessage { data, _, _, _ in
                guard let data, String(data: data, encoding: .utf8)?.trimmingCharacters(in: .whitespacesAndNewlines) == "CYTV_DISCOVER_V1" else {
                    conn.cancel()
                    return
                }
                let hello = "CYTV_HELLO_V1|{\"deviceName\":\"Apple TV\",\"platform\":\"TVOS\",\"receiverPort\":8765,\"supportsSystemOverlay\":false}"
                conn.send(content: hello.data(using: .utf8), completion: .contentProcessed { _ in conn.cancel() })
            }
        }
        udp.start(queue: serverQueue)
    }

    private func startTcpAndWs() {
        let params = NWParameters.tcp
        params.allowLocalEndpointReuse = true
        guard let tcp = try? NWListener(using: params, on: 8765) else { return }
        tcpListener = tcp
        tcp.newConnectionHandler = { conn in
            conn.start(queue: self.serverQueue)
            self.handleTcpConnection(conn)
        }
        tcp.start(queue: serverQueue)
    }

    private func handleTcpConnection(_ conn: NWConnection) {
        conn.receive(minimumIncompleteLength: 1, maximumLength: 16384) { data, _, _, _ in
            guard let data, let req = String(data: data, encoding: .utf8) else { conn.cancel(); return }
            if req.contains("Upgrade: websocket") {
                self.upgradeWebSocket(conn, request: req)
            } else if req.hasPrefix("GET /ping") {
                let body = "{\"deviceName\":\"Apple TV\",\"platform\":\"TVOS\",\"receiverPort\":8765}"
                let resp = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: \(body.utf8.count)\r\n\r\n\(body)"
                conn.send(content: resp.data(using: .utf8), completion: .contentProcessed { _ in conn.cancel() })
            } else {
                conn.cancel()
            }
        }
    }

    private func upgradeWebSocket(_ conn: NWConnection, request: String) {
        let keyLine = request.components(separatedBy: "\r\n").first { $0.lowercased().hasPrefix("sec-websocket-key:") }
        let key = keyLine?.split(separator: ":", maxSplits: 1).last?.trimmingCharacters(in: .whitespaces) ?? ""
        let digest = Insecure.SHA1.hash(data: Data((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").utf8))
        let accept = Data(digest).base64EncodedString()
        let handshake = "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: \(accept)\r\n\r\n"
        conn.send(content: handshake.data(using: .utf8), completion: .contentProcessed { _ in
            self.receiveWsFrames(conn)
        })
    }

    private func receiveWsFrames(_ conn: NWConnection) {
        conn.receive(minimumIncompleteLength: 2, maximumLength: 65536) { data, _, isComplete, _ in
            if let data, let jsonStart = String(data: data, encoding: .utf8)?.firstIndex(of: "{") {
                let jsonStr = String(String(data: data, encoding: .utf8)![jsonStart...])
                DispatchQueue.main.async { self.applyJson(jsonStr) }
            }
            if !isComplete { self.receiveWsFrames(conn) }
        }
    }

    func applyJson(_ raw: String) {
        guard let data = raw.data(using: .utf8),
              let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let type = obj["type"] as? String else { return }

        switch type {
        case "DrawStrokeStart":
            let pt = CGPoint(x: obj["x"] as? CGFloat ?? 0, y: obj["y"] as? CGFloat ?? 0)
            strokes.append((obj["strokeId"] as? String ?? "", obj["colorHex"] as? String ?? "#38BDF8", obj["widthPx"] as? CGFloat ?? 8, [pt]))
        case "DrawStrokeMove":
            let id = obj["strokeId"] as? String ?? ""
            let pt = CGPoint(x: obj["x"] as? CGFloat ?? 0, y: obj["y"] as? CGFloat ?? 0)
            if let idx = strokes.firstIndex(where: { $0.id == id }) { strokes[idx].points.append(pt) }
        case "CanvasUndo":
            if !strokes.isEmpty { strokes.removeLast() }
        case "CanvasClear":
            strokes.removeAll()
        case "LaserMove":
            laserPoint = CGPoint(x: obj["x"] as? CGFloat ?? 0.5, y: obj["y"] as? CGFloat ?? 0.5)
            laserVisible = obj["visible"] as? Bool ?? false
        case "MediaPlayQueue":
            if let rawItems = obj["items"], let itemsData = try? JSONSerialization.data(withJSONObject: rawItems),
               let decoded = try? JSONDecoder().decode([QueueItem].self, from: itemsData) {
                queue = decoded
                currentIndex = obj["startIndex"] as? Int ?? 0
                isPlaying = !decoded.isEmpty
            }
        case "MediaSetTransform":
            rotationDegrees = obj["rotationDegrees"] as? Double ?? 0
            aspectMode = obj["aspectMode"] as? String ?? "FIT"
        case "MediaControl":
            let action = obj["action"] as? String ?? ""
            if action == "NEXT", currentIndex + 1 < queue.count { currentIndex += 1 }
            else if action == "PREV", currentIndex > 0 { currentIndex -= 1 }
            else if action == "PLAY_PAUSE" { isPlaying.toggle() }
            else if action == "ROTATE_CW" { rotationDegrees = (rotationDegrees + 90).truncatingRemainder(dividingBy: 360) }
        case "MirrorStart":
            mirrorStreamUrl = obj["streamUrl"] as? String
            isPlaying = true
        case "MirrorStop", "CloseOverlay":
            mirrorStreamUrl = nil
            isPlaying = false
        default:
            break
        }
    }
}
