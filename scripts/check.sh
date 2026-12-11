#!/usr/bin/env bash
# Full quality pipeline: build -> test -> lint -> security scans. Fail-fast.
source "$(dirname "$0")/env.sh"
echo "==> [1/5] build"
docker compose run --rm build
echo "==> [2/5] test"
docker compose run --rm test
echo "==> [3/5] lint"
docker compose run --rm lint
echo "==> [4/5] scan secrets"
docker compose run --rm scan-secrets
echo "==> [5/5] scan dependencies"
docker compose run --rm scan-deps
echo "==> OK: full pipeline green"
