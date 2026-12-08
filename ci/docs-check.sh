#!/usr/bin/env bash
# Deterministic documentation checks. No network, no new dependency, no write to the tree.
#
# Run in CI as its own job and locally as: bash ci/docs-check.sh
# DOCS_BASE=<git ref> enables the two checks that need a merge base (missing docs update for a
# relevant change, and append-only governance). CI sets DOCS_REQUIRE_BASE=1, which makes a missing
# or unusable base fail instead of skipping: a run that cannot compare its own changes proves
# nothing about them. A local run leaves it unset and says so.
set -eu

root="$(cd "$(dirname "$0")/.." && pwd)"
cd "$root"
fail=0
note() { printf '%s\n' "$*"; }
bad() { printf 'FAIL: %s\n' "$*"; fail=1; }

# 1. Generated documentation is not stale -------------------------------------
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
bash ci/gen-docs.sh "$tmp" >/dev/null
if [ ! -d docs/generated ]; then
  bad "docs/generated is missing; run ci/gen-docs.sh and commit the output"
else
  for f in "$tmp"/*.md; do
    b=$(basename "$f")
    if [ ! -f "docs/generated/$b" ]; then
      bad "docs/generated/$b is missing"
    elif ! diff -q "$f" "docs/generated/$b" >/dev/null; then
      bad "docs/generated/$b is stale; run ci/gen-docs.sh"
      diff -u "docs/generated/$b" "$f" | sed -n '1,40p'
    fi
  done
fi

# 2. Internal links resolve ----------------------------------------------------
missing_links=$(git ls-files '*.md' | while IFS= read -r f; do
  d=$(dirname "$f")
  grep -oE '\]\([^)]+\)' "$f" 2>/dev/null | sed 's/^](//; s/)$//' | while IFS= read -r link; do
    case "$link" in
      http*|mailto:*|'#'*) continue ;;
    esac
    target=${link%%#*}
    [ -z "$target" ] && continue
    if [ ! -e "$d/$target" ] && [ ! -e "$target" ]; then
      printf '%s -> %s\n' "$f" "$link"
    fi
  done
done || true)
if [ -n "$missing_links" ]; then
  bad "broken internal links:"
  printf '%s\n' "$missing_links"
fi

# 3. README states the current version -----------------------------------------
version=$(sed -n 's/.*Version name | `\([^`]*\)`.*/\1/p' docs/generated/project-facts.md)
if [ -f README.md ] && [ -n "$version" ]; then
  grep -qF "$version" README.md || bad "README.md does not state the current version ($version)"
fi

# 4. Every module is described in the README -----------------------------------
if [ -f README.md ]; then
  for m in $(sed -n 's/^include(":\([^"]*\)").*/\1/p' settings.gradle.kts); do
    grep -qF "\`$m\`" README.md || bad "README.md does not mention module \`$m\`"
  done
fi

# 5. A relevant source change comes with its documentation ---------------------
base_usable=0
if [ -n "${DOCS_BASE:-}" ] && git rev-parse --verify --quiet "$DOCS_BASE^{commit}" >/dev/null; then
  base_usable=1
fi
if [ "$base_usable" -eq 0 ]; then
  if [ "${DOCS_REQUIRE_BASE:-0}" = "1" ]; then
    bad "DOCS_BASE is unset or is not a commit in this checkout, so the change-scoped checks cannot run"
  else
    note "note: no usable DOCS_BASE, so the two change-scoped checks are skipped (local run)"
  fi
fi
if [ "$base_usable" -eq 1 ]; then
  changed=$(git diff --name-only "$DOCS_BASE" HEAD)
  touches_build=$(printf '%s\n' "$changed" | grep -E '^(settings\.gradle\.kts|build\.gradle\.kts|[^/]+/build\.gradle\.kts)$' || true)
  touches_schema=$(printf '%s\n' "$changed" | grep -E '^data/schemas/' || true)
  touches_ci=$(printf '%s\n' "$changed" | grep -E '^(\.github/workflows/|ci/)' || true)
  docs_changed=$(printf '%s\n' "$changed" | grep -E '^(docs/generated/|README\.md)' || true)
  if { [ -n "$touches_build" ] || [ -n "$touches_schema" ]; } && [ -z "$docs_changed" ]; then
    bad "build configuration or schema changed without a matching documentation update"
    printf '%s\n' "$touches_build" "$touches_schema" | sed '/^$/d'
  fi
  if [ -n "$touches_ci" ] && [ -z "$docs_changed" ]; then
    bad "ci/ changed without a matching update to docs/generated/build-commands.md or README.md"
  fi

  # 6. Governance files are append-only ---------------------------------------
  # The comparison lives in ci/check-append-only.py: the head file's first N lines must match the base
  # file, where N is the base file's line count. A deletion, a change and a reorder each break it, and
  # none of them depends on how git renders a removed line. decisions.md carries three written
  # exceptions (a status flip on a superseded decision, renumbering a relayed entry, and replacing
  # the one sentence in its preamble that stated the numbering rule, on that sentence's own line);
  # no other file does, and O-006 makes the operational log strictly append-only.
  for g in decisions.md docs/inbox/director.md docs/operational-decisions.md; do
    if ! git cat-file -e "$DOCS_BASE:$g" 2>/dev/null; then
      # The file did not exist at the base, so this change creates it and there is nothing to keep.
      continue
    fi
    if [ ! -f "$g" ]; then
      bad "$g is append-only: the base has it and this change deletes it"
      continue
    fi
    git show "$DOCS_BASE:$g" > "$tmp/append.base"
    exceptions=0
    if [ "$g" = "decisions.md" ]; then exceptions=1; fi
    if ! out=$(python3 ci/check-append-only.py "$tmp/append.base" "$g" "$g" "$exceptions"); then
      bad "$out"
    fi
  done
fi

# 7. Every documented claim points at code and a test --------------------------
if [ -f docs/claims.md ]; then
  # A claim row is any table row whose first cell is an identifier. The pattern is not limited to
  # F- ids, because the register also cites ruling ids such as D-026. A register with no rows fails
  # instead of passing silently, and the loop reads from a file rather than a pipe so it is not a
  # subshell.
  grep -E '^\| *[A-Za-z]+-[0-9]{3}' docs/claims.md > "$tmp/claims.rows" || true
  rows=$(wc -l < "$tmp/claims.rows" | tr -d ' ')
  if [ "$rows" -eq 0 ]; then
    bad "docs/claims.md has no claim rows; the register cannot be empty"
  fi
  while IFS='|' read -r _ fid _ _status impl test _; do
    fid=$(printf '%s' "$fid" | tr -d ' `')
    impl=$(printf '%s' "$impl" | tr -d ' `')
    test=$(printf '%s' "$test" | tr -d ' `')
    [ -z "$impl" ] && { echo "FAIL: claim $fid has no implementation path"; continue; }
    case "$impl" in *"*"*) ;; *) [ -e "$impl" ] || echo "FAIL: claim $fid names a path that does not exist: $impl" ;; esac
    [ -z "$test" ] && echo "FAIL: claim $fid has no test path"
    case "$test" in *"*"*) ;; *) [ -e "$test" ] || echo "FAIL: claim $fid names a test that does not exist: $test" ;; esac
  done < "$tmp/claims.rows" | tee "$tmp/claims.out"
  if [ -s "$tmp/claims.out" ]; then fail=1; fi
fi

# 8. Every dependency has a notice entry ---------------------------------------
if [ -f THIRD_PARTY_NOTICES.md ]; then
  while IFS= read -r coord; do
    base=$(printf '%s' "$coord" | sed 's/ (version from the Kotlin plugin)//')
    grep -qF "$base" THIRD_PARTY_NOTICES.md || bad "dependency without a notice entry: $base"
  done < <(grep -E '^\| `[^`]+` \| `[^`]+` \|' docs/generated/dependencies.md | sed 's/^| [^|]* | `\([^`]*\)` |$/\1/')
else
  note "note: THIRD_PARTY_NOTICES.md is absent, so the dependency-notice check is skipped"
fi

# 9. The licence file is the official text ------------------------------------
# Delegated to ci/license-check.sh so there is exactly one implementation of this rule.
if [ -f LICENSE ]; then
  bash ci/license-check.sh >/dev/null || bad "ci/license-check.sh failed; the licence text is not the pinned official text"
fi

# 10. Every numbered document that something cites exists ----------------------
# The Phase 0 documents are cited by path in prose, in CI script headers and in source comments, not
# only as markdown links, so check #2 does not see them. A citation to a file that is not in the tree
# is how main came to cite docs/03-architecture.md nineteen times while not carrying it.
cited=$(git grep -hoE 'docs/0[0-9]-[a-z0-9-]+\.md' -- README.md docs ci '*.kt' '*.kts' 2>/dev/null | sort -u || true)
if [ -z "$cited" ]; then
  note "note: no numbered document is cited anywhere, so check 10 has nothing to verify"
else
  while IFS= read -r doc; do
    [ -f "$doc" ] || bad "a file cites $doc, which is not in the tree"
  done <<EOF
$cited
EOF
fi

[ "$fail" -eq 0 ] && note "docs checks passed"
exit "$fail"
