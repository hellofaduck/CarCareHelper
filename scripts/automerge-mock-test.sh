#!/usr/bin/env bash
# Offline mock suite for scripts/automerge-dependabot.sh — fake gh + fake git
# on PATH, no network, no Docker; whole scenarios run in seconds because the
# suite drives the script with POLL_SLEEP_SEC=1 and zero/one-minute caps.
#
# Fidelity model:
#   - The fake gh prints pre-filtered `pr list` output (the real --jq author
#     filter is bypassed) but evaluates the script's REAL `gh pr checks --jq`
#     verdict program with the host jq against state-driven rollups — the
#     verdict jq logic itself is under test. gh's own exit codes are mimicked
#     (0 green / 4 pending / 8 red).
#   - The fake git implements `remote get-url origin`, a STATEFUL
#     `ls-remote` (its tip flips only after the fake `pr comment` serves a
#     rebase, optionally after a countdown of polls) and `fetch origin main`.
#   - Every gh/git call is logged with its exact argv to calls.log; the
#     assertions below check those argv chains directly, and every scenario
#     asserts that neither `pr update-branch` nor `workflow run` is ever
#     called.
#   - Scenario state is files under a temp state dir: rollup (rollup.json
#     state name), merge_rejects_left, comment_fails, never_rebase,
#     flip_delay, view_lag_calls, rollup_after_rerun / rollup_after_rebase.
set -u
LC_ALL=C

HERE="$(cd "$(dirname "$0")" && pwd)"
TARGET="$HERE/automerge-dependabot.sh"
JQ_BIN="$(command -v jq 2>/dev/null)" || {
    echo "mock suite needs a jq binary on the host (it evaluates the script's --jq programs)" >&2
    exit 1
}

WORK="$(mktemp -d "${TMPDIR:-/tmp}/automerge-mock.XXXXXX")"
FAKES="$WORK/fakes"
STATE="$WORK/state"
OUT="$WORK/out.txt"
ERR="$WORK/err.txt"
mkdir -p "$FAKES" "$STATE"
trap 'rm -rf "$WORK"' EXIT

PASS=0
FAIL=0
rc_target=0
MOCK_GRACE=1
MOCK_REBASE_WAIT=1

# Deterministic 40-char fake object ids: OLD_SHA = the pre-rebase tip,
# NEW_SHA = the tip dependabot's rebase produces, LAG_SHA = a stale PR view.
sha40() {
    local c="$1" out="" i
    for i in 1 2 3 4 5 6 7 8; do out="$out$c$c$c$c$c"; done
    printf '%s' "$out"
}
OLD_SHA="$(sha40 1)"
NEW_SHA="$(sha40 2)"
LAG_SHA="$(sha40 9)"

cat > "$FAKES/gh" <<'EOF'
#!/bin/bash
# fake gh — state-driven stand-in; state files under $MOCK_STATE, see the
# mock suite header for the catalogue.
STATE="${MOCK_STATE:?}"
JQ="${MOCK_JQ:?}"
LOG="$STATE/calls.log"
line="gh"
for a in "$@"; do line="$line $a"; done
printf '%s\n' "$line" >> "$LOG"

rd() {
    if [ -f "$STATE/$1" ]; then cat "$STATE/$1"; else printf '%s' "$2"; fi
}

cmd="$1"
shift
case "$cmd" in
api) exit 0 ;; # preflight rate_limit
run) # gh run rerun --failed <id>
    [ "$1" = "rerun" ] || exit 64
    after="$(rd rollup_after_rerun '')"
    [ -n "$after" ] && printf '%s' "$after" > "$STATE/rollup"
    exit 0
    ;;
pr)
    sub="$1"
    shift
    case "$sub" in
    list) cat "$STATE/pr_list.txt"; exit 0 ;;
    view) # gh pr view <num> --json headRefOid --jq .headRefOid
        n="$(rd view_calls 0)"
        n=$((n + 1)) # bash 3.2: no quoted substitution inside arithmetic
        printf '%s' "$n" > "$STATE/view_calls"
        lag="$(rd view_lag_calls 0)"
        if [ "$n" -le "$lag" ]; then
            cat "$STATE/view_head_lag"
        else
            cat "$STATE/view_head_now"
        fi
        exit 0
        ;;
    checks) # gh pr checks <num> --json bucket,name,link --jq <prog>
        prog=''
        prev=''
        for a in "$@"; do
            [ "$prev" = "--jq" ] && prog="$a"
            prev="$a"
        done
        rollup="$(rd rollup empty)"
        case "$rollup" in
        green)
            json='[{"name":"pipeline","bucket":"pass","link":"https://github.com/acme/CarCareHelper/actions/runs/100"},{"name":"summary","bucket":"pass","link":"https://github.com/acme/CarCareHelper/checks/1"}]'
            ;;
        red)
            json='[{"name":"pipeline","bucket":"fail","link":"https://github.com/acme/CarCareHelper/actions/runs/123/job/1"},{"name":"summary","bucket":"pass","link":"https://github.com/acme/CarCareHelper/checks/1"}]'
            ;;
        reqwait)
            json='[{"name":"pipeline","bucket":"pending","link":"https://github.com/acme/CarCareHelper/actions/runs/140"}]'
            ;;
        empty) json='[]' ;;
        *)
            printf 'fake gh: unknown rollup state %s\n' "$rollup" >&2
            exit 64
            ;;
        esac
        verdict="$(printf '%s' "$json" | "$JQ" -r "$prog")"
        printf '%s\n' "$verdict"
        case "$verdict" in
        GREEN) exit 0 ;;
        RED:*) exit 8 ;;
        *) exit 4 ;; # gh pr checks exits non-zero for pending / no checks
        esac
        ;;
    comment) # gh pr comment <num> --body "@dependabot rebase"
        if [ -f "$STATE/comment_fails" ]; then
            printf 'fake gh: comment rejected (as configured)\n' >&2
            exit 1
        fi
        if [ ! -f "$STATE/never_rebase" ]; then
            cp "$STATE/tip" "$STATE/tip_old"
            printf '%s' "$(cat "$STATE/tip_new")" > "$STATE/tip"
            printf '%s' "$(rd flip_delay 0)" > "$STATE/flip_left"
            after="$(rd rollup_after_rebase '')"
            [ -n "$after" ] && printf '%s' "$after" > "$STATE/rollup"
        fi
        exit 0
        ;;
    merge) # gh pr merge <num> --squash --delete-branch
        left="$(rd merge_rejects_left 0)"
        if [ "$left" -gt 0 ]; then
            printf '%s' "$((left - 1))" > "$STATE/merge_rejects_left"
            printf '%s\n' "$(rd merge_reject_msg 'GraphQL: Pull Request is not mergeable: the base branch policy prohibits the merge (Required status check "pipeline" is expected.)')" >&2
            exit 1
        fi
        printf 'merged' > "$STATE/merged_marker"
        exit 0
        ;;
    update-branch)
        printf 'fake gh: pr update-branch MUST NOT be called\n' >&2
        exit 64
        ;;
    workflow)
        printf 'fake gh: workflow run MUST NOT be called\n' >&2
        exit 64
        ;;
    esac
    exit 64
    ;;
*) exit 64 ;;
esac
EOF

cat > "$FAKES/git" <<'EOF'
#!/bin/bash
# fake git — remote get-url, stateful ls-remote (tip flips only after the
# fake pr comment served a rebase, honoring a flip_left countdown), fetch.
STATE="${MOCK_STATE:?}"
LOG="$STATE/calls.log"
line="git"
for a in "$@"; do line="$line $a"; done
printf '%s\n' "$line" >> "$LOG"

cmd="$1"
shift
case "$cmd" in
remote) # git remote get-url origin
    [ "$1" = "get-url" ] || exit 64
    printf 'https://github.com/acme/CarCareHelper.git\n'
    ;;
ls-remote) # git ls-remote origin refs/heads/<branch>
    ref="$2"
    if [ -f "$STATE/flip_left" ]; then
        flip="$(cat "$STATE/flip_left")"
    else
        flip=0
    fi
    if [ "$flip" -gt 0 ]; then
        printf '%s' "$((flip - 1))" > "$STATE/flip_left"
        sha="$(cat "$STATE/tip_old")" # countdown not elapsed: old tip still
    else
        sha="$(cat "$STATE/tip")"
    fi
    printf '%s\t%s\n' "$sha" "$ref"
    ;;
fetch) exit 0 ;;
*)
    printf 'fake git: unhandled call: %s\n' "$cmd $*" >&2
    exit 64
    ;;
esac
EOF
chmod +x "$FAKES/gh" "$FAKES/git"

begin() { # fresh state per scenario
    rm -rf "$STATE"
    mkdir -p "$STATE"
    : > "$STATE/calls.log"
    : > "$OUT"
    : > "$ERR"
    rc_target=0
    MOCK_GRACE=1
    MOCK_REBASE_WAIT=1
}

pr_line() { # the one SAFE PR every scenario uses (#42)
    printf '42\tbuild(deps): Bump com.example:foo from 1.0.0 to 1.0.1\tdependabot/gradle/foo-1.0.1\n' > "$STATE/pr_list.txt"
}

converged_head() {
    printf '%s' "$OLD_SHA" > "$STATE/view_head_now"
}

run_target() {
    (
        export PATH="$FAKES:$PATH"
        export MOCK_STATE="$STATE"
        export MOCK_JQ="$JQ_BIN"
        export GH_TOKEN=mock-token
        export TIME_BUDGET_MIN=10
        export PER_PR_WAIT_MIN=1
        export REQUIRED_GRACE_MIN="$MOCK_GRACE"
        export REBASE_WAIT_MIN="$MOCK_REBASE_WAIT"
        export POLL_SLEEP_SEC=1
        "$TARGET"
    ) >"$OUT" 2>"$ERR"
    rc_target=$?
}

show_transcript() {
    echo "--- target stdout:"
    sed 's/^/  | /' "$OUT"
    echo "--- target stderr:"
    sed 's/^/  | /' "$ERR"
    echo "--- argv chain:"
    sed 's/^/  | /' "$STATE/calls.log"
}

ok_if() { # $1 description, $2 actual, $3 expected
    if [ "$2" = "$3" ]; then
        printf 'ok    %s\n' "$1"
        PASS=$((PASS + 1))
    else
        printf 'FAIL  %s (expected [%s], got [%s])\n' "$1" "$3" "$2"
        FAIL=$((FAIL + 1))
    fi
}

ok_grep() { # $1 description, $2 fixed string, $3 file (default stdout)
    local f="${3:-$OUT}"
    if grep -qF -- "$2" "$f"; then
        printf 'ok    %s\n' "$1"
        PASS=$((PASS + 1))
    else
        printf 'FAIL  %s (pattern not found: %s)\n' "$1" "$2"
        FAIL=$((FAIL + 1))
    fi
}

ok_nogrep() { # $1 description, $2 fixed string, $3 file (default stdout)
    local f="${3:-$OUT}"
    if grep -qF -- "$2" "$f"; then
        printf 'FAIL  %s (unexpected pattern found: %s)\n' "$1" "$2"
        FAIL=$((FAIL + 1))
    else
        printf 'ok    %s\n' "$1"
        PASS=$((PASS + 1))
    fi
}

count_in_log() {
    grep -cF -- "$1" "$STATE/calls.log" 2>/dev/null || true
}

assert_common() { # invariants that hold in EVERY scenario
    ok_nogrep "no pr update-branch anywhere" "update-branch" "$STATE/calls.log"
    ok_nogrep "no workflow run anywhere" "workflow run" "$STATE/calls.log"
}

scenario() {
    printf '\n=== %s ===\n' "$1"
}

# (a) fresh PR, genuine green rollup, converged head -> direct merge
scenario "a: fresh green converged PR merges directly — no comment, no flip"
begin
pr_line
printf '%s' "$OLD_SHA" > "$STATE/tip"
printf 'green' > "$STATE/rollup"
converged_head
printf '0' > "$STATE/merge_rejects_left"
run_target
show_transcript
ok_if "exit 0" "$rc_target" "0"
ok_grep "AUTOMERGED #42" "AUTOMERGED: #42 com.example:foo 1.0.0 -> 1.0.1"
ok_if "tip never flipped" "$(cat "$STATE/tip")" "$OLD_SHA"
ok_if "merge attempted exactly once" "$(count_in_log 'pr merge 42 --squash --delete-branch')" "1"
ok_nogrep "no comment posted" "pr comment" "$STATE/calls.log"
assert_common

# (b) green rollup but headRefOid != tip -> converge-then-merge
scenario "b: green rollup, lagging headRefOid — converge retries, then merge"
begin
pr_line
printf '%s' "$OLD_SHA" > "$STATE/tip"
printf 'green' > "$STATE/rollup"
converged_head
printf '%s' "$LAG_SHA" > "$STATE/view_head_lag"
printf '2' > "$STATE/view_lag_calls" # first 2 view calls show the stale head
printf '0' > "$STATE/merge_rejects_left"
run_target
show_transcript
ok_if "exit 0" "$rc_target" "0"
ok_grep "AUTOMERGED #42" "AUTOMERGED: #42 com.example:foo 1.0.0 -> 1.0.1"
ok_if "pr view retried past the lag (3 calls)" "$(cat "$STATE/view_calls")" "3"
ok_if "merge attempted exactly once" "$(count_in_log 'pr merge 42')" "1"
ok_nogrep "no comment posted" "pr comment" "$STATE/calls.log"
assert_common

# (c) THE live regression: base-policy rejection -> @dependabot rebase ->
#     tip flips -> green rollup -> merge
scenario "c: policy rejection -> @dependabot rebase -> tip flips -> green -> merge"
begin
pr_line
printf '%s' "$OLD_SHA" > "$STATE/tip"
printf '%s' "$NEW_SHA" > "$STATE/tip_new"
printf '2' > "$STATE/flip_delay" # ls-remote keeps reporting the old tip twice
printf 'green' > "$STATE/rollup"
printf 'green' > "$STATE/rollup_after_rebase"
converged_head
printf '1' > "$STATE/merge_rejects_left"
run_target
show_transcript
ok_if "exit 0" "$rc_target" "0"
ok_grep "AUTOMERGED #42" "AUTOMERGED: #42 com.example:foo 1.0.0 -> 1.0.1"
ok_grep "rebase comment argv" "gh pr comment 42 --body @dependabot rebase" "$STATE/calls.log"
ok_if "comment posted exactly once" "$(count_in_log 'pr comment 42')" "1"
ok_if "merge attempted twice (reject, then success)" "$(count_in_log 'pr merge 42')" "2"
ok_if "tip flipped to dependabot's push" "$(cat "$STATE/tip")" "$NEW_SHA"
assert_common

# (d) comment call fails -> SKIPPED-COMMENT
scenario "d: comment call fails -> SKIPPED-COMMENT"
begin
pr_line
printf '%s' "$OLD_SHA" > "$STATE/tip"
printf 'green' > "$STATE/rollup"
converged_head
printf '1' > "$STATE/merge_rejects_left"
: > "$STATE/comment_fails"
run_target
show_transcript
ok_if "exit 0" "$rc_target" "0"
ok_grep "SKIPPED-COMMENT verdict" "SKIPPED-COMMENT: #42 com.example:foo 1.0.0 -> 1.0.1"
ok_nogrep "no AUTOMERGED" "AUTOMERGED"
ok_if "merge attempted once (before the failed recovery)" "$(count_in_log 'pr merge 42')" "1"
ok_if "tip unchanged" "$(cat "$STATE/tip")" "$OLD_SHA"
assert_common

# (e) comment accepted but head never flips -> SKIPPED-NOREBASE
scenario "e: comment accepted, tip never moves -> SKIPPED-NOREBASE"
begin
pr_line
printf '%s' "$OLD_SHA" > "$STATE/tip"
printf '%s' "$NEW_SHA" > "$STATE/tip_new"
printf 'green' > "$STATE/rollup"
converged_head
printf '1' > "$STATE/merge_rejects_left"
: > "$STATE/never_rebase"
MOCK_REBASE_WAIT=0 # decide immediately (still one poll, which sees no flip)
run_target
show_transcript
ok_if "exit 0" "$rc_target" "0"
ok_grep "SKIPPED-NOREBASE verdict" "SKIPPED-NOREBASE: #42 com.example:foo 1.0.0 -> 1.0.1"
ok_grep "comment was posted" "gh pr comment 42 --body @dependabot rebase" "$STATE/calls.log"
ok_if "tip unchanged" "$(cat "$STATE/tip")" "$OLD_SHA"
ok_if "no post-recovery merge" "$(count_in_log 'pr merge 42')" "1"
assert_common

# (f) empty rollup past grace (orphan head) -> recovery via comment -> merge
scenario "f: empty rollup past grace -> @dependabot rebase -> genuine CI -> merge"
begin
pr_line
printf '%s' "$OLD_SHA" > "$STATE/tip"
printf '%s' "$NEW_SHA" > "$STATE/tip_new"
printf 'empty' > "$STATE/rollup"
printf 'green' > "$STATE/rollup_after_rebase"
converged_head
printf '0' > "$STATE/merge_rejects_left"
MOCK_GRACE=0 # first poll already past grace -> MISSING -> recovery
run_target
show_transcript
ok_if "exit 0" "$rc_target" "0"
ok_grep "AUTOMERGED #42" "AUTOMERGED: #42 com.example:foo 1.0.0 -> 1.0.1"
ok_if "comment posted exactly once" "$(count_in_log 'pr comment 42')" "1"
ok_if "merge attempted once (after recovery)" "$(count_in_log 'pr merge 42')" "1"
ok_if "tip flipped to dependabot's push" "$(cat "$STATE/tip")" "$NEW_SHA"
ok_nogrep "no skip verdicts" "SKIPPED-"
assert_common

# (g) red -> one rerun -> green -> merge
scenario "g: red rollup -> one rerun -> green -> merge"
begin
pr_line
printf '%s' "$OLD_SHA" > "$STATE/tip"
printf 'red' > "$STATE/rollup"
printf 'green' > "$STATE/rollup_after_rerun"
converged_head
printf '0' > "$STATE/merge_rejects_left"
run_target
show_transcript
ok_if "exit 0" "$rc_target" "0"
ok_grep "rerun of failed run 123" "gh run rerun --failed 123" "$STATE/calls.log"
ok_grep "AUTOMERGED #42" "AUTOMERGED: #42 com.example:foo 1.0.0 -> 1.0.1"
ok_if "merge attempted exactly once" "$(count_in_log 'pr merge 42')" "1"
assert_common

# (h) red -> rerun -> still red -> SKIPPED-RED-CI
scenario "h: red rollup -> rerun -> still red -> SKIPPED-RED-CI"
begin
pr_line
printf '%s' "$OLD_SHA" > "$STATE/tip"
printf 'red' > "$STATE/rollup"
printf 'red' > "$STATE/rollup_after_rerun"
converged_head
printf '0' > "$STATE/merge_rejects_left"
run_target
show_transcript
ok_if "exit 0" "$rc_target" "0"
ok_grep "SKIPPED-RED-CI verdict" "SKIPPED-RED-CI: #42 com.example:foo 1.0.0 -> 1.0.1"
ok_if "rerun attempted exactly once" "$(count_in_log 'run rerun')" "1"
ok_nogrep "no AUTOMERGED" "AUTOMERGED"
ok_if "no merge attempt" "$(count_in_log 'pr merge 42')" "0"
assert_common

# (i) second rejection after recovery -> SKIPPED-BLOCKED
scenario "i: second rejection after recovery -> SKIPPED-BLOCKED"
begin
pr_line
printf '%s' "$OLD_SHA" > "$STATE/tip"
printf '%s' "$NEW_SHA" > "$STATE/tip_new"
printf 'green' > "$STATE/rollup"
printf 'green' > "$STATE/rollup_after_rebase"
converged_head
printf '2' > "$STATE/merge_rejects_left"
run_target
show_transcript
ok_if "exit 0" "$rc_target" "0"
ok_grep "SKIPPED-BLOCKED after recovery" \
    "SKIPPED-BLOCKED: #42 com.example:foo 1.0.0 -> 1.0.1 (merge rejected after recovery"
ok_if "comment posted exactly once" "$(count_in_log 'pr comment 42')" "1"
ok_if "merge attempted twice" "$(count_in_log 'pr merge 42')" "2"
ok_nogrep "no AUTOMERGED" "AUTOMERGED"
assert_common

printf '\n=== mock suite: %d passed, %d failed ===\n' "$PASS" "$FAIL"
[ "$FAIL" -eq 0 ] || exit 1
exit 0
