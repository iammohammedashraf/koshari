#!/usr/bin/env python3
"""Fail when no CodeRabbit review object exists on the exact head of a pull request.

The question is narrow and it is answered from the API: on this pull request, is
there a review submitted by CodeRabbit whose commit is the head being merged?

It exists because a skip is silent. The integration completes its check as
`skipped` when it has not been asked, or when the hourly free allowance is used,
and a green-looking rollup then carries a pull request with no pass at all. A
missing pass is not a pass: nothing was dispositioned from a review that did not
happen, and the procedure requires the absence to be a written decision rather
than a gap a reader has to infer. This check makes the absence loud.

States, and what each means:

  PRESENT           at least one CodeRabbit review names this head. Exit 0.
  ABSENT-SKIPPED    no review on this head, and CodeRabbit's own check run on it
                    completed as `skipped`, with its summary quoted. Exit 1.
  ABSENT-SKIPPED    no review on this head and the check completed without one:
                    the summary is quoted, because it says whether the pass was
                    refused (the hourly allowance) or never asked for. Exit 1.
  ABSENT-IN-PROGRESS no review yet and the integration is still running. Exit 1,
                    and the answer is to read again rather than to decide.
  ABSENT-NOT-RUN    no review and no CodeRabbit check run on this head: nothing
                    asked the integration. Exit 1.
  HEAD-MOVED        the head read first is not the head read last. Exit 1,
                    because a result for a head that is no longer the head is
                    not a result for this pull request.

What this cannot prove, and says so in its own output rather than passing over:

  * that the review read the code. A review object with no findings is evidence
    that the integration ran, not that it analysed every file: a pass can
    complete having covered none of the diff, and the review's own coverage
    note is the only place that says so.
  * that the review is complete. A review still running has posted nothing yet,
    and reads here as an absence.
  * that anything was dispositioned. That is ci/coderabbit-disposition-check.py,
    which runs beside this one.

`--warn` reports the same thing and exits 0 on an absence, for a lane that
should show a warning rather than fail. The default is to fail.

Usage:
  python3 ci/coderabbit-review-present.py --pr 336
  python3 ci/coderabbit-review-present.py --pr 336 --expect-head <sha>
  python3 ci/coderabbit-review-present.py --pr 336 --warn
  python3 ci/coderabbit-review-present.py --pr 336 --json

Environment:
  GITHUB_TOKEN         a token that can read the pull request
  GITHUB_REPOSITORY    owner/repo
"""

import argparse
import json
import os
import sys
import urllib.error
import urllib.request

BOT = "coderabbitai[bot]"
API = "https://api.github.com"


def api(path, token):
    request = urllib.request.Request(
        API + path,
        headers={
            "Authorization": "Bearer " + token,
            "Accept": "application/vnd.github+json",
            "User-Agent": "koshari-coderabbit-review-present",
        },
    )
    with urllib.request.urlopen(request, timeout=30) as response:
        return json.load(response)


def collect_reviews(repo, pr, token, max_pages=10):
    """Every review on the pull request, not only the first page.

    GitHub returns reviews oldest first in pages of at most 100, so a review on the current head
    can sit past the first page on a busy pull request. Reading one page and reporting an absence
    from it would be a false absence, which is the one thing this check must not produce.
    """
    out = []
    for page in range(1, max_pages + 1):
        batch = api("/repos/%s/pulls/%d/reviews?per_page=100&page=%d" % (repo, pr, page), token)
        out.extend(batch)
        if len(batch) < 100:
            break
    return out


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--pr", type=int, required=True, help="pull request number")
    parser.add_argument("--expect-head", default=None, help="the head this run was dispatched for")
    parser.add_argument("--warn", action="store_true", help="exit 0 on an absence, reporting it as a warning")
    parser.add_argument("--json", action="store_true", help="emit the result as JSON")
    args = parser.parse_args()

    token = os.environ.get("GITHUB_TOKEN", "")
    repo = os.environ.get("GITHUB_REPOSITORY", "")
    if not token or not repo:
        print("coderabbit-review-present: GITHUB_TOKEN and GITHUB_REPOSITORY are both required", file=sys.stderr)
        return 2

    try:
        pull = api("/repos/%s/pulls/%d" % (repo, args.pr), token)
        head = pull["head"]["sha"]
        reviews = collect_reviews(repo, args.pr, token)
        checks = api("/repos/%s/commits/%s/check-runs?per_page=100" % (repo, head), token)
        # Read the head again after collection: a push during these requests would otherwise let a
        # review on the old head report PRESENT for a head that is no longer the head.
        head_after = api("/repos/%s/pulls/%d" % (repo, args.pr), token)["head"]["sha"]
    except urllib.error.HTTPError as error:
        print("coderabbit-review-present: the pull request could not be read: %s" % error, file=sys.stderr)
        return 2

    on_head = [r for r in reviews if r.get("user", {}).get("login") == BOT and r.get("commit_id") == head]
    earlier = [r for r in reviews if r.get("user", {}).get("login") == BOT and r.get("commit_id") != head]
    run = next((c for c in checks.get("check_runs", []) if c.get("name") == "CodeRabbit"), None)

    if (args.expect_head and args.expect_head != head) or head_after != head:
        state = "HEAD-MOVED"
    elif on_head:
        state = "PRESENT"
    elif run is None:
        state = "ABSENT-NOT-RUN"
    elif run.get("status") != "completed":
        state = "ABSENT-IN-PROGRESS"
    else:
        # Completed without a review: asked for and refused, or never asked. The check's own
        # summary says which, and it is quoted rather than guessed from the conclusion.
        state = "ABSENT-SKIPPED"

    reason = ""
    if run is not None:
        output = run.get("output") or {}
        title = (output.get("title") or "").strip()
        summary = [line.strip() for line in (output.get("summary") or "").splitlines() if line.strip()]
        # The title is often just the integration's name, and the refusal reason is in the summary.
        # The two can also disagree in a way that matters: a completed check titled "Review
        # completed" whose summary says "Review rate limited" is a refusal, so neither the title
        # nor the summary alone is the answer. Keep a title that says something and every summary
        # line that is not that title, so the refusal survives the title.
        generic = ("coderabbit", "finished", "code rabbit")
        parts = [title] if title and title.lower() not in generic else []
        parts.extend(line for line in summary if line != title)
        reason = " / ".join(parts)

    result = {
        "pr": args.pr,
        "head": head,
        "state": state,
        "reviews_on_head": len(on_head),
        "reviews_on_earlier_heads": len(earlier),
        "check_conclusion": None if run is None else run.get("conclusion"),
        "check_status": None if run is None else run.get("status"),
        "check_reason": reason,
    }

    if args.json:
        print(json.dumps(result, indent=2))
    else:
        print("# coderabbit-review-present: PR %d" % args.pr)
        print("# head %s" % head)
        print("# %d CodeRabbit review(s) on this head, %d on an earlier head" % (len(on_head), len(earlier)))
        if run is None:
            print("# check: no CodeRabbit check run on this head")
        else:
            print("# check: %s (%s)" % (result["check_conclusion"] or "no conclusion yet", result["check_status"]))
        if reason:
            print("# the check's own reason: %s" % reason)
        print("STATE: %s" % state)
        if state == "PRESENT":
            print("A pass exists on the head. What it does not prove: that the review read every file, that it is")
            print("complete, or that its findings are dispositioned; ci/coderabbit-disposition-check.py answers the last one.")
        elif state == "ABSENT-SKIPPED":
            print("No pass on this head and the integration says why above. Nothing can be dispositioned from a review")
            print("that did not run, so the absence has to be a written decision on the pull request, or the pass has to")
            print("be requested again once the reason no longer holds.")
        elif state == "ABSENT-NOT-RUN":
            print("No pass and nothing asked for one on this head: the hand request is missing.")
        elif state == "ABSENT-IN-PROGRESS":
            print("No pass yet and the integration is still running on this head. Read again when it completes; a")
            print("review that is still running has posted nothing, and this check cannot tell that from a refusal.")
        else:
            print("The head moved while this ran. Re-run for the head the pull request has now.")

    if state == "PRESENT":
        return 0
    return 0 if args.warn else 1


if __name__ == "__main__":
    sys.exit(main())
