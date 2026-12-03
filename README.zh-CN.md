<p align="center">
  <img src="docs/images/icon.png" width="96" alt="Rebox">
</p>

<h1 align="center">Rebox</h1>

<p align="center">
  桌面 AI Agent 的手机端。
  <br>
  <a href="https://github.com/ueboxai/box-remote-app/actions/workflows/ci.yml"><img src="https://github.com/ueboxai/box-remote-app/actions/workflows/ci.yml/badge.svg" alt="CI"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-MIT-black" alt="MIT"></a>
  <a href="docs/PROTOCOL.zh-CN.md"><img src="https://img.shields.io/badge/protocol-v1-black" alt="协议 v1"></a>
</p>

<p align="center"><a href="README.md">English</a> · 中文</p>

Rebox 是 [GDBox](https://github.com/ueboxai/gdbox)、[UEBox](https://github.com/ueboxai/uebox)
这类桌面 AI Agent 应用的手机端。和电脑配对后，离开工位也能接着干活。

<p align="center"><img src="docs/images/screenshots.zh-CN.png" alt="对话列表、对话、审批"></p>

## 功能

- **对话**：看电脑上的全部对话、哪些正在运行，回复实时流式显示。
- **发送**：回复、在指定项目里开新对话、停止任务。运行中再发一句会插进当前这一轮。
- **切换模型**：每条对话单独选模型、思考强度和审批档位。
- **看结果**：截图和生成的图片可以全屏看，双指缩放。
- **整理对话**：搜索、置顶、改名、归档（左滑，可撤销）、删除。
- **审批**：需要你点头的工具调用会弹卡片，也会发通知，在通知上就能批。
- **回答**：Agent 向你提问时，选一个选项，或让它自己定。
- **随处可连**：同一局域网直连；不在时经端到端加密的中转连接。
- **多台电脑**：可以配对多台、随时切换，每台显示它跑的是什么产品。
- **不依赖谷歌服务**：后台提醒靠前台服务保持连接，没有 Google Play 的手机也能收到。

## 平台

| 平台 | 状态                                            |
| ---- | ----------------------------------------------- |
| 安卓 | 可用，Android 8.0 及以上（[`android/`](android)） |
| iOS  | 开发中，iOS 17+（[`ios/`](ios)）                 |

## 桌面应用

任何实现了 [Rebox 协议](docs/PROTOCOL.zh-CN.md) 的桌面应用都能用。

| 应用                                       | 状态                              |
| ------------------------------------------ | --------------------------------- |
| [GDBox](https://github.com/ueboxai/gdbox) | 已实现，尚未发布                  |
| [UEBox](https://github.com/ueboxai/uebox) | 开发中                            |
| 你的应用                                   | [实现协议](#让你的应用支持-rebox) |

## 开始使用

1. 在桌面应用里打开 **设置 → 远程控制**，开启后生成配对链接，选只读或可操作。
2. 在手机上打开链接、粘贴到 Rebox，或从别的 App 分享给 Rebox。

要在外网连接，在同一设置页打开中转。官方中转包含在 UEBox 的 Box Plan 里；也可以[自建中转](relay/README.md)。

暂未上架应用商店。每次 [CI](https://github.com/ueboxai/box-remote-app/actions/workflows/ci.yml) 都会产出调试版 APK，也可以按下面的步骤自己构建。

## 工作原理

```
 Rebox（手机）──── 局域网：HTTP + WebSocket ─────────▶ 桌面应用（主机）
       │                                                     ▲
       └──── 加密帧 ──▶ 中转 ──── 加密帧 ────────────────────┘
                      （只见密文）
```

- 桌面应用在本机端口的 `/rc/` 下提供接口。远程控制默认关闭，由用户手动打开。
- 配对链接里有一次性配对码（10 分钟内有效，用一次就作废），配对时换成设备令牌；电脑只存令牌的哈希，可以随时吊销。
- 经中转时每一帧都用 AES-256-GCM 加密，密钥在链接 `#` 后面，中转收不到。每条通道有 nonce 和递增序号，帧无法被重放。

详见 [docs/PROTOCOL.zh-CN.md](docs/PROTOCOL.zh-CN.md)。

## 让你的应用支持 Rebox

1. 按 [docs/PROTOCOL.zh-CN.md](docs/PROTOCOL.zh-CN.md) 第 3～5 节实现接口和事件流。
2. 在 `GET /rc/info` 里报出你的产品，如 `{ "id": "mybox", "name": "MyBox" }`，Rebox 会显示在电脑名旁边。
3. 可选：支持第 6 节的中转，接官方中转或你自己的中转。

GDBox 的源码（[`src/main/remote/`](https://github.com/ueboxai/gdbox/tree/main/src/main/remote)）是一份完整的参考实现，协议里每条规则都有测试。

## 仓库内容

| 路径                                               | 内容                               |
| -------------------------------------------------- | ---------------------------------- |
| [`android/`](android)                              | 安卓 App，Kotlin + Jetpack Compose |
| [`ios/`](ios)                                      | iOS App，计划中                    |
| [`relay/`](relay)                                  | 中转服务端参考实现，Node.js        |
| [`docs/PROTOCOL.zh-CN.md`](docs/PROTOCOL.zh-CN.md) | Rebox 协议                         |

## 构建

**安卓**：JDK 17、Android SDK（platform 36）

```bash
cd android
./gradlew :app:assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:testDebugUnitTest
```

**中转**：Node.js 22

```bash
cd relay
npm ci && npm test
```

## 路线图

- iOS 版
- 扫码配对
- 上架应用商店（Google Play 和国内安卓商店）
- 经中转的推送通知（iOS 需要）

## 参与贡献

欢迎提 issue 和 PR，见 [CONTRIBUTING.zh-CN.md](CONTRIBUTING.zh-CN.md)。安全问题请按 [SECURITY.md](SECURITY.md) 私下报告。

## 许可证

[MIT](LICENSE) © ueboxai
