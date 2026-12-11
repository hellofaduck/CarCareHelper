#!/usr/bin/env bash
# Shared environment for CarCareHelper docker pipeline scripts.
set -euo pipefail
REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT"
# arm64 = native Apple Silicon (default). Set BUILDER_ARCH=amd64 for the Rosetta fallback.
export BUILDER_ARCH="${BUILDER_ARCH:-arm64}"
# Robolectric offline mode (local-only OrbStack workaround): serve android-all
# jars from the shared gradle-cache volume instead of Robolectric's runtime
# fetcher, which is network-flaky in this VM. CI deliberately does NOT set
# this (see compose.yaml) — a fresh runner's volume would be empty and every
# Robolectric test would fail in LocalDependencyResolver.
export JAVA_TOOL_OPTIONS="${JAVA_TOOL_OPTIONS:--Drobolectric.dependency.dir=/cache/gradle/robolectric-deps}"
