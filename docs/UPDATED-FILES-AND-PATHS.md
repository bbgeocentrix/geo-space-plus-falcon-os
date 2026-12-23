# Updated files (v3.8.2)

- `patch.py` — fix net::ERR_CACHE_MISS: cloned apps now pass the internet permission check
- `app/src/main/kotlin/bb/geo/dual/space/plus/falcon/os/app/App.kt` — "Web page fix" switch now works

## v3.8.1

K/ = app/src/main/kotlin/bb/geo/dual/space/plus/falcon/os/app/

- `K/Bubble.kt` — fix crash: floating button service now calls startForeground()
- `K/Main.kt` — Export report reads the real log (log.txt); clearer 32-bit message; mute no longer crashes under Do Not Disturb
- `app/build.gradle` — builds armeabi-v7a, arm64-v8a and universal APKs; versionCode 17, versionName 3.8.1
- `VERSION.txt`, this file

Not compiled or device-tested.
