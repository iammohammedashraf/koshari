#!/usr/bin/env bash
# CI policy gate on the BUILT artifact (docs/03-architecture.md §3.1,
# docs/04-threat-model.md §4.3 "Malicious dependency -> no network permission",
# docs/05-test-plan.md §5.1(7)): the merged manifest inside the built APK must
# have no INTERNET permission, backup disabled, the fixed package id and
# minSdk 29. A dependency can inject permissions or flip allowBackup through
# Manifest Merger without touching app/src/main/AndroidManifest.xml, so the
# source-level check (ci/manifest-check.sh) is only a pre-check; this script
# is the gate. Run after assembleDebug.
set -euo pipefail
cd "$(dirname "$0")/.."

APK="${1:-app/build/outputs/apk/debug/app-debug.apk}"
if [ ! -f "$APK" ]; then
  echo "FAIL: APK not found at $APK (run assembleDebug first)" >&2
  exit 1
fi

# Locate aapt2 from the Android SDK build-tools (newest version wins).
AAPT2=""
for root in "${ANDROID_HOME:-}" "${ANDROID_SDK_ROOT:-}" "$HOME/Android/Sdk" "$HOME/android-sdk"; do
  [ -d "$root/build-tools" ] || continue
  cand=$(ls -1 "$root"/build-tools/*/aapt2 2>/dev/null | sort -V | tail -1)
  [ -n "$cand" ] && AAPT2="$cand"
done
if [ -z "$AAPT2" ]; then
  echo 'FAIL: aapt2 not found in any Android SDK build-tools directory' >&2
  exit 1
fi

BADGING=$("$AAPT2" dump badging "$APK")

if ! grep -q "package: name='com.instinctappsv8.koshari'" <<<"$BADGING"; then
  echo 'FAIL: merged APK package id must be com.instinctappsv8.koshari' >&2
  exit 1
fi
if ! grep -Eq "(minSdkVersion|sdkVersion):'29'" <<<"$BADGING"; then
  echo 'FAIL: merged APK minSdkVersion must be 29 (Android 10)' >&2
  exit 1
fi
if grep -Eq "uses-permission(-sdk-[0-9]+)?: name='android\.permission\.INTERNET'" <<<"$BADGING"; then
  echo 'FAIL: merged APK declares INTERNET permission (injected by a dependency?)' >&2
  exit 1
fi

# allowBackup lives on the <application> element; badging does not report it.
# Default is true, so the attribute must be present and explicitly false (0x0).
XMLTREE=$("$AAPT2" dump xmltree --file AndroidManifest.xml "$APK")
# Stop at the first CHILD element (indented E: lines): only <application>'s
# own attributes belong in this block. The old ^E: [a-z] stop never matched
# indented children, so the block ran to EOF.
APP_BLOCK=$(awk '/E: application /{f=1; print; next} f && /^[[:space:]]*E: / {exit} f{print}' <<<"$XMLTREE")
if ! grep -Eq 'android:allowBackup\(0x[0-9a-f]+\)=(\(type 0x[0-9a-f]+\)0x0|false)' <<<"$APP_BLOCK"; then
  echo 'FAIL: merged APK application must set android:allowBackup=false' >&2
  exit 1
fi

echo 'APK merged-manifest checks OK'
