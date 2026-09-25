#!/usr/bin/env bash
# Runs all JVM/Robolectric unit tests of every module (no emulator, no public network).
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."
# shellcheck source=scripts/env.sh
source scripts/env.sh
rusmap_require_toolchain
./gradlew --no-daemon testDebugUnitTest "$@"
