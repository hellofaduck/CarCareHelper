#!/usr/bin/env bash
# Build the iOS app for the simulator — HOST script (AGENTS.md rule 1
# exception: Kotlin/Native + Xcode cannot run inside the linux Docker image).
# Pipeline: version sync from Gradle -> xcodegen -> xcodebuild. The Xcode
# pre-build phase invokes :shared:embedAndSignAppleFrameworkForXcode (direct
# integration, docs/ios-port.md §10 practice 2), so the Kotlin framework is
# rebuilt as part of the Xcode build itself.
#
# Same host lock as scripts/ios-test.sh: agent worktrees share ~/.konan and
# the simulator runtime, so ios-*.sh runs are serialized.
set -euo pipefail
REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT"

LOCK_DIR="/tmp/cch-ios-lock"
LOCK_WAIT_SECONDS=1800

JAVA_HOME="/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home"

fail() {
    echo "ios-build: $*" >&2
    echo "IOS_BUILD_EXIT=1"
    exit 1
}

[ -x "$JAVA_HOME/bin/java" ] || fail "JAVA_HOME missing: $JAVA_HOME"
export JAVA_HOME

# --- host lock (mirror of scripts/ios-test.sh) --------------------------------
lock_alive() {
    local owner
    owner="$(cat "$LOCK_DIR/owner" 2>/dev/null || true)"
    if [ -n "$owner" ] && kill -0 "$owner" 2>/dev/null; then
        return 0
    fi
    if pgrep -f 'gradle|kotlin|xcodebuild' >/dev/null 2>&1; then
        return 0
    fi
    return 1 # stale
}

waited=0
while true; do
    if mkdir "$LOCK_DIR" 2>/dev/null; then
        echo "$$" >"$LOCK_DIR/owner"
        break
    fi
    if ! lock_alive; then
        echo "ios-build: stealing stale lock $LOCK_DIR" >&2
        rm -rf "$LOCK_DIR"
        continue
    fi
    if [ "$waited" -ge "$LOCK_WAIT_SECONDS" ]; then
        fail "lock $LOCK_DIR held by another run for ${waited}s — giving up"
    fi
    sleep 15
    waited=$((waited + 15))
done
trap 'rm -rf "$LOCK_DIR"' EXIT
trap 'rm -rf "$LOCK_DIR"; exit 130' INT TERM
echo "ios-build: lock acquired (pid $$)"

# --- version sync: versionName/versionCode -> Version.xcconfig (§10.3) -------
# Logic lives in scripts/gen-version.sh (reused by scripts/release.sh bump);
# output is byte-identical to the former inline sed block.
"$REPO_ROOT/scripts/gen-version.sh" || fail "version sync failed"

# --- xcodegen ------------------------------------------------------------------
cd ios
xcodegen generate || fail "xcodegen generate failed"

# --- xcodebuild ----------------------------------------------------------------
SIMULATOR="${IOS_SIMULATOR:-iPhone 18 Pro}"
rc=0
xcodebuild \
    -project CarCareHelper.xcodeproj \
    -scheme CarCareHelper \
    -destination "platform=iOS Simulator,name=$SIMULATOR" \
    -derivedDataPath DerivedData \
    build \
    || rc=$?
echo "IOS_BUILD_EXIT=$rc"
exit "$rc"
