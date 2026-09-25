# CONTINUATION — как продолжить автономную сборку RusMap

При возобновлении: прочитать этот файл, `PLAN.md`, `git log --oneline | head`, `git status`,
затем продолжить с первого невыполненного пункта. Инструментарий уже установлен в
`/mnt/storage500/hermes/android-toolchain` (повторный запуск bootstrap идемпотентен).

## Состояние (обновлять после каждого этапа)
- [x] PLAN.md, FEATURE_MATRIX.md, скрипты, Git.
- [x] Инструментарий: JDK 17.0.20.1, cmdline-tools 23.0, platform android-37.0, build-tools 36.0.0, Gradle 9.7.1.
- [x] :core:domain, :core:data, :app реализованы; `assembleDebug` проходит.
- [x] Тесты: 42 + 38 + 62 = 142 (JVM, MockWebServer, Robolectric API 35), все проходят.
- [x] `lintDebug`: 0 ошибок, 0 предупреждений (1 подсказка: доступен Gradle 9.8.0, осознанно закреплён 9.7.1).
- [x] Lock-файлы зависимостей.
- [x] Независимые ревью (архитектура, приватность, политика поставщиков, доступность, UX) и исправления.
- [x] Документы: README, ARCHITECTURE, FEATURE_MATRIX, PRIVACY, PROVIDERS.
- [x] Повторный запуск bootstrap идемпотентен (12,9 с, без загрузок).
- [x] Финальный прогон приёмки с нуля (`clean`, `--no-build-cache`) на `d8c94aa`: 142 теста без ошибок,
      lint — 0 ошибок / 0 предупреждений / 1 подсказка, APK 51 935 426 байт; команда сторожа на итоговом дереве — код 0.
- [x] Чистый клон: `bootstrap-toolchain.sh`, `test.sh`, `build-debug.sh` в пустом окружении — успешно, APK побайтно совпадает.
- [x] FINAL_REPORT.md, BUILD_COMPLETE.md, финальный коммит.

## Фаза 2 (PHASE2_REQUEST.md) — состояние
Фаза 2 завершена: `PHASE2_COMPLETE.md`, подробности и фактические результаты — `FINAL_REPORT.md`, часть II.
- [x] Навигация по GPS (`GuidanceEngine`, `FixAssessor`, живой режим `NavigationViewModel`) + тесты — коммит 02994b1.
- [x] Эмулятор: `bootstrap-toolchain.sh --with-emulator`, `scripts/device-smoke.sh`, `scripts/apk-verify.sh`.
  Образ ATD выключает отрисовку приложений (`debug.hwui.drawing_enabled=0`) — скрипт её включает; `-gpu guest`
  перегружал AVD, по умолчанию `swiftshader_indirect`; планшет — окно 1280×800 dp при 160 dpi (на 2560×1600
  программная графика не справлялась). MapLibre на программной графике рисует символьные слои неверно.
- [x] Планшет: `AdaptiveLayout.kt` (две панели от 840 dp) + `AdaptiveLayoutTest`; на эмуляторе две панели подтверждены.
- [x] Подсказки Photon (опционально), GPX (кодек + UI), офлайн-пакеты MBTiles (хранилище, проверка, стиль, UI).
- [x] USER_GUIDE.md, обновлены README/PRIVACY/PROVIDERS/ARCHITECTURE/FEATURE_MATRIX.
- [x] Три независимых ревью (навигация; жизненный цикл/безопасность; UX/доступность/честность), исправления — f425393;
  после ревью: предупреждение компилятора (58d5bf2), обрезанные подписи вкладок режимов в боковой панели (4bcc507).
- [x] Приёмка Фазы 2 с нуля (`clean`, `--no-build-cache`) на 4bcc507: 211 тестов без ошибок, lint — 0 ошибок /
  0 предупреждений / 1 подсказка, APK 52 142 317 байт; смоук на эмуляторе с финальным APK — телефон и планшет PASS;
  команда сторожа — код 0.
- [x] Раздел Фазы 2 в FINAL_REPORT.md, PHASE2_COMPLETE.md, коммит, пустой `git status`.

Приёмку запускать отвязанной от сессии (`setsid`, см. `/mnt/storage500/hermes/android-toolchain/logs/run-phase2-gate.sh`):
в режиме `claude --print` фоновые задачи погибают вместе с сессией. Память хоста мала (~3 ГБ свободно при 7,7 ГБ):
эмулятор (≈3 ГБ) и Gradle не запускать одновременно; при нехватке — `RUSMAP_AVD_RAM_MB=1536 ./scripts/device-smoke.sh`.

## Миссия Фазы 1 завершена
Приёмка пройдена (подробности и фактические результаты — `FINAL_REPORT.md`). При возобновлении достаточно
проверить: `git status --short` пуст, команда из раздела «Команды» проходит, APK существует. Если проверка
сторожа не прошла — открыть `.autonomous/watchdog-verification.log`, исправить причину, повторить приёмку и
обновить `FINAL_REPORT.md`. Возможные дальнейшие шаги (вне объёма задания): лицензированные поставщики
транспорта/пробок/панорам, проверка навигации по GPS на реальном устройстве, фоновая навигация (foreground service),
инструментальные тесты и проверка TalkBack.

## Команды
```bash
cd /mnt/storage500/hermes/claude-workspaces/rusmap-android
./scripts/bootstrap-toolchain.sh      # идемпотентно
source scripts/env.sh
./scripts/test.sh                     # testDebugUnitTest всех модулей
./gradlew --no-daemon lintDebug assembleDebug
./scripts/device-smoke.sh --profile phone    # после bootstrap-toolchain.sh --with-emulator; не вместе с Gradle
RUSMAP_BOOT_TIMEOUT_S=900 ./scripts/device-smoke.sh --profile tablet
```

## Заметки
- ФС NTFS/fuseblk: `core.fileMode=false`; исполняемость скриптов задана через `git update-index --chmod=+x`.
- ОЗУ мало (~3 ГиБ свободно): задачи Gradle последовательные, `-Xmx2g`, тесты 1280 МБ, Kotlin in-process.
- `env.sh` задаёт `ANDROID_PREFS_ROOT`/`ANDROID_USER_HOME` и `-Djava.util.prefs.userRoot`, чтобы ничего не писалось в `$HOME`.
- Robolectric 4.17 требует Java 21 для API 36/37 → тесты Robolectric на API 35 (`robolectric.properties`).
