# Rebox for iOS

**Status: in progress.** Pairing, chats and live replies work; see the checklist below.

Build: open `Rebox.xcodeproj` in Xcode 16 or later and run the `Rebox` scheme. For a device, put
`DEVELOPMENT_TEAM = <your team id>` in `Local.xcconfig` next to the project (not committed). Tests:
`xcodebuild -project Rebox.xcodeproj -scheme Rebox -destination 'platform=iOS Simulator,name=iPhone 17' test`.

[中文](#中文)

## Plan

| Area            | Choice                                                                |
| --------------- | --------------------------------------------------------------------- |
| Language / UI   | Swift, SwiftUI                                                        |
| Minimum version | iOS 17                                                                |
| Bundle id       | `ai.uebox.rebox` (same as Android)                                    |
| Networking      | `URLSession` for HTTP, `URLSessionWebSocketTask` for events and relay |
| Encryption      | CryptoKit `AES.GCM`. `SealedBox.combined` is `nonce ‖ ciphertext ‖ tag`, which is exactly the [frame format](../docs/PROTOCOL.md#63-frames) |
| Token storage   | Keychain, `kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly`          |
| Pairing         | Paste or share a link, open `https://…/relay/h/…` universal links, scan a QR code |

The protocol is the same one the Android app uses: [docs/PROTOCOL.md](../docs/PROTOCOL.md).
The Android sources under [`android/`](../android) are the reference for behavior and layout.

## Feature parity with Android

- [x] Pairing over LAN and relay, several computers, switching between them
- [x] Chat list with running state, project groups, search, pull to refresh, swipe to archive
- [x] Chat view: Markdown, code blocks with copy, tool chips, live streaming text
- [x] Send, new chat, stop, steer, regenerate, edit and resend
- [x] Approval and question cards
- [x] Model, thinking level, approval level, project, context compaction
- [x] Light and dark appearance matching the Android palette
- [x] Attachments (photos, camera, files)
- [x] Generated audio, video and 3D models (download, preview, share)
- [x] Team mode, goal strip, file diffs
- [x] Voice input
- [ ] Background alerts for approvals, questions and finished runs

## Open question: background alerts

Android keeps a connection alive with a foreground service. iOS doesn't allow that, so alerts
need Apple Push Notification service:

1. The app registers for push and gives its device token to the host when pairing.
2. When an approval, question or finished run happens, the host asks the relay to send a push.
3. The push payload is encrypted with the pairing key, and a Notification Service Extension
   decrypts it on the phone, so neither the relay nor Apple sees the content.

This needs a protocol addition (registering a push token) and a push sender on the relay. It will
be specified in [docs/PROTOCOL.md](../docs/PROTOCOL.md) before it's built.

---

## 中文

**状态：开发中。** 配对、对话列表、实时回复已可用，进度见上方英文清单。用 Xcode 16 及以上打开 `Rebox.xcodeproj` 运行 `Rebox` scheme。

- 技术选型：Swift + SwiftUI，最低 iOS 17，Bundle id 和安卓一致（`ai.uebox.rebox`）。
- 网络：HTTP 用 `URLSession`，事件和中转用 `URLSessionWebSocketTask`。
- 加密：CryptoKit `AES.GCM`，`SealedBox.combined` 正好是 `nonce ‖ 密文 ‖ tag`，和协议的帧格式一致。
- 令牌：存在钥匙串（Keychain）里。
- 配对：粘贴或分享链接、通用链接打开中转链接、扫二维码。
- 功能和安卓对齐，清单见上方英文部分。

**待定：后台提醒。** iOS 不允许像安卓那样用前台服务保持连接，提醒要走苹果推送（APNs）：
App 配对时把推送令牌交给电脑；有审批、提问或任务完成时，电脑请中转发推送；推送内容用配对密钥加密，
由通知扩展在手机上解密，中转和苹果都看不到内容。这需要在协议里加「登记推送令牌」，并给中转加推送能力，
动手前会先写进 [docs/PROTOCOL.zh-CN.md](../docs/PROTOCOL.zh-CN.md)。
