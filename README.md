<p align="center">
  <img src="docs/images/icon.png" width="96" alt="Rebox">
</p>

<h1 align="center">Rebox</h1>

<p align="center">
  Your desktop AI agent, on your phone.
  <br>
  <a href="https://github.com/ueboxai/box-remote-app/actions/workflows/ci.yml"><img src="https://github.com/ueboxai/box-remote-app/actions/workflows/ci.yml/badge.svg" alt="CI"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-MIT-black" alt="MIT"></a>
  <a href="docs/PROTOCOL.md"><img src="https://img.shields.io/badge/protocol-v1-black" alt="Protocol v1"></a>
</p>

<p align="center">English · <a href="README.zh-CN.md">中文</a></p>

Rebox is the phone app for desktop AI agent apps such as [GDBox](https://github.com/ueboxai/gdbox)
and [UEBox](https://github.com/ueboxai/uebox). Pair it with your computer and keep working while
you're away from the desk.

<p align="center"><img src="docs/images/screenshots.png" alt="Chat list, chat, approval"></p>

## Features

- **Chats** — browse every chat on your computer, see which ones are running, read replies as they stream in.
- **Send** — reply, start a new chat in a chosen project, or stop a run. Typing while it runs steers the current run.
- **Switch models** — pick the model, thinking level and approval level for each chat.
- **See results** — screenshots and generated images open full screen, with pinch to zoom.
- **Organize** — search, pin, rename, archive (swipe left, with undo) and delete chats.
- **Approve** — tool calls that need your OK show up as a card, and as a notification you can approve from directly.
- **Answer** — when the agent asks you something, pick an option or let it decide.
- **Anywhere** — connect directly on your LAN, or through an end-to-end encrypted relay when you're out.
- **Several computers** — pair more than one and switch between them. Each shows the product it runs.
- **No Google services needed** — background alerts use a foreground service, so they work on phones without Google Play.

## Platforms

| Platform | Status                                          |
| -------- | ----------------------------------------------- |
| Android  | Available, Android 8.0+ ([`android/`](android)) |
| iOS      | In progress, iOS 17+ ([`ios/`](ios))             |

## Desktop apps

Rebox works with any desktop app that implements the [Rebox protocol](docs/PROTOCOL.md).

| App                                        | Status                                                   |
| ------------------------------------------ | -------------------------------------------------------- |
| [GDBox](https://github.com/ueboxai/gdbox) | Implemented, not released yet                            |
| [UEBox](https://github.com/ueboxai/uebox) | In progress                                              |
| Yours                                      | [Implement the protocol](#make-your-app-work-with-rebox) |

## Get started

1. In the desktop app, open **Settings → Remote access**, turn it on and create a pairing link.
   Choose read-only or full control.
2. Open the link on your phone, paste it into Rebox, or share it to Rebox from another app.

To connect from outside your network, turn on the relay on the same settings page. The official
relay is included with UEBox Box Plan; you can also [run your own](relay/README.md).

There's no store release yet. Every [CI run](https://github.com/ueboxai/box-remote-app/actions/workflows/ci.yml)
uploads a debug APK, or you can build it yourself (below).

## How it works

```
 Rebox (phone) ──── LAN: HTTP + WebSocket ───────────▶ Desktop app (host)
       │                                                      ▲
       └──── encrypted frames ──▶ Relay ──── encrypted ───────┘
                                 (sees ciphertext only)
```

- The desktop app serves a small API under `/rc/` on a local port. Remote access stays off until the user turns it on.
- A pairing link carries a one-time code (valid 10 minutes, single use). Pairing exchanges it for a device token, which the host stores hashed and can revoke.
- Through the relay, every frame is encrypted with AES-256-GCM. The key is in the link's `#` fragment, so the relay never receives it. Each channel has a nonce and increasing sequence numbers, so frames can't be replayed.

Details: [docs/PROTOCOL.md](docs/PROTOCOL.md).

## Make your app work with Rebox

1. Implement the host API and event stream in [docs/PROTOCOL.md](docs/PROTOCOL.md) (sections 3–5).
2. Report your product in `GET /rc/info`, e.g. `{ "id": "mybox", "name": "MyBox" }`. Rebox shows it next to the computer name.
3. Optionally support the relay (section 6) and point it at the official relay or your own.

The GDBox source ([`src/main/remote/`](https://github.com/ueboxai/gdbox/tree/main/src/main/remote))
is a complete reference host, with tests for every rule in the protocol.

## Repository

| Path                                   | What                                  |
| -------------------------------------- | ------------------------------------- |
| [`android/`](android)                  | Android app — Kotlin, Jetpack Compose |
| [`ios/`](ios)                          | iOS app — planned                     |
| [`relay/`](relay)                      | Reference relay server — Node.js      |
| [`docs/PROTOCOL.md`](docs/PROTOCOL.md) | The Rebox protocol                    |

## Build

**Android** — JDK 17 and the Android SDK (platform 36):

```bash
cd android
./gradlew :app:assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:testDebugUnitTest
```

**Relay** — Node.js 22:

```bash
cd relay
npm ci && npm test
```

## Roadmap

- iOS app
- QR code pairing
- Store releases (Google Play and Chinese Android stores)
- Push notifications through the relay (needed for iOS)

## Contributing

Issues and pull requests are welcome; see [CONTRIBUTING.md](CONTRIBUTING.md). Please report
security issues privately, as described in [SECURITY.md](SECURITY.md).

## License

[MIT](LICENSE) © ueboxai
