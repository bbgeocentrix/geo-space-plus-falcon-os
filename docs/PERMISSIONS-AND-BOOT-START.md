# GEO-Space permissions and boot startup

## Added manifest permissions

- `POST_NOTIFICATIONS`: Android 13+ notification permission for foreground-service status. The pinned BlackBox root build currently sets `targetSdkVersion = 28`; on Android 13+ the platform controls the first notification prompt for apps targeting API 32 or lower after notification channels are created. If the app is later retargeted to API 33+, the app requests this permission explicitly.
- `SYSTEM_ALERT_WINDOW`: already present; required only for the Falcon floating menu. It is special app access and opens the Android overlay settings page.
- `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`: used only after the user explicitly chooses the optional background reliability flow. This can increase battery use and is not required for normal cloning.
- `WAKE_LOCK`: normal permission, used only while a user-started screen recording is running. A six-hour timeout is applied and the lock is released when the recorder stops.
- `RECEIVE_BOOT_COMPLETED`: normal permission for the optional Falcon bubble auto-start setting.
- BlackBox's pinned `Bcore` manifest already declares `READ_PHONE_STATE`, `READ_PHONE_NUMBERS`, `CALL_PHONE`, `READ_CALL_LOG`, legacy external-storage permissions and `MANAGE_EXTERNAL_STORAGE`. GEO-Space checks only the runtime permissions declared by the merged APK and asks for missing phone/call-log/legacy-storage permissions only after a rationale screen. Android 11+ all-files access opens its dedicated settings page only after a separate user confirmation.

## New behaviour

At host startup, GEO-Space checks notification, BlackBox runtime, all-files, overlay and battery-exemption status. It displays one review dialog per app process only when an item is missing. The app requests only permissions that are both declared by the merged host APK and currently denied. Once a permission is granted, it is omitted from subsequent checks. If an access is later revoked, it appears as missing again after the next app process starts.

For this project the pinned BlackBox build targets API 28. On Android 13 and later, Android controls the first notification permission prompt for apps targeting API 32 or lower. GEO-Space creates its notification channels at startup and does not show a second custom notification prompt on top of Android's prompt. If notifications were previously denied, the permission summary has a direct link to GEO-Space notification settings. The app requests only missing runtime permissions and asks for separate confirmation before opening special-access settings. After the user grants access, that item is no longer included. If the user skips a setting, the flow continues without blocking clone operations. The Falcon Control Center contains **Permissions & background access** for a manual review.

The boot receiver is exported for delivery of the protected Android system boot broadcast and does nothing unless the user turns on **Auto-start Falcon Menu after reboot**. It also checks that overlay access still exists before starting the Bubble service. If Android blocks a background service start, the failure is written to the local log.

## Permissions intentionally not requested automatically

- `WRITE_CALL_LOG`: the current app does not write call history, so it is not requested.
- `MANAGE_EXTERNAL_STORAGE` is declared by the pinned BlackBox library and can be enabled from the startup access flow on Android 11+. It is a highly sensitive, optional setting. APK/APKS/XAPK import itself still uses the Android Storage Access Framework (`ACTION_OPEN_DOCUMENT`).
- Phone/call-log runtime grants (`READ_PHONE_STATE`, `READ_PHONE_NUMBERS`, `READ_CALL_LOG`, `CALL_PHONE`) are offered only after an explanation because they expose phone state and call history to the host/virtualized app environment. Grant them only when your cloned apps need those APIs. `WRITE_CALL_LOG` is not requested because GEO-Space does not write call history.

## Important call-log limitation

`READ_CALL_LOG` is a hard-restricted Android permission. Android documentation says an app cannot hold it until the installer on record allowlists it; ordinary sideload installers may not do that, so the runtime dialog cannot guarantee a grant. Google Play also restricts call-log permission to apps actively registered as the default Phone or Assistant handler (subject to narrow exceptions). GEO-Space is a virtual-app host, not a default dialer; this permission is therefore not suitable for a normal Google Play release without a qualifying core use case and approval. The code requests it only because this build is intended for the owner's sideloaded BlackBox compatibility workflow, and the system may still refuse it.

All-files access is also a special, broad permission. Android describes it as intended for core use cases such as file managers and backup tools; the user must explicitly enable it in Settings. APK import continues to use the system file picker and does not depend on all-files access.

## BlackBox dependency

The existing pinned BlackBox engine remains the runtime engine (`:Bcore`, fetched by `.github/workflows/build.yml` and patched by `patch.py`). It is already installed as the project's virtual-app runtime. No speculative third-party BlackBox fork, native hook library, or unrelated SDK was added. The current Bcore manifest contributes the phone/call-log and all-files permission declarations; the host checks the final merged package permission list before requesting any runtime permission. `BootReceiver.kt` is host-app code and does not modify the BlackBox engine API.

## Validation

`tools/verify_project.py` verifies the permission declarations, receiver component, source inventory, XML resources and Gradle configuration. A physical-device test is still required for OEM-specific battery settings, reboot delivery and foreground-service behaviour.

## Device test checklist

1. Install v3.0.1 (versionCode 7) and launch GEO-Space. On Android 13+, confirm the notification permission flow appears according to the target-SDK rules.
2. If notifications were previously denied, use **Permissions & background access** to open app notification settings.
3. Grant or skip overlay and battery settings. Confirm the flow does not loop during the same app process.
4. Enable **Auto-start Falcon Menu after reboot** and reboot. Confirm the floating bubble appears only when that setting is ON and overlay access remains granted.
5. Start screen recording, turn the screen off briefly, stop recording, and confirm the recorder releases the wake lock.
6. Disable boot auto-start and reboot again; the bubble should not start.

OEM battery managers and Android background-start restrictions can still prevent boot auto-start. Review the device log if the receiver reports a blocked service start.
