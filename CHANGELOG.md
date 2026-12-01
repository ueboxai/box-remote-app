# Changelog

All notable changes to this project are listed here. Versions follow [Semantic Versioning](https://semver.org/).

## [Unreleased]

### Android

- Pick the model, thinking level and approval level per chat; full access asks for confirmation first.
- New chats can start in a chosen project with a chosen model and approval level.
- Images produced by tools show as thumbnails and open full screen with zoom.
- Search, pin, rename, archive (swipe, with undo) and delete chats.
- Sending while a run is in progress steers that run.
- Scan a QR code to pair; one link carries every LAN address plus the relay, and the app picks the route.

### Protocol v1 additions

- `/rc/options`, chat settings, chat management, media and `steer`, each behind a feature flag (sections 3.4–3.7).

### Android 0.1.0

- Pair with a desktop app by link, over LAN or through the relay; pair several computers and switch between them.
- Chat list with running state; chat view with Markdown, code blocks with copy, tool chips and live streaming.
- Send, start a new chat, stop a run.
- Approve tool calls and answer questions in the app or from a notification.
- Background alerts through a foreground service, without Google Play services.
- Tokens and relay keys stored with the Android Keystore.
- Light and dark themes.

### Relay 0.1.0

- End-to-end encrypted WebSocket relay; host credentials checked against an HTTP endpoint or a shared secret.

### Protocol v1

- First published version: [docs/PROTOCOL.md](docs/PROTOCOL.md).
