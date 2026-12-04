# Universal Mobile-Hotspot TV Remote & Local Media Casting Ecosystem

## 1. System Architecture Diagram

```mermaid
flowchart LR
    subgraph PHONE["Phone Controller (:mobile-remote - Android & iOS)"]
        UI["Compose Dark-Mode Remote / Trackpad / Canvas / Queue UI"]
        WIDGETS["Android Glance AppWidget & iOS WidgetKit (AppIntents)"]
        DRIVERS["TvControlDriver Registry (Auto-Detect / Manual Pin)"]
        DISC["Hotspot Subnet Scanner (ARP + UDP 8765 + Port Probe)"]
        MEDIA_SRV["Embedded HTTP Range Server (0.0.0.0:8080, 206 Partial Content)"]
    end

    subgraph SHARED[":shared (Kotlin Multiplatform)"]
        PROTO["WsMessage & ReceiverStatus (kotlinx.serialization)"]
        TRANS["Per-OS Key/Shell/URL/App Translators"]
        SUBNET["Subnet & Hotspot Interface Classifier"]
    end

    UI --> SHARED
    WIDGETS --> DRIVERS
    DRIVERS --> SHARED
    DISC --> SUBNET

    subgraph TVS["Smart TV Platforms (Zero-Router Hotspot or LAN)"]
        ATV["Android TV / Google TV / Fire OS 5-8\n(ADB 5555 FastInputDaemon + GTV v2 6466/6467 + BT HID)\n+ APK Receiver (8765 + SYSTEM_ALERT_WINDOW Laser + ExoPlayer TextureView)"]
        VEGA["Amazon Vega OS / Kepler\n(WS 8765 + DIAL + kdb + BT HID)\n+ .vpkg Kepler Receiver"]
        TIZEN["Samsung Tizen 5+\n(WS 8001/8002 ms.remote.control)\n+ .wgt Web Receiver"]
        WEBOS["LG webOS 4-24\n(SSAP 3000/3001 + PointerInputSocket)\n+ .ipk Web Receiver"]
        ROKU["Roku OS 10+\n(ECP HTTP 8060 + SSDP)\n+ BrightScript SceneGraph .zip"]
        VIDAA["Hisense VIDAA / V Home OS\n(MQTT/TLS 36669 PIN Pair)\n+ VIDAA HTML5/VEWD App"]
        TVOS["Apple tvOS 16+\n(Companion/MRP + AirPlay 2 HTTP)\n+ tvOS SwiftUI App (NWListener 8765)"]
    end

    DRIVERS <-->|"Native Control Ports"| TVS
    UI <-->|"WS/HTTP :8765 + /canvas Fallback"| TVS
    MEDIA_SRV -->|"HTTP GET /media/{id} (206 Range)"| TVS
```

## 2. Zero-Router Hotspot Discovery Flow

```mermaid
sequenceDiagram
    participant Phone as Phone (Hotspot Host)
    participant Net as Hotspot Interfaces & ARP
    participant TV as Smart TV

    Phone->>Net: Inspect ap*/swlan*/softap*/wlan* (192.168.43.x, 10.x) & iOS 172.20.10.0/28
    Phone->>Net: Read /proc/net/arp (Android) / getifaddrs (iOS) for REACHABLE/STALE peers
    Phone->>TV: UDP Broadcast/Unicast :8765 "CYTV_DISCOVER_V1"
    TV-->>Phone: UDP/HTTP :8765 "CYTV_HELLO_V1|{ReceiverStatus JSON}"
    Phone->>TV: Concurrent Native Port Probes (5555, 6466, 8001, 8002, 3000, 8060, 36669, 7000)
    TV-->>Phone: Platform Fingerprint + Capabilities
    Phone->>TV: Connect TvControlDriver + Optional WS :8765 Receiver Session
```

## 3. Per-OS Capability & Limitation Matrix

| TV Platform | Native Control Transport | Pairing / Auth | Always-On Background Overlay / Floating Laser | Keyboard / App Search Bridge | Mouse / Pointer Input | Zero-Install Media Cast Fallback | On-Demand Receiver Package |
|---|---|---|---|---|---|---|---|
| **Android TV / Google TV / Fire OS (5-8)** | Google TV Remote v2 (`6466`/`6467` TLS protobuf) + Dual-Stream ADB (`5555` `FastInputDaemon` via `app_process` + `shell:`) + BT HID | ADB RSA key prompt (once); GTV v2 6-digit PIN; BT HID pair | **YES** (`SYSTEM_ALERT_WINDOW` / `TYPE_APPLICATION_OVERLAY` non-focusable `LaserDotView` + boot ForegroundService `:8765`) | Direct ADB intent (`SmartTube` `SplashActivity`/`SearchableActivity`, YouTube deep link, `GLOBAL_SEARCH`) + `FastInputDaemon` IME | `FastInputDaemon` relative motion or `input swipe` / BT HID | DLNA / DIAL / Cast + Silk Browser `/canvas` | `receivers/android-fireos` (`.apk`) |
| **Amazon Vega OS (Kepler)** | Receiver WS (`8765`) + DIAL (`8008`/`8009`) + `kdb` dev bridge + BT HID | `kdb` dev trust / BT HID pair / open WS on hotspot | **NO** (Linux/Kepler isolates apps; headless service can listen `:8765`, visual overlay/laser runs inside active Kepler app or browser `/canvas`) | Vega WS IME event / `kdb` input / BT HID keyboard | Vega RN gesture bridge / BT HID | DIAL app launch + Silk `/canvas` | `receivers/vega-os` (`.vpkg`) |
| **Samsung Tizen TV (5+)** | SmartView / Remote Control WS (`8001` ws, `8002` wss) | One-time TV "Allow" popup -> persisted `token` | **NO** (Tizen sandboxes apps; receiver auto-launched via `ed.apps.launch` on demand) | `ms.remote.control` `SendInputString` (Base64) + `ed.apps.launch` deep-link payload | `Move` / `Click` via remote WS or Tizen Browser `/canvas` | Samsung SmartView / DLNA + Tizen Browser `/canvas` | `receivers/tizen-web` (`.wgt`) |
| **LG webOS (4-24)** | SSAP WebSocket (`3000` ws, `3001` wss) | One-time TV prompt -> persisted `client-key` | **NO** (webOS runs one foreground app; receiver auto-launched via `ssap://system.launcher/launch`) | `ssap://com.webos.service.ime/insertText` + `sendEnterKey` + launcher `params` | **YES** (Dedicated `getPointerInputSocket` binary/text socket for delta dx/dy & click) | DIAL / DLNA + webOS Browser `/canvas` | `receivers/webos-ipk` (`.ipk`) |
| **Roku OS (10+)** | Roku ECP HTTP (`8060`) + SSDP `roku:ecp` | None on local LAN/hotspot (must enable *Control by mobile apps* on Roku) | **NO** (Single active SceneGraph channel; auto-launched via `POST /launch/dev`, exits cleanly on `Back`) | `POST /keypress/Lit_<url-encoded-char>` + `POST /search/browse` | D-Pad emulation (Roku has no OS mouse cursor) | Roku Play on Roku / ECP `input` + Receiver `.zip` | `receivers/roku-brightscript` (`.zip`) |
| **Hisense VIDAA / V Home OS** | RemoteNow MQTT over TLS/TCP (`36669`) + SSDP | One-time 4-digit PIN displayed on TV | **NO** (Foreground VEWD/HTML5 app only; launched via RemoteNow app topic or browser `/canvas`) | MQTT UTF-8 `keyboard` topic + app launch URI | D-Pad / browser `/canvas` | DLNA / VIDAA Browser `/canvas` | `receivers/vidaa-web` (HTML5/VEWD) |
| **Apple tvOS (16+)** | Companion Link / MediaRemote (`MRP`, `49152+` / `7000`) | 4-digit HomeKit/AirPlay/Companion PIN (HAP/SRP) | **NO** (tvOS forbids system-wide overlays; SwiftUI receiver runs in foreground, `NWListener` `:8765` active while foregrounded) | Companion `HID` / `TextInput` & Siri intent | Touch surface swipe via Companion/MRP | **YES — AirPlay 2 HTTP** (`POST /play` directly pointing to phone `http://<phone-ip>:8080/media/{id}`) | `receivers/tvos-swift` (`.ipa` / Xcode) |

## 4. Media Rotation & Aspect Ratio Architecture

- **Android / Fire OS**: `Media3` `PlayerView` uses `app:surface_type="texture_view"` instead of `SurfaceView`. When rotating `90°` or `270°`, the container swaps width/height constraints prior to applying `rotation = degrees` so the video is never clipped by a portrait/landscape parent bounding box.
- **Web TVs (Tizen, webOS, VIDAA) & Vega OS**: CSS `transform: rotate(...) scale(...)` inside an explicit aspect-ratio viewport container paired with `object-fit: contain | cover | fill`.
- **Roku SceneGraph**: `Video` / `Poster` node `rotation` (radians around `scaleRotateCenter`) combined with calculated `width`/`height` aspect bounding box.
- **Apple tvOS**: `AVPlayerLayer.videoGravity` (`resizeAspect`, `resizeAspectFill`, `resize`) + `CGAffineTransform(rotationAngle:)` inside an aspect-locked container.
