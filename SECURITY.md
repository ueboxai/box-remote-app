# Security policy

Rebox controls an AI agent on someone's computer, so security reports are taken seriously.

## Reporting

Please **don't** open a public issue. Report privately through
[GitHub Security Advisories](https://github.com/ueboxai/box-remote-app/security/advisories/new).
Include what's affected, how to reproduce it, and what an attacker could do with it.

We'll reply as soon as we can. Once a fix is out, we'll credit you in the advisory unless you'd
rather stay anonymous.

## In scope

- The Android app (`android/`)
- The relay (`relay/`) and the official relay deployment
- The protocol itself ([docs/PROTOCOL.md](docs/PROTOCOL.md)): pairing, tokens, frame encryption,
  replay protection

Issues in a desktop app's own implementation of the protocol belong in that app's repository,
for example [ueboxai/gdbox](https://github.com/ueboxai/gdbox) or [ueboxai/uebox](https://github.com/ueboxai/uebox).

---

## 安全问题报告

请**不要**公开提 issue，通过 [GitHub Security Advisories](https://github.com/ueboxai/box-remote-app/security/advisories/new)
私下报告，写清影响范围、复现步骤和可能被怎样利用。我们会尽快回复；修复发布后会在公告里致谢（不想署名可以说明）。

范围：安卓 App、中转及官方中转部署、协议本身（配对、令牌、帧加密、防重放）。某个桌面应用自己的协议实现问题，请报到对应仓库。
