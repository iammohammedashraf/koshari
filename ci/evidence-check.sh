#!/usr/bin/env bash
# Every PDF under a decision-packet evidence folder must ship a same-basename .txt
# extract beside it. The Director's connector returns PDFs only as base64 and cannot
# render or extract them, so a PDF without a .txt is unreadable evidence for him.
set -euo pipefail
root="${1:-docs/decision-packets}"
fail=0
found=0
while IFS= read -r pdf; do
  found=$((found + 1))
  txt="${pdf%.[pP][dD][fF]}.txt"
  if [ ! -s "$txt" ]; then
    echo "MISSING EXTRACT: $pdf has no ${txt#"$root"/}"
    echo "  fix: pdftotext -layout \"$pdf\" \"$txt\""
    fail=1
  fi
done < <(find "$root" -type f -path '*/evidence/*' -iname '*.pdf' | sort)
if [ "$fail" -ne 0 ]; then
  echo "Evidence check FAILED: every evidence PDF needs a same-basename .txt extract."
  exit 1
fi
echo "Evidence check passed: $found evidence PDF(s), each with a .txt extract."
