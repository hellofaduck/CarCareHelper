---
name: todo-to-issue
description: Owner's «создай туду» / «добавь в туду» ALWAYS means create a GitHub issue via scripts/gh.sh — never a TODO.md entry. Use for every owner request to record a todo, bug or task.
---

# todo-to-issue — «создай туду» = GitHub issue

The owner's «создай туду», «добавь в туду», «запиши в туду» (or English
equivalents) are an order to **create a GitHub issue**, not to edit TODO.md.
TODO.md holds only planned non-bug work by an explicit owner order
(AGENTS.md rule 7). This skill is the whole workflow — no commit is produced.

## Steps

1. **Classify**: bug (works incorrectly) or feature/enhancement. Match the
   corresponding template structure from
   `.github/ISSUE_TEMPLATE/bug_report.yml` / `feature_request.yml`.
2. **Prerequisite**: the token file `~/.config/carcarehelper/gh.env` must
   contain `GH_TOKEN=<PAT>` (chmod 600). If it is missing, print the one-time
   setup commands (see `scripts/gh.sh` header) and stop — do not improvise
   other auth routes.
3. **Draft the body, bilingual EN/RU** (repo convention; both templates are
   bilingual). Bug: what happened (steps, expected vs actual), app version,
   app language, environment when known (feature: problem, desired solution,
   considerations). Version lives in `app/build.gradle.kts`
   (`versionName`/`versionCode`).
4. **Save the body inside the repo**: `build/<kebab-slug>.md`. `build/` is
   gitignored AND mounted into the gh container — the host `/tmp` is NOT
   visible there (known trap).
5. **Create the issue** (from the repo root):
   ```bash
   ./scripts/gh.sh issue create -R hellofaduck/CarCareHelper \
     -t "<English title>" -F build/<kebab-slug>.md -l bug   # or: -l enhancement
   ```
6. **Clean up** `build/<kebab-slug>.md` and report the issue URL to the owner.

## Notes

- Labels `bug` and `enhancement` exist in the repo by default; if a label is
  rejected, retry without `-l` rather than creating labels unasked.
- An empty `gh issue list` output simply means zero open issues — not an error.
- Never touch TODO.md for these requests; never commit anything for this flow.
- Issue-only operation: no branches, no pushes beyond what `issue create` does.
