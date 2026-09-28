#!/usr/bin/env bash
# Device smoke test on a local, headless Android emulator (KVM).
#
# Creates or reuses an AVD inside the toolchain directory, boots it headlessly with conservative resources and hard
# timeouts, installs the debug APK, launches com.alex.rusmap/.MainActivity, checks through dumpsys that the activity is
# resumed and that no fatal crash was logged, walks through first-run onboarding to the map, opens a deep link, searches
# «аптека» near the map when the public geocoder answers and, when the public routing service answers, runs live GPS
# navigation fed by emulator location fixes. Screenshots, UI dumps and logcat excerpts go to
# .autonomous/device-smoke/<run>/; the emulator and its private adb server are always stopped.
#
# Usage: ./scripts/device-smoke.sh [--profile phone|tablet] [--apk path/to/app-debug.apk]
# Needs: ./scripts/bootstrap-toolchain.sh --with-emulator, a built APK (./scripts/build-debug.sh), read/write /dev/kvm.
# Exit codes: 0 pass, 1 a check failed, 2 no APK or invalid parameters, 3 emulator not installed, 4 KVM unavailable.
set -euo pipefail

PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=scripts/env.sh
source "${PROJECT_DIR}/scripts/env.sh"
rusmap_require_toolchain

PROFILE="phone"
APK="${PROJECT_DIR}/app/build/outputs/apk/debug/app-debug.apk"
while [[ $# -gt 0 ]]; do
  case "$1" in
    --profile) PROFILE="$2"; shift 2 ;;
    --apk) APK="$2"; shift 2 ;;
    -h|--help) sed -n '2,13p' "$0"; exit 0 ;;
    *) echo "Неизвестный параметр: $1" >&2; exit 2 ;;
  esac
done
case "${PROFILE}" in
  phone) DEVICE="medium_phone" ;;
  tablet) DEVICE="medium_tablet" ;;
  *) echo "Профиль должен быть phone или tablet" >&2; exit 2 ;;
esac

AVD="${RUSMAP_AVD_NAME}_${PROFILE}"
RAM_MB="${RUSMAP_AVD_RAM_MB:-2048}"
BOOT_TIMEOUT_S="${RUSMAP_BOOT_TIMEOUT_S:-600}"
PORT="${RUSMAP_EMULATOR_PORT:-5584}"
# Host-side software rendering: needs no GPU. ANGLE over SwiftShader-Vulkan ("swangle_indirect") draws MapLibre's symbol
# layers (labels, icons, dashed lines) correctly; plain SwiftShader GL ("swiftshader_indirect", the default before
# 2026-09-28) drew fills and lines but no labels or icons. "-gpu host" needs a display, "-gpu guest" overloaded the AVD.
GPU_MODE="${RUSMAP_EMULATOR_GPU:-swangle_indirect}"
SERIAL="emulator-${PORT}"
PACKAGE="com.alex.rusmap"
COMPONENT="${PACKAGE}/.MainActivity"
# A private adb server port: never touches (or kills) an adb server the user may run on the default port.
export ANDROID_ADB_SERVER_PORT="${RUSMAP_ADB_SERVER_PORT:-5137}"

OUT_ROOT="${PROJECT_DIR}/.autonomous/device-smoke"
RUN_DIR="${OUT_ROOT}/$(date -u +%Y%m%dT%H%M%SZ)-${PROFILE}"
mkdir -p "${RUN_DIR}"
SUMMARY="${RUN_DIR}/summary.txt"

# Everything the emulator and adb would write under $HOME, /tmp or XDG directories stays in the toolchain directory.
SMOKE_HOME="${RUSMAP_TOOLCHAIN_DIR}/device-smoke-home"
mkdir -p "${SMOKE_HOME}/tmp" "${SMOKE_HOME}/run" "${SMOKE_HOME}/config" "${SMOKE_HOME}/cache" "${SMOKE_HOME}/data"
chmod 700 "${SMOKE_HOME}/run"
export HOME="${SMOKE_HOME}" TMPDIR="${SMOKE_HOME}/tmp" ANDROID_TMP="${SMOKE_HOME}/tmp" XDG_RUNTIME_DIR="${SMOKE_HOME}/run"
export XDG_CONFIG_HOME="${SMOKE_HOME}/config" XDG_CACHE_HOME="${SMOKE_HOME}/cache" XDG_DATA_HOME="${SMOKE_HOME}/data"

EMULATOR="${ANDROID_HOME}/emulator/emulator"
ADB="${ANDROID_HOME}/platform-tools/adb"
AVDMANAGER="${ANDROID_HOME}/cmdline-tools/latest/bin/avdmanager"
IMAGE_DIR="${ANDROID_HOME}/$(tr ';' '/' <<< "${RUSMAP_AVD_SYSTEM_IMAGE}")"

failures=0
log() { printf '[device-smoke] %s\n' "$*" | tee -a "${RUN_DIR}/run.log"; }
result() { printf '%-5s %s\n' "$1" "$2" | tee -a "${SUMMARY}"; }
pass() { result PASS "$*"; }
fail() { result FAIL "$*"; failures=$((failures + 1)); }
skip() { result SKIP "$*"; }
info() { result INFO "$*"; }
# adb calls are bounded; a loaded host (swapping) can make them slow, so the default allowance is generous.
adb_s() { timeout "${ADB_TIMEOUT:-120}" "${ADB}" -s "${SERIAL}" "$@"; }

{
  echo "# RusMap device smoke test"
  echo "started: $(date -u +%Y-%m-%dT%H:%M:%SZ)"
  echo "profile: ${PROFILE} (device ${DEVICE}, ${RAM_MB} MB RAM), image: ${RUSMAP_AVD_SYSTEM_IMAGE}, avd: ${AVD}"
  echo "apk: ${APK}"
} > "${SUMMARY}"

if [[ ! -s "${APK}" ]]; then
  fail "APK не найден: ${APK} (сначала ./scripts/build-debug.sh)"
  exit 2
fi
info "APK sha256 $(sha256sum "${APK}" | cut -d' ' -f1), $(stat -c %s "${APK}") байт"
if bash "${PROJECT_DIR}/scripts/apk-verify.sh" "${APK}" "${RUN_DIR}/apk-verify.txt" > /dev/null 2>&1; then
  pass "статическая проверка APK (apk-verify.txt)"
else
  fail "статическая проверка APK (apk-verify.txt)"
fi
if [[ ! -x "${EMULATOR}" || ! -d "${IMAGE_DIR}" ]]; then
  fail "эмулятор или образ не установлены: ./scripts/bootstrap-toolchain.sh --with-emulator"
  exit 3
fi
if [[ ! -r /dev/kvm || ! -w /dev/kvm ]]; then
  fail "/dev/kvm недоступен: запуск эмулятора невозможен, выполнена только статическая проверка APK"
  exit 4
fi
info "эмулятор: $("${EMULATOR}" -version 2>/dev/null | head -1), GPU: ${GPU_MODE}"

EMU_PID=""
cleanup() {
  local code=$?
  set +e
  if [[ -n "${EMU_PID}" ]] && kill -0 "${EMU_PID}" 2>/dev/null; then
    log "Остановка эмулятора"
    timeout 20 "${ADB}" -s "${SERIAL}" emu kill > /dev/null 2>&1
    for _ in $(seq 1 30); do kill -0 "${EMU_PID}" 2>/dev/null || break; sleep 1; done
    kill -TERM "${EMU_PID}" 2>/dev/null && sleep 3
    kill -KILL "${EMU_PID}" 2>/dev/null
  fi
  # qemu can outlive a killed launcher: stop only processes of this AVD.
  pkill -f -- "-avd ${AVD}\$|-avd ${AVD} " 2>/dev/null
  timeout 20 "${ADB}" kill-server > /dev/null 2>&1
  if pgrep -f -- "-avd ${AVD}" > /dev/null 2>&1; then
    result FAIL "процесс эмулятора не завершился"
    code=1
  else
    log "Эмулятор и adb-сервер остановлены"
  fi
  echo "finished: $(date -u +%Y-%m-%dT%H:%M:%SZ) exit=${code}" >> "${SUMMARY}"
  cp "${SUMMARY}" "${OUT_ROOT}/latest-${PROFILE}.txt" 2>/dev/null
  exit "${code}"
}
trap cleanup EXIT
trap 'exit 130' INT TERM

# --- AVD ---------------------------------------------------------------------------------------------------------
if [[ ! -f "${ANDROID_AVD_HOME}/${AVD}.ini" ]]; then
  log "Создание AVD ${AVD} (${DEVICE})"
  echo no | timeout 180 "${AVDMANAGER}" create avd -n "${AVD}" -k "${RUSMAP_AVD_SYSTEM_IMAGE}" -d "${DEVICE}" --force \
    > "${RUN_DIR}/avdmanager.log" 2>&1
fi
CONFIG="${ANDROID_AVD_HOME}/${AVD}.avd/config.ini"
set_config() { # avdmanager writes "key = value", later edits may have written "key=value"
  local key="${1//./\\.}"
  if grep -q -E "^${key}[[:space:]]*=" "${CONFIG}"; then
    sed -i -E "/^${key}[[:space:]]*=/d" "${CONFIG}"
  fi
  echo "$1=$2" >> "${CONFIG}"
}
set_config hw.ramSize "${RAM_MB}"
set_config disk.dataPartition.size 2G
set_config hw.cpu.ncore 2
set_config hw.gpu.enabled yes
set_config hw.gpu.mode "${GPU_MODE}"
set_config hw.audioInput no
set_config hw.audioOutput no
set_config hw.camera.back none
set_config hw.camera.front none
set_config hw.keyboard yes
set_config hw.gps yes
set_config fastboot.forceColdBoot yes
if [[ "${PROFILE}" == "tablet" ]]; then
  # medium_tablet is 2560x1600 px at 320 dpi. Software rendering of the map at that size starved the two guest vCPUs
  # (UI dumps hung while the map was drawn), so by default the same 1280x800 dp window is used at 160 dpi: the layout
  # depends only on dp and stays identical, while a quarter of the pixels are drawn. RUSMAP_TABLET_DISPLAY=2560x1600@320
  # restores the full-resolution display on a stronger host.
  TABLET_DISPLAY="${RUSMAP_TABLET_DISPLAY:-1280x800@160}"
  if [[ ! "${TABLET_DISPLAY}" =~ ^([0-9]+)x([0-9]+)@([0-9]+)$ ]]; then
    fail "RUSMAP_TABLET_DISPLAY должен иметь вид ШИРИНАxВЫСОТА@DPI, например 1280x800@160"
    exit 2
  fi
  set_config hw.lcd.width "${BASH_REMATCH[1]}"
  set_config hw.lcd.height "${BASH_REMATCH[2]}"
  set_config hw.lcd.density "${BASH_REMATCH[3]}"
fi
cp "${CONFIG}" "${RUN_DIR}/avd-config.ini"

# --- Boot --------------------------------------------------------------------------------------------------------
log "Запуск эмулятора (без окна, ${RAM_MB} МБ, без сбора метрик и отчётов о сбоях)"
"${EMULATOR}" -avd "${AVD}" -port "${PORT}" -no-window -no-audio -no-boot-anim -no-snapshot -wipe-data \
  -gpu "${GPU_MODE}" -memory "${RAM_MB}" -cores 2 -accel on -no-metrics -crash-report-mode disabled \
  > "${RUN_DIR}/emulator.log" 2>&1 &
EMU_PID=$!
boot_started=${SECONDS}
deadline=$((SECONDS + BOOT_TIMEOUT_S))
log "Ожидание загрузки Android (до ${BOOT_TIMEOUT_S} с)"
until [[ "$(timeout 10 "${ADB}" -s "${SERIAL}" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" == "1" ]]; do
  if ! kill -0 "${EMU_PID}" 2>/dev/null; then
    fail "эмулятор завершился во время загрузки (emulator.log)"
    exit 1
  fi
  if (( SECONDS >= deadline )); then
    fail "Android не загрузился за ${BOOT_TIMEOUT_S} с"
    exit 1
  fi
  sleep 5
done
pass "Android загрузился за $((SECONDS - boot_started)) с"
info "устройство: Android $(adb_s shell getprop ro.build.version.release | tr -d '\r') (API $(adb_s shell getprop ro.build.version.sdk | tr -d '\r')), $(adb_s shell getprop ro.product.cpu.abi | tr -d '\r'), экран $(adb_s shell wm size | tr -d '\r' | sed 's/.*: //'), $(adb_s shell wm density | tr -d '\r' | sed 's/.*: //') dpi"
for setting in window_animation_scale transition_animation_scale animator_duration_scale; do
  adb_s shell settings put global "${setting}" 0 > /dev/null 2>&1 || true
done
# ATD images switch off app drawing (debug.hwui.drawing_enabled=0) to save CPU: views are laid out but never painted,
# so screenshots would show only the map's own GL surface. Screenshots are evidence here, so drawing is re-enabled.
adb_s shell setprop debug.hwui.drawing_enabled 1 > /dev/null 2>&1 || true
if [[ "$(adb_s shell getprop debug.hwui.drawing_enabled | tr -d '\r')" == "1" ]]; then
  info "отрисовка интерфейса приложений включена (в образе ATD она по умолчанию выключена)"
else
  info "не удалось включить отрисовку интерфейса: снимки экрана покажут только карту"
fi
adb_s shell input keyevent 82 > /dev/null 2>&1 || true
adb_s shell wm dismiss-keyguard > /dev/null 2>&1 || true
adb_s shell svc power stayon true > /dev/null 2>&1 || true

# --- Helpers -----------------------------------------------------------------------------------------------------
screenshot() {
  local file="${RUN_DIR}/$1.png"
  if adb_s exec-out screencap -p > "${file}" 2>/dev/null && [[ "$(head -c 4 "${file}" | od -An -tx1 | tr -d ' \n')" == "89504e47" ]]; then
    info "снимок экрана: $1.png"
  else
    fail "не удалось снять экран $1"
  fi
}

ui_dump() { # ui_dump <name> -> path of the pulled hierarchy (a system "not responding" dialog is answered with "Wait")
  local file="${RUN_DIR}/ui-$1.xml" xy
  for _ in 1 2 3 4 5; do
    if adb_s shell uiautomator dump /sdcard/rusmap-ui.xml > /dev/null 2>&1 && adb_s pull /sdcard/rusmap-ui.xml "${file}" > /dev/null 2>&1; then
      if grep -q -E "isn.t responding|не отвечает" "${file}"; then
        info "системный диалог «не отвечает» на шаге $1 — нажата кнопка ожидания" >&2
        xy="$(ui_find "${file}" "Wait" || ui_find "${file}" "Подождать" || true)"
        # shellcheck disable=SC2086
        [[ -n "${xy}" ]] && adb_s shell input tap ${xy} > /dev/null 2>&1
        sleep 3
        continue
      fi
      echo "${file}"
      return 0
    fi
    sleep 2
  done
  return 1
}

ui_find() { # ui_find <dump> <exact text or content description> -> "x y" of the node centre
  python3 - "$1" "$2" << 'PY'
import re, sys
import xml.etree.ElementTree as ET
root = ET.parse(sys.argv[1]).getroot()
for node in root.iter("node"):
    if sys.argv[2] in (node.get("text"), node.get("content-desc")):
        x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds", "")))
        print((x1 + x2) // 2, (y1 + y2) // 2)
        sys.exit(0)
sys.exit(1)
PY
}

ui_text_matching() { # ui_text_matching <dump> <regex> -> first matching visible text
  python3 - "$1" "$2" << 'PY'
import re, sys
import xml.etree.ElementTree as ET
root = ET.parse(sys.argv[1]).getroot()
for node in root.iter("node"):
    text = node.get("text") or ""
    if re.search(sys.argv[2], text):
        print(text)
        sys.exit(0)
sys.exit(1)
PY
}

ui_two_pane() { # ui_two_pane <dump> -> positions; exit 0 when the search field lies in a pane left of the map view
  python3 - "$1" << 'PY'
import re, sys
import xml.etree.ElementTree as ET
nodes = list(ET.parse(sys.argv[1]).getroot().iter("node"))
def bounds(node):
    return [int(v) for v in re.findall(r"\d+", node.get("bounds", ""))]
search = next((bounds(n) for n in nodes if n.get("text") == "Поиск мест и адресов"), None)
# MapLibre's MapView announces itself ("...MapLibre..."); its GL surface is the fallback.
maps = [bounds(n) for n in nodes if "MapLibre" in (n.get("content-desc") or "")] or \
       [bounds(n) for n in nodes if n.get("class") == "android.view.SurfaceView"]
if not search or not maps:
    print("поле поиска или карта не найдены")
    sys.exit(2)
m = maps[0]
print(f"поле поиска x {search[0]}–{search[2]}, карта x {m[0]}–{m[2]} px")
sys.exit(0 if 0 < m[0] and search[2] <= m[0] else 1)
PY
}

wait_for_text() { # wait_for_text <name> <text> <seconds>
  local until_s=$((SECONDS + $3)) dump
  while (( SECONDS < until_s )); do
    if dump="$(ui_dump "$1")" && ui_find "${dump}" "$2" > /dev/null; then return 0; fi
    sleep 2
  done
  return 1
}

tap_text() { # tap_text <name> <text>
  local dump xy
  dump="$(ui_dump "$1")" || return 1
  xy="$(ui_find "${dump}" "$2")" || return 1
  # shellcheck disable=SC2086
  adb_s shell input tap ${xy} > /dev/null
}

app_healthy() { # app_healthy <step>: activity resumed, process alive, no crash or ANR logged
  local step="$1" activities
  # A timed-out adb call is recorded as a failed check instead of aborting the whole run (set -e).
  activities="$(adb_s shell dumpsys activity activities 2>/dev/null | tr -d '\r' || true)"
  printf '%s\n' "${activities}" > "${RUN_DIR}/dumpsys-activities-${step}.txt"
  if grep -E 'topResumedActivity|mResumedActivity|ResumedActivity:' <<< "${activities}" | grep -q "${COMPONENT}"; then
    pass "${step}: ${COMPONENT} в состоянии RESUMED (dumpsys)"
  else
    fail "${step}: ${COMPONENT} не в состоянии RESUMED (dumpsys-activities-${step}.txt)"
  fi
  if [[ -n "$(adb_s shell pidof "${PACKAGE}" 2>/dev/null | tr -d '\r' || true)" ]]; then
    pass "${step}: процесс приложения жив"
  else
    fail "${step}: процесс приложения не найден"
  fi
  local crashes
  crashes="$(adb_s logcat -d -b crash 2>/dev/null | grep -c "${PACKAGE}" || true)"
  local anr
  anr="$(adb_s logcat -d -b events 2>/dev/null | grep -E 'am_anr|am_crash' | grep -c "${PACKAGE}" || true)"
  if [[ "${crashes}" == "0" && "${anr}" == "0" ]]; then
    pass "${step}: в logcat нет FATAL EXCEPTION/ANR приложения"
  else
    fail "${step}: найдены сбои приложения в logcat (crash=${crashes}, anr/am_crash=${anr})"
  fi
}

# --- Install and launch ------------------------------------------------------------------------------------------
if ADB_TIMEOUT=300 adb_s install -r -t "${APK}" > "${RUN_DIR}/install.log" 2>&1 && grep -q Success "${RUN_DIR}/install.log"; then
  pass "APK установлен через adb"
else
  fail "установка APK (install.log)"
  exit 1
fi
adb_s logcat -c > /dev/null 2>&1 || true
adb_s logcat -b crash -c > /dev/null 2>&1 || true

ADB_TIMEOUT=120 adb_s shell am start -W -n "${COMPONENT}" > "${RUN_DIR}/am-start.txt" 2>&1 || true
if grep -q "Status: ok" "${RUN_DIR}/am-start.txt"; then
  pass "am start ${COMPONENT}: $(grep -E 'TotalTime' "${RUN_DIR}/am-start.txt" | tr -d '\r' | xargs)"
else
  fail "am start ${COMPONENT} (am-start.txt)"
fi
sleep 8
app_healthy "запуск"
screenshot "01-launch"

# --- First run: onboarding to the map ----------------------------------------------------------------------------
ui_available=true
if ! dump="$(ui_dump onboarding)"; then
  ui_available=false
  skip "uiautomator недоступен: шаги с нажатиями пропущены"
fi
if ${ui_available}; then
  if ui_find "${dump}" "Добро пожаловать в RusMap" > /dev/null; then
    pass "первый запуск: русский онбординг показан"
    tap_text onboarding-1 "Далее" && sleep 1
    tap_text onboarding-2 "Далее" && sleep 1
    tap_text onboarding-3 "Начать" && sleep 1
  else
    info "онбординг не показан (данные приложения уже были)"
  fi
  if wait_for_text map "Поиск мест и адресов" 30; then
    pass "главный экран: карта и строка поиска на русском"
  else
    fail "главный экран с картой не появился"
  fi
  # Two panes: the search field sits in a side pane entirely left of the map view; one pane: it floats over the map.
  if layout_dump="$(ui_dump layout)"; then
    layout="$(ui_two_pane "${layout_dump}")" && layout_rc=0 || layout_rc=$?
    case "${PROFILE}:${layout_rc}" in
      tablet:0) pass "планшет: две панели — ${layout} (поиск в боковой панели слева от карты)" ;;
      phone:1) pass "телефон: одна панель, поиск поверх карты — ${layout}" ;;
      tablet:1) fail "планшет: двухпанельная раскладка не обнаружена — ${layout} (ui-layout.xml)" ;;
      phone:0) fail "телефон: неожиданно две панели — ${layout} (ui-layout.xml)" ;;
      *) fail "раскладка экрана не определена — ${layout} (ui-layout.xml)" ;;
    esac
  else
    fail "раскладка экрана не проверена: снимок интерфейса не получен"
  fi
  sleep 10 # style, tiles (or the offline grid) render
  app_healthy "карта"
  screenshot "02-map"

  # --- Deep link to a place ----------------------------------------------------------------------------------------
  ADB_TIMEOUT=60 adb_s shell "am start -W -a android.intent.action.VIEW -d 'rusmap://place?lat=37.5547&lon=126.9707&name=Seoul%20Station' ${PACKAGE}" \
    > "${RUN_DIR}/am-start-deeplink.txt" 2>&1 || true
  if wait_for_text deeplink "Seoul Station" 20; then
    pass "диплинк rusmap://place открыл карточку места"
  else
    fail "диплинк rusmap://place не открыл карточку места"
  fi
  app_healthy "диплинк"
  screenshot "03-deeplink"

  # --- Search near the map (field report «поиск не работает»: generic words must find places on the map) --------------
  # rusmap://search?q=аптека runs the same submit path as «Найти»; the map is at Seoul Station after the deep link.
  ADB_TIMEOUT=60 adb_s shell "am start -W -a android.intent.action.VIEW -d 'rusmap://search?q=%D0%B0%D0%BF%D1%82%D0%B5%D0%BA%D0%B0' ${PACKAGE}" \
    > "${RUN_DIR}/am-start-search.txt" 2>&1 || true
  if wait_for_text search "Места рядом с видимой частью карты" 45; then
    pass "поиск «аптека»: места рядом с картой найдены (публичный Nominatim ответил)"
    screenshot "03b-search"
  elif search_dump="$(ui_dump search-state)" && ui_text_matching "${search_dump}" 'Нет соединения|Сервис' > /dev/null; then
    skip "поиск «аптека»: публичный Nominatim недоступен (нет сети или ошибка сервиса) — шаг не проверен"
  else
    fail "поиск «аптека» не показал мест рядом с картой (ui-search.xml, ui-search-state.xml)"
  fi
  app_healthy "поиск"

  # --- Live GPS navigation with emulator location fixes --------------------------------------------------------------
  adb_s shell pm grant "${PACKAGE}" android.permission.ACCESS_FINE_LOCATION > /dev/null 2>&1 || true
  adb_s shell pm grant "${PACKAGE}" android.permission.ACCESS_COARSE_LOCATION > /dev/null 2>&1 || true
  start_lat=37.56630; start_lon=126.97790; end_lat=37.56990; end_lon=126.98260
  adb_s emu geo fix "${start_lon}" "${start_lat}" > /dev/null 2>&1 || true
  ADB_TIMEOUT=60 adb_s shell "am start -W -a android.intent.action.VIEW -d 'rusmap://route?from=${start_lat},${start_lon}&fromName=Start&to=${end_lat},${end_lon}&toName=Finish&mode=walk' ${PACKAGE}" \
    > "${RUN_DIR}/am-start-route.txt" 2>&1 || true
  if wait_for_text route "Начать навигацию" 45; then
    pass "маршрут построен (публичный OSRM ответил), кнопка «Начать навигацию» показана"
    screenshot "04-route"
    tap_text route-start "Начать навигацию" || true
    sleep 3
    if wait_for_text live-nav "НАВИГАЦИЯ ПО GPS — работает, только пока RusMap открыт на экране" 15; then
      pass "живая навигация запущена, режим подписан как навигация по GPS"
      for i in $(seq 0 12); do
        lat="$(python3 -c "print(round(${start_lat} + (${end_lat} - ${start_lat}) * ${i} / 12, 6))")"
        lon="$(python3 -c "print(round(${start_lon} + (${end_lon} - ${start_lon}) * ${i} / 12, 6))")"
        adb_s emu geo fix "${lon}" "${lat}" > /dev/null 2>&1 || true
        sleep 1
      done
      sleep 2
      if nav_dump="$(ui_dump live-nav-progress)" && remaining="$(ui_text_matching "${nav_dump}" '^Осталось ')"; then
        pass "навигация получает местоположение эмулятора: «${remaining}»"
      else
        fail "навигация не показала прогресс по местоположению эмулятора (ui-live-nav-progress.xml)"
      fi
      if status="$(ui_text_matching "${nav_dump:-/dev/null}" 'сигнал|Сигнал|Геолокация|пауз')"; then info "строка состояния GPS: «${status}»"; fi
      app_healthy "навигация"
      screenshot "05-live-navigation"
      tap_text live-nav-exit "Завершить" || true
      sleep 2
    else
      fail "экран живой навигации не появился (ui-live-nav.xml)"
    fi
  else
    skip "маршрут не получен за 45 с (нет сети или публичный OSRM недоступен): живая навигация на устройстве не проверена"
    screenshot "04-route-unavailable"
  fi

  # --- User-supplied offline package (MBTiles) rendered through MapLibre's mbtiles:// file source ---------------------
  # The synthetic package is generated locally and staged like an imported one (the SAF picker is not scripted).
  package_file="${RUN_DIR}/synthetic.mbtiles"
  if python3 "${PROJECT_DIR}/scripts/make-test-mbtiles.py" "${package_file}" > "${RUN_DIR}/make-test-mbtiles.log" 2>&1; then
    package_size="$(stat -c %s "${package_file}")"
    printf '%s' "{\"format\":\"rusmap-offline-maps\",\"version\":1,\"activeId\":\"smoke-package\",\"use\":\"ALWAYS\",\"packages\":[{\"id\":\"smoke-package\",\"name\":\"Синтетический тестовый пакет RusMap\",\"attribution\":\"Синтетические тестовые тайлы RusMap (не карта)\",\"format\":\"png\",\"minZoom\":11,\"maxZoom\":16,\"sizeBytes\":${package_size},\"importedAt\":0}]}" \
      > "${RUN_DIR}/offline-index.json"
    adb_s push "${package_file}" /data/local/tmp/rusmap-smoke.mbtiles > /dev/null 2>&1 || true
    adb_s push "${RUN_DIR}/offline-index.json" /data/local/tmp/rusmap-offline-index.json > /dev/null 2>&1 || true
    adb_s shell am force-stop "${PACKAGE}" > /dev/null 2>&1 || true
    adb_s shell "run-as ${PACKAGE} mkdir -p no_backup/offline-maps && run-as ${PACKAGE} cp /data/local/tmp/rusmap-smoke.mbtiles no_backup/offline-maps/smoke-package.mbtiles && run-as ${PACKAGE} cp /data/local/tmp/rusmap-offline-index.json no_backup/offline-maps/index.json" \
      > "${RUN_DIR}/offline-stage.log" 2>&1 || true
    ADB_TIMEOUT=120 adb_s shell am start -W -n "${COMPONENT}" > "${RUN_DIR}/am-start-offline.txt" 2>&1 || true
    if wait_for_text offline-package "Карта из офлайн-пакета «Синтетический тестовый пакет RusMap»" 40; then
      pass "офлайн-пакет MBTiles подключён: баннер пакета показан"
      if offline_dump="$(ui_dump offline-attribution)" && ui_find "${offline_dump}" "Пакет «Синтетический тестовый пакет RusMap»: Синтетические тестовые тайлы RusMap (не карта)" > /dev/null; then
        pass "атрибуция пакета показана вместо обычной"
      else
        fail "атрибуция пакета не показана (ui-offline-attribution.xml)"
      fi
      sleep 8
      screenshot "06-offline-package"
    else
      fail "офлайн-пакет MBTiles не подключился (ui-offline-package.xml, offline-stage.log)"
    fi
    app_healthy "офлайн-пакет"
  else
    fail "не удалось создать синтетический пакет MBTiles (make-test-mbtiles.log)"
  fi
  app_healthy "итог"
fi

# --- Evidence ----------------------------------------------------------------------------------------------------
pid="$(adb_s shell pidof "${PACKAGE}" 2>/dev/null | tr -d '\r' || true)"
if [[ -n "${pid}" ]]; then
  adb_s logcat -d -v threadtime --pid="${pid}" 2>/dev/null | tail -n 400 > "${RUN_DIR}/logcat-app.txt" || true
fi
adb_s logcat -d -b crash -v threadtime > "${RUN_DIR}/logcat-crash.txt" 2>/dev/null || true
adb_s logcat -d -v threadtime 2>/dev/null | grep -E "AndroidRuntime|FATAL|ANR|${PACKAGE}|mbgl|maplibre" | tail -n 300 \
  > "${RUN_DIR}/logcat-excerpt.txt" || true
info "logcat: logcat-app.txt ($(wc -l < "${RUN_DIR}/logcat-app.txt" 2>/dev/null || echo 0) строк), logcat-crash.txt ($(wc -l < "${RUN_DIR}/logcat-crash.txt") строк), logcat-excerpt.txt"

if (( failures > 0 )); then
  result RESULT "FAIL (${failures})"
  exit 1
fi
result RESULT "PASS"
