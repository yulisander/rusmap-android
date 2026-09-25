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
export ANDROID_USER_HOME="${RUSMAP_TOOLCHAIN_DIR}/android-user-home"
export GRADLE_USER_HOME="${RUSMAP_TOOLCHAIN_DIR}/gradle-home"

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
