# Privacy & leak hygiene

This repo is public (`github.com/hellofaduck/CarCareHelper`) and belongs to a
**local-only** app: the owner's real car-maintenance history exists as a CSV
export at the repo root (gitignored), and store release work involves
business context that is not public. This guide defines what may live in the
repo, how to check it, and the guardrails that run before every push.

The full audit trail of the 2026-12-15 incident (specifics, commit maps,
backup location) lives **locally** in `docs-private/AUDIT-2026-12-15.md` —
by design, the private details are not in this repo.

## 1. Classification — public vs local-only

| May be public (this repo) | Must stay local (never committed) |
|---|---|
| Source code, tests, anonymized fixtures (`app/src/test/fixtures/`, `app/src/test/resources/import/`) | Real data exports — root-level `*.csv` |
| Engineering docs: `PUBLISHING.md`, `ios-port.md`, `product.md`, this file | Signing material: `release/`, `*.jks`, `keystore.properties` (CI uses GitHub Secrets) |
| Store listing **texts** (`store-listing.md`) — they become public at release anyway | Business/commercial docs (seller identity decisions, account statuses & provisioning, contracts, internal guides of any company): `docs-private/` |
| `website/` — privacy policy & support pages. Apple/Google **require** these as public live URLs; GitHub Pages is an accepted host | Agent working notes: `.zcode/plans/`, `.claude/` |
| Screenshots **with demo data only** (see §2) | GitHub token: `~/.config/carcarehelper/gh.env` |
| | Vendored GPL-licensed skills (license incompatibility) |

Rule of thumb for docs: **engineering contracts are public, business context
is local.** If a document names a seller company, a team identifier tied to
an org, account statuses, internal repo/brief names, or private persons —
it does not belong here. Team IDs and bundle ids needed to *build* are fine
(they ship in every signed build anyway); the *narrative around them* is not.

## 2. Demo-data rules (tests, previews, screenshots, seeds)

- Fictional, neutral names only («Гараж на Садовой», «Сервис А», «ProMotors»).
- Placeholder phone `+7 900 000-00-00`, placeholder addresses («ул. Садовая, 1»).
- No real VINs, license plates, person names, or recognizable business names.
- Eyeball every screenshot before committing — demo entries only.

## 3. Guardrails (installed 2026-12-15)

1. **`scripts/sanitize-check.sh`** — scans the tracked tree (and optionally a
   commit range) for:
   - generic PII patterns (personal-email domains, real-looking RU phone
     numbers; the known placeholders above are allowlisted),
   - repo-specific deny patterns from the **local** denylist
     `docs-private/sanitize-denylist.txt` (format: one extended regex per
     line, `#` comments; example: `scripts/sanitize-denylist.example`). The
     real denylist is deliberately not committed — patterns name the very
     things that must not appear here. The operator name in the privacy
     policy and the store-listing copyright line is public by design and
     carries a documented exception inside the script; the build-time
     signing team id in `ios/project.yml` is likewise public by design,
   - forbidden tracked paths (`docs-private/`, root `*.csv`, `*.jks`,
     `keystore.properties`, `.zcode/plans/`, `.claude/`, `release/`).
2. **`scripts/gh.sh`** (the only sanctioned push path) refuses any command
   that pushes while `sanitize-check.sh` fails, and refuses `--force` pushes
   unless `SANITIZE_ALLOW_FORCE=1` is set (see §5). The in-container git runs
   with hooks disabled (alpine has no bash); the host-side gate in gh.sh is
   authoritative.
3. **`.githooks/pre-push`** — same checks for direct host-side `git push`;
   also detects non-fast-forward pushes and requires `SANITIZE_ALLOW_FORCE=1`.
   Install once per clone: `scripts/hooks-install.sh` (sets
   `core.hooksPath .githooks`).
4. **`scripts/scan.sh`** — gitleaks over the full history (secrets) and
   osv-scanner (deps), unchanged.

## 4. Audit checklist (run before adding docs / publishing releases)

1. `scripts/sanitize-check.sh` — clean?
2. New docs read-through for business context (§1 rule of thumb) — the
   scanner cannot judge narrative.
3. History spot-check: `git log --all --oneline -- '<path>'` for anything
   that should not exist; `git branch -a --contains <suspect-commit>`.
4. gitleaks (`scripts/scan.sh`) for credentials.
5. Screenshots pass (§2).

## 5. Force pushes & history rewrites

History rewrites are **owner-approved only**: confirm with the owner first,
then set `SANITIZE_ALLOW_FORCE=1` for that single command. Before rewriting:
create a bundle backup (`git bundle create <path> --all`), verify afterwards
that tip trees and release-tag trees are byte-identical to the backup, and
expect to force-push the affected tags too.

## 6. If a leak happens

1. **Secrets/credentials → rotate first.** A rotated secret is dead; history
   rewrite is secondary (GitHub guidance).
2. **Non-rotatable data (PII, business context)** → `git filter-repo
   --invert-paths --path <file>`, force-push (owner-approved), then consider
   asking GitHub Support to purge cached views of the old commits — force
   push alone leaves them reachable by SHA. Count affected PRs first.
3. Tell collaborators to re-clone (or `git fetch && git reset --hard`) — a
   merge from a stale clone re-introduces the old history.

## Incident 2026-12-15 (sanitized summary)

An audit found commercial release-planning content in a tracked document and
an internal TODO comment on the deployed privacy page. The document moved to
the local `docs-private/`, references were scrubbed, and the history was
rewritten with `git filter-repo` (release tags re-created with byte-identical
trees; releases and APKs unaffected; a local bundle backup was kept). No
credentials were involved — gitleaks stayed clean throughout. The guardrails
in §3 were installed as a direct result.
