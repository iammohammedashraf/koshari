#!/usr/bin/env python3
"""Prove ci/coderabbit-review-present.py tells the five states apart.

The check's whole value is that it discriminates: a head with a pass, a head whose
pass was refused, a head whose pass is still running, a head nothing asked about,
and a run whose head moved under it. A check that answered the same way for all of
them would be worse than none, because it would read as evidence.

The API is replaced, so this runs with no token and no network.

Usage:
  python3 ci/coderabbit-review-present-selftest.py
"""

import contextlib
import importlib.util
import io
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
SCRIPT = os.path.join(HERE, "coderabbit-review-present.py")
BOT = "coderabbitai[bot]"
HEAD = "a" * 40
OTHER = "b" * 40

failures = []


def load():
    spec = importlib.util.spec_from_file_location("coderabbit_review_present", SCRIPT)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def run(reviews, check, argv, expect_head=None):
    module = load()

    def fake_api(path, token):
        if "/reviews" in path:
            return reviews
        if "/check-runs" in path:
            return {"check_runs": [] if check is None else [check]}
        return {"head": {"sha": HEAD}}

    module.api = fake_api
    args = ["--pr", "1"] + argv
    if expect_head:
        args += ["--expect-head", expect_head]
    old_argv, old_env = sys.argv, dict(os.environ)
    sys.argv = ["coderabbit-review-present.py"] + args
    os.environ["GITHUB_TOKEN"] = "x"
    os.environ["GITHUB_REPOSITORY"] = "o/r"
    out = io.StringIO()
    try:
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(out):
            code = module.main()
    finally:
        sys.argv, os.environ = old_argv, old_env
    return code, out.getvalue()


def expect(name, want_state, want_code, reviews, check, argv=None, expect_head=None):
    code, out = run(reviews, check, argv or [], expect_head)
    state = None
    for line in out.splitlines():
        if line.startswith("STATE: "):
            state = line[len("STATE: "):].strip()
    if state != want_state or code != want_code:
        failures.append("%s: wanted %s/%s, got %s/%s\n%s" % (name, want_state, want_code, state, code, out))


def review(commit=HEAD):
    return {"id": 1, "user": {"login": BOT}, "state": "COMMENTED", "commit_id": commit}


def check(status="completed", conclusion="success", title="Finished"):
    return {"name": "CodeRabbit", "status": status, "conclusion": conclusion, "output": {"title": title, "summary": title}}


# A pass on this head is present, whatever else is going on.
expect("a review on the head", "PRESENT", 0, [review()], check())
# A pass on an earlier head is not a pass on this one.
expect("a review on an earlier head only", "ABSENT-SKIPPED", 1, [review(OTHER)], check())
# The hourly allowance refused the pass: completed, no review, and the reason is quoted.
expect("a refused pass", "ABSENT-SKIPPED", 1, [], check(conclusion="neutral", title="Review rate limited"))
# The same, in the lane that warns rather than fails.
expect("a refused pass under --warn", "ABSENT-SKIPPED", 0, [], check(conclusion="neutral", title="Review rate limited"), argv=["--warn"])
# Still running: nothing has posted, and that is not a refusal.
expect("a pass still running", "ABSENT-IN-PROGRESS", 1, [], check(status="in_progress", conclusion=None, title="Review in progress"))
# Nothing asked the integration at all.
expect("nothing asked", "ABSENT-NOT-RUN", 1, [], None)
# The head moved under the run.
expect("the head moved", "HEAD-MOVED", 1, [review()], check(), expect_head=OTHER)

if failures:
    print("FAIL")
    for failure in failures:
        print(failure)
    sys.exit(1)

print("PASS: 7 cases, every state told apart, no token and no network used")
