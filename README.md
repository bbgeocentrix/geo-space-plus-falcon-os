# geo-space-plus-falcon-os
## Additional diagnostics and build tools

- Falcon Control Center includes **Engine health check** and a consent-based **Export diagnostics** action.
- `tools/verify_project.py` checks source structure, Android XML, required components, ABI/signing configuration and patch syntax.
- `tools/verify_apks.sh dist` verifies release APK signatures and the GEO-Space application ID after the build.
- GitHub Actions uploads a `BUILD-VERIFICATION.txt` report alongside the APKs.

No extra third-party runtime dependencies were added. The existing BlackBox engine and AndroidX Core KTX remain the runtime dependency baseline; optional libraries should be introduced only when a specific feature requires them.

See [docs/BUILD-QUALITY.md](docs/BUILD-QUALITY.md) for validation scope and device-test limitations.


## Updated file paths

See [`docs/UPDATED-FILES-AND-PATHS.md`](docs/UPDATED-FILES-AND-PATHS.md) for the full path inventory. The Falcon OS clone-launch image is `app/src/main/res/drawable-nodpi/falcon.jpg`; the host GEO-Space splash image is `app/src/main/res/drawable-nodpi/geo.jpg`.



## V5 APK output handling

The GitHub Actions workflow validates Gradle APK outputs before copying them into `dist/`. It will fail early with the original ZIP diagnostics if Gradle did not produce a valid APK. See `docs/APK-OUTPUT-FIX-V5.md`.


## Build workflow diagnostics (V6)

The GitHub Actions Gradle pipeline uses Bash `pipefail` so a failed Gradle process cannot be hidden by `tee`. If the build fails, inspect the **Build release APK** step and download the `gradle-build-log` artifact for the full stack trace. APK signature verification remains mandatory. See `docs/BUILD-WORKFLOW-FIX-V6.md`.
