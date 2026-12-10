# Rebox Protocol v1

[中文](PROTOCOL.zh-CN.md)

Rebox is a phone client for desktop AI agent apps ("boxes"). Any desktop app that implements
this protocol can be paired with and controlled from Rebox: GDBox and UEBox do, and so can yours.

There are three roles:

- **Host** — the desktop app. It serves the API below on a local port.
- **Client** — Rebox, or any other client that speaks this protocol.
- **Relay** (optional) — a WebSocket relay for reaching a host outside the LAN. It only sees
  ciphertext. A reference implementation lives in [`relay/`](../relay).

All payloads are JSON. Text is UTF-8. Unless stated otherwise, every path below is relative to
the host's base URL (LAN) or is carried inside a relay channel (relay).

## 1. Versioning

The protocol version is an integer, currently `1`. A host reports it in `GET /rc/info` and in
the pairing response.

- Adding a field, an endpoint, an event type or a feature flag does **not** change the version.
- Changing or removing the meaning of anything that exists does.
- Clients and hosts must ignore fields and event types they don't know.
- A client that sees a version higher than it supports should refuse to pair and ask the user to
  update the app.

## 2. Pairing links

The host shows a pairing link (and may show it as a QR code). A link carries a one-time pairing
code and everything needed to reach the host.

**LAN**

```
http://<address>:<port>/?code=<CODE>&lan=<address>:<port>,…
```

**Relay**

```
https://<relay-origin>/relay/h/<hostId>/#k=<key>&code=<CODE>&lan=<address>:<port>,…&relays=<origin>,…
```

One link should carry every route the host has: when the relay is online, the host gives the relay
link with all its LAN addresses in `lan`; otherwise it gives the first LAN address as the link and
the rest in `lan`. Hosts should show the link as a QR code.

- `CODE` — 8 characters from `ABCDEFGHJKMNPQRSTUVWXYZ23456789`. Valid for 10 minutes, single use.
- `hostId` — `[A-Za-z0-9_-]{22,64}`, chosen by the host and stable across restarts.
- `lan` (optional) — other LAN addresses of the host as `address:port`, comma-separated, best
  first. Clients probe all of them in parallel (`GET /rc/info` with a short timeout) and use the
  first that answers. They should try the relays at the same time rather than after the LAN probes
  time out, and still prefer the LAN when it answers. They should choose again on each reconnect and
  when the phone's network changes, so a phone that comes home switches back to the LAN. When the
  host reports `lan` in `/rc/info`, those addresses are tried too, ahead of this list (3.1).
- `relays` (optional, relay links only) — other relays the host is connected to, as origins
  (`https://relay.example.com`), comma-separated. See 6.5.
- `key` — 32 random bytes, base64url without padding. It is in the URL **fragment**, so browsers
  never send it to the relay. It is the end-to-end key for the relay channel (section 6).

Opening either link in a browser should give a usable web page (the host serves one at `/`), so
users without the app can still get in. Rebox parses the link instead.

## 3. Host API

### 3.1 Discovery (no auth)

`GET /rc/info`

```json
{
  "protocol": 1,
  "product": { "id": "gdbox", "name": "GDBox", "version": "0.1.0" },
  "host": "DESKTOP-J8NONVK",
  "features": ["newChat", "stop", "approvals", "questions", "settings", "manage", "media", "steer", "rewind", "upload", "outputs", "skills", "compact", "resume", "team", "goal", "changes"],
  "instance": "pZ3kq0cV8sJx1LhA",
  "lan": ["192.168.1.5:17880"]
}
```

- `product.id` — stable lowercase id of the desktop app. `product.name` — display name.
- `host` — the computer's name, shown to the user.
- `features` — optional capabilities this host supports (see 3.5). Clients hide what's missing.
- `instance` (optional) — an opaque id for this app on this computer; it survives restarts and must
  not reveal `hostId`. A client that knows it should ignore a LAN address whose `/rc/info` reports
  a different one: the address now belongs to another computer.
- `lan` (optional) — the LAN addresses the host can be reached on right now, as `address:port`;
  empty when LAN access is off. Clients remember it and try it
  together with the list from the pairing link, newest report first, so a computer that got a new
  address is found again. Each report replaces the previous one. The list from the pairing link is
  kept: it may hold a hostname or VPN address the user typed in, which the host cannot report.
- Over a relay, the host may also return `tier` (`free` or `plan`) and, on `free`, an `upgradeUrl`.
  It may then leave costly features out of `features` (see 6.4).

### 3.2 Pairing

`POST /rc/pair` with `{ "code": "ABCD2345", "name": "Pixel 9" }`

`200`:

```json
{ "token": "<device token>", "scope": "operate", "protocol": 1, "product": { … }, "host": "…", "features": [ … ] }
```

- `name` is the device name the host lists under paired devices.
- `token` is a long-lived device token (the reference host uses 32 random bytes, base64url). Hosts
  must store only a hash of it. Tokens unused for 30 days should expire.
- `scope` is `read` or `operate`, chosen by the user when creating the link.
- `401 { "error": "invalidCode" }` — wrong, expired or already used code.
- `429 { "error": "locked" }` — too many failures from this address; try again later.

### 3.3 Authentication

Every other endpoint needs `Authorization: Bearer <token>`.

| Status | Body                         | Meaning                                         |
| ------ | ---------------------------- | ----------------------------------------------- |
| 401    | `{ "error": "unauthorized" }` | Token unknown or revoked. The client should re-pair. |
| 403    | `{ "error": "readOnly" }`     | The device has `read` scope.                    |
| 429    | `{ "error": "locked" }`       | Too many failures from this address.            |

`GET /rc/me` → `{ "name": "Pixel 9", "scope": "operate" }`

### 3.4 Reading

`GET /rc/chats`

```json
{
  "chats": [
    {
      "id": "c1",
      "title": "Add a double jump",
      "updatedAt": 1764590000000,
      "preview": "Done. Second jump is 85% height.",
      "project": "Pixel Runner",
      "running": false,
      "pinned": false
    }
  ]
}
```

Pinned chats first, then newest first. `preview` and `project` are optional. `updatedAt` is Unix milliseconds.

`GET /rc/chats/<id>`

```json
{
  "messages": [
    { "id": "u1", "role": "user", "text": "Add a double jump", "tools": [] },
    { "id": "m1", "role": "assistant", "text": "Done …", "tools": ["read_file", "edit_file"], "status": "done" }
  ],
  "pending": [ /* approval / question events still waiting, see section 4 */ ]
}
```

- `text` is Markdown.
- `tools` lists tool names in call order.
- `outcome` (optional): `stopped` or `error`.
- `media` (optional, feature `media`): images in this message, as
  `[{ "id": "1.0", "kind": "image" }]`. On assistant messages these are images produced by tools;
  on user messages, images the user sent (ids like `3.u0`). Only ids are given, never paths.
- `outputs` (optional, assistant messages, feature `outputs`): audio, video and 3D models produced by
  tools, as `[{ "id": "4.o0", "kind": "audio", "name": "dawn.mp3", "size": 1630000 }]`. `kind` is
  `audio`, `video` or `model`; `size` is in bytes. Files that no longer exist on the host are left out.
- `files` (optional, user messages): other files sent with the message, as
  `[{ "name": "notes.pdf", "kind": "document" }]`. `kind` is `document`, `excel`, `video` or `audio`.
- `404 { "error": "notFound" }` if the chat doesn't exist.

`GET /rc/chats/<id>/media/<mediaId>?size=thumb|full` (feature `media`) returns the image as JPEG,
scaled so the longest edge is at most 360 px (`thumb`, the default) or 1280 px (`full`). The host
resolves the id against that chat's own messages, so a client can't ask for arbitrary files.
`full` needs the feature `mediaFull`; without it the host answers `402 { "error": "planRequired" }`
and the client shows the thumbnail.

`GET /rc/chats/<id>/media/<mediaId>/original?part=<n>` (feature `mediaOriginal`) returns the image
as stored on the host (not re-encoded), in 512 KB parts like outputs, for saving and sharing. Over the
relay without a subscription it returns `402 planRequired`.

`GET /rc/chats/<id>/outputs/<outputId>?part=<n>` (feature `outputs`) returns bytes
`n × 512 KB` to `(n + 1) × 512 KB` of that output as `application/octet-stream`, so each part fits in
one relay frame. Part `0` is the default. A part past the end is `404`. Clients fetch parts in order
until they have `size` bytes. Replies often link these files by their path on the host; clients
can match a link to an output by file name.

With feature `resume`, `GET /rc/chats/<id>` also has `"live": { "seq": 12, "parts": [{ "kind": "text", "text": "…" }, { "kind": "tool", "name": "read_file" }] }`
while the chat is running: the turn so far, in order. The half-written assistant message on disk is
left out of `messages` then, since it lags behind. Live `text` and `tool` events carry the same
`seq`, so after a reconnect a client starts from `live` and skips events with `seq` at or below it.

Each item of `parts` (a reply's `timeline` uses the same kinds, plus `steer` for text the user
added mid-run):

- `{ "kind": "text", "text" }`: assistant text.
- `{ "kind": "tool", "name", "target"? }`: a tool call. `target` is what it acted on (a file, a
  command, a URL), one line at most.
- `{ "kind": "answer", "answers": [{ "header", "text" }], "auto"? }`: the result of a question, one
  entry per question. An empty `text` means that question was left to the agent; `auto` means nobody
  answered and the host picked the recommended options when the countdown ran out.

`live` may also carry `toolsRunning` (how many tools have not finished; `0` means the model is
deciding its next step) and `plan` (the agent's steps: `[{ "content", "status" }]`, `status` is
`pending`, `in_progress` or `completed`). A reply has `timeline` only when it contains steered text
or an answered question.

With feature `goal`, `GET /rc/chats/<id>/goal` returns `{ "objective", "settled" }` for the goal set
with `/goal`, or `404` when there is none. Clients re-read it when a turn starts and ends.

With feature `changes`, assistant messages have `"changes": [{ "id": "4.c0", "path", "created",
"added", "removed" }]`, one entry per file the turn changed (consecutive edits of a file merged).
`added` and `removed` are `-1` when the file is too large to count. `GET /rc/chats/<id>/changes/<changeId>`
returns `{ "path", "created", "lines", "truncated"? }`: changed lines with 3 lines of context, each
`{ "kind": "same" | "add" | "remove", "text", "oldLine"?, "newLine"? }`, and unchanged stretches
collapsed into `{ "kind": "gap", "count" }`.

### 3.5 Acting (`operate` scope)

| Request                                                          | Feature     |
| ---------------------------------------------------------------- | ----------- |
| `POST /rc/chats` `{ "text" }` → `{ "ok": true, "chatId" }`         | `newChat`   |
| `POST /rc/chats/<id>/send` `{ "text" }`                           | (always)    |
| `POST /rc/chats/<id>/stop`                                        | `stop`      |
| `POST /rc/chats/<id>/approval` `{ "toolCallId", "verdict" }`      | `approvals` |
| `POST /rc/chats/<id>/question` `{ "toolCallId", "action", "answers"? }` | `questions` |

- `verdict`: `approve`, `always` (approve for the rest of this chat) or `reject`.
- `action`: `accept` (with `answers`: one free-text string per question, in order; for a
  multi-select question the client joins the chosen labels, Rebox uses `、`), `decline` (let the
  agent decide), `cancel` (stop asking) or `hold` (the user started answering, so cancel the
  automatic answer for this question; older hosts reply `400`, which the client can ignore).
- Success: `200 { "ok": true }`.
- The host couldn't do it: `409 { "ok": false, "error": "<code>" }`. Known codes: `busy` (the chat
  is already running), `offline` / `noWindow` / `timeout` (the desktop UI didn't respond). Treat
  unknown codes as a generic failure.
- `400 { "error": "empty" | "badRequest" }`, `413 { "error": "tooLong" }` (text over 20 000 chars).

With feature `steer`, `send` while the chat is running adds the text to the current run instead of
returning `busy`, the same as typing during a run on the desktop.

Writes should go through the same path as the desktop UI, so what the phone sends shows up on
the desktop as if typed there.

### 3.6 Settings (feature `settings`)

`GET /rc/options`

```json
{
  "models": [{ "providerId": "box-plan", "providerName": "Box Plan", "modelId": "opus", "name": "Opus 5.5", "badge": "Pro" }],
  "defaultModel": { "providerId": "box-plan", "modelId": "opus" },
  "approvalModes": ["read-only", "ask", "auto-edit", "yolo"],
  "defaultApprovalMode": "auto-edit",
  "projects": [{ "name": "Pixel Runner", "path": "D:/games/pixel", "connected": true }]
}
```

`GET /rc/chats/<id>/settings`

```json
{
  "model": { "providerId": "box-plan", "modelId": "opus" },
  "approvalMode": "auto-edit",
  "thinkingLevel": "auto",
  "thinkingLevels": ["auto", "low", "medium", "high"],
  "project": { "name": "Pixel Runner", "path": "D:/games/pixel" }
}
```

With feature `skills`, `/rc/options` also has `"skills": [{ "name", "label"?, "description" }]`, the skills
enabled on the host. `label` and `description` follow the host's UI language; show `name` when there is no `label`.
Writing `$<name>` in a message uses that skill. A message starting with
`/goal ` or `/team ` starts goal or team mode, the same as on the desktop.

With feature `compact`, the chat settings also have
`"contextUsage": { "tokens": 168400, "contextWindow": 200000 }` (or `null` before the first run), and
`POST /rc/chats/<id>/compact` (`operate`) compacts the context. It returns
`{ "tokensBefore", "tokensAfter", "contextWindow" }`, or `409` with `error` set to `busy`, `empty`,
`too-short`, `already-compact`, `summary-failed` or `error`.

`POST /rc/chats/<id>/settings` (`operate`) with any of `model`, `approvalMode`, `thinkingLevel`.
Changing the model while the chat is running returns `409 { "error": "busy" }`. Clients should
confirm `yolo` with the user before sending it.

`POST /rc/chats` also accepts `settings` (same shape) and `project` (`{ name, path? }`), applied
before the first run starts.

### 3.7 Managing chats (feature `manage`, `operate` scope)

| Request                                          | Effect                         |
| ------------------------------------------------ | ------------------------------ |
| `POST /rc/chats/<id>/rename` `{ "title" }`        | Rename                         |
| `POST /rc/chats/<id>/pin` `{ "pinned": bool }`    | Pin or unpin                   |
| `POST /rc/chats/<id>/archive` `{ "archived": bool }` | Archive or restore          |
| `POST /rc/chats/<id>/delete`                      | Delete; `409 busy` if running  |

### 3.8 Rewinding (feature `rewind`, `operate` scope)

| Request                                                     | Effect                                              |
| ----------------------------------------------------------- | --------------------------------------------------- |
| `POST /rc/chats/<id>/regenerate` `{ "messageId" }`           | Drop this assistant message and everything after it, then rerun the user message before it |
| `POST /rc/chats/<id>/edit` `{ "messageId", "text" }`         | Drop this user message and everything after it, then send `text` in its place (images on the original message are kept) |

Both return `409 busy` while the chat is running and `409 notFound` when `messageId` isn't a
message of the right role. The new run streams through the usual live events.

### 3.9 Attachments (feature `upload`, `operate` scope)

Files go up in chunks first, so each request fits in one relay frame, then a message refers to them
by id.

| Request                                                        | Response                                 |
| -------------------------------------------------------------- | ---------------------------------------- |
| `POST /rc/uploads` `{ "name", "size", "mime" }`                 | `{ "id" }`; `413 tooLarge` over 50 MB    |
| `POST /rc/uploads/<id>/chunk` `{ "index", "data" }`             | `{ "ok": true }`                         |
| `POST /rc/uploads/<id>/finish`                                  | `{ "ok": true, "id", "name", "size" }`   |

- `data` is base64 of at most 512 KB of raw bytes. Rebox sends 384 KB chunks. Chunks must arrive
  in order (`index` from 0); a wrong index is `400 badRequest`.
- `finish` returns `409 incomplete` if the bytes received don't add up to `size`.
- `send` and `POST /rc/chats` take `"files": ["<id>", …]` (up to 10). `text` may be empty when
  `files` isn't. An unknown or unfinished id is `400 badRequest`.
- A message with files is never steered into a running turn; the host waits for the turn to end and
  sends it as the next one.
- The host treats files the way its own composer does: images inline, documents and spreadsheets
  parsed to text, audio and video passed by path, anything else passed by path. Uploads are
  deleted after a day.

### 3.10 Team mode (feature `team`)

`GET /rc/chats/<id>/team` returns the team of a chat started with `/team`, or `404` if it has none:

```json
{
  "objective": "A neon top-down shooter",
  "producer": "waiting",
  "awaiting": ["Axing"],
  "verdict": null,
  "verdictStale": false,
  "deliveries": 1,
  "ended": false,
  "members": [{ "name": "Axing", "role": "Gameplay", "model": "opus", "status": "working",
                "activity": "调用 write_local_file scripts/player.gd", "assignment": "Player movement" }],
  "board": [{ "id": "t1", "title": "Player movement", "owner": "Axing", "status": "doing" }],
  "jobs": [{ "id": "j1", "member": "Mo", "title": "Neon sprites", "outcome": "done",
             "startedAt": 1764590000000, "endedAt": 1764590300000, "hasReport": true }]
}
```

- `producer`: `working` (planning), `waiting` (blocked until the members in `awaiting` deliver) or `idle`.
- Member `status`: `working`, `waiting` (for a reply), `assigned` (has work, not started), `delivered`,
  `stopped` (with `reason`) or `idle`. `activity` is the host's raw line, usually `调用 <tool> <target>`.
- Board `status`: `todo`, `doing`, `done` or `blocked`. `jobs` are newest first.
- `GET /rc/chats/<id>/team/jobs/<jobId>` returns `{ "report": "…" }`, the member's report as Markdown.

While a team runs, the host sends `team` whenever the roster, board, jobs or who is running changes,
and `team-activity` for every step a member takes. Team runs never ask for tool approvals.

## 4. Live events

`GET /rc/events` as a WebSocket.

1. The client's first message must be `{ "type": "auth", "token": "<token>" }` within 10 seconds.
2. The host replies `{ "type": "ready", "scope": "operate" }`, or closes with `4003` (bad token) or
   `4001` (no auth in time).
3. After that the host pushes one JSON event per message. Every event has `type`, `chatId` and
   `sessionId`.

| `type`             | Extra fields                                     | Meaning                                  |
| ------------------ | ------------------------------------------------ | ---------------------------------------- |
| `started`          |                                                  | A run started                            |
| `text`             | `text`                                           | Assistant text delta; append in order    |
| `tool`             | `toolName`, `target`?                            | A tool call started                      |
| `tool-done`        | `toolName`, `plan`?                              | That tool call finished                  |
| `report`           | `status` (`running`/`done`/`blocked`), `message` | The agent reported progress in words     |
| `progress`         | `toolName`, `text`                               | One progress line from a long tool       |
| `team`             |                                                  | Team state changed; re-read `/team`      |
| `team-activity`    | `member`, `text`, `at`                           | A team member just did something         |
| `approval`         | `toolCallId`, `toolName`, `risk`, `allowAlways`  | Waiting for the user to approve          |
| `approval-settled` | `toolCallId`                                     | That approval was answered or timed out  |
| `question`         | `toolCallId`, `questions[]`, `autoAnswerAt`?     | The agent asked the user something       |
| `question-held`    | `toolCallId`                                     | That question no longer answers itself   |
| `question-settled` | `toolCallId`, `action`?, `answered`?, `auto`?    | That question was answered or cancelled  |
| `done`             |                                                  | The run finished                         |
| `stopped`          |                                                  | The run was stopped                      |
| `error`            | `message`                                        | The run failed                           |
| `released`         |                                                  | The chat can take a new message          |

`questions[]` items: `{ "header", "question", "multiSelect", "options": [{ "label", "description" }] }`.

- `autoAnswerAt` (Unix milliseconds): if nobody has answered by then, the host continues with the
  first option of each question. Only present when the approval mode is `yolo`. It comes with `now`,
  the host's own time when it sent the event: the two clocks may disagree, so clients work out the
  time left as `autoAnswerAt - now`. Clients show a
  countdown and send `hold` as soon as the user touches the card; after `question-held` they stop
  counting.
- On `question-settled`, `action` is `accept`, `decline` or `cancel`; `answered` is the result per
  question, `[{ "header", "text" }]`; `auto` means the host picked when the countdown ran out.
  Clients keep it on the turn's timeline.
- A host that sends `tool-done` lists `toolDone` in `features`. Without it a client cannot tell
  when a tool has finished.
- `plan` on `tool-done` is only sent when `update_plan` finishes and is the whole list at that
  moment. `tool-done` shares the `seq` numbering with `tool`.

After `done`, `stopped` or `error`, reload the chat with `GET /rc/chats/<id>` to get the final
messages. Approvals and questions still waiting are also returned in `pending`, so a client that
connects late sees them. Right after `ready` the host also sends every `approval` and `question`
that is still waiting, in any chat, so a client that was disconnected can still alert the user;
clients must accept the same `toolCallId` twice.

The host pings each connection (about every 30 seconds) and drops one that did not answer the
previous ping. Clients should do the same, and reconnect with backoff.

## 5. Security requirements for hosts

- Remote access is **off by default**. Turning it on is a user action.
- Pairing codes are single-use and expire after 10 minutes. Device tokens are stored hashed, can
  be revoked one by one, and revoking closes that device's live event socket.
- Throttle failed pairing and auth attempts per address.
- Let the user see and choose the scope (`read` or `operate`) when showing a pairing link.
- Expose only the endpoints in this document. No file system access, no direct tool calls.
- If only the relay is enabled, bind to `127.0.0.1`.

## 6. Relay transport

Use the relay when the client can't reach the host directly. Both sides connect out to the relay;
the relay pairs them by `hostId` and forwards frames it cannot read.

### 6.1 Host ↔ relay

The host opens `wss://<relay-origin>/relay/host` and sends:

```json
{ "t": "hello", "key": "<relay credential>", "hostId": "<hostId>" }
```

The relay checks `key` (the official relay accepts a UEBox Box Plan key; a self-hosted relay uses
a shared secret) and replies `{ "t": "ready", "tier", "used", "limit" }` (see 6.4). Close codes:

| Code | Meaning                                                     |
| ---- | ----------------------------------------------------------- |
| 4000 | Malformed hello                                             |
| 4001 | No hello within 10 seconds                                  |
| 4003 | Credential rejected                                         |
| 4009 | `hostId` is held by another credential                      |
| 4010 | Replaced by a newer connection with the same `hostId`        |
| 4029 | Too many hosts for this credential                          |

After `4003`, `4010` and `4029` the host should retry slowly (about once a minute): retrying at once
cannot succeed, and after `4010` two instances would keep replacing each other. The host should ping
the relay and reconnect when a ping goes unanswered; a computer that slept does not see its
connection close. The relay pings hosts and clients (about every 30 seconds) and drops any that did
not answer the previous ping, so a peer that vanished stops holding a slot.

Then:

- Relay → host: `{ "t": "open", "ch" }` when a client connects, `{ "t": "data", "ch", "d" }` for
  each client frame, `{ "t": "close", "ch" }` when it leaves, `{ "t": "page", "id" }` when a browser
  asks for the web page.
- Host → relay: `{ "t": "data", "ch", "d" }`, `{ "t": "close", "ch" }`, `{ "t": "page", "id", "html" }`.

### 6.2 Client ↔ relay

- `GET /relay/h/<hostId>/` returns the host's web page (requested from the host over its socket).
- WebSocket `/relay/c/<hostId>` is a channel to the host. The relay closes it with `4404` if the
  host is offline, `4029` if the host already has too many clients and `4402` when the account's
  traffic for the month is used up.

Every WebSocket message on a client channel is one encrypted frame.

### 6.3 Frames

```
frame = base64url( iv[12] || ciphertext || tag[16] )
```

AES-256-GCM. The key is the 32-byte `key` from the pairing link, the IV is 12 random bytes per
frame, and the additional authenticated data is the UTF-8 bytes of `hostId`. A frame that fails
to decrypt is dropped silently.

The plaintext is a JSON object with a `kind`:

| Direction        | `kind`     | Fields                                           |
| ---------------- | ---------- | ------------------------------------------------ |
| host → client    | `hello`    | `nonce`                                          |
| client → host    | `req`      | `id`, `method` (`GET`/`POST`), `path`, `headers`, `body`? |
| host → client    | `res`      | `id`, `status`, `body`, `encoding`?, `contentType`? |
| client → host    | `ws-open`  |                                                  |
| client → host    | `ws-send`  | `data`                                           |
| host → client    | `ws-msg`   | `data`                                           |
| host → client    | `ws-close` | `code`                                           |

- When a channel opens, the host sends `hello` with a random `nonce`. Every client frame on that
  channel must carry the same `nonce` and a `seq` that increases by at least one. The host drops
  frames with a wrong nonce or a non-increasing `seq`, so the relay can't replay frames from
  another channel. Host frames carry their own increasing `seq`.
- `req` is an HTTP request to the host API. Only paths starting with `/rc/` are forwarded, and
  only the `authorization` header is passed through. `body` is the raw JSON string.
- In `res`, a binary response (an image) has `encoding: "base64"`, its `contentType`, and the
  bytes base64-encoded in `body`. Relays cap a frame at 1 MB, which is why images are scaled down.
- `ws-open` opens `/rc/events` on the host; `ws-send` / `ws-msg` carry its messages unchanged
  (starting with the `auth` message); `ws-close` reports its close code.
- When the host API is not running, the host answers `req` with `503 { "error": "unreachable" }` and
  `ws-open` with `ws-close` code `1011`, so the client does not wait for a timeout.

### 6.4 Tiers

A relay may put accounts on tiers. The official relay gives every registered account `free` and
subscribers `plan`; each tier has a cap on hosts, clients per host and traffic per month.

- `ready` carries `tier`, `used` and `limit` (bytes this month). The relay sends
  `{ "t": "usage", "used", "limit" }` now and then, and `{ "t": "quota", "used", "limit" }` when
  the limit is reached, after which it closes the account's clients with `4402`. A `ready` without
  `tier` means `plan`.
- The host adds `x-rebox-route: relay` and `x-rebox-tier: <tier>` to every request it forwards to
  its own API. The client can't set these: the host drops all client headers except `authorization`.
- On `free`, the host may withhold costly features: it leaves them out of `/rc/info` `features`,
  adds `tier` and `upgradeUrl`, and answers their endpoints with `402 { "error": "planRequired" }`.
  The official hosts withhold `mediaFull`, `upload` and `outputs`. Over the LAN nothing is withheld.
- Clients should show a withheld feature as locked and open `upgradeUrl` in the browser, not hide it.

### 6.5 Several relays

A host may stay connected to several relays at once, for example one in mainland China and one
overseas. The pairing link points at one of them and lists the others in `relays`. The client keeps
the whole list and, when it has to use a relay, opens a channel on each and sends `GET /rc/info`
through all of them; it uses the first that answers and closes the rest. The answer goes all the
way to the host, so the winner is the fastest path end to end, wherever the phone and the computer
are. The relay key and `hostId` are the same on every relay.

## 7. Implementing a host

A host is conformant when it:

1. Serves sections 3 and 4 under `/rc/`, with the error codes listed.
2. Reports `protocol`, `product` and `host` in `/rc/info` and in the pairing response.
3. Meets the security requirements in section 5.
4. If it supports the relay, implements section 6 exactly: frame format, AAD, nonce and `seq`
   checks, and the `/rc/` path filter.

The GDBox source (`src/main/remote/` in [ueboxai/gdbox](https://github.com/ueboxai/gdbox)) is a
complete reference host, including tests for every rule above.
