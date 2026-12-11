# Contributing

Thanks for considering a contribution!

## Development environment

The only host requirement is **Docker** (with Compose). All builds, tests, lints and
security scans run inside the pinned build image — the host stays clean:

```bash
scripts/build.sh    # assemble debug APK
scripts/test.sh     # unit + Robolectric + Compose UI tests
scripts/lint.sh     # ktlint + detekt + Android Lint
scripts/scan.sh     # gitleaks (secrets) + osv-scanner (dependencies)
scripts/check.sh    # everything above, fail-fast
```

Android Studio works fine for editing and preview (it uses its own SDK), but remember:
**the Docker pipeline is the source of truth**. If it passes in Studio but fails in
Docker, it fails.

## Ground rules

- **Language**: code, identifiers and comments in English. UI strings in **both**
  Russian and English (`values/strings.xml` + `values-ru/strings.xml`) — every new
  string lands in both files in the same change.
- **Dependencies**: only via `gradle/libs.versions.toml` (version catalog), pinned.
  After adding one, run `scripts/scan.sh`.
- **Permissions**: the app is local-only — no analytics, no telemetry, and
  car data never leaves the device in any state. The single sanctioned network
  exception is the opt-in self-updater: `INTERNET` + `REQUEST_INSTALL_PACKAGES`
  are declared and justified in the main manifest, and it may contact
  `api.github.com` only, and only when the user taps the manual check or has
  enabled the daily auto-check (see `docs/PUBLISHING.md` → Auto-update).
  Any new permission needs a justification in the PR.
- **Style**: ktlint + detekt enforced; run `scripts/lint.sh` before committing.
- **Tests**: new features and bug fixes come with tests.
- **Commits**: [Conventional Commits](https://www.conventionalcommits.org/)
  (`feat:`, `fix:`, `chore:`, `docs:`, `test:`, `ci:` …).

## AI-assisted development

Agent instructions live in `AGENTS.md`, project skills in `.zcode/skills/`.
Vendored upstream skills are documented in `.zcode/skills-upstream/README.md`.
