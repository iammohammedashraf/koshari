#!/usr/bin/env python3
"""Advisory freshness indicator for the Gemini exact-head verdict on a pull request.

Reads the pull request's current head and its complete comment history, and keeps
one sticky comment on the pull request in step with them.

This is not a required check and it gates nothing. It exists so that a person
about to merge can see whether the verdict they are reading belongs to the head
in front of them.

Security boundary, held by the workflow and by this script:

  * The workflow runs from the default branch definition. Pull request code is
    never checked out, built or executed; the only checkout is the default
    branch tip.
  * Nothing from the event payload or from a comment reaches a shell. This
    script never invokes one, and every value it writes is escaped first.
  * Only the automation's own sticky comment, identified by both its marker and
    the bot's own login, is ever edited.
  * Failures fail closed. A read that times out, is cut short, or cannot reach the
    end of the history reports UNVERIFIED and overwrites the status comment this
    workflow already has, so an earlier approval is never left standing as if it
    still applied. Nothing here reports a verdict it did not read.

Run locally with the same environment the workflow supplies, or through
ci/gemini-verdict-selftest.py, which exercises it against a fake GitHub.
"""
import http.client
import json
import os
import re
import socket
import sys
import urllib.error
import urllib.parse
import urllib.request
from datetime import datetime, timezone

API = os.environ.get("GITHUB_API_URL", "https://api.github.com")
TOKEN = os.environ.get("GITHUB_TOKEN", "")
REPO = os.environ.get("GITHUB_REPOSITORY", "")
SERVER = os.environ.get("GITHUB_SERVER_URL", "https://github.com")
RUN_ID = os.environ.get("GITHUB_RUN_ID", "")

STICKY_MARKER = "<!-- gemini-verdict-check:v1 -->"
STICKY_AUTHOR = os.environ.get("STICKY_AUTHOR", "github-actions[bot]")
ALLOWED_AUTHORS = [a.strip().lower() for a in os.environ.get("ALLOWED_AUTHORS", "").split(",") if a.strip()]
ALLOWED_MODELS = [m.strip() for m in os.environ.get("ALLOWED_MODELS", "").split(",") if m.strip()]
REQUEST_TIMEOUT = 20
MAX_PAGES = 10
PAGE_SIZE = 100
FINDINGS_LIMIT = 800

FENCE = re.compile(r"```[A-Za-z0-9_+-]*\r?\n(.*?)```", re.S)
KEYLINE = re.compile(
    r"^[ \t>*_#-]*\**\s*(VERDICT|HEAD|PR|BASE|MERGE-BASE|PACK|FINDINGS)\s*\**\s*:\s*(.*)$",
    re.I | re.M,
)
MODELLINE = re.compile(r"^[ \t>*_#-]*\**\s*Model\s*\**\s*:\s*(.+)$", re.I | re.M)
SHA40 = re.compile(r"^[0-9a-fA-F]{40}$")
SHA64 = re.compile(r"^[0-9a-fA-F]{64}$")


# --------------------------------------------------------------------------- #
# GitHub
# --------------------------------------------------------------------------- #
class ApiError(Exception):
    """A failure to reach GitHub, or to read what GitHub sent back.

    ``partial`` carries whatever had already been read when the failure happened,
    so a caller that must report UNVERIFIED can still find the existing status
    comment and overwrite it instead of leaving an old verdict in place.
    """

    def __init__(self, status, detail="", partial=None):
        super().__init__("HTTP %s %s" % (status, detail))
        self.status = status
        self.detail = detail
        self.partial = partial


class HistoryIncomplete(ApiError):
    """The comment history could not be read to the end, so no verdict is knowable."""

def api(method, path, payload=None):
    data = json.dumps(payload).encode("utf-8") if payload is not None else None
    req = urllib.request.Request(API + path, data=data, method=method, headers={
        "Accept": "application/vnd.github+json",
        "Authorization": "Bearer " + TOKEN,
        "X-GitHub-Api-Version": "2022-11-28",
        "User-Agent": "koshari-gemini-verdict-check",
        "Content-Type": "application/json",
    })
    try:
        with urllib.request.urlopen(req, timeout=REQUEST_TIMEOUT) as r:
            raw = r.read()
    except urllib.error.HTTPError as e:
        raise ApiError(e.code, e.read().decode("utf-8", "replace")[:200]) from None
    except urllib.error.URLError as e:
        raise ApiError(0, "the request failed (%s)" % str(e.reason)[:200]) from None
    except (socket.timeout, http.client.HTTPException, OSError) as e:
        # A socket timeout, a reset connection, or a read cut short inside r.read()
        # is not a URLError, so it used to escape this function entirely and end the
        # run with the previous verdict still showing on the pull request. It is a
        # failure to read, and it has to reach the caller as one.
        detail = "%s%s" % (type(e).__name__, (": " + str(e)) if str(e) else "")
        raise ApiError(0, "the response could not be read (%s)" % detail[:200]) from None
    if not raw.strip():
        # An empty body used to come back as None, and the next .get() on it raised an
        # AttributeError that fell into the advisory recovery path. No read expects an
        # empty response, so it is a failure to read like any other. A DELETE is the one
        # call whose 204 has no body, and its result is never used.
        if method == "DELETE":
            return None
        raise ApiError(0, "the response body was empty")
    try:
        return json.loads(raw.decode("utf-8"))
    except (UnicodeDecodeError, ValueError) as e:
        # A body cut short without an exception looks exactly like this.
        raise ApiError(0, "the response body was not readable JSON (%s)"
                       % type(e).__name__) from None

def list_comments(number):
    """Every comment on the pull request, or ApiError if that cannot be known.

    Whatever was read travels with the error, so a caller that must report
    UNVERIFIED still has the comments it needs to find the status comment.
    """
    out = []
    for page in range(1, MAX_PAGES + 1):
        try:
            batch = api("GET", "/repos/%s/issues/%d/comments?per_page=%d&page=%d"
                        % (REPO, number, PAGE_SIZE, page))
        except ApiError as e:
            raise ApiError(e.status, e.detail, partial=out) from None
        out.extend(batch)
        if len(batch) < PAGE_SIZE:
            return out
    raise HistoryIncomplete(0, "more than %d comments; the history was not read to the end, "
                            "so no verdict can be established" % (MAX_PAGES * PAGE_SIZE),
                            partial=out)

# --------------------------------------------------------------------------- #
# Verdict parsing
# --------------------------------------------------------------------------- #
def parse(body):
    """One comment body to fields, or None when it is not verdict-shaped."""
    body = body or ""
    block = None
    for m in FENCE.finditer(body):
        keys = {k.upper(): v.strip() for k, v in KEYLINE.findall(m.group(1))}
        if "VERDICT" in keys and "HEAD" in keys:
            block = (m, keys)
            break
    if block is None:
        return None
    m, keys = block
    out = {"verdict": None, "head": None, "pr": None, "base": None, "merge_base": None,
           "pack": None, "findings": None, "model": None, "model_id": None}

    inner = m.group(1).replace("\r\n", "\n")
    fm = re.search(r"^[ \t>*_#-]*\**\s*FINDINGS\s*\**\s*:\s*(.*)$", inner, re.I | re.M)
    if fm:
        tail = inner[fm.start():]
        out["findings"] = "\n".join([fm.group(1)] + tail.split("\n")[1:]).strip()

    mm = MODELLINE.search(body)
    if mm:
        line = mm.group(1).strip()
        out["model"] = line
        out["model_id"] = approved_model(line)

    v = (keys.get("VERDICT") or "").strip().upper()
    if v in ("APPROVE", "REJECT"):
        out["verdict"] = v
    h = (keys.get("HEAD") or "").strip().strip("`")
    if SHA40.match(h):
        out["head"] = h.lower()
    pr = (keys.get("PR") or "").strip().strip("`").lstrip("#")
    if pr.isdigit():
        out["pr"] = int(pr)
    for field, key, pattern in (("base", "BASE", SHA40),
                                ("merge_base", "MERGE-BASE", SHA40),
                                ("pack", "PACK", SHA64)):
        value = (keys.get(key) or "").strip().strip("`")
        if pattern.match(value):
            out[field] = value.lower()
    return out


OTHER_VENDORS = re.compile(r"chatgpt|gpt-|openai|claude|deepseek|grok|copilot", re.I)
GEMINI_NAME = re.compile(r"gemini[\s\-]+[0-9][0-9A-Za-z.\- ]*", re.I)
# Every distinct Gemini identifier on a Model line, normalised, so a line that names two
# of them can be rejected as a conflict rather than read as naming one.
GEMINI_IDENT = re.compile(r"gemini[\s\-]+[0-9][0-9A-Za-z.\-]*", re.I)


def _norm_model(text):
    """One normalised spelling, so `Gemini 3.5 Flash Lite` and `gemini-3.5-flash-lite` compare."""
    return re.sub(r"[\s\-]+", "-", (text or "").strip().lower())


def approved_model(line):
    """The approved model id this line names, or None.

    Two shapes are accepted, because both are records of the same thing:

      * the full form the procedure writes, display name, id and route together;
      * a line that names only the selector, the display name or the model id.

    What is not accepted is a line that names something else as well: another
    vendor, or a different Gemini model next to the approved id. Those are the
    shapes that used to smuggle an unapproved model past a substring test, and
    they still fail here.
    """
    if not line or OTHER_VENDORS.search(line):
        return None
    # A line naming two different Gemini selectors is not a record of one review. This is the
    # bypass CodeRabbit found on PR 181: with the allowlist configured, the hyphenated ids were
    # invisible to the old pattern, so "gemini-3.5-flash-lite gemini-3-pro" read as approved.
    tokens = {_norm_model(m.group(0)) for m in GEMINI_IDENT.finditer(line)}
    named = {_norm_model(m.group(0)) for m in GEMINI_NAME.finditer(line)}
    for entry in ALLOWED_MODELS:
        display, _, mid = entry.partition("|")
        display, mid = display.strip(), mid.strip()
        if not mid:
            continue
        has_id = re.search(r"(?<![0-9A-Za-z.\-])" + re.escape(mid) + r"(?![0-9A-Za-z.\-])", line, re.I)
        has_display = display.lower() in line.lower()
        if not (has_id or has_display):
            continue
        # Every Gemini identifier on the line has to be this model. The display-name form
        # contributes a shorter token of its own ("Gemini 3.5"), which is allowed only when the
        # full display name is on the line; anything else is a second model named next to the
        # approved one, which is the bypass CodeRabbit found on PR 181.
        extra = tokens - {_norm_model(mid)}
        if extra:
            shown_name = display.lower()
            if not (shown_name in line.lower() and all(_norm_model(mid).startswith(t) for t in tokens)):
                continue
        # Any other Gemini model named on the same line is a different claim.
        shown = _norm_model(display)
        if any(not (n.startswith(shown) or shown.startswith(n)) for n in named):
            continue
        return mid
    return None


def classify(c, head_sha, scope=None):
    if c["verdict"] is None:
        return "INVALID", "verdict word is not APPROVE or REJECT"
    if c["head"] is None:
        return "INCOMPLETE", "HEAD is not a full 40-character SHA"
    if c["findings"] is None:
        return "INCOMPLETE", "no FINDINGS section"
    if not c["model"]:
        return "INVALID", "no Model line"
    if not c["model_id"]:
        return "INVALID", "Model line is not the approved reviewer line"
    if None in (c["pr"], c["base"], c["merge_base"], c["pack"]):
        return ("INCOMPLETE",
                "verdict does not name PR, BASE, MERGE-BASE and PACK, so it cannot be read "
                "against one particular diff")
    if scope is not None:
        if c["pr"] != scope.get("pr"):
            return "STALE", ("verdict names pull request %s, this is #%s"
                              % (c["pr"], scope.get("pr")))
        if c["base"] != scope.get("base_sha"):
            return "STALE", "the base has moved since the verdict named it"
        if c["merge_base"] != scope.get("merge_base"):
            return "STALE", "the merge base has moved since the verdict named it"
        if c["pack"] != scope.get("pack"):
            return "STALE", "the verdict names a different review pack"
    return ("CURRENT" if c["head"] == head_sha else "STALE"), None


def evaluate(comments, head_sha, scope=None):
    """Classify every comment, then decide the status of the pull request."""
    candidates = []
    for c in comments:
        body = c.get("body") or ""
        author = ((c.get("user") or {}).get("login") or "").lower()
        if STICKY_MARKER in body and author == STICKY_AUTHOR:
            continue  # our own status comment, not a verdict
        p = parse(body)
        if p is None:
            continue
        state, reason = classify(p, head_sha, scope)
        if author not in ALLOWED_AUTHORS:
            state, reason = "INVALID", "author %s is not on the allowlist" % (author or "(unknown)")
        candidates.append({
            "id": c.get("id"),
            "author": author,
            "created": c.get("created_at") or "",
            "updated": c.get("updated_at") or "",
            "verdict": p["verdict"],
            "head": p["head"],
            "pr": p["pr"],
            "base": p["base"],
            "merge_base": p["merge_base"],
            "pack": p["pack"],
            "findings": p["findings"],
            "model": p["model"],
            "state": state,
            "reason": reason,
            "url": c.get("html_url") or "",
        })
    candidates.sort(key=lambda c: (c["created"], c["id"] or 0))
    return candidates, decide(candidates)


def decide(candidates):
    current = [c for c in candidates if c["state"] == "CURRENT"]
    if current:
        latest = current[-1]
        edited_after = [c for c in current[:-1]
                        if c["updated"] and latest["created"] and c["updated"] > latest["created"]]
        if edited_after:
            return "CONFLICT", "an earlier verdict was edited after the latest one was posted", latest
        if latest["verdict"] == "REJECT":
            return "CURRENT REJECTION", "the latest valid verdict at this head is a rejection", latest
        return "CURRENT APPROVAL", "the latest valid verdict at this head is an approval", latest
    if any(c["state"] == "STALE" for c in candidates):
        return "STALE", "verdicts exist, none for the current head", None
    if candidates:
        last = candidates[-1]
        return last["state"], last["reason"], None
    return "PENDING", "no verdict comment on this pull request yet", None


# --------------------------------------------------------------------------- #
# Reporting
# --------------------------------------------------------------------------- #
def esc(s, limit=200):
    s = str(s)
    s = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    s = s.replace("|", "\\|").replace("`", "'")
    s = re.sub(r"[\x00-\x1f]", " ", s)
    return s[:limit]


def findings_block(findings):
    text = (findings or "").strip()
    if text.lower().strip(".") in ("none", "no findings", ""):
        return "none"
    text = text.replace("```", "'''")
    if len(text) > FINDINGS_LIMIT:
        text = text[:FINDINGS_LIMIT].rstrip() + "\n(truncated)"
    return "```\n%s\n```" % text


def sticky_body(number, pr, status, note, latest, candidates, now):
    head = esc(pr["head"]["sha"], 40)
    state = "merged" if pr.get("merged") else esc(pr.get("state") or "open", 20)
    lines = [
        STICKY_MARKER,
        "### Gemini verdict check: %s (as of %s)" % (status, now),
        "",
        "**Advisory only.** This comment is a freshness indicator for the Gemini exact-head",
        "verdict. It is not a required check, it is not a merge gate, and it cannot block or",
        "allow a merge. The gate is unchanged: the required CI checks plus an explicit Gemini",
        "APPROVE on the exact final head commit.",
        "",
        "**Freshness.** This comment is recalculated on a pull request conversation comment",
        "(the `issue_comment` event): posted, edited or deleted. An inline review comment or a",
        "review submission does not trigger it. It reports the head it reads when the run executes,",
        "which can be later than the comment if a push lands in between, and a push that no",
        "conversation comment has followed does not move it, so the CURRENT in the heading",
        "means current at the moment checked, not current now. Read the Current head and Checked",
        "rows the same way. A new conversation comment recalculates it against the head the pull",
        "request actually has at that point.",
        "",
        "| | |",
        "| --- | --- |",
        "| Pull request | #%d (%s) |" % (number, state),
        "| Current head | `%s` |" % head,
        "| Status | **%s**, %s |" % (status, esc(note, 160)),
    ]
    if latest:
        lines.append("| Latest verdict here | %s by %s, %s |"
                     % (esc(latest["verdict"]), esc(latest["author"], 60), esc(latest["created"], 40)))
        has_findings = findings_block(latest["findings"]) != "none"
        lines.append("| Findings | %s |" % ("present, quoted below" if has_findings else "none"))
    if RUN_ID:
        lines.append("| Checked | %s, [run %s](%s/%s/actions/runs/%s) |"
                     % (now, esc(RUN_ID, 40), SERVER, REPO, esc(RUN_ID, 40)))
    else:
        lines.append("| Checked | %s |" % now)

    if latest and findings_block(latest["findings"]) != "none":
        lines += ["", "Findings from the latest verdict at this head:", "",
                  findings_block(latest["findings"])]

    others = [c for c in candidates if c is not latest]
    if others:
        lines += ["", "Other verdict comments seen:", "",
                  "| Comment | Author | Verdict | Head named | State |",
                  "| --- | --- | --- | --- | --- |"]
        for c in others[-8:]:
            lines.append("| %s | %s | %s | `%s` | %s |"
                         % (esc(c["id"], 20), esc(c["author"], 60),
                            esc(c["verdict"] or "-", 10), esc(c["head"] or "-", 40), esc(c["state"], 20)))
    lines += [
        "",
        "**Who may post a verdict.** The authorised transcriber is also the repository owner",
        "and the pull request author. The allowlist therefore establishes who is authorised to",
        "post a verdict; it cannot establish that Gemini actually produced that verdict. This",
        "comment records an attestation. It is not independent attestation and not verified",
        "provenance.",
        "",
        "*Written and maintained by the Gemini verdict check workflow. Editing this comment does",
        "not change the verdict it reports; it is overwritten on the next recalculation.*",
    ]
    return "\n".join(lines) + "\n"


def write_summary(text):
    path = os.environ.get("GITHUB_STEP_SUMMARY")
    if path:
        with open(path, "a") as f:
            f.write(text)
    sys.stdout.write(text)


def locate_sticky(number, partial=None):
    """The existing status comment, from what was already read when possible."""
    if partial:
        return pick_sticky(partial)
    try:
        sticky = pick_sticky(list_comments(number))
        if sticky:
            return sticky
    except ApiError:
        pass
    try:
        first = api("GET", "/repos/%s/issues/%d/comments?per_page=%d&page=1"
                    % (REPO, number, PAGE_SIZE))
        return pick_sticky(first or [])
    except ApiError:
        return None


def report_error(number, message, partial=None):
    body = ("%s\n### Gemini verdict check: UNVERIFIED\n\n%s\n\n"
            "No verdict was evaluated. Any verdict an earlier comment from this workflow shows\n"
            "is no longer asserted for the current head. This is an advisory comment and\n"
            "nothing is blocked.\n" % (STICKY_MARKER, message))
    sticky = locate_sticky(number, partial)
    if sticky:
        try:
            api("PATCH", "/repos/%s/issues/comments/%s" % (REPO, sticky["id"]), {"body": body})
            return "the existing status comment now says UNVERIFIED"
        except ApiError:
            pass
    try:
        api("POST", "/repos/%s/issues/%d/comments" % (REPO, number), {"body": body})
        return "a status comment saying UNVERIFIED was posted"
    except ApiError as e:
        return "the status comment could not be updated (%s)" % e

def pick_sticky(comments):
    stickies = [c for c in comments
                if STICKY_MARKER in (c.get("body") or "")
                and ((c.get("user") or {}).get("login") or "") == STICKY_AUTHOR]
    if not stickies:
        return None
    stickies.sort(key=lambda c: c.get("id") or 0)
    return stickies[-1]


def drop_duplicates(comments, keep):
    removed = 0
    for c in comments:
        if c is keep:
            continue
        if STICKY_MARKER in (c.get("body") or "") and \
                ((c.get("user") or {}).get("login") or "") == STICKY_AUTHOR:
            try:
                api("DELETE", "/repos/%s/issues/comments/%s" % (REPO, c["id"]))
                removed += 1
            except ApiError:
                pass
    return removed


# --------------------------------------------------------------------------- #
# Main
# --------------------------------------------------------------------------- #
def pr_number(event_name, event):
    if event_name in ("pull_request", "pull_request_target"):
        pr = event.get("pull_request") or {}
        return pr.get("number")
    issue = event.get("issue") or {}
    if issue.get("pull_request"):
        return issue.get("number")
    return None


class CheckError(Exception):
    """The check cannot proceed, for a reason that is not an API failure."""

    def __init__(self, message, partial=None):
        super().__init__(message)
        self.partial = partial


def write_head_file(path, head_sha):
    """Record the head this run established a verdict against, for the status publisher."""
    if not path:
        return
    try:
        with open(path, "w") as f:
            f.write(head_sha or "")
    except OSError as e:
        raise CheckError("the verified head could not be recorded for the status publisher "
                         "(%s)" % type(e).__name__) from None


def review_scope(number):
    """The scope a verdict has to name to count for this pull request, right now.

    The pack is rendered by ci/review-pack.py from the default branch, against the
    pull request's current base tip, head and merge base. A pack that cannot be
    rendered in full raises, so a scope is never half established.
    """
    import importlib.util
    path = os.path.join(os.path.dirname(os.path.abspath(__file__)), "review-pack.py")
    spec = importlib.util.spec_from_file_location("review_pack", path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    try:
        result = module.build(REPO, number)
    except module.PackError as e:
        raise CheckError("the review pack for #%d could not be rendered (%s), so no verdict can "
                         "be read against it." % (number, e))
    return {"pr": number, "base_sha": result["base_sha"], "head_sha": result["head_sha"],
            "merge_base": result["merge_base"], "pack": result["sha256"]}


def write_scope_file(path, scope):
    """Record the scope this run verified, for the publisher that writes the status."""
    if not path:
        return
    try:
        with open(path, "w") as f:
            json.dump(scope, f, sort_keys=True)
    except OSError as e:
        raise CheckError("the verified scope could not be recorded for the status publisher "
                         "(%s)" % type(e).__name__) from None


def gate(number, head_file=None, scope_file=None):
    """Require a current approval on this pull request's head. Exit 0 only when one exists.

    This is the gate the advisory status comment never was: it writes nothing, it
    reads the same comments the status comment reads, and it fails closed. Any
    state other than a current approval at the head is a failure, including a
    current rejection, a verdict naming another head, an invalid verdict and a
    history it could not read to the end.
    """
    try:
        pr = api("GET", "/repos/%s/pulls/%d" % (REPO, number))
        comments = list_comments(number)
        head_sha = ((pr.get("head") or {}).get("sha") or "").lower()
        if not SHA40.match(head_sha):
            raise CheckError("the pull request's head could not be read as a full commit SHA.",
                             partial=comments)
        write_head_file(head_file, head_sha)
        scope = review_scope(number)
        if scope["head_sha"] != head_sha:
            raise CheckError("the review pack was rendered for head %s while the pull request's "
                             "head is %s." % (scope["head_sha"], head_sha), partial=comments)
        write_scope_file(scope_file, scope)
        candidates, (status, note, latest) = evaluate(comments, head_sha, scope)
    except (ApiError, CheckError) as e:
        detail = ("GitHub returned %s." % e) if isinstance(e, ApiError) else str(e)
        write_summary("Verdict gate: FAIL for #%s. %s No verdict can be established, so the "
                      "gate fails closed.\n" % (number, detail))
        return 1
    if status == "CURRENT APPROVAL":
        write_summary("Verdict gate: PASS for #%s at head %s. A current approval names this "
                      "head: comment %s by %s.\n"
                      % (number, head_sha, (latest or {}).get("id"), (latest or {}).get("author")))
        return 0
    write_summary("Verdict gate: FAIL for #%s at head %s. %s. %s\n"
                  % (number, head_sha, status, note))
    return 1


def main():
    number = None
    try:
        event_name = os.environ.get("GITHUB_EVENT_NAME", "")
        with open(os.environ["GITHUB_EVENT_PATH"]) as f:
            event = json.load(f)
        # A workflow_dispatch carries no pull request in its payload, so the run names one.
        override = (os.environ.get("PR_NUMBER") or "").strip()
        number = int(override) if override.isdigit() else pr_number(event_name, event)
        if number is None:
            write_summary("Gemini verdict check: not applicable (the event is not on a pull request).\n")
            return 0 if "--gate" not in sys.argv[1:] else 1
        if "--gate" in sys.argv[1:]:
            return gate(number, head_file=arg_value("--head-file"),
                        scope_file=arg_value("--scope-file"))
        return recalculate(number)
    except (ApiError, CheckError) as e:
        if "--gate" in sys.argv[1:]:
            return gate_failed_closed(e, number)
        if number is None:
            write_summary("Gemini verdict check: UNVERIFIED. The event could not be read (%s).\n" % e)
            return 0
        detail = ("GitHub returned %s." % e) if isinstance(e, ApiError) else str(e)
        return unverified(number, detail, getattr(e, "partial", None))
    except Exception as e:  # noqa: BLE001 - a crash must not leave an old verdict standing
        if "--gate" in sys.argv[1:]:
            return gate_failed_closed(e, number)
        if number is None:
            write_summary("Gemini verdict check: UNVERIFIED. The check failed unexpectedly (%s).\n"
                          % type(e).__name__)
            return 0
        return unverified(number, "the check failed unexpectedly (%s)." % type(e).__name__, None)


def gate_failed_closed(e, number):
    """Gate mode: any failure is a failed gate, and a failed gate writes no comment.

    The advisory mode reports UNVERIFIED by writing a comment. Gate mode must not: it
    publishes a commit status and nothing else, so a failure here is exit 1 with the
    reason in the run summary. This is the CodeRabbit finding on PR 181 - a gate that
    recovered into the advisory path could exit 0 with no verdict, and would write a
    comment it has no business writing.
    """
    detail = ("GitHub returned %s." % e) if isinstance(e, ApiError) else \
             ("%s" % e if isinstance(e, CheckError) else
              "the check failed unexpectedly (%s)." % type(e).__name__)
    write_summary("Verdict gate: FAIL for #%s. %s No verdict can be established, so the gate "
                  "fails closed and writes nothing.\n" % (number, detail))
    return 1


def arg_value(flag):
    """The value after a `--flag value` pair, or None."""
    argv = sys.argv[1:]
    if flag in argv:
        i = argv.index(flag)
        if i + 1 < len(argv):
            return argv[i + 1]
    return None


def unverified(number, detail, partial=None):
    """Report UNVERIFIED wherever the write is still possible, then say what happened."""
    outcome = report_error(number, detail, partial)
    write_summary("Gemini verdict check: UNVERIFIED for #%s. %s %s\n" % (number, detail, outcome))
    return 0


def recalculate(number):
    pr = api("GET", "/repos/%s/pulls/%d" % (REPO, number))
    comments = list_comments(number)

    head_sha = ((pr.get("head") or {}).get("sha") or "").lower()
    if not SHA40.match(head_sha):
        raise CheckError("the pull request's head could not be read as a full commit SHA.",
                         partial=comments)

    scope = review_scope(number)
    if scope["head_sha"] != head_sha:
        raise CheckError("the review pack was rendered for head %s while the pull request's "
                         "head is %s." % (scope["head_sha"], head_sha), partial=comments)
    candidates, (status, note, latest) = evaluate(comments, head_sha, scope)
    now = datetime.now(timezone.utc).strftime("%Y-%m-%d %H:%M UTC")
    body = sticky_body(number, pr, status, note, latest, candidates, now)

    sticky = pick_sticky(comments)
    action = "unchanged"
    try:
        if sticky:
            api("PATCH", "/repos/%s/issues/comments/%s" % (REPO, sticky["id"]), {"body": body})
            action = "updated"
            extra = drop_duplicates(comments, sticky)
            if extra:
                action += ", %d duplicate(s) removed" % extra
        else:
            api("POST", "/repos/%s/issues/%d/comments" % (REPO, number), {"body": body})
            action = "created"
    except ApiError as e:
        # The verdict was decided but could not be written. Report UNVERIFIED through
        # the other route rather than leaving the previous verdict standing.
        outcome = report_error(number, "the status comment could not be written (%s)." % e, comments)
        write_summary("Gemini verdict check: %s for #%s, but the status comment could not be "
                      "written (%s). %s Nothing is blocked.\n" % (status, number, e, outcome))
        return 0

    write_summary("Gemini verdict check: %s for #%s at head %s; status comment %s.\n"
                  % (status, number, head_sha, action))
    return 0


if __name__ == "__main__":
    sys.exit(main())

