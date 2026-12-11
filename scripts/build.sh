#!/usr/bin/env bash
source "$(dirname "$0")/env.sh"
exec docker compose run --rm build
