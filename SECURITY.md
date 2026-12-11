# Security Policy

## Design principles

CarCareHelper keeps your car data on the device by design:

- No accounts, no servers, no analytics, no telemetry.
- Your data never leaves the device in any state. Auto-update is off by
  default, so the app goes online only after you opt in — and then for exactly
  one narrowly-scoped use: it contacts `api.github.com` only to check for and
  download the app's own updates (SHA-256-verified APK, installed by the
  system installer over the same signing key). The `INTERNET` and
  `REQUEST_INSTALL_PACKAGES` permissions exist solely for this updater.
- Scheduled reminders run locally via WorkManager.
- Backups are plain files the user exports explicitly.

## Dependency & secret hygiene

- All dependencies are pinned in `gradle/libs.versions.toml` and scanned with osv-scanner.
- Secrets are scanned with gitleaks; keystores and credentials are gitignored and never committed.
- Security scanning runs in Docker (`scripts/scan.sh`) and in CI on every push.

## Reporting a vulnerability

Until the repository is published, report vulnerabilities by opening a confidential
issue marked `security` or contacting the maintainer directly. Once the project is on
GitHub, use private vulnerability reporting (Security → Report a vulnerability).

Please do not open public issues with exploit details.
