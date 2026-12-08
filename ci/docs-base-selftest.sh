#!/usr/bin/env bash
# Regression test for the change-scoped documentation checks and the comparison base they use.
#
# Proves, for both event shapes, that the gate compares real changes: a pull request against its
# base branch, and a push to main against the commit that was there before the push. It also
# proves the gate discriminates, by passing a clean append to decisions.md and failing an edit to
# an existing line, and that a run with no usable base fails closed in CI instead of skipping the
# checks. A local run without a base keeps its old behaviour and says that it skipped them.
set -uo pipefail
cd "$(dirname "$0")/.."
repo=$(pwd)
tmp=$(mktemp -d)
branch="docs-base-selftest-$$"
cleanup() {
  git -C "$repo" worktree remove --force "$tmp/tree" >/dev/null 2>&1
  git -C "$repo" branch -D "$branch" >/dev/null 2>&1
  rm -rf "$tmp"
}
trap cleanup EXIT
fail=0
log="$tmp/out.log"
zeros=0000000000000000000000000000000000000000
ident="-c user.name=docs-base-selftest -c user.email=selftest@example.invalid"

if ! git worktree add -q --detach "$tmp/tree" HEAD; then
  echo 'FAIL: could not create the scratch worktree the test needs'
  exit 1
fi
tree="$tmp/tree"
base=$(git -C "$tree" rev-parse HEAD)
git -C "$tree" checkout -q -b "$branch" || { echo 'FAIL: could not create the scratch branch'; exit 1; }

# expect <wanted exit 0|1> <description> <command...>
expect() {
  want=$1
  desc=$2
  shift 2
  if "$@" > "$log" 2>&1; then got=0; else got=1; fi
  if [ "$got" -eq "$want" ]; then
    echo "PASS: $desc"
  else
    echo "FAIL: $desc (exit $got, wanted $want)"
    sed -n '1,12p' "$log"
    fail=1
  fi
}
# Every case sets or clears both variables itself: the job exports DOCS_BASE and
# DOCS_REQUIRE_BASE, and a case that inherited them would not test what it claims to.
docs_check() { env DOCS_BASE="$1" DOCS_REQUIRE_BASE=1 bash -c "cd '$tree' && bash ci/docs-check.sh"; }

# 1. A pull request compares against its base branch.
out=$(cd "$tree" && bash ci/resolve-docs-base.sh pull_request main "" 2>/dev/null)
if [ "$out" = "origin/main" ]; then
  echo 'PASS: a pull request resolves the base branch (origin/main)'
else
  echo "FAIL: a pull request resolved '$out' instead of origin/main"
  fail=1
fi

# 2. A push compares against the commit that was there before it, not against itself.
out=$(cd "$tree" && bash ci/resolve-docs-base.sh push "" "$base" 2>/dev/null)
if [ "$out" = "$base" ]; then
  echo "PASS: a push resolves the previous tip ($base), not the pushed commit"
else
  echo "FAIL: a push resolved '$out' instead of the previous tip $base"
  fail=1
fi

# 3. A push whose event base is missing (new branch, force push) still compares real changes.
out=$(cd "$tree" && bash ci/resolve-docs-base.sh push "" "$zeros" 2>/dev/null)
if [ "$out" = "HEAD^1" ]; then
  echo 'PASS: a push with an unusable event base falls back to the pushed commit parent'
else
  echo "FAIL: a push with an unusable event base resolved '$out' instead of HEAD^1"
  fail=1
fi

# 4. With nothing to compare against, the resolver fails rather than letting the job skip.
mkdir -p "$tmp/root"
(
  cd "$tmp/root" || exit 1
  git init -q .
  printf 'root\n' > f
  git add f
  git $ident commit -qm 'root commit'
) >/dev/null 2>&1
expect 1 'a run with no usable comparison base fails instead of skipping' \
  bash -c "cd '$tmp/root' && bash '$tree/ci/resolve-docs-base.sh' push '' '$zeros'"

# 5. A push to main resolves the previous tip, and that base is what the check then compares
#    against: a clean append passes on that shape.
push_base=$(cd "$tree" && bash ci/resolve-docs-base.sh push "" "$base" 2>/dev/null)
if [ "$push_base" = "$base" ]; then
  echo 'PASS: the push shape resolves the previous tip the check will use'
else
  echo "FAIL: the push shape resolved '$push_base' instead of the previous tip $base"
  fail=1
fi
printf '\n- Selftest: an appended governance entry.\n' >> "$tree/decisions.md"
git -C "$tree" $ident commit -qam 'selftest: append a governance entry'
expect 0 'an appended governance entry passes on the push-to-main shape' docs_check "$push_base"

# 6. An edit to an existing line of a governance file fails, and names the file.
python3 - "$tree/decisions.md" <<'PY'
import sys
path = sys.argv[1]
lines = open(path).read().split('\n')
for i, line in enumerate(lines):
    if line.strip() and not line.startswith('---') and not line.startswith('#'):
        lines[i] = line + ' (selftest edit)'
        break
else:
    raise SystemExit('no editable line found in decisions.md')
open(path, 'w').write('\n'.join(lines))
PY
git -C "$tree" $ident commit -qam 'selftest: edit an existing governance line'
expect 1 'an edit to an existing governance line fails on the push-to-main shape' docs_check "$push_base"
if grep -q 'decisions.md is append-only' "$log"; then
  echo 'PASS: the failure names the governance file it caught'
else
  echo 'FAIL: the failure did not name decisions.md'
  sed -n '1,12p' "$log"
  fail=1
fi

# 7. The same violating tree also fails on the pull-request shape, against the base branch.
pr_base=$(cd "$tree" && bash ci/resolve-docs-base.sh pull_request main "" 2>/dev/null)
expect 1 'the same violation fails on the pull-request shape' docs_check "$pr_base"

# 8. CI with no base fails closed rather than passing on nothing.
expect 1 'CI with no usable base fails closed' \
  env -u DOCS_BASE DOCS_REQUIRE_BASE=1 bash -c "cd '$tree' && bash ci/docs-check.sh"
if grep -q 'change-scoped checks cannot run' "$log"; then
  echo 'PASS: the fail-closed message says the change-scoped checks could not run'
else
  echo 'FAIL: the fail-closed run did not say why it failed'
  sed -n '1,12p' "$log"
  fail=1
fi

# 9a. A deleted bullet fails. This is the case the old rule could not see: git renders a removed
# bullet as '-- ...', so a rule looking for '^-[^-]' skipped exactly the lines these files are made of.
git -C "$tree" reset -q --hard "$push_base"
python3 - "$tree/decisions.md" <<'DELBULLET'
import sys
path = sys.argv[1]
lines = open(path).read().split('\n')
for i, line in enumerate(lines):
    if line.startswith('- '):
        del lines[i]
        break
else:
    raise SystemExit('no bullet found in decisions.md')
open(path, 'w').write('\n'.join(lines))
DELBULLET
git -C "$tree" $ident commit -qam 'selftest: delete a governance bullet'
expect 1 'a deleted bullet in decisions.md fails' docs_check "$push_base"
if grep -q 'append-only' "$log"; then
  echo 'PASS: the deletion failure says the file is append-only'
else
  echo 'FAIL: the deletion failure did not say why'
  sed -n '1,12p' "$log"
  fail=1
fi

# 9b. A reordered pair of lines fails, because the file no longer begins with the base's lines.
git -C "$tree" reset -q --hard "$push_base"
python3 - "$tree/decisions.md" <<'REORDER'
import sys
path = sys.argv[1]
lines = open(path).read().split('\n')
idx = [i for i, line in enumerate(lines) if line.startswith('- ')]
if len(idx) < 2:
    raise SystemExit('fewer than two bullets in decisions.md')
a, b = idx[0], idx[1]
lines[a], lines[b] = lines[b], lines[a]
open(path, 'w').write('\n'.join(lines))
REORDER
git -C "$tree" $ident commit -qam 'selftest: reorder two governance lines'
expect 1 'two reordered lines in decisions.md fail' docs_check "$push_base"

# 9c. The operational decision log is checked too, and a deleted bullet there fails.
git -C "$tree" reset -q --hard "$push_base"
python3 - "$tree/docs/operational-decisions.md" <<'DELOP'
import sys
path = sys.argv[1]
lines = open(path).read().split('\n')
for i, line in enumerate(lines):
    if line.startswith('- '):
        del lines[i]
        break
else:
    raise SystemExit('no bullet found in the operational decision log')
open(path, 'w').write('\n'.join(lines))
DELOP
git -C "$tree" $ident commit -qam 'selftest: delete a bullet from the operational decision log'
expect 1 'a deleted bullet in the operational decision log fails' docs_check "$push_base"
if grep -q 'docs/operational-decisions.md' "$log"; then
  echo 'PASS: the failure names the operational decision log'
else
  echo 'FAIL: the failure did not name the operational decision log'
  sed -n '1,12p' "$log"
  fail=1
fi

# 9d. An append to the operational decision log still passes, so the new file in the set is not a
# blanket refusal to change it.
git -C "$tree" reset -q --hard "$push_base"
printf '\n- Selftest: an appended operational entry.\n' >> "$tree/docs/operational-decisions.md"
git -C "$tree" $ident commit -qam 'selftest: append an operational entry'
expect 0 'an appended operational entry passes' docs_check "$push_base"

# 9e. Deleting a governance file outright fails. The prefix comparison cannot run on a file that is
# not there, so the file's absence is the failure.
git -C "$tree" reset -q --hard "$push_base"
git -C "$tree" rm -q decisions.md
git -C "$tree" $ident commit -qam 'selftest: delete the decisions log'
expect 1 'deleting decisions.md fails' docs_check "$push_base"
if grep -q 'deletes it' "$log"; then
  echo 'PASS: the deletion failure says the file was deleted'
else
  echo 'FAIL: the deletion failure did not say the file was deleted'
  sed -n '1,12p' "$log"
  fail=1
fi

# 9f. The one written exception in decisions.md passes: a decision's status flips from active to
# superseded by a named entry, which is how the log itself says a decision is replaced.
git -C "$tree" reset -q --hard "$push_base"
python3 - "$tree/decisions.md" <<'STATUSFLIP'
import sys
path = sys.argv[1]
lines = open(path).read().split('\n')
for i, line in enumerate(lines):
    if line.strip() == '- Status: active':
        lines[i] = '- Status: superseded by D-999'
        break
else:
    raise SystemExit('no active decision to supersede in decisions.md')
open(path, 'w').write('\n'.join(lines))
STATUSFLIP
git -C "$tree" $ident commit -qam 'selftest: supersede a decision by status flip'
expect 0 'a status flip on a superseded decision passes' docs_check "$push_base"

# 9g. The same shape is not an exception anywhere else. The operational log is strictly append-only
# by ruling (O-006), so editing a line that is already there fails there.
git -C "$tree" reset -q --hard "$push_base"
python3 - "$tree/docs/operational-decisions.md" <<'EDITOP'
import sys
path = sys.argv[1]
lines = open(path).read().split('\n')
for i, line in enumerate(lines):
    if line.startswith('- '):
        lines[i] = line + ' (edited)'
        break
else:
    raise SystemExit('no bullet found in the operational decision log')
open(path, 'w').write('\n'.join(lines))
EDITOP
git -C "$tree" $ident commit -qam 'selftest: edit an existing operational line'
expect 1 'an edit to an existing operational line fails' docs_check "$push_base"

# 10. The named preamble exception is bound to the preamble's own line, and to nothing else.
# The exception exists so the log's numbering sentence could be replaced once, when the Owner moved
# allocation to Instinct. A rule that matched the sentence wherever it appeared would let anyone
# append a copy and replace that, so the duplicate is the case that matters and it has to fail. The
# near-miss and the deletion are here because both are one edit away from the permitted one.
git -C "$tree" reset -q --hard "$push_base"
# The python block exits non-zero when a case fails, so a non-zero exit is what sets fail.
if ! python3 - "$tree/decisions.md" "$repo" <<'PREAMBLE'
import importlib.util, os, subprocess, sys, tempfile
head_path, repo = sys.argv[1], sys.argv[2]
spec = importlib.util.spec_from_file_location("cap", os.path.join(repo, "ci/check-append-only.py"))
cap = importlib.util.module_from_spec(spec)
spec.loader.exec_module(cap)
head = open(head_path, encoding="utf-8").read().split("\n")
before, after = cap.PREAMBLE_NUMBERING_BEFORE, cap.PREAMBLE_NUMBERING_AFTER
if after not in head:
    print("FAIL: the log does not carry the sentence the exception names, so it cannot be tested")
    raise SystemExit(1)
index = head.index(after)
base = list(head)
base[index] = before  # the log as it stood before this change


def check(base_lines, head_lines):
    with tempfile.TemporaryDirectory() as work:
        base_file = os.path.join(work, "base.md")
        head_file = os.path.join(work, "head.md")
        with open(base_file, "w", encoding="utf-8") as handle:
            handle.write("\n".join(base_lines))
        with open(head_file, "w", encoding="utf-8") as handle:
            handle.write("\n".join(head_lines))
        result = subprocess.run(
            ["python3", os.path.join(repo, "ci/check-append-only.py"), base_file, head_file, "decisions.md", "1"],
            capture_output=True, text=True,
        )
        return result.returncode


near = list(head)
near[index] = after.replace("Director.", "Director!")
duplicate_base = base + [before]
duplicate_head = duplicate_base[:-1] + [after]
cases = [
    ("the preamble sentence may be replaced on its own line", base, head, 0),
    ("a one-character near-miss on that line fails", base, near, 1),
    ("deleting the preamble sentence fails", base, [line for i, line in enumerate(head) if i != index], 1),
    ("a copy of the sentence appended elsewhere cannot be replaced under the exception", duplicate_base, duplicate_head, 1),
]
failed = 0
for description, base_lines, head_lines, want in cases:
    got = check(base_lines, head_lines)
    if got == want:
        print("PASS: " + description)
    else:
        print("FAIL: %s (exit %d, wanted %d)" % (description, got, want))
        failed = 1
raise SystemExit(failed)
PREAMBLE
then
  fail=1
fi

# 9. A local run without a base still works and says the checks were skipped.
expect 0 'a local run without a base passes' \
  env -u DOCS_BASE -u DOCS_REQUIRE_BASE bash -c "cd '$tree' && bash ci/docs-check.sh"
if grep -q 'change-scoped checks are skipped' "$log"; then
  echo 'PASS: a local run says the change-scoped checks were skipped'
else
  echo 'FAIL: a local run skipped them without saying so'
  sed -n '1,12p' "$log"
  fail=1
fi

exit $fail
