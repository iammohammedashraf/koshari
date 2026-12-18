#!/usr/bin/env bash
# Regression test for the XML comment stripper in ci/manifest-check.sh
# (FINDING-2.2): single-line <!-- ... --> comments must not blank the rest of
# data_extraction_rules.xml, and a commented-out <exclude/> must not count.
#
# The fixture is a copy. This test used to edit the tracked rules file and restore it from a backup
# on exit, which made the repository's own file the thing under test: a run that was killed between
# the edit and the restore left the tracked file modified, the trap was registered before the backup
# was taken so a failed copy would have restored an empty file over it, and nothing checked that the
# restore had worked. The gate reads its two files from MANIFEST_CHECK_ROOT now, so the test points
# it at a temporary copy and never writes to the tracked file at all. The last check below proves
# that: the tracked files are compared against a fingerprint taken before the test ran (issue 120,
# item 74).
set -uo pipefail
cd "$(dirname "$0")/.."

TRACKED_MANIFEST=app/src/main/AndroidManifest.xml
TRACKED_RULES=app/src/main/res/xml/data_extraction_rules.xml
before=$(cat "$TRACKED_MANIFEST" "$TRACKED_RULES" | sha256sum)

work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
root="$work/root"
mkdir -p "$root/app/src/main/res/xml"
cp "$TRACKED_MANIFEST" "$root/app/src/main/AndroidManifest.xml"
cp "$TRACKED_RULES" "$root/app/src/main/res/xml/data_extraction_rules.xml"
XML=$root/app/src/main/res/xml/data_extraction_rules.xml
BACKUP=$work/original.xml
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
if MANIFEST_CHECK_ROOT="$root" bash ci/manifest-check.sh >/dev/null 2>&1; then
  echo 'PASS: single-line comments do not break the gate'
else
  echo 'FAIL: single-line comments broke the gate' >&2
  fail=1
fi

# 2. A commented-out exclusion must not satisfy the gate: remove ONLY the
#    active cloud-backup <exclude domain="file"> and add it back as a comment.
#    Every other exclusion (root included) stays active, so the gate can fail
#    for exactly one reason: whether comment handling counts the exclusion.
cp "$BACKUP" "$XML"
python3 - "$XML" <<'PY'
import sys
p = sys.argv[1]
s = open(p).read()
active = '<cloud-backup disableIfNoEncryptionCapabilities="false">\n        <exclude domain="root" path="." />\n        <exclude domain="file" path="." />'
assert active in s, 'expected active root+file exclusions at cloud-backup head'
s = s.replace(active,
    '<cloud-backup disableIfNoEncryptionCapabilities="false">\n        <exclude domain="root" path="." />\n'
    '        <!-- <exclude domain="file" path="."/> -->', 1)
assert '<!-- <exclude domain="file"' in s
assert s.count('<exclude domain="file" path="." />') == 1, 'only device-transfer file exclusion stays active'
open(p, 'w').write(s)
PY
if MANIFEST_CHECK_ROOT="$root" bash ci/manifest-check.sh >/dev/null 2>&1; then
  echo 'FAIL: commented-out exclusion wrongly satisfied the gate' >&2
  fail=1
else
  echo 'PASS: commented-out exclusion does not satisfy the gate'
fi

# 3. The fixture is a copy: the tracked files are exactly as they were.
after=$(cat "$TRACKED_MANIFEST" "$TRACKED_RULES" | sha256sum)
if [ "$before" = "$after" ]; then
  echo 'PASS: the test wrote nothing to the tracked manifest or rules'
else
  echo 'FAIL: the tracked manifest or rules changed while the test ran' >&2
  fail=1
fi

exit $fail
