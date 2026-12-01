# Rebox for Android

Kotlin + Jetpack Compose, minSdk 26. Implements the client side of [the Rebox protocol](../docs/PROTOCOL.md).

## Build

JDK 17 and the Android SDK (platform 36). Put `sdk.dir` in `local.properties`.

```bash
./gradlew :app:assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:testDebugUnitTest
```

Release builds are signed with the debug key for now. Set up your own signing config in
`app/build.gradle.kts` before publishing.

## Layout

| Package      | What                                                      |
| ------------ | --------------------------------------------------------- |
| `data`       | Models, pairing link parsing, host storage (Keystore)     |
| `net`        | LAN and relay transports, API client, frame encryption    |
| `core`       | Connection state, chat cache, live events                 |
| `service`    | Foreground service and notifications                      |
| `ui`         | Compose screens and components                            |
