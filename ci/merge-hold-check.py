#!/usr/bin/env python3
"""Refuse a merge unless the pull request's exact head has an approval entry.

The failure this exists for: a rule that lived in a conversation did not survive a compaction
of the working context, and four pull requests were merged that should have stopped at the
Owner. The rule is therefore kept in this repository, and this check reads it from the tree it
is checking rather than from anyone's memory.

The rule is one thing. An entry in docs/governance/merge-hold-register.md names a pull request
number and a full 40-character head SHA. A pull request whose current head is not named by an
entry is refused. An entry for an earlier head approves that earlier head only: a push after
approval makes the approval stale, which is what naming the SHA is for.

Two properties matter more than the happy path, because this check stands between a pull
request and main:

  - It fails closed. A missing register, an unreadable one, a malformed argument or an
    unexpected state exits non-zero with an error. There is no path where a fault reads as
    approval.
  - It cannot be talked into approving. There is no wildcard, no short SHA, no "latest", and
    no entry for another pull request counts. Matching is equality on both fields.

The register itself is append-only, and this check enforces that when it is given the base
version: an approval cannot be laundered by rewriting or deleting the entry that was in the
way. The one pull request that does not need an entry is the register update itself, and only
when it changes nothing but the register and only by appending to it. That exemption is
reported in full on every run, so it can never be mistaken for an ordinary pass.
"""

import argparse
import os
import re
import sys

REGISTER = "docs/governance/merge-hold-register.md"
SHA40 = re.compile(r"^[0-9a-fA-F]{40}$")
ROW = re.compile(
    r"^\|\s*([^|]*?)\s*\|\s*([^|]*?)\s*\|\s*([^|]*?)\s*\|\s*([^|]*?)\s*\|\s*([^|]*?)\s*\|\s*(.*?)\s*\|\s*$"
)
PR_CELL = re.compile(r"^[0-9]+$")


class CheckError(Exception):
    """A fault, not a refusal. Both exit non-zero; they are reported differently."""


def lines_of(path):
    with open(path, encoding="utf-8") as handle:
        text = handle.read()
    lines = text.split("\n")
    if lines and lines[-1] == "":
        lines = lines[:-1]
    return lines


def read_entries(path):
    """Every well-formed entry row, in file order. Rows that are not entries are ignored."""
    if not os.path.isfile(path):
        raise CheckError("the register %s does not exist" % path)
    entries = []
    for number, line in enumerate(lines_of(path), start=1):
        match = ROW.match(line)
        if not match:
            continue
        pr, sha, approved_by, approved_at, provenance, what = match.groups()
        if not PR_CELL.match(pr):
            # Header, separator, or prose table: not an entry.
            continue
        entries.append(
            {
                "line": number,
                "raw": line,
                "pr": int(pr),
                "sha": sha.lower(),
                "by": approved_by,
                "at": approved_at,
                "from": provenance,
                "what": what,
            }
        )
    return entries


def malformed(entries):
    """Entry-shaped rows that cannot be an approval.

    A row is malformed when its head is not a full commit id, or when it does not say where the
    approval came from. Both are faults rather than refusals: a typo must not read as approval, and
    "approved by the Owner" with no message id, decision or comment behind it is an assertion
    rather than an entry. The row is reported by line so the person reading it can fix it.
    """
    broken = []
    for entry in entries:
        if not SHA40.match(entry["sha"]):
            broken.append((entry["line"], "its head is not a full 40-character commit id"))
        elif not entry["from"].strip():
            broken.append((entry["line"], "it does not say where the approval came from"))
        elif not entry["by"].strip():
            broken.append((entry["line"], "it does not name who approved"))
    return broken


def append_only_problem(base_path, head_path):
    """None when head is base plus new lines, otherwise a description of the first break."""
    base = lines_of(base_path)
    head = lines_of(head_path)
    if len(head) < len(base):
        return "the register is append-only: it has %d lines and the base has %d, so lines were removed" % (len(head), len(base))
    for index in range(len(base)):
        if base[index] != head[index]:
            return "the register is append-only: line %d was changed" % (index + 1)
    return None


def changed_files(path):
    if not path:
        return None
    if not os.path.isfile(path):
        raise CheckError("the changed-file list %s does not exist" % path)
    return [line.strip() for line in lines_of(path) if line.strip()]


def main(argv):
    parser = argparse.ArgumentParser(description="Refuse a merge without an approval entry naming the exact head.")
    parser.add_argument("--pr", required=True, help="pull request number")
    parser.add_argument("--head", required=True, help="the pull request's current head SHA")
    parser.add_argument("--register", default=REGISTER, help="path to the hold register in this tree")
    parser.add_argument("--base-register", help="the register as it stands on the base branch, for the append-only rule")
    parser.add_argument("--changed-files", help="one changed path per line, for the register-update exemption")
    args = parser.parse_args(argv)

    if not PR_CELL.match(args.pr):
        raise CheckError("--pr must be a pull request number, got %r" % args.pr)
    pr = int(args.pr)
    if not SHA40.match(args.head):
        raise CheckError("--head must be a full 40-character commit id, got %r" % args.head)
    head = args.head.lower()

    entries = read_entries(args.register)
    broken = malformed(entries)
    if broken:
        raise CheckError(
            "the register has %d row(s) that cannot be an approval: %s"
            % (len(broken), "; ".join("line %d, %s" % (line, why) for line, why in broken))
        )

    # The base branch is given the register by the workflow, always, even when it does not hold
    # one. An empty base register is the one state that cannot be approved by an entry: the change
    # that creates the register cannot cite itself, because the row would have to name the commit
    # that contains the row. That state ends the moment the register exists, since the register is
    # append-only and deleting it is refused below, so it cannot be reached twice.
    if args.base_register is not None:
        base_exists = os.path.isfile(args.base_register) and open(args.base_register, encoding="utf-8").read().strip()
        if not base_exists:
            if not os.path.isfile(args.register) or not open(args.register, encoding="utf-8").read().strip():
                raise CheckError("neither the base branch nor this head holds a register, so nothing can be checked")
            print("MERGE HOLD: BOOTSTRAP (the base branch holds no register yet)")
            print("  pull request: %d" % pr)
            print("  head:         %s" % head)
            print("  this change creates %s, and no entry can name the commit that contains it." % args.register)
            print("  Every pull request after this one needs an entry naming its own head, because a")
            print("  register that exists is append-only and cannot be removed to reach this state again.")
            return 0
        problem = append_only_problem(args.base_register, args.register)
        if problem:
            raise CheckError("%s (%s)" % (problem, args.register))

    # An entry approves one pull request at one head, and nothing else.
    for entry in entries:
        if entry["pr"] == pr and entry["sha"] == head:
            # The whole row is printed, not a summary of it. At merge time the approval has to be
            # visible: who it names, when, where it came from and what it approved.
            print("MERGE HOLD: OK")
            print("  pull request: %d" % pr)
            print("  head:         %s" % head)
            print("  entry:        line %d" % entry["line"])
            print("  row:          %s" % entry["raw"].strip())
            print("  approved by:  %s" % entry["by"])
            print("  approved at:  %s" % entry["at"])
            print("  came from:    %s" % entry["from"])
            print("  approved:     %s" % entry["what"])
            return 0

    # The register update itself. Narrow on purpose: nothing but the register, and only appended.
    files = changed_files(args.changed_files)
    # The changed paths are repository-relative, so the register is matched under both its own
    # path and its repository path: a test can point --register at a fixture and still describe
    # the pull request as touching the real file.
    register_paths = {os.path.normpath(args.register), os.path.normpath(REGISTER)}
    if files is not None and files and all(os.path.normpath(path) in register_paths for path in files):
        print("MERGE HOLD: EXEMPT (this pull request is the register update)")
        print("  pull request: %d" % pr)
        print("  head:         %s" % head)
        print("  changed:      %s only" % args.register)
        print("  append-only:  verified against the base branch" if args.base_register else "  append-only:  NOT VERIFIED")
        print("  The entry this adds is the approval act. A pull request that changes anything")
        print("  besides this register is not exempt and needs an entry naming its own head.")
        return 0

    near = [e for e in entries if e["pr"] == pr]
    print("MERGE HOLD: REFUSED", file=sys.stderr)
    print("  pull request: %d" % pr, file=sys.stderr)
    print("  head:         %s" % head, file=sys.stderr)
    print("  register:     %s (read from this head)" % args.register, file=sys.stderr)
    if near:
        print("  entries for this pull request name other heads: %s" % ", ".join(e["sha"] for e in near), file=sys.stderr)
        print("  a push after approval makes the approval stale; the current head needs its own entry", file=sys.stderr)
    else:
        print("  no approval entry names this pull request at any head", file=sys.stderr)
    print("", file=sys.stderr)
    print("  An entry is one row of that register naming the pull request number and the full", file=sys.stderr)
    print("  40-character head SHA, added by a change that only appends to the register. This", file=sys.stderr)
    print("  check is required, so this pull request cannot be merged until such an entry exists.", file=sys.stderr)
    return 1


if __name__ == "__main__":
    try:
        sys.exit(main(sys.argv[1:]))
    except CheckError as error:
        print("MERGE HOLD: ERROR", file=sys.stderr)
        print("  %s" % error, file=sys.stderr)
        print("  nothing is approved by this run; the pull request stays blocked", file=sys.stderr)
        sys.exit(2)
