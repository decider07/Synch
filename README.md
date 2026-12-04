# Universal Mobile-Hotspot TV Remote & Local Media Casting Ecosystem (`CYTV`)

An offline-capable, zero-router Smart TV remote control, live drawing/laser presenter, and local ordered media drop ecosystem across **Android TV / Google TV / Fire OS**, **Amazon Vega OS (Kepler)**, **Samsung Tizen**, **LG webOS**, **Roku OS**, **Hisense VIDAA**, and **Apple tvOS**.

See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) for the full architecture diagrams and per-OS capability matrix.

## Modules

- [shared](shared): Kotlin Multiplatform (`commonMain`, `androidMain`, `jvmMain`, `iosMain`) protocol models (`WsMessage`, `ReceiverStatus`, `MediaQueueItem`, `MediaTransform`), hotspot-aware subnet scanner, per-OS shell/key/URL/app translators, and unit tests.
- [mobile-remote](mobile-remote): Phone controller (Android Jetpack Compose + Glance AppWidget + Ktor CIO `:8080` HTTP `206 Partial Content` media server + 7 `TvControlDriver` implementations; iOS SwiftUI/Compose bridge + WidgetKit AppIntents + Swift HTTP Range server).
- [receivers/android-fireos](receivers/android-fireos): Headless boot-started Android TV / Google TV / Fire OS 5-8 APK (`:8765`, `FastInputDaemon`, `TYPE_APPLICATION_OVERLAY` floating laser, Media3 `TextureView` ordered queue, Coil slideshow + Ken Burns).
- [receivers/vega-os](receivers/vega-os): Amazon Vega OS (Kepler) React Native for Vega `.vpkg` package + headless service.
- [receivers/web-shared](receivers/web-shared): Shared TypeScript HTML5 `<canvas>` + `<video>`/`<audio>`/`<img>` queue engine used by:
  - [receivers/tizen-web](receivers/tizen-web) (`.wgt`)
  - [receivers/webos-ipk](receivers/webos-ipk) (`.ipk`)
  - [receivers/vidaa-web](receivers/vidaa-web) (VIDAA HTML5/VEWD bundle)
- [receivers/roku-brightscript](receivers/roku-brightscript): Roku SceneGraph BrightScript `.zip` channel with TCP/HTTP/WS `:8765` task, ordered playlist, audio view, slideshow, and 2D canvas.
- [receivers/tvos-swift](receivers/tvos-swift): Apple tvOS 16+ SwiftUI app (`NWListener` `:8765`, `AVQueuePlayer`, SwiftUI `Canvas`) + zero-install AirPlay 2 HTTP fallback.
- [scripts](scripts): Per-TV sideloading, packaging, and pairing helper scripts.

## Building & Testing

```powershell
# Run shared KMP + Android + Web receiver tests
.\gradlew.bat test
cd receivers\web-shared && npm test
```
