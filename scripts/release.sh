#!/usr/bin/env bash
# Release tooling for the GitHub Releases distribution channel
# (docs/PUBLISHING.md "Auto-update" contracts).
#
# Subcommands:
#   init              Generate the release keystore + keystore.properties (one-time,
#                     INSIDE Docker via keytool; never committed — .gitignore).
#   bump <X.Y.Z>      Bump versionName/versionCode, regenerate Version.xcconfig,
#                     commit "chore(release): vX.Y.Z" and tag vX.Y.Z (annotated).
#   gate              Read-only routing for the weekly automation: verdict
#                     RELEASE_CANDIDATE iff EVERY commit since the latest tag
#                     is a dependency bump. Always exit 0 — a routing
#                     decision, not an error (release.yml schedule/dispatch).
#   auto-bump         Gate first (NO-RELEASE → print it, touch nothing), then
#                     bump to the next patch of the latest tag via the same
#                     machinery as bump. Prints RELEASE_TAG=vX.Y.Z as the
#                     LAST line (the release workflow parses exactly that).
#   verify-tag        CI gate: exit 0 iff latest v* tag == app versionName.
#
# Flags for bump: --no-tag (skip tag creation), --no-commit (skip commit AND tag;
# testing/dry-run only — revert with git checkout).
set -euo pipefail
source "$(dirname "$0")/env.sh"

KEYSTORE_FILE="release/carcarehelper-release.jks"
KEYSTORE_PROPS="release/keystore.properties"
KEY_ALIAS="carcarehelper"
# Dockerfile pins the image; keytool ships with its JDK 21.
RELEASE_IMAGE_NOTE="keytool runs inside the builder container (compose service: shell)"

usage() {
    echo "usage: release.sh init | bump <X.Y.Z> [--no-tag] [--no-commit] | gate | auto-bump | verify-tag" >&2
    exit 2
}

app_version() {
    sed -n 's/.*versionName = "\([^"]*\)".*/\1/p' app/build.gradle.kts | head -1
}

die() {
    echo "release: $*" >&2
    exit 1
}

cmd_init() {
    if [ -e "$KEYSTORE_FILE" ] || [ -e "$KEYSTORE_PROPS" ]; then
        die "$KEYSTORE_FILE / $KEYSTORE_PROPS already exist — refusing to overwrite. \
Delete release/ first only if you fully understand that the old key can NEVER be recovered \
(updates install only over APKs signed with the same key, docs/PUBLISHING.md)."
    fi
    command -v openssl >/dev/null 2>&1 || die "openssl not found on host"

    mkdir -p release
    umask 177
    # [A-Za-z0-9] only: safe for .properties values and CI secrets verbatim.
    # ONE password for store AND key: PKCS12 keystores do not support different
    # store/key passwords (keytool silently ignores -keypass), and AGP reads the
    # key entry with keyPassword — a mismatch fails decryption at signing time.
    RELEASE_PASSWORD="$(openssl rand -base64 24 | tr -d '/+=')"
    [ -n "$RELEASE_PASSWORD" ] || die "password generation failed"

    # keytool inside Docker (AGENTS.md rule 1). Passwords travel as container env,
    # not as host-visible argv or shell history.
    docker compose run --rm \
        -e CCH_PASSWORD="$RELEASE_PASSWORD" \
        shell bash -c '
            set -euo pipefail
            keytool -genkeypair -v \
                -keystore release/carcarehelper-release.jks \
                -storetype PKCS12 -storepass "$CCH_PASSWORD" \
                -alias carcarehelper \
                -keyalg RSA -keysize 4096 -validity 36500 \
                -dname "CN=CarCareHelper Release, OU=Release, O=CarCareHelper" \
                >/dev/null
            echo "---- certificate fingerprint (keep for your records) ----"
            keytool -list -keystore release/carcarehelper-release.jks \
                -storepass "$CCH_PASSWORD" \
                | grep -A1 "carcarehelper"
        '
    [ -f "$KEYSTORE_FILE" ] || die "keystore was not created — see container output above"

    cat >"$KEYSTORE_PROPS" <<EOF
# storeFile is resolved by app/build.gradle.kts against the repo root.
# PKCS12: storePassword and keyPassword are intentionally the same value.
storeFile=release/carcarehelper-release.jks
storePassword=$RELEASE_PASSWORD
keyAlias=$KEY_ALIAS
keyPassword=$RELEASE_PASSWORD
EOF
    chmod 600 "$KEYSTORE_FILE" "$KEYSTORE_PROPS" 2>/dev/null || true

    echo
    echo "======================================================================="
    echo " ONE-TIME SETUP SUMMARY (this is the ONLY time this reminder prints)"
    echo "======================================================================="
    echo " Keystore:       $KEYSTORE_FILE"
    echo " Properties:     $KEYSTORE_PROPS (storePassword/keyPassword inside —"
    echo "                 deliberately NOT printed here)"
    echo
    echo " Back this up NOW (password manager + offline storage). If the key is"
    echo " lost, the app can never be updated on devices that installed any"
    echo " release signed with it."
    echo
    echo " GitHub release secrets (repo Settings -> Secrets and variables ->"
    echo " Actions), needed before the first tagged release:"
    echo "   KEYSTORE_BASE64 = base64 of $KEYSTORE_FILE:"
    echo "   ---------------------- copy below ----------------------"
    base64 <"$KEYSTORE_FILE" | tr -d '\n'
    echo
    echo "   ---------------------- copy above ----------------------"
    echo "   KEYSTORE_PASSWORD = value of storePassword in $KEYSTORE_PROPS"
    echo "   KEY_ALIAS         = $KEY_ALIAS"
    echo "   KEY_PASSWORD      = value of keyPassword in $KEYSTORE_PROPS"
    echo "======================================================================="
}

# ONE implementation of the bump mechanics — awk gradle edit, xcconfig regen,
# release commit, annotated tag — shared by the manual `bump` and the
# automated `auto-bump` so the two paths cannot drift apart (the updater's
# contracts parse exactly what this produces).
perform_bump() {
    local version="$1" do_tag="$2" do_commit="$3"
    local major minor patch code current

    if ! [[ "$version" =~ ^([0-9]+)\.([0-9]+)\.([0-9]+)$ ]]; then
        die "not a plain semver X.Y.Z: '$version' (docs/PUBLISHING.md Versioning)"
    fi
    major=${BASH_REMATCH[1]}
    minor=${BASH_REMATCH[2]}
    patch=${BASH_REMATCH[3]}
    code=$((major * 10000 + minor * 100 + patch))
    ((code <= 2100000000)) || die "versionCode overflow: $code"

    current="$(app_version)"
    [ -n "$current" ] || die "could not read versionName from app/build.gradle.kts"

    if $do_commit && [ -n "$(git status --porcelain)" ]; then
        die "working tree not clean — bump commits with git commit -am, so it \
refuses to sweep unrelated changes into the release commit (commit/stash first, \
or use --no-commit for a dry run)"
    fi

    # Portable (BSD+GNU) in-place edit via awk: keep the rest of the file untouched.
    awk -v name="$version" -v code="$code" '
        /versionCode = / { sub(/versionCode = [0-9]+/, "versionCode = " code) }
        /versionName = / { sub(/versionName = "[^"]*"/, "versionName = \"" name "\"") }
        { print }
    ' app/build.gradle.kts >app/build.gradle.kts.tmp
    mv app/build.gradle.kts.tmp app/build.gradle.kts

    "$REPO_ROOT/scripts/gen-version.sh"

    if $do_commit; then
        git commit -am "chore(release): v$version" >/dev/null
        if $do_tag; then
            git rev-parse -q --verify "refs/tags/v$version" >/dev/null \
                && die "tag v$version already exists"
            git tag -a "v$version" -m "CarCareHelper v$version"
            echo "release: committed and tagged v$version (versionCode $code)"
        else
            echo "release: committed (no tag, --no-tag)"
        fi
    else
        echo "release: DRY RUN (no commit, no tag) — version set to $version (versionCode $code)"
        echo "release: revert with: git checkout -- app/build.gradle.kts ios/Version.xcconfig"
    fi
}

cmd_bump() {
    local version="$1" do_tag do_commit
    do_tag=true
    do_commit=true
    shift
    while [ $# -gt 0 ]; do
        case "$1" in
            --no-tag) do_tag=false ;;
            --no-commit)
                do_commit=false
                do_tag=false # a tag must point at the bump commit; dry-run skips both
                ;;
            *) usage ;;
        esac
        shift
    done

    perform_bump "$version" "$do_tag" "$do_commit"
    # The push hint is manual-path only — auto-bump is pushed by the workflow.
    if $do_commit && $do_tag; then
        echo "release: push with: git push && git push origin v$version"
    fi
}

# Routing gate for the weekly automation (release.yml schedule/dispatch):
# ship a release automatically ONLY when every commit since the latest tag is
# a dependency bump — anything else (a fix, a feature, docs) needs a
# deliberate `scripts/release.sh bump`. Read-only and never fatal: a routing
# decision, not an error. On success sets GATE_LINE (verdict) and
# GATE_LATEST (baseline tag); on NO-RELEASE only GATE_LINE.
gate_state() {
    GATE_LINE=""
    GATE_LATEST=""
    local latest range
    latest="$(git describe --tags --abbrev=0 --match 'v*.*.*' 2>/dev/null)" ||
        die "no v*.*.* tag reachable from HEAD — the release gate needs a baseline tag"
    range="$(git log --oneline "$latest..HEAD")"
    if [ -z "$range" ]; then
        GATE_LINE="NO-RELEASE: no commits since $latest"
        return 1
    fi
    if printf '%s\n' "$range" | grep -Evq '^build\(deps\): [Bb]ump |^chore\(deps\): '; then
        GATE_LINE="NO-RELEASE: unreleased non-dependency commits present (run scripts/release.sh bump manually)"
        return 1
    fi
    GATE_LINE="RELEASE_CANDIDATE: $(printf '%s\n' "$range" | wc -l | tr -d ' ') dependency commits since $latest"
    GATE_LATEST="$latest"
    return 0
}

cmd_gate() {
    [ $# -eq 0 ] || usage
    local rc=0
    gate_state || rc=$?
    echo "$GATE_LINE"
    # exit 0 in ALL cases — callers treat this as routing, not as failure.
    return 0
}

cmd_auto_bump() {
    [ $# -eq 0 ] || usage
    local rc=0 latest next
    gate_state || rc=$?
    if [ "$rc" -ne 0 ]; then
        echo "$GATE_LINE"
        return 0 # NO-RELEASE: touch nothing — the workflow logs this and skips
    fi
    # Auto-releases are patch-only: X.Y.(Z+1) on top of the gate baseline.
    latest="$GATE_LATEST"
    [[ "${latest#v}" =~ ^([0-9]+)\.([0-9]+)\.([0-9]+)$ ]] ||
        die "latest tag $latest is not plain X.Y.Z — auto-bump routes patch releases only"
    next="${BASH_REMATCH[1]}.${BASH_REMATCH[2]}.$((BASH_REMATCH[3] + 1))"
    echo "release: auto-bump candidate — $next from $latest"
    perform_bump "$next" true true
    # Must stay the LAST line — the release workflow parses exactly this.
    echo "RELEASE_TAG=v$next"
}

cmd_verify_tag() {
    local version tag
    version="$(app_version)"
    [ -n "$version" ] || die "could not read versionName from app/build.gradle.kts"
    tag="$(git describe --tags --abbrev=0 --match 'v*.*.*' 2>/dev/null)" ||
        die "no v*.*.* tag reachable from HEAD — release gates on a version tag"
    if [ "$tag" = "v$version" ]; then
        echo "release: tag gate OK ($tag == v$version)"
    else
        echo "release: TAG MISMATCH — latest tag $tag != app version v$version" >&2
        exit 1
    fi
}

case "${1:-}" in
    init) shift; cmd_init "$@" ;;
    bump) shift; [ $# -ge 1 ] || usage; cmd_bump "$@" ;;
    gate) shift; cmd_gate "$@" ;;
    auto-bump) shift; cmd_auto_bump "$@" ;;
    verify-tag) shift; cmd_verify_tag "$@" ;;
    *) usage ;;
esac
