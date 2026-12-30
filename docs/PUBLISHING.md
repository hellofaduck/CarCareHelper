# Publishing & release engineering

Status: **LIVE** — public at `github.com/hellofaduck/CarCareHelper`,
first release `v0.1.0` shipped 2026-12-11 (CI green, updater E2E proven).
License Apache-2.0.

## Decisions (locked)

- **Repo**: `hellofaduck/CarCareHelper`, public.
- **History**: clean start — one squashed `feat` initial commit is pushed as
  `main`; the full local development history stays on the local `history`
  branch and is never pushed.
- **License**: Apache-2.0 (`LICENSE`); vendored skills attributed in
  `.zcode/skills-upstream/README.md` (MIT/Apache-2.0 only; the two
  GPL-licensed skills stay local-only, untracked).
- **Distribution**: GitHub Releases today; a store release (App Store +
  Google Play) is planned — the release plan is maintained privately in the
  local `docs-private/` (never in this repo; the GitHub channel and its
  updater contracts stay). F-Droid (REQUEST_INSTALL_PACKAGES
  anti-feature review / disabled-updater channel) remains possible later.
- **Public commit identity**: `Vyacheslav <49034105+hellofaduck@users.noreply.github.com>`
  (GitHub noreply; pass explicitly with `git -c user.name=… -c user.email=…`
  for publish-ops commits).

## Publish checklist (complete)

- [x] Privacy audit of the tree (real CSV never committed; personal references
      scrubbed: TODO, ios-port.md, fixture vehicle renamed, `.zcode/plans/`
      untracked; real STO name fictionalized everywhere incl. demo seed).
- [x] Vendored skills attribution complete + license texts vendored.
- [x] LICENSE → Apache-2.0; README badges/screenshots/features
      (EN `README.md` + RU `README.ru.md`); issue templates.
- [x] Screenshots (`docs/screenshots/01..05-*.png`, EN; reused by the RU README).
- [x] `scripts/release.sh init` — real keystore + `release/keystore.properties`
      (owner backs both up; losing them kills the update path forever).
- [x] GitHub secrets: `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`,
      `KEY_PASSWORD`.
- [x] Replace `REPO_SLUG` placeholder in `app/.../update/UpdateConfig.kt`
      with `hellofaduck/CarCareHelper` (a pin test asserts the published slug).
- [x] Public repo created (gh), squashed `main` pushed, description + topics
      (android, android-app, apk, foss, open-source, kotlin, jetpack-compose,
      material3, car, car-maintenance, offline-first — the discovery-oriented
      set for store clients like Komi Store, which detects the Android
      platform by the `.apk` release asset), branch protection (required
      check `pipeline`, `enforce_admins=false` so the owner's direct pushes
      keep working while external contributors need green PRs), private
      vulnerability reporting enabled.
- [x] Tag `v0.1.0` → release workflow → verified: contract asset name
      `CarCareHelper-0.1.0-100.apk`, `sha256:` line matches the downloaded
      APK byte-for-byte, SBOM attached, APK installs.
- [x] Updater E2E against the live release (see the recipe below).

## Runbook: shipping a release

1. `scripts/release.sh bump X.Y.Z` — refuses a dirty tree; updates
   `versionName`/derived `versionCode` in `app/build.gradle.kts`, regenerates
   `ios/Version.xcconfig`, commits `chore(release): vX.Y.Z` and creates the
   annotated tag `vX.Y.Z`.
2. `git push origin main vX.Y.Z` — the tag triggers `.github/workflows/release.yml`:
   full check pipeline (reusing `ci.yml` via a job-level `workflow_call`) →
   `release.sh verify-tag` gate (tag == versionName) → signed APK from the
   four secrets → zipalign + `apksigner verify` in-container → rename to the
   contract name → SBOM → git-cliff changelog → GitHub Release with the
   `sha256:` line. Watch it: `gh run watch <id> -R hellofaduck/CarCareHelper`.
3. Verify the release: asset named `CarCareHelper-<versionName>-<versionCode>.apk`,
   `sha256:` line present and matching, SBOM attached.
4. Devices on the previous release pick it up through the in-app updater
   (if its toggle is on) or by sideloading the APK — signature continuity
   makes both a plain in-place update.

Moving a tag before anything was published from it (e.g. the workflow failed):
`git push origin :refs/tags/vX.Y.Z` → `git tag -d vX.Y.Z` → re-tag → push.
Never move a tag whose Release already exists.

### gh on hosts without it (this repo's pattern)

No host-side `gh`: use the local Docker image `cch-gh`
(`FROM docker.io/library/alpine:3.21` + `apk add github-cli`; it has git too).
Auth/token live in the mounted `~/.config/gh`; push from inside the container
after `gh auth setup-git`:

```bash
docker run --rm -v "$HOME/.config/gh:/root/.config/gh" -v "$PWD:/repo" -w /repo \
  --entrypoint sh cch-gh -c 'gh auth setup-git && git push origin main'
```

Scopes needed: `repo` + `workflow` (refresh with `gh auth refresh -s workflow`).
Note: this Docker daemon cannot pull from ghcr.io at all ("denied" on every
tag) — Docker Hub images only. Annotated tags: create on the HOST (the
container git has no identity configured).
`gh.sh` refuses any push that fails `scripts/sanitize-check.sh`, and force
pushes need `SANITIZE_ALLOW_FORCE=1` (owner-approved only) — see
[PRIVACY-HYGIENE.md](PRIVACY-HYGIENE.md).

## Versioning

- Single source of truth: `versionName` + `versionCode` in
  `app/build.gradle.kts`; `ios/Version.xcconfig` is generated from them by
  `scripts/gen-version.sh` (called by `scripts/ios-build.sh`).
- semver `0.x.y` until v1; git tags `v0.x.y`; Conventional Commits.
- `versionCode = major*10000 + minor*100 + patch` (derived, monotonic,
  readable in the asset name).

## Release engineering notes

- Signing: `release/` (gitignored) holds `carcarehelper-release.jks` +
  `keystore.properties`; CI gets them from the four secrets above. Without the
  files the release buildType stays unsigned — contributor builds keep working.
  PKCS12 keystore: ONE password for store and key (`keytool` ignores
  `-keypass` for PKCS12; a mismatched keyPassword fails at signing), so
  `KEY_PASSWORD` == `KEYSTORE_PASSWORD`.
- arm64 caveat: the SDK `zipalign`/`apksigner` binaries are x86_64-only. Release
  artifacts build under `BUILDER_ARCH=amd64` (Rosetta); debug builds don't
  touch them. GitHub runners are amd64 natively.
- R8: keep-rule tuning with the `r8-analyzer` skill and on-device verification
  of the minified release build remain open follow-ups.

## Updater E2E recipe (proven on v0.1.0 — reuse for any release)

Negative (up-to-date): install the current release APK → Settings →
«Check for updates» → expect the "latest version" snackbar.

Positive (update available):

1. Temporarily set a LOWER version (e.g. `versionCode = 99`,
   `versionName = "0.0.9"`) in `app/build.gradle.kts` — no commit.
2. `BUILDER_ARCH=amd64 docker compose run --rm release` — a RELEASE-signed APK
   (same key as the store release; a debug build would break signature
   continuity and the system installer would reject it).
3. Revert `app/build.gradle.kts` (`git checkout --`).
4. `adb install -r -d <apk>` (the `-d` allows the version downgrade onto the
   device), launch → Settings → «Check for updates» → «Version X is
   available» → Download → Install → system "Install unknown apps" flow →
   package installer «Update» → InstallSuccess → verify
   `dumpsys package com.carcarehelper.app` shows the new version.

Handy: the system "allow from this source" toggle (SPA settings screen) is
not exposed to uiautomator — grant the equivalent directly:
`adb shell appops set com.carcarehelper.app REQUEST_INSTALL_PACKAGES allow`.
Known cosmetics: leaving and re-entering Settings resets the card from
"ready to install" back to "Download" (re-downloads); the release body
renders as raw markdown inside the card — keep release bodies lean, or trim
them above the `## Installation` heading if that bothers.

## Auto-update (updater contracts)

There are no product flavors today: the app ships as a single APK (the
planned github/play split for the Play release — the private release
plan §5.2 — will change this). Auto-update is
**off by default** — a Settings toggle «Автоматическое обновление с GitHub»
(its supporting text states the once-a-day check) enables a silent daily
check, and a manual «Проверить обновления» button in Settings is always
available.

The APK declares five permissions, all justified right in the main manifest:
`POST_NOTIFICATIONS` and `READ_CALENDAR`/`WRITE_CALENDAR` for reminders and
the calendar hand-off, plus `INTERNET` and `REQUEST_INSTALL_PACKAGES` for the
updater (the planned play flavor strips the updater pair — see the private
release plan §5.2). The updater contacts ONLY
`api.github.com`
(release check + APK asset download), only for this app's own updates, and
installation always goes through the system installer with user confirmation.
No analytics, no telemetry, no other endpoints — and car data never leaves
the device in any state.

Release conventions the updater depends on — every public release must follow
them or the updater won't see/install it:

- Tag: `v0.x.y` (see Versioning above).
- APK asset name: `CarCareHelper-<versionName>-<versionCode>.apk`. The updater
  parses the `versionCode` out of the file name to decide whether the release
  is newer — no APK download is needed just to detect an update, but a release
  without a properly named APK asset is invisible to it.
- The release body MUST contain a `sha256: <64 lowercase hex>` line with the
  checksum of the APK asset. The updater verifies the downloaded file against
  it and refuses to install on any mismatch.
- Installation goes through the system installer, which enforces signature
  continuity: updates install only over an APK signed with the same key.

The silent app-start update check runs only while «Автоматическое обновление
с GitHub» is enabled, throttled to at most once per 24 h; the manual
«Проверить обновления» action in Settings works regardless.

Release notes surface at both ends of the flow. The Settings update card
renders the fetched release body, and on the first launch after an update the
app shows a dismissible «What's new» dialog with the installed version's
notes — exactly once per version. Both renderings strip the `sha256:` line
(it remains in the release body for checksum verification only) and are fed
from an offline changelog cache the check persists in the update settings
(SharedPreferences survive the APK update), so showing notes adds no network
calls; a release body without displayable text simply stays silent.

## Weekly automated dependency releases

`release.yml` has three triggers sharing one job graph: a pushed `vX.Y.Z` tag
(the manual path, unchanged), `schedule` — Friday 07:00 UTC (10:00 MSK) — and
`workflow_dispatch` ("run the weekly logic now"). Dependabot opens its PRs on
Thursdays 10:00 MSK (pinned in `.github/dependabot.yml`), so every update has
a full day of CI head start before the sweep.

Friday's run: `scripts/automerge-dependabot.sh` merges the SAFE dependabot
PRs one-by-one — branch protection needs an up-to-date, green head per merge,
and every merge moves main, hence the cascade with CI waits in between —
then `scripts/release.sh gate` decides whether the accumulated commits
deserve a release. If yes, the pipeline runs the full check on the post-merge
tip and `scripts/release.sh auto-bump` publishes a patch release
(vX.Y.Z → vX.Y.(Z+1)) through exactly the same commit + annotated tag +
push dance as the manual path. Tag-triggered runs never merge PRs and never
bump versions — manual releases work exactly as before.

### What counts as safe

safe = title parses as `build(deps): Bump X from A to B` AND X is not
denylisted AND both versions are plain (no beta/rc suffixes) AND the major
did not change. Anything else skips, by design — majors and denylisted
components are human decisions:

| Denylisted | Why it stays manual |
|---|---|
| `kotlin`, `org.jetbrains.kotlin*` | Kotlin majors need the host-only Kotlin/Native check (`scripts/ios-check.sh`) CI cannot run |
| `org.jetbrains.kotlinx:kotlinx-datetime` | 0.x line — minors can break API |
| `agp`, `com.android*` | AGP moves compileSdk/toolchain |
| `ksp`, `com.google.devtools.ksp*` | 2.3.13 regression precedent |
| `*compose-bom*` | gates compileSdk minors (PR #16) |
| `*material3*` | anchor-API churn precedent |
| `room`, `androidx.room*` | schema/KSP-coupled, migrations need review |
| `detekt`, `io.gitlab.arturbosch.detekt*`, `*compose.rules*` | lint toolchain, jvm-target/JDK cap policy |
| `cyclonedx`, `org.cyclonedx*` | release-pipeline component |
| `eclipse-temurin*`, `alpine` | builder JDK-LTS policy |
| `*robolectric*` | ≥4.18 ships linux-arm64 natives, needs the local arm64 builder check |

Denylisted PRs deliberately linger open for manual review — that is why the
dependabot `open-pull-requests-limit` is 10: they must not crowd safe updates
out of the default limit of 5.

### The NO-RELEASE gate

Auto-releases ship only when EVERY commit since the last tag is a dependency
bump (`build(deps): Bump …` / `chore(deps) …`). Anything else — a fix, a
feature, docs — and the scheduled run ends as a green no-op printing
`NO-RELEASE`; shipping it needs a deliberate `scripts/release.sh bump`.

### Failure modes (nothing is lost — next week retries)

- Readiness is judged from the PR's OWN check rollup (`gh pr checks` — the
  exact view branch protection evaluates at merge time), never from
  sha-level check runs and never by "all checks pass". A dispatched ci.yml
  run can sit green on the head sha while `gh pr checks` reports nothing —
  sha-level checks are invisible to the merge evaluation (the live probe
  that killed the v4 dispatch recovery) — and an unrelated repo-level check
  can sit green next to a missing required one (live run 52536322599). The
  required check (`REQUIRED_CHECK_NAME`, default `pipeline`) must have
  bucket `pass` in the rollup with nothing red.
- The bot never manufactures CI for a PR branch, because nothing a workflow
  pushes can give that PR a genuine check: GITHUB_TOKEN pushes trigger NO
  workflows (recursion guard — an `update-branch` head stays check-less,
  run 52536322599), and a self-dispatched ci.yml run is green on the sha yet
  never reaches the PR rollup the merge reads. Only dependabot's own pushes
  carry real PR CI. Hence merge-first — a fresh green head merges as-is with
  no extra CI — and ONE recovery cycle for everything else: comment
  `@dependabot rebase`, wait for dependabot's own push to move the branch
  tip (`REBASE_WAIT_MIN`, default 15 min), judge the genuine pull_request
  CI that rebase triggers, merge again. A PR whose branch the bot once
  touched (an "orphan" with no rollup at all; `REQUIRED_GRACE_MIN`, default
  4 min, decides) is only ever repairable by that dependabot rebase.
- The head sha is ALWAYS resolved from the git ref (`git ls-remote origin
  refs/heads/<branch>`), never from the PR API: `headRefOid` lags the branch
  for minutes after any push, and a live run (52539654230) dispatched and
  judged stale pre-push shas while the true tips moved on — the ref is
  synchronous truth, the same thing the merge itself evaluates. The PR view
  is consulted only as a convergence gate before the FIRST merge attempt:
  if it has not caught up with the pinned tip in ~30 s, the head is treated
  as orphaned and enters the recovery cycle (not an error).
- Recovery failures are skips, not errors: a failed comment
  (`SKIPPED-COMMENT`) or a tip that never moves (`SKIPPED-NOREBASE` —
  dependabot may not serve commands from the Actions bot, or may just be
  slow) leave the PR open for manual / next-week handling.
- Red CI on a safe PR: failed jobs are rerun ONCE (Maven Central 429s are the
  known flake family); still red → the PR is skipped.
- CI pending beyond `PER_PR_WAIT_MIN` (45 min): the PR is skipped as slow CI.
- Time budget (`TIME_BUDGET_MIN`, 240 min) exhausted: leftovers are reported
  (`LEFT-BUDGET`) and retried next Friday.
- Merge rejected for non-policy reasons, or rejected again after a recovery
  cycle: skipped (`SKIPPED-BLOCKED`); the PR stays open for manual handling.
- If main moves during the long check job, the release job's guard ends the
  run cleanly before anything is published.
- The built APK is uploaded as a run artifact (`release-dist`) before the
  release/push steps, so a late failure never loses the build.

### Owner action + disabling

No owner action is required for the merge automation. Branch protection on
main (required check: `pipeline` only; no PR-review requirement; no merge
queue) is satisfied purely by dependabot's own CI: fresh PR heads carry a
real `pipeline` run, and a recovered PR gets one from dependabot's rebase.
Nothing the automation pushes itself is ever relied on (see Failure modes
for why nothing else CAN give a PR a genuine check).

One open unknown remains, stated honestly: the scheduled release PUSH has
never been exercised live. That flow (release.yml: release commit →
temporary `release-bump/<timestamp>` branch → ci.yml dispatched onto the
exact sha → sha-level check awaited, ≤25 min → `git push --atomic origin
HEAD:main <tag>`) depends on whether DIRECT-push required-check evaluation
accepts a dispatched check — the same check kind that PR merge rollups
ignore. If protection rejects the push, the run fails closed BEFORE
anything reaches main (the tag does not land either — the push is
`--atomic`), the built APK is already safe as the `release-dist` run
artifact, and the owner publishes the same content through the manual path:
`scripts/release.sh bump` + tag push. The temp branch is deleted on step
exit; a leftover would be harmless anyway.

To switch the automation off entirely: `gh workflow disable release` stops
merging AND releasing (including the tag path — re-enable it for manual
releases).

The workflow's own pushes do NOT re-trigger it: GitHub refuses workflow
events created by GITHUB_TOKEN (recursion guard) — do not "fix" that.

## Lessons from publishing v0.1.0 (2026-12-11)

**CI traps of the first run — all fixed on main, remember them for any new
workflow:**

1. A reusable workflow is called at JOB level
   (`jobs.check.uses: ./.github/workflows/ci.yml`). A step-level `uses:` is
   resolved as a composite action → `Can't find 'action.yml' … Did you forget
   to run actions/checkout?`.
2. A named volume mounted at a path ABSENT from the image is created
   root-owned on a fresh runner → the non-root builder user cannot write the
   debug keystore (`validateSigningDebug` fails). Fix: pre-create the path
   WITH the right owner in the Dockerfile — the first mount copies image
   content AND ownership.
3. `-Drobolectric.dependency.dir` switches Robolectric into strict offline
   mode (LocalDependencyResolver — no downloads). It is an OrbStack-only
   workaround and lives in `scripts/env.sh`; compose leaves
   `JAVA_TOOL_OPTIONS` empty by default so CI runners download android-all
   jars themselves. A fresh cache volume + this property = every Robolectric
   test fails (~375/644).
4. `performScrollTo` on a node produced by an async Room flow must be
   preceded by `waitUntil { onAllNodesWithText(...).fetchSemanticsNodes().isNotEmpty() }`
   — the header-only wait leaves lazy rows uncomposed on slower CI CPUs
   (ProfileScreenTest strike 5, deterministic 2/2 on runners, fixed `7701dc7`).
5. Known flake family: ProfileScreenTest (SQLiteConnectionPool is covered by
   the retry rule; AssertionError timing flakes are not — fix the test, don't
   rerun-and-pray on CI).

**Device install:** `INSTALL_FAILED_UPDATE_INCOMPATIBLE` that persists AFTER
the app was uninstalled means a copy still exists under ANOTHER user — on
Android 15 check the Private Space: `pm list users` →
`pm path --user <N> com.carcarehelper.app` per user →
`pm uninstall --user <N> com.carcarehelper.app`. Debug→release key migration
is a one-time uninstall (use the app's own zip backup before removing if the
data matters; release builds are not debuggable, so `run-as` no longer works
on them — after release install the only data path is the app's backup/restore).

**Ops trivia:** Dependabot arrives within minutes of going public and its
major-bump PRs inherit whatever CI state main had — rebase them after CI
fixes. `zsh` cannot `source scripts/env.sh` (BASH_SOURCE) — export the env
vars manually in zsh sessions.

**Dependabot sweep (2026-12-11, 9 PRs in one sitting):**

- Branch protection is strict ("branch up to date"), which would force a
  full CI cycle between every sequential merge. Pattern that works: make
  sure each head is green on the exact tree it was tested against, then
  `gh pr merge <N> --squash --delete-branch --admin`. Never admin-merge a
  red or untested head.
- Adjacent lines in `gradle/libs.versions.toml` conflict even for
  unrelated bumps — rebase on the host, resolve by keeping BOTH version
  lines, force-push the dependabot branch via
  `./scripts/gh.sh git push origin <local>:<branch> --force`.
- The token can merge PRs but CANNOT close or comment on them
  (`closePullRequest`/`addComment`: "Resource not accessible by personal
  access token"). To close an unwanted dependabot PR, delete its head
  branch — GitHub auto-closes same-repo PRs:
  `./scripts/gh.sh git push origin --delete <branch>`.
- Maven Central 429s ("Too Many Requests" resolving a pom) are the known
  upstream flake family — rerun the failed job; the bump itself is fine.
- JDK policy: the builder image stays on the LTS line. detekt 1.23 caps
  `--jvm-target` at 22, so a JDK 24 base image fails lint (PR #2, closed);
  `eclipse-temurin` majors are ignored in dependabot.yml — move to the
  next LTS deliberately, with a detekt upgrade.
- Arch-sensitive bumps need a local check: Robolectric ships linux-arm64
  native graphics from 4.18-beta (CI runners are amd64-only). Before
  merging a Robolectric bump, run a Compose test class on the arm64
  builder. 4.19-beta-1 passed; one "Database is closed" in
  `ProfileScreenTest.profileEdit_persistsAllFields` was a non-reproducing
  teardown race (Room flow created after DB close) — rerun before
  blaming the bump.
- After a `docker/gh.Dockerfile` base bump lands (alpine 3.21 → 3.25),
  rebuild the local gh image once: `docker compose build gh` — plain
  `compose run` keeps serving the stale image.
