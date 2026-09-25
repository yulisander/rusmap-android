# PHASE 2 COMPLETE — RusMap Android

Created on 2026-09-26, after every mandatory Phase 2 item (`PHASE2_REQUEST.md`) was implemented and the Phase 2
acceptance gate was executed and passed. The evidence and actual command outputs are in
[FINAL_REPORT.md](FINAL_REPORT.md), Part II (sections 11–18).

## Mandatory items

1. **Live GPS navigation.** `GuidanceEngine`, `FixAssessor` and the live mode of `NavigationViewModel`. Navigation
   works only while the app is on screen, and the UI says so; the simulation remains a separate, labelled preview.
   Tests: `GuidanceTest` (11) and `LiveNavigationViewModelTest` (18).
2. **Emulator smoke gate.** `bootstrap-toolchain.sh --with-emulator`, `scripts/device-smoke.sh` and
   `scripts/apk-verify.sh`. The emulator path ran; the static check was not needed as a fallback.
3. **Adaptive tablet UI.** Two panes from 840 dp (`AdaptiveLayout.kt`), tested by `AdaptiveLayoutTest` (7) and
   confirmed on the emulator.
4. **Lawful offline path.** User-supplied MBTiles through SAF, with validation, metadata, deletion and the package's
   attribution. GPX import/export refuses DOCTYPE/ENTITY and enforces limits. Tests: `OfflineMapsTest`,
   `OfflinePackageStoreTest`, `OfflineMapsViewModelTest` and `GpxTest`.
5. **Search extensibility.** Optional Photon-compatible autocomplete: off by default, no secrets, https only, and
   never Nominatim, which is still queried only on «Найти». Tests: `PhotonTest` and `SearchViewModelTest`.
6. **Quality.** New `USER_GUIDE.md` and updated README, PRIVACY, PROVIDERS, ARCHITECTURE, FEATURE_MATRIX, PLAN and
   CONTINUATION. Three independent reviews plus a verification review; every HIGH and MEDIUM finding was fixed.

## Gate

- **Bootstrap idempotent:** `bootstrap-toolchain.sh` finished in 13.7 s and `--with-emulator` in 6.6 s, with
  nothing downloaded.
- **From scratch on `4bcc507`:**
  - `./gradlew --no-daemon clean`: BUILD SUCCESSFUL.
  - `testDebugUnitTest --no-build-cache`: **211 tests** (53 domain + 59 data + 99 app), 0 failures.
  - `lintDebug assembleDebug --no-build-cache`: BUILD SUCCESSFUL; lint 0 errors, 0 warnings, 1 informational hint;
    no compiler warnings.
- **APK:** `app/build/outputs/apk/debug/app-debug.apk`, 52,142,317 bytes, SHA-256
  `6f5c1b7a1803463ca14a18c07c0c593723c41863c6bb101c1c4e33d9b7ac62c4`; `scripts/apk-verify.sh` passes.
- **Emulator smoke on that APK** (Android 16, ATD API 36 image, KVM, SwiftShader): both runs **RESULT PASS**, with
  31 of 31 checks each. Evidence is in `.autonomous/device-smoke/`.
  - Phone, `20260925T150136Z-phone`: one pane.
  - Tablet, `20260925T150545Z-tablet`: two panes.
- **Reviews:** navigation; lifecycle/security; UX/accessibility/honesty; and a verification of the fixes. No HIGH
  or MEDIUM finding is open.
- **Hygiene:** no secrets are tracked, nothing was written to `$HOME`, and no Gradle, emulator or adb process was
  left running. The watchdog command `source scripts/env.sh && ./scripts/test.sh && ./gradlew --no-daemon lintDebug
  assembleDebug` exits with code 0. `git status --short` is empty after the final commit.

## Not claimed

- No background navigation.
- No test on a real device.
- MapLibre symbol layers are not drawn correctly under the emulator's software rendering.
- Transit, traffic, panoramas and indoor plans still need a licensed provider (demo data only, labelled «ДЕМО»).
- No KakaoMap parity.
