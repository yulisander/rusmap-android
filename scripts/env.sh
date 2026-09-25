# shellcheck shell=bash
# Usage: source scripts/env.sh
# Exports JAVA_HOME / ANDROID_HOME / ANDROID_SDK_ROOT and PATH for the project-dedicated toolchain.
# Nothing is written to shell profiles; Gradle and Android user state are kept inside the toolchain dir.

_rusmap_env_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=scripts/toolchain-versions.sh
source "${_rusmap_env_dir}/toolchain-versions.sh"

export RUSMAP_TOOLCHAIN_DIR="${RUSMAP_TOOLCHAIN_DIR:-/mnt/storage500/hermes/android-toolchain}"
export JAVA_HOME="${RUSMAP_TOOLCHAIN_DIR}/jdk/${RUSMAP_JDK_RELEASE}"
export ANDROID_HOME="${RUSMAP_TOOLCHAIN_DIR}/android-sdk"
export ANDROID_SDK_ROOT="${ANDROID_HOME}"
# Android user state (debug keystore, AVD/adb config, AGP analytics opt-out file). AGP's analytics code only
# honours the legacy ANDROID_PREFS_ROOT (it would otherwise write ~/.android), so both are set consistently:
# ANDROID_USER_HOME == $ANDROID_PREFS_ROOT/.android.
export ANDROID_PREFS_ROOT="${RUSMAP_TOOLCHAIN_DIR}/android-prefs"
export ANDROID_USER_HOME="${ANDROID_PREFS_ROOT}/.android"
# Emulator/AVD state for scripts/device-smoke.sh (the emulator honours these instead of ~/.android).
export ANDROID_EMULATOR_HOME="${ANDROID_USER_HOME}"
export ANDROID_AVD_HOME="${ANDROID_USER_HOME}/avd"
export GRADLE_USER_HOME="${RUSMAP_TOOLCHAIN_DIR}/gradle-home"
# Java tools (sdkmanager, Gradle, tests) would otherwise create ~/.java/.userPrefs (incl. a Google tools
# machine id). Keep Java preferences inside the toolchain dir as well.
export RUSMAP_JAVA_PREFS_DIR="${RUSMAP_TOOLCHAIN_DIR}/java-prefs"
case " ${JAVA_TOOL_OPTIONS:-} " in
  *"-Djava.util.prefs.userRoot="*) ;;
  *) export JAVA_TOOL_OPTIONS="${JAVA_TOOL_OPTIONS:+${JAVA_TOOL_OPTIONS} }-Djava.util.prefs.userRoot=${RUSMAP_JAVA_PREFS_DIR}" ;;
esac

_rusmap_path_prepend() {
  case ":${PATH}:" in
    *":$1:"*) ;;
    *) PATH="$1:${PATH}" ;;
  esac
}
_rusmap_path_prepend "${ANDROID_HOME}/platform-tools"
_rusmap_path_prepend "${ANDROID_HOME}/cmdline-tools/latest/bin"
_rusmap_path_prepend "${JAVA_HOME}/bin"
export PATH
unset -f _rusmap_path_prepend
unset _rusmap_env_dir

rusmap_require_toolchain() {
  if [[ ! -x "${JAVA_HOME}/bin/java" || ! -d "${ANDROID_HOME}/platforms" ]]; then
    echo "Инструментарий не найден в ${RUSMAP_TOOLCHAIN_DIR}. Выполните: ./scripts/bootstrap-toolchain.sh" >&2
    return 1
  fi
}
