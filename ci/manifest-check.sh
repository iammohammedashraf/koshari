#!/usr/bin/env bash
# CI policy gate (docs/03-architecture.md "declared in the manifest and checked
# by a CI test"; docs/04-threat-model.md): Koshari has no INTERNET permission,
# no cloud backup of any kind, the fixed package id and minSdk 29.
set -euo pipefail
cd "$(dirname "$0")/.."

M=app/src/main/AndroidManifest.xml

if grep -q 'android.permission.INTERNET' "$M"; then
  echo 'FAIL: INTERNET permission must never be declared' >&2
  exit 1
fi
if ! grep -q 'android:allowBackup="false"' "$M"; then
  echo 'FAIL: android:allowBackup must be false' >&2
  exit 1
fi
if ! grep -q 'domain="root"' app/src/main/res/xml/data_extraction_rules.xml; then
  echo 'FAIL: data extraction rules must exclude the whole app data root' >&2
  exit 1
fi
if ! grep -q 'applicationId = "com.instinctappsv8.koshari"' app/build.gradle.kts; then
  echo 'FAIL: applicationId must be com.instinctappsv8.koshari' >&2
  exit 1
fi
if ! grep -q 'minSdk = 29' app/build.gradle.kts; then
  echo 'FAIL: minSdk must be 29 (Android 10)' >&2
  exit 1
fi
if ! grep -q 'namespace = "com.instinctappsv8.koshari"' app/build.gradle.kts; then
  echo 'FAIL: namespace must be com.instinctappsv8.koshari' >&2
  exit 1
fi
echo 'manifest/policy checks OK'
