#!/usr/bin/env bash
# Shared environment for CarCareHelper docker pipeline scripts.
set -euo pipefail
REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT"
# arm64 = native Apple Silicon (default). Set BUILDER_ARCH=amd64 for the Rosetta fallback.
export BUILDER_ARCH="${BUILDER_ARCH:-arm64}"
