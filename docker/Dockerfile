# CarCareHelper builder image: JDK 21 + Android SDK + security scanners.
#
# Native arm64 (Apple Silicon) is the default — AGP >= 9.5 ships linux_arm64
# build tools. To fall back to x86-64 emulation (Rosetta): BUILDER_ARCH=amd64
FROM eclipse-temurin:21-jdk

ARG TARGETARCH
ARG CMDLINE_TOOLS_BUILD=15859902
ARG ANDROID_PLATFORM=android-37.1
ARG BUILD_TOOLS_VERSION=36.0.0
ARG OSV_SCANNER_VERSION=2.7.0
ARG GITLEAKS_VERSION=8.30.1
ARG GIT_CLIFF_VERSION=2.12.0

ENV ANDROID_HOME=/opt/android-sdk \
    GRADLE_USER_HOME=/cache/gradle
ENV PATH="${ANDROID_HOME}/cmdline-tools/latest/bin:${ANDROID_HOME}/platform-tools:${PATH}"

RUN apt-get update \
 && apt-get install -y --no-install-recommends ca-certificates git unzip wget \
 && rm -rf /var/lib/apt/lists/*

# --- Android SDK (pinned; matches gradle/libs.versions.toml) ---
RUN wget -q "https://dl.google.com/android/repository/commandlinetools-linux-${CMDLINE_TOOLS_BUILD}_latest.zip" -O /tmp/cmdline-tools.zip \
 && mkdir -p "${ANDROID_HOME}/cmdline-tools" \
 && unzip -q /tmp/cmdline-tools.zip -d "${ANDROID_HOME}/cmdline-tools" \
 && mv "${ANDROID_HOME}/cmdline-tools/cmdline-tools" "${ANDROID_HOME}/cmdline-tools/latest" \
 && rm /tmp/cmdline-tools.zip \
 && yes | sdkmanager --licenses > /dev/null \
 && for i in 1 2 3; do sdkmanager "platform-tools" "platforms;${ANDROID_PLATFORM}" "build-tools;${BUILD_TOOLS_VERSION}" > /dev/null && break || sleep 10; done \
 && chmod -R a+rX "${ANDROID_HOME}"

# --- Security scanners (pinned + checksum verified) ---
# NOTE: gitleaks names its linux assets x64/arm64 (goreleaser), while
# osv-scanner uses amd64/arm64 — amd64 was only exercised when the release
# pipeline started building the image for CI runners.
RUN arch="${TARGETARCH:-arm64}" \
 && case "$arch" in amd64) gitleaks_arch="x64" ;; arm64) gitleaks_arch="arm64" ;; *) echo "unsupported arch: $arch" && exit 1 ;; esac \
 && cd /tmp \
 && wget -q "https://github.com/google/osv-scanner/releases/download/v${OSV_SCANNER_VERSION}/osv-scanner_linux_${arch}" \
 && wget -q "https://github.com/google/osv-scanner/releases/download/v${OSV_SCANNER_VERSION}/osv-scanner_SHA256SUMS" \
 && grep "osv-scanner_linux_${arch}$" osv-scanner_SHA256SUMS | sha256sum -c - \
 && wget -q "https://github.com/gitleaks/gitleaks/releases/download/v${GITLEAKS_VERSION}/gitleaks_${GITLEAKS_VERSION}_linux_${gitleaks_arch}.tar.gz" \
 && wget -q "https://github.com/gitleaks/gitleaks/releases/download/v${GITLEAKS_VERSION}/gitleaks_${GITLEAKS_VERSION}_checksums.txt" \
 && grep "gitleaks_${GITLEAKS_VERSION}_linux_${gitleaks_arch}.tar.gz$" "gitleaks_${GITLEAKS_VERSION}_checksums.txt" | sha256sum -c - \
 && tar -xzf "gitleaks_${GITLEAKS_VERSION}_linux_${gitleaks_arch}.tar.gz" gitleaks \
 && install -m 0755 "osv-scanner_linux_${arch}" /usr/local/bin/osv-scanner \
 && install -m 0755 gitleaks /usr/local/bin/gitleaks \
 && rm -rf /tmp/*

# --- Changelog generator for release notes (pinned + checksum verified; used
# by .github/workflows/release.yml). Static musl binary from the git-cliff
# GitHub release — no third-party registry involved. Single-file -xO extraction:
# full-archive tar hits ENOSYS under Rosetta (fchmodat2 not emulated). ---
RUN arch="${TARGETARCH:-arm64}" \
 && case "$arch" in amd64) triple="x86_64" ;; arm64) triple="aarch64" ;; *) echo "unsupported arch: $arch" && exit 1 ;; esac \
 && cd /tmp \
 && wget -q "https://github.com/orhun/git-cliff/releases/download/v${GIT_CLIFF_VERSION}/git-cliff-${GIT_CLIFF_VERSION}-${triple}-unknown-linux-musl.tar.gz" \
 && wget -q "https://github.com/orhun/git-cliff/releases/download/v${GIT_CLIFF_VERSION}/git-cliff-${GIT_CLIFF_VERSION}-${triple}-unknown-linux-musl.tar.gz.sha512" \
 && sha512sum -c "git-cliff-${GIT_CLIFF_VERSION}-${triple}-unknown-linux-musl.tar.gz.sha512" \
 && tar -xzOf "git-cliff-${GIT_CLIFF_VERSION}-${triple}-unknown-linux-musl.tar.gz" "git-cliff-${GIT_CLIFF_VERSION}/git-cliff" > /usr/local/bin/git-cliff \
 && chmod 0755 /usr/local/bin/git-cliff \
 && rm -rf /tmp/*

# --- Non-root builder user ---
RUN useradd --create-home builder \
 && mkdir -p /cache/gradle /workspace \
 && chown -R builder:builder /cache
# /home/builder/.android must exist and be builder-owned IN THE IMAGE: the
# compose android-home named volume mounts here, and a fresh volume on a clean
# CI runner copies image content+ownership — without this the mountpoint is
# root-owned and :app:validateSigningDebug cannot create the debug keystore.
RUN mkdir -p /home/builder/.android \
 && chown -R builder:builder /home/builder/.android
USER builder
WORKDIR /workspace
