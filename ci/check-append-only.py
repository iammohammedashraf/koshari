#!/usr/bin/env python3
"""Append-only check for the governance files.

The rule is one thing: the head file begins with exactly the lines the base file had, and everything
after them is new. So this compares the head file's first N lines against the base file, where N is
the base file's line count. A deletion, a change and a reorder each break that comparison, and none of
it depends on how git chooses to render a removed line.

The previous enforcement grepped a diff for '^-[^-]'. Git prefixes a removed line with '-', and every
bullet in these files already starts with '- ', so a removed bullet rendered as '-- ...' and the
pattern skipped exactly the lines the files are made of.

decisions.md carries three written exceptions, and only that file does:
  - a decision's status may flip from active to superseded by a named entry;
  - a relayed entry may be renumbered to resolve a numbering conflict;
  - the one sentence in the log's preamble that stated the numbering rule may be replaced by the
    sentence that states the rule as it stands from 8 December 2026, when the Owner moved allocation
    from the Director to Instinct. That exception is named for that sentence alone and is bound to
    the line it sits on: a copy of the sentence appended anywhere else does not qualify, and it
    will not be reused.
docs/operational-decisions.md is strictly append-only by ruling (O-006), so it gets none of them.
"""
import re
import sys

STATUS_ACTIVE = "- Status: active"

# The log's preamble stated, until 8 December 2026, that decision numbers belong to the Director's
# written entries. The Owner moved allocation to Instinct that day, so the sentence had to change
# while the file around it stayed append-only.
#
# This exception is named for exactly that sentence, on exactly that line, and nothing else: it
# permits these two strings, character for character, to replace one another at the position the
# sentence already occupies in the base file. Any other edit to that line, every edit to any other
# line of the preamble, and a copy of the sentence appended anywhere else all still fail. It is not
# a licence to edit the preamble as a class and not a licence to edit rule statements generally.
#
# It will not be reused. A later change to the preamble needs its own named exception, argued for on
# its own terms, which is the point of naming exceptions one at a time.
PREAMBLE_NUMBERING_BEFORE = (
    "Numbers belong to the Director's written entries: an entry he writes in `docs/inbox/director.md` "
    "takes its number when he writes it, and an entry relayed by Main is numbered around his, never "
    "over his. A relayed entry that already carries a number his written entry claims is renumbered "
    "to the next free one, and his entries are never renumbered or moved to make room."
)
PREAMBLE_NUMBERING_AFTER = (
    "Decision numbers are allocated by Instinct, and every allocation is reported to the Director. "
    "The numbers the Director allocated before 8 December 2026 stand as he allocated them, and no "
    "entry's number is moved to make room for another. A relayed entry that already carries a number "
    "a written entry claims is still renumbered to the next free one."
)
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


def preamble_numbering_index(base):
    """The line the named preamble exception is bound to, or None if that is not unambiguous.

    The exception is for one sentence in the log's preamble and nothing else, so it is bound to the
    position that sentence occupies, not to the sentence wherever it turns up. Otherwise anyone
    could append a copy of the sentence, replace the copy under the exception, and have changed a
    line that was never the preamble. If the sentence is not in the preamble exactly once, the
    exception cannot fire at all and the change fails.
    """
    first_entry = len(base)
    for i, line in enumerate(base):
        if ENTRY_HEADING.match(line):
            first_entry = i
            break
    hits = [i for i, line in enumerate(base[:first_entry]) if line == PREAMBLE_NUMBERING_BEFORE]
    return hits[0] if len(hits) == 1 else None


def permitted(base_line, head_line, index, numbering_index):
    if base_line == STATUS_ACTIVE and STATUS_SUPERSEDED.match(head_line):
        return "status flip on a superseded decision"
    if ENTRY_HEADING.match(base_line) and ENTRY_HEADING.match(head_line):
        return "renumbering a relayed entry"
    if index == numbering_index and base_line == PREAMBLE_NUMBERING_BEFORE and head_line == PREAMBLE_NUMBERING_AFTER:
        return "the numbering rule in the log's preamble, on its own line"
    return None


def main():
    base_path, head_path, name, allow_exceptions = sys.argv[1:5]
    allow = allow_exceptions == "1"
    base = lines_of(base_path)
    head = lines_of(head_path)
    problems = []

    numbering_index = preamble_numbering_index(base) if allow else None

    if len(head) < len(base):
        problems.append(
            "%s is append-only: it has %d lines and the base has %d, so lines were removed"
            % (name, len(head), len(base))
        )

    for index in range(min(len(base), len(head))):
        if base[index] == head[index]:
            continue
        if allow and permitted(base[index], head[index], index, numbering_index):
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
