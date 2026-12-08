#!/usr/bin/env python3
"""Prove the review pack renders one way and refuses anything it cannot render whole.

The pack identity is what a verdict quotes, so the tests are written around two
properties: the same pull request must always produce the same hash, and a pack
that would be built from incomplete data must never be produced at all.

Everything runs offline against a fake API.
"""

import importlib.util
import json
import os
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
FAILED = []
TOTAL = [0]

BASE = "1" * 40
HEAD = "2" * 40
MERGE_BASE = "3" * 40
REPO = "iammohammedashraf/koshari"

DIFF = (
    "diff --git a/ci/verdict-status.py b/ci/verdict-status.py\n"
    "--- a/ci/verdict-status.py\n"
    "+++ b/ci/verdict-status.py\n"
    "@@ -1,3 +1,4 @@\n"
    " import sys\n"
    "+import json\n"
    " \n"
    " print('hi')\n"
)

FILES = [
    {"filename": "ci/verdict-status.py", "status": "modified", "additions": 1, "deletions": 0},
    {"filename": "README.md", "status": "modified", "additions": 2, "deletions": 2},
]


def check(name, cond, detail=""):
    TOTAL[0] += 1
    if cond:
        print("ok   " + name)
    else:
        FAILED.append(name)
        print("FAIL " + name + (" -- " + detail if detail else ""))


def load(module_name, relpath):
    spec = importlib.util.spec_from_file_location(module_name, os.path.join(ROOT, relpath))
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


pack = load("review_pack", "ci/review-pack.py")


def fake(pr=None, cmp=None, diff=DIFF, fail=None):
    """A fake API with the two reads build() makes."""
    pr_obj = {
        "number": 208,
        "base": {"ref": "main", "sha": BASE},
        "head": {"ref": "issue-208", "sha": HEAD},
    }
    if pr:
        pr_obj.update(pr)
    cmp_obj = {
        "merge_base_commit": {"sha": MERGE_BASE},
        "base_commit": {"sha": BASE},
        "head_commit": {"sha": HEAD},
        "files": [dict(f) for f in FILES],
    }
    if cmp:
        cmp_obj.update(cmp)

    def get(path):
        if fail:
            raise pack.PackError(fail)
        if "/pulls/" in path:
            return pr_obj
        return cmp_obj

    def get_raw(path, accept):
        if fail:
            raise pack.PackError(fail)
        return diff

    return get, get_raw


def build(**kwargs):
    get, get_raw = fake(**kwargs)
    return pack.build(REPO, 208, get=get, get_raw=get_raw)


# --------------------------------------------------------------------------- #
# 1. One pull request, one identity
# --------------------------------------------------------------------------- #
first = build()
second = build()
check("same pull request renders the same hash", first["sha256"] == second["sha256"])
check("the pack carries the complete diff", DIFF.strip() in first["pack"])
check("the pack names the pull request", "pr: 208" in first["pack"])
check("the pack names base, head and merge base",
      BASE in first["pack"] and HEAD in first["pack"] and MERGE_BASE in first["pack"])
check("the manifest reports the same hash as the pack",
      pack.manifest(first)["sha256"] == first["sha256"])
check("the hash is a 64-character sha256", len(first["sha256"]) == 64
      and all(c in "0123456789abcdef" for c in first["sha256"]))

reordered = build(cmp={"files": [dict(f) for f in reversed(FILES)]})
check("the file list order in the API response does not change the hash",
      reordered["sha256"] == first["sha256"], "file rows are not sorted")

crlf = build(diff=DIFF.replace("\n", "\r\n"))
check("CRLF in the diff does not change the hash", crlf["sha256"] == first["sha256"])

no_final_newline = build(diff=DIFF.rstrip("\n"))
check("a diff without its final newline does not change the hash",
      no_final_newline["sha256"] == first["sha256"])


# --------------------------------------------------------------------------- #
# 2. Anything that changes the reviewed content changes the hash
# --------------------------------------------------------------------------- #
def differs(label, **kwargs):
    try:
        got = build(**kwargs)
    except pack.PackError as e:
        check(label, False, "unexpected refusal: %s" % e)
        return
    check(label, got["sha256"] != first["sha256"], "hash unchanged")


differs("one changed diff line changes the hash",
        diff=DIFF.replace("+import json", "+import json5"))
differs("a changed head changes the hash",
        pr={"head": {"ref": "issue-208", "sha": "4" * 40}},
        cmp={"head_commit": {"sha": "4" * 40}})
differs("a moved base changes the hash",
        pr={"base": {"ref": "main", "sha": "5" * 40}},
        cmp={"base_commit": {"sha": "5" * 40}})
differs("a different merge base changes the hash",
        cmp={"merge_base_commit": {"sha": "6" * 40}})
differs("a changed file count changes the hash",
        cmp={"files": [FILES[0]]})


# --------------------------------------------------------------------------- #
# 3. A pack that would be incomplete is never produced
# --------------------------------------------------------------------------- #
def refuses(label, **kwargs):
    try:
        got = build(**kwargs)
    except pack.PackError:
        check(label, True)
        return
    check(label, False, "rendered a pack with hash %s" % got["sha256"])


def files_at(limit):
    return [{"filename": "f%03d.txt" % i, "status": "added", "additions": 1, "deletions": 0}
            for i in range(limit)]


refuses("a file list at the 300-file limit is refused, not hashed truncated",
        cmp={"files": files_at(300), "base_commit": {"sha": BASE}, "head_commit": {"sha": HEAD}})
ok_299 = build(cmp={"files": files_at(299), "base_commit": {"sha": BASE},
                    "head_commit": {"sha": HEAD}})
check("just under the limit still renders", len(ok_299["sha256"]) == 64)

refuses("changed files with an empty diff are refused",
        cmp={"files": [FILES[0]], "base_commit": {"sha": BASE},
             "head_commit": {"sha": HEAD}}, diff="")
refuses("a missing merge base is refused", cmp={"merge_base_commit": None})
refuses("a comparison whose base is not the pull request base is refused",
        cmp={"base_commit": {"sha": "9" * 40}})
refuses("a comparison whose head is not the pull request head is refused",
        cmp={"head_commit": {"sha": "9" * 40}})
refuses("a file entry without counts is refused",
        cmp={"files": [{"filename": "a.txt", "status": "modified"}],
             "base_commit": {"sha": BASE}, "head_commit": {"sha": HEAD}})
refuses("an unreadable API is refused", fail="GET /repos/x/y/pulls/208 failed: 502")

for label, bad in (("a short base sha", {"base": {"ref": "main", "sha": "abc"}}),
                   ("a short head sha", {"head": {"ref": "b", "sha": "abc"}}),
                   ("a pull request with no base", {"base": {}}),
                   ("a pull request with no base ref", {"base": {"sha": BASE}})):
    refuses(label, pr=bad)

try:
    pack.render(208, REPO, "main", BASE, HEAD, "short", FILES, DIFF)
    check("a short merge base is refused at render time", False, "rendered anyway")
except pack.PackError:
    check("a short merge base is refused at render time", True)


# --------------------------------------------------------------------------- #
# 4. Nothing environmental leaks into the identity
# --------------------------------------------------------------------------- #
os.environ["SOMETHING_UNSTABLE"] = "value-one"
one = build()
os.environ["SOMETHING_UNSTABLE"] = "value-two"
two = build()
check("environment values are not part of the pack", one["sha256"] == two["sha256"])
check("the pack carries no token", "not-a-real-token" not in one["pack"])
check("the pack carries no clock reading", "20" not in one["pack"].split("--- complete diff ---")[0]
      .replace("208", "").replace("202", ""))


# --------------------------------------------------------------------------- #
# 5. The command line fails closed
# --------------------------------------------------------------------------- #
import argparse  # noqa: E402


class _Args:
    def __init__(self, **kw):
        self.__dict__.update(kw)


real_parse = argparse.ArgumentParser.parse_args
real_build = pack.build
try:
    argparse.ArgumentParser.parse_args = lambda self, argv=None: _Args(
        number=208, repo=REPO, show=False, out=None)
    pack.build = lambda repo, number: (_ for _ in ()).throw(pack.PackError("boom"))
    rc = pack.main([])
    check("the command exits non-zero when no pack can be rendered", rc == 1, "exit %r" % rc)
    pack.build = lambda repo, number: first
    rc = pack.main([])
    check("the command exits zero when a pack is rendered", rc == 0, "exit %r" % rc)
finally:
    argparse.ArgumentParser.parse_args = real_parse
    pack.build = real_build


print()
print("%d checks, %d failed" % (TOTAL[0], len(FAILED)))
sys.exit(1 if FAILED else 0)
