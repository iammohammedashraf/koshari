#!/usr/bin/env bash
# CI policy gate (docs/03-architecture.md "declared in the manifest and checked
# by a CI test"; docs/04-threat-model.md): Koshari has no INTERNET permission,
# no cloud backup of any kind, the fixed package id and minSdk 29.
set -euo pipefail
cd "$(dirname "$0")/.."

# Where the manifest and the rules are read from. The default is the repository this script lives
# in; the selftest points it at a copy, so a test can change the files it checks without writing to
# the tracked ones at all (issue 120, item 74).
ROOT=${MANIFEST_CHECK_ROOT:-$PWD}

M=$ROOT/app/src/main/AndroidManifest.xml

if grep -q 'android.permission.INTERNET' "$M"; then
  echo 'FAIL: INTERNET permission must never be declared' >&2
  exit 1
fi
if ! grep -q 'android:allowBackup="false"' "$M"; then
  echo 'FAIL: android:allowBackup must be false' >&2
  exit 1
fi
XML=$ROOT/app/src/main/res/xml/data_extraction_rules.xml
if grep -q '<include' "$XML"; then
  echo 'FAIL: data extraction rules must not include any data path' >&2
  exit 1
fi
# Strip XML comments first: an exclusion that is commented out is not active
# and must not satisfy the policy gate below.
# Strip both single-line and multi-line comments; an awk state machine drops
# everything after a single-line <!-- ... --> because it never re-evaluates
# the closing marker on the same line.
STRIPPED=$(python3 -c 'import re,sys; print(re.sub(r"<!--.*?-->", "", sys.stdin.read(), flags=re.S))' < "$XML")
for section in cloud-backup device-transfer; do
  block=$(awk "/<$section[ >]/,/<\/$section>/" <<<"$STRIPPED")
  if [ -z "$block" ]; then
    echo "FAIL: data extraction rules must have a <$section> section" >&2
    exit 1
  fi
  for domain in root file database sharedpref external; do
    if ! grep -Fq "exclude domain=\"$domain\" path=\".\"" <<<"$block"; then
      echo "FAIL: <$section> must exclude the whole $domain domain" >&2
      exit 1
    fi
  done
done
# Check the effective assignments, not text inside comments: strip comment
# lines before matching so a commented-out value cannot satisfy the policy.
effective_gradle=$(grep -vE '^\s*(//|/\*|\*)' app/build.gradle.kts)
if ! grep -Fq 'applicationId = "com.instinctappsv8.koshari"' <<<"$effective_gradle"; then
  echo 'FAIL: applicationId must be com.instinctappsv8.koshari' >&2
  exit 1
fi
if ! grep -q 'minSdk = 29' <<<"$effective_gradle"; then
  echo 'FAIL: minSdk must be 29 (Android 10)' >&2
  exit 1
fi
if ! grep -Fq 'namespace = "com.instinctappsv8.koshari"' <<<"$effective_gradle"; then
  echo 'FAIL: namespace must be com.instinctappsv8.koshari' >&2
  exit 1
fi
echo 'manifest/policy checks OK'
