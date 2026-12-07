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

files=(
  ".github/workflows/verdict-gate.yml"
  "ci/gemini-verdict-check.py"
  "ci/verdict-gate-guard.sh"
  "ci/gemini-verdict-selftest.py"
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

# Bootstrap: when the base branch has none of these files at all, the gate does not
# exist yet and this change is introducing it. That is the only case that needs no
# record, because there is nothing on the base for a pull request to weaken.
present=0
for f in "${files[@]}"; do
  if git cat-file -e "origin/$base:$f" 2>/dev/null; then present=1; fi
done
if [ "$present" -eq 0 ]; then
  echo "The gate's definition does not exist on $base yet, so this change introduces it."
  exit 0
fi

changed=$(git diff --name-only "origin/$base" "$head" -- "${files[@]}" || true)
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
