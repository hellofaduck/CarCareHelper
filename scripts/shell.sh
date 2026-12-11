#!/usr/bin/env bash
# Interactive shell inside the builder container (debugging, one-off gradle tasks).
source "$(dirname "$0")/env.sh"
exec docker compose run --rm shell
