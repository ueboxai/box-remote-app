# Contributing to Rebox

[中文](CONTRIBUTING.zh-CN.md)

Thanks for helping. Bug reports, fixes, new host implementations and the iOS app are all welcome.

## Before you start

- **Bugs**: open an issue with the app version, phone model, Android version, and the desktop app
  and version you were connected to.
- **Features and larger changes**: open an issue first so we can agree on the approach.
- **iOS**: see [ios/README.md](ios/README.md) for the plan, and say in an issue what you'd like to take on.

## Development

| Part      | Needs                                    | Check before a PR                                        |
| --------- | ---------------------------------------- | -------------------------------------------------------- |
| `android` | JDK 17, Android SDK (platform 36)        | `./gradlew :app:testDebugUnitTest :app:assembleDebug`    |
| `relay`   | Node.js 22                               | `npm run typecheck && npm test`                          |

To try the app without a real desktop app, run any host that implements the protocol on your
machine. The Android emulator reaches your computer at `10.0.2.2`.

## Protocol changes

[docs/PROTOCOL.md](docs/PROTOCOL.md) is the contract between Rebox and every desktop app, so it
changes carefully:

- Update the English and Chinese versions in the same PR.
- Adding a field, endpoint, event type or feature flag is fine within the same version. Changing
  the meaning of something that exists needs a new protocol version and a migration plan.
- Clients and hosts must keep ignoring unknown fields and event types. Don't add code that fails on them.
- Add or update tests on both sides that touch the change (the Android `ProtocolTest`, the relay
  tests, and the reference host's tests in GDBox).

## Code

- Kotlin: follow the existing style (4 spaces, trailing commas). Colors and spacing come from the
  theme in `ui/theme`; don't hard-code them in screens.
- User-visible text goes in `res/values/strings.xml` and `res/values-zh/strings.xml`, both of them.
- Keep UI text short. Use labels, titles and buttons; leave out explanatory captions and hints
  unless leaving them out would make people get things wrong.
- No new analytics, trackers or third-party services.

## Commits and pull requests

- Use [Conventional Commits](https://www.conventionalcommits.org/): `feat(android): …`,
  `fix(relay): …`, `docs(protocol): …`. The description may be in English or Chinese.
- Keep a PR to one topic. Describe what changed and how you checked it; screenshots help for UI changes.
- CI must pass.

By contributing, you agree that your contributions are licensed under the [MIT License](LICENSE).
