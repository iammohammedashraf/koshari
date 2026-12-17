#!/usr/bin/env bash
# Regression test for ci/verdict-gate-guard.sh.
#
# Proves the guard discriminates, and that it fails closed when it cannot tell:
#   - a pull request that does not touch the gate's definition passes
#   - each protected file, changed on its own, fails and is named in the output
#   - a protected file deleted on its own fails the same way, so removing one is not a way
#     around the guard
#   - a branch cut before an unrelated change to a protected file passes, because the comparison
#     starts at the merge base rather than at the base branch's tip
#   - a change the base already records as an approved gate change passes
#   - a failed `git diff` fails the guard instead of being read as "unchanged"
#   - a base that does not carry the guard yet takes the bootstrap path
#   - the inventory is read as the guard declares it, so an entry added without quotes is a
#     change to the boundary and fails like any other
#   - an exemption row that names the pull request and leaves a required cell blank is not an
#     exemption
#
# The `git diff` case is the one that matters most: the guard used to end its comparison with
# `|| true`, so a diff that could not run produced empty output and the guard reported
# the gate's definition unchanged. A guard whose own header says "fail closed" has to be
# tested on the input it cannot read, not only on the inputs it can. The inventory and the
# blank-cell case are the same shape one step over: the guard read a subset of what it
# claimed to read, and the test proved only that subset.
set -uo pipefail
cd "$(dirname "$0")/.."
repo=$(pwd)
tmp=$(mktemp -d)
worktree="$tmp/tree"
base_ref=refs/remotes/origin/verdict-guard-selftest
ident="-c user.name=verdict-gate-guard-selftest -c user.email=selftest@example.invalid"
real_git=$(command -v git)
cleanup() {
  git -C "$repo" worktree remove --force "$worktree" >/dev/null 2>&1
  git -C "$repo" update-ref -d "$base_ref" >/dev/null 2>&1
  rm -rf "$tmp"
}
trap cleanup EXIT

fail=0
log="$tmp/out.log"
ok() { echo "PASS: $1"; }
bad() { echo "FAIL: $1"; sed -n '1,10p' "$log"; fail=1; }

git worktree add -q --detach "$worktree" HEAD || { echo 'FAIL: could not create the scratch worktree the test needs'; exit 1; }
G() { git -C "$worktree" "$@"; }

# The pinned inventory: the test's own copy of the boundary, not a read of the file under test.
# It is fixed, so a silent widening or narrowing changes what the gate protects and has to fail
# here and be argued for, not slip through in a diff nobody reads. The per-file cases below loop
# over this list, so every protected path is exercised. That loop used to carry its own hardcoded
# copy of the list, and the two had drifted: `.github/workflows/verdict-recalc.yml` was inside the
# guard's inventory and no case here ever changed it.
expected_inventory=$(printf '%s\n' \
  .github/CODEOWNERS \
  .github/workflows/verdict-gate.yml \
  .github/workflows/verdict-status.yml \
  .github/workflows/verdict-recalc.yml \
  .github/workflows/ci.yml \
  ci/gemini-verdict-check.py \
  ci/gemini-verdict-selftest.py \
  ci/verdict-gate-guard.sh \
  ci/verdict-gate-guard-selftest.sh \
  ci/verdict-status.py \
  ci/verdict-status-selftest.py \
  ci/coderabbit-disposition-check.py \
  ci/coderabbit-disposition-check-selftest.py | sort)

# The inventory as the guard's own declaration defines it, one entry per line. The parse is
# strict: every line inside `files=( ... )` has to be blank, a comment, or exactly one entry,
# quoted or bare, and anything else is reported instead of skipped. Skipping is how an unquoted
# entry went unseen: the extraction here read only the quoted strings, so a `README.md` added
# without quotes made bash protect one path more than the comparison saw, and the comparison
# passed. A bare entry holding no expansion or glob character reaches bash as itself, so a strict
# parse of those two forms and bash's own expansion agree; anything that could differ is refused.
parse_inventory() {
  python3 - "$1" <<'PY'
import re
import sys

path = sys.argv[1]
with open(path, encoding="utf-8") as handle:
    lines = handle.read().splitlines()

start = None
for i, line in enumerate(lines):
    if line.startswith("files=("):
        start = i
        break
if start is None:
    sys.exit("FAIL: the guard has no files=( ... ) declaration")
if lines[start][len("files=("):].strip():
    sys.exit("FAIL: unsupported declaration syntax in the guard inventory: %s" % lines[start])

entries = []
closed = False
for line in lines[start + 1:]:
    line = line.strip()
    if line == ")":
        closed = True
        break
    if not line or line.startswith("#"):
        continue
    if line.startswith('"'):
        if not re.fullmatch(r'"[^"$`*?\[\]{}~\\]+"', line):
            sys.exit("FAIL: unsupported declaration syntax in the guard inventory: %s" % line)
        entries.append(line[1:-1])
    elif re.fullmatch(r"[A-Za-z0-9._/-]+", line):
        entries.append(line)
    else:
        sys.exit("FAIL: unsupported declaration syntax in the guard inventory: %s" % line)
if not closed:
    sys.exit("FAIL: the guard's files=( ... ) declaration is not closed")
print("\n".join(entries))
PY
}

# check_inventory <guard-file> succeeds when that file declares exactly the pinned list.
check_inventory() {
  local got
  got=$(parse_inventory "$1") || return 1
  [ -n "$got" ] || return 1
  [ "$(printf '%s\n' "$got" | sort)" = "$expected_inventory" ]
}

# The base the guard compares against. It carries the guard itself, so the guard does not
# take its bootstrap path, and it carries a record with one row the exemption case uses. The
# row is written in the record's own four columns, because the guard reads a row by position
# and a row that leaves a required cell blank is not an exemption.
mkdir -p "$worktree/docs/governance"
cat > "$worktree/docs/governance/verdict-gate-changes.md" <<'REC'
# Changes to the verdict gate's own definition

| Pull request | What changed | Why | Decided by |
| --- | --- | --- | --- |
| PR #999 | the selftest fixture change | the exemption case reads this row | the selftest fixture decided it |
REC
G add docs/governance/verdict-gate-changes.md || exit 1
# The base carries .github/CODEOWNERS so the cases below can change it and delete it. It
# arrives on main in its own pull request, so a fixture that did not seed it could only ever
# add it, and never test the removal this inventory entry exists to catch.
mkdir -p "$worktree/.github"
cat > "$worktree/.github/CODEOWNERS" <<'OWNERS'
* @selftest-fixture
OWNERS
G add .github/CODEOWNERS || exit 1
G $ident commit -q -m 'selftest: base record' || exit 1
base_sha=$(G rev-parse HEAD)
G update-ref "$base_ref" "$base_sha" || exit 1

event() { # event <file> <number> <base> <head>
  python3 - "$@" <<'PY'
import json, sys
path, number, base, head = sys.argv[1:5]
json.dump({"pull_request": {"number": int(number),
                            "base": {"ref": base},
                            "head": {"sha": head}}}, open(path, "w"))
PY
}

run() { # run <number> <head>
  event "$tmp/event.json" "$1" verdict-guard-selftest "$2"
  if (cd "$worktree" && GITHUB_EVENT_PATH="$tmp/event.json" bash ci/verdict-gate-guard.sh) > "$log" 2>&1; then
    got=0
  else
    got=1
  fi
}

# 1. Nothing protected changed.
run 101 "$base_sha"
if [ "$got" -eq 0 ] && grep -q 'unchanged' "$log"; then
  ok 'an untouched gate definition passes'
else
  bad 'an untouched gate definition should pass and say it is unchanged'
fi

# 1b. A branch cut before an unrelated change to a protected file is not a change to the gate.
# The head below carries one ordinary file and was branched from the base; the base then moves on
# with a change to a protected file. Comparing the two endpoints reported this head as changing
# the gate and failed it, which is what happened to pull request #382: it was branched before
# #381 landed and failed here while touching nothing in the gate. The comparison starts at the
# merge base now, so this passes. The control is case 2 below, where the head itself changes the
# protected file and still fails.
G reset -q --hard "$base_sha" || exit 1
mkdir -p "$worktree/docs"
printf 'an ordinary change\n' > "$worktree/docs/selftest-ordinary.txt"
G add -- docs/selftest-ordinary.txt || exit 1
G $ident commit -q -m 'selftest: an ordinary change on a branch' || exit 1
ordinary_head=$(G rev-parse HEAD)
printf '\n# selftest touch\n' >> "$worktree/ci/gemini-verdict-check.py"
G add -- ci/gemini-verdict-check.py || exit 1
G $ident commit -q -m 'selftest: the base moves on with a protected change' || exit 1
G update-ref "$base_ref" "$(G rev-parse HEAD)" || exit 1
run 101 "$ordinary_head"
if [ "$got" -eq 0 ] && grep -q 'unchanged' "$log"; then
  ok 'a branch cut before an unrelated protected change passes'
else
  bad 'a branch cut before an unrelated protected change should pass, not fail for a change it does not carry'
fi
G update-ref "$base_ref" "$base_sha" || exit 1
G reset -q --hard "$base_sha" || exit 1

# 2. Each protected file, one at a time, taken from the pinned list above so a path added to the
# boundary is exercised here without a second list to keep in step with the first.
while IFS= read -r f; do
  printf '\n# selftest touch\n' >> "$worktree/$f"
  G add -- "$f" || exit 1
  G $ident commit -q -m "selftest: touch $f" || exit 1
  sha=$(G rev-parse HEAD)
  run 101 "$sha"
  if [ "$got" -eq 1 ] && grep -qF "$f" "$log"; then
    ok "changing $f fails and the failure names it"
  else
    bad "changing $f should fail and name the file"
  fi
  G reset -q --hard "$base_sha" || exit 1
done <<< "$expected_inventory"

# 2b. The inventory itself is fixed. A silent widening or narrowing changes what the gate
# protects, so it has to fail here and be argued for, not slip through in a diff nobody reads.
# This is the passing control for the case after it.
if check_inventory "$worktree/ci/verdict-gate-guard.sh"; then
  ok 'the protected inventory is exactly the expected enforcement boundary'
else
  printf '%s\n' 'FAIL: the protected inventory changed' > "$log"
  printf 'expected:\n%s\nactual:\n%s\n' \
    "$expected_inventory" "$(parse_inventory "$worktree/ci/verdict-gate-guard.sh" 2>&1)" >> "$log"
  bad 'the protected inventory should be exactly the expected enforcement boundary'
fi

# 2b2. An unquoted entry is still an entry. `files=(... README.md ...)` makes bash protect one
# path more, and a parser that reads only the quoted strings compares the pinned list with itself
# and passes while the boundary has grown. The fixture adds exactly that line to the same file
# that passes above, so the case fails only because of the unquoted entry.
sed -i 's|^  "ci/verdict-status-selftest.py"$|  "ci/verdict-status-selftest.py"\n  README.md|' \
  "$worktree/ci/verdict-gate-guard.sh"
if grep -qx '  README.md' "$worktree/ci/verdict-gate-guard.sh"; then
  if check_inventory "$worktree/ci/verdict-gate-guard.sh"; then
    bad 'an unquoted inventory entry should fail the inventory check, not pass it'
  else
    ok 'an unquoted inventory entry fails the inventory check'
  fi
else
  bad 'the unquoted-entry fixture was not written, so the case above proves nothing'
fi
G checkout -q -- ci/verdict-gate-guard.sh || exit 1

# 2c. A protected file deleted on its own is a change too. This is the case the inventory
# entry for .github/CODEOWNERS exists for: a pull request that removes the file removes the
# boundary in the same merge that would have needed it.
G rm -q -- .github/CODEOWNERS || exit 1
G $ident commit -q -m 'selftest: delete .github/CODEOWNERS' || exit 1
sha=$(G rev-parse HEAD)
run 101 "$sha"
if [ "$got" -eq 1 ] && grep -qF '.github/CODEOWNERS' "$log"; then
  ok 'deleting .github/CODEOWNERS fails and the failure names it'
else
  bad 'deleting .github/CODEOWNERS should fail and name the file'
fi
G reset -q --hard "$base_sha" || exit 1

# 3. The same change, recorded on the base.
printf '\n# selftest touch\n' >> "$worktree/ci/gemini-verdict-check.py"
G add -- ci/gemini-verdict-check.py || exit 1
G $ident commit -q -m 'selftest: recorded change' || exit 1
recorded_sha=$(G rev-parse HEAD)
run 999 "$recorded_sha"
if [ "$got" -eq 0 ] && grep -q 'already records PR #999' "$log"; then
  ok 'a change the base records as approved passes'
else
  bad 'a change the base records as approved should pass'
fi

# 3b. A row that names the pull request and leaves a required cell blank is not an exemption.
# The record says it in its own words: a row has to say the pull request number, what changed in
# the gate's definition and why, and who decided it, and a row without that is not an exemption.
# The guard used to read only the first cell, so `| PR #998 | | | |` was reported as an approved
# change. The control below is the same row with the cells filled in, on the same base and the
# same head, so the failing case fails for the blank cells and nothing else.
G reset -q --hard "$base_sha" || exit 1
printf '| PR #998 | | | |\n' >> "$worktree/docs/governance/verdict-gate-changes.md"
G add -- docs/governance/verdict-gate-changes.md || exit 1
G $ident commit -q -m 'selftest: base record with a blank row' || exit 1
blank_base=$(G rev-parse HEAD)
G update-ref "$base_ref" "$blank_base" || exit 1
printf '\n# selftest touch\n' >> "$worktree/ci/gemini-verdict-check.py"
G add -- ci/gemini-verdict-check.py || exit 1
G $ident commit -q -m 'selftest: change under a blank exemption row' || exit 1
blank_head=$(G rev-parse HEAD)
run 998 "$blank_head"
if [ "$got" -eq 1 ] && grep -q 'blank' "$log"; then
  ok 'an exemption row with a blank required cell fails'
else
  bad 'an exemption row with a blank required cell must fail, not report an approved change'
fi

G reset -q --hard "$blank_base" || exit 1
cat > "$worktree/docs/governance/verdict-gate-changes.md" <<'REC'
# Changes to the verdict gate's own definition

| Pull request | What changed | Why | Decided by |
| --- | --- | --- | --- |
| PR #999 | the selftest fixture change | the exemption case reads this row | the selftest fixture decided it |
| PR #998 | the blank-cell fixture change | the control for the case above fills every cell | the selftest fixture decided it |
REC
G add -- docs/governance/verdict-gate-changes.md || exit 1
G $ident commit -q -m 'selftest: the same row with every cell filled in' || exit 1
filled_base=$(G rev-parse HEAD)
G update-ref "$base_ref" "$filled_base" || exit 1
printf '\n# selftest touch\n' >> "$worktree/ci/gemini-verdict-check.py"
G add -- ci/gemini-verdict-check.py || exit 1
G $ident commit -q -m 'selftest: change under a filled exemption row' || exit 1
filled_head=$(G rev-parse HEAD)
run 998 "$filled_head"
if [ "$got" -eq 0 ] && grep -q 'already records PR #998' "$log"; then
  ok 'the same row with every required cell filled in passes'
else
  bad 'a row with every required cell filled in should pass, so the case above fails for the blanks'
fi
G update-ref "$base_ref" "$base_sha" || exit 1

# 3c. A cell can carry an escaped pipe. A parser that splits on every pipe shifts the cells after
# it, so `| PR #997 | handle a \| b | reason | |` reads as four filled cells and passes with the
# `Decided by` cell blank. The fixture is that row; the control is the same row with the last cell
# filled in, so the failing case fails for the blank cell and not for the escape.
G reset -q --hard "$base_sha" || exit 1
cat > "$worktree/docs/governance/verdict-gate-changes.md" <<'REC'
# Changes to the verdict gate's own definition

| Pull request | What changed | Why | Decided by |
| --- | --- | --- | --- |
| PR #999 | the selftest fixture change | the exemption case reads this row | the selftest fixture decided it |
| PR #997 | handle a \| b | the escaped-pipe case reads this row | |
REC
G add -- docs/governance/verdict-gate-changes.md || exit 1
G $ident commit -q -m 'selftest: base record with an escaped-pipe row and a blank cell' || exit 1
escaped_base=$(G rev-parse HEAD)
G update-ref "$base_ref" "$escaped_base" || exit 1
printf '\n# selftest touch\n' >> "$worktree/ci/gemini-verdict-check.py"
G add -- ci/gemini-verdict-check.py || exit 1
G $ident commit -q -m 'selftest: change under an escaped-pipe row with a blank cell' || exit 1
escaped_head=$(G rev-parse HEAD)
run 997 "$escaped_head"
if [ "$got" -eq 1 ] && grep -q 'blank' "$log"; then
  ok 'an escaped pipe does not hide a blank required cell'
else
  bad 'an escaped pipe must not hide a blank required cell'
fi

G reset -q --hard "$escaped_base" || exit 1
cat > "$worktree/docs/governance/verdict-gate-changes.md" <<'REC'
# Changes to the verdict gate's own definition

| Pull request | What changed | Why | Decided by |
| --- | --- | --- | --- |
| PR #999 | the selftest fixture change | the exemption case reads this row | the selftest fixture decided it |
| PR #997 | handle a \| b | the escaped-pipe case reads this row | the selftest fixture decided it |
REC
G add -- docs/governance/verdict-gate-changes.md || exit 1
G $ident commit -q -m 'selftest: the escaped-pipe row with every cell filled in' || exit 1
G update-ref "$base_ref" "$(G rev-parse HEAD)" || exit 1
printf '\n# selftest touch\n' >> "$worktree/ci/gemini-verdict-check.py"
G add -- ci/gemini-verdict-check.py || exit 1
G $ident commit -q -m 'selftest: change under a filled escaped-pipe row' || exit 1
run 997 "$(G rev-parse HEAD)"
if [ "$got" -eq 0 ] && grep -q 'already records PR #997' "$log"; then
  ok 'the escaped-pipe row with every cell filled in passes'
else
  bad 'the escaped-pipe row with every cell filled in should pass, so the case above fails for the blank'
fi
G update-ref "$base_ref" "$base_sha" || exit 1

# 4. The comparison itself fails. This is the defect the test exists for.
mkdir -p "$tmp/bin"
cat > "$tmp/bin/git" <<SH
#!/usr/bin/env bash
for a in "\$@"; do
  if [ "\$a" = "diff" ]; then
    echo 'fatal: simulated diff failure' >&2
    exit 128
  fi
done
exec "$real_git" "\$@"
SH
chmod +x "$tmp/bin/git"
event "$tmp/event.json" 101 verdict-guard-selftest "$recorded_sha"
if (cd "$worktree" && PATH="$tmp/bin:$PATH" GITHUB_EVENT_PATH="$tmp/event.json" bash ci/verdict-gate-guard.sh) > "$log" 2>&1; then
  got=0
else
  got=1
fi
if [ "$got" -eq 1 ] && grep -q 'could not be compared' "$log"; then
  ok 'a failed git diff fails the guard instead of reading as unchanged'
else
  bad 'a failed git diff must fail the guard, not report the definition unchanged'
fi

# 5. A base that does not carry the guard yet: the bootstrap path, which must still pass.
G reset -q --hard "$base_sha" || exit 1
G rm -q ci/verdict-gate-guard.sh || exit 1
G $ident commit -q -m 'selftest: base without the guard' || exit 1
bootstrap_sha=$(G rev-parse HEAD)
G update-ref "$base_ref" "$bootstrap_sha" || exit 1
event "$tmp/event.json" 101 verdict-guard-selftest "$bootstrap_sha"
if (cd "$worktree" && GITHUB_EVENT_PATH="$tmp/event.json" bash "$repo/ci/verdict-gate-guard.sh") > "$log" 2>&1; then
  got=0
else
  got=1
fi
if [ "$got" -eq 0 ] && grep -q 'does not exist' "$log"; then
  ok 'a base without the guard takes the bootstrap path and passes'
else
  bad 'a base without the guard should take the bootstrap path and pass'
fi

if [ "$fail" -eq 0 ]; then
  echo 'verdict-gate-guard selftest: all cases passed'
else
  echo 'verdict-gate-guard selftest: FAILED'
fi
exit "$fail"
