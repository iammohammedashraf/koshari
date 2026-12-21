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
  * A write can land and still come back as a failure: the request reaches GitHub, the
    comment is created or replaced, and the response is lost. The recovery path re-reads
    the history before it decides what to report, so a status comment that was written is
    not overwritten with UNVERIFIED from a snapshot taken before it (issue 120, item 19).

What the verdict has to name, and what that is checked against

A verdict used to name one thing: the head commit. A verdict belongs to a commit, and a
pull request's scope is not its head alone. The same head reviewed against a different
base, or against a base that has since been rewritten, is a different change. So the
block carries the scope too, and every field is checked against what the pull request
says now:

  * HEAD         the full 40-character head, as before.
  * BASE         the commit the pull request's target branch was at when the pack was
                 built. It has to be a commit the base branch still contains.
  * MERGE-BASE   the merge base of BASE and HEAD, which is what the diff was built from.
                 It has to equal the merge base of the live base and the head.
  * DIFF-SHA256  the identity of the change set the reviewer read (see diff_identity).
                 It has to equal the identity recomputed from the live base and head.

The last two are what make the base scope auditable rather than asserted: both are
recomputed here from the live base, so a verdict written against another base, another
merge base or another change set is not current, whatever its head says. BASE is allowed
to be older than the base branch tip, because an unrelated commit on the base does not
change what was reviewed; it is not allowed to be a commit the branch does not contain.

What this does not prove: that the text pasted into the review chat was the diff this
identity describes. The identity binds the change set the verdict names, not the paste.

Run locally with the same environment the workflow supplies, or through
ci/gemini-verdict-selftest.py, which exercises it against a fake GitHub.
"""
import hashlib
import http.client
import json
import os
import re
import socket
import sys
import time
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
# The key names, matched against one line with its decoration already stripped (issue 120, item 18).
# The previous pattern described the decoration with three quantifiers that could all match the same
# characters, so a line of spaces or asterisks that never reached a key made it backtrack, and the
# cost grew faster than the line did. The accepted forms are unchanged: decoration from the set
# space, tab, ">", "*", "_", "#", "-"; an optional run of asterisks; optional spaces and tabs; the
# key in either spelling; optional asterisks; a colon; the value.
KEYLINE = re.compile(r"^(VERDICT|HEAD|BASE|MERGE-BASE|MERGE BASE|"
                     r"DIFF-SHA256|DIFF SHA256|FINDINGS|PLATFORM)\s*\**\s*:\s*(.*)$", re.I)
MODELLINE = re.compile(r"^Model\s*\**\s*:\s*(.+)$", re.I)
KEY_DECORATION = " \t>*_#-"


def undecorated(line):
    """One line with a verdict block's leading decoration removed, in linear time."""
    i = 0
    n = len(line)
    while i < n and line[i] in KEY_DECORATION:
        i += 1
    while i < n and line[i] == "*":
        i += 1
    while i < n and line[i] in " \t":
        i += 1
    return line[i:]


def key_lines(inner):
    """(line index, offset, key, value) for every key line in a fenced block, scanned line by line."""
    lines = inner.replace("\r\n", "\n").split("\n")
    out = []
    offset = 0
    for index, line in enumerate(lines):
        m = KEYLINE.match(undecorated(line))
        if m:
            out.append((index, offset, m.group(1), m.group(2)))
        offset += len(line) + 1
    return lines, out


# The operator's run line, outside the verdict block: `RUN: <model id as the run settings show it>`.
RUN_LINE = re.compile(r"^[ \t]*(?:[-*][ \t]*)?(?:\*\*)?RUN(?:\*\*)?[ \t]*:[ \t]*(.+)$", re.I | re.M)


def model_line(body):
    """The first model line in a comment body, or None."""
    for line in (body or "").replace("\r\n", "\n").split("\n"):
        m = MODELLINE.match(undecorated(line))
        if m:
            return m
    return None
SHA40 = re.compile(r"^[0-9a-fA-F]{40}$")
SHA256 = re.compile(r"^[0-9a-f]{64}$")
# One comparison reports at most 300 files and does not say when it truncated, so a change
# set at that size has no identity this script can stand behind. It fails closed instead.
MAX_DIFF_FILES = 300
# The ancestry of a base a verdict names costs one API request, and a comment can name any base.
# Only verdicts that could decide the status are looked up, each distinct base once, within this
# many requests and this many seconds. What is not looked up is not established, and a status
# that depends on something not established is UNVERIFIED (issue 233).
MAX_ANCESTRY_LOOKUPS = 6
ANCESTRY_BUDGET_SECONDS = 60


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

def api(method, path, payload=None, timeout=None):
    data = json.dumps(payload).encode("utf-8") if payload is not None else None
    req = urllib.request.Request(API + path, data=data, method=method, headers={
        "Accept": "application/vnd.github+json",
        "Authorization": "Bearer " + TOKEN,
        "X-GitHub-Api-Version": "2022-11-28",
        "User-Agent": "koshari-gemini-verdict-check",
        "Content-Type": "application/json",
    })
    try:
        with urllib.request.urlopen(req, timeout=timeout or REQUEST_TIMEOUT) as r:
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
        _, found = key_lines(m.group(1))
        keys = {k.upper().replace(" ", "-"): v.strip() for _, _, k, v in found}
        if "VERDICT" in keys and "HEAD" in keys:
            block = (m, keys)
            break
    if block is None:
        return None
    m, keys = block
    out = {"verdict": None, "head": None, "base": None, "merge_base": None,
           "diff_sha": None, "findings": None, "model": None, "model_id": None,
           "platform": None, "platform_id": None, "run": None, "run_id": None}

    # The operator's own statement of the configuration the review ran under. It is written
    # outside the fenced block, in the same comment, and read from the body with the fenced
    # blocks removed: a line inside the block is the reviewer's answer form, and the reviewer
    # does not reliably know which model served it. The operator does, because the run
    # settings are on their screen.
    outside = FENCE.sub("\n", body)
    rm = RUN_LINE.search(outside)
    if rm:
        run = rm.group(1).strip().strip("`").strip()
        if run:
            out["run"] = run
            out["run_id"] = approved_model(run)

    inner = m.group(1).replace("\r\n", "\n")
    lines, found = key_lines(inner)
    fm = next((entry for entry in found if entry[2].upper().replace(" ", "-") == "FINDINGS"), None)
    if fm is not None:
        index, _, _, value = fm
        out["findings"] = "\n".join([value] + lines[index + 1:]).strip()

    # The platform's own statement of which model served the run, copied from the run record and
    # the response header. This is what the gate checks; the Model line is the reviewer's
    # declaration and is recorded beside it.
    pl = (keys.get("PLATFORM") or "").strip().strip("`")
    if pl:
        out["platform"] = pl
        out["platform_id"] = approved_model(pl)

    mm = model_line(body)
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
    b = (keys.get("BASE") or "").strip().strip("`")
    if SHA40.match(b):
        out["base"] = b.lower()
    mb = (keys.get("MERGE-BASE") or "").strip().strip("`")
    if SHA40.match(mb):
        out["merge_base"] = mb.lower()
    d = (keys.get("DIFF-SHA256") or "").strip().strip("`").lower()
    if d.startswith("sha256:"):
        d = d[len("sha256:"):]
    if SHA256.match(d):
        out["diff_sha"] = d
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


PLATFORM_RULE_EFFECTIVE = datetime(2026, 12, 19, 22, tzinfo=timezone.utc)

# D-101: from this instant the reviewer's own PLATFORM and Model lines decide nothing, and the
# operator's RUN line outside the block names the configuration. The reviewer cannot establish
# which model served it - four passes on one head produced four different self-reports while the
# run settings stayed on one approved model - and the operator can. The check moves from the
# weaker source to the stronger one; it is not removed.
RUN_RULE_EFFECTIVE = datetime(2026, 12, 21, 18, 0, tzinfo=timezone.utc)


def _effective(created_at, instant):
    """Whether a verdict's trusted creation time is at or after `instant`.

    Unknown or malformed creation times take the newer, fail-closed rule.
    """
    if not created_at:
        return True
    try:
        created = datetime.fromisoformat(created_at.replace("Z", "+00:00"))
        if created.tzinfo is None:
            return True
        return created.astimezone(timezone.utc) >= instant
    except (TypeError, ValueError, OverflowError):
        return True


def _platform_rule_applies(created_at):
    return _effective(created_at, PLATFORM_RULE_EFFECTIVE)


def _run_rule_applies(created_at):
    return _effective(created_at, RUN_RULE_EFFECTIVE)


def classify(c, head_sha, created_at=None):
    if c["verdict"] is None:
        return "INVALID", "verdict word is not APPROVE or REJECT"
    if c["head"] is None:
        return "INCOMPLETE", "HEAD is not a full 40-character SHA"
    # A verdict that names no base, merge base or diff identity says nothing about the scope
    # it was written against, so it cannot be read as current. Verdicts posted before these
    # fields existed land here: evidence for the head they name, and for nothing else.
    if c["base"] is None:
        return "INCOMPLETE", "no BASE line naming the target base commit"
    if c["merge_base"] is None:
        return "INCOMPLETE", "no MERGE-BASE line naming the commit the diff was built from"
    if c["diff_sha"] is None:
        return "INCOMPLETE", "no DIFF-SHA256 line naming the change set the reviewer read"
    if c["findings"] is None:
        return "INCOMPLETE", "no FINDINGS section"
    if _run_rule_applies(created_at):
        # D-101: the reviewer's PLATFORM and Model lines are recorded and decide nothing. What
        # the gate reads is the operator's RUN line, written outside the block beside the run
        # settings screenshot.
        if not c.get("run"):
            return "INVALID", ("no RUN line outside the block stating the model the run settings "
                              "showed, for a verdict created on or after 2026-12-21T18:00:00Z")
        if not c.get("run_id"):
            return "INVALID", "RUN line does not name an approved reviewer"
        return ("CURRENT" if c["head"] == head_sha else "STALE"), None
    if not c["model"]:
        return "INVALID", "no Model line"
    if _platform_rule_applies(created_at):
        if not c["platform"]:
            return "INVALID", "no PLATFORM line for a verdict created on or after 2026-12-19T22:00:00Z"
        if not c["platform_id"]:
            return "INVALID", "PLATFORM line does not name an approved reviewer route"
    elif not c["model_id"]:
        return "INVALID", "pre-2026-12-20-Africa/Cairo verdict does not name an approved Model"
    return ("CURRENT" if c["head"] == head_sha else "STALE"), None


# --------------------------------------------------------------------------- #
# The scope a verdict was written against
# --------------------------------------------------------------------------- #
def short(sha):
    """A commit SHA cut to the length a status description and a comment table can hold."""
    return sha[:12] if isinstance(sha, str) and len(sha) >= 12 else (sha or "unknown")


def diff_identity(comparison):
    """The identity of one change set: a SHA-256 over the files it touches.

    `comparison` is GitHub's compare response for the merge base to the head, so its
    files are the diff the reviewer was given. Each file contributes its name, its
    status, its line counts, its blob sha and the name it had before a rename, sorted by
    name, so two comparisons of the same change agree byte for byte and any change to the
    set changes the digest.

    What it identifies is the change set, not the bytes pasted into the review chat. That
    is the honest limit: it shows the verdict was written against this change set and no
    other, and it does not show the reviewer read every line of it.

    A comparison reports at most 300 files and does not say when it truncated, so a change
    set at that size has no identity this function can stand behind: it raises rather than
    returning a digest over a list it cannot know is whole.
    """
    files = comparison.get("files")
    if files is None:
        files = []
    if not isinstance(files, list):
        raise CheckError("the comparison's file list was not a list")
    if len(files) >= MAX_DIFF_FILES:
        raise CheckError("the change set has at least %d files, which is more than one "
                         "comparison reports, so its identity cannot be established"
                         % MAX_DIFF_FILES)
    rows = []
    for f in sorted(files, key=lambda x: ((x.get("filename") or ""),
                                          (x.get("previous_filename") or ""))):
        rows.append("\0".join([
            f.get("filename") or "",
            f.get("status") or "",
            str(f.get("additions")) if f.get("additions") is not None else "",
            str(f.get("deletions")) if f.get("deletions") is not None else "",
            f.get("sha") or "",
            f.get("previous_filename") or "",
        ]))
    return hashlib.sha256("\n".join(rows).encode("utf-8")).hexdigest()


def base_on_branch(base, live_base, api_fn=None, timeout=None):
    """Whether `base` is on the base branch's history as it stands at `live_base`.

    An unrelated commit landing on the base branch does not change what a review covered,
    so the base a verdict names is allowed to be older than the tip. It is not allowed to
    be a commit the branch does not contain: that is a force-push, a rebase, or a verdict
    written against another branch, and none of them describes this pull request's scope.
    """
    if not SHA40.match(base or "") or not SHA40.match(live_base or ""):
        return False
    if base.lower() == live_base.lower():
        return True
    cmp = (api_fn or api)("GET", "/repos/%s/compare/%s...%s" % (REPO, base, live_base),
                          timeout=timeout)
    return cmp.get("status") in ("ahead", "identical")


def read_scope(pr, api_fn=None):
    """The base, merge base and diff identity the pull request has now.

    Raises CheckError when any of them cannot be established. A scope that cannot be read
    is not a scope that matches.
    """
    head = ((pr.get("head") or {}).get("sha") or "").lower()
    base = ((pr.get("base") or {}).get("sha") or "").lower()
    if not SHA40.match(head):
        raise CheckError("the pull request's head could not be read as a full commit SHA")
    if not SHA40.match(base):
        raise CheckError("the pull request's base could not be read as a full commit SHA")
    cmp = (api_fn or api)("GET", "/repos/%s/compare/%s...%s" % (REPO, base, head))
    merge_base = ((cmp.get("merge_base_commit") or {}).get("sha") or "").lower()
    if not SHA40.match(merge_base):
        raise CheckError("the merge base of the base and the head could not be read")
    scoped = (api_fn or api)("GET", "/repos/%s/compare/%s...%s" % (REPO, merge_base, head))
    return {"head": head, "base": base, "merge_base": merge_base,
            "diff_sha": diff_identity(scoped), "ancestors": {}}


def live_scope(pr, comments, api_fn=None, clock=None):
    """read_scope, plus whether each base a verdict names is on the base branch.

    A base is looked up only for a verdict that could be shown as an approval: written by an
    author who may write verdicts, complete, naming this head, and not a rejection (a rejection
    is honoured whatever its scope, see evaluate). Each distinct base is looked up
    once, within MAX_ANCESTRY_LOOKUPS requests and ANCESTRY_BUDGET_SECONDS. A lookup that fails,
    or that the budget does not allow, records None: not established. None is never read as
    "not on the branch", because that would let a rejection be dropped as stale on the strength
    of a failed request and leave an older approval standing (issue 233).
    """
    live = read_scope(pr, api_fn=api_fn)
    head_sha = ((pr.get("head") or {}).get("sha") or "").lower()
    now = clock or time.monotonic
    deadline = now() + ANCESTRY_BUDGET_SECONDS
    lookups = 0
    for c in comments or []:
        body = c.get("body") or ""
        author = ((c.get("user") or {}).get("login") or "").lower()
        if author not in ALLOWED_AUTHORS or (STICKY_MARKER in body and author == STICKY_AUTHOR):
            continue
        p = parse(body)
        if (p is None or classify(p, head_sha, c.get("created_at"))[0] != "CURRENT"
                or p["verdict"] == "REJECT"):
            continue  # a rejection is not placed by its scope, so its base is never looked up
        base = p["base"]
        if base in live["ancestors"]:
            continue
        if base.lower() == live["base"].lower():
            live["ancestors"][base] = True
            continue
        # Each request is given only the time the budget has left as its socket timeout, and the
        # answer is kept only when the clock is still inside the deadline. A read that keeps
        # making progress can still run past the deadline, so the sixty seconds bound what counts
        # and not how long a request may run; a late answer is discarded, never counted
        # (CodeRabbit on PR 234, and the audit of 8 December 2026).
        remaining = deadline - now()
        if lookups >= MAX_ANCESTRY_LOOKUPS or remaining <= 0:
            live["ancestors"][base] = None
            continue
        lookups += 1
        try:
            found = base_on_branch(base, live["base"], api_fn=api_fn, timeout=remaining)
        except ApiError:
            found = None
        # An answer that arrives after the deadline is not established either, whichever way it
        # would have gone (CodeRabbit on PR 234).
        live["ancestors"][base] = found if now() < deadline else None
    return live


def scope_problem(c, live):
    """(state, reason) when the verdict's recorded scope is not the live scope, else None.

    Pure, so the matrix is testable without a network. `live` is what the pull request and
    its base say now: the base tip, the merge base of that base and the head, the identity
    of that change set, and for each base a verdict names whether it is on the branch.
    """
    if live is None:
        return None
    on_branch = live["ancestors"].get(c["base"])
    if on_branch is None:
        # Not established is not the same as established to be wrong. A verdict whose base could
        # not be placed is neither current nor shown stale, and the status that depends on it
        # cannot be decided: decide() reports UNVERIFIED instead of letting another verdict win.
        return "UNVERIFIED", ("whether the base it names (%s) is on the base branch could not "
                              "be established" % short(c["base"]))
    if on_branch is not True:
        return "STALE SCOPE", ("the base it names (%s) is not on the base branch"
                               % short(c["base"]))
    if c["merge_base"] != live["merge_base"]:
        return "STALE SCOPE", ("its merge base (%s) is not the merge base of the live base (%s)"
                               % (short(c["merge_base"]), short(live["merge_base"])))
    if c["diff_sha"] != live["diff_sha"]:
        return "STALE SCOPE", ("the change set it names is not the change set against the "
                               "live base")
    return None


def evaluate(comments, head_sha, live=None):
    """Classify every comment, then decide the status of the pull request.

    `live` is the scope the pull request has now (see read_scope). When it is supplied, a
    verdict that names this head is also required to name this scope; without it only the
    head is compared, which is all the parser alone can do.
    """
    candidates = []
    for c in comments:
        body = c.get("body") or ""
        author = ((c.get("user") or {}).get("login") or "").lower()
        if STICKY_MARKER in body and author == STICKY_AUTHOR:
            continue  # our own status comment, not a verdict
        p = parse(body)
        if p is None:
            continue
        state, reason = classify(p, head_sha, c.get("created_at"))
        # A rejection is never dropped for its scope. It can only make the status more
        # restrictive, so honouring one written against another base costs a fresh review, and
        # dropping one leaves an approval standing that somebody had already withdrawn.
        if state == "CURRENT" and p["verdict"] != "REJECT":
            problem = scope_problem(p, live)
            if problem is not None:
                state, reason = problem
        if author not in ALLOWED_AUTHORS:
            state, reason = "INVALID", "author %s is not on the allowlist" % (author or "(unknown)")
        candidates.append({
            "id": c.get("id"),
            "author": author,
            "created": c.get("created_at") or "",
            "updated": c.get("updated_at") or "",
            "verdict": p["verdict"],
            "head": p["head"],
            "base": p["base"],
            "merge_base": p["merge_base"],
            "diff_sha": p["diff_sha"],
            "findings": p["findings"],
            "model": p["model"],
            "platform": p["platform"],
            "run": p.get("run"),
            "state": state,
            "reason": reason,
            "url": c.get("html_url") or "",
        })
    candidates.sort(key=lambda c: (c["created"], c["id"] or 0))
    return candidates, decide(candidates)


def decide(candidates):
    # The verdicts that can decide the status are the ones at this head and the ones whose scope
    # could not be established. Whichever of those was posted last decides: a later verdict
    # supersedes an earlier one, so an older verdict whose ancestry could not be read cannot mask a
    # fresh approval at the live scope, and a fresh verdict whose ancestry could not be read cannot
    # be hidden behind an older approval (issue 233; CodeRabbit on PR 234).
    decidable = [c for c in candidates if c["state"] in ("CURRENT", "UNVERIFIED")]
    if decidable:
        latest = decidable[-1]
        if latest["state"] == "UNVERIFIED":
            return "UNVERIFIED", latest["reason"], None
        current = [c for c in decidable if c["state"] == "CURRENT"]
        # Every decidable entry, not only the current ones: an earlier verdict whose ancestry could
        # not be read and was edited after the latest verdict is the same conflicting history
        # (D-052), and it must not read as an approval (CodeRabbit on PR 234).
        edited_after = [c for c in decidable[:-1]
                        if c["updated"] and latest["created"] and c["updated"] > latest["created"]]
        if edited_after:
            return "CONFLICT", "an earlier verdict was edited after the latest one was posted", latest
        if latest["verdict"] == "REJECT":
            return "CURRENT REJECTION", "the latest valid verdict at this head is a rejection", latest
        return "CURRENT APPROVAL", "the latest valid verdict at this head is an approval", latest
    if any(c["state"] == "STALE" for c in candidates):
        return "STALE", "verdicts exist, none for the current head", None
    scoped = [c for c in candidates if c["state"] == "STALE SCOPE"]
    if scoped:
        # A verdict names this head but not this scope. That is the case the base-scope check
        # exists for, so it is reported as its own state, naming the divergence, rather than
        # as a verdict for another head.
        return "STALE SCOPE", scoped[-1]["reason"], None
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
        "**Scope.** A verdict names the head it judged, the base it was reviewed against, the",
        "merge base the diff was built from and the identity of that change set. Those last three",
        "are recomputed here from the live base, so a verdict written against another base, or",
        "against a change set the live base no longer produces, reads as STALE SCOPE rather than",
        "as an approval for this head.",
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
        "| Current base | `%s` |" % esc(((pr.get("base") or {}).get("sha") or "-"), 40),
        "| Status | **%s**, %s |" % (status, esc(note, 160)),
    ]
    if latest:
        lines.append("| Latest verdict here | %s by %s, %s |"
                     % (esc(latest["verdict"]), esc(latest["author"], 60), esc(latest["created"], 40)))
        has_findings = findings_block(latest["findings"]) != "none"
        lines.append("| Findings | %s |" % ("present, quoted below" if has_findings else "none"))
        lines.append("| Verdict base | `%s` |" % esc(latest.get("base") or "-", 40))
        lines.append("| Verdict merge base | `%s` |" % esc(latest.get("merge_base") or "-", 40))
        lines.append("| Verdict diff identity | `%s` |" % esc(latest.get("diff_sha") or "-", 64))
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
    """The existing status comment: read live, or from what was already read.

    A write can land and still come back as a failure: the request reached GitHub, the
    comment was created or replaced, and the response was lost. The comments read before
    that write do not contain it, so locating the status comment from them can miss the
    comment the write created, or find one whose body the write has already replaced. The
    live history is therefore read first, and the earlier read is only the fallback for
    when the live read is the thing that fails.
    """
    try:
        return pick_sticky(list_comments(number))
    except ApiError:
        pass
    if partial:
        return pick_sticky(partial)
    try:
        first = api("GET", "/repos/%s/issues/%d/comments?per_page=%d&page=1"
                    % (REPO, number, PAGE_SIZE))
        return pick_sticky(first or [])
    except ApiError:
        return None


def report_error(number, message, partial=None, intended=None):
    """Leave the status comment saying UNVERIFIED, unless this run's write already landed.

    ``intended`` is the body this run decided to write. When the status comment already
    carries it, the write landed and only its response was lost, so overwriting it with
    UNVERIFIED would be the drop this recovery path exists to avoid.
    """
    body = ("%s\n### Gemini verdict check: UNVERIFIED\n\n%s\n\n"
            "No verdict was evaluated. Any verdict an earlier comment from this workflow shows\n"
            "is no longer asserted for the current head. This is an advisory comment and\n"
            "nothing is blocked.\n" % (STICKY_MARKER, message))
    sticky = locate_sticky(number, partial)
    if sticky and intended is not None and (sticky.get("body") or "") == intended:
        return "the status comment already carries the status this run decided"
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


def gate(number, head_file=None):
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
        # The scope is read before anything is decided. A base, merge base or diff identity
        # that cannot be established is a failed gate, not a head that passes on its own.
        live = live_scope(pr, comments)
        candidates, (status, note, latest) = evaluate(comments, head_sha, live=live)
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


def print_scope(number):
    """The complete verdict block a pack carries, for the pull request as it stands now.

    One snapshot, one block. The pull request is read once, and HEAD, BASE, MERGE-BASE and
    DIFF-SHA256 all come from that response and from comparisons anchored on its immutable
    SHAs (read_scope), so the head a verdict names and the change set its digest describes
    cannot come from two different states of the same pull request. This is the same code the
    gate validates with, so the values written into the pack and the values checked against
    the live base cannot drift apart.

    The reviewer's own lines are placeholders. A block copied into a verdict without editing
    them is INVALID rather than an approval: the placeholder verdict word and the placeholder
    model line are not accepted by classify, and no SHA has to be copied or reconstructed by
    hand.

    Nothing is printed until every field is established. A snapshot or a comparison that
    cannot be read completely prints no block at all and exits unsuccessfully, so a pack never
    carries half a scope.
    """
    try:
        pr = api("GET", "/repos/%s/pulls/%d" % (REPO, number))
        live = read_scope(pr)
        target = ((pr.get("base") or {}).get("ref") or "").strip()
        if not target:
            raise CheckError("the pull request's target branch could not be read")
    except (ApiError, CheckError) as e:
        print("scope: could not be established (%s)" % (e,), file=sys.stderr)
        return 1
    taken = datetime.now(timezone.utc).strftime("%Y-%m-%d %H:%M UTC")
    print("\n".join([
        "# Verdict pack scope for #%d, from one pull request snapshot taken %s" % (number, taken),
        "# Target branch: %s" % target,
        "# The block below is the pack's answer form. Fill in VERDICT and FINDINGS; every SHA is",
        "# the value the gate checks, so none of them is copied or rebuilt by hand.",
        "#",
        "# The block is the reviewer's words and nothing is added to it. The gate does not read a",
        "# model out of it: a reviewer cannot reliably establish which model served the run, so",
        "# its PLATFORM and Model lines - if it writes any - are recorded and decide nothing",
        "# (D-101). What the gate reads is the RUN line below the block, written by the operator",
        "# from the run settings, with a screenshot of those settings attached to the same comment.",
        "```",
        "VERDICT: <APPROVE or REJECT>",
        "HEAD: %s" % live["head"],
        "BASE: %s" % live["base"],
        "MERGE-BASE: %s" % live["merge_base"],
        "DIFF-SHA256: %s" % live["diff_sha"],
        "FINDINGS: <one short line per finding, or \"none\">",
        "```",
        "",
        "RUN: <the model id exactly as the run settings show it, e.g. gemini-3.5-flash-lite>",
    ]))
    return 0


def main():
    number = None
    if "--print-scope" in sys.argv[1:]:
        raw = (arg_value("--pr") or os.environ.get("PR_NUMBER") or "").strip()
        if not raw.isdigit() or int(raw) < 1:
            print("scope: --print-scope needs --pr with a pull request number", file=sys.stderr)
            return 2
        return print_scope(int(raw))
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
            return gate(number, head_file=arg_value("--head-file"))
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

    live = live_scope(pr, comments)
    candidates, (status, note, latest) = evaluate(comments, head_sha, live=live)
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
        # The verdict was decided but its write came back as a failure. The write may still
        # have landed, so the recovery re-reads the history and leaves a status comment that
        # already carries this run's decision alone.
        outcome = report_error(number, "the status comment could not be written (%s)." % e,
                               comments, intended=body)
        write_summary("Gemini verdict check: %s for #%s, but the status comment write failed "
                      "(%s). %s Nothing is blocked.\n" % (status, number, e, outcome))
        return 0

    write_summary("Gemini verdict check: %s for #%s at head %s; status comment %s.\n"
                  % (status, number, head_sha, action))
    return 0


if __name__ == "__main__":
    sys.exit(main())
