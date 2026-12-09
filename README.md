<p align="center">
  <img src="docs/assets/synch-banner.jpg" alt="Synch — Universal Smart TV Remote" width="100%" />
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Version-2.0.0-C6C5D0?style=for-the-badge" alt="Version 2.0.0" />
  <img src="https://img.shields.io/badge/Kotlin-Multiplatform-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white" alt="Kotlin Multiplatform" />
  <img src="https://img.shields.io/badge/Jetpack_Compose-Monolith_UI-4285F4?style=for-the-badge&logo=jetpackcompose&logoColor=white" alt="Jetpack Compose" />
  <img src="https://img.shields.io/badge/Wake--on--LAN-Magic_Packet-34D399?style=for-the-badge" alt="Wake-on-LAN" />
  <img src="https://img.shields.io/badge/Zero_Router-Hotspot_%26_LAN-1A191B?style=for-the-badge" alt="Zero Router Hotspot & LAN" />
</p>

<p align="center">
  <strong>Offline-capable, zero-router Smart TV remote control, live drawing &amp; laser presenter, local screen/media casting, and Wake-on-LAN — unified in a dark Monolith UI.</strong>
</p>

<p align="center">
  <a href="https://github.com/decider07/Synch/releases/tag/v2.0.0">Download Synch v2.0.0 APKs &amp; View Screenshots →</a>
</p>

---

## Key Features

- **Automatic TV Discovery & OS Fingerprinting**: Concurrent mDNS, SSDP, UDP broadcast, and bounded-concurrency hotspot/LAN sweep (`TvFingerprintProber`) that automatically detects TV model, friendly name, and OS without manual OS picking.
- **Dynamic Per-TV App Shortcuts**: Automatically queries installed apps from the connected TV (Android TV/Fire TV ADB, Samsung Tizen `ed.installedApp.get`, LG webOS `listLaunchPoints`, Roku `/query/apps`) and caches pinned shortcuts per TV device.
- **Wake-on-LAN & Smart Power**: Automatically captures each TV's MAC address while connected and sends a 102-byte UDP magic packet burst (ports 9 & 7) when tapping **Power** on an offline TV, then polls to auto-reconnect.
- **D-Pad + Fullscreen Trackpad**: Tactile D-Pad, repeatable volume/seek pills, live typing & voice search, and an expandable fullscreen gesture trackpad.
- **Zero-Latency Canvas & Laser**: Instant stroke registration with a 2D HSV color palette picker and red laser pointer overlay.
- **Local Media Drop & Screen Mirroring**: Built-in Ktor HTTP Range (`206 Partial Content`) server (`:8080`) for ordered video/audio/image queues, aspect/rotation controls, and live screen + internal audio mirroring.

---

## Supported TV Platforms & Installation Guide

### 1. Mobile Phone App & TV Receivers (`Synch`)

Download pre-built binaries from [**Releases**](https://github.com/decider07/Synch/releases/latest) *(or build from source)*:

| File | Install On | Purpose |
| :--- | :--- | :--- |
| **`Synch-<tag>-mobile.apk`** | **Android Phone** (Android 8.0+) | **Main Controller App.** Universal remote, fullscreen trackpad, Canvas/Laser, Media Drop & Screen Mirroring, and Wake-on-LAN. |
| **`Synch-<tag>-tv-receiver.apk`** | **Android TV / Google TV / Fire TV** *(Optional)* | Enables live Canvas/Laser overlays, ordered Media Drop playback, and `FastInputDaemon`. |
| **`Synch-<tag>-tizen-receiver.wgt`** | **Samsung Tizen TV** *(Optional)* | Unsigned Tizen widget for Canvas/Media Drop *(sign with your TV's DUID certificate in Tizen Studio)*. |
| **`Synch-<tag>-webos-receiver.ipk`** | **LG webOS TV** *(Optional)* | webOS receiver package (`ares-install`) for Canvas/Media Drop. |
| **`Synch-<tag>-roku-receiver.zip`** | **Roku OS** *(Optional)* | Roku BrightScript channel package for Roku Developer Installer. |

> *All TV receivers are optional for basic remote control. Tizen `.wgt` is unsigned so you can sign it with your own TV DUID certificate.*

1. Build from source (Android Phone):
   ```powershell
   .\gradlew.bat :mobile-remote:assembleDebug
   ```
   Output: `mobile-remote/build/outputs/apk/debug/mobile-remote-debug.apk`
2. Install on your Android phone (Android 8.0+):
   ```powershell
   adb install -r mobile-remote\build\outputs\apk\debug\mobile-remote-debug.apk
   ```
3. Connect your phone and TV to the same Wi-Fi **or** turn on your phone's **Mobile Hotspot** and connect the TV to it.

---

### 2. Android TV / Google TV

**Zero-install control** works out of the box via Google TV Remote v2 (`:6466` / `:6467`) or ADB (`:5555`).  
For **live Canvas/Laser overlay, dynamic app list, and ordered Media Drop**, install the optional **Synch Receiver** APK:

1. Enable **Developer Options → USB / Network Debugging** on your TV.
2. Build and sideload the receiver APK:
   ```powershell
   .\gradlew.bat :receivers:android-fireos:assembleDebug
   adb connect <TV_IP>:5555
   adb -s <TV_IP>:5555 install -r receivers\android-fireos\build\outputs\apk\debug\android-fireos-debug.apk
   ```
   Or use the helper script:
   ```powershell
   .\scripts\sideload-android-fireos.ps1 -TvIp <TV_IP>
   ```
3. Grant **Display over other apps** (`SYSTEM_ALERT_WINDOW`) to **Synch Receiver** if prompted so Canvas/Laser overlays appear over any TV app.

---

### 3. Amazon Fire TV / Fire OS

1. On your Fire TV, go to **Settings → My Fire TV → Developer Options** and enable **ADB Debugging** (tap *About → Fire TV* 7 times if Developer Options is hidden).
2. Sideload **Synch Receiver** (optional, required for Canvas/Media Drop):
   ```powershell
   .\scripts\sideload-android-fireos.ps1 -TvIp <FIRE_TV_IP>
   ```
3. Open **Synch** on your phone → tap **Scan Hotspot & LAN** → tap your Fire TV (auto-detected as `FIRE OS`). Accept the ADB authorization prompt on the TV screen.

---

### 4. Samsung Tizen TV (Tizen 5+)

**Native remote control, Wake-on-LAN, and installed apps** work with **zero TV installation**:

1. Ensure the TV and phone are on the same Wi-Fi or phone hotspot.
2. In **Synch**, tap **Scan Hotspot & LAN** (or enter the TV IP). Synch queries `http://<TV_IP>:8001/api/v2/` automatically.
3. Accept the **"Synch Remote" Allow** popup on your Samsung TV. The pairing token and `wifiMac` are saved automatically.
4. *(Optional Receiver `.wgt`)* To use Canvas/Media Drop natively on Tizen:
   ```bash
   ./scripts/package-tizen.sh
   tizen install -n SynchReceiver.wgt -t <TV_TARGET>
   ```

---

### 5. LG webOS TV (webOS 4–24)

**Native remote control, gyro/pointer cursor, installed apps, and Wake-on-LAN** work with **zero TV installation**:

1. On your LG TV, go to **Settings → General → External Device Manager (or Network) → LG Connect Apps** and turn it **ON**.
2. Scan in **Synch** and tap your LG TV; accept the pairing prompt on the TV screen.
3. *(Optional Receiver `.ipk`)* To use Canvas/Media Drop natively on webOS:
   ```bash
   ./scripts/package-webos.sh
   ares-install SynchReceiver.ipk -d <TV_DEVICE>
   ```

---

### 6. Roku OS (Roku 10+)

**Native remote control, voice/search, installed channels, and Wake-on-LAN** work with **zero TV installation**:

1. On your Roku, go to **Settings → System → Advanced system settings → Control by mobile apps → Network access** and set to **Enabled** (or *Permissive*).
2. Scan in **Synch** and tap your Roku TV.
3. *(Optional Receiver Channel `.zip`)* To sideload the SceneGraph receiver:
   ```powershell
   .\scripts\package-roku.ps1
   ```
   Upload the generated `.zip` via Roku Developer Installer (`http://<ROKU_IP>`).

---

### 7. Amazon Vega OS, Hisense VIDAA & Apple tvOS

- **Amazon Vega OS (Kepler)**: Package with `./scripts/package-vega.sh` from [receivers/vega-os](receivers/vega-os).
- **Hisense VIDAA**: Bundle [receivers/vidaa-web](receivers/vidaa-web) using [receivers/web-shared](receivers/web-shared).
- **Apple tvOS 16+**: Open [receivers/tvos-swift](receivers/tvos-swift) in Xcode and deploy to Apple TV (supports native `NWListener :8765` + AirPlay 2 HTTP fallback).

---

### Wake-on-LAN (Power On Sleeping TVs)

1. Enable **Wake on Wi-Fi / Power On with Mobile** in your TV's Network settings (on LG/Samsung/Roku, this is usually under *Network / Mobile TV On*).
2. Connect to the TV **once while it is powered on** — Synch automatically captures and caches its MAC address (or enter the MAC manually in **Connect Smart TV**).
3. When the TV is asleep/offline, tapping the red **Power** button broadcasts a 102-byte WoL magic packet burst and automatically reconnects.

---

## Architecture & Building

See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) for architecture diagrams and per-OS capability matrices.

```powershell
# Run shared KMP + Android unit tests & build debug APKs
.\gradlew.bat :mobile-remote:testDebugUnitTest :mobile-remote:assembleDebug :receivers:android-fireos:assembleDebug

# Run shared web receiver engine tests
cd receivers\web-shared && npm test
```
