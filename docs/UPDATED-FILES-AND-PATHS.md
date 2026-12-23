# GEO-Space + Falcon OS — updated files and paths

This package preserves the existing repository layout. The Falcon OS artwork supplied by the project owner is installed as the high-resolution runtime resource.

## Runtime and branding

- `app/src/main/res/drawable-nodpi/falcon.jpg` — supplied Falcon OS logo (1536 × 1536); loaded by `R.drawable.falcon` on the cloned-app launch screen.
- `app/src/main/res/drawable-nodpi/geo.jpg` — GEO-Space host splash logo; the host splash remains GEO-Space branded.
- `app/src/main/kotlin/bb/geo/dual/space/plus/falcon/os/app/Main.kt` — clone list, clone launch flow, Falcon OS loading UI, indeterminate launch progress, launch timeout and failure recovery.
- `app/src/main/kotlin/bb/geo/dual/space/plus/falcon/os/app/App.kt` — BlackBox engine initialization and diagnostic logging.
- `app/src/main/AndroidManifest.xml` — host app manifest and component declarations.
- `app/build.gradle` — Android build, ABI and release signing configuration.
- `patch.py` — applies host project changes to the pinned BlackBox engine checkout used by CI.

## Verification tools

- `tools/verify_project.py` — checks manifest XML, resource XML, required source files, signing/ABI configuration, patch syntax and presence of the Falcon OS logo.
- `tools/verify_apks.sh` — uses Android SDK `apksigner` and `aapt` to verify APK signatures and package identity; writes `dist/BUILD-VERIFICATION.txt`.
- `docs/BUILD-QUALITY.md` — build-quality, diagnostics and validation boundaries.
- `docs/CLONE-LAUNCH-LOADING-FIX.md` — clone-launch loading and diagnostic notes.
- `docs/UPDATED-FILES-AND-PATHS.md` — this file.

## GitHub Actions workflow

- `.github/workflows/build.yml` — checks out the repository, configures JDK 21 and Android SDK, runs source preflight, installs Android platform/NDK, fetches the pinned BlackBox engine, applies `patch.py`, configures release signing from GitHub Secrets (with repository fallback), repairs valid XML values resources with wrong extensions, builds release APKs, verifies APK signatures/package identity, uploads APK artifacts and publishes a GitHub Release.

## Important runtime limitation

BlackBox `launchApk()` does not expose a numeric launch-progress callback. The loading bar is therefore indeterminate and must not be presented as a percentage. The workflow checks source and APK packaging; cloned-app launch, Google Mobile Services and device-specific native Chromium/HttpEngine behaviour still require emulator/physical-device testing and `adb logcat`/tombstone diagnostics.

## Permission and boot-start update (v3.0.2 / versionCode 8)

| File | Path | Change |
|---|---|---|
| Main activity | `app/src/main/kotlin/bb/geo/dual/space/plus/falcon/os/app/Main.kt` | Startup checks only permissions that are missing from the final merged APK; handles phone/call-log/legacy storage, Android 11+ all-files settings, overlay, notification settings and optional battery exemption. Approved permissions are not requested again. |
| Boot receiver | `app/src/main/kotlin/bb/geo/dual/space/plus/falcon/os/app/BootReceiver.kt` | Exported only for the protected system boot broadcast; starts the floating menu after reboot only when the user enabled the option and overlay access is still granted. |
| Recorder | `app/src/main/kotlin/bb/geo/dual/space/plus/falcon/os/app/Recorder.kt` | Acquires a time-limited partial wake lock during screen recording and releases it on stop. |
| Manifest | `app/src/main/AndroidManifest.xml` | Adds notification, wake-lock, boot-completed and battery-optimization declarations plus the receiver. |
| Preflight | `tools/verify_project.py` | Checks the new receiver and required permissions; guards against adding unused call-log/full-storage permissions. |
| Permission guide | `docs/PERMISSIONS-AND-BOOT-START.md` | Explains requested, optional and intentionally omitted permissions. |

## BlackBox dependency note

- `.github/workflows/build.yml` fetches the already-integrated, commit-pinned BlackBox engine and `patch.py` copies the host app into `engine/app`. The existing `:Bcore` dependency is retained; no unverified extra BlackBox library was added.
- `app/src/main/AndroidManifest.xml` declares notification, wake-lock, boot-completed, overlay and battery-optimization access. Phone/call-log and all-files declarations are inherited from the pinned Bcore manifest and are verified at runtime before prompting.
- `app/src/main/kotlin/bb/geo/dual/space/plus/falcon/os/app/Main.kt` requests only missing declared runtime permissions and exposes a permission summary for later review.

## Permission compatibility notes

- `READ_CALL_LOG` is hard-restricted by Android and may not be granted by ordinary sideload installers; Google Play restricts it to eligible default Phone/Assistant handlers. GEO-Space cannot bypass this installer/system restriction.
- `MANAGE_EXTERNAL_STORAGE` is a special app access granted from Android Settings; the user must choose to allow it.
- Notification permission prompting on Android 13+ is controlled by Android for this project's targetSdk 28 engine; see the official notification permission guidance.
