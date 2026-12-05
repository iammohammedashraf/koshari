#!/usr/bin/env bash
# The project licence must be the official GNU GPL v3 text, unmodified.
#
# Pinned by hash so an edit to the licence cannot pass review unnoticed, plus two content
# assertions so a wrong file with a right hash cannot slip through.
set -eu

root="$(cd "$(dirname "$0")/.." && pwd)"
expected=$(cat "$root/ci/license.sha256")

if [ ! -f "$root/LICENSE" ]; then
  echo "FAIL: LICENSE is missing"
  exit 1
fi

actual=$(sha256sum "$root/LICENSE" | cut -d' ' -f1)
if [ "$actual" != "$expected" ]; then
  echo "FAIL: LICENSE does not match the pinned official text"
  echo "  expected $expected"
  echo "  actual   $actual"
  exit 1
fi

head -1 "$root/LICENSE" | grep -q 'GNU GENERAL PUBLIC LICENSE' \
  || { echo "FAIL: LICENSE is not the GNU GPL text"; exit 1; }
grep -q 'Version 3, 29 June 2007' "$root/LICENSE" \
  || { echo "FAIL: LICENSE is not version 3"; exit 1; }
grep -q 'END OF TERMS AND CONDITIONS' "$root/LICENSE" \
  || { echo "FAIL: LICENSE looks truncated"; exit 1; }

echo "LICENSE matches the official GNU GPL v3 text (sha256 $actual)"
