#!/usr/bin/env bash
# Build the signed release APK in Docker and verify zip alignment + signature
# (zipalign -c / apksigner, same container). Requires release/keystore.properties
# — see scripts/release.sh init. zipalign/apksigner are x86_64-only SDK binaries:
# on Apple Silicon use BUILDER_ARCH=amd64 (docs/PUBLISHING.md).
source "$(dirname "$0")/env.sh"
exec docker compose run --rm release
