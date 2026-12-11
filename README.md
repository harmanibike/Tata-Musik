# Tata Musik

A lightweight Android music player with a dark charcoal interface and lime accent.

## Implemented foundation
- Kotlin + Jetpack Compose Android application.
- Local audio discovery through Android MediaStore.
- Playback engine using AndroidX Media3 ExoPlayer.
- MediaSessionService for background/media-session playback.
- Local queue with next/previous controls.
- Compact mini-player with play/pause, shuffle and repeat modes.
- Search by track title, artist, or album.
- Favorites saved locally on the device with SharedPreferences.
- GitHub Actions workflow for building a debug APK.

## Build locally
1. Open the repository in Android Studio.
2. Use JDK 17 and Android SDK Platform 35.
3. Sync Gradle.
4. Run the app configuration on an Android device or emulator.

To build from a terminal with Gradle 8.9:
```bash
gradle --no-daemon assembleDebug
```

The APK output is:
`app/build/outputs/apk/debug/app-debug.apk`

## Permissions
The app requests access to audio files on the device. It does not require an account for local playback.

## Roadmap
- Playlist creation and management.
- Full player screen, seek bar, and elapsed/remaining time.
- Album artwork and lyrics support.
- Optional official provider integrations, subject to each provider's API and licensing terms.

## Project status
Starter implementation is committed. A successful CI build and real-device playback test have not yet been confirmed. No release APK is published yet.
