#!/usr/bin/env bash
# Kotlin/Native verification for :shared — HOST script.
# 1) iosSimulatorArm64Test — runs commonTest on the simulator target;
# 2) compileKotlinIosArm64 — compile + KSP codegen (Room _Impl) for the
#    device target; device tests would need a runner, compile is the gate.
#
# WHY HOST: Kotlin/Native Apple targets cannot build inside the linux Docker
# image (no Apple toolchain), so this is the one deliberate exception to the
# "everything in Docker" rule (AGENTS.md rule 1, docs/ios-port.md §8.3).
# Everything that CAN run in Docker still must — see scripts/check.sh.
#
# WHY LOCK: several agent worktrees share this macOS host and ~/.konan plus
# the simulator runtime; parallel gradle/Kotlin processes race on them. The
# mkdir-lock /tmp/cch-ios-lock serializes ios-*.sh runs the same way
# /tmp/cch-build-lock serializes Docker builds (stale-lock stealing included).
set -euo pipefail
REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT"

LOCK_DIR="/tmp/cch-ios-lock"
LOCK_WAIT_SECONDS=1800 # 30 min: a cold first K/N build is slow; wait, don't race

JAVA_HOME="/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home"

fail() {
    echo "ios-test: $*" >&2
    echo "IOS_TEST_EXIT=1"
    exit 1
}

# --- JDK 21 (same major as the Docker builder image) -------------------------
[ -x "$JAVA_HOME/bin/java" ] || fail "JAVA_HOME missing: $JAVA_HOME"
"$JAVA_HOME/bin/java" -version >/dev/null 2>&1 || fail "java -version failed under $JAVA_HOME"
export JAVA_HOME

# --- host lock ---------------------------------------------------------------
lock_alive() {
    local owner
    owner="$(cat "$LOCK_DIR/owner" 2>/dev/null || true)"
    # Owner process still running, or orphaned but gradle/kotlin work in flight.
    if [ -n "$owner" ] && kill -0 "$owner" 2>/dev/null; then
        return 0
    fi
    if pgrep -f 'gradle|kotlin' >/dev/null 2>&1; then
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
        echo "ios-test: stealing stale lock $LOCK_DIR" >&2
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
echo "ios-test: lock acquired (pid $$)"

# --- gradle ------------------------------------------------------------------
echo "==> :shared:iosSimulatorArm64Test + :shared:compileKotlinIosArm64 (host, no daemon)"
rc=0
./gradlew --no-daemon :shared:iosSimulatorArm64Test :shared:compileKotlinIosArm64 || rc=$?
echo "IOS_TEST_EXIT=$rc"
exit "$rc"
