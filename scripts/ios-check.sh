#!/usr/bin/env bash
# Full iOS quality gate — HOST script: ios-build.sh (build for simulator)
# plus the Swift Testing unit-test target (xcodebuild test). The counterpart
# of the Docker scripts/check.sh for the iOS side of the monorepo.
set -euo pipefail
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

# ios-build.sh already takes the host lock and sets JAVA_HOME; run the build
# part through it, then reuse its generated project for the test run.
"$SCRIPT_DIR/ios-build.sh" || {
    echo "IOS_CHECK_EXIT=1"
    exit 1
}

cd "$(cd "$SCRIPT_DIR/.." && pwd)/ios"
SIMULATOR="${IOS_SIMULATOR:-iPhone 18 Pro}"
rc=0
xcodebuild \
    -project CarCareHelper.xcodeproj \
    -scheme CarCareHelper \
    -destination "platform=iOS Simulator,name=$SIMULATOR" \
    -derivedDataPath DerivedData \
    test \
    || rc=$?
echo "IOS_CHECK_EXIT=$rc"
exit "$rc"
