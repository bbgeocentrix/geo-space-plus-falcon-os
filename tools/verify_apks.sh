#!/usr/bin/env bash
set -euo pipefail
DIST="${1:-dist}"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
[[ -n "$SDK" ]] || { echo "Android SDK path is not set" >&2; exit 1; }
APKSIGNER="$(find "$SDK/build-tools" -type f -name apksigner | sort -V | tail -n 1)"
AAPT="$(find "$SDK/build-tools" -type f -name aapt | sort -V | tail -n 1)"
[[ -x "$APKSIGNER" ]] || { echo "apksigner not found in Android SDK build-tools" >&2; exit 1; }
[[ -x "$AAPT" ]] || { echo "aapt not found in Android SDK build-tools" >&2; exit 1; }
shopt -s nullglob
files=("$DIST"/*.apk)
((${#files[@]} > 0)) || { echo "No APK files found in $DIST" >&2; exit 1; }
report="$DIST/BUILD-VERIFICATION.txt"
: > "$report"
for apk in "${files[@]}"; do
  echo "Checking $apk"
  "$APKSIGNER" verify --verbose "$apk" >> "$report" 2>&1
  badging="$($AAPT dump badging "$apk")"
  grep -q "package: name='bb.geo.dual.space.plus.falcon.os.app'" <<< "$badging" || {
    echo "Unexpected package name in $apk" >&2; exit 1;
  }
  printf '\nAPK: %s\n' "$(basename "$apk")" >> "$report"
  grep "^package:" <<< "$badging" >> "$report"
  grep "^sdkVersion:" <<< "$badging" >> "$report" || true
  grep "^targetSdkVersion:" <<< "$badging" >> "$report" || true
  echo "Signature verification: PASS" >> "$report"
done
echo "APK signature and package verification passed for ${#files[@]} APK(s)."
