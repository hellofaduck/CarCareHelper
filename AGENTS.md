# Agent instructions — CarCareHelper

Local-only Android app (Kotlin + Jetpack Compose, AGP 9.5 built-in Kotlin).
Strategic scope lives in `docs/product.md`; publishing notes in `docs/PUBLISHING.md`.

## Non-negotiable rules

1. **All builds, tests, lints and scans run in Docker** via `scripts/*.sh`.
   Never run gradle/java directly on the host. The host may not even have a JDK.
   Sole exception — Kotlin/Native iOS targets: they cannot build in a linux
   container, so gradle for them runs on the host ONLY through
   `scripts/ios-*.sh` (built-in host-lock, JDK 21); everything else stays in
   Docker via `scripts/*.sh`. See docs/ios-port.md §8.3.
2. **Local-only app**: no analytics, no telemetry, ever — car data never
   leaves the device in any state. The single sanctioned network exception is
   the OPT-IN GitHub self-updater: `INTERNET` + `REQUEST_INSTALL_PACKAGES`
   are declared with justification in the main manifest, and `api.github.com`
   is contacted ONLY when the user taps the manual update check or has
   enabled the daily auto-check (release check + APK asset download).
   Still nothing else goes online — no other network code, no other endpoints.
   Any new permission needs explicit justification (see the
   `android-permissions-security` skill). Update/release conventions live in
   docs/PUBLISHING.md → "Auto-update".
3. **Strings RU + EN**: every new UI string lands in both
   `app/src/main/res/values/strings.xml` and `values-ru/strings.xml` in the same
   change. The iOS String Catalog is generated from them — run
   `python3 scripts/gen-xcstrings.py` in the same change (enforced by
   `StringsXcstringsParityTest` in check.sh).
4. **Dependencies** only through `gradle/libs.versions.toml` (pinned). After adding
   one, run `scripts/scan.sh`.
5. **Commits**: Conventional Commits. Run `scripts/check.sh` before committing.
6. **Development work goes through the `flash-developer` subagents** (the
   user-level ZCode subagent on GLM-5.3-Flash, defined in the client's
   Settings → Subagents). The agent is **language-agnostic** — Kotlin, Swift,
   scripts: all new code, Swift included, goes through it, not through
   `general-purpose`. The main model does NOT write feature/bugfix code
   itself: it orchestrates — decomposes the work, hands each task to a
   `flash-developer` agent in its own git worktree with a self-contained prompt
   (rules 1–5 + the relevant `.zcode/skills/`), serializes Docker builds
   across agents, then merges, chains Room migrations, re-runs
   `scripts/check.sh` on the combined tree and commits. The main model codes
   directly only for very complex, cross-cutting tasks where slicing them
   into subagent briefs costs more than it returns. If the `flash-developer`
   agent type is unavailable, ask the owner to create it in Settings →
   Subagents before starting development.
7. **Bugs go to GitHub Issues, never to TODO.md**. Every reported defect becomes
   an issue (bilingual template: `.github/ISSUE_TEMPLATE/bug_report.yml`);
   TODO.md holds only planned non-bug work and owner-gated orders. When a bug
   is fixed, close the issue with the fixing commit hash. The owner's
   «создай туду»/«добавь в туду» likewise means "create a GitHub issue" —
   follow the `.zcode/skills/todo-to-issue` skill.
8. **Privacy hygiene — see `docs/PRIVACY-HYGIENE.md`**. Business/commercial
   docs (seller identity, account provisioning, company specifics) live in
   the local gitignored `docs-private/`, never in this repo; engineering
   contracts stay public. Every push goes through `scripts/gh.sh`, which
   refuses to push if `scripts/sanitize-check.sh` fails (generic PII
   patterns + the local denylist `docs-private/sanitize-denylist.txt` +
   forbidden tracked paths). Force pushes / history rewrites are
   owner-approved only (`SANITIZE_ALLOW_FORCE=1` after explicit
   confirmation). After cloning, run `scripts/hooks-install.sh` once for the
   host-side pre-push guard.

## Project skills (`.zcode/skills/`)

- `carcare-docker` — how to build/test/scan, cache behavior, troubleshooting.
- `carcare-conventions` — architecture and code style for this repo.
- `carcare-ui-design` — Material 3 design language and screen review pass.
- `carcare-feature-workflow` — the standard loop for implementing a feature.
- `carcare-emulator` — driving the local emulator: adb UI automation helpers,
  demo-data seeding, troubleshooting map (stylus overlay, IME traps, keyboard
  occlusion), rebuild/reinstall cycles.
- `todo-to-issue` — the owner's «создай туду» means "create a GitHub issue"
  via `scripts/gh.sh`, never a TODO.md entry.
- Vendored upstream skills (agp-9-upgrade, testing-setup, navigation-3,
  android-permissions-security, r8-analyzer) — see `.zcode/skills-upstream/`.
- iOS-port skill set (12 skills: `swiftui-pro`, `swiftui-expert-skill`,
  `write-swift`, `swift-testing-pro`, `swiftui-performance-audit`,
  `ios-simulator`, `xcode-build-fixer`, `app-store-review`,
  `kmp-compose-multiplatform`,
  `kotlin-api-design`, `kotlin-tooling-cocoapods-spm-migration`,
  `kotlin-tooling-native-build-performance`) — staged for the iOS port per
  `docs/ios-port.md`; sources and licenses in `.zcode/skills-upstream/`.
  (`kmp-architecture-footguns` and `data-layer-footguns` are GPL-licensed
  upstream, so they stay local-only and are not part of the public tree.)

## Quick reference

```bash
scripts/build.sh        # debug APK
scripts/test.sh         # unit + Robolectric + Compose UI tests
scripts/lint.sh         # ktlint + detekt + Android Lint
scripts/scan.sh         # gitleaks + osv-scanner
scripts/check.sh        # everything, fail-fast
scripts/shell.sh        # shell in the builder container
scripts/emulator.sh     # boot local preview emulator (host-side; no KVM in mac Docker)
scripts/install.sh      # install debug APK on emulator/device + launch (host adb)
scripts/ios-build.sh    # iOS app for the simulator (host: version sync + xcodegen + xcodebuild)
scripts/ios-check.sh    # iOS build + Swift Testing unit tests (host)
scripts/gh.sh           # GitHub ops in Docker (gh + git): push, issues, releases;
                        # one-time GH_TOKEN in ~/.config/carcarehelper/gh.env;
                        # push gate: scripts/sanitize-check.sh must pass
scripts/sanitize-check.sh  # privacy scan: PII patterns + local denylist +
                        # forbidden tracked paths (docs/PRIVACY-HYGIENE.md)
scripts/hooks-install.sh  # one-time: enable .githooks/pre-push on this clone
BUILDER_ARCH=amd64 scripts/build.sh   # Rosetta fallback (arm64 breakage only)
```

The user's real data export (`*.csv` at repo root) is private and gitignored —
never commit, never log its contents verbatim.
