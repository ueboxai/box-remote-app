# Rebox

[English](README.md)

Rebox 是桌面 AI Agent 应用的手机端，比如 [GDBox](https://github.com/ueboxai/gdbox)、
[UEBox](https://github.com/ueboxai/uebox)。和电脑配对后，在手机上可以：

- 看对话列表，实时看回复；
- 发消息、开新对话；
- 批准工具调用、回答 Agent 的提问，通知上也能直接批；
- 停止正在跑的任务。

在同一局域网里直连；不在时经端到端加密的中转连接。任何实现了 [Rebox 协议](docs/PROTOCOL.zh-CN.md)
的桌面应用都能用。

## 仓库内容

| 路径                                             | 内容                                  |
| ------------------------------------------------ | ------------------------------------- |
| [`android/`](android)                            | 安卓 App（Kotlin、Jetpack Compose）   |
| [`relay/`](relay)                                | 中转服务端参考实现（Node.js）         |
| [`docs/PROTOCOL.zh-CN.md`](docs/PROTOCOL.zh-CN.md) | 桌面应用要实现的协议                  |

iOS 版之后做。

## 使用

1. 在桌面应用里打开远程控制，生成配对链接（GDBox / UEBox：设置 → 远程控制）。
2. 把链接粘贴到 Rebox，或从别的 App 分享给 Rebox。

后台提醒靠前台服务保持连接，不依赖谷歌推送。

## 让你的应用支持 Rebox

在桌面应用里实现 [docs/PROTOCOL.zh-CN.md](docs/PROTOCOL.zh-CN.md)。GDBox 的源码
（[ueboxai/gdbox](https://github.com/ueboxai/gdbox) 的 `src/main/remote/`）是带测试的完整参考实现。
Rebox 会用你的应用报出的产品名显示每台电脑。

## 构建

安卓：JDK 17、Android SDK（platform 36）。

```bash
cd android
./gradlew :app:assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:testDebugUnitTest
```

中转：Node.js 22，见 [relay/README.md](relay/README.md)。

## 安全

经中转的流量用 AES-256-GCM 端到端加密，密钥放在配对链接的 `#` 后面，中转拿不到。设备令牌存在安卓系统的密钥库里。
发现安全问题请在本仓库提交私密的 Security Advisory。

## 许可证

[MIT](LICENSE)
