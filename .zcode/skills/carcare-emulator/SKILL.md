---
name: carcare-emulator
description: >
  Drive the local Android emulator for CarCareHelper — boot, APK install,
  UI automation via adb (uiautomator dump taps, text input, dialogs),
  screenshots, demo-data seeding, and the full troubleshooting map (stylus
  overlay, IME traps, keyboard occlusion, signature mismatches, adb text
  quirks). Use whenever a task involves running, showing, verifying or
  manipulating the app on the emulator, or recovering from emulator/adb
  weirdness, or doing rebuild-and-reinstall cycles around Docker builds.
---

# CarCareHelper emulator driving

Host-side emulator (`scripts/emulator.sh`, AVD `CarCare_API36`). Source the
helpers first — everything below assumes them:

```bash
source .zcode/skills/carcare-emulator/scripts/ui-helpers.sh
```

## Lifecycle

```bash
scripts/emulator.sh                 # boot (window opens; script auto-heals platform-tools symlink)
emu_wait_boot                       # blocks until sys.boot_completed=1
scripts/build.sh && adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.carcarehelper.app/.MainActivity
```

- `install -r` is safe: the debug keystore is stable since the `android-home`
  Docker volume landed (commit 8f21fc5). If you EVER see
  `INSTALL_FAILED_UPDATE_INCOMPATIBLE` it means an APK from before the volume
  is installed — `adb uninstall com.carcarehelper.app && adb install …` (LAST
  RESORT: wipes app data, demo data must be re-seeded, see below).
- Emulator reboot keeps AVD data: `adb reboot` is a safe panic button (~15 s).

## UI automation — rules that cost an hour to learn

1. **Never blind-fire.** After every tap/type, dump and grep the expected value
   (`emu_texts`, `emu_grep`). The accessibility dump is ground truth — it never
   lied about field contents.
2. **Text input**: `emu_type 'Two words'` auto-escapes spaces to `%s` (raw
   `input text` splits on spaces and silently drops the tail). **Cyrillic is
   impossible** via `input text` — demo text must be English/transliterated.
3. **Keyboard**:
   - Hide with `emu_hide_keyboard` (= one BACK). BACK closes the IME first,
     only a second BACK would dismiss the dialog.
   - **Conditional close (2026-12-11 lesson)**: BACK sent when the IME is
     ALREADY closed dismisses the DIALOG and loses everything typed. Close
     conditionally: `adb shell dumpsys input_method | tr -d '\r' | grep -q
     'mInputShown=true' && adb shell input keyevent KEYCODE_BACK` — after IMEs
     that auto-collapse (number fields with done-action) the unconditional
     helper is a data-shredder.
   - **NEVER use ESC (keyevent 111)** to hide the keyboard — it dismisses the
     whole dialog and loses the input (lost data twice this way).
   - Clear a field: `emu_tap_edit_idx N` → `emu_clear 5` (MOVE_END then DELs —
     the cursor is not guaranteed to be at the end).
4. **Keyboard occlusion**: low fields can sit UNDER the IME; a tap then hits
   keyboard digits (symptom: stray digits appended to fields!). The app forms
   have `imePadding` now, but dialogs still need care: before tapping a field
   in the lower half, scroll the dialog UP (`input swipe 540 1600 540 700 400`)
   and re-dump. **Swipe DOWN inside a dialog = pull-to-dismiss / navbar tap** —
   never swipe down in a form.
5. **Where Save lives**: the operation form (full-screen dialog) has
   Cancel/Save in the TOP bar — always reachable. AlertDialog-based forms
   (part, insurance, vehicle) have Save at the BOTTOM — hide the keyboard first.
6. **Tapping fields**: prefer `emu_tap_edit_value '<current text>'`; index maps
   shift when a multiline field grows, when a dialog SCROLLS under an open
   keyboard (indices are only trustworthy with the IME closed — type
   top-down, conditional-close between fields), and between create/edit
   (an edited record's works-and-parts TABLE rows appear as extra EditTexts
   above Place and shift everything). Reference maps (verify against the dump):
   - Operation form (create, 2026-12-11): 0 category SELECTOR (styled as an
     EditText — tapping it opens the category popup, not a keyboard!) ·
     1 title · 2 odometer (prefilled) · 3 parts cost · 4 labor · 5 total
     (auto) · 6 place (+ table row EditTexts below for records that have them)
   - Operation form (edit): table rows insert themselves around idx 5-7 —
     re-dump and prefer value-taps over index-taps.
   - Part form: 0 name · 1 tag · 2 interval km · 3 interval months ·
     4 odometer at install · 5 notes (create + edit identical)
   - Works-and-parts table rows are the SOURCE OF TRUTH for costs when
     present: a stray value typed into a table cell overrides the aggregate
     parts/labor fields (symptom: record shows labor-only total). Clear the
     stray cell, not the aggregates.
7. **Screenshots**: `emu_shot /tmp/name.png`. Don't parse screenshots when a
   dump answers the question; image-analysis of screenshots is flaky (CDN URL
   signatures with `+` can 400).

## Troubleshooting map (symptom → cause → fix)

| Symptom | Cause | Fix |
|---|---|---|
| Typed text lands nowhere; focus + IME look fine | "Try out your stylus" tutorial overlay swallowing input | `adb shell am broadcast -a com.android.server.InputMethodService.SHOW_STYLUS_EVENTS_ACK` (permanent), dismiss overlay, retype |
| Still nothing after IME juggling | `ime set` was run with a wrong/partial IME id → events go nowhere | `adb shell ime list -s` → set the FULL id, or just `adb reboot` |
| Stray digits appear in number fields | Tap landed on the IME digits under the field | scroll dialog up; MOVE_END+DEL to repair the field |
| A field shows unexpected/glued text — "the app has a bug" | automation typed into the wrong field (occluded tap, shifted index map); once mistaken for an app bug until a DB query settled it | verify the DATA before blaming the CODE: re-dump and read every field; settle app-bug questions with what was actually persisted (direct DB query — debug builds allow `adb shell run-as com.carcarehelper.app`) |
| `input text` drops everything after a space | adb splits args | use `emu_type` (auto `%s`) |
| Dialog vanished with the input | ESC keyevent or down-swipe | BACK (once) hides keyboard; swipe only UP in dialogs |
| install -r fails on signature | pre-volume APK installed | one-time uninstall+install, then re-seed demo data |
| Emulator totally wedged | — | `adb reboot` (data survives) |
| Taps "succeed" but hit wrong things / EDIT_x_NOT_FOUND while the form is clearly open | stale uiautomator dump: `uiautomator dump` fails intermittently during animations and leaves the previous file | `emu_dump` retries and checks the success string — if you copy the pattern elsewhere, never trust a dump without verifying `"dumped to"` |
| Dump succeeds but misses a just-opened POPUP (dropdown menu) | a "successful" dump can still capture the pre-popup window frame — success ≠ fresh | dump-until-marker: re-dump in a loop until the expected marker text (e.g. `"+ Add vehicle"`) is IN the dump, then act |
| Dropdown menu item tap does nothing | menu item text nodes are `clickable=false`; the label-tap pattern misses | find the text node's bounds, then tap the CENTER of the smallest `clickable="true"` node whose bounds CONTAIN it (containment tap) |
| SQL update via `run-as sqlite3` shows in the DB but the running UI ignores it | Room invalidation doesn't refresh a backgrounded/idle process on external writes | `am force-stop` + relaunch after external DB edits — never conclude the app ignored a change without a restart |
| SAF "Choose folder": root `Download` says "Can't use this folder" | Android privacy rule — top-level storage dirs are not grantable | CREATE NEW FOLDER inside it (e.g. `CarCareBackup`) → USE THIS FOLDER → ALLOW; second "Back up now" must still leave exactly ONE zip (rotation via document-URI overwrite) |
| Date field unreachable by text match | DateField is a readOnly field under a clickable overlay that hides its semantics (also a TalkBack smell) | tap by coordinates (between category and title), then picker "Switch to text input mode" → type `MM/DD/YYYY` → OK |
| App crashes / "keeps stopping" after an action | runtime bug that only real data triggers (e.g., duplicate LazyColumn keys from two id spaces) | crash triage FIRST: `adb logcat -d -b crash | grep -A 30 "FATAL EXCEPTION"` — read the top app frames before hypothesizing; re-run the trigger after the fix |
| Dialog closed itself mid-fill, data gone | unconditional BACK/emu_hide_keyboard while the IME was already hidden (number fields auto-collapse) | conditional close via `dumpsys input_method` (rule 3); re-open and re-fill |
| Record cost shows one component only / wrong total | a works-and-parts table cell caught a stray value (it overrides the aggregates) | re-open the form, find the EditText holding the duplicate below the labor/total pair, MOVE_END+DEL it, save |
| Screenshot needs a clean Plan tab / no "Reminders are off" card | POST_NOTIFICATIONS not granted | `adb shell pm grant com.carcarehelper.app android.permission.POST_NOTIFICATIONS` + force-stop/relaunch removes the card |
| Status bar cluttered in screenshots | `cmd statusbar demo start` no longer exists on API 36 (command list changed) | accept the real status bar, or hide specific icons via `cmd statusbar` subcommands that do exist; notifications can be swiped before the shot |
| Updater E2E: "Install unknown apps" SPA screen has no tappable switch in the dump | SPA settings renders the toggle outside uiautomator semantics | `adb shell appops set com.carcarehelper.app REQUEST_INSTALL_PACKAGES allow` — identical system state to flipping the toggle |
| Testing an UPDATE flow on-device/emulator | debug-signed build breaks signature continuity vs the release APK | build the lower version RELEASE-signed: temp `versionCode/versionName` edit → `BUILDER_ARCH=amd64 docker compose run --rm release` → `git checkout -- app/build.gradle.kts` → `adb install -r -d` (downgrade flag) |
| Part "Remove" seemed to not delete | Remove = ARCHIVE by design («Архив (N)» collapsed section) | expected; delete permanently lives in the archive section |
| `install -r` fails INCOMPATIBLE even after the app was uninstalled (real phones) | a copy lives under ANOTHER user — Android 15 Private Space (user 10) survives main-profile uninstall | `pm list users` → `pm path --user <N> com.carcarehelper.app` → `pm uninstall --user <N> com.carcarehelper.app` → install again |

## Headless option

Default here is a WINDOWED emulator (the owner watches it interactively). For
pure-automation sessions (overnight UI sweeps, screenshot batches) boot headless:
`emulator -avd CarCare_API36 -no-window` (export `ANDROID_SDK_ROOT` like
`scripts/emulator.sh` does) — same AVD and data, driven purely via adb, dumps and
screenshots.

## Demo data seeding

`scripts/demo-seed.sh` (in this skill) recreates the standard demo via real UI
taps: vehicle "Volga Sigma" → record "Oil and filter service" (36 500 km,
13 700 ₽) → record "Scheduled maintenance + brake fluid + bumper" (43 730 km,
80 320 ₽, ProMotors — a fictional workshop) → wear part "Engine oil"
(installed 30 000, interval 7 500 → goes Overdue, exercises Parts + Plan tabs).
Run it only after a fresh install (uninstall or emulator wipe). It is
self-contained (sources the helpers itself — a child process does not inherit
your sourced functions) and verifies each step; if a step fails it prints where
it stopped. Usage: `.zcode/skills/carcare-emulator/scripts/demo-seed.sh`.

## Rebuild ↔ test cycle nuances

- Docker builds serialize on Gradle file locks — parallel agents may write code
  simultaneously, but never run two `scripts/*` pipelines at once expecting
  speed; the second just waits.
- After `scripts/check.sh` the APK in `app/build/outputs/apk/debug/` is fresh
  (build is stage 1 of 5) — no extra `build.sh` needed before installing.
- "Fresh on disk" is not "running on the device": gradle caching once served a
  stale APK and a UI change was "verified" on the emulator that wasn't on it.
  If a change is mysteriously invisible, compare the APK mtime (or
  `adb shell dumpsys package com.carcarehelper.app | grep lastUpdateTime`)
  against your last edit and rebuild — clean if needed — before concluding
  anything about the code.
- Emulator demo data survives `install -r`, app restarts, emulator reboots and
  app reinstalls over the SAME signature. Only uninstall or AVD wipe kills it.
- Tests never touch the emulator (Robolectric is JVM-only). UI changes verified
  by tests first (`scripts/test.sh`), then by eye on the emulator.
