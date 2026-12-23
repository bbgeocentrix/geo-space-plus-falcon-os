# Build workflow correction V6

## Root cause addressed

The previous workflow ran Gradle through `tee` without enabling Bash `pipefail`:

```bash
./gradlew ... 2>&1 | tee ../gradle-build.log
```

In Bash, the pipeline status was therefore the status of `tee`, not Gradle. A failed Gradle task could be treated as successful, and the next step then reported `Gradle produced no APK files`.

## V6 changes

- The Gradle step now uses `set -Eeuo pipefail`.
- Gradle output is still streamed to `gradle-build.log`.
- A Gradle failure now stops the workflow at the actual failing task and preserves its stack trace.
- APK collection prints the output tree and final Gradle log tail if no APK exists after a successful Gradle task.
- The existing APK container and signature checks remain enabled; no verification is bypassed.

## Expected result

If Gradle fails, GitHub Actions should now show the real compiler, dependency, Android plugin, NDK, or resource error in the **Build release APK** step. If Gradle succeeds but no APK is generated, the collection step prints the output tree and log tail for diagnosis.

A successful Android build still needs to be confirmed by running this workflow in GitHub Actions.
