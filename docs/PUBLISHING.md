# Publishing & release engineering

Status: **in progress (2026-12-11)**. Target: public repo
`github.com/hellofaduck/CarCareHelper`, license Apache-2.0.

## Decisions (locked)

- **Repo**: `hellofaduck/CarCareHelper`, public.
- **History**: clean start — one squashed `feat` initial commit is pushed as
  `main`; the full local development history stays on the local `history`
  branch and is never pushed.
- **License**: Apache-2.0 (`LICENSE`); vendored skills attributed in
  `.zcode/skills-upstream/README.md` (MIT/Apache-2.0 only; the two
  GPL-licensed skills stay local-only, untracked).
- **Distribution**: GitHub Releases only. F-Droid (REQUEST_INSTALL_PACKAGES
  anti-feature review / disabled-updater channel) and Google Play remain
  possible later, decision pending.

## Publish checklist

- [x] Privacy audit of the tree (real CSV never committed; personal references
      scrubbed: TODO, ios-port.md, fixture vehicle renamed, `.zcode/plans/`
      untracked).
- [x] Vendored skills attribution complete + license texts vendored.
- [x] LICENSE → Apache-2.0; README badges/screenshots/features
      (EN `README.md` + RU `README.ru.md`); issue templates.
- [x] Screenshots (`docs/screenshots/01..05-*.png`, EN; reused by the RU README).
- [ ] `scripts/release.sh init` — real keystore + `release/keystore.properties`
      (owner backs both up; losing them kills the update path forever).
- [ ] GitHub secrets: `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`,
      `KEY_PASSWORD`.
- [x] Replace `REPO_SLUG` placeholder in
      `app/src/main/java/com/carcarehelper/app/update/UpdateConfig.kt`
      with `hellofaduck/CarCareHelper` (landed in the publish-slug merge BEFORE
      the first release tag; a pin test now asserts the published slug).
- [ ] Create the public repo (gh), push the squashed `main`, set description +
      topics (android, android-app, apk, foss, open-source, kotlin,
      jetpack-compose, material3, car, car-maintenance, offline-first — the
      discovery-oriented set for store clients like Komi Store, which detects
      the Android platform by the `.apk` release asset, and GitHub topic
      pages), branch protection requiring CI, private vulnerability
      reporting (SECURITY.md already points to it).
- [ ] Tag `v0.1.0` → release workflow (see below) → verify the first Release:
      contract asset name, `sha256:` line in the body, SBOM attached, APK
      installs over the debug/emulator build.
- [ ] Updater E2E: build with `versionName 0.1.9` → sees v0.1.0 → downloads →
      sha256 passes → system installer → installs. Negative: a build above the
      release shows «актуально».

## Versioning

- Single source of truth: `versionName` + `versionCode` in
  `app/build.gradle.kts`; `ios/Version.xcconfig` is generated from them by
  `scripts/gen-version.sh` (called by `scripts/ios-build.sh`).
- semver `0.x.y` until v1; git tags `v0.x.y`; Conventional Commits.
- `versionCode = major*10000 + minor*100 + patch` (derived, monotonic,
  readable in the asset name).
- Release flow: `scripts/release.sh bump X.Y.Z` → commit `chore(release): vX.Y.Z`
  + annotated tag → push tag → `.github/workflows/release.yml` runs the full
  check pipeline, gates tag == versionName, builds and signs the release APK in
  Docker, renames it to the contract name, attaches the CycloneDX SBOM and a
  git-cliff changelog, and publishes the GitHub Release via `gh`.

## Release engineering notes

- Signing: `release/` (gitignored) holds `carcarehelper-release.jks` +
  `keystore.properties`; CI gets them from the four secrets above. Without the
  files the release buildType stays unsigned — contributor builds keep working.
- arm64 caveat: the SDK `zipalign`/`apksigner` binaries are x86_64-only. Release
  artifacts build under `BUILDER_ARCH=amd64` (Rosetta); debug builds don't
  touch them.
- R8: keep-rule tuning with the `r8-analyzer` skill and on-device verification
  of the minified release build remain open follow-ups.

## Auto-update (updater contracts)

There are no product flavors: the app ships as a single APK. Auto-update is
**off by default** — a Settings toggle «Автоматическое обновление с GitHub»
(its supporting text states the once-a-day check) enables a silent daily
check, and a manual «Проверить обновления» button in Settings is always
available.

Because the updater lives in the same APK, the single build declares exactly
two permissions, `INTERNET` and `REQUEST_INSTALL_PACKAGES`, both justified
right in the main manifest. The updater contacts ONLY `api.github.com`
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
  continuity: updates install only over an APK signed with the same key. The
  release keystore must therefore exist before the first public release.

The silent app-start update check runs only while «Автоматическое обновление
с GitHub» is enabled, throttled to at most once per 24 h; the manual
«Проверить обновления» action in Settings works regardless.
