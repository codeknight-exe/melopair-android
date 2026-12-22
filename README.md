# MeloPair Android

Native Kotlin & Jetpack Compose Android music player with dual-deck equal-power crossfading, self-healing stream caching, synced rooms, lyrics, offline playback, and custom DSP effects.

## Download
- **Direct APK (Latest Release v4.3.4):** [Download app-release.apk](https://github.com/mohit4236b-svg/melopair-android/releases/latest/download/app-release.apk)
- **All Releases:** [GitHub Releases](https://github.com/mohit4236b-svg/melopair-android/releases/tag/v4.3.4)

## Tech Stack
- **Language / UI:** Kotlin, Jetpack Compose, Material 3
- **Media Playback:** AndroidX Media3 (`ExoPlayer` dual-deck engine + `MediaSessionService`)
- **Networking:** OkHttp, YouTube Music InnerTube API (`VISIONOS`, `ANDROID_VR`, `ANDROID`, `IOS` client cascade) with JioSaavn fallback
- **Caching / Offline:** Media3 `SimpleCache` (`MeloPairAudioCache`), LRU memory cache, offline downloads
- **Remote Config / Rooms:** Cloudflare Worker (`cloudflare-worker/`), Firebase Room Sync, local room host server
- **SDK Targets:** `minSdk 24`, `targetSdk 36`, `compileSdk 36`

## Key Features
- **Dual-Deck Audio Engine (`DualDeckAudioEngine.kt`):** Two independent `ExoPlayer` decks (`deckA` / `deckB`) for gapless preloading and equal-power sinusoidal crossfading (`cos` / `sin`).
- **Self-Healing Playback & Cache:**
  - Strict `transitionEpoch` and leak-proof `transitionInProgress` state management so stale async resolves or cancelled crossfades cannot stop the active deck or block `STATE_ENDED`.
  - Cached stream URL validation using `expire=` timestamps (invalidated 10 minutes before expiry) and disk URL cache cleared on app start.
  - Automatic HTTP `403`/`410` recovery that evicts both the cached URL and matching `MeloPairAudioCache` entries before re-resolving.
  - Remote InnerTube client config (`InnerTubeClientConfigManager.kt`) that clears bad configs and falls back to bundled defaults on failure.
- **Audio DSP Pipeline:** 3D spatial / 8D orbit audio, mixer EQ & filters, key-lock tempo (`SonicAudioProcessor`), karaoke vocal cut, loudness guard, sleep fade, silence trimmer, and sub-bass haptics.
- **Background Playback:** Foreground `MediaSessionService` (`mediaPlayback`) with wake lock, Wi-Fi lock, media notification, and automatic audio focus handling.
- **Home Screen Widgets:** Playback, lyrics, and vinyl widgets (`widget/`).

## Project Structure
```text
app/src/main/kotlin/com/melopair/app/
├── cache/        # Media3 SimpleCache, play/search history, commute cache worker
├── db/           # Local database
├── engine/       # DualDeckAudioEngine & custom Media3 AudioProcessors
├── innertube/    # InnerTube search/stream resolver, client config manager, radio
├── lyrics/       # Synced lyrics, translation, emoji mapping, lyric cards
├── model/        # Track, queue, UI state models
├── network/      # OkHttpClient, PlayerClient header matching, Cloudflare config
├── offline/      # Offline download manager
├── rooms/        # Melo Rooms sync, clock sync, live audio broadcaster
├── service/      # MeloPairPlaybackService (MediaSessionService)
├── stems/        # Multi-stem audio engine & ONNX separation
├── sync/         # Cloud & zero-login profile sync
├── ui/           # Compose screens, components, theme, ViewModel
└── widget/       # App widgets
cloudflare-worker/ # Edge config & room worker
```

## Build & Install
Requires Android Studio / JDK 17 and Android SDK 36.

```powershell
# Compile Kotlin
.\gradlew.bat :app:compileDebugKotlin

# Build debug APK
.\gradlew.bat :app:assembleDebug

# Install / update on connected device without losing app data
adb install -r "app\build\outputs\apk\debug\app-debug.apk"
```

For release builds, configure signing locally via `keystore.properties` (excluded from Git via `.gitignore`).

## Notes
- Sensitive files (`keystore.properties`, `*.jks`, `*.keystore`, `local.properties`, `*.apk`, `build/`) are ignored by `.gitignore`.
- See [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) for third-party licenses.

## License
- GNU General Public License v3.0. See [LICENSE](LICENSE).
