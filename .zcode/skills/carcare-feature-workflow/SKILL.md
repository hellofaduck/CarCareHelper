---
name: carcare-feature-workflow
description: >
  The standard loop for implementing any feature or bugfix in CarCareHelper —
  plan, todos, implement with conventions and tests, verify the full Docker
  pipeline, conventional commit. Use whenever the user asks to add, change, fix
  or implement anything in the app, or says things like "let's start v1".
---

# Feature workflow

The loop for every change, small or large. It keeps quality gates automatic and
history clean (this repo is destined to be public).

## 1. Scope check

Read `docs/product.md`. If the request is in scope → proceed. If it's new scope
(especially anything network/permission-shaped — see the vendored
`android-permissions-security` skill) → confirm with the user first, then record
the decision in `docs/product.md` in the same change.

## 2. Plan

- Sketch the data path: entity → repository → state holder → screen.
- Write session todos (high-priority items only; mark them as you go).
- For multi-screen work, read the vendored `navigation-3` skill before choosing
  navigation patterns.

## 3. Implement — through `flash-developer` subagents

The main model orchestrates; `flash-developer` subagents (GLM-5.3-Flash,
user-level ZCode agent from Settings → Subagents) write the code — in any
language the repo uses (Kotlin, Swift, scripts). This is the
default for ANY feature or bugfix; the main model codes directly only for very
complex, cross-cutting tasks where slicing into subagent briefs costs more
than it returns. If the agent type is missing, ask the owner to create it
before starting.

Orchestration pattern (validated on the 12-parallel-task batch, 2026-12-02):

- **One task = one worktree**: `git worktree add -b task/<name>
  ../CarCareHelper-wt/<name> HEAD`. Agents NEVER edit the main tree, adb, the
  emulator or the phone, and never run `scripts/check.sh` (that's the
  orchestrator's job on the merged tree).
- **Self-contained prompts**: each brief carries rules 1–5 of AGENTS.md, the
  relevant skills to read, the worktree path, the exact task spec, and the
  build-lock snippet. Preassign shared resources UP FRONT: Room migration
  numbers, which `strings_*.xml` each agent may touch (or new files), schema
  json commit rights — otherwise branches collide at merge.
- **Serialized builds** — every agent wraps Docker commands in the mkdir-lock:

  ```bash
  cd <worktree> && until mkdir /tmp/cch-build-lock 2>/dev/null; do sleep 20; done && \
      trap 'rmdir /tmp/cch-build-lock' EXIT && scripts/build.sh
  ```

- **Agent briefs include** the Robolectric looper-pumping wait pattern
  (`waitUntil { shadowOf(Looper.getMainLooper()).idle(); … }`) and
  "compute epoch-day constants from real dates" — Flash follows both when
  told explicitly.
- **Integration stays with the orchestrator**: merge order with conflicts
  resolved semantically (keep BOTH branches' behavior), migration renumbering
  to the final chain, schema json regeneration, cross-branch constructor and
  detekt-budget fallout (callback bundles), then one central `scripts/check.sh`
  before the commit. Slice-green is not merged-green.

Within an agent's brief, the conventions still hold — `carcare-conventions`
and `carcare-ui-design`:

- Pure logic into `core/`, tested with plain JUnit.
- UI strings: EN + RU in the same edit.
- Data: Room entities/DAOs (KSP is wired), repositories exposed as `Flow`.
- Tests required (see conventions table; consult `testing-setup` skill for new
  test types).

## 4. Verify — the pipeline is the truth

```bash
scripts/check.sh
```

Build → test → lint → secret scan → dependency scan, all in Docker. "It worked
in Android Studio" doesn't count, and neither does a plausible reading of the
diff — never report a build or test outcome you didn't run. Iterate with the
smallest target that answers the question (one test class via
`scripts/shell.sh`), but only check.sh green closes the loop. If a
detekt/ktlint finding is a false positive, prefer a narrowly-scoped config
change with a comment over `@Suppress`.

Verification counts only against the final state of the code. Parallel agents
verify their own slices, but after merging the orchestrator re-runs check.sh
on the combined tree — slice-green is not merged-green, and tests written
against an intermediate design may no longer match the code.

The pipeline is truth for code, not for behavior. Proceed autonomously while
the change stays bounded and check.sh can judge it; slow down — verify on the
emulator with demo/real data, and confirm with the user — when correctness
depends on user data or device behavior: CSV import, Room schema changes,
permission additions, anything near the user's real export. A green test
suite is not evidence that data survived a migration.

## 5. Commit

Two guardrails before committing:

- **Fix what the stack trace points at.** Parse the real error output and change
  the code it implicates; never shotgun neighboring files on a hypothesis. When
  the trace smells like data rather than code (glued values, wrong ids), verify
  the persisted data first — see `carcare-emulator` (run-as DB query).
- **Dependency and build-file changes are a slow-down zone**: catalog bumps, new
  artifacts, manifest/permission edits get a second pair of eyes (orchestrator
  or owner) even when the build is green; run `scripts/scan.sh` and name the
  change in the commit body.

Conventional Commits, one logical change per commit:

```
feat(reminders): mileage-based reminder scheduling
fix(import): multiline quoted CSV fields
chore(deps): bump room 2.8.5 -> 2.8.6
docs(product): move fuel log to v1
```

Scope from: app areas (vehicles, service-log, reminders, plan, parts, expenses,
import, ui, core) or infra (ci, deps, docker, skills).

## 6. Close the loop

- Update `docs/product.md` checkboxes/scope if anything shifted.
- If a new pattern emerged that future features will repeat, fold it into
  `carcare-conventions` (one line, not an essay).
