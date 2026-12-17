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

# Backup is disabled twice over: `allowBackup=false` is the pre-31 switch, and
# `dataExtractionRules` is what Android 12+ actually reads for cloud backup and device
# transfer. A dependency can drop the attribute through the manifest merger, and an
# attribute naming a rules file that excludes nothing is worse than a missing one
# because it looks deliberate. So the attribute is required here, and the packaged file
# it names is read out of the APK and checked: every storage domain excluded in both
# sections (issue 120, item 13).
if ! grep -Eq 'android:dataExtractionRules\(0x[0-9a-f]+\)=' <<<"$APP_BLOCK"; then
  echo 'FAIL: merged APK application must declare android:dataExtractionRules (stripped by a dependency?)' >&2
  exit 1
fi

# `aapt2 dump resources` prints the resource on one line and its packaged file on the next:
#   resource 0x7f0d0000 xml/data_extraction_rules
#     () (file) res/xml/data_extraction_rules.xml type=XML
RESOURCE_LINE=$("$AAPT2" dump resources "$APK" | grep -m1 'xml/data_extraction_rules' || true)
if [ -z "$RESOURCE_LINE" ]; then
  echo 'FAIL: the packaged APK has no xml/data_extraction_rules resource, so the rules the application names do not exist' >&2
  exit 1
fi
RULES_FILE=$("$AAPT2" dump resources "$APK" \
  | grep -A1 -F "$RESOURCE_LINE" | sed -n 's/.*(file) \(res\/[^ ]*\).*/\1/p' | head -1)
if [ -z "$RULES_FILE" ]; then
  echo 'FAIL: the packaged data_extraction_rules entry names no file, so its contents cannot be checked' >&2
  exit 1
fi
RULES_TREE=$("$AAPT2" dump xmltree --file "$RULES_FILE" "$APK")
for section in cloud-backup device-transfer; do
  # The section runs until the next element at its own depth or shallower: its own excludes
  # are nested deeper, so a plain "next E: line" stop would end the block at the first exclude.
  SECTION_BLOCK=$(awk -v want="E: $section " '
    $0 ~ want { f=1; match($0, /^ */); ind=RLENGTH; next }
    f { match($0, /^ */); if (RLENGTH <= ind && $0 ~ /E: /) exit; print }
  ' <<<"$RULES_TREE")
  if [ -z "$SECTION_BLOCK" ]; then
    echo "FAIL: packaged data_extraction_rules has no <$section> section" >&2
    exit 1
  fi
  for domain in root file database sharedpref external; do
    if ! grep -Fq "\"$domain\"" <<<"$SECTION_BLOCK"; then
      echo "FAIL: packaged data_extraction_rules <$section> does not exclude the $domain domain" >&2
      exit 1
    fi
  done
done

echo 'APK merged-manifest checks OK'
