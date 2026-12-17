#!/usr/bin/env bash
# Fails when a pull request changes the definition of the verdict gate itself.
#
# The gate runs on `pull_request`, so its workflow and the script it runs come from
# the pull request's own merge ref. A pull request could therefore weaken the job that
# judges it. This guard makes that visible instead of quiet: if any of the gate's own
# files differs from the base branch, the job fails and names the files.
#
# The one exemption is a change the base branch already records. The exemption lives in
# docs/governance/verdict-gate-changes.md on the base branch and names the pull request
# number; a pull request cannot write its own exemption, because the file is read from
# the base, not from the head.
#
# Fail closed: no base, no readable event, or an unreadable record is a failure.
set -euo pipefail

fail=0
bad() { printf 'FAIL: %s\n' "$*"; fail=1; }

# The inventory is the enforcement boundary, not just the two files the gate job runs.
# Every file here can disable or weaken the gate from inside an ordinary pull request:
# the job that runs the guard, the publisher and its workflows, the checker, the guard
# itself and the regression evidence for each. `verdict-recalc.yml` is the empty workflow
# the publisher watches so that opening, reopening, synchronizing or closing a pull request
# recalculates the status (issue 208); deleting it would silence that recalculation. The
# merge-hold files are deliberately absent until their own design has been reviewed and
# accepted, which is what the record says in its row for PR #192 in
# docs/governance/verdict-gate-changes.md: "The merge-hold files stay out until their own
# design is accepted." Folding them in here would quietly implement a design nobody has
# accepted. This comment cites that row and no ruling: an earlier version attributed the
# exclusion to a Director's ruling of 7 December that no file on the base carries, and a
# citation that does not resolve is not a record.
files=(
  ".github/CODEOWNERS"
  ".github/workflows/verdict-gate.yml"
  ".github/workflows/verdict-status.yml"
  ".github/workflows/verdict-recalc.yml"
  ".github/workflows/ci.yml"
  "ci/gemini-verdict-check.py"
  "ci/gemini-verdict-selftest.py"
  "ci/verdict-gate-guard.sh"
  "ci/verdict-gate-guard-selftest.sh"
  "ci/verdict-status.py"
  "ci/verdict-status-selftest.py"
  "ci/coderabbit-disposition-check.py"
  "ci/coderabbit-disposition-check-selftest.py"
)

event=${GITHUB_EVENT_PATH:-}
[ -n "$event" ] && [ -f "$event" ] || { echo "FAIL: GITHUB_EVENT_PATH is unset or missing"; exit 1; }

read -r number base head < <(python3 - "$event" <<'PY'
import json, sys
with open(sys.argv[1]) as f:
    ev = json.load(f)
pr = ev.get("pull_request") or {}
print(pr.get("number") or "", (pr.get("base") or {}).get("ref") or "", (pr.get("head") or {}).get("sha") or "")
PY
)

[ -n "$number" ] && [ -n "$base" ] && [ -n "$head" ] || { echo "FAIL: the pull request, its base or its head could not be read"; exit 1; }

git rev-parse --verify --quiet "origin/$base^{commit}" >/dev/null \
  || { echo "FAIL: the base branch origin/$base is not in this checkout, so the comparison cannot run"; exit 1; }

# Bootstrap: the change that introduces the guard is the one case that cannot have an
# exemption, because the record it would cite does not exist on the base yet. Keyed on
# the guard itself, not on the other files: once the guard is on the base, every later
# change to any of these files needs a row in the record.
if ! git cat-file -e "origin/$base:ci/verdict-gate-guard.sh" 2>/dev/null; then
  echo "The verdict gate does not exist on $base yet, so this change introduces it."
  exit 0
fi

# The comparison starts at the merge base, not at the base branch's tip. A branch cut before
# an unrelated change to one of these files differs from the tip without touching anything in
# the gate, and comparing the two endpoints failed that pull request for a change it does not
# contain: pull request #382, branched before #381 landed, failed here with an unchanged diff.
# A pull request that does touch a protected file still differs from its own merge base, so
# nothing is lost by starting there.
#
# A failed comparison is not "unchanged". This line used to end in `|| true`, which
# turned a git diff failure into empty output and reported the gate definition unchanged:
# the exact fail-open this guard exists to prevent, in the guard itself. A merge base that
# cannot be found is the same fail-open one step earlier, so it fails too.
if ! merge_base=$(git merge-base "origin/$base" "$head" 2>/dev/null) || [ -z "$merge_base" ]; then
  echo "FAIL: the merge base of origin/$base and $head could not be found, so the gate's own definition could not be compared. Treating an unreadable comparison as 'unchanged' is the fail-open this guard exists to prevent."
  exit 1
fi
if ! changed=$(git diff --name-only "$merge_base" "$head" -- "${files[@]}"); then
  echo "FAIL: git diff from the merge base to $head failed, so the gate's own definition could not be compared with the base. Treating an unreadable comparison as 'unchanged' is the fail-open this guard exists to prevent."
  exit 1
fi
if [ -z "$changed" ]; then
  echo "The gate's own definition is unchanged by this pull request."
  exit 0
fi

echo "This pull request changes the definition of the verdict gate:"
printf '  %s\n' $changed

record=docs/governance/verdict-gate-changes.md
if ! git cat-file -e "origin/$base:$record" 2>/dev/null; then
  bad "the base branch has no $record, so no change to the gate's definition can be exempt"
else
  # The record states its own rule: a row has to say the pull request number, what changed in
  # the gate's definition and why, and who decided it, and "a row without that is not an
  # exemption". This check used to read only the first cell, so a row that named the pull
  # request and left the other cells blank was reported as an approved change: the guard
  # claimed an exemption the record does not grant. Every required cell is checked now, and a
  # row that cannot be read as four cells is not an exemption either.
  record_copy=$(mktemp)
  trap 'rm -f "$record_copy"' EXIT
  git show "origin/$base:$record" > "$record_copy"
  row=$(python3 - "$number" "$record_copy" <<'PY'
import re
import sys

number, path = sys.argv[1], sys.argv[2]
# The record's table has these four columns, in this order. The names are the check's, not the
# row's: a row is read by position, so renaming a column cannot silently drop a check.
required = ("pull request", "what changed", "why", "decided by")

def cells_of(line):
    # Split on the table's own delimiters and on nothing else. A cell can carry an escaped pipe
    # (`\|`), and a split that ignores the escape shifts every later cell by one: a row with a
    # blank last cell then reads as four filled cells and passes as an exemption.
    parts = re.split(r"(?<!\\)\|", line.strip())
    if parts and not parts[0].strip():
        parts = parts[1:]
    if parts and not parts[-1].strip():
        parts = parts[:-1]
    return [part.replace("\\|", "|").strip() for part in parts]

with open(path, encoding="utf-8") as handle:
    lines = handle.read().splitlines()

for line in lines:
    if not line.lstrip().startswith("|"):
        continue
    cells = cells_of(line)
    if not cells or cells[0].replace(" ", "").upper() != "PR#" + number:
        continue
    if len(cells) != len(required):
        print("SHAPE: the row has %d cells and the table has %d columns" % (len(cells), len(required)))
        break
    blank = [name for name, cell in zip(required, cells) if not cell]
    if blank:
        print("BLANK: " + ", ".join(blank))
    else:
        print("OK")
    break
else:
    print("ABSENT")
PY
)
  case "$row" in
    OK)
      echo "The base branch already records PR #$number as an approved change to the gate's definition." ;;
    ABSENT)
      bad "PR #$number is not recorded in $record on $base, so this change to the gate's own definition is not authorised by the record" ;;
    BLANK:*)
      bad "PR #$number is recorded in $record on $base, but the row leaves required cells blank: ${row#BLANK: }. The record says a row that leaves a required field blank is not an exemption." ;;
    SHAPE:*)
      bad "PR #$number is recorded in $record on $base, but ${row#SHAPE: }, so it is not an exemption" ;;
    *)
      bad "the row for PR #$number in $record on $base could not be read, so no exemption is established" ;;
  esac
fi

[ "$fail" -eq 0 ] && echo "The gate's definition changed with a recorded exemption."
exit "$fail"

