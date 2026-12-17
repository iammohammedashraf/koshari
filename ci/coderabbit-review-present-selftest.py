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


def run(reviews, check, argv, expect_head=None, heads=None):
    module = load()
    reads = list(heads or [HEAD, HEAD])
    state = {"pr_reads": 0}

    def fake_api(path, token):
        if "/reviews" in path:
            # Pages: a full page of 100 is followed by another read, anything shorter ends it.
            page = int(path.rsplit("page=", 1)[1]) if "page=" in path else 1
            return reviews if page == 1 else []
        if "/check-runs" in path:
            return {"check_runs": [] if check is None else [check]}
        state["pr_reads"] += 1
        index = min(state["pr_reads"] - 1, len(reads) - 1)
        return {"head": {"sha": reads[index]}}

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


def expect(name, want_state, want_code, reviews, check, argv=None, expect_head=None, heads=None, want_reason=None):
    code, out = run(reviews, check, argv or [], expect_head, heads)
    state = None
    for line in out.splitlines():
        if line.startswith("STATE: "):
            state = line[len("STATE: "):].strip()
    if state != want_state or code != want_code:
        failures.append("%s: wanted %s/%s, got %s/%s\n%s" % (name, want_state, want_code, state, code, out))
    if want_reason is not None and want_reason not in out:
        failures.append("%s: wanted the reason %r in the output\n%s" % (name, want_reason, out))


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

# A head that moves between the first read and the read after collection is HEAD-MOVED even though
# the review found names the first head.
expect("a head that moves during collection", "HEAD-MOVED", 1, [review()], check(), heads=[HEAD, OTHER])
# The refusal reason lives in the summary when the title is only the integration's name.
expect(
    "the reason prefers the summary over a bare title",
    "ABSENT-SKIPPED",
    1,
    [],
    {"name": "CodeRabbit", "status": "completed", "conclusion": "neutral",
     "output": {"title": "CodeRabbit", "summary": "Review rate limited\nTry again later"}},
    want_reason="Review rate limited",
)

# A completed check whose title claims completion while its summary reports a refusal: both are
# kept, because the title alone would read as a pass that happened.
expect(
    "a completed title with a refusing summary keeps both",
    "ABSENT-SKIPPED",
    1,
    [],
    {"name": "CodeRabbit", "status": "completed", "conclusion": "neutral",
     "output": {"title": "Review completed", "summary": "Review rate limited"}},
    want_reason="Review completed / Review rate limited",
)

if failures:
    print("FAIL")
    for failure in failures:
        print(failure)
    sys.exit(1)

print("PASS: 10 cases, every state told apart, no token and no network used")
