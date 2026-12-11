# Upstream (vendored) skills

Skills vendored from external repositories live in `.zcode/skills/` next to the
project-local `carcare-*` skills (homegrown, not covered here). Do not edit
vendored skills in place — re-vendor from upstream if an update is needed, or
override behavior in a project-local skill instead.

## android/skills wave (2026-11-06)

| Skill | Upstream source | License | Vendored in |
|---|---|---|---|
| agp-9-upgrade | https://github.com/android/skills (`build-system/agp/agp-9-upgrade`, upstream `bf68e2d`) | Apache-2.0 | `90e56d1` (2026-11-06) |
| testing-setup | https://github.com/android/skills (`testing/testing-setup`, upstream `bf68e2d`) | Apache-2.0 | `90e56d1` (2026-11-06) |
| android-permissions-security | https://github.com/android/skills (`security/android-permissions-security`, upstream `bf68e2d`) | Apache-2.0 | `90e56d1` (2026-11-06) |
| navigation-3 | https://github.com/android/skills (`navigation/navigation-3`, upstream `bf68e2d`) | Apache-2.0 | `90e56d1` (2026-11-06) |
| r8-analyzer | https://github.com/android/skills (`performance/r8-analyzer`, upstream `bf68e2d`) | Apache-2.0 | `90e56d1` (2026-11-06) |

## skills.sh wave (2026-12-01)

| Skill | Upstream source | License | Vendored in |
|---|---|---|---|
| android-room-database | https://github.com/krutikJain/android-agent-skills (`skills/android-room-database`) | MIT | `585fef9` (2026-12-01) |
| android-coroutines-flow | https://github.com/krutikJain/android-agent-skills (`skills/android-coroutines-flow`) | MIT | `585fef9` (2026-12-01) |
| android-workmanager-notifications | https://github.com/krutikJain/android-agent-skills (`skills/android-workmanager-notifications`) | MIT | `585fef9` (2026-12-01) |
| verification-before-completion | https://github.com/obra/superpowers (`skills/verification-before-completion`) | MIT | `585fef9` (2026-12-01) |

`data-layer-footguns` was vendored in the same wave but is **not redistributed**:
its upstream repo (https://github.com/maxrave-dev/kotlin-footguns) is GPL-3.0
(whole repo, since initial import; no per-skill license overrides), which is
incompatible with this Apache-2.0 repository. It stays on disk for local use
only (gitignored). Vendored copies of the four skills above were verified
byte-identical to the upstream raw files on 2026-12-11.

## iOS-port wave (2026-12-07)

| Skill | Upstream source | License | Vendored in |
|---|---|---|---|
| swiftui-pro | https://github.com/twostraws/swiftui-agent-skill | MIT | `dd7737c` (2026-12-07) |
| swiftui-expert-skill | https://github.com/AvdLee/swiftui-agent-skill | MIT | `dd7737c` (2026-12-07) |
| write-swift | https://github.com/emilkowalski/skills | MIT | `dd7737c` (2026-12-07) |
| swift-testing-pro | https://github.com/twostraws/swift-testing-agent-skill | MIT | `dd7737c` (2026-12-07) |
| swiftui-performance-audit | https://github.com/dimillian/skills | MIT | `dd7737c` (2026-12-07) |
| ios-simulator | https://github.com/callstack/agent-device | MIT | `dd7737c` (2026-12-07) |
| xcode-build-fixer | https://github.com/AvdLee/xcode-build-optimization-agent-skill | MIT | `dd7737c` (2026-12-07) |
| app-store-review | https://github.com/safaiyeh/app-store-review-skill | MIT | `dd7737c` (2026-12-07) |
| kmp-compose-multiplatform | https://github.com/felipechaux/kmp-compose-multiplatform-skill | MIT | `dd7737c` (2026-12-07) |
| kotlin-api-design | https://github.com/chrisbanes/skills | Apache-2.0 | `dd7737c` (2026-12-07) |
| kotlin-tooling-cocoapods-spm-migration | https://github.com/Kotlin/kotlin-agent-skills | Apache-2.0 | `dd7737c` (2026-12-07) |
| kotlin-tooling-native-build-performance | https://github.com/Kotlin/kotlin-agent-skills | Apache-2.0 | `dd7737c` (2026-12-07) |

`kmp-architecture-footguns` was vendored in the same wave but is **not
redistributed**: the install commit `dd7737c` labeled it MIT, but re-verification
(2026-12-11) showed its upstream repo (https://github.com/maxrave-dev/kotlin-footguns)
is GPL-3.0 since its initial import with no per-skill overrides — the vendored
files are byte-identical to upstream. Same decision as `data-layer-footguns`:
kept on disk for local use only (gitignored).

License texts: [APACHE-2.0.txt](APACHE-2.0.txt), [MIT.txt](MIT.txt)

Reviewed and not adopted (2026-11-06):

- https://github.com/Kotlin/kotlin-agent-skills (`087f568`) — `kotlin-tooling-agp9-migration`
  is KMP-only (we are single-platform); `kotlin-tooling-kotlin-toolchain` targets JetBrains'
  Amper-style Toolchain projects, not Gradle. Revisit if the project ever moves to KMP.
- android/skills `cars/android-for-cars-parked-apps` — for video/games/browsers on Android Auto,
  not a maintenance tracker. Revisit only if Android Auto support is ever planned.

Update procedure: clone upstream, re-copy the skill dirs, update the vendored-in
and upstream commit columns above. On an x86_64 host you may use the official
`android skills update <name>` (Android CLI) instead of manual copying — the CLI
has no arm64-linux build yet, which is why this repo vendors by hand.
