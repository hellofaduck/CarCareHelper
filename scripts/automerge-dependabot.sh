#!/usr/bin/env bash
# Cascade-merge SAFE dependabot PRs — the automation half of the weekly
# dependency releases (docs/PUBLISHING.md "Weekly automated dependency
# releases").
#
# Why a cascade: branch protection requires every head to be up to date with
# main AND green. Merging one PR moves main, so the next PR must be updated
# and re-tested before IT can merge — strictly one-by-one, waiting for CI in
# between. Whatever does not make it into this run's budget survives for the
# next scheduled run; skips are normal outcomes, not failures (exit stays 0 —
# only broken auth/gh/network exit 1).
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
# TIME_BUDGET_MIN (default 240), PER_PR_WAIT_MIN (default 45).
set -euo pipefail
export LC_ALL=C
cd "$(dirname "$0")/.."

TIME_BUDGET_MIN="${TIME_BUDGET_MIN:-240}"
PER_PR_WAIT_MIN="${PER_PR_WAIT_MIN:-45}"
BUDGET_DEADLINE=0    # set after flag parsing
FAILED_LINKS=""      # failed check links of the PR currently processed

# gh embeds gojq (`--jq`) — the local alpine gh image has no jq binary, and
# Actions runners should not need one either. Terminal buckets only: pass /
# fail / cancel (a cancelled check blocks protection like a red one);
# "skipping" never blocks a merge.
CHECKS_JQ='if length == 0 then "EMPTY" elif ([.[] | select(.bucket == "pending")] | length) > 0 then "PENDING" elif ([.[] | select(.bucket == "fail" or .bucket == "cancel")] | length) > 0 then "FAIL:" + ([.[] | select(.bucket == "fail" or .bucket == "cancel") | (.link // "")] | join(",")) else "PASS" end'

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

# Poll PR checks until every one has a terminal bucket. Empty list counts as
# pending: CI may not have started yet. Returns 0 green, 2 red (links of the
# red checks in FAILED_LINKS), 3 deadline (per-PR cap or global budget).
wait_checks() {
    local num="$1" out
    local deadline=$(( $(date +%s) + PER_PR_WAIT_MIN * 60 ))
    while :; do
        out="$(gh pr checks "$num" --json bucket,link --jq "$CHECKS_JQ" 2>/dev/null || true)"
        case "$out" in
        PASS) return 0 ;;
        FAIL:*)
            FAILED_LINKS="${out#FAIL:}"
            return 2
            ;;
        PENDING | EMPTY | "") : ;;
        esac
        if ! budget_left || [ "$(date +%s)" -ge "$deadline" ]; then
            return 3
        fi
        sleep 60
    done
}

# ONE rerun attempt of the failed jobs (Maven Central 429s are the known
# flake family). Run id comes from the check link; requires actions:write,
# granted at the workflow level. Links without a run id (commit statuses)
# simply cannot rerun.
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

# The real-mode cascade for one SAFE PR: update-branch → wait CI → (one
# rerun) → merge. Any negative outcome skips; the next scheduled run retries
# whatever survived.
process_safe() {
    local num="$1" dep="$2" from="$3" to="$4" wait_rc=0 merge_out

    if ! budget_left; then
        printf 'LEFT-BUDGET: #%s %s %s -> %s (TIME_BUDGET_MIN=%s exhausted)\n' \
            "$num" "$dep" "$from" "$to" "$TIME_BUDGET_MIN"
        skipped=$((skipped + 1))
        return 0
    fi

    # Branch protection demands an up-to-date head: fold main into the PR
    # branch (this re-runs CI). Not behind → GitHub rejects the call and the
    # existing green CI still counts; a conflict leaves the merge attempt to
    # be rejected below (dependabot rebases the branch on its own).
    if ! gh pr update-branch "$num" >/dev/null 2>&1; then
        echo "automerge: #$num branch not updated (already current, or conflict)" >&2
    fi

    if wait_checks "$num"; then
        :
    else
        wait_rc=$?
    fi
    if [ "$wait_rc" -eq 2 ]; then
        rerun_failed
        # Give the rerun time to flip the checks to pending before judging.
        sleep 30
        if wait_checks "$num"; then
            wait_rc=0
        else
            wait_rc=$?
        fi
    fi
    case "$wait_rc" in
    0) : ;;
    2)
        printf 'SKIPPED-RED-CI: #%s %s %s -> %s (still red after one rerun)\n' \
            "$num" "$dep" "$from" "$to"
        skipped=$((skipped + 1))
        return 0
        ;;
    3)
        if budget_left; then
            printf 'SKIPPED-SLOW-CI: #%s %s %s -> %s (pending beyond PER_PR_WAIT_MIN=%s)\n' \
                "$num" "$dep" "$from" "$to" "$PER_PR_WAIT_MIN"
        else
            printf 'LEFT-BUDGET: #%s %s %s -> %s (TIME_BUDGET_MIN=%s exhausted)\n' \
                "$num" "$dep" "$from" "$to" "$TIME_BUDGET_MIN"
        fi
        skipped=$((skipped + 1))
        return 0
        ;;
    esac

    # NO --admin on purpose: protection must be genuinely satisfied.
    if ! merge_out="$(gh pr merge "$num" --squash --delete-branch 2>&1)"; then
        printf 'SKIPPED-BLOCKED: #%s %s %s -> %s (merge rejected: %s)\n' \
            "$num" "$dep" "$from" "$to" "$(printf '%s' "$merge_out" | head -n 1)"
        skipped=$((skipped + 1))
        return 0
    fi
    printf 'AUTOMERGED: #%s %s %s -> %s\n' "$num" "$dep" "$from" "$to"
    merged=$((merged + 1))
    git fetch origin main >/dev/null 2>&1 || true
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

    for v in TIME_BUDGET_MIN PER_PR_WAIT_MIN; do
        [[ "${!v}" =~ ^[0-9]+$ ]] || die "$v must be a number of minutes (got '${!v}')"
    done
    BUDGET_DEADLINE=$(( $(date +%s) + TIME_BUDGET_MIN * 60 ))

    preflight
    export GH_REPO="$(repo_slug)"

    # Dependabot-authored PRs only, oldest first: merges move main, and
    # working from the oldest head keeps the cascade order stable.
    local pr_lines num title total=0 merged=0 skipped=0 line
    pr_lines="$(gh pr list --state open --limit 50 \
        --json number,title,author \
        --jq '.[] | select((.author.login // "") | test("dependabot")) | "\(.number)\t\(.title)"')" ||
        die "could not list open PRs"
    pr_lines="$(printf '%s' "$pr_lines" | sort -n)"

    while IFS= read -r line; do
        [ -n "$line" ] || continue
        num="${line%%$'\t'*}"
        title="${line#*$'\t'}"
        total=$((total + 1))
        classify_title "$title"
        case "$CLASS_VERDICT" in
        SAFE)
            if $dry_run; then
                printf 'PLANNED: #%s %s %s -> %s\n' "$num" "$CLASS_DEP" "$CLASS_FROM" "$CLASS_TO"
                merged=$((merged + 1))
            else
                process_safe "$num" "$CLASS_DEP" "$CLASS_FROM" "$CLASS_TO"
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
