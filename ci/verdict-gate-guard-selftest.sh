#!/usr/bin/env bash
# Regression test for ci/verdict-gate-guard.sh.
#
# Proves the guard discriminates, and that it fails closed when it cannot tell:
#   - a pull request that does not touch the gate's definition passes
#   - each protected file, changed on its own, fails and is named in the output
#   - a protected file deleted on its own fails the same way, so removing one is not a way
#     around the guard
#   - a change the base already records as an approved gate change passes
#   - a failed `git diff` fails the guard instead of being read as "unchanged"
#   - a base that does not carry the guard yet takes the bootstrap path
#
# The last case is the one that matters most: the guard used to end its comparison with
# `|| true`, so a diff that could not run produced empty output and the guard reported
# the gate's definition unchanged. A guard whose own header says "fail closed" has to be
# tested on the input it cannot read, not only on the inputs it can.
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

# The base the guard compares against. It carries the guard itself, so the guard does not
# take its bootstrap path, and it carries a record with one row the exemption case uses.
mkdir -p "$worktree/docs/governance"
cat > "$worktree/docs/governance/verdict-gate-changes.md" <<'REC'
# Changes to the verdict gate's own definition

| PR | Approved by | Date | What changed |
| --- | --- | --- | --- |
| PR #999 | selftest fixture | 2026-12-07 | a row the exemption case reads |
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

# 2. Each protected file, one at a time.
for f in .github/CODEOWNERS .github/workflows/verdict-gate.yml .github/workflows/verdict-status.yml .github/workflows/ci.yml ci/gemini-verdict-check.py ci/gemini-verdict-selftest.py ci/verdict-gate-guard.sh ci/verdict-gate-guard-selftest.sh ci/verdict-status.py ci/verdict-status-selftest.py; do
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
done

# 2b. The inventory itself is fixed. A silent widening or narrowing changes what the gate
# protects, so it has to fail here and be argued for, not slip through in a diff nobody reads.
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
  ci/verdict-status-selftest.py | sort)
got_inventory=$(sed -n '/^files=(/,/^)/p' "$worktree/ci/verdict-gate-guard.sh" \
  | grep -oE '"[^"]+"' | tr -d '"' | sort)
if [ "$got_inventory" = "$expected_inventory" ]; then
  ok 'the protected inventory is exactly the expected enforcement boundary'
else
  printf '%s\n' 'FAIL: the protected inventory changed' > "$log"
  diff <(printf '%s\n' "$expected_inventory") <(printf '%s\n' "$got_inventory") >> "$log" 2>&1
  bad 'the protected inventory should be exactly the expected enforcement boundary'
fi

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

