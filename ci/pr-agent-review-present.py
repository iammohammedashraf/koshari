#!/usr/bin/env python3
"""Name what the standing reviewer did on a pull request's exact head. Advisory: always exit 0.

The Owner made PR-Agent the standing reviewer on 17 December 2026 and asked that CodeRabbit be
requested by hand only for important changes. This check is the tripwire that change needs: it
says, for the head in front of a person about to merge, whether the standing reviewer ran on that
head and whether everything it raised has an answer.

It is advisory on purpose. A blocking check that can hold a merge on a head that moved would be
exactly the complexity the Owner asked to remove, so this annotates the run, prints its state and
exits zero whatever it finds. A week of real runs is what says whether its false-negative rate is
low enough to be worth making it block.

States, and what each means:

  PRESENT             a PR-Agent run on this head completed successfully, and every finding it
                      posted on the pull request carries a disposition.
  FINDINGS-OPEN       the run completed, and this many of its findings have neither a reply on
                      their own thread nor a written disposition naming their id.
  ABSENT-IN-PROGRESS  a run on this head is still going. Read again rather than deciding.
  ABSENT-FAILED       a run on this head completed as a failure: the review did not finish.
  ABSENT-NOT-RUN      no run on this head at all. The workflow triggers on opened, reopened,
                      ready_for_review, synchronize and a `/review` comment; a head that moved
                      without a run means one of those did not happen.
  HEAD-MOVED          the head read first is not the head read last, so nothing here describes
                      the head a person is about to merge.

A finding is identified by the marker the reviewer writes into its own comments
(`pr-agent-dedup`), not by the author: it posts as `github-actions[bot]`, the same login as the
status comment this repository's verdict check maintains, so the author cannot tell them apart.

What this cannot prove, and says in its output rather than passing over: that the review read the
code, that a completed run covered the whole diff, or that a disposition is a good one. It reports
what the API says about the run and what is written on the threads.

Usage:
  python3 ci/pr-agent-review-present.py --pr 380
  python3 ci/pr-agent-review-present.py --pr 380 --expect-head <sha>

Environment:
  GITHUB_TOKEN         a token that can read the pull request and its workflow runs
  GITHUB_REPOSITORY    owner/repo
"""
import argparse
import json
import os
import sys
import urllib.error
import urllib.request

API = os.environ.get("GITHUB_API_URL", "https://api.github.com")
WORKFLOW_PATH = ".github/workflows/pr-agent.yml"
MARKER = "pr-agent-dedup"
BOT = "github-actions[bot]"


def get(path, tok):
    req = urllib.request.Request(API + path, headers={
        "Accept": "application/vnd.github+json",
        "Authorization": "Bearer " + tok,
        "X-GitHub-Api-Version": "2022-11-28",
        "User-Agent": "koshari-pr-agent-review-present",
    })
    with urllib.request.urlopen(req, timeout=30) as r:
        return json.loads(r.read().decode("utf-8"))


def all_pages(path, tok):
    out = []
    for page in range(1, 11):
        sep = "&" if "?" in path else "?"
        batch = get("%s%sper_page=100&page=%d" % (path, sep, page), tok)
        if isinstance(batch, dict):
            batch = batch.get("workflow_runs") or batch.get("items") or []
        out.extend(batch)
        if len(batch) < 100:
            break
    return out


def decide(runs, findings, replies, notes):
    """The state for one head, from what the API returned. Pure, so a test can hold it.

    ``runs``      workflow runs on this head, already filtered to the reviewer's workflow
    ``findings``  inline comments carrying the reviewer's marker
    ``replies``   ids of comments that are replies (in_reply_to_id)
    ``notes``     conversation comments, as (author, body)
    """
    # A completed success is considered first, because a head can carry both: a synchronize push
    # starts a run while a `/review` run is still going, and reporting that head as in progress would
    # hide a review that finished (PR-Agent's finding on #380).
    done = [r for r in runs if r.get("status") == "completed" and r.get("conclusion") == "success"]
    if not done:
        if any(r.get("status") != "completed" for r in runs):
            return "ABSENT-IN-PROGRESS", "a run on this head has not finished"
        if runs:
            return "ABSENT-FAILED", "the run on this head completed as %s" % (
                ", ".join(sorted({str(r.get("conclusion")) for r in runs})),)
        return "ABSENT-NOT-RUN", "no run of %s names this head" % WORKFLOW_PATH
    open_findings = []
    for finding in findings:
        fid = finding.get("id")
        if fid in replies:
            continue
        token = str(fid)
        answered = any(
            author != BOT and token in str(body).replace(",", " ").split()
            for author, body in notes
        )
        if not answered:
            open_findings.append(fid)
    if open_findings:
        return "FINDINGS-OPEN", "%d finding(s) carry no disposition: %s" % (
            len(open_findings), ", ".join(str(i) for i in open_findings))
    return "PRESENT", "a run on this head completed and every finding it posted is dispositioned"


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--pr", required=True, type=int)
    ap.add_argument("--expect-head", default=None)
    ap.add_argument("--json", action="store_true")
    args = ap.parse_args()
    tok = os.environ.get("GITHUB_TOKEN", "")
    repo = os.environ.get("GITHUB_REPOSITORY", "")
    if not tok or not repo:
        print("pr-agent review: SKIPPED, no token or repository in the environment")
        return 0
    head = None
    try:
        pr = get("/repos/%s/pulls/%d" % (repo, args.pr), tok)
        head = ((pr.get("head") or {}).get("sha") or "").lower()
        if args.expect_head and head != args.expect_head.lower():
            state, detail = "HEAD-MOVED", "expected %s, read %s" % (args.expect_head, head)
        else:
            runs = [r for r in all_pages("/repos/%s/actions/runs?head_sha=%s" % (repo, head), tok)
                    if (r.get("path") or "") == WORKFLOW_PATH]
            comments = all_pages("/repos/%s/pulls/%d/comments" % (repo, args.pr), tok)
            findings = [c for c in comments if MARKER in (c.get("body") or "")]
            replies = {c.get("in_reply_to_id") for c in comments if c.get("in_reply_to_id")}
            notes = [(str((c.get("user") or {}).get("login") or ""), c.get("body") or "")
                     for c in all_pages("/repos/%s/issues/%d/comments" % (repo, args.pr), tok)]
            state, detail = decide(runs, findings, replies, notes)
        after = ((get("/repos/%s/pulls/%d" % (repo, args.pr), tok).get("head") or {}).get("sha") or "").lower()
        if after != head:
            state, detail = "HEAD-MOVED", "the head moved while this ran: %s then %s" % (head, after)
    except (urllib.error.URLError, urllib.error.HTTPError, ValueError, KeyError, AttributeError) as e:
        state, detail = "UNREADABLE", "the API could not be read (%s)" % type(e).__name__
    if args.json:
        print(json.dumps({"state": state, "detail": detail, "head": head}))
    else:
        print("pr-agent review on this head: %s. %s" % (state, detail))
    print("Advisory only: this names what it found and blocks nothing.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
