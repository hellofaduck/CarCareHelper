#!/usr/bin/env bash
# One-time per clone: activate the repo's git hooks (.githooks/ — currently
# the pre-push privacy gate) by pointing core.hooksPath at them. Idempotent.
# Without this, direct host-side `git push` skips the sanitize gate
# (docs/PRIVACY-HYGIENE.md §3). Note: the config is repo-wide, so it covers
# every worktree of this clone at once.
set -euo pipefail
cd "$(dirname "$0")/.."

git config core.hooksPath .githooks

echo "hooks: core.hooksPath = .githooks — pre-push sanitize gate active"
echo "       sanity check: scripts/sanitize-check.sh (exit 0 = ready to push)"
