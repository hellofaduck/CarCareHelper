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

if [ -z "${GH_TOKEN:-}" ] && [ ! -f "${HOME}/.config/carcarehelper/gh.env" ]; then
  echo "scripts/gh.sh: no GH_TOKEN found. One-time setup:" >&2
  echo "  mkdir -p ~/.config/carcarehelper" >&2
  echo "  printf 'GH_TOKEN=<your PAT>\n' > ~/.config/carcarehelper/gh.env" >&2
  echo "  chmod 600 ~/.config/carcarehelper/gh.env" >&2
  exit 2
fi

exec docker compose run --rm gh "$@"
