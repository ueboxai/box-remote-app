# Rebox

[中文](README.zh-CN.md)

Rebox is the phone app for desktop AI agent apps such as [GDBox](https://github.com/ueboxai/gdbox)
and [UEBox](https://github.com/ueboxai/uebox). Pair it with your computer, then from your phone:

- browse chats and read replies as they stream in;
- send messages and start new chats;
- approve tool calls and answer the agent's questions, including from a notification;
- stop a run.

It connects over your local network, or through an end-to-end encrypted relay when you're away.
Any desktop app that implements the [Rebox protocol](docs/PROTOCOL.md) works with it.

## Repository

| Path                                 | What                                                    |
| ------------------------------------ | ------------------------------------------------------- |
| [`android/`](android)                | The Android app (Kotlin, Jetpack Compose)               |
| [`relay/`](relay)                    | Reference relay server (Node.js)                        |
| [`docs/PROTOCOL.md`](docs/PROTOCOL.md) | The protocol a desktop app implements to work with Rebox |

iOS is planned.

## Using it

1. In your desktop app, turn on remote access and create a pairing link
   (GDBox / UEBox: Settings → Remote access).
2. Paste the link into Rebox, or share it to Rebox from another app.

Background alerts keep a connection open with a foreground service, so they don't depend on
Google Play services.

## Making your app work with Rebox

Implement [docs/PROTOCOL.md](docs/PROTOCOL.md) in your desktop app. The GDBox source
(`src/main/remote/` in [ueboxai/gdbox](https://github.com/ueboxai/gdbox)) is a complete reference
host with tests. Rebox shows each computer with the product name your app reports.

## Building

Android: JDK 17 and the Android SDK (platform 36).

```bash
cd android
./gradlew :app:assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:testDebugUnitTest
```

Relay: Node.js 22. See [relay/README.md](relay/README.md).

## Security

Traffic through the relay is encrypted end to end with AES-256-GCM. The key travels in the
pairing link's fragment, so the relay never sees it. Device tokens are stored in the Android
Keystore. To report a vulnerability, open a private security advisory on this repository.

## License

[MIT](LICENSE)
