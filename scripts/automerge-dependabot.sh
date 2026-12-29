#!/usr/bin/env bash
# Cascade-merge SAFE dependabot PRs — the automation half of the weekly
# dependency releases (docs/PUBLISHING.md "Weekly automated dependency
# releases").
#
# Why merge-first, not update-then-merge: readiness is judged by the REQUIRED
# check (REQUIRED_CHECK_NAME, default "pipeline" — the ci.yml job name, which
# is exactly the check-run name GitHub attaches) on the PINNED head sha, and
# fresh dependabot heads already carry it (dependabot's own pushes get CI). A
# green head therefore merges as-is, with no extra CI. update-branch is NOT
# used proactively: it pushes with GITHUB_TOKEN, and token pushes trigger NO
# workflows (recursion guard) — run 52536322599 left two orphan heads with no
# "pipeline" check at all, and protection correctly rejected both merges.
# When a head cannot be merged as-is (base-policy rejection) or its required
# check never even appeared (MISSING within REQUIRED_GRACE_MIN), ONE recovery
# cycle runs: update-branch, dispatch ci.yml onto the pinned new head
# (workflow_dispatch is the one event a GITHUB_TOKEN may still trigger), wait
# for the check, merge again.
#
# Heads are resolved ONLY from the git ref (git ls-remote), never from the PR
# API: headRefOid lags the branch for minutes after update-branch, and run
# 52539654230 dispatched and waited on stale pre-update shas while the true
# tips went green. The ref is synchronous truth — the same thing the merge
# itself later evaluates — so dispatch, wait and merge always agree on one
# sha. Whatever still does not merge survives for the next scheduled run;
# skips are normal outcomes, not failures (exit stays 0 — only broken
# auth/gh/network exit 1).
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
# REQUIRED_GRACE_MIN (default 4; the required check not appearing on the
# pinned sha within this many minutes means CI is never coming).
set -euo pipefail
export LC_ALL=C
cd "$(dirname "$0")/.."

TIME_BUDGET_MIN="${TIME_BUDGET_MIN:-240}"
PER_PR_WAIT_MIN="${PER_PR_WAIT_MIN:-45}"
REQUIRED_CHECK_NAME="${REQUIRED_CHECK_NAME:-pipeline}"
REQUIRED_GRACE_MIN="${REQUIRED_GRACE_MIN:-4}"
BUDGET_DEADLINE=0    # set after flag parsing
FAILED_LINKS=""      # failed check details_urls of the sha currently judged
PR_SHA=""            # true branch tip, resolved via git ls-remote
MERGE_ERR=""

# gh embeds gojq (`--jq`, also on `gh api`) — the local alpine gh image has no
# jq binary, and Actions runners should not need one either. Verdicts over the
# check runs of ONE pinned sha (the live run 52536322599 lesson: "no failing
# checks" is meaningless — an unrelated repo-level check can sit green next to
# a MISSING required check):
#   RED    any failure/timed_out/cancelled, plus action_required/
#          startup_failure (both leave protection unsatisfied) — details_urls
#          ride along for the rerun attempt
#   GREEN  the required check concluded success and nothing is red
#   REQWAIT/WAIT/EMPTY — keep polling; the grace and PER_PR caps decide
#          MISSING vs SLOW. "skipping" never blocks, same as before.
RED_SEL='.conclusion == "failure" or .conclusion == "timed_out" or .conclusion == "cancelled" or .conclusion == "action_required" or .conclusion == "startup_failure"'
CHECKRUNS_JQ="if (.check_runs | length) == 0 then \"EMPTY\" \
elif ([.check_runs[] | select($RED_SEL)] | length) > 0 then \"RED:\" + \
([.check_runs[] | select($RED_SEL) | (.details_url // \"\")] | join(\",\")) \
elif ([.check_runs[] | select(.name == \"$REQUIRED_CHECK_NAME\" and .conclusion == \"success\")] | length) > 0 then \"GREEN\" \
elif ([.check_runs[] | select(.name == \"$REQUIRED_CHECK_NAME\")] | length) > 0 then \"REQWAIT\" \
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

# Poll the check runs of ONE pinned sha. The caller captures the sha BEFORE
# the loop and it is never re-resolved here — a mid-wait re-resolve could
# silently judge a different tree than the one a merge would ship. Returns:
#   0 GREEN   required check succeeded, nothing red
#   2 RED     something is red — failed details_urls in FAILED_LINKS
#   3 SLOW    required check seen but not green beyond PER_PR_WAIT_MIN
#             (also the budget-exhausted exit; the caller re-checks budget_left
#             to label it LEFT-BUDGET)
#   4 MISSING required check never appeared within REQUIRED_GRACE_MIN — the
#             recursion-guard orphan-head signature: CI is never coming
wait_checks() {
    local sha="$1" out seen_required=false
    local wait_deadline=$(( $(date +%s) + PER_PR_WAIT_MIN * 60 ))
    local grace_deadline=$(( $(date +%s) + REQUIRED_GRACE_MIN * 60 ))
    FAILED_LINKS=""
    while :; do
        # GH_REPO (exported in main) fills the {owner}/{repo} placeholders.
        out="$(gh api "repos/{owner}/{repo}/commits/$sha/check-runs" \
            --jq "$CHECKRUNS_JQ" 2>/dev/null || true)"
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
        sleep 60
    done
}

# Resolve a branch's TRUE tip from the git ref, never from the PR API: the
# PR object's headRefOid lags the branch for minutes after update-branch
# moves it (live run 52539654230 dispatched CI onto the true tips while every
# verdict judged the stale pre-update shas). `git ls-remote` reads the ref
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

# Base-policy rejections mean "protection not satisfied on this head" — stale
# head, or the required check missing (the recursion-guard orphan case). Both
# are recoverable by one update-branch + dispatch cycle. Anything else is a
# real refusal: do not retry it.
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
# flake family). Run id comes from the failed check's details_url; requires
# actions:write, granted at the workflow level. URLs without a run id (or
# commit statuses without details) simply cannot rerun.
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

# The real-mode cascade for one SAFE PR: pin the head, judge ITS checks,
# merge if the required check is green — update-branch only as part of the
# recovery cycle, never proactively. Any negative outcome skips; the next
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
    wait_checks "$head_sha" || rc=$?
    if [ "$rc" -eq 2 ]; then
        rerun_failed
        # Give the rerun time to flip the checks to pending before judging.
        sleep 30
        rc=0
        wait_checks "$head_sha" || rc=$?
    fi

    if [ "$rc" -eq 0 ]; then
        # Primary weekly path: fresh green heads merge straight — no
        # update-branch, no extra CI.
        if merge_pr "$num"; then
            printf 'AUTOMERGED: #%s %s %s -> %s\n' "$num" "$dep" "$from" "$to"
            merged=$((merged + 1))
            git fetch origin main >/dev/null 2>&1 || true
            return 0
        fi
        if is_base_policy_rejection "$MERGE_ERR"; then
            recovery_cycle "$num" "$dep" "$from" "$to" "$branch"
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
        # Orphan head: the required check never even started (update-branch'd
        # by an earlier run, or CI was never triggered). Same recovery as a
        # policy rejection — the dispatch is what gives the head its check.
        recovery_cycle "$num" "$dep" "$from" "$to" "$branch"
        ;;
    esac
    return 0
}

# ONE recovery cycle for heads protection cannot merge as-is: fold main in
# (update-branch), then MAKE the required check exist on the new head by
# dispatching ci.yml, wait, merge again. Why the dispatch works where the
# update-branch push silently didn't: the GITHUB_TOKEN recursion guard blocks
# push/pull_request events from token pushes, but workflow_dispatch is the
# one event a token may still trigger. `--ref <branch>` resolves ci.yml ON
# THAT BRANCH — dependabot branches always carry main's latest ci.yml because
# protection forces up-to-date merges — and the `-f ref=<tip>` input pins the
# checkout to the exact tip, so a concurrent dependabot rebase cannot desync
# what CI validates from what the check attaches to. The tip comes from the
# ref again (ls-remote), NOT from the PR API — headRefOid lags update-branch
# by minutes (live run 52539654230: dispatched CI attached to the true tips
# while every verdict judged the stale pre-update shas).
recovery_cycle() {
    local num="$1" dep="$2" from="$3" to="$4" branch="$5" rc=0 dispatch_err

    # "No commits between" (= already current) is fine: the head stays as-is
    # and the dispatch below is precisely what gives it a required check. A
    # conflict leaves the merge attempt to be rejected again (dependabot
    # rebases the branch on its own).
    if ! gh pr update-branch "$num" >/dev/null 2>&1; then
        echo "automerge: #$num branch not updated (already current, or conflict)" >&2
    fi

    if ! head_sha_from_ref "$branch"; then
        printf 'SKIPPED-BLOCKED: #%s %s %s -> %s (cannot re-read PR head after update-branch)\n' \
            "$num" "$dep" "$from" "$to"
        skipped=$((skipped + 1))
        return 0
    fi
    local new_sha="$PR_SHA"

    if ! dispatch_err="$(gh workflow run ci.yml --ref "$branch" -f "ref=$new_sha" 2>&1)"; then
        printf 'SKIPPED-DISPATCH: #%s %s %s -> %s (ci.yml dispatch failed on %s: %s)\n' \
            "$num" "$dep" "$from" "$to" "$branch" \
            "$(printf '%s' "$dispatch_err" | head -n 1)"
        skipped=$((skipped + 1))
        return 0
    fi

    rc=0
    wait_checks "$new_sha" || rc=$?
    if [ "$rc" -eq 2 ]; then
        rerun_failed
        sleep 30
        rc=0
        wait_checks "$new_sha" || rc=$?
    fi

    case "$rc" in
    0)
        # NO --admin on purpose: protection must be genuinely satisfied.
        if merge_pr "$num"; then
            printf 'AUTOMERGED: #%s %s %s -> %s\n' "$num" "$dep" "$from" "$to"
            merged=$((merged + 1))
            git fetch origin main >/dev/null 2>&1 || true
        else
            # Second rejection, any language: skip — dependabot will rebase.
            printf 'SKIPPED-BLOCKED: #%s %s %s -> %s (merge rejected after recovery: %s)\n' \
                "$num" "$dep" "$from" "$to" "$(printf '%s' "$MERGE_ERR" | head -n 1)"
            skipped=$((skipped + 1))
        fi
        ;;
    2)
        printf 'SKIPPED-RED-CI: #%s %s %s -> %s (recovered head still red after one rerun)\n' \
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
        printf 'SKIPPED-MISSING: #%s %s %s -> %s (%s never appeared on the recovered head %s)\n' \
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

    for v in TIME_BUDGET_MIN PER_PR_WAIT_MIN REQUIRED_GRACE_MIN; do
        [[ "${!v}" =~ ^[0-9]+$ ]] || die "$v must be a number of minutes (got '${!v}')"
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
    # headRefName rides along because the head SHA itself must come from the
    # git ref (see head_sha_from_ref) — the PR API's headRefOid is the one
    # field we must not trust.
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
