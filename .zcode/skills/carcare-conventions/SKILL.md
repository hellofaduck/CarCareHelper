---
name: carcare-conventions
description: >
  Code and architecture conventions for CarCareHelper (Kotlin + Compose, AGP 9.5
  built-in Kotlin). Use whenever writing or editing Kotlin/Gradle/XML in this repo —
  plugins to apply, package layout, manual DI, dependency rules, RU+EN strings,
  test requirements. Check this before adding dependencies or build-file changes.
---

# CarCareHelper conventions

## Build files (AGP 9 — different from most tutorials)

- **No `org.jetbrains.kotlin.android` plugin.** AGP 9 has built-in Kotlin; applying
  kotlin-android breaks the build. Plugins used: `com.android.application`, `ksp`,
  `ktlint`, `detekt`, `cyclonedx` — nothing else without discussion.
- If build-file behavior seems wrong for AGP 8-era knowledge, consult the vendored
  `agp-9-upgrade` skill references before improvising.
- **All versions pinned** in `gradle/libs.versions.toml`. Never hardcode a version
  in a build script; never add a dependency without a catalog entry. After adding:
  `scripts/scan.sh` (osv-scanner gate).
- Keep `docker/Dockerfile` SDK versions in sync when AGP/compileSdk bump.

## Architecture

Single `:app` module for now; split only when a real boundary appears (e.g. a
`:core:database` module when Room grows).

```
com.carcarehelper.app
├── CarCareApp / AppContainer   # manual DI — no framework
├── core/                       # pure domain logic, no Android imports (Wear lives here)
├── data/                       # Room entities/DAOs/repositories (when they arrive)
└── ui/                         # Compose screens + theme; ViewModels beside their screens
```

- `core/` must stay JVM-pure so it's testable with plain JUnit (see `core/wear/Wear.kt`).
- **Manual DI**: construct collaborators in `AppContainer`, pass through
  `CarCareApp.container`. No Hilt/Koin — revisit only if wiring genuinely hurts.
- Data flows down as `StateFlow`/values via state holders; keep composables dumb.

## Invariants (project law)

1. **No INTERNET permission, no network code, no analytics** — local-only forever.
2. **Every UI string in BOTH `values/strings.xml` and `values-ru/strings.xml`**
   in the same change; composables read text via `stringResource` only.
3. minSdk 26 / targetSdk 37 — don't lower "for compatibility" without asking.

## Tests (required with every feature/fix)

| What | How | Example |
|---|---|---|
| Pure logic (`core/`) | plain JUnit | `WearTest` |
| Android-touching logic | Robolectric | `@RunWith(RobolectricTestRunner)` `@Config(sdk = [36])` |
| Screens/components | Compose rule under Robolectric | `HomeScreenTest` |

Consult the vendored `testing-setup` skill when a new test type is needed
(coroutines, Room in-memory, WorkManager). All tests must pass in Docker:
`scripts/test.sh`.

## Style

- ktlint + detekt (config `detekt.yml`, includes Compose rules) — enforced by
  `scripts/lint.sh`; fix findings, don't suppress unless justified in a comment.
- Comments and identifiers in English; user-facing text via resources only.
