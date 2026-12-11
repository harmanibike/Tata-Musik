# Tata Musik

A lightweight Android music player with a dark interface.

## Current scope
- Local audio library discovery using Android MediaStore.
- Playback through AndroidX Media3.
- Background playback and media notification through MediaSessionService.
- Favorites and playlists are planned for the next implementation stage.
- Official external music providers will be integrated only through their supported APIs and licensing rules.

## Build
Open this project in Android Studio (recent stable version), allow Gradle sync, then run the `:app` configuration.

Requirements: JDK 17, Android SDK 35.

## Privacy
Local library access is used only to list and play audio selected from the device. No account or analytics SDK is included in this starter.

## Status
Initial Android foundation. Not yet built or device-tested.
