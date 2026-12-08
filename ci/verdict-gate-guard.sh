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
# merge-hold files are deliberately
# absent: the Director's ruling of 7 December defers them to their own design review,
# and folding them in here would quietly implement a design nobody has accepted.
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

# A failed comparison is not "unchanged". This line used to end in `|| true`, which
# turned a git diff failure into empty output and reported the gate definition unchanged:
# the exact fail-open this guard exists to prevent, in the guard itself.
if ! changed=$(git diff --name-only "origin/$base" "$head" -- "${files[@]}"); then
  echo "FAIL: git diff against origin/$base failed, so the gate's own definition could not be compared with the base. Treating an unreadable comparison as 'unchanged' is the fail-open this guard exists to prevent."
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
  if git show "origin/$base:$record" | grep -qE "^\| *PR #$number *\|"; then
    echo "The base branch already records PR #$number as an approved change to the gate's definition."
  else
    bad "PR #$number is not recorded in $record on $base, so this change to the gate's own definition is not authorised by the record"
  fi
fi

[ "$fail" -eq 0 ] && echo "The gate's definition changed with a recorded exemption."
exit "$fail"

