#!/usr/bin/env bash
# Prints the git ref the change-scoped documentation checks compare against.
#
#   ci/resolve-docs-base.sh <event-name> <base-ref> <before-sha>
#
# A pull request compares against its base branch. A push to main compares against the commit that
# was there before the push, so the run validates the changes it actually carried instead of
# comparing main with itself. When the event's own base is not a commit in this checkout (a new
# branch, a force push, a missing object) the pushed commit's first parent is used, which still
# compares real changes. When nothing can be resolved the script fails: a base that cannot be
# determined stops the job rather than quietly turning the checks off.
set -euo pipefail

event=${1:-}
base_ref=${2:-}
before=${3:-}

candidates=()
if [ "$event" = "pull_request" ] && [ -n "$base_ref" ]; then
  candidates+=("origin/$base_ref")
fi
if [ "$event" = "push" ] && [ -n "$before" ]; then
  candidates+=("$before")
fi
candidates+=("HEAD^1")

for c in "${candidates[@]}"; do
  if git rev-parse --verify --quiet "$c^{commit}" >/dev/null; then
    printf '%s\n' "$c"
    exit 0
  fi
done

echo "no usable comparison base for event '$event' (base_ref '$base_ref', before '$before')" >&2
exit 1
