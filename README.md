<p align="center">
  <img src="docs/branding/app-icon.png" width="112" alt="CarCareHelper logo" />
</p>

<h1 align="center">CarCareHelper</h1>

<p align="center">
  <strong>Local-first car maintenance tracker for Android.</strong><br/>
  Service history, wear of consumables, repair plans and reminders — by date or by odometer.<br/>
  Русская версия этого документа: <a href="README.ru.md">README.ru.md</a>
</p>

<p align="center">
  <a href="https://github.com/hellofaduck/CarCareHelper/releases"><img src="https://img.shields.io/github/v/release/hellofaduck/CarCareHelper?display_name=tag&sort=semver" alt="Release"></a>
  <a href="LICENSE"><img src="https://img.shields.io/github/license/hellofaduck/CarCareHelper" alt="License"></a>
  <a href="https://github.com/hellofaduck/CarCareHelper/actions/workflows/ci.yml"><img src="https://github.com/hellofaduck/CarCareHelper/actions/workflows/ci.yml/badge.svg" alt="CI"></a>
  <a href="#"><img src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android" alt="Android 8.0+"></a>
  <a href="#"><img src="https://img.shields.io/badge/Kotlin-2.4-7F52FF?logo=kotlin" alt="Kotlin 2.4"></a>
  <a href="#"><img src="https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4" alt="Compose M3"></a>
  <a href="#"><img src="https://img.shields.io/badge/PRs-welcome-brightgreen" alt="PRs welcome"></a>
  <a href="https://z.ai"><img src="https://img.shields.io/badge/Made%20with-GLM-4E6BFF?logo=z.ai&logoColor=white" alt="Made with GLM"></a>
</p>

<p align="center">
  <img src="docs/screenshots/01-timeline.png" width="30%" alt="Timeline"/> <img src="docs/screenshots/02-parts.png" width="30%" alt="Parts"/> <img src="docs/screenshots/03-plan.png" width="30%" alt="Plan"/><br/>
  <img src="docs/screenshots/04-services.png" width="30%" alt="Services"/> <img src="docs/screenshots/05-settings.png" width="30%" alt="Settings"/>
</p>

## Why

Most car apps want your data in the cloud before they show you a single screen.
CarCareHelper keeps everything on your phone: **no accounts, no subscriptions,
no analytics, no telemetry — your car data never leaves the device.**

The single, deliberate exception is the **opt-in self-updater** (see
[Privacy](#privacy)): it ships disabled, and when you enable it, it talks to
exactly one host — `api.github.com` — to check for and download the app's own
updates.

## Features

- **🚗 Multi-vehicle garage** — profile per car (make, model, year, VIN, СТС
  photos as attachments in app-private storage), quick switcher in the top bar.
- **📏 Odometer history** — not just a current value: every reading is kept,
  average km/day drives wear forecasts as dates («~4 days at your pace»).
- **📜 Timeline** — a single feed of all operations: ТО, repairs, tuning, tire
  service, parts, other; per-record works/parts cost breakdown and totals.
- **🔧 Consumables with wear** — parts tracked against km and/or time intervals;
  wear %, remaining km/date, forecast; repeat rules auto-plan the next
  replacement; replace/remove flows with a full archive.
- **🛞 Tire sets** — seasons, installed/awaiting/retired status, mileage that
  accrues only while installed, complete swap history.
- **⏰ Reminders** — wear thresholds (80/95/100%), insurance expiry
  (30/14/3 days), maintenance plans, optional oil-level checks with consumption
  trend; snooze / to-calendar / hide actions on every reminder.
- **🛡 Insurance** — ОСАГО / КАСКО / custom policies with photos and expiry
  tracking.
- **📅 Calendar integration** — events written only by explicit user action via
  the local Calendar Provider; no cloud code.
- **💾 Import & backup** — legacy CSV / MyCar import, per-entity CSV export,
  full zip backup (database + attachments) and automatic once-a-day backup into
  a Google Drive folder of your choice via the system document picker — with
  validated replace-all restore for phone changes.
- **📊 Statistics** — costs by year / category / service place, kilometres per
  year.
- **🌍 RU + EN** interface; Material 3, dark mode, per-app language.

An iOS companion app (KMP `:shared` domain + SwiftUI UI) is in progress — see
[docs/ios-port.md](docs/ios-port.md).

## Download

Get the APK from [**Releases**](https://github.com/hellofaduck/CarCareHelper/releases)
and sideload it (Android will ask to allow installs from this source once).
The app updates itself from GitHub Releases only if you enable that in
Settings → Update.

## Privacy

Car data never leaves the device. Every permission, and why:

| Permission | Why |
|---|---|
| `POST_NOTIFICATIONS` | Reminders about worn parts, expiring policies and a stale odometer. |
| `READ_CALENDAR` / `WRITE_CALENDAR` | Creating calendar events for planned maintenance — only when you tap «To calendar». |
| `INTERNET` | The opt-in self-updater: check for and download the app's own updates from `api.github.com`. Nothing else, ever. |
| `REQUEST_INSTALL_PACKAGES` | The same updater: hand the downloaded APK to the system installer (you confirm every install). |

The auto-update toggle is **off by default** — until you opt in, the app makes
no network connections at all. No analytics, no telemetry, no accounts.

## Tech stack

Kotlin 2.4 · Jetpack Compose (Material 3) + Navigation 3 · Room (KMP, schema
history from v1) · WorkManager · kotlinx-datetime / serialization ·
KMP `:shared` domain module shared with the SwiftUI iOS port ·
Docker-based build/test/lint/scan pipeline (ktlint, detekt, Android Lint,
gitleaks, osv-scanner, CycloneDX SBOM) · 600+ unit / Robolectric / Compose UI
tests.

## Development

The only host requirement is Docker — everything (build, test, lint, secret and
dependency scans) runs in a pinned container:

```bash
scripts/build.sh    # assemble debug APK (app/build/outputs/apk/debug/)
scripts/test.sh     # unit + Robolectric + Compose UI tests
scripts/lint.sh     # ktlint + detekt + Android Lint
scripts/scan.sh     # gitleaks (secrets) + osv-scanner (dependencies)
scripts/check.sh    # everything, fail-fast
```

First run builds the Docker image (JDK 21 + Android SDK, ~10 min); afterwards
everything is cached. Apple Silicon runs native `arm64` containers; fall back
with `BUILDER_ARCH=amd64 scripts/build.sh`. iOS targets build on the host only
through `scripts/ios-*.sh` (see [docs/ios-port.md](docs/ios-port.md) §8.3).

Want to drive the app without Android Studio? `scripts/emulator.sh` boots a
local emulator and `scripts/install.sh` installs the debug APK on it.

Releasing is tag-driven (`scripts/release.sh bump X.Y.Z` → push tag → CI signs
the APK, attaches an SBOM and publishes the GitHub Release) — see
[docs/PUBLISHING.md](docs/PUBLISHING.md).

## Contributors

- **Vyacheslav ([@hellofaduck](https://github.com/hellofaduck))** — product,
  testing and releases.
- **GLM ([Z.ai](https://z.ai))** — the AI coding model that implemented the
  codebase in agentic sessions alongside the owner.

## Contributing

Issues and pull requests are welcome. Please read
[CONTRIBUTING.md](CONTRIBUTING.md) first — the Docker pipeline runs on every
PR, and new UI strings must land in both `values/` and `values-ru/`.

## License

[Apache-2.0](LICENSE). Vendored agent skills and their licenses are attributed
in [.zcode/skills-upstream/README.md](.zcode/skills-upstream/README.md).
