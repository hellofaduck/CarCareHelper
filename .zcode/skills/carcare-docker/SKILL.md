---
name: carcare-docker
description: >
  How to build, test, lint and scan the CarCareHelper Android project in local
  Docker. Use for ANY gradle, build, test, lint, scan, APK or Docker question in
  this repo — never run gradle/java on the host, always go through scripts/*.sh.
  Also use when builds fail inside containers, caches behave oddly, or when
  choosing between arm64 native and amd64 (Rosetta) modes.
---

# CarCareHelper Docker pipeline

The host may not have a JDK or Android SDK — and by project rule, everything runs
inside the pinned builder image (`docker/Dockerfile`: JDK 21, Android SDK, gitleaks,
osv-scanner). Never install Java/Gradle/Android tools on the host.

## Entry points

```bash
scripts/build.sh    # assembleDebug            -> app/build/outputs/apk/debug/
scripts/test.sh     # unit + Robolectric + Compose UI tests
scripts/lint.sh     # ktlint + detekt + Android Lint
scripts/scan.sh     # gitleaks (secrets) + osv-scanner (deps via CycloneDX SBOM)
scripts/check.sh    # all of the above, fail-fast — run before every commit
scripts/shell.sh    # interactive bash in the builder (one-off gradle tasks)
```

For anything not covered (e.g. a single test class):
`scripts/shell.sh` then `./gradlew --no-daemon :app:test --tests "SomeTest"`.

## Architecture notes

- The dependency scan uses **Gradle dependency locking**: `releaseRuntimeClasspath`
  is locked (`app/gradle.lockfile`, committed) and osv-scanner consumes the lockfile
  — so the gate covers exactly what ships in the APK, not the build toolchain
  (detekt/AGP/SDK internals like guava/logback/bouncycastle, which never reach
  devices). After changing dependencies, the lockfile refreshes automatically on
  the next `scripts/scan.sh`; commit the updated lockfile with the dependency change.
  The CycloneDX plugin stays applied for release-time SBOMs (see docs/PUBLISHING.md).
- One image, many compose services (`compose.yaml`); each service is the same
  image with a different command.
- Gradle caches live in the named volume `gradle-cache` (mounted at
  `/cache/gradle`, `GRADLE_USER_HOME`) — NOT in the bind mount. Cold volume =
  slow first run (Gradle distribution + dependencies + Robolectric android-all
  jars get downloaded). Don't delete the volume casually.
- Project files are bind-mounted at `/workspace`; build outputs appear in the
  repo's `build/` dirs (gitignored).
- `--no-daemon` everywhere: containers are ephemeral; daemons would only waste RAM.

## arm64 vs amd64

Default is **native arm64** (Apple Silicon). This relies on AGP ≥ 9.5 shipping
`linux_arm64` build tools (aapt2 et al.) from Maven — a very recent, quietly
shipped capability. If a build fails with native/binary errors (aapt2, ELF,
"Exec format error"):

```bash
BUILDER_ARCH=amd64 scripts/build.sh    # x86-64 container via Rosetta
```

## Android CLI (the sdkmanager successor) — known limitation

Google's `android` CLI (cmdline-tools 22+) replaces `sdkmanager` and also offers
`android skills` (official way to install/refresh the vendored android/skills),
`android docs` (Knowledge Base search) and `android sdk install`. As of
2026-11 it ships **x86_64-native binaries only**: in our arm64 image it fails
("rosetta error: failed to open elf") and under a Rosetta amd64 container it
deadlocks. That is why the Dockerfile still uses `sdkmanager` (with the stub
`package.xml` workaround for the arch-tagged `emulator` package). Re-evaluate
when arm64 binaries land; on amd64 CI runners `android sdk install` is already
usable. Until then, refresh vendored skills manually (see
`.zcode/skills-upstream/README.md`).

Known x86_64-only leftovers in the SDK (zipalign/aidl in build-tools) only
matter for *release* builds — see docs/PUBLISHING.md.

## Emulator (host-side, deliberately)

Docker on macOS has no KVM — an in-container emulator is unusably slow, so
`scripts/emulator.sh` runs the emulator natively (AVD `CarCare_API36`, Pixel 7,
android-36 arm64 image). The system image/AVD were installed through the Docker
image; the emulator binary came straight from Google's macOS arm64 zip because
current sdkmanager can't resolve the arch-tagged `emulator` package (a stub
`package.xml` under `$SDK/emulator` satisfies its dependency check for other
installs). `scripts/install.sh` puts the APK on it via host adb. Screenshots:
`adb exec-out screencap -p > screen.png`.

## Robolectric runtime downloads (Maven Central rate limits)

Parallel containers share one IP; Maven Central occasionally answers HTTP 429 for
Robolectric's `android-all` jars and test classes fail in `classMethod` (setup).
A cached jar lives in the `gradle-cache` volume at
`/cache/gradle/robolectric-deps/`. Run tests with:

```bash
docker compose run --rm \
  -e JAVA_TOOL_OPTIONS=-Drobolectric.dependency.dir=/cache/gradle/robolectric-deps \
  build ./gradlew --no-daemon :app:testDebugUnitTest
```

(The plain `scripts/test.sh` works again once the rate limit clears.)

## Troubleshooting

- **`docker: not found` in agent/ZCode shells (OrbStack)** — the shell may
  lack `~/.orbstack/bin` in PATH, and OrbStack's docker CLI has NO
  `docker compose` plugin (standalone `docker-compose` v5+ only, so
  `docker compose …` → `unknown command`). Fix without touching repo
  scripts — prepend a shim dir whose `docker` forwards `compose` to the
  standalone binary:

  ```bash
  D=/tmp/cch-docker-shim-$$; mkdir -p "$D"
  printf '#!/bin/sh\nif [ "$1" = "compose" ]; then shift; exec "$HOME/.orbstack/bin/docker-compose" "$@"; else exec "$HOME/.orbstack/bin/docker" "$@"; fi\n' > "$D/docker" && chmod +x "$D/docker"
  export PATH="$D:$HOME/.orbstack/bin:$PATH"   # then scripts/*.sh work as-is
  ```

  Shell env does not persist between tool calls — inline the PATH prefix
  or recreate the shim per call.
- **Targeted gradle tasks: `scripts/shell.sh -- <args>` silently does
  NOTHING** — the script execs the interactive compose service `shell`
  and ignores arguments; without a TTY the container exits 0 instantly
  (a false green). Run targeted tests through the build service instead,
  under the build lock: `docker compose run --rm build ./gradlew
  --no-daemon :app:testDebugUnitTest --tests '<Class>'`, and judge by
  the JUnit XML in `app/build/test-results/`, not just the exit code.
  Full `scripts/{build,test,lint}.sh` are fine as-is.
- **`docker compose` hangs / cannot connect** — Docker Desktop not running; start it.
- **First run seems stuck** — SDK/dependency downloads inside the container are
  silent; check Docker Desktop's bandwidth or rerun with `--info`.
- **Compose YAML error** — commands with `:` in them must use block scalars
  (`command: >-`); plain inline scalars break YAML parsing.
- **Image changes needed** — edit `docker/Dockerfile`, then `docker compose build`.
  SDK/tool versions there must stay in sync with `gradle/libs.versions.toml`.
- **Cache weirdness after dependency changes** — try
  `scripts/shell.sh` → `./gradlew --no-daemon --refresh-dependencies assembleDebug`
  before nuking volumes.
