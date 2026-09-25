# CONTINUATION — как продолжить автономную сборку RusMap

Актуальное состояние на момент последней записи. При возобновлении: прочитать этот файл, `PLAN.md`,
`git log --oneline | head`, `git status`, затем продолжить с первого невыполненного пункта.

## Состояние
- [x] Инвентаризация, PLAN.md, начальный FEATURE_MATRIX.md, скрипты инструментария, Git.
- [ ] Установка инструментария (`./scripts/bootstrap-toolchain.sh`) — запущена.
- [ ] Каркас Gradle + вертикальный срез.

## Команды
```bash
cd /mnt/storage500/hermes/claude-workspaces/rusmap-android
./scripts/bootstrap-toolchain.sh      # идемпотентно
source scripts/env.sh
./scripts/test.sh                     # testDebugUnitTest
./gradlew --no-daemon lintDebug assembleDebug
```
