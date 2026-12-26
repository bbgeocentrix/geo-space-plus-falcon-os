#!/usr/bin/env bash
# GEO-Space APK verifier v5: never hide apksigner/aapt diagnostics.
set -Eeuo pipefail

DIST="${1:-dist}"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"

fail() {
  echo "ERROR: $*" >&2
  exit 1
}

[[ -n "$SDK" ]] || fail "Android SDK path is not set (ANDROID_HOME/ANDROID_SDK_ROOT)."
[[ -d "$SDK/build-tools" ]] || fail "Android build-tools directory not found: $SDK/build-tools"
[[ -d "$DIST" ]] || fail "APK output directory does not exist: $DIST"

# Pick the newest installed build-tools directory containing executable tools.
APKSIGNER="$(find "$SDK/build-tools" -type f -name apksigner -print 2>/dev/null | sort -V | tail -n 1)"
[[ -n "$APKSIGNER" && -x "$APKSIGNER" ]] || fail "Executable apksigner not found under $SDK/build-tools"

AAPT="$(find "$SDK/build-tools" -type f \( -name aapt -o -name aapt2 \) -print 2>/dev/null | sort -V | tail -n 1)"
[[ -n "$AAPT" && -x "$AAPT" ]] || fail "Neither aapt nor aapt2 was found under $SDK/build-tools"

shopt -s nullglob
files=("$DIST"/*.apk)
((${#files[@]} > 0)) || fail "No APK files found in $DIST"

report="$DIST/BUILD-VERIFICATION.txt"
: > "$report"
EXPECTED_PACKAGE="bb.geo.dual.space.plus.falcon.os.app"

echo "GEO-Space APK verifier v4"
echo "Android SDK: $SDK"
echo "APK signer: $APKSIGNER"
echo "APK metadata tool: $AAPT"
echo "APK count: ${#files[@]}"

for apk in "${files[@]}"; do
  echo
  echo "Checking $apk"
  printf '\nAPK: %s\n' "$(basename "$apk")" | tee -a "$report"
  [[ -s "$apk" ]] || fail "APK is empty or missing: $apk"

  echo "[1/3] Checking ZIP/APK container..."
  if ! container_output="$(unzip -t "$apk" 2>&1)"; then
    printf '%s\n' "$container_output" | tee -a "$report" >&2
    echo "File identification:" >&2
    file "$apk" >&2 || true
    echo "First 32 bytes:" >&2
    od -An -tx1 -N32 "$apk" >&2 || true
    fail "APK is not a valid ZIP/APK container: $apk"
  fi
  # Capture the listing first: with pipefail, `unzip | grep -q` can SIGPIPE unzip
  # when grep exits early, making a valid APK look like it lacks the manifest.
  apk_listing="$(unzip -Z1 "$apk")"
  if ! grep -Fxq 'AndroidManifest.xml' <<< "$apk_listing"; then
    fail "ZIP is readable but AndroidManifest.xml is missing: $apk"
  fi

  echo "[2/3] Verifying APK signature with apksigner..."
  if signer_output="$("$APKSIGNER" verify --verbose --print-certs "$apk" 2>&1)"; then
    if [[ -n "$signer_output" ]]; then
      printf '%s\n' "$signer_output" | tee -a "$report"
    fi
  else
    signer_status=$?
    [[ -n "$signer_output" ]] && printf '%s\n' "$signer_output" | tee -a "$report" >&2
    fail "apksigner rejected $(basename "$apk") (exit $signer_status). See the signer output above."
  fi

  echo "[3/3] Checking Android package identity..."
  if [[ "$(basename "$AAPT")" == "aapt2" ]]; then
    if ! badging="$("$AAPT" dump badging "$apk" 2>&1)"; then
      [[ -n "$badging" ]] && printf '%s\n' "$badging" | tee -a "$report" >&2
      fail "aapt2 could not read APK metadata: $apk"
    fi
  else
    if ! badging="$("$AAPT" dump badging "$apk" 2>&1)"; then
      [[ -n "$badging" ]] && printf '%s\n' "$badging" | tee -a "$report" >&2
      fail "aapt could not read APK metadata: $apk"
    fi
  fi

  if ! grep -Fq "package: name='$EXPECTED_PACKAGE'" <<< "$badging"; then
    printf '%s\n' "$badging" | tee -a "$report"
    fail "Unexpected package name in $apk; expected $EXPECTED_PACKAGE"
  fi

  grep '^package:' <<< "$badging" | tee -a "$report"
  grep '^sdkVersion:' <<< "$badging" | tee -a "$report" || true
  grep '^targetSdkVersion:' <<< "$badging" | tee -a "$report" || true
  echo "Signature verification: PASS" | tee -a "$report"
done

echo
echo "APK signature and package verification passed for ${#files[@]} APK(s)."
