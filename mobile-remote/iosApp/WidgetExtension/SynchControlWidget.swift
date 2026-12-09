import AppIntents
import SwiftUI
import WidgetKit

@available(iOS 17.0, *)
struct SendTvKeyIntent: AppIntent {
    static var title: LocalizedStringResource = "Send TV Remote Key"

    @Parameter(title: "Key")
    var keyName: String

    init() { self.keyName = "OK" }
    init(keyName: String) { self.keyName = keyName }

    func perform() async throws -> some IntentResult {
        let tvIp = UserDefaults(suiteName: "group.com.synch.remote")?.string(forKey: "cytv_pinned_ip") ?? ""
        guard !tvIp.isEmpty else { return .result() }

        // Dispatch via Roku ECP / Receiver WebSocket / Companion bridge depending on saved platform
        if let url = URL(string: "http://\(tvIp):8060/keypress/\(keyName)") {
            var req = URLRequest(url: url)
            req.httpMethod = "POST"
            _ = try? await URLSession.shared.data(for: req)
        }
        return .result()
    }
}

struct CytvWidgetEntry: TimelineEntry {
    let date: Date
    let tvName: String
}

struct CytvWidgetProvider: TimelineProvider {
    func placeholder(in context: Context) -> CytvWidgetEntry {
        CytvWidgetEntry(date: .now, tvName: "Smart TV")
    }
    func getSnapshot(in context: Context, completion: @escaping (CytvWidgetEntry) -> Void) {
        completion(CytvWidgetEntry(date: .now, tvName: "Living Room TV"))
    }
    func getTimeline(in context: Context, completion: @escaping (Timeline<CytvWidgetEntry>) -> Void) {
        let name = UserDefaults(suiteName: "group.com.synch.remote")?.string(forKey: "cytv_pinned_name") ?? "Pinned TV"
        completion(Timeline(entries: [CytvWidgetEntry(date: .now, tvName: name)], policy: .never))
    }
}

@available(iOS 17.0, *)
struct CytvControlWidgetView: View {
    var entry: CytvWidgetEntry

    var body: some View {
        VStack(spacing: 8) {
            Text(entry.tvName).font(.caption).bold().foregroundStyle(.white)
            HStack(spacing: 8) {
                Button(intent: SendTvKeyIntent(keyName: "Power")) { Image(systemName: "power") }.tint(.red)
                Button(intent: SendTvKeyIntent(keyName: "Home")) { Image(systemName: "house") }
                Button(intent: SendTvKeyIntent(keyName: "Back")) { Image(systemName: "arrow.uturn.backward") }
            }
            Button(intent: SendTvKeyIntent(keyName: "Up")) { Image(systemName: "chevron.up") }
            HStack(spacing: 10) {
                Button(intent: SendTvKeyIntent(keyName: "Left")) { Image(systemName: "chevron.left") }
                Button(intent: SendTvKeyIntent(keyName: "Select")) { Text("OK").bold() }.tint(.blue)
                Button(intent: SendTvKeyIntent(keyName: "Right")) { Image(systemName: "chevron.right") }
            }
            Button(intent: SendTvKeyIntent(keyName: "Down")) { Image(systemName: "chevron.down") }
            HStack(spacing: 8) {
                Button(intent: SendTvKeyIntent(keyName: "VolumeDown")) { Image(systemName: "speaker.wave.1") }
                Button(intent: SendTvKeyIntent(keyName: "VolumeMute")) { Image(systemName: "speaker.slash") }
                Button(intent: SendTvKeyIntent(keyName: "VolumeUp")) { Image(systemName: "speaker.wave.3") }
            }
        }
        .containerBackground(Color(red: 0.06, green: 0.08, blue: 0.12), for: .widget)
    }
}

@available(iOS 17.0, *)
struct CytvControlWidget: Widget {
    let kind: String = "CytvControlWidget"

    var body: some WidgetConfiguration {
        StaticConfiguration(kind: kind, provider: CytvWidgetProvider()) { entry in
            CytvControlWidgetView(entry: entry)
        }
        .configurationDisplayName("CYTV TV Remote")
        .description("Control your pinned Smart TV directly from the iOS Home Screen.")
        .supportedFamilies([.systemMedium, .systemLarge])
    }
}
