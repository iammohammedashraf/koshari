#!/usr/bin/env python3
"""Prove the verdict status publisher and the gate's failure path discriminate.

The status this publishes is meant to become a required check (D-052), so the tests are
written the other way round from the happy path: the success status is the case that has to
be hard to reach. Everything here runs offline against a fake API.
"""

import importlib.util
import io
import json
import os
import sys
import tempfile
import urllib.request

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
FAILED = []
TOTAL = [0]
GOOD = "a" * 40
OTHER = "b" * 40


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


os.environ.setdefault("GITHUB_REPOSITORY", "iammohammedashraf/koshari")
os.environ.setdefault("GITHUB_TOKEN", "not-a-real-token")
os.environ.setdefault("ALLOWED_AUTHORS", "iammohammedashraf")
os.environ.setdefault("ALLOWED_MODELS", "Gemini 3.5 Flash Lite|gemini-3.5-flash-lite")
os.environ.pop("PR_NUMBER", None)

pub = load("verdict_status", "ci/verdict-status.py")
chk = load("gemini_verdict_check", "ci/gemini-verdict-check.py")


# --------------------------------------------------------------------------- #
# 1. The publish decision: the only route to success
# --------------------------------------------------------------------------- #
check("success only when the gate passed for the head that is still the head",
      pub.decide(0, GOOD, GOOD)[0] == "success")
check("a moved head is an error, not a success",
      pub.decide(0, GOOD, OTHER)[0] == "error")
check("a failed gate is a failure",
      pub.decide(1, GOOD, GOOD)[0] == "failure")
check("no gate exit code at all is an error",
      pub.decide(None, GOOD, GOOD)[0] == "error")
check("a gate exit code that is not 0 or 1 is an error",
      pub.decide(7, GOOD, GOOD)[0] == "error")
check("no verified head is an error",
      pub.decide(0, None, GOOD)[0] == "error")
check("a verified head that is not a full SHA is an error",
      pub.decide(0, "abc1234", GOOD)[0] == "error")
check("an unreadable pull request head publishes nothing",
      pub.decide(0, GOOD, None)[0] is None)
check("a pull request head that is not a full SHA publishes nothing",
      pub.decide(0, GOOD, "abc1234")[0] is None)
# A status lives on a SHA with one context, so two open pull requests on one head would share it.
check("a head shared by two open pull requests is a failure, not a success",
      pub.decide(0, GOOD, GOOD, shared_by=["186", "188"])[0] == "failure")
check("the shared-head failure names both pull requests",
      all(x in pub.decide(0, GOOD, GOOD, shared_by=["186", "188"])[1] for x in ("186", "188")))
check("one pull request on the head is the normal case",
      pub.decide(0, GOOD, GOOD, shared_by=["186"])[0] == "success")
check("no pull request on the head does not make it ambiguous",
      pub.decide(0, GOOD, GOOD, shared_by=[])[0] == "success")
check("an uppercase verified head is the same commit",
      pub.decide(0, GOOD.upper(), GOOD)[0] == "success")
check("an uppercase live head is the same commit",
      pub.decide(0, GOOD, GOOD.upper())[0] == "success")

for exit_code, head, live, want in [
        (0, GOOD, GOOD, "success"), (0, GOOD, OTHER, "error"), (1, GOOD, GOOD, "failure")]:
    state, detail = pub.decide(exit_code, head, live)
    check("the description for %s is short and names the live head" % state,
          state == want and len(detail) <= pub.MAX_DESCRIPTION
          and live[:12] in detail, detail)

try:
    pub.publish(GOOD, "SUCCESS", "x", api_fn=lambda *a, **k: None)
    check("publish refuses a state that is not success/failure/error", False)
except pub.PublishError:
    check("publish refuses a state that is not success/failure/error", True)

try:
    pub.publish("abc1234", "success", "x", api_fn=lambda *a, **k: None)
    check("publish refuses to attach a status to a non-SHA", False)
except pub.PublishError:
    check("publish refuses to attach a status to a non-SHA", True)


# --------------------------------------------------------------------------- #
# 2. main(): what actually reaches the API
# --------------------------------------------------------------------------- #
def run_main(argv, pulls_result, post_error=None, extra_api=None):
    calls = []

    def fake_api(method, path, payload=None):
        calls.append((method, path, payload))
        if "/commits/" in path and path.endswith("/pulls"):
            # The shared-head lookup, which is a read. It is answered here rather than falling
            # through to the injected POST error, because a case that means to fail the publish
            # used to fail on this read instead and never reach the POST at all (CodeRabbit
            # finding 4822733797 on PR 186).
            if extra_api is not None:
                return extra_api(method, path, payload)
            return []
        if path.startswith("/repos/") and "/pulls/" in path and "/commits/" not in path:
            if isinstance(pulls_result, Exception):
                raise pulls_result
            return pulls_result
        if method == "POST" and post_error is not None:
            raise post_error
        return {"id": 1, "state": (payload or {}).get("state")}

    real = pub.api
    pub.api = fake_api
    out = io.StringIO()
    real_stdout, sys.stdout = sys.stdout, out
    try:
        code = pub.main(argv)
    finally:
        pub.api = real
        sys.stdout = real_stdout
    return code, calls, out.getvalue()


with tempfile.TemporaryDirectory() as tmp:
    head_file = os.path.join(tmp, "gate-head.txt")

    def write_head(value):
        with open(head_file, "w") as f:
            f.write(value)

    write_head(GOOD)
    code, calls, text = run_main(
        ["--pr", "182", "--gate-exit", "0", "--head-file", head_file],
        {"head": {"sha": GOOD}})
    posts = [c for c in calls if c[0] == "POST"]
    check("a passing gate publishes exactly one status", len(posts) == 1, str(calls))
    check("the status goes to the live head", posts and posts[0][1].endswith("/statuses/" + GOOD),
          posts[0][1] if posts else "no post")
    check("the status carries the success state",
          posts and posts[0][2].get("state") == "success")
    check("the status carries the stable context",
          posts and posts[0][2].get("context") == "verdict/gemini-approval")
    check("a published status exits 0", code == 0)

    write_head(OTHER)
    code, calls, text = run_main(
        ["--pr", "182", "--gate-exit", "0", "--head-file", head_file],
        {"head": {"sha": GOOD}})
    posts = [c for c in calls if c[0] == "POST"]
    check("a head that moved after the check never publishes success",
          posts and posts[0][2].get("state") == "error")
    check("the moved-head status still lands on the live head",
          posts and posts[0][1].endswith("/statuses/" + GOOD))

    write_head(GOOD)
    code, calls, text = run_main(
        ["--pr", "182", "--gate-exit", "0", "--head-file", head_file],
        {"head": {"sha": GOOD}},
        extra_api=lambda method, path, payload=None: [
            {"number": 182, "state": "open", "head": {"sha": GOOD}},
            {"number": 189, "state": "open", "head": {"sha": GOOD}}])
    posts = [c for c in calls if c[0] == "POST"]
    check("a passing gate on a head shared by two pull requests publishes failure",
          posts and posts[0][2].get("state") == "failure")

    code, calls, text = run_main(
        ["--pr", "182", "--gate-exit", "1", "--head-file", head_file],
        {"head": {"sha": GOOD}})
    posts = [c for c in calls if c[0] == "POST"]
    check("a failed gate publishes failure", posts and posts[0][2].get("state") == "failure")

    code, calls, text = run_main(
        ["--pr", "182", "--gate-exit", "", "--head-file", head_file],
        {"head": {"sha": GOOD}})
    posts = [c for c in calls if c[0] == "POST"]
    check("a gate that produced no exit code publishes error, not success",
          posts and posts[0][2].get("state") == "error")

    code, calls, text = run_main(
        ["--pr", "182", "--gate-exit", "0", "--head-file", os.path.join(tmp, "missing.txt")],
        {"head": {"sha": GOOD}})
    posts = [c for c in calls if c[0] == "POST"]
    check("a missing head file publishes error, not success",
          posts and posts[0][2].get("state") == "error")

    code, calls, text = run_main(
        ["--pr", "182", "--gate-exit", "0", "--head-file", head_file],
        pub.PublishError("GitHub returned 500"))
    check("an unreadable pull request publishes nothing",
          not [c for c in calls if c[0] == "POST"])
    check("an unreadable pull request exits 1", code == 1)

    code, calls, text = run_main(
        ["--pr", "182", "--gate-exit", "0", "--head-file", head_file],
        {"head": {"sha": GOOD}}, post_error=pub.PublishError("GitHub returned 403"))
    posts = [c for c in calls if c[0] == "POST"]
    check("a rejected status publish reaches the POST", bool(posts), text.strip())
    check("a rejected status publish exits 1", code == 1)
    check("a rejected status publish is reported, not swallowed",
          "NOT PUBLISHED" in text, text.strip())

    # A sharing lookup that fails after the head is known must publish an error against that
    # head. Publishing nothing leaves an earlier success standing on a head whose approval may
    # have been withdrawn (CodeRabbit finding 4822733806 on PR 186).
    def sharing_error(method, path, payload=None):
        raise pub.PublishError("GitHub returned 500")

    code, calls, text = run_main(
        ["--pr", "182", "--gate-exit", "0", "--head-file", head_file],
        {"head": {"sha": GOOD}}, extra_api=sharing_error)
    posts = [c for c in calls if c[0] == "POST"]
    check("a failed shared-head check publishes error on the known head",
          bool(posts) and posts[0][2].get("state") == "error", text.strip())
    check("a failed shared-head check exits 1", code == 1)


# --------------------------------------------------------------------------- #
# 3. The gate fails closed: the CodeRabbit finding on PR 181
# --------------------------------------------------------------------------- #
def event_file(kind):
    fd, path = tempfile.mkstemp(suffix=".json")
    with os.fdopen(fd, "w") as f:
        json.dump(kind, f)
    return path


def run_gate(gate_mode, api_fn):
    """Run the checker's main() with a fake API. Returns (exit code, calls, comments written)."""
    calls = []

    def fake_api(method, path, payload=None):
        calls.append((method, path, payload))
        return api_fn(method, path, payload)

    real_api = chk.api
    chk.api = fake_api
    old_env = {k: os.environ.get(k) for k in ("GITHUB_EVENT_PATH", "GITHUB_EVENT_NAME")}
    old_argv = sys.argv
    os.environ["GITHUB_EVENT_NAME"] = "issue_comment"
    os.environ["GITHUB_EVENT_PATH"] = event_file(
        {"issue": {"number": 182, "pull_request": {"url": "x"}}})
    sys.argv = ["check.py"] + (["--gate"] if gate_mode else [])
    real_summary = chk.write_summary
    chk.write_summary = lambda text: None
    try:
        code = chk.main()
    finally:
        chk.api = real_api
        chk.write_summary = real_summary
        sys.argv = old_argv
        for k, v in old_env.items():
            if v is None:
                os.environ.pop(k, None)
            else:
                os.environ[k] = v
    written = [c for c in calls if c[0] in ("POST", "PATCH") and "/comments" in c[1]]
    return code, calls, written


def pulls_ok(method, path, payload=None):
    if "/pulls/" in path:
        return {"head": {"sha": GOOD}, "number": 182}
    if "/comments" in path:
        return []
    return {}


code, calls, written = run_gate(True, pulls_ok)
check("the gate runs and fails when no verdict names the head", code == 1, str(code))
check("the gate writes no comment", not written, str(written))

code, calls, written = run_gate(False, pulls_ok)
check("advisory mode still runs", code == 0, str(code))


def pulls_empty_body(method, path, payload=None):
    if "/pulls/" in path:
        return None          # what api() used to return for an empty body
    if "/comments" in path:
        return []
    return {}


code, calls, written = run_gate(True, pulls_empty_body)
check("an unreadable pull request fails the gate", code == 1, str(code))
check("an unreadable pull request writes no comment in gate mode", not written, str(written))


def raises(method, path, payload=None):
    raise chk.ApiError(500, "server error")


code, calls, written = run_gate(True, raises)
check("an API failure fails the gate", code == 1, str(code))
check("an API failure writes no comment in gate mode", not written, str(written))

real_list = chk.list_comments
chk.list_comments = lambda number: (_ for _ in ()).throw(RuntimeError("boom"))
try:
    code, calls, written = run_gate(True, pulls_ok)
finally:
    chk.list_comments = real_list
check("an unexpected exception fails the gate instead of recovering", code == 1, str(code))
check("an unexpected exception writes no comment in gate mode", not written, str(written))


# An empty response body is a read failure, not a None that crashes later.
class _Empty:
    def read(self):
        return b""

    def __enter__(self):
        return self

    def __exit__(self, *a):
        return False


real_urlopen = urllib.request.urlopen
urllib.request.urlopen = lambda *a, **k: _Empty()
try:
    chk.api("GET", "/repos/o/r/pulls/1")
    check("an empty response body raises instead of returning None", False)
except chk.ApiError:
    check("an empty response body raises instead of returning None", True)
finally:
    urllib.request.urlopen = real_urlopen


# --------------------------------------------------------------------------- #
# 3b. Resolving the pull request for a push, which carries none in its payload
# --------------------------------------------------------------------------- #
def prs(items):
    return lambda method, path, payload=None: items


check("open_prs_for lists both pull requests on one head",
      pub.open_prs_for(GOOD, api_fn=prs([
          {"number": 186, "state": "open", "head": {"sha": GOOD}},
          {"number": 188, "state": "open", "head": {"sha": GOOD}},
          {"number": 190, "state": "closed", "head": {"sha": GOOD}}])) == ["186", "188"])


check("a push on an open pull request's head resolves to it",
      pub.resolve_pr(GOOD, api_fn=prs([{"number": 186, "state": "open", "head": {"sha": GOOD}}])) == "186")
check("a closed pull request does not resolve",
      pub.resolve_pr(GOOD, api_fn=prs([{"number": 186, "state": "closed", "head": {"sha": GOOD}}])) == "")
check("a pull request that merely contains the commit does not resolve",
      pub.resolve_pr(GOOD, api_fn=prs([{"number": 186, "state": "open", "head": {"sha": OTHER}}])) == "")
check("a commit on no pull request resolves to nothing",
      pub.resolve_pr(GOOD, api_fn=prs([])) == "")
check("a short SHA is never resolved",
      pub.resolve_pr("abc1234", api_fn=prs([{"number": 1, "state": "open", "head": {"sha": GOOD}}])) == "")


# --------------------------------------------------------------------------- #
# 4. The workflow that carries it
# --------------------------------------------------------------------------- #
with open(os.path.join(ROOT, ".github/workflows/verdict-status.yml")) as f:
    wf = f.read()

check("workflow: triggered by comment creation, edit and deletion",
      "issue_comment:" in wf and "created, edited, deleted" in wf)
check("workflow: has a manual dispatch for a named pull request",
      "workflow_dispatch:" in wf and "pull_request:" in wf)
check("workflow: can write commit statuses", "statuses: write" in wf)
check("workflow: never uses pull_request_target", "pull_request_target" not in wf)
check("workflow: checks out the default branch",
      "ref: ${{ github.event.repository.default_branch }}" in wf)
check("workflow: never keeps credentials in the checkout", "persist-credentials: false" in wf)
check("workflow: publishes even when the gate step failed", "if: always()" in wf)
check("workflow: runs the gate in gate mode",
      "ci/gemini-verdict-check.py --gate" in wf)
check("workflow: publishes from the gate's exit code and verified head",
      "--gate-exit" in wf and "--head-file" in wf)
check("workflow: no event payload value is placed in a shell command",
      "github.event.comment.body" not in wf and "issue.title" not in wf)
check("workflow: superseded runs are cancelled", "cancel-in-progress: true" in wf)
# A status lives on a SHA, so a force-push back onto a head that once carried green restores it.
# A push has to recalculate, and it has to find its pull request without one in the payload.
check("workflow: recalculates on a push, not only on comment events",
      "\n  push:\n" in wf)
check("workflow: a push resolves its pull request from the pushed commit",
      "--resolve-pr" in wf and "github.sha" in wf)
check("workflow: publishes nothing when no open pull request carries the commit",
      "steps.resolve.outputs.pr == ''" in wf)


print()
print("%d checks, %d failed" % (TOTAL[0], len(FAILED)))
sys.exit(1 if FAILED else 0)
