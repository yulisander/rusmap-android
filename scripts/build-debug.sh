#!/usr/bin/env bash
# Builds the debug APK: app/build/outputs/apk/debug/app-debug.apk
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."
# shellcheck source=scripts/env.sh
source scripts/env.sh
rusmap_require_toolchain
./gradlew --no-daemon assembleDebug "$@"
apk="app/build/outputs/apk/debug/app-debug.apk"
if [[ ! -s "${apk}" ]]; then
  echo "ОШИБКА: APK не найден или пуст: ${apk}" >&2
  exit 1
fi
ls -l "${apk}"
