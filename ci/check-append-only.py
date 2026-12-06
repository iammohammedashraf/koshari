#!/usr/bin/env python3
"""Append-only check for the governance files.

The rule is one thing: the head file begins with exactly the lines the base file had, and everything
after them is new. So this compares the head file's first N lines against the base file, where N is
the base file's line count. A deletion, a change and a reorder each break that comparison, and none of
it depends on how git chooses to render a removed line.

The previous enforcement grepped a diff for '^-[^-]'. Git prefixes a removed line with '-', and every
bullet in these files already starts with '- ', so a removed bullet rendered as '-- ...' and the
pattern skipped exactly the lines the files are made of.

decisions.md carries two written exceptions, and only that file does:
  - a decision's status may flip from active to superseded by a named entry;
  - a relayed entry may be renumbered to resolve a numbering conflict.
docs/operational-decisions.md is strictly append-only by ruling (O-006), so it gets neither.
"""
import re
import sys

STATUS_ACTIVE = "- Status: active"
STATUS_SUPERSEDED = re.compile(r"^- Status: superseded by D-[0-9]+")
ENTRY_HEADING = re.compile(r"^## D-[0-9]+$")


def lines_of(path):
    with open(path, encoding="utf-8") as handle:
        text = handle.read()
    lines = text.split("\n")
    # A trailing newline produces a final empty element. Drop it on both sides so the counts compare.
    if lines and lines[-1] == "":
        lines = lines[:-1]
    return lines


def permitted(base_line, head_line):
    if base_line == STATUS_ACTIVE and STATUS_SUPERSEDED.match(head_line):
        return "status flip on a superseded decision"
    if ENTRY_HEADING.match(base_line) and ENTRY_HEADING.match(head_line):
        return "renumbering a relayed entry"
    return None


def main():
    base_path, head_path, name, allow_exceptions = sys.argv[1:5]
    allow = allow_exceptions == "1"
    base = lines_of(base_path)
    head = lines_of(head_path)
    problems = []

    if len(head) < len(base):
        problems.append(
            "%s is append-only: it has %d lines and the base has %d, so lines were removed"
            % (name, len(head), len(base))
        )

    for index in range(min(len(base), len(head))):
        if base[index] == head[index]:
            continue
        if allow and permitted(base[index], head[index]):
            continue
        problems.append(
            "%s is append-only: line %d no longer matches the base" % (name, index + 1)
        )
        problems.append("  base: %s" % base[index])
        problems.append("  head: %s" % head[index])

    for problem in problems:
        print(problem)
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
