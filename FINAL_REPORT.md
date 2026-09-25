# RusMap Android — final report

This report has two parts. **Part I (sections 1–10)** is the Phase 1 report as committed in `8c362ce`, kept
unchanged as history. **[Part II (sections 11–18)](#part-ii--phase-2)** covers Phase 2 (`PHASE2_REQUEST.md`). Where
the two disagree, Part II is current. In particular, Part I's limitations «no live GPS navigation», «no two-pane
tablet layout», «no emulator tests» and «no offline maps beyond the cache» were addressed in Phase 2.

# Part I — Phase 1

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

# Part II — Phase 2

Date: 2026-09-25/26 · Mission: `PHASE2_REQUEST.md` (an operator file, not committed) · Phase 2 code commits: `02994b1`,
`f425393`, `58d5bf2` and `4bcc507`. The final from-scratch Gradle gate ran on `4bcc507` (section 12), and the final
emulator smoke runs used the APK built by that gate (section 13). The final commit changes only Markdown files (this
report, `PHASE2_COMPLETE.md`, `CONTINUATION.md`, `PLAN.md`, `FEATURE_MATRIX.md`, `README.md` and `ARCHITECTURE.md`)
and the exit-code comment line of `scripts/device-smoke.sh`. The watchdog command was run again on the final working
tree (section 17).

## 11. Phase 2 outcome

All six mandatory items were implemented and verified with real commands. Phase 1 tests were not removed or
weakened: the only lines deleted from Phase 1 test files adapt constructor calls to new parameters.

| # | Item | What was built | Evidence |
|---|---|---|---|
| 1 | Live GPS navigation | **Shared guidance:** one `GuidanceEngine` (`:core:domain`) serves both live navigation and the simulated preview. **Fix filtering:** `FixAssessor` rejects fixes that are stale (older than 10 s by the monotonic clock), inaccurate (worse than 100 m, or NaN), out of order, or a single implausible jump (faster than 70 m/s, until confirmed). Coarse fixes (35–100 m, or unknown accuracy) still advance the progress, but they cannot mark the user as off the route or count towards a reroute. **Route matching:** leaving the route uses hysteresis (50 m out, 30 m back, plus an accuracy allowance); the heading resolves out-and-back streets; remaining time follows the provider's step durations. **Reroute:** needs at least 3 off-route fixes over at least 5 s; runs at most every 15 s, doubling after failures up to 120 s; no more than 6 in 10 minutes; always goes through the stops still ahead. **Signal watchdog:** reports no fix for 10 s as «Сигнал GPS потерян», a missing first fix after 30 s, and location services turned off. **Starting and controls:** starts only on «Начать навигацию» after an in-context permission rationale; pause, resume and stop. **Foreground only:** backgrounding suspends guidance and stops location updates (no foreground service, no background location permission), and returning resumes it; the screen stays on only while guiding. **Process death:** the destination, remaining stops and mode are restored from `SavedStateHandle`, and the user is offered to resume from a fresh fix. **Voice:** Russian TTS; the arrival is announced once. **Preview:** the simulated preview remains a separate mode, labelled «СИМУЛЯЦИЯ МАРШРУТА — это предпросмотр, а не навигация по GPS» | `GuidanceTest` (11). `LiveNavigationViewModelTest` (18): permission denied and location disabled, stale/inaccurate/coarse fixes, signal watchdog, first-fix timeout, reroute cooldown and storm cap, backoff, stop during a reroute, completed reroute, background/foreground, pause/resume, process-death restoration, corrupted saved state, resume without a fix, live vs simulation, stops ahead. `NavigationViewModelTest` (5, simulation). On the emulator: a live session driven by `adb emu geo fix` (section 13) |
| 2 | Emulator/device smoke gate | `bootstrap-toolchain.sh --with-emulator` (emulator 37.1.11 + `system-images;android-36;aosp_atd;x86_64`), `scripts/device-smoke.sh` (phone and tablet profiles), `scripts/apk-verify.sh` (static APK checks, also the fallback path), `scripts/make-test-mbtiles.py` (synthetic package) | Section 13: the **emulator path** ran for both profiles; the evidence is under `.autonomous/device-smoke/` |
| 3 | Adaptive tablet UI | `AdaptivePolicy` switches to two panes from 840 dp. `AdaptiveMapFrame` puts a 400 dp side pane left of the map; the map keeps its place in the composition, so a layout change does not recreate it. The pane follows the tab: search and place card, route planner and results, transit, or favourites. Settings, navigation and panoramas stay full-screen. Phones and narrow windows keep the floating panels. The pane has a `paneTitle` and is traversed before the map | `AdaptiveLayoutTest` (7, Compose on Robolectric at compact and expanded widths: layout choice, pane content, semantics, full-width map without a pane). Emulator tablet profile (section 13) |
| 4 | Lawful offline path | **MBTiles** chosen through SAF are copied into no-backup app storage and strictly validated: SQLite structure, tile format sniffed from the tile bytes, zoom range, bounds, and the OpenMapTiles schema for vector packages. Text metadata is stripped of HTML and control characters. The package page shows the metadata, a «Когда использовать» choice (only offline / always), deletion with confirmation, and the user's responsibility for the data rights. The package attribution replaces the regular one on the map. Limits: 4 GB, with free-space checks during the copy. No bulk download. **GPX 1.0/1.1** import/export through SAF maps favourites ↔ waypoints and saved routes ↔ tracks. DOCTYPE/ENTITY is refused before parsing (no XXE or entity expansion). Limits: 10 MB, 5,000 waypoints, 1,000 tracks, 200,000 points, 500 characters per text field. Coordinates are validated, and a bad file is rejected as a whole. Import only merges | `OfflineMapsTest` (7), `OfflinePackageStoreTest` (3, real SQLite files), `OfflineMapsViewModelTest` (2), `MapViewModelTest` (+2, package style), `GpxTest` (7), `DataTransferViewModelTest` (+2, GPX). On the emulator: a synthetic MBTiles package drawn through MapLibre's `mbtiles://` file source, with the package banner and attribution |
| 5 | Search extensibility | An `AutocompleteProvider` interface and a Photon-compatible adapter. **Off by default:** the user enters the endpoint; there are no keys or secrets. **Endpoint rules:** https only; the configured Nominatim host and `*.openstreetmap.org` are refused (case and trailing dot normalised). **Request rules:** at least 3 characters, 450 ms debounce, and a per-host limit of 2 requests/s; a request that would have to wait more than 500 ms is dropped instead of queued. The position is rounded to ~1 km. **Attribution:** «Подсказки: Photon, данные © участники OpenStreetMap (ODbL)» is shown next to the suggestions, and the search note says that the typed text is sent. Nominatim is still queried only on «Найти» | `PhotonTest` (7), `SearchViewModelTest` (+3), `FakeAutocompleteProvider` (test fixtures) |
| 6 | Quality | New Russian [USER_GUIDE.md](USER_GUIDE.md). README, PRIVACY, PROVIDERS, ARCHITECTURE, FEATURE_MATRIX, PLAN and CONTINUATION updated. Three independent reviews, with every HIGH and MEDIUM finding fixed, then a fourth review that verified the fixes (section 14). Every `partial` row re-reviewed (section 15). Demo labelling is unchanged from Phase 1 («ДЕМО» badges, banner, «Демо-» names, a «не фотография» watermark), and the live/simulation distinction was added | Sections 14–15 |

## 12. Phase 2 gate — commands and actual results

Same host as in Phase 1 (Linux x86_64, 4 cores, 7.7 GiB RAM, swap almost full during the runs). The final gate ran
from 2026-09-25T14:52:26Z to 15:01:18Z on `4bcc507`, from a cleaned build with the build cache disabled. The only
uncommitted change was this report. Logs: `/mnt/storage500/hermes/android-toolchain/logs/phase2-gate/`
(`start.txt`, `00-bootstrap.log` … `04-lint-assemble.log`, `status.txt`, `apk-verify.txt`,
`05-watchdog-command.log`). The runner (`logs/run-phase2-gate.sh`) is started with `setsid`, so a Claude session
that ends cannot kill the gate half-way. That is exactly what happened to the first attempt (see "Gate history"
below).

```bash
./scripts/bootstrap-toolchain.sh                   # idempotency
./scripts/bootstrap-toolchain.sh --with-emulator   # idempotency, including the emulator packages
source scripts/env.sh
./gradlew --no-daemon clean
./scripts/test.sh --no-build-cache                 # ./gradlew --no-daemon testDebugUnitTest --no-build-cache
./gradlew --no-daemon lintDebug assembleDebug --no-build-cache
```

| Step | Result | Wall time |
|---|---|---|
| `bootstrap-toolchain.sh` | exit 0; found the JDK, cmdline-tools, platform-tools, `platforms;android-37.0` and `build-tools;36.0.0`; nothing downloaded | 13.7 s |
| `bootstrap-toolchain.sh --with-emulator` | exit 0; KVM available; `emulator` and the system image already installed; nothing downloaded | 6.6 s |
| `clean` | BUILD SUCCESSFUL, 3 tasks executed | 15.5 s |
| `testDebugUnitTest` (all three modules) | BUILD SUCCESSFUL: **211 tests, 0 failures, 0 errors, 0 skipped**; 46 tasks, all executed (none from cache) | 3 min 45 s |
| `lintDebug assembleDebug` | BUILD SUCCESSFUL: lint **0 errors, 0 warnings**, 1 informational hint; 66 tasks (36 executed, 30 up to date from the test step of the same run) | 4 min 31 s |

The Kotlin compiler printed no warnings in any module, and the final run wrote no Gradle problems report. The only
report in the root `build/` directory, which the subprojects' `clean` does not remove, came from the `f425393` run:
it was the compiler warning that `58d5bf2` fixed. It was moved to that run's logs.

Idempotency: the two bootstrap runs changed only `TOOLCHAIN_MANIFEST.txt` (new timestamp) and two 41-byte index
references of the SDK manager (`android-sdk/.sdk/refs/head` and `refs/remote`). No archive in `downloads/` and no
package directory changed.

Test breakdown from the JUnit XML results (new classes in bold; Phase 1 had 42 + 38 + 62 = 142):

- `:core:domain`, 53 tests: `FormatTest` 6, `GeoTest` 9, **`GuidanceTest` 11**, `RouteLogicTest` 8,
  `SearchAndLinksTest` 9, `UseCaseTest` 4, `UtilTest` 6.
- `:core:data`, 59 tests: `DemoProvidersTest` 5, `EndpointAndStyleLoaderTest` 2, **`GpxTest` 7**, `HttpGatewayTest` 7,
  `NominatimTest` 9, **`OfflineMapsTest` 7**, `OsrmTest` 4, **`PhotonTest` 7**, `StyleAndOverpassTest` 5,
  `UserDataJsonTest` 6.
- `:app`, 99 tests: **`AdaptiveLayoutTest` 7**, `AppViewModelTest` 1, `ComposeScreensTest` 11,
  `DataTransferViewModelTest` 4 (+2), `FavoritesViewModelTest` 2, **`LiveNavigationViewModelTest` 18**,
  `MapLayoutMathTest` 2, `MapViewModelTest` 15 (+2), `MigrationTest` 2, `NavigationViewModelTest` 5,
  **`OfflineMapsViewModelTest` 2**, **`OfflinePackageStoreTest` 3**, `ResourcesTest` 3, `RoomRepositoriesTest` 5,
  `RouteViewModelTest` 6, `SearchViewModelTest` 9 (+3), `SettingsRepositoryTest` 1, `SettingsViewModelTest` 2,
  `TransitViewModelTest` 1.

Lint (`app/build/reports/lint-results-debug.{html,xml,sarif,txt}`, dependencies checked, `abortOnError=true`)
reported `0 errors, 0 warnings, 1 hint`. The hint is the same as in Phase 1: `AndroidGradlePluginVersion`, “A newer
version of Gradle than 9.7.1 is available: 9.8.0”.

APK facts:

- File: `app/build/outputs/apk/debug/app-debug.apk`, 52,142,317 bytes (Phase 1: 51,935,426).
- SHA-256: `6f5c1b7a1803463ca14a18c07c0c593723c41863c6bb101c1c4e33d9b7ac62c4`.
- `aapt2 dump badging`: `package: name='com.alex.rusmap' versionCode='1' versionName='0.1.0'`,
  `compileSdkVersion='37'`, `targetSdkVersion:'37'`, label `RusMap`, launchable activity
  `com.alex.rusmap.MainActivity`, locales default + `ru`, native code `arm64-v8a`, `armeabi-v7a` and `x86_64`.
- `scripts/apk-verify.sh`: 12 checks, `RESULT: PASS`. They cover the package, the launchable activity, minSdk 26,
  targetSdk 37, Russian as the only UI locale and native code for x86_64/arm64. They confirm the permission set is
  exactly `INTERNET`, `ACCESS_NETWORK_STATE`, `ACCESS_COARSE_LOCATION`, `ACCESS_FINE_LOCATION` and
  `com.alex.rusmap.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`: no background location, storage or foreground-service
  permission. They also check `allowBackup=false`, the network security config with cleartext forbidden, no
  `usesCleartextTraffic=true`, no location service, and the signature (`apksigner verify`, debug certificate
  `C=US, O=Android, CN=Android Debug`).

Gate history (all logs under `/mnt/storage500/hermes/android-toolchain/logs/`):

| Run | Commit | Outcome |
|---|---|---|
| `phase2-gate-interrupted-1` | `f425393` | Bootstrap ×2, `clean` and the tests passed (211 tests). The run was killed during `lintAnalyzeDebug` at 13:33:03Z because the Claude session that had started it in the background ended. Since then the gate runs under `setsid` |
| `phase2-gate-f425393` | `f425393` | All steps passed, but the compiler printed a new warning («Condition is always 'true'», `MapViewModel.kt:180`) |
| `phase2-gate-58d5bf2` | `58d5bf2` | All steps passed, with no warnings. The tablet emulator run afterwards found the clipped travel-mode tab labels (section 13) |
| `phase2-gate` | `4bcc507` | **Final:** all steps passed, with the results shown above |

## 13. Emulator smoke test (device verification)

**The emulator path ran** on the final APK (`6f5c1b7a…62c4`), with the phone and tablet profiles, one after the
other and never at the same time as Gradle. The static fallback (`scripts/apk-verify.sh`) also ran, as the first step
of each run.

```bash
./scripts/device-smoke.sh --profile phone
RUSMAP_BOOT_TIMEOUT_S=900 ./scripts/device-smoke.sh --profile tablet
```

**Setup.**

- **Emulator and image:** Emulator 37.1.11 (build 15917651) with `system-images;android-36;aosp_atd;x86_64` rev. 1:
  Android 16, API 36, the AOSP "automated test device" image. It has no Google services, and the app needs none.
  For API 37 the SDK offers only Google APIs and Wear images.
- **AVDs:** they live in `/mnt/storage500/hermes/android-toolchain/android-prefs/.android/avd/`.
  - `rusmap_smoke_api36_phone`: `medium_phone`, 1080×2400 at 420 dpi.
  - `rusmap_smoke_api36_tablet`: `medium_tablet` with its display set to 1280×800 px at 160 dpi. That is the same
    1280×800 dp window as the definition's 2560×1600 at 320 dpi (see the attempts table for why).
- **Every run:**
  - Cold boot with `-no-window -no-audio -no-boot-anim -no-snapshot -wipe-data`.
  - Resources: 2048 MB RAM, 2 vCPUs, a 2 GB data partition, `-gpu swiftshader_indirect`, and
    `-no-metrics -crash-report-mode disabled`.
  - Hard timeouts: a 600 s boot timeout (900 s for the tablet), and every adb call bounded by `timeout`.
  - Isolation: a private adb server port (5137) and emulator port 5584. `HOME`, `TMPDIR` and `XDG_*` point to
    `/mnt/storage500/hermes/android-toolchain/device-smoke-home`, so the emulator's console token lands there, not
    in `$HOME`.
  - Cleanup on every exit path: `adb emu kill`, TERM/KILL, `pkill` limited to this AVD, and `adb kill-server`.

| Check | Phone (`20260925T150136Z-phone`) | Tablet (`20260925T150545Z-tablet`) |
|---|---|---|
| Static APK check | PASS | PASS |
| Boot | PASS, 106 s | PASS, 106 s |
| Device | Android 16 (API 36), x86_64, 1080×2400, 420 dpi | Android 16 (API 36), x86_64, 1280×800, 160 dpi |
| `adb install -r -t` | PASS | PASS |
| `am start -W -n com.alex.rusmap/.MainActivity` | PASS, cold start, TotalTime 3100 ms | PASS, TotalTime 3017 ms |
| After launch: `dumpsys activity activities` shows `.MainActivity` resumed, the process is alive (`pidof`), and there is no crash or ANR (`logcat -b crash`, `am_anr`/`am_crash` events) | PASS | PASS |
| Russian onboarding shown and completed («Далее», «Далее», «Начать») | PASS | PASS |
| Main screen with «Поиск мест и адресов» | PASS | PASS |
| Layout from the UI hierarchy | PASS: one pane, with search over the map (search x 169–631 px, map x 0–1080 px) | PASS: two panes, with search in the side pane left of the map (search x 144–320 px, map x 480–1280 px) |
| Deep link `rusmap://place?…&name=Seoul%20Station` opens the place card | PASS | PASS |
| Route deep link (walking, 37.5663,126.9779 → 37.5699,126.9826): the public OSRM answered and «Начать навигацию» is shown | PASS | PASS |
| «Начать навигацию» opens live mode, labelled «НАВИГАЦИЯ ПО GPS — работает, только пока RusMap открыт на экране» | PASS | PASS |
| 13 `adb emu geo fix` positions from start to finish: progress «Осталось 5 м · < 1 мин», then the card «Вы прибыли в пункт назначения» | PASS | PASS |
| Synthetic MBTiles package (486 generated PNG tiles, zoom 11–16, staged with `run-as`, use «always»): the banner «Карта из офлайн-пакета «Синтетический тестовый пакет RusMap»» appears, and the package attribution replaces the regular one | PASS | PASS |
| Health (resumed, alive, no crash/ANR) after the map, deep-link, navigation and offline-package steps, and at the end | PASS | PASS |
| **Result** | **RESULT PASS**: 31 PASS, 0 FAIL, 0 SKIP; `logcat-crash.txt` empty; 15:01:36–15:05:40Z | **RESULT PASS**: 31 PASS, 0 FAIL, 0 SKIP; `logcat-crash.txt` empty; 15:05:45–15:09:34Z |

Each run directory in `.autonomous/device-smoke/` holds 43 files:
- run records: `summary.txt`, `run.log`, `emulator.log`, `avd-config.ini`, `apk-verify.txt`, `install.log` and the
  `am-start*.txt` outputs;
- per step: `dumpsys-activities-<step>.txt` and UI hierarchies `ui-<step>.xml`;
- screenshots `01-launch.png` … `06-offline-package.png`;
- logs: `logcat-app.txt` (the app process), `logcat-crash.txt` and `logcat-excerpt.txt`;
- the generated `synthetic.mbtiles` and `offline-index.json`.

The directory is git-ignored as local evidence, and `latest-phone.txt`/`latest-tablet.txt` repeat the last summaries.
The screenshots were checked by eye:
- **Tablet:** the navigation rail, the 400 dp side pane (search, categories and the place card; later the route
  planner with the alternatives «Быстрее»/«Короче» and the «Начать навигацию»/«Предпросмотр» buttons) and the map
  beside it.
- **Live navigation:** the GPS banner and the arrival card.
- **Offline package:** the package's checkerboard tiles drawn through `mbtiles://`.

What this does not show:
- **Symbol layers under software GL.** SwiftShader draws MapLibre's symbol layers incorrectly: at 1080×2400 the
  labels and icon pins were missing, and at 1280×800 (160 dpi) they appear as solid blue rectangles the size of the
  labels. Fills, lines, 3D extrusions, circles, raster tiles and the app UI are correct, and logcat has no MapLibre
  errors. Hardware GL could not be tried on this host.
- **Speech.** The ATD image has no Russian TTS voice. The app said so («Русский голос для синтеза речи не
  установлен на устройстве»), and no speech was heard.
- **Leaving the route.** The emulator fixes run in a straight line, not along the streets. At this scale that was
  still enough to reach the arrival. Leaving the route and rerouting were not exercised on the emulator; unit tests
  cover them.
- **The SAF picker** was not scripted: the package is staged with `run-as`, and `OfflinePackageStoreTest` covers the
  import path with real SQLite files.
- **Network dependence.** The route comes from the public OSRM service. If it does not answer, the script records
  SKIP for navigation, never PASS.
- **Real devices:** none.

Earlier attempts, all preserved with their evidence:

| Run | APK | Result | Cause and fix |
|---|---|---|---|
| `20260925T120229Z-phone` | `0969befd…` (development build before `02994b1`) | PASS | Before the offline-package step existed |
| `20260925T124030Z-phone` | `c31e38bf…` | stopped by hand (exit 130) | `-gpu guest` overloaded the 2-vCPU guest, and a system «isn't responding» dialog covered the app. The default became `swiftshader_indirect`, and the script now answers such dialogs with «Wait» |
| `20260925T124416Z-phone` | `c31e38bf…` | PASS, including the offline package | The APK before the review fixes |
| `20260925T125001Z-tablet` | `c31e38bf…` | aborted (exit 124) | A 506 s boot under memory pressure, then an adb `dumpsys` timed out under `set -e`. adb calls inside checks now count a timeout as a failed check instead of aborting the run |
| `20260925T141748Z-phone` | `fc60c8c4…` (`58d5bf2`) | PASS | — |
| `20260925T142203Z-tablet` | `fc60c8c4…` | FAIL (exit 124) | At 2560×1600, software rendering starved the guest: UI dumps hung after onboarding, then a width probe timed out. The tablet display became 1280×800 dp at 160 dpi (`RUSMAP_TABLET_DISPLAY` restores full resolution), and the probe can no longer abort the run |
| `20260925T144216Z-tablet` | `fc60c8c4…` | PASS | The screenshots showed the travel-mode tab labels clipped to «Велосип»/«Транспор» in the side pane. `4bcc507` lets them shrink to 10 sp (checked in the final run). This was the first run with the position-based layout check. The earlier width-ratio check would also have passed a capped single-pane layout |
| `20260925T150136Z-phone`, `20260925T150545Z-tablet` | `6f5c1b7a…` (`4bcc507`) | **PASS (final)** | — |

## 14. Independent reviews (Phase 2) and dispositions

Three independent static reviews were done by separate agents after `02994b1`. They read code only, with no Gradle,
emulator or network. Every finding was fixed in `f425393` before the gate in section 12, except two residual items
that were accepted with a documented reason.

| Review | Severity | Finding | Disposition |
|---|---|---|---|
| Live navigation | HIGH | A reroute, and a resume after process death, rebuilt the route to the final destination only, silently dropping the remaining stops | Fixed. The stops travel through `startLive`/`startSimulation`, `NavUiState`, `InterruptedSession` and `SavedStateHandle` (at most 3). Stops already passed, detected by intermediate arrival steps, are left out. Tests: `a reroute keeps the stops that are still ahead`, `a passed stop is no longer requested and is not restored`, `an interrupted session with stops resumes through them` |
| Live navigation | MEDIUM | GPS jitter across a step boundary could re-arm and repeat a manoeuvre announcement | Fixed: `GuidanceAnnouncer` ignores backward step changes. Test: `gps jitter around a manoeuvre never repeats an announcement` |
| Live navigation | LOW | The single message slot: «навигация продолжена» after returning to the app could overwrite an unread reroute message | Fixed: the resume note is set only when no other message is pending |
| Lifecycle/security | MEDIUM | The pending "navigate after permission" intent lived in plain `remember` and was lost if the Activity was recreated while the permission dialog was open | Fixed: the pending route id and the rationale flags are `rememberSaveable`, and the permission callback resolves the selected route by id |
| Lifecycle/security | LOW | The MBTiles free-space check was skipped when the SAF provider reports no size | Fixed: the copy checks free space every 16 MB (100 MB margin), using `StorageManager.getAllocatableBytes`. Test: `OfflinePackageStoreTest` with a small free-space value |
| Lifecycle/security | LOW (unverified) | Nominatim hosts written with a trailing dot or in capitals might pass the autocomplete-endpoint check | Fixed: hosts are normalised before comparison. Test: `nominatim hosts are recognised with a trailing dot or in capitals` |
| Lifecycle/security | residual | Opening a user-supplied SQLite file exposes the platform SQLite parser | Accepted: files are opened read-only, queries are fixed and bounded, and metadata is validated and cleaned. This is inherent to the MBTiles format |
| UX/accessibility/honesty | HIGH | The voice setting said «в предпросмотре», but it also controls voice in live GPS navigation | Fixed: «Озвучивание подсказок навигации и предпросмотра» |
| UX/accessibility/honesty | MEDIUM | With the optional autocomplete on, the search note still said suggestions come only from local data | Fixed: with remote suggestions on, the note says «…ему отправляется набираемый текст (от 3 символов). Поиск Nominatim выполняется только по кнопке «Найти».», and the provider's attribution is shown above it |
| UX/accessibility/honesty | LOW | The GPX import preview did not say that imported tracks have no travel time | Fixed: the caveat was added to the preview dialog |
| UX/accessibility/honesty | LOW | On tablets the pick-on-map crosshair and its confirm/cancel buttons were far apart (map vs side pane) | Fixed: the pick panel stays on the map side in the two-pane layout |
| UX/accessibility/honesty | LOW | Radio items (route alternatives, offline packages) were not grouped | Fixed: `Modifier.selectableGroup()` |
| UX/accessibility/honesty | residual | Between 600 and 839 dp the Material navigation rail can appear while the layout stays single-pane | Accepted: this is the Material adaptive default; the floating panels are width-capped there. Documented in section 16 |

Two of the review agents reported that a tool result contained an injected instruction block asking them to create
documents in an external service. They ignored it; nothing was sent anywhere.

The gate and the emulator runs found three more issues after the reviews, all fixed:

- `58d5bf2` fixes a compiler warning (a redundant null check in `MapViewModel.packageStyle`). The same commit
  corrects PRIVACY, ARCHITECTURE and PLAN, which still said only the destination and mode survive process death;
  the remaining stops survive too.
- `4bcc507` stops the travel-mode tab labels from being clipped in the 400 dp side pane (the same would happen with
  a large system font on phones); they now shrink to fit.
- `4bcc507` also hardens the smoke script: a layout check based on the position of the search field relative to the
  map, a lighter tablet display, `config.ini` edits without duplicate keys, and a width probe that can no longer
  abort the run.

A fourth, read-only review by a separate agent then checked the fixes themselves and the two follow-up commits. It
confirmed all six fixed findings and the tests that exercise them. It found that `58d5bf2` does not change
behaviour (all four branches traced), and that `4bcc507` uses the auto-size API correctly for the locked
Material3 1.4.0 and foundation 1.12.1, with no `set -e` pitfall and no false-PASS path in the script. **It found no
HIGH or MEDIUM issues.** Its three LOW notes and their dispositions:

- Stops already passed are detected by counting intermediate arrival steps. If a provider ever omitted such a step,
  a passed stop could remain in the list. This errs on the side of keeping stops, and OSRM always returns steps.
  **Accepted.**
- If `StorageManager` throws, free space counts as unlimited. A full disk still fails the copy with an `IOException`,
  which deletes the partial file. **Accepted.**
- Exit code 2 of `device-smoke.sh` also covers invalid parameters. **Fixed:** the script's header comment now says
  so (a comment-only change, made after the final smoke runs).

## 15. The `partial` rows of FEATURE_MATRIX

Every `partial` row was reviewed. Two rows moved to `implemented` («Перестроение маршрута», which is now live and
not only simulated, and «Телефон и планшет»), and two new rows are `implemented` («Свои офлайн-карты (MBTiles)» and
«Обмен GPX»). These rows remain `partial`, for reasons that code alone cannot remove:

| Row | Why it is still `partial` |
|---|---|
| Работа без сети | Without a user-supplied package, areas that were never viewed cannot appear offline. Region download from the public OpenFreeMap instance is forbidden by its policy |
| Поиск мест и адресов; Категории рядом | Results depend on OpenStreetMap coverage and Nominatim's phrase search; there are no reviews, ratings or photos |
| Подсказки при вводе | Remote suggestions work only with an endpoint the user provides. No public service is preconfigured, because using one needs the operator's consent |
| Маршрут на автомобиле | The FOSSGIS OSRM demo has no traffic, no avoid options and no SLA |
| Пошаговая навигация по GPS | Foreground only, with no lanes, cameras or speed limits. Verified in tests and with emulator fixes, but not on a real device with real GPS |
| Голосовые подсказки | Needs a Russian TTS voice on the device; speech was not listened to on a device |
| Доступность | Semantics are covered in code and tests, but a manual TalkBack pass on a device was not done |
| Проверка на устройстве | Emulator only (section 13). Software rendering in the emulator does not draw MapLibre symbol layers |

## 16. Known limitations after Phase 2

- **Navigation runs only while RusMap is on screen.** Backgrounding suspends it: no location updates and no voice.
  There is no foreground service and no background location permission, and the UI says so. After process death
  the app offers to resume, and the route is rebuilt from the current position.
- **No lanes, speed cameras, speed limits or traffic** in navigation. Rerouting uses the public OSRM demo, with the
  rate limits described in section 11.
- **No real-device testing.** Navigation was verified with deterministic tests and emulator `geo fix` sequences
  (straight-line fixes, walking profile), not with real GPS in a vehicle.
- **Emulator rendering.** Under SwiftShader, MapLibre draws symbol layers (map labels, icon pins) incorrectly:
  they are missing, or appear as solid rectangles. Fills, lines, 3D buildings, circles, raster tiles and the app UI
  are drawn correctly. Hardware rendering could not be checked on this host. The ATD image turns app drawing off by
  default, and the smoke script turns it back on (this affects screenshots only). The tablet profile uses
  1280×800 px at 160 dpi instead of 2560×1600 at 320 dpi. The dp layout is the same.
- **Autocomplete** has no default service; the user must supply a Photon-compatible endpoint whose terms allow
  this use.
- **Offline packages.** The user prepares and imports them. Importing copies the file (up to 4 GB, so it needs
  space for a full copy). Labels of vector packages need glyphs from the network or cache, and the minimal vector
  style has no labels. The SAF picker was not scripted on the emulator: the smoke test stages the package with
  `run-as`, and the import path is covered by `OfflinePackageStoreTest` with real SQLite files.
- **GPX.** Imported tracks have no travel time. GPX routes and track segments are flattened into one polyline.
  Tracks cannot be recorded.
- **Adaptive UI.** Two panes start at 840 dp. Between 600 and 839 dp there is a navigation rail with floating
  panels. The two-pane layout was checked on the emulator in landscape (1280×800 dp) only. The pane is 400 dp
  wide, so long labels shrink to fit (the travel-mode tabs).
- **Voice.** Not heard on any device. The emulator image has no Russian TTS voice, and the app reports that
  honestly.
- **Unchanged from Phase 1.** Transit, traffic, panoramas, indoor plans and satellite imagery need a provider.
  The APK is a debug build only. Robolectric runs on API 35 because the toolchain has JDK 17.

## 17. Repository hygiene and final state (Phase 2)

- **Watchdog command on the final tree.** `bash -lc 'source scripts/env.sh && ./scripts/test.sh && ./gradlew
  --no-daemon lintDebug assembleDebug'` returned exit code 0 in 34 s. It ran on the final working tree: `4bcc507`
  plus every change of the final commit, including `PHASE2_COMPLETE.md`. The test step's 46 tasks were up to date.
  In the lint and assemble step, 1 task executed (the non-cacheable `:app:lintDebug` report) and 65 were up to date.
  The APK SHA-256 was unchanged (`6f5c1b7a…62c4`). Log: `logs/phase2-gate/06-watchdog-command-final-tree.log`. An
  earlier run, before the last documentation edits, had also returned 0, in 84 s (`05-watchdog-command.log`).
- **Secrets.** The Phase 1 `git grep` ran over all 220 tracked files, excluding lockfiles and Markdown. It found
  only false positives:
  - `EndpointValidator.kt`, which rejects URLs that contain a password;
  - the XXE test payloads in `GpxTest` and `OtherViewModelsTest` (`file:///etc/passwd`, never read because DOCTYPE
    is refused);
  - a temporary file named `secret` that `GpxTest` creates to prove it cannot be read.

  No keystores, APKs, `.mbtiles`, `local.properties` or `.env` files are tracked. There are no provider keys: the
  Photon endpoint is entered by the user and is empty by default.
- **Telemetry.** Unchanged from Phase 1: no telemetry, analytics, advertising or crash reporting. The emulator ran
  with `-no-metrics -crash-report-mode disabled`.
- **Home directory.** `~/.gradle`, `~/.android`, `~/.java`, `~/.m2`, `~/.kotlin`, `~/.konan`,
  `~/.emulator_console_auth_token`, `~/.config/Google` and `~/.cache/Google` do not exist. The emulator's own state
  (console token, cache, config) is under `/mnt/storage500/hermes/android-toolchain/device-smoke-home`.
- **Processes.** After the last run, no Gradle daemon or worker, Kotlin daemon, qemu/emulator or adb server process
  was running.
- **Harness and evidence files.** `.autonomous/` (including the smoke evidence), `PHASE2_REQUEST.md`,
  `hourly_report.py` and the Phase 1 harness files are in `.gitignore`. The gate runner and all gate logs live in
  `/mnt/storage500/hermes/android-toolchain/logs/`.
- **History.** Phase 2 commits:
  - `02994b1`: live navigation, the emulator smoke gate, the tablet layout, autocomplete and the GPX codec;
  - `f425393`: offline MBTiles packages, GPX exchange, the review fixes and the user guide;
  - `58d5bf2`: the compiler-warning fix and the docs for restored stops;
  - `4bcc507`: the tab labels and the smoke-script fixes;
  - then the final documentation commit with `PHASE2_COMPLETE.md`.
- **Final state.** `git status --short` must be empty after the final commit. It is checked right after committing.

## 18. How to reproduce Phase 2

```bash
cd /mnt/storage500/hermes/claude-workspaces/rusmap-android
./scripts/bootstrap-toolchain.sh --with-emulator   # idempotent; adds the emulator and the API 36 ATD image
source scripts/env.sh
./gradlew --no-daemon clean
./scripts/test.sh --no-build-cache
./gradlew --no-daemon lintDebug assembleDebug --no-build-cache
./scripts/device-smoke.sh --profile phone          # never run it at the same time as Gradle on a small host
RUSMAP_BOOT_TIMEOUT_S=900 ./scripts/device-smoke.sh --profile tablet
```

With little free memory, use `RUSMAP_AVD_RAM_MB=1536`. Without KVM the script stops with exit code 4 after the
static APK check (`scripts/apk-verify.sh`).
