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
  * API failures report UNVERIFIED. Nothing here reports success it did not see.

Run locally with the same environment the workflow supplies, or through
ci/gemini-verdict-selftest.py, which exercises it against a fake GitHub.
"""
import json
import os
import re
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
MAX_PAGES = 10
PAGE_SIZE = 100
FINDINGS_LIMIT = 800

FENCE = re.compile(r"```[A-Za-z0-9_+-]*\n(.*?)```", re.S)
KEYLINE = re.compile(r"^[ \t>*_#-]*\**\s*(VERDICT|HEAD|FINDINGS)\s*\**\s*:\s*(.*)$", re.I | re.M)
MODELLINE = re.compile(r"^[ \t>*_#-]*\**\s*Model\s*\**\s*:\s*(.+)$", re.I | re.M)
SHA40 = re.compile(r"^[0-9a-fA-F]{40}$")


# --------------------------------------------------------------------------- #
# GitHub
# --------------------------------------------------------------------------- #
class ApiError(Exception):
    def __init__(self, status, detail=""):
        super().__init__("HTTP %s %s" % (status, detail))
        self.status = status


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
        with urllib.request.urlopen(req, timeout=20) as r:
            body = r.read().decode("utf-8")
            return json.loads(body) if body.strip() else None
    except urllib.error.HTTPError as e:
        raise ApiError(e.code, e.read().decode("utf-8", "replace")[:200])
    except urllib.error.URLError as e:
        raise ApiError(0, str(e.reason)[:200])


def list_comments(number):
    """Every comment on the pull request, or ApiError if that cannot be known."""
    out = []
    for page in range(1, MAX_PAGES + 1):
        batch = api("GET", "/repos/%s/issues/%d/comments?per_page=%d&page=%d"
                    % (REPO, number, PAGE_SIZE, page))
        out.extend(batch)
        if len(batch) < PAGE_SIZE:
            return out
    raise ApiError(0, "more than %d comments; the history was not read to the end"
                   % (MAX_PAGES * PAGE_SIZE))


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
    out = {"verdict": None, "head": None, "findings": None, "model": None, "model_id": None}

    inner = m.group(1)
    fm = re.search(r"^[ \t>*_#-]*\**\s*FINDINGS\s*\**\s*:\s*(.*)$", inner, re.I | re.M)
    if fm:
        tail = inner[fm.start():]
        out["findings"] = "\n".join([fm.group(1)] + tail.split("\n")[1:]).strip()

    mm = MODELLINE.search(body)
    if mm:
        line = mm.group(1).strip()
        out["model"] = line
        for entry in ALLOWED_MODELS:
            display, _, mid = entry.partition("|")
            pattern = (r"^" + re.escape(display) + r"\s*\(`?" + re.escape(mid) +
                       r"`?\)\s*through\s+Google AI Studio\b")
            if re.match(pattern, line, re.I):
                out["model_id"] = mid
                break

    v = (keys.get("VERDICT") or "").strip().upper()
    if v in ("APPROVE", "REJECT"):
        out["verdict"] = v
    h = (keys.get("HEAD") or "").strip().strip("`")
    if SHA40.match(h):
        out["head"] = h.lower()
    return out


def classify(c, head_sha):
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
    return ("CURRENT" if c["head"] == head_sha else "STALE"), None


def evaluate(comments, head_sha):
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
        state, reason = classify(p, head_sha)
        if author not in ALLOWED_AUTHORS:
            state, reason = "INVALID", "author %s is not on the allowlist" % (author or "(unknown)")
        candidates.append({
            "id": c.get("id"),
            "author": author,
            "created": c.get("created_at") or "",
            "updated": c.get("updated_at") or "",
            "verdict": p["verdict"],
            "head": p["head"],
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
        "### Gemini verdict check: %s" % status,
        "",
        "**Advisory only.** This comment is a freshness indicator for the Gemini exact-head",
        "verdict. It is not a required check, it is not a merge gate, and it cannot block or",
        "allow a merge. The gate is unchanged: the required CI checks plus an explicit Gemini",
        "APPROVE on the exact final head commit.",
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


def report_error(number, message):
    body = ("%s\n### Gemini verdict check: UNVERIFIED\n\n%s\n\n"
            "No verdict was evaluated. This is an advisory comment and nothing is blocked.\n"
            % (STICKY_MARKER, message))
    try:
        comments = list_comments(number)
        sticky = pick_sticky(comments)
        if sticky:
            api("PATCH", "/repos/%s/issues/comments/%s" % (REPO, sticky["id"]), {"body": body})
            return "the existing status comment now says UNVERIFIED"
        api("POST", "/repos/%s/issues/%d/comments" % (REPO, number), {"body": body})
        return "a status comment saying UNVERIFIED was posted"
    except Exception as e:  # noqa: BLE001 - reporting a failure must not raise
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
    if event_name == "pull_request_target":
        pr = event.get("pull_request") or {}
        return pr.get("number")
    issue = event.get("issue") or {}
    if issue.get("pull_request"):
        return issue.get("number")
    return None


def main():
    event_name = os.environ.get("GITHUB_EVENT_NAME", "")
    with open(os.environ["GITHUB_EVENT_PATH"]) as f:
        event = json.load(f)

    number = pr_number(event_name, event)
    if number is None:
        write_summary("Gemini verdict check: not applicable (the event is not on a pull request).\n")
        return 0

    try:
        pr = api("GET", "/repos/%s/pulls/%d" % (REPO, number))
        comments = list_comments(number)
    except ApiError as e:
        detail = "GitHub returned %s." % e
        outcome = report_error(number, detail)
        write_summary("Gemini verdict check: UNVERIFIED for #%s. %s %s\n" % (number, detail, outcome))
        return 0

    head_sha = ((pr.get("head") or {}).get("sha") or "").lower()
    if not SHA40.match(head_sha):
        detail = "the pull request's head could not be read as a full commit SHA."
        outcome = report_error(number, detail)
        write_summary("Gemini verdict check: UNVERIFIED for #%s. %s %s\n" % (number, detail, outcome))
        return 0
    candidates, (status, note, latest) = evaluate(comments, head_sha)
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
        write_summary("Gemini verdict check: %s for #%s, but the status comment could not be "
                      "written (%s). Nothing is blocked.\n" % (status, number, e))
        return 0

    write_summary("Gemini verdict check: %s for #%s at head %s; status comment %s.\n"
                  % (status, number, head_sha, action))
    return 0


if __name__ == "__main__":
    sys.exit(main())
