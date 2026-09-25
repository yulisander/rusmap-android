#!/usr/bin/env bash
# Deterministic static verification of the debug APK (no device needed): package, launchable activity, SDK levels,
# locale, ABIs, the exact permission set, backup/cleartext flags and the APK signature. Used by device-smoke.sh
# before booting an emulator and as the documented fallback when no emulator can run on the host.
#
# Usage: ./scripts/apk-verify.sh [path/to/app-debug.apk] [report-file]
set -euo pipefail

PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=scripts/env.sh
source "${PROJECT_DIR}/scripts/env.sh"
rusmap_require_toolchain

APK="${1:-${PROJECT_DIR}/app/build/outputs/apk/debug/app-debug.apk}"
REPORT="${2:-/dev/stdout}"
BUILD_TOOLS="${ANDROID_HOME}/build-tools/36.0.0"
AAPT2="${BUILD_TOOLS}/aapt2"
APKSIGNER="${BUILD_TOOLS}/apksigner"

failures=0
report() { printf '%s\n' "$*" >> "${REPORT}"; }
check() { # check <description> <command...>
  local description="$1"
  shift
  if "$@" > /dev/null 2>&1; then
    report "PASS  ${description}"
  else
    report "FAIL  ${description}"
    failures=$((failures + 1))
  fi
}

[[ "${REPORT}" == /dev/stdout ]] || : > "${REPORT}"
if [[ ! -s "${APK}" ]]; then
  report "FAIL  APK exists and is non-empty (${APK})"
  exit 1
fi
report "APK: ${APK} ($(stat -c %s "${APK}") bytes, sha256 $(sha256sum "${APK}" | cut -d' ' -f1))"

badging="$("${AAPT2}" dump badging "${APK}" 2>/dev/null)"
manifest="$("${AAPT2}" dump xmltree --file AndroidManifest.xml "${APK}" 2>/dev/null)"
permissions="$(printf '%s\n' "${badging}" | sed -n "s/^uses-permission: name='\([^']*\)'.*/\1/p" | sort | tr '\n' ' ')"
expected_permissions="android.permission.ACCESS_COARSE_LOCATION android.permission.ACCESS_FINE_LOCATION android.permission.ACCESS_NETWORK_STATE android.permission.INTERNET com.alex.rusmap.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION "

check "package is com.alex.rusmap" grep -q "^package: name='com.alex.rusmap'" <<< "${badging}"
check "launchable activity is com.alex.rusmap.MainActivity" grep -q "^launchable-activity: name='com.alex.rusmap.MainActivity'" <<< "${badging}"
check "minSdkVersion 26" grep -q "^minSdkVersion:'26'" <<< "${badging}"
check "targetSdkVersion 37" grep -q "^targetSdkVersion:'37'" <<< "${badging}"
check "Russian is the only UI locale" grep -q "^locales: '--_--' 'ru'$" <<< "${badging}"
check "native code for x86_64 and arm64-v8a" grep -qE "^native-code: .*'arm64-v8a'.*'x86_64'" <<< "${badging}"
check "permissions are exactly the documented set (no background location, no storage)" test "${permissions}" == "${expected_permissions}"
report "      permissions: ${permissions}"
check "backups disabled (allowBackup=false)" grep -qE 'android:allowBackup\(0x[0-9a-f]+\)=false' <<< "${manifest}"
check "network security config set (cleartext forbidden there)" grep -q 'android:networkSecurityConfig' <<< "${manifest}"
check "no usesCleartextTraffic=true" bash -c "! grep -qE 'usesCleartextTraffic\(0x[0-9a-f]+\)=true' <<< \"\$0\"" "${manifest}"
check "no foreground/background location service declared" bash -c "! grep -qE 'FOREGROUND_SERVICE|ACCESS_BACKGROUND_LOCATION' <<< \"\$0\"" "${manifest}"
check "APK signature verifies" "${APKSIGNER}" verify "${APK}"
report "      signer: $("${APKSIGNER}" verify --print-certs "${APK}" 2>/dev/null | sed -n 's/^Signer #1 certificate DN: //p')"

if (( failures > 0 )); then
  report "RESULT: FAIL (${failures} check(s) failed)"
  exit 1
fi
report "RESULT: PASS"
