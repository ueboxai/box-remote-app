# 参与 Rebox

[English](CONTRIBUTING.md)

欢迎报 bug、修问题、给新的桌面应用实现协议，或者一起做 iOS 版。

## 动手之前

- **Bug**：开 issue，写明 App 版本、手机型号、安卓版本，以及连的是哪个桌面应用、什么版本。
- **新功能和较大的改动**：先开 issue 商量做法。
- **iOS**：计划见 [ios/README.md](ios/README.md)，想接哪部分在 issue 里说一声。

## 开发

| 部分      | 需要                              | 提 PR 前跑                                             |
| --------- | --------------------------------- | ------------------------------------------------------ |
| `android` | JDK 17、Android SDK（platform 36） | `./gradlew :app:testDebugUnitTest :app:assembleDebug`  |
| `relay`   | Node.js 22                        | `npm run typecheck && npm test`                        |

没有真实桌面应用时，在本机跑任意一个实现了协议的主机就能调试。安卓模拟器访问本机用 `10.0.2.2`。

## 改协议

[docs/PROTOCOL.zh-CN.md](docs/PROTOCOL.zh-CN.md) 是 Rebox 和所有桌面应用之间的约定，改它要谨慎：

- 中英两份在同一个 PR 里一起改。
- 加字段、接口、事件类型、能力标记，版本不变；改变已有内容的含义，要升协议版本并写清迁移方式。
- 两端都要继续忽略不认识的字段和事件类型，不要加遇到它们就报错的代码。
- 改动涉及的两端都要补测试（安卓的 `ProtocolTest`、中转的测试、GDBox 里参考主机的测试）。

## 代码

- Kotlin 沿用现有风格（4 空格缩进、尾逗号）。颜色和间距用 `ui/theme` 里的主题，不要在页面里写死。
- 界面文字放进 `res/values/strings.xml` 和 `res/values-zh/strings.xml`，两份都要有。
- 界面文字尽量短：只放标签、标题、按钮，不加说明性的小字和提示，除非不写用户就会出错。
- 不加统计、追踪或第三方服务。

## 提交和 PR

- 用 [Conventional Commits](https://www.conventionalcommits.org/)：`feat(android): …`、`fix(relay): …`、
  `docs(protocol): …`，描述中英文都可以。
- 一个 PR 只做一件事，写清改了什么、怎么验证的；界面改动最好附截图。
- CI 要通过。

提交贡献即表示你同意以 [MIT 许可证](LICENSE) 授权你的贡献。
