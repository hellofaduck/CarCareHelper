#!/usr/bin/env bash
# Install the debug APK on a connected device/emulator and launch it.
# NOTE: deliberately uses the HOST adb (device operation, not a build step —
# the APK itself was produced inside Docker). Requires adb on PATH.
source "$(dirname "$0")/env.sh"

# Single-variant build: assembleDebug produces exactly one debug APK.
APK="app/build/outputs/apk/debug/app-debug.apk"
ADB="${ADB:-adb}"

if ! command -v "$ADB" >/dev/null 2>&1; then
    echo "adb not found. Install platform-tools (brew install android-platform-tools)" >&2
    exit 1
fi
if [ ! -f "$APK" ]; then
    echo "APK not built yet — running docker build first..." >&2
    "$REPO_ROOT/scripts/build.sh"
fi

"$ADB" install -r "$APK"
"$ADB" shell am start -n com.carcarehelper.app/.MainActivity
