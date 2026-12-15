#!/usr/bin/env bash
# GitHub operations in Docker — the host has no gh CLI (global rule: missing
# CLI → docker). Everything runs in the tiny `gh` compose service (alpine +
# git + gh); the repo is mounted at /workspace.
#
# Usage:
#   scripts/gh.sh push                       # git push origin HEAD (token auth)
#   scripts/gh.sh git <git-cmd>              # git in-container, gh credentials
#   scripts/gh.sh <any gh command>           # passthrough (issue, release, …)
#
# Push gate (docs/PRIVACY-HYGIENE.md §3): any command that pushes (word
# "push" among the args) first runs scripts/sanitize-check.sh and is refused
# if it reports findings. Force flags (--force / -f / --force-with-lease)
# additionally require SANITIZE_ALLOW_FORCE=1 — owner approval only.
#
# One-time auth — put a PAT into a file OUTSIDE the repo (never committed;
# compose mounts it as an optional env_file):
#   mkdir -p ~/.config/carcarehelper
#   printf 'GH_TOKEN=<your PAT>\n' > ~/.config/carcarehelper/gh.env
#   chmod 600 ~/.config/carcarehelper/gh.env
set -euo pipefail
cd "$(dirname "$0")/.."

if [ "${1:-}" = "push" ]; then
  set -- git push origin HEAD
fi

# Push gate: sanitize before anything leaves the machine (before the token
# check on purpose — refusals must not depend on auth state).
is_push=0
force_flag=0
for arg in "$@"; do
  case " $arg " in
    *" push "*) is_push=1 ;;
    *" -f "*) force_flag=1 ;;
  esac
  case "$arg" in
    *--force*) force_flag=1 ;;
  esac
done

if [ "$is_push" -eq 1 ]; then
  if [ "$force_flag" -eq 1 ] && [ "${SANITIZE_ALLOW_FORCE:-0}" != "1" ]; then
    echo "scripts/gh.sh: force push requires owner approval; set SANITIZE_ALLOW_FORCE=1 after explicit confirmation" >&2
    exit 1
  fi
  echo "==> sanitize gate (docs/PRIVACY-HYGIENE.md §3)"
  if ! scripts/sanitize-check.sh; then
    echo "scripts/gh.sh: push refused — sanitize-check reported problems above" >&2
    exit 1
  fi
fi

if [ -z "${GH_TOKEN:-}" ] && [ ! -f "${HOME}/.config/carcarehelper/gh.env" ]; then
  echo "scripts/gh.sh: no GH_TOKEN found. One-time setup:" >&2
  echo "  mkdir -p ~/.config/carcarehelper" >&2
  echo "  printf 'GH_TOKEN=<your PAT>\n' > ~/.config/carcarehelper/gh.env" >&2
  echo "  chmod 600 ~/.config/carcarehelper/gh.env" >&2
  exit 2
fi

# Host-side gate above is authoritative; in-container git must not run the
# bash pre-push hook (alpine has no bash — env: can't execute 'bash' would
# abort the push). GIT_CONFIG_* env config overrides the repo-local
# core.hooksPath=.githooks with an empty value for every git command in the
# container; argv passes through untouched.
exec docker compose run --rm \
  -e GIT_CONFIG_COUNT=1 \
  -e GIT_CONFIG_KEY_0=core.hooksPath \
  -e GIT_CONFIG_VALUE_0= \
  gh "$@"
