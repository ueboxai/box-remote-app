# Changelog

All notable changes to this project are listed here. Versions follow [Semantic Versioning](https://semver.org/).

## [Unreleased]

## [0.3.2] - 2026-12-10

### Android

- Playtests open full screen inside Rebox. A GDBox reply that links a playtest gets a Play now button, and tapping a playtest link anywhere in a chat opens it the same way. Saves are kept, the game pauses when you switch away, and pressing back twice returns to the chat.
- While the agent works, the chat shows its step list and what each tool is working on. Long tool lists fold into one row.
- A question the computer will answer on its own shows a countdown; touching the card stops it. Answered questions stay in the reply.
- Workstation chats have Check project, Publish build and Source history buttons, and the top bar opens the latest build.
- Web addresses written out in a reply are clickable.

## [0.3.0] - 2026-12-03

### Android

- In-app updates: when a new version is out, the chat list shows it at the top. Tap Update to download it and open the system installer. Settings shows the current version and can check for updates.

## [0.2.0] - 2026-12-03

### Android

- The chat list groups chats by project, like the desktop sidebar: pinned chats first, then projects you can expand, then chats without a project. The first five projects show; tap "Show more" for the rest.

## [0.1.1] - 2026-12-03

### Android

- Images written as `![](...)` in a reply no longer show as "!" plus a link.
- When the computer answers through the relay with an error, the app reports it can't connect right away instead of waiting for the other relay to time out.
- Archiving a chat finishes even if you leave the list; undoing an archive that hasn't reached the computer yet no longer gets overridden, and the row returns to its place.

## [0.1.0] - 2026-12-02

First release.

### Android

- Pair with a desktop app by link, over LAN or through the relay; pair several computers and switch between them.
- Chat list with running state; chat view with Markdown, code blocks with copy, tool chips and live streaming.
- Send, start a new chat, stop a run.
- Approve tool calls and answer questions in the app or from a notification.
- Background alerts through a foreground service, without Google Play services.
- Tokens and relay keys stored with the Android Keystore.
- Light and dark themes.
- Pick the model, thinking level and approval level per chat; full access asks for confirmation first.
- New chats can start in a chosen project with a chosen model and approval level.
- Images produced by tools show as thumbnails and open full screen with zoom.
- Search, pin, rename, archive (swipe, with undo) and delete chats.
- Sending while a run is in progress steers that run.
- Scan a QR code to pair; one link carries every LAN address plus the relay, and the app picks the route.
- Copy, regenerate and edit-and-resend messages; voice input.
- Send photos, camera shots and files (up to 50 MB each).
- Play generated music, open videos and 3D models; save images, music, video and models to the phone.
- Insert goal mode, team mode and skills from the "+" panel; see context usage and compact from chat settings.
- Goal progress and team activity at the top of a chat; see which files each turn changed and their diffs.
- Reconnecting or reopening the app resumes a running turn without repeating or dropping text.
- Relays are tried in parallel with the LAN and the fastest is used; the route is chosen again when the phone's network changes.
- Finds the computer again after its LAN address changes; approvals and questions still waiting are re-sent after reconnecting.
- The chat list shows why a computer is unreachable: no network, computer offline, relay data used up, or device limit reached.

### Relay

- End-to-end encrypted WebSocket relay; host credentials checked against an HTTP endpoint or a shared secret.
- Plan tiers limit hosts, phones and monthly traffic; Dockerfile and compose example.
- Peers that stop answering pings are dropped and free their slot; a malformed frame no longer stops the process.

### Protocol v1

- First published version: [docs/PROTOCOL.md](docs/PROTOCOL.md).
- `/rc/options`, chat settings, chat management, media and `steer`, each behind a feature flag (sections 3.4–3.7).
- `/rc/info` may report `instance` and `lan`; skills may carry a `label`; pending approvals and questions are re-sent after `ready`; keepalive pings.
