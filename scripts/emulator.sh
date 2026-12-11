#!/usr/bin/env bash
# Boot the interactive preview emulator (AVD: CarCare_API36, Pixel 7 profile).
#
# Host-side by design: macOS Docker has no KVM, so the emulator runs natively.
# SDK pieces live under ~/Library/Android/sdk; AVD creation goes through the
# Docker image (no host Java needed). See README "Interactive preview".
set -euo pipefail

SDK="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
AVD_NAME="CarCare_API36"
IMAGE="system-images;android-36;google_apis;arm64-v8a"

if [ ! -x "$SDK/emulator/emulator" ] || [ ! -d "$SDK/system-images" ]; then
    echo "Emulator or system image missing under $SDK — see README 'Interactive preview'." >&2
    exit 1
fi

# The emulator validates the SDK root via platform-tools/adb. adb comes from the
# android-platform-tools cask (versioned Caskroom path — breaks on upgrade),
# so re-link it to wherever adb actually lives.
if [ ! -x "$SDK/platform-tools/adb" ]; then
    ADB_BIN="$(command -v adb || true)"
    [ -n "$ADB_BIN" ] || { echo "adb not found on PATH (brew install --cask android-platform-tools)" >&2; exit 1; }
    ln -sfn "$(dirname "$(readlink -f "$ADB_BIN")")" "$SDK/platform-tools"
fi

export ANDROID_SDK_ROOT="$SDK" ANDROID_HOME="$SDK"

if [ ! -d "$HOME/.android/avd/$AVD_NAME.avd" ]; then
    echo "==> Creating AVD $AVD_NAME via the Docker image"
    docker run --rm \
        -v "$SDK:/sdk" \
        -v "$HOME/.android:/home/builder/.android" \
        carcarehelper-build:latest \
        bash -c "echo no | /sdk/cmdline-tools/latest/bin/avdmanager create avd -n $AVD_NAME -k '$IMAGE' -d pixel_7 --force"
    # Fix container-authored metadata: host paths and literal <build>/<temp> placeholders.
    sed -i '' -e "s|/home/builder/.android/avd|$HOME/.android/avd|g" \
        -e "s|<build>|$AVD_NAME|g" "$HOME/.android/avd/$AVD_NAME.ini"
    sed -i '' -e "s|<build>|$AVD_NAME|g" \
        -e '/disk.dataPartition.path=<temp>/d' \
        "$HOME/.android/avd/$AVD_NAME.avd/config.ini" 2>/dev/null || true
fi

echo "==> Booting $AVD_NAME (window opens; first boot takes a minute or two)"
exec "$SDK/emulator/emulator" -avd "$AVD_NAME" "$@"
