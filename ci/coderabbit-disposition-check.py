#!/usr/bin/env python3
"""Fail when a CodeRabbit finding on a pull request has no disposition.

The question this answers is narrow and it is answered from the API, never
from a message or a memory: on this pull request, is there any CodeRabbit
inline comment that carries neither a reply on its own thread nor a written
disposition naming its id?

The output separates three states: answered with a written decision, resolved
with nothing written (which is what a thread CodeRabbit resolved on its own
looks like), and open with nothing written. The command exits non-zero on the
last two. The API does not record who resolved a thread, so the last author in
it is printed beside the state.

A finding is answered when either

  * a reply exists whose in_reply_to_id is the finding's comment id, or
  * the finding's comment id appears as a whole token in a conversation
    comment on the pull request written by an author other than CodeRabbit.

Both are read from the pull request. A thread reply by CodeRabbit itself is
not a decision of ours: it is noted, and the finding still falls to the thread
state below, because the last word on the thread was the bot's.

What this check cannot see, and says so in its output rather than passing
over: a review that announces inline comments it does not return (reported
as UNREADABLE, never counted clean), and findings the review places outside
the diff, which carry no comment id at all and therefore cannot be tracked by
id (reported as a note per review, with the count the review announces).

The run is bound to a head. `--expect-head` names the head the run was
dispatched for; the live head is read after every collection call, and when the
two differ the run reports HEAD-MOVED and exits non-zero instead of reporting a
result for a head it no longer describes. That binds this check. It does not
bind the verdict, which is read afterwards by ci/gemini-verdict-check.py --gate:
a push after this read is a run whose result belongs to the head it was
triggered for, and the new head gets its own run from its own push.

Usage:
  python3 ci/coderabbit-disposition-check.py --pr 291
  python3 ci/coderabbit-disposition-check.py --pr 291 --expect-head <sha>
  python3 ci/coderabbit-disposition-check.py --pr 291 --json

Environment:
  GITHUB_TOKEN         a token that can read the pull request
  GITHUB_REPOSITORY    owner/repo
"""

import argparse
import json
import os
import re
import sys
import urllib.error
import urllib.parse
import urllib.request

BOT = "coderabbitai[bot]"
API = "https://api.github.com"

# "**3 actionable comments inline**" in a review body.
ANNOUNCED = re.compile(r"\*\*(\d+)\s+actionable comments? inline\*\*", re.I)
# "### Outside the diff (5)" in a review body.
OUTSIDE = re.compile(r"###\s+Outside the diff\s*\((\d+)\)", re.I)


def token():
    tok = os.environ.get("GITHUB_TOKEN", "").strip()
    if not tok:
        sys.exit("GITHUB_TOKEN is not set")
    return tok


def repo():
    r = os.environ.get("GITHUB_REPOSITORY", "").strip()
    if not r or "/" not in r:
        sys.exit("GITHUB_REPOSITORY must be owner/repo")
    return r


def get(path, tok, params=None):
    """GET one page of an API path. Returns (items, next_page_or_None)."""
    url = API + path
    if params:
        url += "?" + urllib.parse.urlencode(params)
    req = urllib.request.Request(url, headers={
        "Authorization": "token " + tok,
        "Accept": "application/vnd.github+json",
    })
    try:
        with urllib.request.urlopen(req) as resp:
            body = resp.read().decode("utf-8")
            link = resp.headers.get("Link", "")
    except urllib.error.HTTPError as e:
        detail = e.read().decode("utf-8", "replace")[:300]
        sys.exit(f"GET {path} failed: {e.code} {detail}")
    if not body.strip():
        # An empty body is not an empty history. Treating it as one would let the
        # check pass without having read anything.
        sys.exit(f"GET {path} returned an empty body, so the history was not read")
    items = json.loads(body)
    if not isinstance(items, list):
        sys.exit(f"GET {path} returned {type(items).__name__}, not a list, so the history was not read")
    nxt = None
    for part in link.split(","):
        if 'rel="next"' in part:
            m = re.search(r"[?&]page=(\d+)", part)
            if m:
                nxt = int(m.group(1))
    return items, nxt


def all_pages(path, tok, params=None):
    items, page = get(path, tok, params)
    out = list(items)
    while page is not None:
        p = dict(params or {})
        p["page"] = page
        items, page = get(path, tok, p)
        out.extend(items)
    return out


def graphql(query, variables, tok):
    body = json.dumps({"query": query, "variables": variables}).encode()
    req = urllib.request.Request(API + "/graphql", data=body, headers={
        "Authorization": "bearer " + tok,
        "Content-Type": "application/json",
    })
    try:
        with urllib.request.urlopen(req) as resp:
            payload = json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        detail = e.read().decode("utf-8", "replace")[:300]
        sys.exit(f"GraphQL failed: {e.code} {detail}")
    if "errors" in payload:
        sys.exit("GraphQL returned errors: " + json.dumps(payload["errors"])[:300])
    return payload["data"]


THREADS = """
query($owner: String!, $name: String!, $n: Int!, $after: String) {
  repository(owner: $owner, name: $name) {
    pullRequest(number: $n) {
      reviewThreads(first: 100, after: $after) {
        pageInfo { hasNextPage endCursor }
        nodes {
          isResolved
          root: comments(first: 1) { nodes { databaseId } }
          tail: comments(last: 1) { nodes { databaseId author { login } } }
        }
      }
    }
  }
}
"""


def thread_states(pr, tok, owner_repo):
    """Map each inline comment id to (isResolved, last comment author).

    Threads are paginated: a pull request with more than 100 threads would
    otherwise report every finding past the first page as open. Each thread's
    root comment is read separately from its last one, because a thread longer
    than a page of comments would otherwise lose the finding that opened it and
    be reported open while it is resolved.
    """
    owner, name = owner_repo.split("/", 1)
    out = {}
    after = None
    while True:
        data = graphql(THREADS, {"owner": owner, "name": name, "n": pr, "after": after}, tok)
        conn = data["repository"]["pullRequest"]["reviewThreads"]
        for t in conn["nodes"]:
            tail = t["tail"]["nodes"]
            last_author = ((tail[-1].get("author") or {}).get("login")) if tail else None
            for c in t["root"]["nodes"]:
                if c.get("databaseId"):
                    out[c["databaseId"]] = (t["isResolved"], last_author)
        if not conn["pageInfo"]["hasNextPage"]:
            break
        after = conn["pageInfo"]["endCursor"]
    return out


def get_object(path, tok):
    """GET one JSON object, which is not a history and so is not paginated."""
    req = urllib.request.Request(API + path, headers={
        "Authorization": "token " + tok,
        "Accept": "application/vnd.github+json",
    })
    try:
        with urllib.request.urlopen(req) as resp:
            body = resp.read().decode("utf-8")
    except urllib.error.HTTPError as e:
        detail = e.read().decode("utf-8", "replace")[:300]
        sys.exit(f"GET {path} failed: {e.code} {detail}")
    if not body.strip():
        sys.exit(f"GET {path} returned an empty body, so the pull request was not read")
    data = json.loads(body)
    if not isinstance(data, dict):
        sys.exit(f"GET {path} returned {type(data).__name__}, not an object")
    return data


def current_head(pr, tok, owner_repo):
    data = get_object(f"/repos/{owner_repo}/pulls/{pr}", tok)
    sha = ((data.get("head") or {}).get("sha") or "").strip()
    # A head that cannot be read is not a head to classify against. An empty value
    # matched no review, so every review looked like one on an earlier head and was
    # reported as a note: the run passed on a head it had not read. A read that
    # cannot be trusted fails instead.
    if not re.fullmatch(r"[0-9a-f]{40}", sha):
        sys.exit("the pull request's head could not be read (got %r), so no review can "
                 "be placed against it" % sha)
    return sha


def run(pr, tok, owner_repo, expect_head=None):
    reviews = all_pages(f"/repos/{owner_repo}/pulls/{pr}/reviews", tok,
                        {"per_page": 100})
    comments = all_pages(f"/repos/{owner_repo}/pulls/{pr}/comments", tok,
                         {"per_page": 100})
    conversation = all_pages(f"/repos/{owner_repo}/issues/{pr}/comments", tok,
                             {"per_page": 100})

    bot_reviews = [r for r in reviews if (r.get("user") or {}).get("login") == BOT]
    # A CodeRabbit comment that is itself a reply is the bot's answer inside a
    # thread, not a new finding. Findings are the comments it opens.
    bot_comments = [c for c in comments
                    if (c.get("user") or {}).get("login") == BOT
                    and not c.get("in_reply_to_id")]

    # Replies: any comment whose in_reply_to_id names a finding.
    replies = {}
    for c in comments:
        parent = c.get("in_reply_to_id")
        if parent:
            replies.setdefault(parent, []).append(c)

    # Disposition comments: conversation comments not written by the bot, as
    # plain text, searched for each finding id as a whole token.
    disposition_text = [
        (c.get("body") or "") for c in conversation
        if (c.get("user") or {}).get("login") != BOT
    ]

    threads = thread_states(pr, tok, owner_repo)

    # The head is read last, after every collection call, so a push during collection
    # is seen rather than missed: reading it first left the flag false for a head that
    # moved while the threads were being read, and the run then passed for a head it
    # no longer described. This binds the check to the head it read last. It does not
    # bind the verdict, which is read afterwards by ci/gemini-verdict-check.py --gate:
    # a push after this read is a run whose result belongs to the head it was
    # triggered for, and the new head gets its own run from its own push.
    head = current_head(pr, tok, owner_repo)
    head_moved = bool(expect_head) and head != expect_head

    undispositioned = []
    resolved_no_words = []
    stale_unreadable = []
    notes = []
    unreadable = []
    outside = []

    # Every comment the review posted, replies included: the announced count is
    # how many comments the review published, not how many of them open a thread.
    by_review = {}
    for c in comments:
        if (c.get("user") or {}).get("login") == BOT:
            by_review.setdefault(c.get("pull_request_review_id"), []).append(c)

    for r in bot_reviews:
        body = r.get("body") or ""
        announced = ANNOUNCED.search(body)
        if announced:
            n = int(announced.group(1))
            got = len(by_review.get(r.get("id"), []))
            if got < n:
                entry = {
                    "review": r.get("id"),
                    "head": (r.get("commit_id") or "")[:7],
                    "announced": n,
                    "returned": got,
                    "on_head": (r.get("commit_id") or "") == head,
                }
                # A review on a head that has since moved cannot be dispositioned
                # against the head being reviewed, so it is reported and does not
                # block; on the current head it is a gap in this head's evidence.
                (unreadable if entry["on_head"] else stale_unreadable).append(entry)
        od = OUTSIDE.search(body)
        if od:
            outside.append({
                "review": r.get("id"),
                "head": (r.get("commit_id") or "")[:7],
                "count": int(od.group(1)),
            })

    for c in bot_comments:
        cid = c.get("id")
        thread = replies.get(cid, [])
        ours = [t for t in thread
                if (t.get("user") or {}).get("login") != BOT]
        named = any(re.search(r"\b%d\b" % cid, text) for text in disposition_text)
        if thread and not ours:
            # The thread has a reply, but none of them ours: say whose it was.
            notes.append({
                "id": cid,
                "note": "the only reply on the thread is CodeRabbit's own",
                "head": (c.get("commit_id") or "")[:7],
            })
        if not ours and not named:
            resolved, last_author = threads.get(cid, (False, None))
            row = {
                "id": cid,
                "head": (c.get("commit_id") or "")[:7],
                "path": c.get("path"),
                "line": c.get("line") if c.get("line") is not None else c.get("original_line"),
                "review": c.get("pull_request_review_id"),
                "last_author": last_author,
            }
            # A thread the bot resolved is not a decision we made. The API does not
            # record who resolved a thread, so the last author in it is reported
            # beside the state and the reader can see whose word closed it.
            if resolved:
                resolved_no_words.append(row)
            else:
                undispositioned.append(row)

    return {
        "pr": pr,
        "head": head,
        "expect_head": expect_head,
        "head_moved": head_moved,
        "reviews": len(bot_reviews),
        "findings": len(bot_comments),
        "undispositioned": undispositioned,
        "resolved_no_words": resolved_no_words,
        "unreadable": unreadable,
        "stale_unreadable": stale_unreadable,
        "outside_diff": outside,
        "notes": notes,
    }


def fails(result):
    """The states that make this run non-zero.

    A moved head is one of them: a run that read one head and would be read beside
    a verdict for another is not a pass, it is a run that has to happen again.
    """
    return bool(result["undispositioned"] or result["resolved_no_words"]
                or result["unreadable"] or result.get("head_moved"))


def render(result):
    """The report as lines, so a test can read it without capturing stdout."""
    head_line = f"# head {result['head']}"
    if result.get("expect_head"):
        head_line += f" (dispatched for {result['expect_head']})"
    lines = [
        f"# coderabbit-disposition-check: PR {result['pr']}",
        head_line,
        f"# {result['reviews']} CodeRabbit review(s), {result['findings']} inline comment(s)",
    ]
    if result.get("head_moved"):
        lines.append(
            f"HEAD-MOVED expected={result['expect_head']} live={result['head']}"
            " (the head moved while this run was reading it, so the result belongs to"
            " neither head: run it again on the new head)"
        )
    for u in result["resolved_no_words"]:
        lines.append(f"RESOLVED-NO-WORDS {u['id']} head={u['head']} path={u['path']} line={u['line']} last_author={u['last_author']}")
    for u in result["undispositioned"]:
        lines.append(f"OPEN-NO-WORDS {u['id']} head={u['head']} path={u['path']} line={u['line']} last_author={u['last_author']}")
    for u in result["unreadable"]:
        lines.append(f"UNREADABLE review={u['review']} head={u['head']} announced={u['announced']} returned={u['returned']}")
    for u in result["stale_unreadable"]:
        lines.append(f"NOTE review={u['review']} head={u['head']} announced={u['announced']} returned={u['returned']} (on an earlier head, cannot be dispositioned against this one)")
    for o in result["outside_diff"]:
        lines.append(f"NOTE review={o['review']} head={o['head']} outside_diff={o['count']} (findings outside the diff carry no comment id and cannot be tracked here)")
    for n in result["notes"]:
        lines.append(f"NOTE {n['id']} head={n['head']} {n['note']}")
    answered = result["findings"] - len(result["undispositioned"]) - len(result["resolved_no_words"])
    summary = (f"{answered} answered with a written decision, "
               f"{len(result['resolved_no_words'])} resolved with nothing written, "
               f"{len(result['undispositioned'])} open with nothing written, "
               f"{len(result['unreadable'])} unreadable, "
               f"{sum(o['count'] for o in result['outside_diff'])} outside the diff")
    if result.get("head_moved"):
        summary += ", head moved"
    lines.append("RESULT: " + ("FAIL" if fails(result) else "PASS") + f" ({summary})")
    return lines


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--pr", type=int, required=True)
    ap.add_argument("--expect-head", default=None,
                    help="the head this run was dispatched for; the run fails when "
                         "the pull request's head has moved since")
    ap.add_argument("--json", action="store_true")
    args = ap.parse_args()

    result = run(args.pr, token(), repo(), args.expect_head)

    if args.json:
        print(json.dumps(result, indent=2))
    else:
        for line in render(result):
            print(line)
    return 1 if fails(result) else 0


if __name__ == "__main__":
    sys.exit(main())
