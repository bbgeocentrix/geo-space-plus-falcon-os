#!/usr/bin/env python3
"""Dependency-free GEO-Space source preflight checks for CI."""
from pathlib import Path
import re
import sys
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
errors = []

manifest = ROOT / "app/src/main/AndroidManifest.xml"
if not manifest.is_file():
    errors.append(f"Missing {manifest.relative_to(ROOT)}")
else:
    try:
        tree = ET.parse(manifest)
        root = tree.getroot()
        ns = "{http://schemas.android.com/apk/res/android}"
        app = root.find("application")
        if app is None:
            errors.append("Manifest has no <application>")
        else:
            names = {node.get(ns + "name", ""): node for node in app}
            for required in (".Main", ".Recorder", ".Bubble", ".BootReceiver"):
                if required not in names:
                    errors.append(f"Manifest missing component {required}")
            boot_receiver = names.get(".BootReceiver")
            if boot_receiver is not None and boot_receiver.get(ns + "exported") != "true":
                errors.append("BootReceiver must be exported so Android can deliver BOOT_COMPLETED")
            if app.get(ns + "allowBackup") != "false":
                errors.append("Manifest must keep allowBackup=false")
        permissions = {node.get("{http://schemas.android.com/apk/res/android}name", "") for node in root.findall("uses-permission")}
        for required_permission in (
            "android.permission.POST_NOTIFICATIONS",
            "android.permission.WAKE_LOCK",
            "android.permission.RECEIVE_BOOT_COMPLETED",
            "android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS",
        ):
            if required_permission not in permissions:
                errors.append(f"Manifest missing permission: {required_permission}")
    except ET.ParseError as exc:
        errors.append(f"Manifest XML parse error: {exc}")

falcon_logo = ROOT / "app/src/main/res/drawable-nodpi/falcon.jpg"
if not falcon_logo.is_file() or falcon_logo.stat().st_size < 10_000:
    errors.append("Missing or unexpectedly small Falcon OS logo: app/src/main/res/drawable-nodpi/falcon.jpg")

res = ROOT / "app/src/main/res"
if res.exists():
    for xml in res.rglob("*.xml"):
        try:
            ET.parse(xml)
        except ET.ParseError as exc:
            errors.append(f"Invalid XML {xml.relative_to(ROOT)}: {exc}")
    values = res / "values"
    if values.exists():
        for item in values.rglob("*"):
            if item.is_file() and item.suffix.lower() != ".xml":
                errors.append(f"Android values resource must end in .xml: {item.relative_to(ROOT)}")

source = ROOT / "app/src/main/kotlin/bb/geo/dual/space/plus/falcon/os/app"
for name in ("App.kt", "Main.kt", "BootReceiver.kt", "Store.kt", "Importer.kt", "AppTools.kt", "Engines.kt", "AppPicker.kt", "Bubble.kt", "GameTools.kt", "Recorder.kt", "PadView.kt", "PadPrefs.kt", "FalconTheme.kt", "StatusMetrics.kt", "StatusView.kt", "Notify.kt", "PrivateVault.kt", "ShareBridge.kt", "Lock.kt", "Compat.kt", "Modules.kt", "AutoImport.kt", "Panel.kt"):
    if not (source / name).is_file():
        errors.append(f"Missing Kotlin source: {name}")

main_source = source / "Main.kt"
if main_source.is_file():
    main_text = main_source.read_text(encoding="utf-8")
    for token in ("missingFalconRuntimePermissions", "Environment.isExternalStorageManager()", "Settings.canDrawOverlays(this)", "ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS", "requestPermissions(missing.toTypedArray()"):
        if token not in main_text:
            errors.append(f"Permission flow missing expected check: {token}")
    if "WRITE_CALL_LOG" in main_text:
        errors.append("Do not request WRITE_CALL_LOG: GEO-Space does not write call history")

build = ROOT / "app/build.gradle"
if not build.is_file():
    errors.append("Missing app/build.gradle")
else:
    text = build.read_text(encoding="utf-8")
    for token in ("applicationId", "signingConfigs", "v1SigningEnabled true", "v2SigningEnabled true", "arm64-v8a", "armeabi-v7a"):
        if token not in text:
            errors.append(f"Gradle config missing expected setting: {token}")

patch = ROOT / "patch.py"
if patch.is_file():
    try:
        compile(patch.read_text(encoding="utf-8"), str(patch), "exec")
    except SyntaxError as exc:
        errors.append(f"patch.py syntax error: {exc}")

if errors:
    print("GEO-Space preflight FAILED:")
    for error in errors:
        print(f" - {error}")
    sys.exit(1)

print("GEO-Space preflight passed: manifest, resources, required sources, Gradle config and patch syntax.")
