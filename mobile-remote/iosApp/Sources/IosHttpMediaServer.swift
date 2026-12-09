import Foundation
import Network

/// Embedded HTTP Server on 0.0.0.0:8080 with full HTTP `Range: bytes=start-end` -> `206 Partial Content` seeking.
final class IosHttpMediaServer {
    struct HostedItem {
        let id: String
        let fileURL: URL
        let mimeType: String
        let byteLength: UInt64
    }

    private var listener: NWListener?
    private var items: [String: HostedItem] = [:]
    private var latestMirrorFrame: Data?
    private var mirrorClients: [NWConnection] = []
    private let queue = DispatchQueue(label: "com.synch.ios.mediaserver")

    func publishMirrorFrame(_ jpegData: Data) {
        queue.async {
            self.latestMirrorFrame = jpegData
            let header = "--cytvframe\r\nContent-Type: image/jpeg\r\nContent-Length: \(jpegData.count)\r\n\r\n"
            var packet = header.data(using: .utf8) ?? Data()
            packet.append(jpegData)
            packet.append("\r\n".data(using: .utf8) ?? Data())
            self.mirrorClients = self.mirrorClients.filter { conn in
                guard conn.state == .ready else { return false }
                conn.send(content: packet, completion: .contentProcessed { _ in })
                return true
            }
        }
    }

    func register(fileURL: URL, mimeType: String) -> String {
        let id = String(UUID().uuidString.prefix(12))
        let attrs = try? FileManager.default.attributesOfItem(atPath: fileURL.path)
        let size = (attrs?[.size] as? NSNumber)?.uint64Value ?? 0
        items[id] = HostedItem(id: id, fileURL: fileURL, mimeType: mimeType, byteLength: size)
        return id
    }

    func start(port: UInt16 = 8080) throws {
        let params = NWParameters.tcp
        params.allowLocalEndpointReuse = true
        listener = try NWListener(using: params, on: NWEndpoint.Port(rawValue: port)!)
        listener?.newConnectionHandler = { [weak self] conn in
            conn.start(queue: self?.queue ?? .global())
            self?.handleConnection(conn)
        }
        listener?.start(queue: queue)
    }

    func stop() {
        listener?.cancel()
        listener = nil
    }

    private func handleConnection(_ conn: NWConnection) {
        conn.receive(minimumIncompleteLength: 1, maximumLength: 16384) { [weak self] data, _, _, _ in
            guard let self, let data, let raw = String(data: data, encoding: .utf8) else {
                conn.cancel()
                return
            }
            let lines = raw.components(separatedBy: "\r\n")
            guard let requestLine = lines.first else { conn.cancel(); return }
            let parts = requestLine.split(separator: " ")
            guard parts.count >= 2 else { conn.cancel(); return }
            let method = String(parts[0])
            let path = String(parts[1])

            if path == "/mirror" {
                let html = "<!doctype html><html><body style='margin:0;background:#000'><img src='/mirror/stream.mjpeg' style='width:100vw;height:100vh;object-fit:contain'/></body></html>"
                let body = html.data(using: .utf8) ?? Data()
                let hdr = "HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: \(body.count)\r\nConnection: close\r\n\r\n"
                var payload = hdr.data(using: .utf8) ?? Data()
                payload.append(body)
                conn.send(content: payload, completion: .contentProcessed { _ in conn.cancel() })
                return
            }
            if path == "/mirror/stream.mjpeg" {
                let hdr = "HTTP/1.1 200 OK\r\nContent-Type: multipart/x-mixed-replace; boundary=cytvframe\r\nCache-Control: no-store\r\n\r\n"
                conn.send(content: hdr.data(using: .utf8), completion: .contentProcessed { _ in
                    self.mirrorClients.append(conn)
                })
                return
            }
            guard path.hasPrefix("/media/") else {
                self.sendSimpleResponse(conn, status: "404 Not Found", body: Data())
                return
            }
            let id = String(path.dropFirst("/media/".count))
            guard let item = self.items[id] else {
                self.sendSimpleResponse(conn, status: "404 Not Found", body: Data())
                return
            }

            let rangeHeader = lines.first { $0.lowercased().hasPrefix("range:") }?
                .split(separator: ":", maxSplits: 1)
                .last?
                .trimmingCharacters(in: .whitespaces)

            self.serveItem(conn, item: item, method: method, rangeHeader: rangeHeader)
        }
    }

    private func serveItem(_ conn: NWConnection, item: HostedItem, method: String, rangeHeader: String?) {
        let total = item.byteLength
        guard total > 0 else {
            sendSimpleResponse(conn, status: "416 Range Not Satisfiable", body: Data())
            return
        }

        var start: UInt64 = 0
        var end: UInt64 = total - 1
        var isPartial = false

        if let rangeHeader, rangeHeader.lowercased().hasPrefix("bytes=") {
            let spec = String(rangeHeader.dropFirst(6)).split(separator: "-").map(String.init)
            if spec.count == 2 {
                if spec[0].isEmpty, let suffix = UInt64(spec[1]), suffix > 0 {
                    start = total > suffix ? total - suffix : 0
                    isPartial = true
                } else if let s = UInt64(spec[0]), s < total {
                    start = s
                    if let e = UInt64(spec[1]), e >= s {
                        end = min(e, total - 1)
                    }
                    isPartial = true
                } else {
                    let hdr = "HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */\(total)\r\nConnection: close\r\n\r\n"
                    conn.send(content: hdr.data(using: .utf8), completion: .contentProcessed { _ in conn.cancel() })
                    return
                }
            }
        }

        let length = (end - start) + 1
        var header = isPartial ? "HTTP/1.1 206 Partial Content\r\n" : "HTTP/1.1 200 OK\r\n"
        header += "Accept-Ranges: bytes\r\n"
        header += "Content-Type: \(item.mimeType)\r\n"
        header += "Content-Length: \(length)\r\n"
        if isPartial {
            header += "Content-Range: bytes \(start)-\(end)/\(total)\r\n"
        }
        header += "Connection: close\r\n\r\n"

        conn.send(content: header.data(using: .utf8), completion: .contentProcessed { _ in
            if method.uppercased() == "HEAD" {
                conn.cancel()
                return
            }
            self.streamFileRange(conn, url: item.fileURL, start: start, remaining: length)
        })
    }

    private func streamFileRange(_ conn: NWConnection, url: URL, start: UInt64, remaining: UInt64) {
        guard let handle = try? FileHandle(forReadingFrom: url) else {
            conn.cancel()
            return
        }
        try? handle.seek(toOffset: start)
        func sendNextChunk(left: UInt64) {
            if left == 0 {
                try? handle.close()
                conn.cancel()
                return
            }
            let chunkSize = Int(min(left, 65536))
            let chunk = handle.readData(ofLength: chunkSize)
            if chunk.isEmpty {
                try? handle.close()
                conn.cancel()
                return
            }
            conn.send(content: chunk, completion: .contentProcessed { _ in
                sendNextChunk(left: left - UInt64(chunk.count))
            })
        }
        sendNextChunk(left: remaining)
    }

    private func sendSimpleResponse(_ conn: NWConnection, status: String, body: Data) {
        let hdr = "HTTP/1.1 \(status)\r\nContent-Length: \(body.count)\r\nConnection: close\r\n\r\n"
        var payload = hdr.data(using: .utf8) ?? Data()
        payload.append(body)
        conn.send(content: payload, completion: .contentProcessed { _ in conn.cancel() })
    }
}
