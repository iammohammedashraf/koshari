#!/usr/bin/env python3
"""Self-test for ci/merge-hold-check.py.

Every case here is one of the ways this check could wrongly approve something, or wrongly read a
fault as approval. The check stands between a pull request and main, so the refusals matter more
than the pass, and each refusal is asserted on its exit code and on the words it prints.

Run: python3 ci/merge-hold-selftest.py
"""

import os
import subprocess
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
CHECK = os.path.join(HERE, "merge-hold-check.py")
REGISTER = "docs/governance/merge-hold-register.md"

HEAD = "0123456789abcdef0123456789abcdef01234567"
OTHER_HEAD = "89abcdef0123456789abcdef0123456789abcdef"

HEADER = """# Merge hold register

| Pull request | Head | Approved by | Approved at (UTC) | Where the approval came from | What was approved |
| --- | --- | --- | --- | --- | --- |
"""

failures = []


def case(name, register_text, args, expect_code, expect_in="", expect_not_in=""):
    with tempfile.TemporaryDirectory() as tmp:
        path = os.path.join(tmp, "register.md")
        with open(path, "w", encoding="utf-8") as handle:
            handle.write(register_text)
        base = os.path.join(tmp, "base.md")
        with open(base, "w", encoding="utf-8") as handle:
            handle.write("" if args.pop("empty_base", False) else HEADER)
        files = os.path.join(tmp, "changed.txt")
        with open(files, "w", encoding="utf-8") as handle:
            handle.write("".join(line + "\n" for line in args.pop("changed", [])))

        command = [sys.executable, CHECK, "--register", path, "--base-register", base, "--changed-files", files]
        command += args.pop("flags")
        result = subprocess.run(command, capture_output=True, text=True)
        output = result.stdout + result.stderr

        problems = []
        if result.returncode != expect_code:
            problems.append("exit %d, expected %d" % (result.returncode, expect_code))
        if expect_in and expect_in not in output:
            problems.append("output does not contain %r" % expect_in)
        if expect_not_in and expect_not_in in output:
            problems.append("output contains %r" % expect_not_in)
        if problems:
            failures.append("%s: %s\n--- output ---\n%s" % (name, "; ".join(problems), output))
        else:
            print("PASS: %s" % name)


def flags(pr="189", head=HEAD):
    return ["--pr", pr, "--head", head]


def row(
    pr,
    sha,
    who="the Owner, relayed by Main",
    when="2026-12-07T10:00:00Z",
    source="Main message, Telegram 6291xxxxxx",
    what="leave the four merges in place",
):
    return "| %s | %s | %s | %s | %s | %s |\n" % (pr, sha, who, when, source, what)


# The ordinary refusal: no entry at all.
case(
    "no entry refuses, and names the pull request and the head",
    HEADER,
    {"flags": flags(), "changed": ["app/src/main/java/Foo.kt"]},
    1,
    expect_in="MERGE HOLD: REFUSED",
)
case(
    "the refusal names the exact head",
    HEADER,
    {"flags": flags(), "changed": ["app/Foo.kt"]},
    1,
    expect_in=HEAD,
)

# The pass: an entry naming this pull request and this head.
case(
    "an entry naming the pull request and the head passes",
    HEADER + row(189, HEAD),
    {"flags": flags(), "changed": ["app/Foo.kt"]},
    0,
    expect_in="MERGE HOLD: OK",
)

# Staleness: an entry for an earlier head approves that head only.
case(
    "an entry for another head of the same pull request refuses",
    HEADER + row(189, OTHER_HEAD),
    {"flags": flags(), "changed": ["app/Foo.kt"]},
    1,
    expect_in="other heads",
)

# Scope: an entry approves one pull request, not a head in general.
case(
    "an entry for another pull request at this head refuses",
    HEADER + row(190, HEAD),
    {"flags": flags(), "changed": ["app/Foo.kt"]},
    1,
    expect_in="no approval entry names this pull request",
)

# Provenance is part of an entry, not decoration.
case(
    "an entry with no provenance is a fault",
    HEADER + row(189, HEAD, source=""),
    {"flags": flags(), "changed": ["app/Foo.kt"]},
    2,
    expect_in="it does not say where the approval came from",
)
case(
    "an entry with no approver is a fault",
    HEADER + row(189, HEAD, who=""),
    {"flags": flags(), "changed": ["app/Foo.kt"]},
    2,
    expect_in="it does not name who approved",
)
case(
    "the pass prints the whole row, including where the approval came from",
    HEADER + row(189, HEAD, source="Main message, Telegram 6291xxxxxx"),
    {"flags": flags(), "changed": ["app/Foo.kt"]},
    0,
    expect_in="came from:    Main message, Telegram 6291xxxxxx",
)

# A typo must not read as approval.
case(
    "an entry whose head is abbreviated is a fault, not an approval",
    HEADER + row(189, HEAD[:12]),
    {"flags": flags(), "changed": ["app/Foo.kt"]},
    2,
    expect_in="MERGE HOLD: ERROR",
)

# A missing register is a fault, never a pass.
case(
    "a register with no entries refuses rather than approving",
    HEADER,
    {"flags": flags(), "changed": ["app/Foo.kt"]},
    1,
    expect_in="MERGE HOLD: REFUSED",
)

# Arguments are validated before anything is read.
case(
    "a short --head is a fault",
    HEADER + row(189, HEAD),
    {"flags": flags(head=HEAD[:12]), "changed": ["app/Foo.kt"]},
    2,
    expect_in="full 40-character commit id",
)
case(
    "a non-numeric --pr is a fault",
    HEADER + row(189, HEAD),
    {"flags": flags(pr="189x"), "changed": ["app/Foo.kt"]},
    2,
    expect_in="pull request number",
)

# The register update itself, and only when it changes nothing else.
case(
    "a register-only pull request is exempt, and says so",
    HEADER + row(190, OTHER_HEAD),
    {"flags": flags(), "changed": [REGISTER]},
    0,
    expect_in="MERGE HOLD: EXEMPT",
)
case(
    "a register-only exemption reports that append-only was verified",
    HEADER,
    {"flags": flags(), "changed": [REGISTER]},
    0,
    expect_in="append-only:  verified",
)
case(
    "a pull request that changes the register and anything else is not exempt",
    HEADER,
    {"flags": flags(), "changed": [REGISTER, "ci/merge-hold-check.py"]},
    1,
    expect_in="MERGE HOLD: REFUSED",
)
case(
    "no changed-file list means no exemption",
    HEADER,
    {"flags": flags(), "changed": []},
    1,
    expect_in="MERGE HOLD: REFUSED",
)

# Bootstrap: the change that creates the register cannot cite itself, and says so.
case(
    "a head that creates the register on a base that has none is reported as bootstrap",
    HEADER,
    {"flags": flags(), "changed": [REGISTER, "ci/merge-hold-check.py"], "empty_base": True},
    0,
    expect_in="MERGE HOLD: BOOTSTRAP",
)
case(
    "no register on either side is a fault",
    "",
    {"flags": flags(), "changed": [REGISTER], "empty_base": True},
    2,
    expect_in="MERGE HOLD: ERROR",
)

# Append-only: an approval cannot be laundered by rewriting or removing what stood in the way.
with tempfile.TemporaryDirectory() as tmp:
    base = os.path.join(tmp, "base.md")
    head = os.path.join(tmp, "head.md")
    with open(base, "w", encoding="utf-8") as handle:
        handle.write(HEADER + row(189, OTHER_HEAD))
    with open(head, "w", encoding="utf-8") as handle:
        handle.write(HEADER)
    result = subprocess.run(
        [sys.executable, CHECK, "--register", head, "--base-register", base, "--pr", "189", "--head", HEAD],
        capture_output=True,
        text=True,
    )
    output = result.stdout + result.stderr
    if result.returncode == 2 and "append-only" in output:
        print("PASS: deleting a register line is a fault")
    else:
        failures.append("deleting a register line: exit %d\n--- output ---\n%s" % (result.returncode, output))

# The real register in this tree must be readable by the check, whatever it holds.
result = subprocess.run(
    [sys.executable, CHECK, "--pr", "1", "--head", HEAD, "--register", os.path.join(os.path.dirname(HERE), REGISTER)],
    capture_output=True,
    text=True,
)
if result.returncode == 1:
    print("PASS: the repository's own register is readable and refuses an unapproved head")
else:
    failures.append("repository register: exit %d\n--- output ---\n%s" % (result.returncode, result.stdout + result.stderr))

if failures:
    print("")
    for failure in failures:
        print("FAIL: %s" % failure)
    sys.exit(1)
print("")
print("all merge-hold cases passed")
