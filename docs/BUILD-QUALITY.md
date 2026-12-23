# GEO-Space build quality and diagnostics

This repository keeps the existing GEO-Space + Falcon OS source layout. The additional `tools/` scripts are CI helpers; they do not ship inside the APK and add no runtime dependencies.

## CI checks

1. `python3 tools/verify_project.py` parses the host manifest and resource XML, checks required Android components and source files, verifies expected ABI/signing configuration, and syntax-checks `patch.py`.
2. GitHub Actions builds the pinned BlackBox engine and release APKs.
3. `tools/verify_apks.sh dist` verifies each APK signature and confirms the expected application ID using Android SDK build-tools.
4. The workflow uploads the APKs and `BUILD-VERIFICATION.txt` report.

## In-app tools

- **Engine health check** displays BlackBox attach/create state, engine error, Android/device information, virtual-app count, RAM and storage usage.
- **Export diagnostics** asks for confirmation and opens Android's share sheet with the local crash log and diagnostic context. Logs can include package names and paths; review the report before sharing.

## Dependency policy

No new third-party runtime library was added. The app already uses the pinned BlackBox engine and AndroidX Core KTX. Adding unrelated SDKs would increase the APK's dependency and permission surface without solving the reported Chromium/HttpEngine native crash. New libraries should be added only for a named feature, after checking maintenance status, license, security advisories, minSdk compatibility and transitive dependencies.

## Validation boundary

CI preflight and APK signature/package checks are automated. They do not prove that every cloned application, Google Mobile Services setup, screen recording path, overlay, or device-specific Chromium/WebView path works on every phone. Those require emulator and physical-device tests. The crash screenshot's native frames point into Android's `libhttpengine.so`; a full `adb logcat` and tombstone from the affected device are needed to identify the root cause.
