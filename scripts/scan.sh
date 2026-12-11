#!/usr/bin/env bash
source "$(dirname "$0")/env.sh"
docker compose run --rm scan-secrets
docker compose run --rm scan-deps
