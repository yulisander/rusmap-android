# BUILD COMPLETE — RusMap Android

Created on 2026-09-25, after the full acceptance gate had been executed and passed. The full evidence is in
[FINAL_REPORT.md](FINAL_REPORT.md).

- Gradle verification ran from scratch (`clean`, build cache off) on commit `d8c94aa`. The final commit
  only adds or updates Markdown files.
- `./gradlew --no-daemon testDebugUnitTest`: BUILD SUCCESSFUL, 142 tests (42 domain + 38 data + 62 app),
  0 failures.
- `./gradlew --no-daemon lintDebug`: BUILD SUCCESSFUL, 0 errors, 0 warnings, 1 informational hint (a newer
  Gradle version is available).
- `./gradlew --no-daemon assembleDebug`: BUILD SUCCESSFUL. `app/build/outputs/apk/debug/app-debug.apk` is
  51,935,426 bytes, SHA-256 `ca88216a29a2d910841734266b37245118e751492af21ae644fd50076de1fae0`.
- Application ID is `com.alex.rusmap`, the default UI strings are Russian, and the only locale is `ru`.
- A second `scripts/bootstrap-toolchain.sh` run was a no-op. A clean clone built with the documented scripts
  in an empty environment and produced a byte-identical APK.
- No secrets are committed, no Gradle daemon or emulator is left running, and nothing was written to `$HOME`.
- The watchdog command `source scripts/env.sh && ./scripts/test.sh && ./gradlew --no-daemon lintDebug
  assembleDebug` exits with code 0 on the final tree.
