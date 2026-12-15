#!/usr/bin/env bash
# Privacy sanitize gate — keeps personal data and private business context out
# of the public repo. Runs before every push (scripts/gh.sh gate and
# .githooks/pre-push) and on demand (docs/PRIVACY-HYGIENE.md §3–§4).
#
# Usage:
#   scripts/sanitize-check.sh                  # scan tracked files of the HEAD tree
#   scripts/sanitize-check.sh --worktree       # scan tracked files of the working tree (local testing / pre-commit)
#   scripts/sanitize-check.sh --range A..B     # additionally scan lines added by commits in A..B
#   scripts/sanitize-check.sh --worktree --range A..B
#
# Exit codes: 0 = clean; 1 = findings (do not push); 2 = usage / config error.
#
# Checks:
#   a) generic PII (case-insensitive): personal-email domains, real-looking RU
#      phone numbers — the demo placeholder +7 900 000-00-00 (any line with
#      000-00-00) is allowlisted;
#   b) local denylist docs-private/sanitize-denylist.txt: one extended regex
#      per line, '#' comments ignored (example: scripts/sanitize-denylist.example).
#      The file is deliberately NOT committed — missing it is an info, not an error;
#   c) documented exceptions: matches of the operator-name pattern in
#      docs/store-listing.md and website/privacy.html are public by design;
#   d) forbidden tracked paths: docs-private/, .zcode/plans/, .claude/,
#      release/, root *.csv, *.jks, keystore.properties, .env.
set -euo pipefail
cd "$(dirname "$0")/.."

# If the environment has no locale, pick a UTF-8 one so Cyrillic denylist
# patterns match case-insensitively. Never override an existing locale.
if [ -z "${LC_ALL:-}${LC_CTYPE:-}${LANG:-}" ]; then
  if locale -a 2>/dev/null | grep -qiE '^C\.UTF-?8$'; then
    export LC_ALL=C.UTF-8
  elif locale -a 2>/dev/null | grep -qiE '^en_US\.UTF-?8$'; then
    export LC_ALL=en_US.UTF-8
  fi
fi

usage() {
  echo "usage: scripts/sanitize-check.sh [--range <rev-range>] [--worktree]" >&2
  echo "  no flags    : scan tracked files of the HEAD tree" >&2
  echo "  --worktree  : scan tracked files of the working tree" >&2
  echo "  --range A..B: additionally scan lines added by commits in A..B" >&2
}

range=''
worktree=0
while [ "$#" -gt 0 ]; do
  case "$1" in
    --range)
      if [ "$#" -lt 2 ]; then
        echo "sanitize-check: --range requires a <rev-range> argument" >&2
        usage
        exit 2
      fi
      range=$2
      shift 2
      ;;
    --range=*)
      range=${1#--range=}
      shift
      ;;
    --worktree)
      worktree=1
      shift
      ;;
    *)
      echo "sanitize-check: unknown argument: $1" >&2
      usage
      exit 2
      ;;
  esac
done

tmp="$(mktemp -d "${TMPDIR:-/tmp}/sanitize-check.XXXXXX")"
trap 'rm -rf "$tmp"' EXIT

RE_EMAIL='[[:alnum:]._%+-]+@(gmail|yahoo|yandex|(mail|inbox|bk|list)\.ru|icloud\.com|proton\.me|protonmail\.com|outlook\.(com|ru)|hotmail\.com)'
RE_PHONE='\+7[ -]?[0-9(][0-9) -]{9,14}'
PHONE_PLACEHOLDER='000-00-00'
RE_FORBIDDEN_PATH='(^docs-private/|^\.zcode/plans/|^\.claude/|^release/|^[^/]+\.csv$|\.jks$|keystore\.properties$|^\.env$)'
DENYLIST='docs-private/sanitize-denylist.txt'

# Documented exceptions (docs/PRIVACY-HYGIENE.md §3): denylist pattern ->
# files where the match is public by design (operator name in the store
# listing copyright line and in the privacy policy; the build-time signing
# team id in the Xcode project config). Extend only together with an
# explicit note in PRIVACY-HYGIENE.md.
# The registry quotes its own patterns verbatim, so the table below matches
# its lines: a mention of an excepted pattern inside this registry is not a
# leak (otherwise the team id — a bare token, unlike \b-wrapped numa — would
# permanently trip this very script).
pattern_is_excepted() { # $1=pattern $2=file -> 0 if allowed there
  case "$1" in
    '\bnuma\b' | 'HK97KTV42V') ;;
    *) return 1 ;;
  esac
  [ "$2" = scripts/sanitize-check.sh ] && return 0
  case "$1" in
    '\bnuma\b')
      case "$2" in
        docs/store-listing.md | website/privacy.html) return 0 ;;
      esac
      ;;
    'HK97KTV42V')
      case "$2" in
        ios/project.yml) return 0 ;;
      esac
      ;;
  esac
  return 1
}

findings=0
allowed_info=0
deny_patterns=0

# Dump once: $tmp/lines = "file:line:text" for every line of every tracked
# text file of the scanned base (git grep -I skips binaries). The actual
# matching uses the host grep: git grep's regex has no \b support on macOS
# (BSD regex), while the host grep works with \b and UTF-8 on both BSD and
# GNU. Patterns match the whole "file:line:text" line, so a leaky path counts
# as a finding too — fine for a guardrail.
if [ "$worktree" -eq 1 ]; then
  git grep -nI -e '' -- . > "$tmp/lines" || true
else
  git grep -nI -e '' HEAD -- . 2>/dev/null | sed 's/^HEAD://' > "$tmp/lines" || true
fi

# match_pattern PATTERN — fill $tmp/m.base ("file:line:text") with matches from
# the scanned base and, when --range is set, $tmp/m.range with matches from
# the added lines. grep exit >= 2 (e.g. bad denylist ERE) is fatal.
match_pattern() {
  local pat="$1" rc=0
  grep -nIi -E -e "$pat" "$tmp/lines" > "$tmp/m.raw" 2>"$tmp/m.err" || rc=$?
  if [ "$rc" -ge 2 ]; then
    echo "sanitize-check: regex error for [$pat]: $(cat "$tmp/m.err")" >&2
    exit 2
  fi
  # grep -n prefixes its own line number within the dump; strip it back off.
  sed 's/^[0-9]*://' "$tmp/m.raw" > "$tmp/m.base"

  : > "$tmp/m.range"
  if [ -n "$range" ]; then
    rc=0
    grep -nIi -E -e "$pat" "$tmp/added" > "$tmp/m.raw" 2>"$tmp/m.err" || rc=$?
    if [ "$rc" -ge 2 ]; then
      echo "sanitize-check: regex error for [$pat]: $(cat "$tmp/m.err")" >&2
      exit 2
    fi
    sed 's/^[0-9]*://' "$tmp/m.raw" > "$tmp/m.range"
  fi
}

# drop_placeholder_phone — stdin/stdout over "file:line:text" lines: drop
# lines whose text contains the demo placeholder (000-00-00).
drop_placeholder_phone() {
  awk -v ph="$PHONE_PLACEHOLDER" '
    {
      i = index($0, ":"); r = substr($0, i + 1)
      j = index(r, ":"); t = substr(r, j + 1)
      if (index(t, ph) > 0) next
      print
    }'
}

# emit_line PATTERN "file:line:text" — print one finding or an
# allowed-by-exception info line; updates the counters.
emit_line() {
  local pat="$1" line="$2" file lineno text
  file=${line%%:*}
  lineno=${line#*:}
  lineno=${lineno%%:*}
  text=${line#*:*:}
  if pattern_is_excepted "$pat" "$file"; then
    echo "info: allowed by exception [$pat]: $file:$lineno: $text"
    allowed_info=$((allowed_info + 1))
    return
  fi
  findings=$((findings + 1))
  echo "$file:$lineno: $text"
}

# emit_matches PATTERN — print findings from $tmp/m.base and $tmp/m.range.
emit_matches() {
  local pat="$1" line
  if [ -s "$tmp/m.base" ]; then
    while IFS= read -r line; do
      [ -n "$line" ] && emit_line "$pat" "$line"
    done < "$tmp/m.base"
  fi
  if [ -s "$tmp/m.range" ]; then
    echo "-- lines added in $range:"
    while IFS= read -r line; do
      [ -n "$line" ] && emit_line "$pat" "$line"
    done < "$tmp/m.range"
  fi
}

if [ "$worktree" -eq 1 ]; then
  echo "==> sanitize-check: scanning tracked files of the working tree"
else
  echo "==> sanitize-check: scanning tracked files of the HEAD tree"
fi
if [ -n "$range" ]; then
  echo "==> sanitize-check: plus lines added in $range"
fi

# Build the added-lines file ("file:line:text") for the range scan by tracking
# hunk headers (a small awk state machine: '+++' sets the file, '@@ ...+N...'
# sets the new-file line counter).
if [ -n "$range" ]; then
  if ! git diff --no-color "$range" > "$tmp/diff" 2>"$tmp/diff.err"; then
    echo "sanitize-check: bad --range '$range': $(cat "$tmp/diff.err")" >&2
    usage
    exit 2
  fi
  awk '
    /^diff --git / { next }
    /^\+\+\+ / {
      f = substr($0, 7)            # strip "+++ b/"
      sub(/^b\//, "", f)
      gsub(/^"|"$/, "", f)
      next
    }
    /^@@ / {
      if (match($0, /\+[0-9]+/)) { # first +N after "@@ -a,b " is the new start
        n = substr($0, RSTART + 1, RLENGTH - 1) + 0
      }
      next
    }
    /^\+/ { print f ":" n ":" substr($0, 2); n++; next }
    /^-/  { next }
    /^ /  { n++; next }
  ' "$tmp/diff" > "$tmp/added"
fi

pii_f=0
deny_f=0
path_f=0

echo "==> [1/4] generic PII: personal emails"
match_pattern "$RE_EMAIL"
emit_matches "$RE_EMAIL"
pii_f=$findings

echo "==> [2/4] generic PII: RU phone numbers (placeholder $PHONE_PLACEHOLDER allowed)"
match_pattern "$RE_PHONE"
drop_placeholder_phone < "$tmp/m.base" > "$tmp/m.f" && mv "$tmp/m.f" "$tmp/m.base"
drop_placeholder_phone < "$tmp/m.range" > "$tmp/m.f" && mv "$tmp/m.f" "$tmp/m.range"
emit_matches "$RE_PHONE"
pii_f=$findings

echo "==> [3/4] local denylist ($DENYLIST)"
if [ -f "$DENYLIST" ]; then
  while IFS= read -r raw || [ -n "$raw" ]; do
    pat=${raw%$'\r'}
    case $pat in
      '' | '#'*) continue ;;
    esac
    deny_patterns=$((deny_patterns + 1))
    match_pattern "$pat"
    emit_matches "$pat"
  done < "$DENYLIST"
else
  echo "info: no local denylist at $DENYLIST (copy scripts/sanitize-denylist.example) — repo-specific patterns not checked"
fi
deny_f=$((findings - pii_f))

echo "==> [4/4] forbidden tracked paths"
if [ "$worktree" -eq 1 ]; then
  git ls-files > "$tmp/paths"
else
  git ls-tree -r --name-only HEAD > "$tmp/paths"
fi
grep -E "$RE_FORBIDDEN_PATH" "$tmp/paths" > "$tmp/path.hits" || true
while IFS= read -r p; do
  [ -n "$p" ] || continue
  findings=$((findings + 1))
  path_f=$((path_f + 1))
  echo "$p"
  echo "      -> forbidden path: remove from git (git rm -r --cached '$p') and keep it local (.gitignore covers it)"
done < "$tmp/path.hits"

echo "==> sanitize summary: findings=$findings (generic PII: $pii_f, denylist: $deny_f, forbidden paths: $path_f); denylist patterns: $deny_patterns; allowed-by-exception lines: $allowed_info"

if [ "$findings" -eq 0 ]; then
  echo "==> OK: sanitize-check clean"
  exit 0
fi

cat <<'EOF'
==> FAIL: sanitize-check found leaks — do not push.
What to do:
  - Personal emails / real phone numbers: scrub them, or move the file to
    docs-private/ (gitignored). Demo values must follow docs/PRIVACY-HYGIENE.md §2
    (placeholder phone +7 900 000-00-00 is allowed).
  - Denylist hits: repo-specific private context — scrub it, or adjust the local
    denylist (docs-private/sanitize-denylist.txt, format: scripts/sanitize-denylist.example).
  - Forbidden paths: keep local-only (git rm -r --cached) — .gitignore already covers them.
  - Something really is public by design? Add a documented exception in this script
    (pattern_is_excepted) together with a note in docs/PRIVACY-HYGIENE.md.
  Already committed? See docs/PRIVACY-HYGIENE.md §6 and git log --all --oneline -- <path>.
EOF
exit 1
