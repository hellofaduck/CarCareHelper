# Product scope — MVP

Decisions captured 2026-11-06, confirmed & extended 2026-11-20. The strategic goal:
a simple Android app for car maintenance tracking, repair planning and scheduled
reminders. One build, fully local-only: no cloud, no subscriptions, no accounts,
no analytics, no telemetry — car data never leaves the device in any state. The
single sanctioned network touchpoint is the opt-in self-updater talking to
`api.github.com` (§10b): disabled by default, with `INTERNET` +
`REQUEST_INSTALL_PACKAGES` declared solely for it.

## 1. Vehicles

- Profile per car: make, model (both required), optional name, year, VIN, СТС number,
  photo of СТС (two sides). The car is shown under its name when it has one,
  otherwise as "make model". Multi-vehicle supported.
- Attachments (photo/PDF) stored in app-private storage — no storage permissions.
- Two vehicle dialogs: the **card** (pencil — form + СТС documents) and
  **statistics** (bar-chart button — oil checks, statistics, danger zone).
- **Deleting a car** (a danger action at the bottom of its statistics screen, behind a
  confirm that names the car and its record count) removes the car for good:
  every record, consumable, tire set with its history, policy, plan and
  odometer entry cascades away, and the attachment FILES go together with
  their rows. The selection falls back to the first car left. Notification
  stores keep their keys — row ids are never reused — so stale entries stay
  inert.

## 2. Odometer (core entity)

- **History of entries** (date + km), not just a current value.
- Average km/day per vehicle → wear forecasts as dates ("~4 days at your pace").
- Validation: new value below the last one → warning (typo), not a blocker.
- **Update reminder**: periodic push with snooze actions (1 day / 1 week / 1 month).

## 3. Timeline (main screen)

- Single top-down feed of operations. Categories from the real export:
  ТО / Ремонт / Тюнинг / Шиномонтаж / Запчасть / Другое.
- Odometer readings with no operation of their day appear in the feed as
  their own quiet rows («Обновление пробега»); the option «Показывать
  изменения пробега в таймлайне» (Settings, on by default) hides them.
- Each operation: date, odometer, category, title, works & parts breakdown
  (multiline), parts cost / labor cost / total, place, free comment.
- Optional "works and parts" table in the record form: the form always opens
  with the common fields only (the two aggregate cost fields among them); the
  table sits behind a button. Revealed, it shows works and parts as two
  parallel sections, each with its own rows and its own running sum — the
  parts/labor aggregates are those sums, and the total keeps its automatic
  parts + labor derivation. The multiline details field always stays as the
  free-form notes blob. Records that already have rows keep them hidden but
  intact across a save; revealing shows the stored rows, while removing the
  table (after a confirm) drops them and flows their sums back into the manual
  aggregate fields. The legacy import structures the `Работы:`/`Детали:`
  details sections into these rows automatically.
- Parts installed by an operation link to it.

## 4. Parts (расходники)

- Installed parts tracked against replacement intervals: **km and/or months/years**
  — whichever comes first (see `core/wear/Wear.kt`).
- Wear %, remaining km/date, forecast date from average daily mileage.
- **Repeat rules**: replacing a part with an interval auto-plans the next
  replacement.
- An installed part is **editable in every field** (name, tag, intervals,
  install date/odometer, notes). Two actions take it off the car, each asking
  for the removal date and odometer:
  - **«Заменить»** — the part goes to the archive and an identical new part
    (same name, tag and service life) is installed in its place at the
    removal point;
  - **«Снять»** — the part goes to the archive for good, and a prefilled
    same-type replacement form follows (it can be skipped).
- Parts that came off live in a **collapsed «Архив (N)»** section, opened on
  request. Each archived part keeps its install → removal dates and
  odometers and the kilometers it ran; it can be edited or deleted there.

## 5. Tires (separate tracking)

- Tire sets: brand/model, size, season (summer/winter/all-season), status
  **installed / awaiting / retired**.
- Set mileage accrues **only while installed**. Every install and removal of
  a set is a point of its history (schema v4), and the mileage shown is the
  **sum of all its seasons**, not only of the latest one — a set swapped every
  season keeps what it ran in earlier years. Installing a new set auto-moves
  the old one to "awaiting" (no mileage burn). Tire swap is a шиномонтаж
  operation in the timeline.
- The MyCar import brings the complete install/remove history of every set;
  the backup zip carries it as `tire-set-events.csv`.

## 6. Reminders & notifications

- Wear thresholds **80% / 95% / overdue (100%)** per part; insurance
  **30 / 14 / 3 days** before expiry; planned ТО dates.
- Optional **«Проверить уровень масла»** reminder per car (off / 7 / 14 / 30 /
  60 days, configured in the car's profile): each recorded check (date,
  optional odometer, level 0–100% picked in 20% steps) restarts the countdown
  and feeds a simple consumption hint between consecutive checks («−15%
  (150 мл) за 42 дня / 3 100 км» — the full 0–100% scale is taken as 1000 ml)
  plus the interval's burn rate «48 мл / 1000 км» compared with the previous
  interval's rate to track the trend. The rate is always computed exactly
  but only shown once the interval spans 1000+ km — top-ups, standing
  intervals and short hops carry no rate line. A mistyped check is deletable from its history row (confirmed;
  deleting the last one rewinds the reminder countdown). A check recorded
  with a reading ABOVE the car's current one also updates the odometer log
  in the background, and the timeline shows it as ONE combined row
  («Проверка уровня масла · 40% · −20% · 43 980 км» — level, delta vs the
  previous check, new reading).
  Without a recorded check there is no reminder — the cadence starts only
  from the first check; escalation is APPROACHING at 80% of the interval,
  OVERDUE past it.
- Push actions: **«В календарь» / «Отложить» / «Скрыть»**.

- Every reminder card on the Plan tab carries the same actions:
  **«Отложить…»** (silent until a chosen date, picked in a calendar),
  **«Убрать»** (silent until the part is installed anew or the policy is
  renewed), and tapping the card opens the part / policy / plan for editing.
  Silenced reminders sit behind a collapsed «Скрытые напоминания (N)» header
  with a «Вернуть» action; a decision made on the tab silences the
  notification shade as well, and an already-posted notification is cleared.
- One status chip design for everything on the tab: wear buckets (soon /
  critical / overdue) and insurance expiry share the same chip, and both an
  expired policy and an overdue part read **«Просрочено»**. A plan carries
  the chip once its due date is within 14 days or passed, or its due
  odometer is reached; tapping a plan (or its edit icon) opens the plan form
  on that row.
- Every notification names the car it belongs to; reminders are checked for every car in the garage.
- On Android 13+ the notification permission is requested in context: a card at the top of the Plan tab (system dialog first, a rationale before asking again, a link to the app settings once declined).

## 7. Calendar integration (local-only compliant)

- Via Android **Calendar Provider** (`CalendarContract`) only: the app writes to
  the device calendar store; sync to Google Calendar is done by the system
  calendar app, not by us. Runtime permissions `READ/WRITE_CALENDAR`, requested
  in context with justification (see `android-permissions-security` skill).
- Events are created **only by explicit user action** (button in the push;
  confirmation dialog for planned ТО). No automatic calendar writes.

## 8. Insurance

- Types: ОСАГО, КАСКО, custom. Fields: insurer, policy number, validity period,
  cost (optional), photo/PDF of the policy.
- Expiry notifications per §6 thresholds.

## 9. Maintenance planning (ТО)

- **Service presets**: name, contact/address, typical work list (catalog grows
  from timeline "place" entries).
- Plan ТО: pick preset + date → user confirms → calendar event created.
- Consumable repeat rules (§4) feed the plan automatically.

## 10. Import / export

- **Import**: the owner's legacy export format (semicolon CSV, BOM, multiline
  quoted fields; sections `Сервис` / `Другие расходы` / `Детали`). An
  **anonymized fixture** for tests — the real file never enters git.
- **Export**: per-entity CSV files + **full zip backup** (database + all
  attachments) via the system file picker (SAF). No storage permissions.

## 10a. Automatic backup to Google Drive (local-only compliant)

- The user picks a folder in their Google Drive once via the system tree picker
  (`ACTION_OPEN_DOCUMENT_TREE`); the app gets a persisted URI grant and writes
  through the **Storage Access Framework documents provider**. Cloud sync is done
  by the Drive app itself — our code never opens network connections here (the
  declared `INTERNET` permission exists solely for the opt-in updater, §10b;
  same hand-off-to-a-system-app pattern as the Calendar Provider, §7).
- Backup = the same zip format as §10 export (DB + attachments + CSVs + manifest),
  named `CarCareHelper-backup-<yyyy-MM-dd>.zip`.
- **Rotation = auto-overwrite**: write over a same-named existing document (by its
  document URI — plain SAF create would suffix "(1)"), then delete other
  `CarCareHelper-backup-*.zip` files in the folder. Exactly one backup stays.
- Trigger: automatic check on app start, at most once per 24 h (data only changes
  through the app, so background scheduling adds nothing); plus a manual
  "back up now" action and status display (folder, last backup time) in the
  Settings tab.
- **Restore (phone change)**: "Restore from backup" in the Settings tab picks a
  zip through the system file picker, validates it read-only (manifest names
  this app, `database/carcare.db` present, no path-traversal entry names) and
  stages the db + attachments into a cache directory — nothing live is touched
  yet. Only an explicit "Replace" tap on an error-colored button in the
  confirmation dialog (backup date + vehicle count shown) performs the swap:
  the live database is WAL-checkpointed and closed, staged attachments are
  copied back over the current ones, and the staged db replaces the live file
  atomically (stale `-wal`/`-shm` removed). Semantics are **replace-all** —
  merging would duplicate rows on a new phone. The app then kills its own
  process; Room reopens lazily on the next launch. The backup zip is picked by
  the user from their own storage (same trust level as the legacy CSV import);
  the only hardening is traversal rejection so a corrupted zip cannot write
  outside the staging directory. Restoring never changes the backup settings,
  so the next start's auto-backup simply captures the restored data.

## 10b. Application updates from GitHub Releases (opt-in)

- Single build — no product flavors. Auto-update ships **disabled by
  default**, so the default state is 100% local-only: until the user opts in,
  nothing ever leaves the device. Because the updater lives in the same APK,
  the build declares `INTERNET` + `REQUEST_INSTALL_PACKAGES`, both justified
  in the main manifest: only `api.github.com` is contacted, only for this
  app's own updates, installation always goes through the system installer
  with user confirmation. No analytics, no telemetry — car data never leaves
  the device in any state.
- The self-updater talks to exactly one endpoint family:
  `api.github.com/repos/<slug>/releases/latest` for the release check and the
  release asset download for the APK. No other endpoints.
- Check surfaces: a Settings toggle «Автоматическое обновление с GitHub» (its
  supporting text states the once-a-day frequency) enables a silent
  app-start check throttled to at most once per 24 h, plus a manual
  «Проверить обновления» action in Settings that is always available.
- Update detection = `versionCode` comparison taken from the release APK's
  file name (`CarCareHelper-<versionName>-<versionCode>.apk`) — knowing that a
  newer release exists costs no APK download.
- Download integrity: the release body MUST contain a `sha256: <64 lowercase
  hex>` line; the updater hashes the downloaded APK and refuses to install on
  any mismatch.
- Installation always goes through the system installer, which enforces
  signature continuity: updates install only over an APK signed with the same
  key, so the release keystore must exist before the first public release.
- The repository slug is a placeholder `OWNER/REPO-PLACEHOLDER` in the main
  source set until publish (single `REPO_SLUG` constant in
  `app/src/main/java/com/carcarehelper/app/update/UpdateConfig.kt`);
  release conventions and the publish-time checklist live in
  docs/PUBLISHING.md → Auto-update.

## 11. Statistics (small bonus)

- Cost totals by year / category / service place; kilometres driven per year
  (from consecutive odometer readings, attributed to the later reading's year)
  shown beside the year's spend.

## UI

Material 3, no excess. The app is multi-vehicle: a shared top bar carries the
vehicle switcher — a dropdown with the whole garage (+ "+ Add vehicle", a
checkmark on the selected car), a pencil that opens the selected car's
profile dialog (full-screen: name/make/model/year/VIN/СТС form + СТС
documents) and a bar-chart button that opens the statistics dialog (oil
level checks, spend/mileage statistics, the danger zone). Every tab is scoped to the selected car; switching
the car in the dropdown re-targets all of them at once. Bottom navigation with
4 tabs: **Таймлайн** (feed + odometer) / **Расходники** (parts + tires + wear) /
**План** (reminders, ТО planning, insurance) / **Настройки** (app-scoped only:
appearance/theme, Drive backup, data import).

## Explicitly out of scope (MVP and likely beyond)

- Fuel/refueling tracking — not required by owner.
- Cloud sync, accounts, analytics, telemetry. The only network code in the app
  is the opt-in self-updater (§10b), disabled by default.
