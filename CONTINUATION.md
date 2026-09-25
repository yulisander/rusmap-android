# CONTINUATION — как продолжить автономную сборку RusMap

При возобновлении: прочитать этот файл, `PLAN.md`, `git log --oneline | head`, `git status`,
затем продолжить с первого невыполненного пункта. Инструментарий уже установлен в
`/mnt/storage500/hermes/android-toolchain` (повторный запуск bootstrap идемпотентен).

## Состояние (обновлять после каждого этапа)
- [x] PLAN.md, начальный FEATURE_MATRIX.md, скрипты, Git.
- [x] Инструментарий: JDK 17.0.20.1, cmdline-tools 23.0, platform android-37.0, build-tools 36.0.0, Gradle 9.7.1.
- [x] :core:domain (+42 теста), :core:data (+38 тестов, MockWebServer на записанных фикстурах).
- [x] :app — Room v2 (+миграция 1→2), DataStore, реестр поставщиков, MapLibre, все экраны; `assembleDebug` проходит.
- [ ] Тесты :app (ViewModel на фейках, Room/миграция на Robolectric, Compose UI на Robolectric).
- [ ] `lintDebug` без ошибок, блокировка зависимостей (`--write-locks`).
- [ ] Независимые ревью (архитектура, приватность/безопасность, политика поставщиков, доступность, UX) и исправления.
- [ ] Документы: README (рус.), ARCHITECTURE, FEATURE_MATRIX (с доказательствами), PRIVACY (рус.), PROVIDERS, FINAL_REPORT.
- [ ] Проверка чистого клона, отсутствие демонов, BUILD_COMPLETE.md, финальный коммит.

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
- ОЗУ мало (~3 ГиБ свободно): Kotlin компилируется in-process, `org.gradle.workers.max=3`.
- `env.sh` задаёт `ANDROID_PREFS_ROOT`/`ANDROID_USER_HOME` и `-Djava.util.prefs.userRoot`, чтобы ничего не писалось в `$HOME`.
