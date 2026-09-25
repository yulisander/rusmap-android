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
- [x] Повторный запуск bootstrap идемпотентен (без загрузок); ранняя проверка чистого клона пройдена.
- [ ] Финальный прогон приёмки с нуля (`clean`, `--no-build-cache`) и проверка чистого клона на итоговом коммите.
- [ ] FINAL_REPORT.md, BUILD_COMPLETE.md, финальный коммит, пустой `git status`.

## Команды
```bash
cd /mnt/storage500/hermes/claude-workspaces/rusmap-android
./scripts/bootstrap-toolchain.sh      # идемпотентно
source scripts/env.sh
./scripts/test.sh                     # testDebugUnitTest всех модулей
./gradlew --no-daemon lintDebug assembleDebug
```

## Заметки
- ФС NTFS/fuseblk: `core.fileMode=false`; исполняемость скриптов задана через `git update-index --chmod=+x`.
- ОЗУ мало (~3 ГиБ свободно): задачи Gradle последовательные, `-Xmx2g`, тесты 1280 МБ, Kotlin in-process.
- `env.sh` задаёт `ANDROID_PREFS_ROOT`/`ANDROID_USER_HOME` и `-Djava.util.prefs.userRoot`, чтобы ничего не писалось в `$HOME`.
- Robolectric 4.17 требует Java 21 для API 36/37 → тесты Robolectric на API 35 (`robolectric.properties`).
