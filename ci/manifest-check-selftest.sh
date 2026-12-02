#!/usr/bin/env bash
# Regression test for the XML comment stripper in ci/manifest-check.sh
# (FINDING-2.2): single-line <!-- ... --> comments must not blank the rest of
# data_extraction_rules.xml, and a commented-out <exclude/> must not count.
set -uo pipefail
cd "$(dirname "$0")/.."

XML=app/src/main/res/xml/data_extraction_rules.xml
BACKUP=$(mktemp)
trap 'cp "$BACKUP" "$XML"; rm -f "$BACKUP"' EXIT
cp "$XML" "$BACKUP"
fail=0

# 1. Single-line comments above and inside the sections: gate must still pass.
cp "$BACKUP" "$XML"
python3 - "$XML" <<'PY'
import sys
p = sys.argv[1]
s = open(p).read()
assert '<cloud-backup ' in s, 'expected <cloud-backup ...> element'
s = s.replace('<cloud-backup ', '<!-- inline comment above -->\n<cloud-backup><!-- inline inside --> ', 1)
assert '<!-- inline comment above -->' in s
open(p, 'w').write(s)
PY
if bash ci/manifest-check.sh >/dev/null 2>&1; then
  echo 'PASS: single-line comments do not break the gate'
else
  echo 'FAIL: single-line comments broke the gate' >&2
  fail=1
fi

# 2. A commented-out exclusion must not satisfy the gate: removing every
#    active <exclude> while leaving one commented out must fail the gate.
cp "$BACKUP" "$XML"
python3 - "$XML" <<'PY'
import re, sys
p = sys.argv[1]
s = open(p).read()
s = re.sub(r'<exclude[^/]*/>', '', s)  # drop all active exclusions
s = s.replace('<cloud-backup ', '<cloud-backup ', 1)
s = s.replace('<cloud-backup', '<cloud-backup', 1)
s = s.replace('<cloud-backup disableIfNoEncryptionCapabilities="false">',
              '<cloud-backup disableIfNoEncryptionCapabilities="false">\n    <!-- <exclude domain="file" path="."/> -->', 1)
assert '<!-- <exclude' in s
open(p, 'w').write(s)
PY
if bash ci/manifest-check.sh >/dev/null 2>&1; then
  echo 'FAIL: commented-out exclusion wrongly satisfied the gate' >&2
  fail=1
else
  echo 'PASS: commented-out exclusion does not satisfy the gate'
fi

exit $fail
