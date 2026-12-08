#!/usr/bin/env python3
"""Prove the verdict status publisher and the gate's failure path discriminate.

The status this publishes is meant to become a required check (D-052), so the tests are
written the other way round from the happy path: the success status is the case that has to
be hard to reach. Everything here runs offline against a fake API.

Issue 208 is the case that used to have no test at all: a success on a head that outlives
the pull request which earned it. Section 6 replays those event sequences against a fake
GitHub and asserts, after every single event, that a success standing on a head has exactly
one open owner and that the owner has a current approval naming that head.
"""

import importlib.util
import io
import json
import os
import sys
import tempfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
FAILED = []
TOTAL = [0]
GOOD = "a" * 40
OTHER = "b" * 40
THIRD = "c" * 40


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
# Issue 208: the status has to say which pull request earned it, so a reader can see the owner.
check("a success names the pull request that earned it",
      pub.decide(0, GOOD, GOOD, shared_by=["186"], pr="186")[1].startswith("approved #186"))
# Two reads disagreeing about which pull requests are open at a head is not a success.
check("a pull request that is not an open claimant at the head is an error",
      pub.decide(0, GOOD, GOOD, shared_by=["189"], pr="186")[0] == "error")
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

# --------------------------------------------------------------------------- #
# 1b. A pull request that closes: green must not outlive the pull request
# --------------------------------------------------------------------------- #
state, detail = pub.decide_closed("186", GOOD, False)
check("an unmerged close withdraws the approval on its head", state == "failure", str(state))
check("the withdrawal names the pull request and says why",
      "#186" in detail and "closed without merging" in detail, detail)
check("a merge publishes nothing, because its head is in the base branch",
      pub.decide_closed("186", GOOD, True)[0] is None)
check("a close whose head cannot be read publishes nothing",
      pub.decide_closed("186", "abc1234", False)[0] is None)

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
# 2. A fake GitHub: pull requests, their comments, and the statuses on a head
# --------------------------------------------------------------------------- #
BASE_SHA = "d" * 40
MERGE_BASE_SHA = "e" * 40
PACK_SHA = "f" * 64


def verdict_comment(head, verdict="APPROVE", cid=1, author="iammohammedashraf",
                    model="Gemini 3.5 Flash Lite (`gemini-3.5-flash-lite`) through Google AI Studio",
                    pr=186):
    body = ("## Gemini verdict - head `%s`\n\n```\nVERDICT: %s\nPR: %d\nBASE: %s\nHEAD: %s\n"
            "MERGE-BASE: %s\nPACK: %s\nFINDINGS: none\n```\n\n"
            "- Model: %s, 8 December 2026, 10:00 local.\n"
            % (head, verdict, pr, BASE_SHA, head, MERGE_BASE_SHA, PACK_SHA, model))
    return {"id": cid, "body": body, "user": {"login": author},
            "created_at": "2026-12-08T08:00:00Z", "updated_at": "2026-12-08T08:00:00Z",
            "html_url": ""}


class FakeGitHub:
    """The reads and the one write the publisher makes, in memory.

    `statuses` is the whole history of statuses posted, in order, so a test can read what
    branch protection would read at any moment: the latest status on a head.
    """

    def __init__(self):
        self.prs = {}
        self.comments = {}
        self.statuses = []
        self.fail_on = None

    def add_pr(self, number, head, base="main", state="open", merged=False):
        self.prs[str(number)] = {
            "number": int(number), "state": state, "head": {"sha": head},
            "base": {"ref": base},
            "merged_at": "2026-12-08T09:00:00Z" if merged else None,
        }
        self.comments.setdefault(str(number), [])
        return self

    def close(self, number, merged=False):
        self.prs[str(number)]["state"] = "closed"
        if merged:
            self.prs[str(number)]["merged_at"] = "2026-12-08T09:00:00Z"
        return self

    def reopen(self, number):
        self.prs[str(number)]["state"] = "open"
        self.prs[str(number)]["merged_at"] = None
        return self

    def approve(self, number, head):
        self.comments.setdefault(str(number), []).append(
            verdict_comment(head, cid=len(self.statuses) + 1, pr=int(number)))
        return self

    def api(self, method, path, payload=None):
        if self.fail_on and self.fail_on in path:
            raise pub.PublishError("GitHub returned 500 for %s %s" % (method, path))
        if method == "GET" and "/commits/" in path and path.endswith("/pulls"):
            sha = path.split("/commits/")[1].split("/")[0]
            return [dict(pr) for pr in self.prs.values() if pr["head"]["sha"] == sha]
        if method == "GET" and "/pulls/" in path:
            number = path.rsplit("/", 1)[-1]
            if number not in self.prs:
                raise pub.PublishError("GitHub returned 404 for %s %s" % (method, path))
            return self.prs[number]
        if method == "POST" and "/statuses/" in path:
            sha = path.rsplit("/", 1)[-1]
            self.statuses.append({"sha": sha, "state": payload["state"],
                                  "context": payload["context"],
                                  "description": payload["description"]})
            return {"id": len(self.statuses)}
        raise AssertionError("unexpected call %s %s" % (method, path))

    def status_for(self, sha):
        """The state branch protection would read on this head, or None."""
        posted = [s for s in self.statuses if s["sha"] == sha]
        return posted[-1]["state"] if posted else None

    def owners_at(self, sha):
        return sorted(n for n, pr in self.prs.items()
                      if pr["head"]["sha"] == sha and pr["state"] == "open")


def scope_for(number, head):
    """The scope a verdict has to name to count, as the checker would compute it."""
    return {"pr": int(number), "base_sha": BASE_SHA, "head_sha": head,
            "merge_base": MERGE_BASE_SHA, "pack": PACK_SHA}


def gate_exit_for(gh, number, head):
    """What the gate would exit with: the checker's own classification, over the comments."""
    comments = gh.comments.get(str(number), [])
    _, (status, _, _) = chk.evaluate(comments, head, scope_for(number, head))
    return 0 if status == "CURRENT APPROVAL" else 1


def event(name, **payload):
    payload["event_name"] = name
    return payload


def comment_event(number):
    return event("issue_comment", issue={"number": int(number), "pull_request": {"url": "x"}})


def push_event(sha):
    return event("push", sha=sha)


def run_event_event(number, head):
    """The payload `Verdict recalc` produces for a pull request lifecycle event."""
    return event("workflow_run", workflow_run={"head_sha": head, "event": "pull_request",
                                               "pull_requests": [{"number": int(number)}]})


def run_event(gh, ev):
    """What the workflow does for one event: resolve, gate when it is one pull request, publish."""
    prs, head = pub.resolve_event(ev, api_fn=gh.api)
    gate_exit = None
    gate_head = None
    if len(prs) == 1:
        gate_head = (gh.prs.get(prs[0]) or {}).get("head", {}).get("sha")
        gate_exit = gate_exit_for(gh, prs[0], gate_head)
    result = pub.evaluate(prs, head, gate_exit=gate_exit, gate_head=gate_head, api_fn=gh.api)
    if result["publish"]:
        pub.publish(result["head"], result["state"], result["detail"], api_fn=gh.api)
    return result


# --------------------------------------------------------------------------- #
# 3. main(): what actually reaches the API
# --------------------------------------------------------------------------- #
def run_main(argv, gh, post_error=None):
    real = pub.api
    if post_error is not None:
        def explode(method, path, payload=None):
            raise post_error
        pub.api = explode
    else:
        pub.api = gh.api
    out = io.StringIO()
    real_stdout, sys.stdout = sys.stdout, out
    try:
        code = pub.main(argv)
    finally:
        pub.api = real
        sys.stdout = real_stdout
    return code, out.getvalue()


with tempfile.TemporaryDirectory() as tmp:
    head_file = os.path.join(tmp, "gate-head.txt")

    def write_head(value):
        with open(head_file, "w") as f:
            f.write(value)

    gh = FakeGitHub().add_pr(186, GOOD).approve(186, GOOD)
    write_head(GOOD)
    code, text = run_main(["--prs", "186", "--gate-exit", "0", "--head-file", head_file], gh)
    check("a passing gate publishes exactly one status", len(gh.statuses) == 1, str(gh.statuses))
    check("the status goes to the live head", gh.statuses and gh.statuses[0]["sha"] == GOOD)
    check("the status carries the success state",
          gh.statuses and gh.statuses[0]["state"] == "success")
    check("the status carries the stable context",
          gh.statuses and gh.statuses[0]["context"] == "verdict/gemini-approval")
    check("the success says which pull request it belongs to",
          gh.statuses and "#186" in gh.statuses[0]["description"], str(gh.statuses))
    check("a published status exits 0", code == 0, text.strip())

    gh = FakeGitHub().add_pr(186, GOOD).approve(186, GOOD)
    write_head(OTHER)
    code, text = run_main(["--prs", "186", "--gate-exit", "0", "--head-file", head_file], gh)
    check("a head that moved after the check never publishes success",
          gh.statuses and gh.statuses[0]["state"] == "error", str(gh.statuses))
    check("the moved-head status still lands on the live head",
          gh.statuses and gh.statuses[0]["sha"] == GOOD)

    gh = FakeGitHub().add_pr(186, GOOD).add_pr(189, GOOD)
    write_head(GOOD)
    code, text = run_main(["--prs", "186", "--gate-exit", "0", "--head-file", head_file], gh)
    check("a passing gate on a head shared by two pull requests publishes failure",
          gh.statuses and gh.statuses[0]["state"] == "failure", str(gh.statuses))

    gh = FakeGitHub().add_pr(186, GOOD)
    code, text = run_main(["--prs", "186", "--gate-exit", "1", "--head-file", head_file], gh)
    check("a failed gate publishes failure", gh.statuses and gh.statuses[0]["state"] == "failure")

    gh = FakeGitHub().add_pr(186, GOOD)
    write_head(GOOD)
    code, text = run_main(["--prs", "186", "--gate-exit", "", "--head-file", head_file], gh)
    check("a gate that produced no exit code publishes error, not success",
          gh.statuses and gh.statuses[0]["state"] == "error", str(gh.statuses))

    gh = FakeGitHub().add_pr(186, GOOD)
    code, text = run_main(["--prs", "186", "--gate-exit", "0",
                           "--head-file", os.path.join(tmp, "missing.txt")], gh)
    check("a missing head file publishes error, not success",
          gh.statuses and gh.statuses[0]["state"] == "error", str(gh.statuses))

    # Issue 208, barrier 1: the close itself is what withdraws the approval.
    gh = FakeGitHub().add_pr(186, GOOD).approve(186, GOOD)
    gh.statuses.append({"sha": GOOD, "state": "success",
                        "context": "verdict/gemini-approval", "description": "approved #186"})
    gh.close(186)
    write_head(GOOD)
    code, text = run_main(["--prs", "186", "--gate-exit", "1", "--head-file", head_file], gh)
    check("a pull request that closes unmerged withdraws the success on its head",
          gh.status_for(GOOD) == "failure", str(gh.statuses[-1:]))
    check("the withdrawal says the pull request closed without merging",
          "closed without merging" in gh.statuses[-1]["description"], gh.statuses[-1]["description"])
    check("a withdrawal exits 0: it did its job", code == 0, text.strip())

    gh = FakeGitHub().add_pr(186, GOOD).approve(186, GOOD)
    gh.statuses.append({"sha": GOOD, "state": "success",
                        "context": "verdict/gemini-approval", "description": "approved #186"})
    gh.close(186, merged=True)
    before = len(gh.statuses)
    code, text = run_main(["--prs", "186", "--gate-exit", "0", "--head-file", head_file], gh)
    check("a merged pull request publishes nothing on its head",
          len(gh.statuses) == before, str(gh.statuses[before:]))
    check("a merged pull request is a no-op, not a failure", code == 0, text.strip())

    gh = FakeGitHub().add_pr(186, GOOD)
    write_head(GOOD)
    code, text = run_main(["--prs", "186", "--gate-exit",
                           str(gate_exit_for(gh, "186", GOOD)), "--head-file", head_file], gh)
    check("a pull request with no verdict publishes failure, not success",
          gh.statuses and gh.statuses[0]["state"] == "failure", str(gh.statuses))

    gh = FakeGitHub().add_pr(186, GOOD)
    gh.fail_on = "/pulls/186"
    code, text = run_main(["--prs", "186", "--gate-exit", "0", "--head-file", head_file], gh)
    check("an unreadable pull request publishes nothing", not gh.statuses, str(gh.statuses))
    check("an unreadable pull request exits 1", code == 1, text.strip())

    gh = FakeGitHub().add_pr(186, GOOD)
    code, text = run_main(["--prs", "186", "--gate-exit", "0", "--head-file", head_file],
                          gh, post_error=pub.PublishError("GitHub returned 403"))
    check("a rejected status publish exits 1", code == 1, text.strip())
    check("a rejected status publish is reported, not swallowed",
          "NOT PUBLISHED" in text, text.strip())

    gh = FakeGitHub()
    code, text = run_main(["--prs", "", "--head-file", head_file], gh)
    check("no pull request named publishes nothing and exits 1", code == 1 and not gh.statuses)


# --------------------------------------------------------------------------- #
# 4. The gate fails closed: the CodeRabbit finding on PR 181
# --------------------------------------------------------------------------- #
def event_file(kind):
    fd, path = tempfile.mkstemp(suffix=".json")
    with os.fdopen(fd, "w") as f:
        json.dump(kind, f)
    return path


def run_gate(gate_mode, api_fn, scope_fn=None):
    """Run the checker's main() with a fake API. Returns (exit code, calls, comments written)."""
    calls = []

    def fake_api(method, path, payload=None):
        calls.append((method, path, payload))
        return api_fn(method, path, payload)

    real_api = chk.api
    chk.api = fake_api
    real_scope = chk.review_scope

    def fake_scope(number):
        pr = api_fn("GET", "/repos/%s/pulls/%s" % (chk.REPO, number))
        head = ((pr.get("head") or {}).get("sha") or "").lower()
        return scope_for(number, head)

    chk.review_scope = scope_fn or fake_scope
    old_env = {k: os.environ.get(k) for k in ("GITHUB_EVENT_PATH", "GITHUB_EVENT_NAME", "PR_NUMBER")}
    old_argv = sys.argv
    os.environ["GITHUB_EVENT_NAME"] = "issue_comment"
    os.environ.pop("PR_NUMBER", None)
    os.environ["GITHUB_EVENT_PATH"] = event_file(
        {"issue": {"number": 182, "pull_request": {"url": "x"}}})
    sys.argv = ["check.py"] + (["--gate"] if gate_mode else [])
    real_summary = chk.write_summary
    chk.write_summary = lambda text: None
    try:
        code = chk.main()
    finally:
        chk.api = real_api
        chk.review_scope = real_scope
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
        return {"head": {"sha": GOOD}, "number": 182, "state": "open"}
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


real_urlopen = pub.urllib.request.urlopen
pub.urllib.request.urlopen = lambda *a, **k: _Empty()
try:
    chk.api("GET", "/repos/o/r/pulls/1")
    check("an empty response body raises instead of returning None", False)
except chk.ApiError:
    check("an empty response body raises instead of returning None", True)
finally:
    pub.urllib.request.urlopen = real_urlopen


# --------------------------------------------------------------------------- #
# 5. Resolving the pull requests a run is about
# --------------------------------------------------------------------------- #
gh = FakeGitHub().add_pr(186, GOOD).add_pr(188, GOOD).add_pr(190, OTHER)
check("a comment event names its pull request",
      pub.resolve_event(comment_event(186), api_fn=gh.api)[0] == ["186"])
check("a comment event names no head, because it does not carry one",
      pub.resolve_event(comment_event(186), api_fn=gh.api)[1] == "")
check("a manual run names its pull request",
      pub.resolve_event(event("workflow_dispatch", inputs={"pull_request": "186"}),
                        api_fn=gh.api)[0] == ["186"])
check("a manual run with no number resolves to nothing",
      pub.resolve_event(event("workflow_dispatch", inputs={"pull_request": ""}),
                        api_fn=gh.api)[0] == [])
check("a push resolves the open pull request whose head it pushed",
      pub.resolve_event(push_event(GOOD), api_fn=gh.api)[0] == ["186", "188"])
check("a push carries the head it pushed",
      pub.resolve_event(push_event(GOOD), api_fn=gh.api)[1] == GOOD)
check("a push on a head with no pull request resolves to nothing",
      pub.resolve_event(push_event(THIRD), api_fn=gh.api)[0] == [])

check("a lifecycle run takes the pull request from its payload",
      pub.resolve_event(run_event_event(186, GOOD), api_fn=gh.api)[0] == ["186"])
check("a lifecycle run takes the head from its payload",
      pub.resolve_event(run_event_event(186, GOOD), api_fn=gh.api)[1] == GOOD)
check("a lifecycle run whose payload names two pull requests names both",
      pub.resolve_event(event("workflow_run", workflow_run={
          "head_sha": GOOD, "pull_requests": [{"number": 186}, {"number": 188}]}),
          api_fn=gh.api)[0] == ["186", "188"])
check("a lifecycle run with no pull request in its payload falls back to the head",
      pub.resolve_event(event("workflow_run", workflow_run={"head_sha": GOOD, "pull_requests": []}),
                        api_fn=gh.api)[0] == ["186", "188"])
check("a lifecycle run for a fork-shaped payload with no head resolves to nothing",
      pub.resolve_event(event("workflow_run", workflow_run={"head_sha": "", "pull_requests": []}),
                        api_fn=gh.api)[0] == [])
check("a short SHA is never resolved",
      pub.resolve_event(push_event("abc1234"), api_fn=gh.api)[0] == [])


# --------------------------------------------------------------------------- #
# 6. Issue 208: replay the sequences that used to leave a stale success standing
# --------------------------------------------------------------------------- #
def invariant(gh, note):
    """After every event: a success on a head has exactly one open owner, and it is approved."""
    for sha in sorted({s["sha"] for s in gh.statuses}):
        if gh.status_for(sha) != "success":
            continue
        owners = gh.owners_at(sha)
        approved = len(owners) == 1 and gate_exit_for(gh, owners[0], sha) == 0
        check("invariant after %s: the success on %s has one approved owner" % (note, sha[:8]),
              approved, "owners=%s" % (owners,))


# 6a. The Director's scenario: A earns success, A closes, B opens on the same head.
gh = FakeGitHub().add_pr(186, GOOD)
gh.approve(186, GOOD)
run_event(gh, comment_event(186))
check("A's approval publishes success on the head", gh.status_for(GOOD) == "success",
      str(gh.statuses))
invariant(gh, "A approved")

gh.close(186)
run_event(gh, run_event_event(186, GOOD))
check("A closing unmerged withdraws the success before anything else happens",
      gh.status_for(GOOD) == "failure", str(gh.statuses[-1:]))
invariant(gh, "A closed")

gh.add_pr(208, GOOD, base="release")
run_event(gh, run_event_event(208, GOOD))
check("B opening on the same head with a different base does not inherit a success",
      gh.status_for(GOOD) == "failure", str(gh.statuses[-1:]))
invariant(gh, "B opened")

# The same sequence without the recalculation is the defect itself: the stale success stands.
gh = FakeGitHub().add_pr(186, GOOD)
gh.approve(186, GOOD)
run_event(gh, comment_event(186))
gh.close(186)
gh.add_pr(208, GOOD, base="release")
check("without a recalculation the old success is still standing on the new pull request's head "
      "(the defect this change closes)", gh.status_for(GOOD) == "success", str(gh.statuses))

# 6b. A reopened pull request keeps its own approval, and it is republished.
gh.close(208)
run_event(gh, run_event_event(208, GOOD))
gh.reopen(186)
run_event(gh, run_event_event(186, GOOD))
check("a reopened pull request with its approval intact is green again",
      gh.status_for(GOOD) == "success", str(gh.statuses[-1:]))
invariant(gh, "A reopened")

# 6c. Two open pull requests on one head: neither may be green.
gh = FakeGitHub().add_pr(186, GOOD)
gh.approve(186, GOOD)
run_event(gh, comment_event(186))
gh.add_pr(208, GOOD)
run_event(gh, run_event_event(208, GOOD))
check("a second open pull request on the same head turns the success into a failure",
      gh.status_for(GOOD) == "failure", str(gh.statuses[-1:]))
check("the shared-head failure names both pull requests",
      all(n in gh.statuses[-1]["description"] for n in ("186", "208")),
      gh.statuses[-1]["description"])
invariant(gh, "two open pull requests")

# 6d. Closing the second pull request withdraws the status on the shared head, and the first
# pull request's next recalculation republishes its own approval. The withdrawal is deliberate:
# the status standing there was published for a head two pull requests were claiming, so leaving
# it is the one thing that cannot be justified. It costs the surviving pull request one
# recalculation, which is loud and cheap; a false success is neither.
gh.close(208)
run_event(gh, run_event_event(208, GOOD))
check("closing the second pull request withdraws the status on the shared head",
      gh.status_for(GOOD) == "failure", str(gh.statuses[-1:]))
invariant(gh, "second pull request closed")
run_event(gh, comment_event(186))
check("the surviving pull request's own approval is republished on its next recalculation",
      gh.status_for(GOOD) == "success", str(gh.statuses[-1:]))
invariant(gh, "surviving pull request recalculated")

# 6e. A verdict that does not name the head is not a success.
gh = FakeGitHub().add_pr(186, GOOD)
gh.comments["186"].append(verdict_comment(OTHER, cid=9))
run_event(gh, comment_event(186))
check("a verdict naming another head publishes failure", gh.status_for(GOOD) == "failure",
      str(gh.statuses))
invariant(gh, "stale verdict")

# 6f. A rejection on the head is a failure.
gh = FakeGitHub().add_pr(186, GOOD)
gh.comments["186"].append(verdict_comment(GOOD, verdict="REJECT", cid=3))
run_event(gh, comment_event(186))
check("a rejection on the head publishes failure", gh.status_for(GOOD) == "failure",
      str(gh.statuses))

# 6g. Event ordering: the lifecycle run lands before the comment, and both land again.
gh = FakeGitHub().add_pr(186, GOOD)
run_event(gh, run_event_event(186, GOOD))
check("a lifecycle run before any verdict publishes failure", gh.status_for(GOOD) == "failure")
invariant(gh, "lifecycle before comment")
gh.approve(186, GOOD)
run_event(gh, comment_event(186))
check("the approval that follows publishes success", gh.status_for(GOOD) == "success")
invariant(gh, "comment after lifecycle")
run_event(gh, run_event_event(186, GOOD))
check("a duplicate lifecycle event after the approval keeps the success",
      gh.status_for(GOOD) == "success", str(gh.statuses[-1:]))
invariant(gh, "duplicate lifecycle")

# 6h. A run that cannot publish leaves the old status standing, and the next run corrects it.
gh = FakeGitHub().add_pr(186, GOOD)
gh.approve(186, GOOD)
run_event(gh, comment_event(186))
gh.add_pr(208, GOOD, base="release")
gh.fail_on = "/commits/"
try:
    run_event(gh, run_event_event(208, GOOD))
except pub.PublishError:
    pass
check("a run that cannot read the head publishes nothing, so the old success still stands",
      gh.status_for(GOOD) == "success", str(gh.statuses))
gh.fail_on = None
run_event(gh, run_event_event(208, GOOD))
check("the next recalculation that can read the head corrects it",
      gh.status_for(GOOD) == "failure", str(gh.statuses[-1:]))
invariant(gh, "recovered recalculation")

# 6i. A push back onto a head that once carried green is decided again.
gh = FakeGitHub().add_pr(186, GOOD)
gh.approve(186, GOOD)
run_event(gh, comment_event(186))
gh.prs["186"]["head"]["sha"] = OTHER
run_event(gh, push_event(OTHER))
check("a push that moves the head publishes failure on the new head",
      gh.status_for(OTHER) == "failure", str(gh.statuses))
gh.prs["186"]["head"]["sha"] = GOOD
run_event(gh, push_event(GOOD))
check("a force-push back onto the approved head is green again, from its own approval",
      gh.status_for(GOOD) == "success", str(gh.statuses[-1:]))
invariant(gh, "force-push back")


# --------------------------------------------------------------------------- #
# 7. The workflows that carry it
# --------------------------------------------------------------------------- #
with open(os.path.join(ROOT, ".github/workflows/verdict-status.yml")) as f:
    wf = f.read()
with open(os.path.join(ROOT, ".github/workflows/verdict-recalc.yml")) as f:
    recalc = f.read()

check("workflow: triggered by comment creation, edit and deletion",
      "issue_comment:" in wf and "created, edited, deleted" in wf)
check("workflow: has a manual dispatch for a named pull request",
      "workflow_dispatch:" in wf and "pull_request:" in wf)
check("workflow: can write commit statuses", "statuses: write" in wf)
check("workflow: never uses pull_request_target", "pull_request_target" not in wf)
check("workflow: checks out the default branch",
      "ref: ${{ github.event.repository.default_branch }}" in wf)
check("workflow: never keeps credentials in the checkout", "persist-credentials: false" in wf)
check("workflow: publishes even when the gate step failed or was skipped", "if: always()" in wf)
check("workflow: runs the gate in gate mode", "ci/gemini-verdict-check.py --gate" in wf)
check("workflow: publishes from the gate's exit code and verified head",
      "--gate-exit" in wf and "--head-file" in wf)
check("workflow: no event payload value is placed in a shell command",
      "github.event.comment.body" not in wf and "issue.title" not in wf)
check("workflow: superseded runs are cancelled", "cancel-in-progress: true" in wf)
# A status lives on a SHA, so a force-push back onto a head that once carried green restores it.
check("workflow: recalculates on a push, not only on comment events", "\n  push:\n" in wf)
check("workflow: a push resolves its pull request from the pushed commit",
      "--resolve-event" in wf)
# Issue 208, barrier 2: pull request lifecycle events are recalculated through workflow_run.
check("workflow: recalculates when the recalc trigger completes",
      "workflow_run:" in wf and 'workflows: ["Verdict recalc"]' in wf)
check("workflow: the recalc trigger is watched on completion",
      "types: [completed]" in wf)
check("workflow: the resolve step reads the event, not github.sha",
      "--resolve-event" in wf and "--resolve-pr" not in wf)
check("workflow: the resolve step hands the head from the event to the publisher",
      "EVENT_HEAD" in wf and "--head \"$EVENT_HEAD\"" in wf)
# The group has to be the head, or one pull request's run cancels another's invalidation.
check("workflow: concurrency is keyed on the head, not on one pull request",
      "verdict-status-${{ github.event.workflow_run.head_sha" in wf)
check("workflow: the publisher is told every pull request the event named",
      "--prs \"$PRS\"" in wf)
check("workflow: the gate runs only when the event is about one pull request",
      "steps.resolve.outputs.count == '1'" in wf)

check("recalc trigger: exists as its own workflow", "name: Verdict recalc" in recalc)
for activity in ("opened", "reopened", "synchronize", "ready_for_review",
                 "converted_to_draft", "closed"):
    check("recalc trigger: covers %s" % activity, activity in recalc)
check("recalc trigger: is a pull_request workflow", "pull_request:" in recalc)
check("recalc trigger: holds no permissions", "permissions: {}" in recalc)
check("recalc trigger: never checks anything out", "actions/checkout" not in recalc)
check("recalc trigger: never writes a status", "statuses: write" not in recalc)
check("recalc trigger: puts no event value inside the command",
      "${{ github.event.number }}" in recalc and "PR_NUMBER: ${{ github.event.number }}" in recalc)

with open(os.path.join(ROOT, "ci/verdict-gate-guard.sh")) as f:
    guard = f.read()
check("guard: the recalc trigger is inside the enforcement boundary",
      ".github/workflows/verdict-recalc.yml" in guard, "not listed in ci/verdict-gate-guard.sh")


# --------------------------------------------------------------------------- #
# 8. The verdict schema: PR, BASE, MERGE-BASE and PACK are part of the approval
# --------------------------------------------------------------------------- #
def verdict_text(head, **over):
    """A verdict block, with any of its lines replaced, or dropped when set to None."""
    fields = {"VERDICT": "APPROVE", "PR": "186", "BASE": BASE_SHA, "HEAD": head,
              "MERGE-BASE": MERGE_BASE_SHA, "PACK": PACK_SHA, "FINDINGS": "none"}
    fields.update(over)
    body = ["```"] + ["%s: %s" % (k, v) for k, v in fields.items() if v is not None] + ["```"]
    body += ["", "- Model: Gemini 3.5 Flash Lite (`gemini-3.5-flash-lite`) through Google AI Studio."]
    return "\n".join(body)


def verdict_state(text, head=GOOD, pr=186):
    return chk.classify(chk.parse(text), head, scope_for(pr, head))[0]


check("schema: a verdict naming this pull request, base, merge base and pack is current",
      verdict_state(verdict_text(GOOD)) == "CURRENT")
for label, over in (("PR", {"PR": None}), ("BASE", {"BASE": None}),
                    ("MERGE-BASE", {"MERGE-BASE": None}), ("PACK", {"PACK": None})):
    check("schema: a verdict without %s cannot be read against a diff" % label,
          verdict_state(verdict_text(GOOD, **over)) == "INCOMPLETE")
check("schema: a verdict naming another pull request is stale",
      verdict_state(verdict_text(GOOD, PR="208")) == "STALE")
check("schema: a verdict naming a base that has moved is stale",
      verdict_state(verdict_text(GOOD, BASE="a" * 40)) == "STALE")
check("schema: a verdict naming a merge base that has moved is stale",
      verdict_state(verdict_text(GOOD, **{"MERGE-BASE": "b" * 40})) == "STALE")
check("schema: a verdict naming a different review pack is stale",
      verdict_state(verdict_text(GOOD, PACK="c" * 64)) == "STALE")
check("schema: the head still has to match as well",
      verdict_state(verdict_text(OTHER)) == "STALE")
check("schema: a rejection inside the right scope is still read",
      verdict_state(verdict_text(GOOD, VERDICT="REJECT")) == "CURRENT")
check("schema: a malformed pack line is not a pack",
      verdict_state(verdict_text(GOOD, PACK="f" * 63)) == "INCOMPLETE")
check("schema: a short base is not a base",
      verdict_state(verdict_text(GOOD, BASE="abc")) == "INCOMPLETE")

gh = FakeGitHub().add_pr(186, GOOD).approve(186, GOOD)
code, calls, written = run_gate(
    True, gh.api,
    scope_fn=lambda n: (_ for _ in ()).throw(chk.CheckError("the review pack could not be rendered")))
check("gate: a pack that cannot be rendered fails the gate closed", code == 1, "exit %r" % code)
check("gate: a pack that cannot be rendered publishes no status", gh.statuses == [])


print()
print("%d checks, %d failed" % (TOTAL[0], len(FAILED)))
sys.exit(1 if FAILED else 0)
