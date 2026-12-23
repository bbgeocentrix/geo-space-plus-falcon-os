# Clone launch loading and black-screen diagnostics

## Updated source

`app/src/main/kotlin/bb/geo/dual/space/plus/falcon/os/app/Main.kt`

## Changes

- Removed the fixed 300 ms wait before requesting a virtual app launch.
- Added a Falcon OS launch screen with the cloned app name, current phase text, and an indeterminate progress bar.
- The BlackBox `launchApk` API returns only a Boolean in this project; it does not expose measurable launch progress. The UI therefore uses an indeterminate bar and does not invent a percentage.
- Checks that the package exists in the virtual app list before calling `launchApk`.
- Displays an explicit empty-state and refresh action when no cloned apps are listed.
- Restores the Falcon OS app grid when the host Activity regains focus after a cloned app session.
- Logs launch acceptance, failed launch results, and thrown exceptions.
- Shows a timeout diagnostic if the host remains foreground after the launch request.

## Limitation

These changes improve launch feedback and recovery but cannot repair a crash inside the BlackBox virtual process or Chromium's native `libhttpengine.so`. If the cloned app still opens to a black screen, export the complete GEO-Space crash log and include the cloned app package name, Android version, and device model.

## Build verification

Source-level checks can be run with `python tools/verify_project.py`. A complete Android release build and on-device clone test are still required.
