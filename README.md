# wlcast-android

Native Android client for **[wlcast](https://github.com/wlcast/wlcast)** built with **Kotlin**, **Jetpack Compose**, **Android MediaCodec**, and **`wlcast-ffi`** (JNI + UniFFI).

## Features

- **Dual transport**: Connect to Linux `wlcast-server` over WebRTC (`host:port` / `https://...`) or peer-to-peer / relay **iroh QUIC** tickets (`wlcast-iroh:...`).
- **Hardware H.264 decoding**: Zero-CPU-copy Annex-B parsing and `MediaCodec` (`video/avc`) decoding with per-`FfiAtlasSlot` cropping.
- **Full remote session controls**: Multi-window switcher, remote app launcher, clipboard sync, IME text commit, and touch-to-pointer forwarding (tap, drag, scroll).
- **Minimal repo footprint**: Prebuilt `arm64-v8a` / `x86_64` `.so` libraries and Kotlin UniFFI bindings are fetched on demand from [`wlcast/wlcast` Releases](https://github.com/wlcast/wlcast/releases).

## Quick Start

```bash
# 1. Fetch prebuilt JNI libraries + Kotlin bindings from wlcast/wlcast Releases
bash scripts/fetch-sdk.sh

# 2. Run JVM unit tests & build Debug APK (requires Android SDK + JDK 17 + Gradle 8.9+)
gradle testDebugUnitTest assembleDebug
```

Or open the repository in **Android Studio** after running `bash scripts/fetch-sdk.sh`.

## Architecture

- `app/src/main/java/io/wlcast/android/video/AnnexBParser.kt` — H.264 Annex-B start-code splitter, SPS/PPS extractor, and IDR detector.
- `app/src/main/java/io/wlcast/android/video/MediaCodecAtlasDecoder.kt` — `MediaCodec` hardware H.264 decoder with dynamic parameter-set rebuild and per-window `Bitmap` cropping.
- `app/src/main/java/io/wlcast/android/session/WlcastSessionViewModel.kt` — `WlcastEventHandler` + `StateFlow` bridge for session lifecycle, window metadata, remote apps, clipboard, and input forwarding.
- `app/src/main/java/io/wlcast/android/ui/WlcastScreen.kt` — Material 3 Jetpack Compose UI for phones and tablets.

## License

MIT
