#!/usr/bin/env bash
# Report drift between the canonical project description and the live GitHub About.
#
# Read-only. Uses only the workflow's own GITHUB_TOKEN, which carries metadata read by
# default. It never writes to GitHub: updating the description needs repository
# Administration write, which this project does not grant to CI.
#
# Run warn-only (continue-on-error in the workflow) so a network failure never blocks a PR.
# For a reproducible local test, set ABOUT_JSON_FILE to a saved API response.
set -eu

repo="${GITHUB_REPOSITORY:-iammohammedashraf/koshari}"
identity="docs/project-identity.md"
[ -f "$identity" ] || { echo "FAIL: $identity is missing"; exit 1; }

canonical=$(sed -n 's/^description: //p' "$identity")
[ -n "$canonical" ] || { echo "FAIL: no 'description:' line in $identity"; exit 1; }

if [ -n "${ABOUT_JSON_FILE:-}" ]; then
  json=$(cat "$ABOUT_JSON_FILE")
elif [ -n "${GITHUB_TOKEN:-}" ]; then
  json=$(curl -fsSL -H "Authorization: Bearer $GITHUB_TOKEN" \
    -H "Accept: application/vnd.github+json" \
    "https://api.github.com/repos/$repo") || { echo "note: could not read repository metadata"; exit 0; }
else
  echo "note: no GITHUB_TOKEN, so the live check is skipped"
  exit 0
fi

if command -v jq >/dev/null 2>&1; then
  live_desc=$(printf '%s' "$json" | jq -r '.description // ""')
  live_topics=$(printf '%s' "$json" | jq -r '(.topics // []) | join(" ")')
else
  live_desc=$(printf '%s' "$json" | sed -n 's/.*"description": *"\([^"]*\)".*/\1/p' | head -1)
  live_topics=$(printf '%s' "$json" | tr -d '\n' | sed -n 's/.*"topics": *\[\([^]]*\)\].*/\1/p' | tr -d '"' | tr ',' ' ')
fi

drift=0
if [ "$live_desc" != "$canonical" ]; then
  echo "DRIFT: About description"
  echo "  canonical: $canonical"
  echo "  live     : $live_desc"
  drift=1
fi

while IFS= read -r topic; do
  [ -z "$topic" ] && continue
  case " $live_topics " in
    *" $topic "*) ;;
    *) echo "DRIFT: recommended topic not set: $topic"; drift=1 ;;
  esac
done < <(sed -n '/^topics:/,/^[a-z][a-z]*:/{s/^  - //p}' "$identity")

if [ "$drift" -eq 0 ]; then
  echo "About matches the canonical description"
else
  echo "note: updating the description needs Administration write; this check only reports"
fi
exit "$drift"
