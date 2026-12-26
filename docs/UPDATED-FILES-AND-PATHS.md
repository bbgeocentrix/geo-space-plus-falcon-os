# Updated files and paths (v3.25.0)

| File | Changes |
|---|---|
| `App.kt` | **RESTORED** — was empty (1 byte) in v3.24.0; full Application + engine boot + logs |
| `PadView.kt` | **Full rewrite + compile fixes** (scaleF val, lambda param, Long pointerId, drawRect Paint — build-verified) — PSP layout from reference image, edit-layout, rapid fire, haptics, limiter, AxisSwap |
| `PadPrefs.kt` | **New** — per-game pad config (`<pkg>.padcfg`) + layout (`<pkg>.padpos`) |
| `FalconTheme.kt` | **New** — royal/neon/#080808 glass theme helpers |
| `GameTools.kt` | Pad settings dialog (opacity/size/style/toggles/Custom 1-10), status overlay drag/tap/side-snap |
| `StatusMetrics.kt` | CPU% from /proc/stat in line 2 |
| `Main.kt` | Home lock-row (Shared/Hides/Private), SEND share bridge, pad defaults in Status settings, real Reset positions, clone runtime notification with icon |
| `Bubble.kt` | Draggable status overlay (saved), background panel (focusable), keep-working row |
| `Notify.kt` | `cloneEvent()` — Falcon OS + app name + icon + details |
| `Store.kt` | +Downloads/Imported, Cache, Modules; `appsDir()`, `moduleDir()` |
| `ShareBridge.kt` | FileProvider-first share-out |
| `AndroidManifest.xml` | VIBRATE, SEND/SEND_MULTIPLE filters, FileProvider |
| `res/xml/file_paths.xml` | **New** — FileProvider paths for GEO-Space |
| `res/drawable/{lock,share,hide,folder,pause,ffw}.xml` | **New** SVG icons |
| `patch.py` | + GameTools attach hook, + external-data redirect to GEO-Space/Android/data |
| `app/build.gradle` | 3.25.0 (38) |
| `tools/verify_project.py` | Requires all Kotlin sources incl. PadView/PadPrefs/FalconTheme |
| `tools/verify_apks.sh` | Fixed pipefail/SIGPIPE false-failure on manifest check; full verify PASS |
| `VERSION.txt`, `UPDATE-v3.25.0.txt`, `PROJECT-INFO.txt`, `docs/UPDATE.txt` | Version/changelog sync |
| `docs/GAMEPAD-CONTROLS.txt`, `docs/gamepad-overlay-reference.jpg` | Synced from sent files |

README.md is unchanged (per build instruction).
