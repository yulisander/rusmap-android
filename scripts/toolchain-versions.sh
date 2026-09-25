# shellcheck shell=bash
# Pinned toolchain versions and checksums (single source of truth for bootstrap-toolchain.sh and env.sh).
# Sources (all official):
#   JDK:       https://api.adoptium.net/v3/assets/latest/17/hotspot (Eclipse Temurin, GitHub release asset)
#   SDK tools: https://dl.google.com/android/repository/repository2-3.xml (checksums are SHA-1 there)
#   Gradle:    https://services.gradle.org/versions/all (pinned in gradle/wrapper/gradle-wrapper.properties)

RUSMAP_JDK_RELEASE="jdk-17.0.20.1+1"
RUSMAP_JDK_ARCHIVE="OpenJDK17U-jdk_x64_linux_hotspot_17.0.20.1_1.tar.gz"
RUSMAP_JDK_URL="https://github.com/adoptium/temurin17-binaries/releases/download/jdk-17.0.20.1%2B1/${RUSMAP_JDK_ARCHIVE}"
RUSMAP_JDK_SHA256="3808d1d15e3ec6bd5b84057fb5d84c33d8a1536a258146bcea2e603fc726e08e"

RUSMAP_CMDLINE_TOOLS_VERSION="23.0"
RUSMAP_CMDLINE_TOOLS_ARCHIVE="commandlinetools-linux-16111833_latest.zip"
RUSMAP_CMDLINE_TOOLS_URL="https://dl.google.com/android/repository/${RUSMAP_CMDLINE_TOOLS_ARCHIVE}"
RUSMAP_CMDLINE_TOOLS_SHA1="e025545c62a8e64c7559119566a569fb1dec5f60"

# Installed through sdkmanager (it verifies the per-package checksums from the same repository manifest).
RUSMAP_SDK_PACKAGES=(
  "platform-tools"
  "platforms;android-37.0"
  "build-tools;36.0.0"
)
