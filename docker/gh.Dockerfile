# GitHub CLI container — push, issues, releases. Companion to the heavyweight
# builder image; deliberately tiny (alpine + git + gh). gh is NOT in alpine's
# apk repos, so it comes from the official release tarball, version- and
# sha256-pinned per architecture (BuildKit fills TARGETARCH: arm64 locally,
# amd64 on CI runners — bump version + BOTH checksums together on updates).
# Auth comes from GH_TOKEN (compose mounts ~/.config/carcarehelper/gh.env as
# an optional env_file — never committed).
FROM alpine:3.25

ARG GH_VERSION=2.107.0
ARG GH_ARM64_SHA256=2aa49071b5cc4665ae6f3af7d513f874fa9a648daf0aa4107f0630444ffbca1f
ARG GH_AMD64_SHA256=3ff57ee1d323cf8ccb836f8fa4e59b9490aec0ebf596478e90f2ddd796bbb270
ARG TARGETARCH

RUN case "$TARGETARCH" in \
        arm64) GH_SHA256="$GH_ARM64_SHA256" ;; \
        amd64) GH_SHA256="$GH_AMD64_SHA256" ;; \
        *) echo "unsupported TARGETARCH: $TARGETARCH" >&2; exit 1 ;; \
    esac \
    && apk add --no-cache git curl ca-certificates \
    && curl -fsSL -o /tmp/gh.tgz \
       "https://github.com/cli/cli/releases/download/v${GH_VERSION}/gh_${GH_VERSION}_linux_${TARGETARCH}.tar.gz" \
    && echo "${GH_SHA256}  /tmp/gh.tgz" | sha256sum -c - \
    && tar -xzf /tmp/gh.tgz -C /usr/local/bin --strip-components=2 \
       "gh_${GH_VERSION}_linux_${TARGETARCH}/bin/gh" \
    && rm /tmp/gh.tgz \
    && gh --version

# git refuses to operate on a repo owned by a different uid (the host user) —
# allow the mounted /workspace explicitly; gh itself needs no such tweak.
RUN git config --global --add safe.directory /workspace

# Dispatcher: `gh-entrypoint git …` runs git with gh as a per-command
# credential helper (push without persisting anything into .git/config);
# anything else goes to gh verbatim.
RUN printf '%s\n' \
        '#!/bin/sh' \
        'case "$1" in' \
        '  git) shift; exec git -c "credential.helper=!gh auth git-credential" "$@" ;;' \
        '  *) exec gh "$@" ;;' \
        'esac' \
        > /usr/local/bin/gh-entrypoint \
    && chmod +x /usr/local/bin/gh-entrypoint

ENTRYPOINT ["/usr/local/bin/gh-entrypoint"]
