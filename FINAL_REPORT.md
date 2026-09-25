# RusMap Android — final report

Date: 2026-09-25 · Repository: `/mnt/storage500/hermes/claude-workspaces/rusmap-android` (branch `main`) ·
Gradle checks ran on commit `d8c94aa`. The final commit changes only Markdown files (this report,
`BUILD_COMPLETE.md`, `CONTINUATION.md`), and the operator's gate command was run again on that final
working tree (section 9).

## 1. Outcome

RusMap (`com.alex.rusmap`) is a compiling, tested Android map app with a Russian UI, built on open data:
OpenStreetMap vector tiles from OpenFreeMap rendered natively by MapLibre, Nominatim geocoding, FOSSGIS OSRM
routing and an optional Overpass POI adapter. **All acceptance-gate checks were executed and passed**
(section 3).

KakaoMap inspired the breadth of features, but RusMap is not KakaoMap and does not claim parity. It uses no Kakao
names, assets, code or data. Kakao-only data (the POI corpus with reviews, live Korean transit, traffic, Roadview
and indoor plans) sits behind provider interfaces. Without a provider the UI says «Требуется поставщик данных».
The fictional fixtures appear only in an explicit demo mode and always carry a «ДЕМО» label.
[FEATURE_MATRIX.md](FEATURE_MATRIX.md) marks each KakaoMap capability as implemented, partial, provider-required
or out-of-scope, with evidence.

## 2. What was built

| Module | Contents |
|---|---|
| `:core:domain` (Kotlin/JVM) | models, provider contracts, `AppError`/`Outcome` error model, geometry and polyline codec, Russian formatters (plurals, distance, duration, coordinates, opening hours), Russian manoeuvre instructions, route progress/simulation/reroute policy, rate limiter, TTL cache, local suggestions, deep links, use cases; test fixtures with deterministic fake providers and repositories |
| `:core:data` (Kotlin/JVM) | `HttpGateway` (cache-first, per-host rate limits, 429 cool-down, stale cache when offline), Nominatim, OSRM and Overpass adapters, map-style loader, localizer and offline fallback style, strict versioned JSON export/import, demo and provider-required implementations |
| `:app` (Android) | Room v2 with an exported schema and a 1→2 migration, DataStore settings, provider registry, platform `LocationManager` location, TTS voice guide, SAF documents, MapLibre host (`AndroidView`), Material 3 Compose UI, ViewModels, manual DI container |

Main user-facing features: native map (pan, zoom, rotate, tilt, reset north, compass, scale bar, 2D/3D
buildings, 5 styles plus automatic day/night selection, Russian labels with the local/Korean name kept, a
permanent attribution line and a licences screen). Location follows the user with a follow mode and asks for
permission only when needed. Search is submit-only against Nominatim, with local debounced suggestions and a
recent-search history. You can also browse 10 POI categories, drop a pin with a long press to reverse-geocode
it, and open a place card with copy/share/open actions. Routes cover car, walking and cycling, with waypoints,
alternatives, Russian step lists, fit-to-route, honestly disabled avoid options, sharing and deep links. A
navigation preview simulates the drive, with a next-step card, progress, Russian TTS and rerouting. Favourites
support groups, colours, icons, notes and undo, plus Home and Work shortcuts. Search and route history can be
cleared item by item or all at once, and saved routes stay viewable offline. User data can be exported and
imported as JSON through SAF. Settings cover theme, units, coordinates, voice, privacy, cache, provider
endpoints and demo mode, and there is a first-run screen. Transit, traffic, panoramas and indoor plans have
provider-required and demo modes.

## 3. Acceptance gate — commands and actual results

Host: Linux x86_64, 4 cores, 7.7 GiB RAM (≈3–4 GiB free, swap almost full), JDK 17.0.20.1 (Temurin),
Gradle 9.7.1, AGP 9.4.1. The run started from a cleaned build with the build cache disabled, so every task
really executed (logs: `/mnt/storage500/hermes/android-toolchain/logs/final-gate/`):

```bash
source scripts/env.sh
./gradlew --no-daemon clean
./scripts/test.sh --no-build-cache                       # ./gradlew --no-daemon testDebugUnitTest --no-build-cache
./gradlew --no-daemon lintDebug assembleDebug --no-build-cache
```

| Step | Result | Wall time | Gradle tasks |
|---|---|---|---|
| `clean` | BUILD SUCCESSFUL | 12 s | 3 executed |
| `testDebugUnitTest` (all three modules) | BUILD SUCCESSFUL: **142 tests, 0 failures, 0 errors, 0 skipped** | 2 min 45 s | 46 executed (none from cache) |
| `lintDebug assembleDebug` | BUILD SUCCESSFUL: lint **0 errors, 0 warnings**, 1 informational hint | 3 min 39 s | 36 executed, 30 up to date (built earlier in the same run) |

The Kotlin compiler gave no warnings in any module; Gradle did not write a problems report. An identical
from-scratch run on the previous commit `4a66bc4` also passed (tests 3 min 20 s, lint + assemble
4 min 19 s). Its only compiler warning was the deprecated v1 `createComposeRule` in a test, which `d8c94aa`
replaced with the v2 API before the gate was run again.

Test breakdown (from the JUnit XML results):

- `:core:domain`: 42 tests (`FormatTest` 6, `GeoTest` 9, `RouteLogicTest` 8, `SearchAndLinksTest` 9,
  `UseCaseTest` 4, `UtilTest` 6).
- `:core:data`: 38 tests (`DemoProvidersTest` 5, `EndpointAndStyleLoaderTest` 2, `HttpGatewayTest` 7,
  `NominatimTest` 9, `OsrmTest` 4, `StyleAndOverpassTest` 5, `UserDataJsonTest` 6).
- `:app` (Robolectric API 35 where Android is needed): 62 tests (`MapViewModelTest` 13, `ComposeScreensTest` 11,
  `RouteViewModelTest` 6, `SearchViewModelTest` 6, `NavigationViewModelTest` 5, `RoomRepositoriesTest` 5,
  `ResourcesTest` 3, `MigrationTest` 2, `DataTransferViewModelTest` 2, `FavoritesViewModelTest` 2,
  `MapLayoutMathTest` 2, `SettingsViewModelTest` 2, `SettingsRepositoryTest` 1, `AppViewModelTest` 1,
  `TransitViewModelTest` 1).

Lint (`app/build/reports/lint-results-debug.{html,xml,sarif,txt}`, dependencies checked, `abortOnError=true`)
reported `0 errors, 0 warnings, 1 hint`. The hint is `AndroidGradlePluginVersion`: “A newer version of Gradle
than 9.7.1 is available: 9.8.0”. The pin is deliberate (section 8).

APK facts:

- File: `app/build/outputs/apk/debug/app-debug.apk`, 51,935,426 bytes.
- SHA-256: `ca88216a29a2d910841734266b37245118e751492af21ae644fd50076de1fae0`.
- `aapt2 dump badging`: `package: name='com.alex.rusmap' versionCode='1' versionName='0.1.0'`, `minSdkVersion:'26'`,
  `targetSdkVersion:'37'`, `compileSdkVersion='37'`, label `RusMap`, launchable activity
  `com.alex.rusmap.MainActivity`, locales: default + `ru`, native code `arm64-v8a`, `armeabi-v7a`, `x86_64`.
- Permissions: `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_COARSE_LOCATION`, `ACCESS_FINE_LOCATION`, plus
  AndroidX's signature-level `com.alex.rusmap.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`, which is documented in
  `PRIVACY.md`.
- `apksigner verify --print-certs`: signed with the auto-generated debug certificate `C=US, O=Android, CN=Android
  Debug`, which lives in the toolchain directory and is not committed.

| Acceptance criterion | Result | Evidence |
|---|---|---|
| Idempotent toolchain bootstrap, no global installs | pass | section 4: second run downloads nothing; everything lives in `/mnt/storage500/hermes/android-toolchain`; no `sudo`; nothing is written to `$HOME` |
| `./gradlew --no-daemon testDebugUnitTest` | pass | 142 tests (42 domain + 38 data + 62 app): 0 failures, 0 errors, 0 skipped |
| `./gradlew --no-daemon lintDebug`, no unresolved high-severity findings | pass | `0 errors, 0 warnings, 1 hint` (a newer Gradle version is available) |
| `./gradlew --no-daemon assembleDebug` | pass | `BUILD SUCCESSFUL` |
| Debug APK exists and is non-empty | pass | `app/build/outputs/apk/debug/app-debug.apk`, 51,935,426 bytes |
| Application ID `com.alex.rusmap`, Russian UI/default strings | pass | `aapt2 dump badging`: `package: name='com.alex.rusmap'`, `locales: 'ru'`; `ResourcesTest` checks that every translatable default string with letters contains Cyrillic (more than 300 strings) and that there is no other UI language; `values/strings.xml` is the only string table |
| Deterministic fake tests for the map/search/route provider interfaces | pass | `FakeGeocoder`, `FakePoiProvider`, `FakeRouteProvider` (`core/domain/src/testFixtures`), `FakeStyleSource`, `FakeProviderSource`, `FakeLocationSource` (`app/src/test/.../testing/TestSupport.kt`) drive `MapViewModelTest`, `SearchViewModelTest`, `RouteViewModelTest`, `NavigationViewModelTest`, `UseCaseTest`; real adapters replay recorded responses through a local MockWebServer (`NominatimTest`, `OsrmTest`, `StyleAndOverpassTest`, `HttpGatewayTest`); no test touches the public network |
| Room persistence and JSON import validation tested | pass | `RoomRepositoriesTest`, `MigrationTest` (creates a real v1 database from `app/schemas/.../1.json` and opens it with v2), `SettingsRepositoryTest`; `UserDataJsonTest` (round trip; rejects foreign formats, other versions, broken JSON, unknown or missing fields, bad coordinates, missing group references, unknown colours and travel modes, over-long text, bad timestamps, duplicate IDs, corrupt geometry, oversized files), `DataTransferViewModelTest` |
| No API key/secret/private token committed | pass | section 9 (scan) |
| No live/demo ambiguity for transit/traffic/Roadview/indoor | pass | demo mode is off by default and turning it on needs a confirmation; without a provider these screens show «Требуется поставщик данных»; demo data is typed `DataOrigin.DEMO` and always shown with «ДЕМО» badges, a banner and a «не фотография» watermark; demo names are prefixed «Демо-»; tests in `DemoProvidersTest`, `ComposeScreensTest`, `TransitViewModelTest`, `RouteViewModelTest` |
| A clean clone builds with the documented scripts | pass | section 5 |
| `git status --short` empty after the final commit | checked right after the commit | section 9 |

## 4. Toolchain (`/mnt/storage500/hermes/android-toolchain`)

| Component | Version | Source | Checksum (verified by the script) |
|---|---|---|---|
| JDK | Temurin 17.0.20.1+1 (Linux x64) | github.com/adoptium/temurin17-binaries | SHA-256 `3808d1d15e3ec6bd5b84057fb5d84c33d8a1536a258146bcea2e603fc726e08e` |
| Android cmdline-tools | 23.0 (`commandlinetools-linux-16111833_latest.zip`) | dl.google.com | SHA-1 `e025545c62a8e64c7559119566a569fb1dec5f60` |
| platform-tools | 37.0.1 | sdkmanager | — |
| platforms | `android-37.0` | sdkmanager | — |
| build-tools | 36.0.0 | sdkmanager | — |
| Gradle | 9.7.1 (wrapper) | services.gradle.org | distribution SHA-256 pinned in `gradle-wrapper.properties` |

`scripts/env.sh` exports `JAVA_HOME`, `ANDROID_HOME`, `ANDROID_SDK_ROOT`, `PATH`, `GRADLE_USER_HOME`,
`ANDROID_USER_HOME`/`ANDROID_PREFS_ROOT`, and points Java preferences at the toolchain directory. No shell
profile is changed, and `~/.gradle`, `~/.android`, `~/.java`, `~/.m2` and `~/.kotlin` do not exist. The script
writes `TOOLCHAIN_MANIFEST.txt` in the toolchain directory with the versions, URLs and checksums.

Idempotency check: `./scripts/bootstrap-toolchain.sh` was run again from the clean clone (section 5) in an empty
environment (`env -i HOME=… PATH=/usr/local/bin:/usr/bin:/bin`) and finished in 12.9 s. It found the JDK and
cmdline-tools already installed, `sdkmanager` found platform-tools, `platforms;android-37.0` and
`build-tools;36.0.0` present, and nothing was downloaded. `gradlew --version` reported Gradle 9.7.1 on the
toolchain JDK. The only file it rewrote is `TOOLCHAIN_MANIFEST.txt` (new timestamp, same contents).
Disk use: JDK 318 MB, Android SDK 486 MB, Gradle distribution 164 MB, downloaded archives 502 MB, Gradle
user home (dependencies and caches) 3.5 GB.

## 5. Clean-clone check

The local repository was cloned at `d8c94aa` into `/mnt/storage500/hermes/android-toolchain/clean-clone-check/`
(deleted afterwards). Only the documented scripts were then run, in an empty environment (`env -i`), so the
scripts had to set up `JAVA_HOME`, the SDK and `PATH` themselves:

| Step | Result | Wall time |
|---|---|---|
| `./scripts/bootstrap-toolchain.sh` | success, nothing downloaded | 12.9 s |
| `./scripts/test.sh` | BUILD SUCCESSFUL; 46 tasks (19 executed, 27 from the shared build cache) | 2 min 10 s |
| `./scripts/build-debug.sh` | BUILD SUCCESSFUL; APK 51,935,426 bytes, non-empty check passed | 1 min 6 s |

The clone's APK is byte-identical to the from-scratch APK in section 3 (same SHA-256 `ca88216a…fae0`). The
clone's `git status --short` was empty after the build because build outputs are ignored. The Gradle dependency
cache in the toolchain directory was warm; a completely fresh machine also downloads the dependencies
(about 3.5 GB of Gradle user home) on its first build.

## 6. Build baseline

AGP 9.4.1 (built-in Kotlin), Kotlin 2.4.20, KSP 2.3.12, Compose BOM 2026.09.00 (Material 3), Room 2.8.5,
DataStore 1.2.1, Lifecycle 2.11.0, Activity Compose 1.13.0, coroutines 1.11.0, kotlinx.serialization 1.11.0,
OkHttp 4.12.0, MapLibre Native Android `android-sdk-opengl` 13.6.1. Test stack: JUnit 4.13.2, Robolectric 4.17
(offline runtime `android-all-instrumented` API 35), Turbine 1.2.1, MockWebServer 4.12.0. `compileSdk`/`targetSdk`
37, `minSdk` 26. All versions sit in `gradle/libs.versions.toml`. Gradle dependency locking covers every
configuration, including the plugin classpath (`*.lockfile` files are committed). The build runs with the
configuration cache and the build cache, and uses tight memory settings: `-Xmx2g`, sequential tasks, and the
Kotlin compiler in-process.

## 7. Independent reviews and fixes

Five independent reviews were done by separate agents. They were static: code reading only, with no Gradle runs
and no device. Every finding below was fixed in `ad3579c` (follow-ups in `21f69d5` and `e7e3ea8`), and the full
gate was run again.

| Review | Findings | Resolution |
|---|---|---|
| Architecture/correctness | HIGH: a stale `Style` callback could overwrite the current style, and then `IllegalStateException` crashes the app on overlay updates. MEDIUM: `runCatching` silently hid overlay installation failures | Each style load gets a generation number, callbacks are accepted only when `m.style === loaded`, and overlay updates are guarded. Installation failures are logged (debug builds only) and the map falls back to the offline grid |
| Privacy/security | No exploitable issues. Informational: no certificate pinning; user-entered endpoints (https only, no credentials) | Documented in `PRIVACY.md`/`PROVIDERS.md`. Earlier hardening: `ACCESS_WIFI_STATE` removed from the merged manifest, backups disabled for all API levels, cleartext forbidden, no location in logs, MapLibre request-URL logging off |
| Provider policy | MEDIUM: Overpass POI results were credited to Nominatim. LOW: style requests were not paced for user-configured hosts | Attribution now follows the provider that answered. Style requests are limited to 1 req/s per host |
| Accessibility | HIGH: the indoor plan could not be used with TalkBack or switch access, and room labels disappeared at large font sizes. MEDIUM: route alternatives lacked radio semantics, colour swatches were under 48dp, room kind was shown by colour only. LOW: panorama heading was not announced, and the demo badge description was hard-coded | Added a selectable room list with kinds under the plan, dp-sized plan labels, `selectable(role = RadioButton)` route cards, 48dp swatches, a live-region heading and a string-resource badge description |
| UX and Russian copy | HIGH: removing a favourite from the place card had no undo, and clearing history from Settings had no confirmation. MEDIUM: nested guillemets. LOW: missing ДЕМО badge in the layers sheet, a calqued gesture description, mixed «ДЕМО» separators, awkward merge/ramp phrasing | Undo snackbar; confirmation dialogs; rewritten strings; «ДЕМО» badges on the demo panorama and indoor entries; unified «ДЕМО:»; «Перестройтесь в левый/правый поток», «Сверните направо на съезд» |

Follow-ups from self-review after the reviews: the stored map-cache limit now applies at startup; the camera
fits a newly calculated or selected route, and a «Показать весь маршрут» button does the same on demand, with
padding scaled to the map size; floating panels are capped at 640dp on wide screens.

Fixes made earlier during development and covered by tests include: a navigation reroute cancelled its own
coroutine; the progress tracker jumped along out-and-back routes; a recursion bug in search actions; and the
route-history `viaJson` column needed a migration.

## 8. Known limitations

- **No live GPS turn-by-turn navigation.** The navigation preview is a simulation (manoeuvre card, progress,
  voice, reroute when you leave the route). The simulation is tested; real driving was not.
- **Transit, traffic, Roadview/panoramas, indoor plans, satellite imagery:** no licensed provider, so these
  are provider-required. Demo mode shows only fictional fixtures.
- **Search:** Nominatim policy forbids keystroke autocomplete, so remote search runs only on submit.
  Result quality and POI coverage depend on OpenStreetMap. There are no reviews, ratings or photos.
- **Routing:** the FOSSGIS OSRM demo servers have no traffic, no avoid options (the toggles are visibly
  disabled) and no SLA; they are not meant for production traffic. Endpoints can be edited
  ([PROVIDERS.md](PROVIDERS.md)).
- **Offline:** there is no offline region download, because the public OpenFreeMap instance forbids bulk
  downloads. Offline you get the ambient tile cache with size limit and clearing, cached API responses, a
  fallback grid, and saved places and routes.
- **Testing scope:** JVM and Robolectric tests only. Robolectric runs on API 35 because its API 36/37 runtimes
  need Java 21 and the toolchain is JDK 17. MapLibre's native OpenGL rendering is not exercised in tests.
  No instrumented or emulator tests were run, the app was not run on a device, and TalkBack was not checked by
  hand.
- **Build scope:** debug APK only, signed with the auto-generated debug key. Release signing and publishing
  were out of scope by rule; the release R8 configuration is in place but has never been built.
- **Size:** the APK is about 52 MB because it bundles MapLibre native libraries for three ABIs.
- **Tablets:** adaptive navigation (bottom bar or rail) and capped panel widths, but no dedicated two-pane layout.
- **Voice:** needs a Russian TTS voice installed on the device.
- **Lint:** the one remaining informational hint says Gradle 9.8.0 is available. 9.7.1 is pinned on purpose;
  9.8.0 came out a day before the build.

## 9. Repository hygiene and final state

- **Operator gate command on the final tree.** `bash -lc 'source scripts/env.sh && ./scripts/test.sh && ./gradlew
  --no-daemon lintDebug assembleDebug'` (the watchdog's command) returned exit code 0 in 38 s. Every task was up to
  date except `:app:lintDebug`, which is a non-cacheable report task. The APK SHA-256 was unchanged.
- **Secrets.** `git grep -I -i -E '(api[_-]?key|secret|passw(or)?d|private[_-]?key|access[_-]?token|bearer
  |authorization:|BEGIN (RSA|EC|OPENSSH|PRIVATE)|AKIA…|ghp_…|xox[bap]-|sk-…)'` over all 191 tracked files found
  one false positive: `EndpointValidator.kt` rejects URLs with an embedded password. No keystores, no
  `local.properties` and no provider keys are tracked; the app uses no keys at all. The optional contact for the
  provider User-Agent is a build property (`-Prusmap.providerContact`) and is empty by default.
- **Telemetry.** There are no telemetry, analytics, advertising or crash-reporting dependencies (see the
  lockfiles), and nothing is uploaded in the background (`PRIVACY.md`).
- **Harness files.** The local harness files (`.autonomous/`, `AUTONOMOUS_BUILD_PROMPT.md`,
  `AUTONOMOUS_SCHEDULE.json`, `run-claude-cycle.sh`, `watchdog.py`, `__pycache__/`) are in `.gitignore`.
- **Processes.** After the last Gradle run, no `GradleDaemon`, `GradleWorkerMain`, `KotlinCompileDaemon`, adb
  server or emulator process was running. `--no-daemon` builds use single-use daemons that exit with the build,
  and Kotlin compiles in-process.
- **Home directory.** `~/.gradle`, `~/.android`, `~/.java`, `~/.m2` and `~/.kotlin` do not exist. All work stayed
  inside the project and toolchain directories, and the logs of the final runs are in
  `/mnt/storage500/hermes/android-toolchain/logs/final-gate/`.
- **History.** The commits are `59cd518` plan and bootstrap scripts; `c4c5c92` build skeleton and domain layer;
  `f433a9c` data layer; `5ef5259` Android app; `e4221e8` continuation notes; `56d03e2` app tests and a reroute fix;
  `b63d4cc` lint-clean, locks and docs; `ad3579c` review fixes; `21f69d5` wide-screen panels; `e7e3ea8`
  fit-to-route; `4a66bc4` doc updates; `d8c94aa` v2 Compose test rule; and then the final documentation commit.
- **Final state.** `git status --short` must be empty after the final commit. The agent checks it right after
  committing, and the watchdog checks it again independently.

## 10. How to reproduce

```bash
cd /mnt/storage500/hermes/claude-workspaces/rusmap-android
./scripts/bootstrap-toolchain.sh          # idempotent; JDK 17 + Android SDK into /mnt/storage500/hermes/android-toolchain
source scripts/env.sh
./scripts/test.sh                         # ./gradlew --no-daemon testDebugUnitTest
./gradlew --no-daemon lintDebug           # report: app/build/reports/lint-results-debug.html
./scripts/build-debug.sh                  # app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

The Russian user documentation is in [README.md](README.md). The other docs are [ARCHITECTURE.md](ARCHITECTURE.md),
[PROVIDERS.md](PROVIDERS.md), [PRIVACY.md](PRIVACY.md), [PLAN.md](PLAN.md) and [CONTINUATION.md](CONTINUATION.md).
