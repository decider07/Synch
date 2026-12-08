import AVFoundation
import AVKit
import SwiftUI

struct AvPlayerLayerContainer: UIViewRepresentable {
    let url: URL
    let rotationDegrees: Double
    let aspectMode: String
    let isPlaying: Bool

    func makeUIView(context: Context) -> PlayerContainerUIView {
        try? AVAudioSession.sharedInstance().setCategory(.playback, mode: .moviePlayback)
        try? AVAudioSession.sharedInstance().setActive(true)
        return PlayerContainerUIView()
    }

    func updateUIView(_ uiView: PlayerContainerUIView, context: Context) {
        uiView.configure(url: url, rotationDegrees: rotationDegrees, aspectMode: aspectMode, isPlaying: isPlaying)
    }

    final class PlayerContainerUIView: UIView {
        private let playerLayer = AVPlayerLayer()
        private var currentUrl: URL?

        override init(frame: CGRect) {
            super.init(frame: frame)
            layer.addSublayer(playerLayer)
        }
        required init?(coder: NSCoder) { fatalError() }

        override func layoutSubviews() {
            super.layoutSubviews()
            playerLayer.frame = bounds
        }

        func configure(url: URL, rotationDegrees: Double, aspectMode: String, isPlaying: Bool) {
            if currentUrl != url {
                currentUrl = url
                playerLayer.player = AVQueuePlayer(url: url)
            }
            if isPlaying { playerLayer.player?.play() } else { playerLayer.player?.pause() }
            playerLayer.videoGravity = aspectMode == "FILL" ? .resizeAspectFill : (aspectMode == "STRETCH" ? .resize : .resizeAspect)
            playerLayer.setAffineTransform(CGAffineTransform(rotationAngle: CGFloat(rotationDegrees * .pi / 180.0)))
        }
    }
}

@main
struct TvOsReceiverApp: App {
    @StateObject private var server = CytvTvOsServer()

    var body: some Scene {
        WindowGroup {
            ZStack {
                Color(red: 0.03, green: 0.04, blue: 0.07).ignoresSafeArea()

                if let mirrorStr = server.mirrorStreamUrl,
                   let latestUrl = URL(string: mirrorStr.replacingOccurrences(of: "/stream.mjpeg", with: "/latest.jpg")) {
                    AsyncImage(url: latestUrl) { img in
                        img.resizable().scaledToFit().rotationEffect(.degrees(server.rotationDegrees))
                    } placeholder: { Text("Mirroring starting...").foregroundColor(.gray) }
                } else if let item = server.queue.indices.contains(server.currentIndex) ? server.queue[server.currentIndex] : nil,
                   let url = URL(string: item.url) {
                    if item.kind == "PHOTO" {
                        AsyncImage(url: url) { img in
                            img.resizable().scaledToFit().rotationEffect(.degrees(server.rotationDegrees))
                        } placeholder: { ProgressView() }
                    } else if item.kind == "AUDIO" {
                        VStack(spacing: 16) {
                            Text("NOW PLAYING").font(.caption).foregroundColor(.cyan)
                            Text(item.title).font(.largeTitle).bold()
                        }
                    } else {
                        AvPlayerLayerContainer(
                            url: url,
                            rotationDegrees: server.rotationDegrees,
                            aspectMode: server.aspectMode,
                            isPlaying: server.isPlaying
                        )
                    }
                } else {
                    Text("CYTV tvOS Receiver Ready (:8765)").foregroundColor(.gray)
                }

                Canvas { context, size in
                    for stroke in server.strokes where !stroke.points.isEmpty {
                        var path = Path()
                        path.move(to: CGPoint(x: stroke.points[0].x * size.width, y: stroke.points[0].y * size.height))
                        for pt in stroke.points.dropFirst() {
                            path.addLine(to: CGPoint(x: pt.x * size.width, y: pt.y * size.height))
                        }
                        context.stroke(path, with: .color(.cyan), lineWidth: stroke.width)
                    }
                    if server.laserVisible {
                        let center = CGPoint(x: server.laserPoint.x * size.width, y: server.laserPoint.y * size.height)
                        context.fill(Path(ellipseIn: CGRect(x: center.x - 10, y: center.y - 10, width: 20, height: 20)), with: .color(.pink))
                    }
                }
                .allowsHitTesting(false)
            }
            .onAppear { server.start() }
        }
    }
}
