#!/usr/bin/env bash
# Cascade-merge SAFE dependabot PRs — the automation half of the weekly
# dependency releases (docs/PUBLISHING.md "Weekly automated dependency
# releases").
#
# Architecture, fixed by three live probes. The bot NEVER manufactures CI
# for a PR branch, because nothing a workflow pushes can give that PR a
# genuine check:
#   1. GITHUB_TOKEN pushes trigger NO workflows (GitHub's recursion guard):
#      `gh pr update-branch` moves the PR branch, but the synchronize CI
#      never runs — the created pull_request run sits in action_required
#      forever (run 52536322599 left two such orphan heads, and protection
#      correctly rejected both merges).
#   2. `gh workflow run ci.yml` on a PR head DOES run and goes green on the
#      sha — but that check never appears in the PR's own check rollup: the
#      live probe on such a head had `gh pr checks` reporting "no checks
#      reported" and an empty statusCheckRollup. Branch protection evaluates
#      the ROLLUP, so the merge stays rejected no matter how green the
#      sha-level run is.
#   3. `gh pr view --json headRefOid` lags the branch for minutes after a
#      push; only `git ls-remote origin refs/heads/<branch>` is synchronous
#      truth (run 52539654230 dispatched and judged stale pre-push shas).
# Hence: heads are pinned from the git ref (head_sha_from_ref), readiness is
# judged from the PR's OWN rollup (`gh pr checks` — exactly the view branch
# protection evaluates), and the only pushes carrying GENUINE PR CI are
# dependabot's own. Fresh green heads merge as-is with no extra CI; anything
# unmergeable gets ONE recovery cycle that comments "@dependabot rebase" and
# waits for dependabot's own push — a third-party push, so the real
# pull_request CI lands in the rollup and a second merge succeeds for the
# right reason. The script itself never touches a PR branch.
#
# The PR-API head is consulted exactly once, as a convergence gate before
# the FIRST merge attempt: the rollup just judged must describe the same tip
# the merge will evaluate (judging a lagged PR view against a moved tip is
# what broke live run #2). A view that never catches up within ~30 s is the
# same orphan family as a MISSING check and goes to recovery — not an error.
#
# Whatever still does not merge survives for the next scheduled run; skips
# are normal outcomes, not failures (exit stays 0 — only broken auth/gh/
# network exit 1).
#
# Safety policy (classify_title): only titles exactly matching dependabot's
# "build(deps): Bump X from A to B" participate; denylisted components,
# major bumps and prerelease versions always stay manual.
#
# The workflow re-fetches origin/main itself after this script returns — its
# outputs never trust this checkout — so the per-merge `git fetch` below is
# only to keep the local summary current.
#
# Usage:
#   scripts/automerge-dependabot.sh [--dry-run]
#   scripts/automerge-dependabot.sh --selftest   # classifier vectors, no gh/network
#
# Env: GH_TOKEN (Actions: github.token; locally: the gh compose service),
# TIME_BUDGET_MIN (default 240), PER_PR_WAIT_MIN (default 45),
# REQUIRED_CHECK_NAME (default "pipeline" — must match the ci.yml job name),
# REQUIRED_GRACE_MIN (default 4; the required check not appearing in the
# rollup within this many minutes means CI is never coming),
# REBASE_WAIT_MIN (default 15; how long a recovery cycle waits for
# dependabot to serve the rebase before giving up),
# POLL_SLEEP_SEC (default 60; poll cadence — the offline mock suite
# scripts/automerge-mock-test.sh shrinks it to run scenarios in seconds).
set -euo pipefail
export LC_ALL=C
cd "$(dirname "$0")/.."

TIME_BUDGET_MIN="${TIME_BUDGET_MIN:-240}"
PER_PR_WAIT_MIN="${PER_PR_WAIT_MIN:-45}"
REQUIRED_CHECK_NAME="${REQUIRED_CHECK_NAME:-pipeline}"
REQUIRED_GRACE_MIN="${REQUIRED_GRACE_MIN:-4}"
REBASE_WAIT_MIN="${REBASE_WAIT_MIN:-15}"
# Production cadence; the mock suite sets 0/1 so whole scenarios run in
# seconds. 0 is meaningful: zero grace = decide MISSING on the first poll.
POLL_SLEEP_SEC="${POLL_SLEEP_SEC:-60}"
BUDGET_DEADLINE=0    # set after flag parsing
FAILED_LINKS=""      # failed check links of the rollup currently judged
PR_SHA=""            # true branch tip, resolved via git ls-remote
MERGE_ERR=""

# gh embeds gojq (`--jq`) — the local alpine gh image has no jq binary, and
# Actions runners should not need one either. Verdicts over the PR's OWN
# check rollup (`gh pr checks <num> --json bucket,name,link`): the exact
# view branch protection evaluates at merge time. This replaced v4's
# sha-level commits/<sha>/check-runs polling after live testing proved dead
# end 2 — a dispatched run can sit green on the sha while the rollup stays
# empty, and only the rollup decides the merge:
#   RED    any fail/cancel bucket, plus action_required (it shows up as its
#          own bucket, and an awaiting-approval run never passes protection)
#          — links ride along for the one-rerun attempt
#   GREEN  a check named exactly REQUIRED_CHECK_NAME with bucket pass, and
#          nothing red
#   REQWAIT/WAIT/EMPTY — keep polling; the grace and PER_PR caps decide
#          MISSING vs SLOW. "skipping" never blocks, same as before.
RED_SEL='.bucket == "fail" or .bucket == "cancel" or .bucket == "action_required"'
ROLLUP_JQ="if (. | length) == 0 then \"EMPTY\" \
elif ([.[] | select($RED_SEL)] | length) > 0 then \"RED:\" + \
([.[] | select($RED_SEL) | (.link // \"\")] | join(\",\")) \
elif ([.[] | select(.name == \"$REQUIRED_CHECK_NAME\" and .bucket == \"pass\")] | length) > 0 then \"GREEN\" \
elif ([.[] | select(.name == \"$REQUIRED_CHECK_NAME\")] | length) > 0 then \"REQWAIT\" \
else \"WAIT\" end"

usage() {
    echo "usage: automerge-dependabot.sh [--dry-run] [--selftest]" >&2
    exit 2
}

die() {
    echo "automerge: $*" >&2
    exit 1
}

trim() {
    local s="$1"
    s="${s#"${s%%[![:space:]]*}"}"
    s="${s%"${s##*[![:space:]]}"}"
    printf '%s' "$s"
}

# Denylist — components with a history of needing coordinated/manual
# upgrades. Identifiers exactly as dependabot prints them in PR titles,
# matched with case globs so bumps of ANY size land here first.
is_denylisted() {
    case "$1" in
    # Kotlin majors need the host-only Kotlin/Native check
    # (scripts/ios-check.sh) that CI cannot run.
    kotlin | org.jetbrains.kotlin*) true ;;
    # 0.x line — minors can break API.
    org.jetbrains.kotlinx:kotlinx-datetime) true ;;
    # AGP moves compileSdk/toolchain under the whole app.
    agp | com.android*) true ;;
    # 2.3.13 regression precedent.
    ksp | com.google.devtools.ksp*) true ;;
    # BOM gates compileSdk minors (PR #16 precedent).
    *compose-bom*) true ;;
    # Anchor-API churn precedent.
    *material3*) true ;;
    # Schema/KSP-coupled — migrations must be reviewed.
    room | androidx.room*) true ;;
    # Lint toolchain: jvm-target/JDK cap policy (detekt caps --jvm-target).
    detekt | io.gitlab.arturbosch.detekt* | *compose.rules*) true ;;
    # Release-pipeline component — a broken SBOM plugin ships broken releases.
    cyclonedx | org.cyclonedx*) true ;;
    # Builder JDK-LTS policy (docker ecosystem, docs/PUBLISHING.md lessons).
    eclipse-temurin* | alpine) true ;;
    # >=4.18 ships linux-arm64 native graphics — needs the local arm64
    # builder check before merge (docs/PUBLISHING.md lessons).
    *robolectric*) true ;;
    *) false ;;
    esac
}

# Strict plain-release version: optional leading v, then 1-4 all-numeric
# dot-separated tokens. Prerelease suffixes (beta/rc/anything) fail on
# purpose — they never merge automatically.
is_plain_version() {
    local v="${1#v}" part parts n=0
    [ -n "$v" ] || return 1
    IFS=. read -r -a parts <<<"$v"
    for part in "${parts[@]}"; do
        [[ "$part" =~ ^[0-9]+$ ]] || return 1
        n=$((n + 1))
    done
    [ "$n" -ge 1 ] && [ "$n" -le 4 ]
}

# Classify one PR title. Verdict in CLASS_VERDICT (SAFE | DENYLIST |
# PRERELEASE | MAJOR | UNPARSED), parsed pieces in CLASS_DEP/FROM/TO.
# Pure function — no gh, no network; the selftest drives exactly this.
classify_title() {
    local title="$1" re
    CLASS_VERDICT=UNPARSED
    CLASS_DEP=""
    CLASS_FROM=""
    CLASS_TO=""
    # POSIX ERE (bash regex has no lazy quantifiers, and BSD/GNU differ on
    # \S): greedy (.*) backtracks to the LAST " from ", which dependabot's
    # fixed title shape makes correct.
    re='^build\(deps\): [Bb]ump (.*) from ([^[:space:]]+) to ([^[:space:]]+)( in /.*)?$'
    [[ "$title" =~ $re ]] || return 0
    CLASS_DEP="$(trim "${BASH_REMATCH[1]}")"
    CLASS_FROM="${BASH_REMATCH[2]}"
    CLASS_TO="${BASH_REMATCH[3]}"
    if is_denylisted "$CLASS_DEP"; then
        CLASS_VERDICT=DENYLIST
    elif ! is_plain_version "$CLASS_FROM" || ! is_plain_version "$CLASS_TO"; then
        CLASS_VERDICT=PRERELEASE
    elif [ "${CLASS_FROM%%.*}" != "${CLASS_TO%%.*}" ]; then
        CLASS_VERDICT=MAJOR
    else
        CLASS_VERDICT=SAFE
    fi
    return 0
}

# Historical PR titles + synthetic edges. Format: 'title|EXPECTED'.
SELFTEST_VECTORS=(
    'build(deps): Bump org.jlleitschuh.gradle.ktlint from 14.2.0 to 15.0.0|MAJOR'
    'build(deps): Bump androidx.appcompat:appcompat from 1.7.1 to 1.8.0|SAFE'
    'build(deps): Bump androidx.compose:compose-bom from 2026.09.00 to 2026.12.00|DENYLIST'
    'build(deps): Bump com.google.devtools.ksp from 2.3.12 to 2.3.15|DENYLIST'
    'build(deps): Bump kotlin from 2.4.21 to 2.5.0|DENYLIST'
    'build(deps): Bump alpine from 3.21 to 3.25 in /docker|DENYLIST'
    'build(deps): Bump actions/cache from 4 to 6|MAJOR'
    'build(deps): Bump gradle-wrapper from 9.8.2 to 9.9.3|SAFE'
    'build(deps): Bump io.nlopez.compose.rules:detekt from 0.6.8 to 0.6.10|DENYLIST'
    'build(deps): Bump org.cyclonedx.bom from 3.5.1 to 3.6.1|DENYLIST'
    'build(deps): Bump org.robolectric:robolectric from 4.18-beta-1 to 4.19-beta-1|DENYLIST'
    'build(deps): Bump agp from 9.5.0 to 9.5.3|DENYLIST'
    'build(deps): bump actions/checkout from 4 to 7|MAJOR'
    'build(deps): bump actions/upload-artifact from 4 to 7|MAJOR'
    'build(deps): Bump org.jetbrains.kotlinx:kotlinx-datetime from 0.8.0 to 0.9.0|DENYLIST'
    'build(deps): Bump com.google.devtools.ksp from 2.3.15 to 2.3.16|DENYLIST'
    'build(deps): Bump gradle-wrapper from 9.9.3 to 9.9.4|SAFE'
    'build(deps): Bump io.nlopez.compose.rules:detekt from 0.6.10 to 0.7.0|DENYLIST'
    'build(deps): Bump org.jlleitschuh.gradle.ktlint from 15.0.0 to 15.0.1|SAFE'
    'build(deps): bump actions/cache from 6 to 6.1|SAFE'
    'build(deps): Bump androidx.lifecycle:lifecycle-runtime-compose from 2.11.0 to 2.12.0|SAFE'
    'build(deps): Bump kotlinx-serialization from 1.13.0 to 1.14.0-beta1|PRERELEASE'
    'Bump the gradle-safe group with 5 updates|UNPARSED'
    'build(deps): Bump coroutines from 1.11.0 to 1.12.0|SAFE'
    'build(deps): Bump org.jetbrains.kotlin.multiplatform from 2.5.0 to 2.5.1|DENYLIST'
    'build(deps): Bump room from 2.8.5 to 2.8.6|DENYLIST'
    'build(deps): Bump detekt from 1.23.8 to 1.23.9|DENYLIST'
    'build(deps): Bump eclipse-temurin from 21.0.5 to 21.0.6 in /docker|DENYLIST'
)

cmd_selftest() {
    local vec title expected got failures=0 total=0
    for vec in "${SELFTEST_VECTORS[@]}"; do
        title="${vec%|*}"
        expected="${vec##*|}"
        classify_title "$title"
        got="$CLASS_VERDICT"
        total=$((total + 1))
        if [ "$got" = "$expected" ]; then
            printf 'ok    %-10s %s\n' "$got" "$title"
        else
            printf 'FAIL  expected %s, got %s\n' "$expected" "$got"
            printf '      title: %s\n' "$title"
            failures=$((failures + 1))
        fi
    done
    if [ "$failures" -ne 0 ]; then
        echo "selftest: $failures/$total vectors FAILED" >&2
        exit 1
    fi
    echo "selftest: $total/$total vectors passed"
    exit 0
}

repo_slug() {
    local url
    url="$(git remote get-url origin)" || die "no origin remote — the repo slug is required for gh"
    case "$url" in
    git@github.com:*) url="${url#git@github.com:}" ;;
    *github.com/*) url="${url#*github.com/}" ;;
    *) die "unsupported origin URL: $url" ;;
    esac
    printf '%s' "${url%.git}"
}

# Exit 1 only from here: auth broken, gh missing, no network to api.github.com.
preflight() {
    command -v gh >/dev/null 2>&1 ||
        die "gh CLI not found (Actions runners have it; locally run via the gh compose image — scripts/gh.sh)"
    [ -n "${GH_TOKEN:-}" ] ||
        die "GH_TOKEN is not set (Actions: pass github.token; locally: ~/.config/carcarehelper/gh.env)"
    gh api rate_limit >/dev/null 2>&1 ||
        die "gh api unreachable — broken auth or no network to api.github.com"
}

budget_left() {
    [ "$(date +%s)" -lt "$BUDGET_DEADLINE" ]
}

# Poll the PR's OWN check rollup. The key is the PR number, not a sha: the
# rollup follows the PR head wherever the PR object says it is — which is
# precisely the input the merge evaluation will use, so no sha-level verdict
# can desync from it (a pinned-sha wait is exactly what let the dispatched
# check of dead end 2 look green while the merge kept failing). Returns:
#   0 GREEN   required check bucket=pass, nothing red
#   2 RED     something is red — rollup links in FAILED_LINKS
#   3 SLOW    required check seen but not green beyond PER_PR_WAIT_MIN
#             (also the budget-exhausted exit; the caller re-checks budget_left
#             to label it LEFT-BUDGET)
#   4 MISSING required check never appeared within REQUIRED_GRACE_MIN — the
#             orphan-head signature (an earlier run moved the branch with
#             GITHUB_TOKEN; CI is never coming)
wait_checks() {
    local num="$1" out seen_required=false
    local wait_deadline=$(( $(date +%s) + PER_PR_WAIT_MIN * 60 ))
    local grace_deadline=$(( $(date +%s) + REQUIRED_GRACE_MIN * 60 ))
    FAILED_LINKS=""
    while :; do
        # GH_REPO (exported in main) scopes <num> to this repo. `gh pr checks`
        # exits non-zero for pending (4) and failing (8) rollups by design —
        # the verdict JSON on stdout is what matters, hence `|| true`.
        out="$(gh pr checks "$num" --json bucket,name,link --jq "$ROLLUP_JQ" 2>/dev/null || true)"
        case "$out" in
        GREEN) return 0 ;;
        RED:*)
            FAILED_LINKS="${out#RED:}"
            return 2
            ;;
        REQWAIT) seen_required=true ;;
        WAIT | EMPTY | "") : ;;
        esac
        if ! budget_left; then
            return 3
        fi
        if [ "$seen_required" = true ] && [ "$(date +%s)" -ge "$wait_deadline" ]; then
            return 3
        fi
        if [ "$seen_required" = false ] && [ "$(date +%s)" -ge "$grace_deadline" ]; then
            return 4
        fi
        sleep "$POLL_SLEEP_SEC"
    done
}

# Resolve a branch's TRUE tip from the git ref, never from the PR API: the
# PR object's headRefOid lags the branch for minutes after any push (live
# run 52539654230 dispatched CI onto the true tips while every verdict
# judged the stale pre-push shas). `git ls-remote` reads the ref
# synchronously — the same source the merge itself later evaluates — so the
# pinned sha can never desync from what the merge sees. Sets PR_SHA; non-zero
# when the ref is gone (branch deleted mid-run).
head_sha_from_ref() {
    local branch="$1" line
    line="$(git ls-remote origin "refs/heads/$branch" 2>/dev/null | head -n 1 || true)"
    case "$line" in
    *$'\t'"refs/heads/"*)
        PR_SHA="${line%%$'\t'*}"
        [ -n "$PR_SHA" ] && return 0
        ;;
    esac
    return 1
}

# Convergence gate: the PR object must agree with the pinned ls-remote tip
# before the first merge attempt — otherwise the rollup just judged may
# describe an older head than the one protection will evaluate (dead end 3).
# Third-party pushes converge the PR view quickly, so a few quick retries
# over ~30 s suffice; a view that never catches up means the head is
# orphaned in the PR API — only a dependabot rebase repairs that, and the
# caller treats non-zero exactly like a MISSING check (recovery, not error).
head_converged() {
    local num="$1" sha="$2" oid i
    for i in 1 2 3 4 5 6; do
        oid="$(gh pr view "$num" --json headRefOid --jq .headRefOid 2>/dev/null || true)"
        [ "$oid" = "$sha" ] && return 0
        sleep 5
    done
    return 1
}

# Base-policy rejections mean "protection not satisfied on this head" — the
# one family a dependabot rebase can fix (stale head, or the required check
# missing on an orphan). Anything else is a real refusal: do not retry it.
is_base_policy_rejection() {
    local msg
    msg="$(printf '%s' "$1" | tr '[:upper:]' '[:lower:]')"
    case "$msg" in
    *"not up to date"* | *"required status check"* | *"base branch policy"* | *"prohibits"*) true ;;
    *) false ;;
    esac
}

# Attempt the squash merge; rejection text lands in MERGE_ERR verbatim (the
# policy matcher scans it multiline; printers take the first line).
merge_pr() {
    if MERGE_ERR="$(gh pr merge "$1" --squash --delete-branch 2>&1)"; then
        return 0
    fi
    return 1
}

# ONE rerun attempt of the failed jobs (Maven Central 429s are the known
# flake family). Run id comes from the failed check's rollup link; requires
# actions:write, granted at the workflow level. Links without a run id (or
# third-party checks like Xcode Cloud without Actions runs) simply cannot
# rerun.
rerun_failed() {
    local ids id
    ids="$(printf '%s' "$FAILED_LINKS" | tr ',' '\n' \
        | grep -Eo 'actions/runs/[0-9]+' | sed 's|actions/runs/||' | sort -u || true)"
    [ -n "$ids" ] || {
        echo "automerge: no rerunnable run id in the failed check links" >&2
        return 0
    }
    for id in $ids; do
        if ! gh run rerun --failed "$id" >/dev/null 2>&1; then
            echo "automerge: rerun refused for run $id (permissions, or nothing to rerun)" >&2
        fi
    done
    return 0
}

# Wait until dependabot actually serves the rebase: the branch tip must MOVE
# away from the pinned sha. Only ls-remote is truth here — headRefOid lags
# (dead end 3), so the first ref that differs IS the rebase. Returns 0 with
# the new tip in PR_SHA; 1 on timeout or budget exhaustion (dependabot may
# not serve commands from the Actions bot, or may just be slow — the caller
# prints SKIPPED-NOREBASE / LEFT-BUDGET accordingly and the PR survives for
# manual / next-week handling).
wait_for_rebase() {
    local branch="$1" old_sha="$2"
    local rebase_deadline=$(( $(date +%s) + REBASE_WAIT_MIN * 60 ))
    while :; do
        if head_sha_from_ref "$branch" && [ "$PR_SHA" != "$old_sha" ]; then
            return 0
        fi
        if ! budget_left; then
            return 1
        fi
        [ "$(date +%s)" -lt "$rebase_deadline" ] || return 1
        sleep "$POLL_SLEEP_SEC"
    done
}

# The real-mode cascade for one SAFE PR: pin the head from the ref, judge
# the PR's OWN rollup, merge if the required check is green AND the PR view
# has converged onto the pinned tip. No extra CI is ever manufactured; any
# negative outcome skips (or asks dependabot to rebase), and the next
# scheduled run retries whatever survived.
process_safe() {
    local num="$1" dep="$2" from="$3" to="$4" branch="$5" rc=0

    if ! budget_left; then
        printf 'LEFT-BUDGET: #%s %s %s -> %s (TIME_BUDGET_MIN=%s exhausted)\n' \
            "$num" "$dep" "$from" "$to" "$TIME_BUDGET_MIN"
        skipped=$((skipped + 1))
        return 0
    fi

    if ! head_sha_from_ref "$branch"; then
        printf 'SKIPPED-BLOCKED: #%s %s %s -> %s (cannot read PR head — closed or branch deleted?)\n' \
            "$num" "$dep" "$from" "$to"
        skipped=$((skipped + 1))
        return 0
    fi
    local head_sha="$PR_SHA"

    rc=0
    wait_checks "$num" || rc=$?
    if [ "$rc" -eq 2 ]; then
        rerun_failed
        # Give the rerun time to flip the rollup buckets back to pending
        # before judging again.
        sleep "$POLL_SLEEP_SEC"
        rc=0
        wait_checks "$num" || rc=$?
    fi

    if [ "$rc" -eq 0 ]; then
        # Primary weekly path: fresh green heads merge straight — no
        # update-branch, no dispatch, no extra CI.
        if ! head_converged "$num" "$head_sha"; then
            # The PR view never caught up with the true tip: judging the
            # rollup against a moved tip is what broke live run #2 — treat
            # it like a MISSING check (recovery), not an error.
            echo "automerge: #$num PR view stale after 30 s — heading into recovery" >&2
            recovery_cycle "$num" "$dep" "$from" "$to" "$branch" "$head_sha"
            return 0
        fi
        if merge_pr "$num"; then
            printf 'AUTOMERGED: #%s %s %s -> %s\n' "$num" "$dep" "$from" "$to"
            merged=$((merged + 1))
            git fetch origin main >/dev/null 2>&1 || true
            return 0
        fi
        if is_base_policy_rejection "$MERGE_ERR"; then
            recovery_cycle "$num" "$dep" "$from" "$to" "$branch" "$head_sha"
            return 0
        fi
        printf 'SKIPPED-BLOCKED: #%s %s %s -> %s (merge rejected: %s)\n' \
            "$num" "$dep" "$from" "$to" "$(printf '%s' "$MERGE_ERR" | head -n 1)"
        skipped=$((skipped + 1))
        return 0
    fi

    case "$rc" in
    2)
        printf 'SKIPPED-RED-CI: #%s %s %s -> %s (still red after one rerun)\n' \
            "$num" "$dep" "$from" "$to"
        skipped=$((skipped + 1))
        ;;
    3)
        if budget_left; then
            printf 'SKIPPED-SLOW-CI: #%s %s %s -> %s (%s pending beyond PER_PR_WAIT_MIN=%s)\n' \
                "$num" "$dep" "$from" "$to" "$REQUIRED_CHECK_NAME" "$PER_PR_WAIT_MIN"
        else
            printf 'LEFT-BUDGET: #%s %s %s -> %s (TIME_BUDGET_MIN=%s exhausted)\n' \
                "$num" "$dep" "$from" "$to" "$TIME_BUDGET_MIN"
        fi
        skipped=$((skipped + 1))
        ;;
    4)
        # Orphan head: the required check never even appeared in the rollup
        # (an earlier run moved the branch with GITHUB_TOKEN — the
        # recursion guard means CI was never triggered and never will be).
        # Same recovery as a policy rejection.
        recovery_cycle "$num" "$dep" "$from" "$to" "$branch" "$head_sha"
        ;;
    esac
    return 0
}

# ONE recovery cycle for heads protection cannot merge as-is. The script
# NEVER touches the branch — update-branch pushes with GITHUB_TOKEN, which
# triggers NO workflows (dead end 1), and a self-dispatched ci.yml run goes
# green on the sha but is invisible to the PR rollup the merge evaluates
# (dead end 2). The only pushes that carry GENUINE PR CI are dependabot's
# own, so the recovery asks dependabot, via its comment command, to rebase:
# its push is third-party, triggers the real pull_request CI, and the rollup
# becomes genuinely green — the second merge then succeeds for the right
# reason, with protection genuinely satisfied (no --admin on purpose).
recovery_cycle() {
    local num="$1" dep="$2" from="$3" to="$4" branch="$5" old_sha="$6" rc=0 comment_err

    # (a) The comment command is the whole repair request; pull-requests:write
    #     (already granted at the workflow level) is enough to post it.
    if ! comment_err="$(gh pr comment "$num" --body "@dependabot rebase" 2>&1)"; then
        printf 'SKIPPED-COMMENT: #%s %s %s -> %s (comment failed: %s)\n' \
            "$num" "$dep" "$from" "$to" "$(printf '%s' "$comment_err" | head -n 1)"
        skipped=$((skipped + 1))
        return 0
    fi

    # (b) Wait for dependabot's own push to move the tip. An unchanged tip =
    #     the command was not served (the Actions bot may not be a trusted
    #     command author, or the bot is just slow): the PR survives for
    #     manual / next-week handling.
    if ! wait_for_rebase "$branch" "$old_sha"; then
        if ! budget_left; then
            printf 'LEFT-BUDGET: #%s %s %s -> %s (TIME_BUDGET_MIN=%s exhausted)\n' \
                "$num" "$dep" "$from" "$to" "$TIME_BUDGET_MIN"
        else
            printf 'SKIPPED-NOREBASE: #%s %s %s -> %s (branch tip unchanged after REBASE_WAIT_MIN=%s)\n' \
                "$num" "$dep" "$from" "$to" "$REBASE_WAIT_MIN"
        fi
        skipped=$((skipped + 1))
        return 0
    fi
    local new_sha="$PR_SHA"

    # (c) The rebase is dependabot's own push — a genuine pull_request CI run
    #     now lands in the rollup. Wait with the normal caps.
    rc=0
    wait_checks "$num" || rc=$?
    if [ "$rc" -eq 2 ]; then
        rerun_failed
        sleep "$POLL_SLEEP_SEC"
        rc=0
        wait_checks "$num" || rc=$?
    fi

    case "$rc" in
    0)
        # (d) Merge again; a second rejection, any language, is a skip.
        if merge_pr "$num"; then
            printf 'AUTOMERGED: #%s %s %s -> %s\n' "$num" "$dep" "$from" "$to"
            merged=$((merged + 1))
            git fetch origin main >/dev/null 2>&1 || true
        else
            printf 'SKIPPED-BLOCKED: #%s %s %s -> %s (merge rejected after recovery: %s)\n' \
                "$num" "$dep" "$from" "$to" "$(printf '%s' "$MERGE_ERR" | head -n 1)"
            skipped=$((skipped + 1))
        fi
        ;;
    2)
        printf 'SKIPPED-RED-CI: #%s %s %s -> %s (rebased head still red after one rerun)\n' \
            "$num" "$dep" "$from" "$to"
        skipped=$((skipped + 1))
        ;;
    3)
        if budget_left; then
            printf 'SKIPPED-SLOW-CI: #%s %s %s -> %s (%s pending beyond PER_PR_WAIT_MIN=%s after recovery)\n' \
                "$num" "$dep" "$from" "$to" "$REQUIRED_CHECK_NAME" "$PER_PR_WAIT_MIN"
        else
            printf 'LEFT-BUDGET: #%s %s %s -> %s (TIME_BUDGET_MIN=%s exhausted)\n' \
                "$num" "$dep" "$from" "$to" "$TIME_BUDGET_MIN"
        fi
        skipped=$((skipped + 1))
        ;;
    4)
        printf 'SKIPPED-MISSING: #%s %s %s -> %s (%s never appeared in the rollup of the rebased head %s)\n' \
            "$num" "$dep" "$from" "$to" "$REQUIRED_CHECK_NAME" "$new_sha"
        skipped=$((skipped + 1))
        ;;
    esac
    return 0
}

main() {
    local dry_run=false
    while [ $# -gt 0 ]; do
        case "$1" in
        --dry-run) dry_run=true ;;
        --selftest) cmd_selftest ;; # exits inside
        *) usage ;;
        esac
        shift
    done

    for v in TIME_BUDGET_MIN PER_PR_WAIT_MIN REQUIRED_GRACE_MIN REBASE_WAIT_MIN POLL_SLEEP_SEC; do
        [[ "${!v}" =~ ^[0-9]+$ ]] || die "$v must be a number (got '${!v}')"
    done
    # Interpolated into a jq program below — keep it quote-free.
    local name_re='^[A-Za-z0-9 ._/-]+$'
    [[ "$REQUIRED_CHECK_NAME" =~ $name_re ]] ||
        die "REQUIRED_CHECK_NAME must be a plain check name (got '$REQUIRED_CHECK_NAME')"
    BUDGET_DEADLINE=$(( $(date +%s) + TIME_BUDGET_MIN * 60 ))

    preflight
    export GH_REPO="$(repo_slug)"

    # Dependabot-authored PRs only, oldest first: merges move main, and
    # working from the oldest head keeps the cascade order stable.
    # headRefName rides along because the head SHA must come from the git
    # ref (see head_sha_from_ref): the PR API's headRefOid lags the ref
    # (dead end 3) and is read only as the convergence gate before the
    # first merge attempt — never as the tip itself.
    local pr_lines num title branch total=0 merged=0 skipped=0 line rest
    pr_lines="$(gh pr list --state open --limit 50 \
        --json number,title,author,headRefName \
        --jq '.[] | select((.author.login // "") | test("dependabot")) | "\(.number)\t\(.title)\t\(.headRefName)"')" ||
        die "could not list open PRs"
    pr_lines="$(printf '%s' "$pr_lines" | sort -n)"

    while IFS= read -r line; do
        [ -n "$line" ] || continue
        num="${line%%$'\t'*}"
        rest="${line#*$'\t'}"
        title="${rest%%$'\t'*}"
        branch="${rest#*$'\t'}"
        total=$((total + 1))
        classify_title "$title"
        case "$CLASS_VERDICT" in
        SAFE)
            if $dry_run; then
                printf 'PLANNED: #%s %s %s -> %s\n' "$num" "$CLASS_DEP" "$CLASS_FROM" "$CLASS_TO"
                merged=$((merged + 1))
            else
                process_safe "$num" "$CLASS_DEP" "$CLASS_FROM" "$CLASS_TO" "$branch"
            fi
            ;;
        DENYLIST)
            printf 'SKIPPED-DENYLIST: #%s %s %s -> %s\n' "$num" "$CLASS_DEP" "$CLASS_FROM" "$CLASS_TO"
            skipped=$((skipped + 1))
            ;;
        MAJOR)
            printf 'SKIPPED-MAJOR: #%s %s %s -> %s\n' "$num" "$CLASS_DEP" "$CLASS_FROM" "$CLASS_TO"
            skipped=$((skipped + 1))
            ;;
        PRERELEASE)
            printf 'SKIPPED-PRERELEASE: #%s %s -> %s\n' "$num" "$CLASS_FROM" "$CLASS_TO"
            skipped=$((skipped + 1))
            ;;
        UNPARSED)
            printf "SKIPPED-UNPARSED: #%s '%s'\n" "$num" "$title"
            skipped=$((skipped + 1))
            ;;
        esac
    done <<<"$pr_lines"

    if $dry_run; then
        echo "dry-run: $merged of $total open dependabot PRs would merge, $skipped skipped"
        echo "DRY_RUN_RESULT planned=$merged skipped=$skipped"
    else
        echo "automerge: $merged merged, $skipped skipped (of $total open dependabot PRs)"
        # The one machine-readable line the release workflow documents.
        echo "AUTOMERGE_RESULT merged=$merged skipped=$skipped"
    fi
    return 0
}

main "$@"
