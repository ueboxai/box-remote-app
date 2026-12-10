# Rebox 协议 v1

[English](PROTOCOL.md)

Rebox 是桌面 AI Agent 应用（统称 box）的手机端。桌面应用只要实现了这份协议，就能和 Rebox
配对、被 Rebox 远程操作：GDBox、UEBox 已经实现，你的应用也可以。

三个角色：

- **主机（Host）**：桌面应用，在本机端口上提供下面的接口。
- **客户端（Client）**：Rebox，或任何按本协议实现的客户端。
- **中转（Relay，可选）**：在局域网之外连主机用的 WebSocket 中转，只看得到密文。参考实现在
  [`relay/`](../relay)。

报文都是 JSON，文本 UTF-8。下面的路径如无特别说明，局域网下相对主机地址，经中转时放在中转通道里传（见第 6 节）。

## 1. 版本

协议版本是一个整数，现在是 `1`。主机在 `GET /rc/info` 和配对结果里报出来。

- 加字段、加接口、加事件类型、加能力标记，**不**升版本。
- 改变或去掉已有内容的含义，才升版本。
- 两端都要忽略不认识的字段和事件类型。
- 客户端遇到比自己支持的更高的版本，应拒绝配对，并提示用户更新 App。

## 2. 配对链接

主机给出配对链接（也可以显示成二维码）。链接里有一次性配对码，以及连到主机需要的全部信息。

**局域网**

```
http://<地址>:<端口>/?code=<配对码>&lan=<地址>:<端口>,…
```

**中转**

```
https://<中转域名>/relay/h/<hostId>/#k=<密钥>&code=<配对码>&lan=<地址>:<端口>,…&relays=<中转地址>,…
```

一条链接应带上主机所有的路：中转在线时给中转链接，把所有局域网地址放进 `lan`；否则用第一个局域网地址做链接，
其余放进 `lan`。主机应把链接显示成二维码。

- 配对码：8 位，字符取自 `ABCDEFGHJKMNPQRSTUVWXYZ23456789`。10 分钟内有效，用一次就作废。
- `hostId`：`[A-Za-z0-9_-]{22,64}`，主机自己生成，重启后不变。
- `lan`（可选）：主机的其他局域网地址，`地址:端口`，逗号分隔，最可能连通的在前。客户端并行试所有地址
  （`GET /rc/info`，短超时），用最先应答的那个。中转应同时试，不要等局域网超时了再试；局域网通了仍优先用局域网。
  每次重连、手机换了网都应重新挑，手机回到家就能换回局域网。主机在 `/rc/info` 里报了 `lan` 时，把它排在这份列表前面一起试（见 3.1）。
- `relays`（可选，只在中转链接里）：主机同时连着的其余中转，写成 `https://relay.example.com` 这样的地址，逗号分隔。见 6.5。
- 密钥：32 个随机字节，base64url 无填充。放在链接的 **`#` 后面**，浏览器不会把它发给中转。
  它就是中转通道的端到端密钥（第 6 节）。

两种链接用浏览器打开都应该能用（主机在 `/` 提供一个网页），没装 App 的人也能操作。Rebox 则直接解析链接。

## 3. 主机接口

### 3.1 查看信息（不要令牌）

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

- `product.id`：桌面应用稳定的小写标识；`product.name`：显示名。
- `host`：电脑名，显示给用户看。
- `features`：主机支持的可选能力（见 3.5），客户端按它隐藏不支持的操作。
- `instance`（可选）：这台电脑上这个应用的标识，重启不变，不能让人反推出 `hostId`。客户端知道它之后，
  试局域网地址时发现 `/rc/info` 报的不是它，就不用这个地址：那个地址已经是别的电脑了。
- `lan`（可选）：主机此刻能直连的局域网地址，`地址:端口`；没开局域网是空数组。客户端把它记下来，
  和配对链接里的那份一起试、新报的在前，电脑换了地址也找得回来。每次报了就换掉上一次报的；
  配对链接里的那份不要丢，里面可能有用户手改进去的域名、VPN 地址，主机自己报不出来。
- 经中转时主机还可能给 `tier`（`free` 或 `plan`），免费档再给 `upgradeUrl`，并从 `features` 里去掉费流量的能力（见 6.4）。

### 3.2 配对

`POST /rc/pair`，请求体 `{ "code": "ABCD2345", "name": "Pixel 9" }`

`200`：

```json
{ "token": "<设备令牌>", "scope": "operate", "protocol": 1, "product": { … }, "host": "…", "features": [ … ] }
```

- `name` 是设备名，主机在已配对设备里列出来。
- `token` 是长期有效的设备令牌（参考实现是 32 个随机字节的 base64url）。主机只能存它的哈希。
  30 天没用过的令牌应失效。
- `scope` 为 `read`（只读）或 `operate`（可操作），由用户生成链接时选。
- `401 { "error": "invalidCode" }`：配对码不对、过期或已用过。
- `429 { "error": "locked" }`：这个地址失败次数太多，稍后再试。

### 3.3 认证

其余接口都要带 `Authorization: Bearer <令牌>`。

| 状态码 | 响应体                        | 含义                               |
| ------ | ----------------------------- | ---------------------------------- |
| 401    | `{ "error": "unauthorized" }` | 令牌不认识或已吊销，客户端应重新配对 |
| 403    | `{ "error": "readOnly" }`     | 设备是只读权限                     |
| 429    | `{ "error": "locked" }`       | 这个地址失败次数太多               |

`GET /rc/me` → `{ "name": "Pixel 9", "scope": "operate" }`

### 3.4 读取

`GET /rc/chats`

```json
{
  "chats": [
    {
      "id": "c1",
      "title": "给主角加二段跳",
      "updatedAt": 1764590000000,
      "preview": "已改好，第二跳高度 85%。",
      "project": "Pixel Runner",
      "running": false,
      "pinned": false
    }
  ]
}
```

置顶的在前，其余按时间从新到旧。`preview`、`project` 可省略。`updatedAt` 是 Unix 毫秒。

`GET /rc/chats/<id>`

```json
{
  "messages": [
    { "id": "u1", "role": "user", "text": "给主角加二段跳", "tools": [] },
    { "id": "m1", "role": "assistant", "text": "已改好……", "tools": ["read_file", "edit_file"], "status": "done" }
  ],
  "pending": [ /* 还在等的审批、提问事件，格式见第 4 节 */ ]
}
```

- `text` 是 Markdown。
- `tools` 按调用顺序列出工具名。
- `outcome`（可选）：`stopped` 或 `error`。
- `media`（可选，能力 `media`）：这条消息里的图，形如 `[{ "id": "1.0", "kind": "image" }]`。回复里是工具产出的图，用户消息里是用户发的图（编号形如 `3.u0`）。只给编号，不给路径。
- `outputs`（可选，回复，能力 `outputs`）：工具产出的音频、视频、3D 模型，形如 `[{ "id": "4.o0", "kind": "audio", "name": "dawn.mp3", "size": 1630000 }]`。`kind` 是 `audio`、`video` 或 `model`，`size` 是字节数。电脑上已经不在的文件不给。
- `files`（可选，用户消息）：随消息发的其他文件，形如 `[{ "name": "notes.pdf", "kind": "document" }]`。`kind` 是 `document`、`excel`、`video` 或 `audio`。
- 对话不存在时 `404 { "error": "notFound" }`。

`GET /rc/chats/<id>/media/<编号>?size=thumb|full`（能力 `media`）回 JPEG，最长边不超过 360 像素（`thumb`，默认）或
1280 像素（`full`）。主机按这条对话自己的消息认回编号，客户端没法要任意文件。
`full` 要有能力 `mediaFull`；没有时主机回 `402 { "error": "planRequired" }`，客户端改显示缩略图。

`GET /rc/chats/<id>/media/<编号>/original?part=<n>`（能力 `mediaOriginal`）回电脑上存着的原图（不重新压缩），和产出一样按 512 KB 分片，用来存到手机、分享。经中转没订阅时回 `402 planRequired`。

`GET /rc/chats/<id>/outputs/<编号>?part=<n>`（能力 `outputs`）以 `application/octet-stream` 回这个产出的第 `n × 512 KB` 到 `(n + 1) × 512 KB` 字节，每片都塞得进中转的一帧。`part` 默认 `0`，超出末尾回 `404`。客户端按顺序取，取满 `size` 字节为止。回复里常用电脑上的路径链接这些文件，客户端可以按文件名把链接认回产出。

有能力 `resume` 时，对话正在跑的话 `GET /rc/chats/<id>` 还带 `"live": { "seq": 12, "parts": [{ "kind": "text", "text": "…" }, { "kind": "tool", "name": "read_file" }] }`，是这一轮到目前为止的内容，按发生顺序。这时盘上写到一半的那条回复不放进 `messages`（它落后、会重复）。实时的 `text`、`tool` 事件带同一套 `seq`：断线重连后客户端从 `live` 接上，跳过 `seq` 不大于它的事件。

`parts` 的每一项（回复的 `timeline` 也是这几种，另有 `steer`：用户插进来的话）：

- `{ "kind": "text", "text" }`：正文。
- `{ "kind": "tool", "name", "target"? }`：一次工具调用。`target` 是它对什么做的（文件、命令、网址），一行以内。
- `{ "kind": "answer", "answers": [{ "header", "text" }], "auto"? }`：一次提问的结果，每问一项。`text` 为空表示这一问交给 Agent 定了；`auto` 为真表示没人答、到点按推荐项选的。

`live` 还可以带 `toolsRunning`（还没跑完的工具个数，`0` 表示模型在想下一步）和 `plan`（Agent 列的步骤：`[{ "content", "status" }]`，`status` 是 `pending`、`in_progress` 或 `completed`）。回复里有插话或答过的提问时才给 `timeline`。

有能力 `goal` 时，`GET /rc/chats/<id>/goal` 回 `/goal` 定下的目标 `{ "objective", "settled" }`，没有目标回 `404`。客户端在一轮开始和结束时重读。

有能力 `changes` 时，回复带 `"changes": [{ "id": "4.c0", "path", "created", "added", "removed" }]`，这一轮改过的每个文件一项（同一个文件连着改的并成一项）。文件太大算不了时 `added`、`removed` 是 `-1`。`GET /rc/chats/<id>/changes/<编号>` 回 `{ "path", "created", "lines", "truncated"? }`：改动的行加前后各 3 行，每行 `{ "kind": "same" | "add" | "remove", "text", "oldLine"?, "newLine"? }`，中间没动的一段折成 `{ "kind": "gap", "count" }`。

### 3.5 操作（需要 `operate` 权限）

| 请求                                                                   | 能力标记    |
| ---------------------------------------------------------------------- | ----------- |
| `POST /rc/chats` `{ "text" }` → `{ "ok": true, "chatId" }`               | `newChat`   |
| `POST /rc/chats/<id>/send` `{ "text" }`                                 | （必备）    |
| `POST /rc/chats/<id>/stop`                                              | `stop`      |
| `POST /rc/chats/<id>/approval` `{ "toolCallId", "verdict" }`            | `approvals` |
| `POST /rc/chats/<id>/question` `{ "toolCallId", "action", "answers"? }` | `questions` |

- `verdict`：`approve`（批准）、`always`（本对话内都批准）、`reject`（拒绝）。
- `action`：`accept`（附 `answers`：按顺序每个问题一个自由文本；多选题由客户端把选中的标签拼起来，
  Rebox 用 `、`）、`decline`（让 Agent 自己定）、`cancel`（不再问）、`hold`（用户开始答了，
  撤掉这一问的自动作答；老主机回 `400`，客户端不用管）。
- 成功：`200 { "ok": true }`。
- 主机没办成：`409 { "ok": false, "error": "<代码>" }`。已知代码：`busy`（这条对话正在跑）、
  `offline` / `noWindow` / `timeout`（桌面界面没响应）。不认识的代码按一般失败处理。
- `400 { "error": "empty" | "badRequest" }`，`413 { "error": "tooLong" }`（文本超过 20000 字）。

有能力 `steer` 时，对话正在跑时 `send` 不回 `busy`，而是把这句话插进这一轮，和在桌面上运行中打字一样。

写操作应和桌面界面走同一条路，手机发的消息在桌面上看起来和在桌面上打的一样。

### 3.6 设置（能力 `settings`）

`GET /rc/options`：可选的模型（`providerId`、`providerName`、`modelId`、`name`、`badge`?）、默认模型、
审批档位（`read-only`、`ask`、`auto-edit`、`yolo`）和默认档位、项目（`name`、`path`?、`connected`）。

`GET /rc/chats/<id>/settings`：这条对话的 `model`、`approvalMode`、`thinkingLevel`、当前模型支持的 `thinkingLevels`
（含 `auto`）、`project`。

有能力 `skills` 时，`/rc/options` 还带 `"skills": [{ "name", "label"?, "description" }]`，是电脑上开着的技能。`label` 和 `description` 按电脑上的界面语言给，没有 `label` 就显示 `name`。消息里写 `$<名字>` 就用上它。消息以 `/goal ` 或 `/team ` 开头时进入目标模式或团队模式，和桌面上一样。

有能力 `compact` 时，对话设置里还带 `"contextUsage": { "tokens": 168400, "contextWindow": 200000 }`（还没跑过是 `null`），`POST /rc/chats/<id>/compact`（`operate`）压缩上下文，回 `{ "tokensBefore", "tokensAfter", "contextWindow" }`；没压成时回 `409`，`error` 是 `busy`、`empty`、`too-short`、`already-compact`、`summary-failed` 或 `error`。

`POST /rc/chats/<id>/settings`（`operate`）：带 `model`、`approvalMode`、`thinkingLevel` 中任意几项。
对话正在跑时换模型回 `409 { "error": "busy" }`。`yolo` 由客户端先向用户确认再发。

`POST /rc/chats` 也可以带 `settings`（同上）和 `project`（`{ name, path? }`），在第一轮开跑前生效。

### 3.7 管理对话（能力 `manage`，需要 `operate`）

| 请求                                              | 作用                       |
| ------------------------------------------------- | -------------------------- |
| `POST /rc/chats/<id>/rename` `{ "title" }`         | 改名                       |
| `POST /rc/chats/<id>/pin` `{ "pinned": bool }`     | 置顶或取消                 |
| `POST /rc/chats/<id>/archive` `{ "archived": bool }` | 归档或恢复               |
| `POST /rc/chats/<id>/delete`                       | 删除；正在跑时 `409 busy`  |

### 3.8 回退（能力 `rewind`，需要 `operate`）

| 请求                                                     | 作用                                              |
| -------------------------------------------------------- | ------------------------------------------------- |
| `POST /rc/chats/<id>/regenerate` `{ "messageId" }`        | 删掉这条回复及之后的消息，把它前面那句用户消息重新跑一遍 |
| `POST /rc/chats/<id>/edit` `{ "messageId", "text" }`      | 删掉这条用户消息及之后的消息，换成 `text` 重新发（原消息带的图保留） |

对话正在跑时两者都回 `409 busy`；`messageId` 不存在或角色不对时回 `409 notFound`。新的一轮照常通过实时事件推过来。

### 3.9 附件（能力 `upload`，需要 `operate`）

文件先分片传上去，每个请求都塞得进中转的一帧；发消息时按编号带上。

| 请求                                                           | 回                                       |
| -------------------------------------------------------------- | ---------------------------------------- |
| `POST /rc/uploads` `{ "name", "size", "mime" }`                 | `{ "id" }`；超过 50 MB 回 `413 tooLarge`  |
| `POST /rc/uploads/<id>/chunk` `{ "index", "data" }`             | `{ "ok": true }`                         |
| `POST /rc/uploads/<id>/finish`                                  | `{ "ok": true, "id", "name", "size" }`   |

- `data` 是不超过 512 KB 原始字节的 base64。Rebox 一片传 384 KB。分片必须按顺序（`index` 从 0 起），序号不对回 `400 badRequest`。
- 收到的字节数和 `size` 对不上时，`finish` 回 `409 incomplete`。
- `send` 和 `POST /rc/chats` 接受 `"files": ["<id>", …]`（最多 10 个）。带了 `files` 时 `text` 可以为空。编号认不出或没传完回 `400 badRequest`。
- 带文件的消息不插进正在跑的一轮：电脑等这一轮结束，当下一轮发。
- 电脑按自己输入框的办法处理文件：图内联，文档和表格解析成正文，音视频和其他格式只给路径。传上来的文件一天后删除。

### 3.10 团队模式（能力 `team`）

`GET /rc/chats/<id>/team` 回用 `/team` 开过团队的对话的团队近况，没开过回 `404`：

```json
{
  "objective": "做一个霓虹风的俯视角射击小游戏",
  "producer": "waiting",
  "awaiting": ["阿星"],
  "verdict": null,
  "verdictStale": false,
  "deliveries": 1,
  "ended": false,
  "members": [{ "name": "阿星", "role": "玩法程序", "model": "opus", "status": "working",
                "activity": "调用 write_local_file scripts/player.gd", "assignment": "主角移动" }],
  "board": [{ "id": "t1", "title": "主角移动", "owner": "阿星", "status": "doing" }],
  "jobs": [{ "id": "j1", "member": "小墨", "title": "霓虹立绘", "outcome": "done",
             "startedAt": 1764590000000, "endedAt": 1764590300000, "hasReport": true }]
}
```

- `producer`：`working`（在安排）、`waiting`（等 `awaiting` 里的队员交活）或 `idle`。
- 队员 `status`：`working`、`waiting`（等回复）、`assigned`（接了活还没开始）、`delivered`、`stopped`（带 `reason`）或 `idle`。`activity` 是电脑给的原文，通常是 `调用 <工具> <目标>`。
- 任务板 `status`：`todo`、`doing`、`done` 或 `blocked`。`jobs` 新的在前。
- `GET /rc/chats/<id>/team/jobs/<jobId>` 回 `{ "report": "…" }`，队员交回的报告（Markdown）。

团队在跑时，名册、任务板、派活或谁在跑一变，电脑就推 `team`；队员每做一步推一条 `team-activity`。团队模式不弹工具审批。

## 4. 实时事件

WebSocket 连 `GET /rc/events`。

1. 客户端 10 秒内发出第一条消息 `{ "type": "auth", "token": "<令牌>" }`。
2. 主机回 `{ "type": "ready", "scope": "operate" }`；令牌不对关闭码 `4003`，超时没认证 `4001`。
3. 之后主机每条消息推一个 JSON 事件，都带 `type`、`chatId`、`sessionId`。

| `type`             | 额外字段                                         | 含义                     |
| ------------------ | ------------------------------------------------ | ------------------------ |
| `started`          |                                                  | 开始一轮                 |
| `text`             | `text`                                           | 助手正文增量，按顺序拼接 |
| `tool`             | `toolName`、`target`?                            | 开始调用一个工具         |
| `tool-done`        | `toolName`、`plan`?                              | 那个工具跑完了           |
| `report`           | `status`（`running`/`done`/`blocked`）、`message` | Agent 用口语汇报进度     |
| `progress`         | `toolName`、`text`                               | 长工具报的一行进度       |
| `team`             |                                                  | 团队有变化，重读 `/team` |
| `team-activity`    | `member`、`text`、`at`                           | 某个队员刚做的一步       |
| `approval`         | `toolCallId`、`toolName`、`risk`、`allowAlways`  | 等用户审批               |
| `approval-settled` | `toolCallId`                                     | 那次审批有结果了或超时了 |
| `question`         | `toolCallId`、`questions[]`、`autoAnswerAt`?     | Agent 向用户提问         |
| `question-held`    | `toolCallId`                                     | 那次提问的自动作答撤掉了 |
| `question-settled` | `toolCallId`、`action`?、`answered`?、`auto`?    | 那次提问答了或取消了     |
| `done`             |                                                  | 这一轮完成               |
| `stopped`          |                                                  | 这一轮被停止             |
| `error`            | `message`                                        | 这一轮出错               |
| `released`         |                                                  | 对话可以接新消息了       |

`questions[]` 的每项：`{ "header", "question", "multiSelect", "options": [{ "label", "description" }] }`。

- `autoAnswerAt`（Unix 毫秒）：到这个时刻没人答，主机按每一问的第一个选项继续。只在审批档位是 `yolo` 时有。
  同时带 `now`：主机发出这条时自己的时间。两台设备的钟不一定对得上，客户端按 `autoAnswerAt - now` 算还剩多久。
  客户端显示倒计时，用户一碰卡片就发 `hold`；收到 `question-held` 后不再倒数。
- `question-settled` 的 `action` 是 `accept`、`decline` 或 `cancel`；`answered` 是每一问的结果 `[{ "header", "text" }]`，
  `auto` 为真表示是到点自动选的。客户端把它留在这一轮的时间线上。
- 主机会推 `tool-done` 时在 `features` 里报 `toolDone`。没报的主机，客户端不知道工具什么时候跑完。
- `tool-done` 的 `plan` 只在 `update_plan` 跑完时带，是这一刻的整张清单。`tool-done` 和 `tool` 带同一套 `seq`。

收到 `done`、`stopped`、`error` 后，用 `GET /rc/chats/<id>` 重新拉一次拿最终消息。
还在等的审批和提问也会在 `pending` 里返回，晚连上的客户端也看得到。
`ready` 之后主机还会把所有对话里还在等的 `approval`、`question` 补发一遍，断过线的客户端照样能提醒用户；
客户端要能收同一个 `toolCallId` 两次。

主机每隔一阵（约 30 秒）ping 一次每条连接，上一次没回音的直接断开。客户端也应这样做，断了按退避重连。

## 5. 主机的安全要求

- 远程访问**默认关闭**，由用户手动打开。
- 配对码一次性、10 分钟过期。设备令牌只存哈希，可以逐台吊销，吊销时断开该设备的事件连接。
- 按地址限制配对和认证的失败次数。
- 显示配对链接时，让用户看得到并能选择权限（只读或可操作）。
- 只开放本文档里的接口，不开放文件系统，不允许直接调用工具。
- 只开了中转时，只监听 `127.0.0.1`。

## 6. 中转

客户端连不到主机时走中转。两边都主动连中转，中转按 `hostId` 把两边对上，只转发它解不开的帧。

### 6.1 主机 ↔ 中转

主机连 `wss://<中转域名>/relay/host`，发：

```json
{ "t": "hello", "key": "<中转凭据>", "hostId": "<hostId>" }
```

中转校验 `key`（官方中转认 UEBox 的 Box Plan Key，自建中转用共享密钥），通过回 `{ "t": "ready", "tier", "used", "limit" }`（见 6.4）。关闭码：

| 关闭码 | 含义                                   |
| ------ | -------------------------------------- |
| 4000   | hello 格式不对                         |
| 4001   | 10 秒内没发 hello                      |
| 4003   | 凭据不被接受                           |
| 4009   | 这个 `hostId` 被别的凭据占着           |
| 4010   | 同一 `hostId` 的新连接把它顶掉了       |
| 4029   | 这个凭据下的主机太多                   |

`4003`、`4010`、`4029` 之后主机应慢慢重试（约一分钟一次）：马上重连也连不上，`4010` 之后马上重连还会让两个实例互相顶个没完。
主机应 ping 中转，没回音就重连：睡过一觉的电脑看不到连接断开。中转每隔一阵（约 30 秒）ping 一次主机和客户端，
上一次没回音的直接断开，消失的那一头不再占名额。

之后：

- 中转 → 主机：客户端连上发 `{ "t": "open", "ch" }`，客户端每帧发 `{ "t": "data", "ch", "d" }`，
  客户端断开发 `{ "t": "close", "ch" }`，有浏览器要网页时发 `{ "t": "page", "id" }`。
- 主机 → 中转：`{ "t": "data", "ch", "d" }`、`{ "t": "close", "ch" }`、`{ "t": "page", "id", "html" }`。

### 6.2 客户端 ↔ 中转

- `GET /relay/h/<hostId>/` 返回主机的网页（中转经主机连接去要）。
- WebSocket `/relay/c/<hostId>` 是一条通往主机的通道。主机不在线中转用 `4404` 关闭，主机的客户端太多用 `4029` 关闭，账号本月流量用完用 `4402` 关闭。

客户端通道上每条 WebSocket 消息都是一个加密帧。

### 6.3 帧

```
帧 = base64url( iv[12] ‖ 密文 ‖ tag[16] )
```

AES-256-GCM。密钥是配对链接里 32 字节的 `k`，每帧随机 12 字节 IV，附加认证数据（AAD）是
`hostId` 的 UTF-8 字节。解不开的帧直接丢弃，不回应。

明文是带 `kind` 的 JSON：

| 方向          | `kind`     | 字段                                                    |
| ------------- | ---------- | ------------------------------------------------------- |
| 主机 → 客户端 | `hello`    | `nonce`                                                 |
| 客户端 → 主机 | `req`      | `id`、`method`（`GET`/`POST`）、`path`、`headers`、`body`? |
| 主机 → 客户端 | `res`      | `id`、`status`、`body`、`encoding`?、`contentType`?      |
| 客户端 → 主机 | `ws-open`  |                                                         |
| 客户端 → 主机 | `ws-send`  | `data`                                                  |
| 主机 → 客户端 | `ws-msg`   | `data`                                                  |
| 主机 → 客户端 | `ws-close` | `code`                                                  |

- 通道一打开，主机先发带随机 `nonce` 的 `hello`。客户端在这条通道上的每一帧都要带同一个 `nonce`
  和严格递增的 `seq`。nonce 不对或 `seq` 没增大的帧，主机丢弃，这样中转没法把别的通道录下的帧重放过来。
  主机发出的帧也带自己递增的 `seq`。
- `req` 是对主机接口的 HTTP 请求。只转发以 `/rc/` 开头的路径，请求头只透传 `authorization`。`body` 是原始 JSON 字符串。
- `res` 回的是二进制（图）时带 `encoding: "base64"` 和 `contentType`，`body` 是 base64 后的字节。中转单帧上限 1MB，所以图要先缩小。
- `ws-open` 在主机上打开 `/rc/events`；`ws-send` / `ws-msg` 原样传它的消息（第一条就是 `auth`）；`ws-close` 报告它的关闭码。
- 主机的接口没在运行时，`req` 回 `503 { "error": "unreachable" }`，`ws-open` 回关闭码 `1011` 的 `ws-close`，客户端不用等到超时。

### 6.4 档位

中转可以给账号分档。官方中转给每个注册账号 `free`，订阅了的给 `plan`；每档限制主机数、每台主机的客户端数和每月流量。

- `ready` 带 `tier`、`used`、`limit`（本月字节数）。中转会不时发 `{ "t": "usage", "used", "limit" }`，
  到上限时发 `{ "t": "quota", "used", "limit" }` 并用 `4402` 关掉这个账号的客户端。`ready` 不带 `tier` 按 `plan` 算。
- 主机把请求转给自己的接口时加上 `x-rebox-route: relay` 和 `x-rebox-tier: <档位>`。客户端加不了这两个头：
  客户端的请求头除了 `authorization` 都会被主机丢掉。
- 免费档时主机可以不给费流量的能力：从 `/rc/info` 的 `features` 里去掉，加上 `tier` 和 `upgradeUrl`，
  对应接口回 `402 { "error": "planRequired" }`。官方主机不给 `mediaFull`、`upload` 和 `outputs`。局域网都给。
- 客户端把不给的能力显示成锁定，点了在浏览器打开 `upgradeUrl`，不要直接藏起来。

### 6.5 多台中转

主机可以同时连几台中转，比如大陆一台、海外一台。配对链接指向其中一台，其余写在 `relays` 里。客户端把整份列表存下来，
要走中转时在每台上各开一条通道，同时经它们发 `GET /rc/info`，用最先应答的那台，其余关掉。应答是从电脑一路回来的，
所以不管手机和电脑各在哪，挑中的都是整条路最快的。每台中转上的密钥和 `hostId` 都一样。

## 7. 实现一个主机

满足以下几条就算符合协议：

1. 在 `/rc/` 下实现第 3、4 节的接口和错误码。
2. 在 `/rc/info` 和配对结果里报出 `protocol`、`product`、`host`。
3. 满足第 5 节的安全要求。
4. 如果支持中转，严格按第 6 节实现：帧格式、AAD、nonce 和 `seq` 检查、`/rc/` 路径过滤。

GDBox 的源码（[ueboxai/gdbox](https://github.com/ueboxai/gdbox) 的 `src/main/remote/`）是一份完整的参考主机实现，上面每条规则都有测试。
